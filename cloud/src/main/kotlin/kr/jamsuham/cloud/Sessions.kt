package kr.jamsuham.cloud

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import kr.jamsuham.core.AuthException
import kr.jamsuham.core.DeathInfo
import kr.jamsuham.core.Inventory
import kr.jamsuham.core.JoinCredentials
import kr.jamsuham.core.LogLine
import kr.jamsuham.core.Menu
import kr.jamsuham.core.MenuItem
import kr.jamsuham.core.window.ServerWindow
import kr.jamsuham.core.PlayerList
import kr.jamsuham.core.ResolvedTarget
import kr.jamsuham.core.SessionListener
import kr.jamsuham.core.SessionState
import kr.jamsuham.core.SessionStatus
import kr.jamsuham.core.Vitals
import kr.jamsuham.core.cloud.CloudEntry
import kr.jamsuham.core.cloud.MapView
import kr.jamsuham.core.cloud.Motion
import kr.jamsuham.core.cloud.NEAR_KEY
import kr.jamsuham.core.cloud.NpcRef
import kr.jamsuham.core.cloud.TapePiece
import kr.jamsuham.core.cloud.TapeSpot
import kr.jamsuham.core.cloud.PushNote
import kr.jamsuham.core.cloud.Wire
import kr.jamsuham.core.net.AddressResolver
import kr.jamsuham.core.net.CommandSuggestions
import kr.jamsuham.core.text.ChatAuthor
import kr.jamsuham.core.text.ChatText
import kr.jamsuham.core.text.Whispers
import kr.jamsuham.core.text.CommandPrivacy
import kr.jamsuham.core.text.ItemNames
import java.net.InetAddress
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

fun SessionState.isActive(): Boolean =
    this == SessionState.PREPARING || this == SessionState.CONNECTING ||
        this == SessionState.ONLINE || this == SessionState.WAITING_RECONNECT

/** 실시간으로 내보내는 이벤트 하나 ([id] 는 채팅 줄의 순번 — 끊겼다 붙을 때 이어 받는 기준) */
class Event(val type: String, val data: String, val id: Long? = null)

/**
 * 실시간 연결 하나 (브라우저 탭·앱). 받는 쪽이 느려 줄이 밀리면 끊는다 → 다시 붙으면 현재 상태부터 새로 받는다.
 * [account] = 이 기기가 로그인할 때 쓴 마인크래프트 계정 (hello 의 account, 없으면 회원의 첫 계정).
 * [run] = 게임(모드)의 가벼운 소식 연결이면 그 게임의 실행 번호 (3.10.0)
 */
class Subscriber(val tokenHash: String, val account: String? = null, val run: String? = null) {
    val queue = LinkedBlockingQueue<Event>(4000)
    @Volatile var closed = false
        private set
    /** 끊기로 한 시각 (받는 쪽이 읽지 않아 스레드가 쓰기에서 멈춰 있으면, 얼마 뒤 연결 자체를 닫아 스레드를 풀어 준다) */
    @Volatile var closedAt = 0L
        private set
    /** 쌓여 있는 글자 수 (개수뿐 아니라 크기로도 한도를 둔다) */
    private val queued = java.util.concurrent.atomic.AtomicLong()

    fun offer(e: Event) {
        if (closed) return
        if (queued.addAndGet(e.data.length.toLong()) > MAX_QUEUED_CHARS || !queue.offer(e)) close()
    }

    fun taken(e: Event) {
        queued.addAndGet(-e.data.length.toLong())
    }

    /** 이 연결을 끊는다. 기다리고 있던 내보내기 스레드가 바로 깨어나 끝나도록 빈 이벤트를 하나 넣는다 */
    fun close() {
        if (closed) return
        closedAt = System.currentTimeMillis()
        closed = true
        queue.offer(WAKE)
    }

    companion object {
        val WAKE = Event("", "")
        private const val MAX_QUEUED_CHARS = 8_000_000L
    }
}

/** 서버 하나의 잠수 상태 (세션이 꺼져 있어도 마지막 상태·채팅은 남겨 둔다) */
class SessionBox(@Volatile var entry: CloudEntry) {
    /** 이 서버에서 쓸 마인크래프트 계정 uuid (null = 계정을 골라야 함) */
    @Volatile var account: String? = null
    /** 지금(또는 마지막으로) 이 잠수를 돌린 실행 손잡이와 그 실행기 이름 */
    var run: RunHandle? = null
    var runner: String? = null
    var gen: Any? = null
    @Volatile var status = SessionStatus(SessionState.IDLE, "꺼짐")
    var players: PlayerList = PlayerList.EMPTY
    var playersDirty = false
    var vitals: Vitals? = null
    var vitalsDirty = false
    var menu: Menu? = null
    /** 게임처럼 그릴 서버 창의 소식 (3.16.0) */
    val window = WindowFeed()
    var inventory: Inventory = Inventory.EMPTY
    var inventoryDirty = false
    /** 마지막으로 알린 "손이 닿는 문" (door 소식) */
    var lastDoor: String? = null
    /** 마지막으로 알린 "지금 누를 NPC" (npc 소식) */
    var lastNpc: NpcRef? = null
    /** 지난 moveTick 때의 위치 (손을 뗀 뒤 몸이 멈췄는지 보려고) */
    var moveRaw: Wire.Pos? = null
    var death: DeathInfo? = null
    /** 이번 접속에서 서버가 보낸 리소스팩 (주소 → SHA-1). 본 서버가 그림 글자를 받아 웹에 내준다 (3.5.0, [Packs]) */
    val packs = LinkedHashMap<String, String>()
    /**
     * 이번 접속에서 받게 한 팩 (주소 + 줄바꿈 + SHA-1). 같은 팩은 한 번만 받게 하고, 서로 다른 팩은 [SessionManager.MAX_RUN_PACKS]개까지
     * (3.5.0 마지막 검토: 같은 주소에 hash 만 바꿔 계속 보내는 서버 — 엔진의 PackLimiter 는 주소만 센다)
     */
    val packTried = HashSet<String>()
    /** 리소스팩 그림 글자를 받아 보여 주는지 (3.5.0, 서버 파일의 packOff 에 없으면 켜짐) */
    @Volatile var packGlyphs = true
    /** 최근 채팅 줄 */
    val lines = ArrayDeque<BufLine>()
    /** 이 서버의 채팅을 채팅 기록(ChatLogs)에 남기는지 (3.3.0, 서버 파일의 chatLog) */
    @Volatile var chatLog = false
    /** 다른 곳(PC 게임 등)에서 같은 계정으로 들어와 밀려난 시각 (0 = 없음) */
    @Volatile var duplicateAt = 0L
    /** 사람이 이 자리의 잠수를 껐다 (3.11.0). 다시 켤 때까지는 게임에서 나와도 저절로 되돌리지 않는다 */
    var turnedOff = false
    /** 최근 채팅 보낸 시각들 (도배 방지) */
    val sentAt = ArrayDeque<Long>()
    /** 잠수 중으로 세어 둔 주소 키 (세고 있지 않으면 null) */
    var activeKey: String? = null
    /** 잠수 중으로 세어 둔 실행기 (세고 있지 않으면 null) */
    var countedRunner: String? = null
    /** 실제로 접속한 IP:포트 (자리 수를 세어 둔 것. 없으면 null) */
    @Volatile var ipKey: String? = null
    /** 이동 입력이 유효한 시각 (이때까지 새 입력이 없으면 멈춘다) */
    @Volatile var moveUntil = 0L
    /** 마지막으로 내보낸 위치 (같으면 다시 내보내지 않는다) */
    var lastPos: String? = null

    /**
     * 맡길 곳(자리)을 기다리는 중: 접속용 서버가 끊겨 다른 곳으로 옮기는 중이거나, 다시 켰는데 자리가 없을 때.
     * 화면에는 "다시 접속 대기"로 보이지만 실제 접속은 없으므로 잠수 수(전체·서버별·실행기별)에는 세지 않는다.
     */
    var queued = false
    /** 자리를 기다리기 시작한 시각, 다음에 시도할 시각 */
    var queuedAt = 0L
    var notBefore = 0L
    /** 대기가 풀려 접속할 때 채팅에 남길 안내 */
    var queueNote: String? = null
    /** 오래 기다려도 자리가 없어 멈춰 둔 것. "잠수 중" 표시는 남아 있어, 접속용 서버가 붙거나 다시 켜면 이어서 접속한다 */
    var parked = false
    /** 다른 실행기로 다시 배정한 횟수 제한 */
    val replaces = ReplaceBudget()
    /** 이번 실행에 끊으라고 시켰다 (접속용 서버와의 연결이 죽어 있으면 그 말이 닿지 않았을 수 있다) */
    var stopAsked = false
    /** 끊는 중에 다시 켜라고 했다: 다 끊기면 켠다 (3.10.0) */
    var restart = false
    /** 가벼운 소식에 마지막으로 보낸 상태 (같으면 다시 보내지 않는다) */
    var lastControl: String? = null

    /** 끊으라고 시켰고 아직 다 끊기지 않았다 */
    fun stopping(): Boolean = stopAsked && !queued && status.state.isActive()
}

/** 버퍼에 둔 채팅 줄 하나: 순번, 내보낼 JSON, 채팅 줄이면 그 글자(차단하면 쓴 사람을 찾아 빼려고 — 안내·오류 줄은 null) */
class BufLine(val seq: Long, val json: String, val chat: String?)

/** 회원 한 명의 서버들과 실시간 연결들 */
class MemberHub(val memberId: String) {
    val boxes = LinkedHashMap<String, SessionBox>()
    val subs = CopyOnWriteArrayList<Subscriber>()
    /** 게임(모드, 3.10.0)과 폰 잠수(3.11.0)의 가벼운 소식 연결들. 채팅·위치가 섞이지 않게 화면용([subs])과 따로 둔다 */
    val controls = CopyOnWriteArrayList<Subscriber>()
    /** 게임이나 폰으로 들어가 있는 서버들 */
    val games = Games()
    /** 차단한 이름들 (서버 파일의 blocks — 줄이 들어올 때 거른다, hub 잠금 안에서 바꾼다) */
    @Volatile var blocked: List<String> = emptyList()
    private var seq = 0L

    /** 회원 안에서 계속 커지는 줄 순번. 서버를 다시 켜도 뒤로 가지 않게 시각을 바탕으로 한다 */
    fun nextSeq(): Long {
        seq = maxOf(seq + 1, System.currentTimeMillis())
        return seq
    }
}

/** 잠수 시작 요청의 결과 */
sealed class StartResult {
    object Ok : StartResult()
    object NotFound : StartResult()
    /** 이용권이 없음(기간 끝·가입만 함) 또는 정지. [reason] = 정지 사유 (정지가 아니면 null) */
    class NotLicensed(val reason: String?) : StartResult()
    class Limit(val message: String) : StartResult()
    /**
     * 다른 매체가 이 서버에 접속 중. [kind] app = 폰 앱에서 직접 잠수 중 / other = 다른 클라이언트(PC 게임 등)가 방금 들어옴 /
     * game = 모드를 넣은 게임으로 플레이 중 ([canTake] = 그쪽을 나가게 하고 이어받을 수 있음)
     */
    class InUse(val kind: String, val label: String, val canForce: Boolean, val canTake: Boolean = false) : StartResult()
    class Bad(val message: String) : StartResult()
}

/** 서버 넣기·고치기의 결과 */
sealed class PutResult {
    object Ok : PutResult()
    class Limit(val message: String) : PutResult()
    /** 잠수 중(자리 대기 포함)인 서버의 계정을 바꾸려 함 */
    object Busy : PutResult()
    /** 고른 계정이 이 회원의 것이 아님 */
    object BadAccount : PutResult()
    /** 새로 넣기만 할 수 있는데(게임) 이미 있는 서버 */
    object Exists : PutResult()
}

class SessionManager(
    private val config: Config,
    private val store: DataStore,
    private val license: License,
    private val auth: MsAuth,
    private val scheduler: Scheduler,
    /** 채팅 기록 (3.3.0). 켜고 끄는 것(start·close)은 CloudApp 이 한다 */
    val chatLogs: ChatLogs,
    /** 리소스팩 그림 글자 (3.5.0). 없으면 그림 글자를 받지 않는다. 켜고 끄는 것은 CloudApp 이 한다 */
    private val packs: Packs? = null,
    /** 건의·문의 (3.13.0): 보낸 사람의 새 답 수를 센다 */
    private val feedback: Feedback? = null,
    /** 폰 알림 (3.15.0): 귓말과 사망 */
    private val push: Push? = null,
) {
    /** 누가 운영 화면을 쓰는가 (주인·관리자) */
    val roles = Roles(config, store)
    private val hubs = ConcurrentHashMap<String, MemberHub>()
    private val ticker = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "cloud-ticker").apply { isDaemon = true } }
    @Volatile private var shuttingDown = false
    private var ticks = 0L

    /** 지금 이동 입력이 들어와 있는 세션들 (위치를 자주 알리고, 입력이 끊기면 멈추려고 따로 본다) */
    private val moving = ConcurrentHashMap<SessionBox, MemberHub>()

    /** 너무 자주 바뀌어 미뤄 둔 창이 있는 잠수 ([moveTick] 이 마지막 모습을 보낸다) */
    private val windowing = ConcurrentHashMap<SessionBox, MemberHub>()

    /** 마지막으로 잠수를 실행기에 맡긴 시각 (자리를 기다리던 잠수들을 한꺼번에 시작하지 않으려고 본다) */
    @Volatile private var lastLaunchAt = 0L

    /**
     * 이용 기간을 쓸 수 있던 회원들. 정리([sweepLicenses])가 시간이 지나 끝난 것을 알아보고 열려 있는 화면에 license 소식을 한 번만 보내려고 둔다.
     * 바꾸는 곳은 둘뿐이고 [seenLock] 안에서 지금 값을 다시 읽는다: 정리와 [licenseChanged] (키·입금 확인·운영자의 변경)
     */
    private val activeSeen: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val seenLock = Any()

    init {
        val now = System.currentTimeMillis()
        for (m in store.allMembers()) if (license.allowance(m, now).active) activeSeen.add(m.id)
        ticker.scheduleWithFixedDelay({ tick() }, 1, 1, TimeUnit.SECONDS)
        ticker.scheduleWithFixedDelay({ moveTick() }, 250, 250, TimeUnit.MILLISECONDS)
    }

    fun hub(memberId: String): MemberHub = hubs.getOrPut(memberId) {
        MemberHub(memberId).also { h ->
            val sf = store.servers(memberId)
            synchronized(sf) {
                for (e in sf.entries.values) h.boxes[e.id] = SessionBox(e).also {
                    it.account = sf.accounts[e.id]
                    it.chatLog = e.id in sf.chatLog
                    it.packGlyphs = e.id !in sf.packOff
                }
                h.blocked = sf.blocks.map { it.name }
            }
        }
    }

    // 잠수 중인 세션 수 (전체 / 마인크래프트 서버 주소별). 회원 잠금 없이 읽을 수 있게 따로 센다
    // (한 회원의 잠금을 든 채 다른 회원들을 훑으면 서로 물릴 수 있다)
    private val activeTotal = AtomicInteger()
    private val activeByKey = ConcurrentHashMap<String, AtomicInteger>()
    /** 실제 접속 IP:포트 → 그 서버에 들어가 있는 세션들과 그 회원 id. 이 객체로 잠그고 읽고 쓴다 (자리 확인과 더하기를 한 번에 — [claimIp]) */
    private val activeByIp = HashMap<String, HashMap<SessionBox, String>>()
    /** targetLimits 에 적은 서버(주소 키) → 그 주소가 가리키는 IP:포트들과 찾은 시각 ([listedCap]) */
    private val listedIps = ConcurrentHashMap<String, Pair<Long, Set<String>>>()

    fun activeCount(): Int = activeTotal.get()

    /** hub 잠금 안에서 부른다. 세션이 잠수 상태로 들어가거나 나올 때 수를 맞춘다 */
    private fun countActive(box: SessionBox, active: Boolean) {
        if (active) {
            if (box.activeKey != null) return
            val key = Wire.addressKey(box.entry.address)
            box.activeKey = key
            activeTotal.incrementAndGet()
            activeByKey.computeIfAbsent(key) { AtomicInteger() }.incrementAndGet()
            box.runner?.let { r -> scheduler.placed(r, key); box.countedRunner = r }
        } else {
            // IP:포트 자리는 세어 두지 않았어도 뺀다 (남은 것이 있으면)
            releaseIp(box)
            val key = box.activeKey ?: return
            box.activeKey = null
            activeTotal.decrementAndGet()
            // 0 이 되면 지운다 (사용자가 적은 주소마다 항목이 쌓이지 않게)
            activeByKey.computeIfPresent(key) { _, n -> if (n.decrementAndGet() <= 0) null else n }
            box.countedRunner?.let { scheduler.released(it, key) }
            box.countedRunner = null
        }
    }

    /** 세어 둔 IP:포트에서 이 세션을 뺀다 */
    private fun releaseIp(box: SessionBox) {
        synchronized(activeByIp) {
            val ip = box.ipKey ?: return
            activeByIp[ip]?.let { m -> m.remove(box); if (m.isEmpty()) activeByIp.remove(ip) }
            box.ipKey = null
        }
    }

    /**
     * 실제로 접속하는 IP·포트 기준의 자리 확인 (세션 스레드에서, 주소를 확인한 직후에 부른다).
     * 같은 서버를 다른 이름(별칭 도메인·숫자 IP)으로 적어 자리 수 제한을 피하는 것을 막는다: 이 회원의 계정 수([Config.maxAccountsPerTarget]),
     * 그리고 targetLimits 에 적은 서버면 클라우드 전체 수. 자리가 없으면 예외 → 세션이 그 문구로 멈춘다.
     * 지금 도는 실행([gen])이 잠수 중으로 세어져 있을 때만 자리를 잡는다: 시작하자마자 끊으면 끊었다는 소식(→ [countActive] 의 정리)이
     * 이 물음보다 먼저 올 수 있어, 그 뒤에 잡은 자리는 아무도 빼지 않는다 (3.6.4 마지막 검토).
     */
    private fun claimIp(h: MemberHub, box: SessionBox, gen: Any, ipKey: String) {
        if (box.ipKey == ipKey) return
        // 상한은 잠그기 전에 (적어 둔 주소를 찾느라 DNS 를 기다릴 수 있다)
        val total = listOfNotNull(config.targetLimits[Wire.addressKey(box.entry.address)], listedCap(ipKey)).filter { it > 0 }.minOrNull()
        val perMember = config.maxAccountsPerTarget
        synchronized(h) {
            if (box.gen !== gen || box.activeKey == null) return
            releaseIp(box)
            synchronized(activeByIp) {
                val here = activeByIp[ipKey]
                if (perMember > 0 && (here?.values?.count { it == h.memberId } ?: 0) >= perMember) throw IllegalArgumentException(memberSeatsText(perMember))
                if (total != null && (here?.size ?: 0) >= total) throw IllegalArgumentException(fullSeatsText(total))
                activeByIp.getOrPut(ipKey) { HashMap() }[box] = h.memberId
                box.ipKey = ipKey
            }
        }
    }

    /**
     * 실제로 접속하는 [ipKey] 가 targetLimits 에 적은 서버의 것이면 그 전체 상한 (여럿이면 가장 작은 것, 없으면 null).
     * 기본 전체 상한이 없으므로(3.6.4) 같은 서버를 다른 이름으로 적어 그 상한을 피하지 못하게 한다. 적어 둔 주소는 엔진처럼 찾고(SRV 먼저)
     * [LISTED_KEEP_MS] 동안 보관한다. 찾지 못하면 그 서버는 이름으로만 센다.
     */
    private fun listedCap(ipKey: String): Int? {
        var cap: Int? = null
        val now = System.currentTimeMillis()
        for ((key, limit) in config.targetLimits) {
            if (limit <= 0) continue
            val ips = listedIps[key]?.takeIf { now - it.first < LISTED_KEEP_MS }?.second
                ?: ipKeysOf(key).also { listedIps[key] = now to it }
            if (ipKey in ips) cap = minOf(cap ?: limit, limit)
        }
        return cap
    }

    // ------------------------------------------------------------ 내보내기

    private fun publish(h: MemberHub, type: String, data: JsonObject, id: Long? = null) {
        if (h.subs.isEmpty()) return
        val json = data.toString()
        // 서버가 보낸 내용이 비정상적으로 크면 내보내지 않는다 (한 서버가 모든 사용자의 연결을 느리게 만들지 못하게)
        if (json.length > MAX_EVENT_CHARS) return
        val e = Event(type, json, id)
        for (s in h.subs) s.offer(e)
    }

    /** 게임의 가벼운 소식 연결들에 보낸다 (3.10.0). [publish] 로 나가는 것은 여기로 오지 않는다 — 보낼 것만 하나씩 적는다 */
    private fun publishControl(h: MemberHub, type: String, data: JsonObject) {
        if (h.controls.isEmpty()) return
        val e = Event(type, data.toString())
        for (s in h.controls) s.offer(e)
    }

    /** 움직임 소식 (3.7.0). 줄이 밀린 창은 건너뛴다 — 곧 새 소식이 오고, 빠뜨린 것은 지도 답이 바로잡는다 */
    private fun publishMotion(h: MemberHub, box: SessionBox, m: Motion) {
        if (h.subs.isEmpty()) return
        val e = Event("motion", m.json().also { it.addProperty("sid", box.entry.id) }.toString())
        for (s in h.subs) if (s.queue.size < MOTION_BEHIND) s.offer(e)
    }

    /** 이 회원의 다른 화면들에 알림 하나를 보낸다 (새 기기 로그인 등) */
    fun notify(memberId: String, type: String, data: JsonObject) {
        val h = hubs[memberId] ?: return
        synchronized(h) { publish(h, type, data) }
    }

    private fun isApp(s: Subscriber) = store.tokenOf(s.tokenHash)?.kind == "app"

    /** 아직 펼쳐 보지 않은 답의 수. 앱에는 이용권·입금을 빼고 센다 */
    private fun feedbackUnread(memberId: String, s: Subscriber): Int =
        feedback?.of(memberId)?.count { it.unread && (it.kind != FEEDBACK_PAY || !isApp(s)) } ?: 0

    /**
     * 건의·문의가 바뀌었다: 보낸 사람의 화면들에 새 답의 수를 알린다 (목록을 열어 둔 화면은 새로 받는다).
     * [answered] = 운영자가 답하거나 상태를 바꾼 것이면 그 건도 싣는다 (알림 줄). 이용권·입금의 소식은 앱에 보내지 않는다
     */
    fun feedbackChanged(f: FeedbackRec, answered: Boolean = false) {
        val h = hubs[f.member] ?: return
        synchronized(h) {
            for (s in h.subs) {
                if (f.kind == FEEDBACK_PAY && isApp(s)) continue
                s.offer(Event("feedback", jsonOf("unread" to feedbackUnread(f.member, s), "item" to jsonOf("id" to f.id, "kind" to f.kind, "status" to f.status).takeIf { answered }).toString()))
            }
        }
    }

    /** 운영 화면을 쓰는 회원(주인·관리자)들의 열려 있는 화면과, 운영을 허용한 게임([games])에 알림 하나를 보낸다 */
    fun notifyStaff(type: String, data: JsonObject, games: Boolean = true) {
        for ((id, h) in hubs) {
            if (h.subs.isEmpty() && h.controls.isEmpty()) continue
            val m = store.member(id) ?: continue
            if (roles.of(m) == Role.NONE) continue
            synchronized(h) {
                val e = Event(type, data.toString())
                // 앱의 화면에는 보내지 않는다: 앱으로는 운영 화면을 볼 수 없다 (입금자 이름·금액이 들어 있다)
                for (s in h.subs) if (store.tokenOf(s.tokenHash)?.kind == "web") s.offer(e)
                if (games) for (s in h.controls) if (opsOf(s.tokenHash, m)) s.offer(e)
            }
        }
    }

    /** 이 회원이 지금 쓰고 있는 것 (운영 화면의 "지금 사용 중"): 켜 둔 잠수와 열어 둔 화면 수, 둘 다 없으면 null. 상태 글·채팅·좌표는 넣지 않는다 */
    fun nowOf(memberId: String): JsonObject? {
        val h = hubs[memberId] ?: return null
        synchronized(h) {
            val servers = JsonArray()
            for (b in h.boxes.values) {
                if (!b.status.state.isActive()) continue
                servers.add(jsonOf("name" to b.entry.name, "address" to b.entry.address, "account" to b.account?.let { store.account(it)?.name },
                    "state" to b.status.state.name, "since" to b.status.onlineSinceMs))
            }
            if (servers.size() == 0 && h.subs.isEmpty()) return null
            return jsonOf("servers" to servers, "screens" to h.subs.size)
        }
    }

    /** 요청이 이용 기간을 바꿨다 (키·입금 확인·운영자): 그 회원의 열려 있는 화면들에 지금 값을 알린다. 정리가 같은 바뀜을 또 알리지 않게 맞춘다 */
    fun licenseChanged(memberId: String) {
        synchronized(seenLock) {
            val m = store.member(memberId) ?: return
            val a = license.allowance(m)
            if (a.active) activeSeen.add(memberId) else activeSeen.remove(memberId)
            sendLicense(memberId, a)
        }
    }

    /** 정리에서: 쓸 수 있던 회원이 이제 쓸 수 없으면 (기간 끝남·명단에서 빠짐) 열려 있는 화면에 한 번 알린다 — 화면이 이용권 칸으로 바뀐다 */
    private fun noteLicense(memberId: String, now: Long) {
        synchronized(seenLock) {
            val m = store.member(memberId) ?: return
            val a = license.allowance(m, now)
            if (a.active) activeSeen.add(memberId) else if (activeSeen.remove(memberId)) sendLicense(memberId, a)
        }
    }

    private fun sendLicense(memberId: String, a: Allowance) {
        val h = hubs[memberId] ?: return
        synchronized(h) {
            publish(h, "license", allowanceJson(a))
            publishControl(h, "license", controlLicense(a))
        }
    }

    // ---- 가벼운 소식의 내용 (3.10.0): 켜고 끄는 데 필요한 것만. 채팅·자동 명령어(/login 비밀번호 가 들어 있을 수 있다)·자동 클릭 규칙은 싣지 않는다

    private fun controlLicense(a: Allowance): JsonObject = allowanceJson(a).also { it.addProperty("limit", sessionLimit(a)) }

    /** 클라우드가 켜 두었거나 켜려는 것: 접속 중·다시 접속 대기·자리 대기, 자리가 없어 멈춰 둔 것, 서버를 다시 켜서 이어 가려는 것, 끊기면 다시 켤 것 */
    private fun wanted(h: MemberHub, b: SessionBox): Boolean = b.status.state.isActive() || b.parked || b.restart || resuming(h, b.entry.id)

    /** "잠수 중이어야 하는 서버" 표시가 있는지 */
    private fun resuming(h: MemberHub, id: String): Boolean = store.servers(h.memberId).let { sf -> synchronized(sf) { id in sf.running } }

    private fun controlServer(h: MemberHub, b: SessionBox): JsonObject = controlState(h, b).let { (status, on) ->
        jsonOf("id" to b.entry.id, "name" to b.entry.name, "address" to b.entry.address, "account" to b.account, "on" to on, "status" to Wire.status(status))
    }

    /** hub 잠금 안에서 부른다. 이 서버의 상태를 보낸다 (그대로면 보내지 않는다, [again] 이면 그래도) */
    private fun controlStatus(h: MemberHub, b: SessionBox, again: Boolean = false) {
        if (h.controls.isEmpty()) {
            b.lastControl = null
            return
        }
        val (status, on) = controlState(h, b)
        val o = jsonOf("sid" to b.entry.id, "status" to Wire.status(status), "on" to on)
        val json = o.toString()
        if (json == b.lastControl && !again) return
        b.lastControl = json
        publishControl(h, "status", o)
    }

    /** 이 자리에서 잠수 중인 폰 (비켜 주고 쉬는 폰은 아니다) */
    private fun phoneIn(h: MemberHub, b: SessionBox): Playing? = onSeat(h, b).firstOrNull { it.phone && it.inside }

    /** 가벼운 소식의 상태와 on: 클라우드가 하고 있지 않고 폰이 잠수 중이면 폰의 것으로 (게임이 보기에는 어느 쪽이든 "잠수 중"이다) */
    private fun controlState(h: MemberHub, b: SessionBox): Pair<SessionStatus, Boolean> {
        val phone = if (b.status.state.isActive()) null else phoneIn(h, b)
        return if (phone != null) SessionStatus(SessionState.ONLINE, "폰에서 잠수 중", onlineSinceMs = phone.since) to true else b.status to wanted(h, b)
    }

    /** 이 기기에서 운영 기능을 쓸 수 있는지: 웹에서 이 게임에 허용해 두었고, 회원이 지금 주인이나 관리자 */
    fun opsOf(tokenHash: String, m: MemberRec): Boolean = store.tokenOf(tokenHash)?.ops == true && roles.of(m) != Role.NONE

    private fun controlRole(m: MemberRec, s: Subscriber): JsonObject =
        roleJson(m).also { it.addProperty("ops", opsOf(s.tokenHash, m)); it.add("accounts", accountsJson(m.id)) }

    /** hub 잠금 안에서 부른다. 운영 허용은 기기마다 다르므로 연결마다 따로 만든다 */
    private fun publishControlRole(h: MemberHub, m: MemberRec) {
        for (s in h.controls) s.offer(Event("role", controlRole(m, s).toString()))
    }

    /** 접속자 목록은 앞에서부터 [MAX_PLAYERS_SENT] 명까지만 내보낸다 (엔진이 이미 탭 목록 순서로 정렬해 둔 것 — 다시 정렬하지 않는다) */
    private fun playersJson(list: PlayerList) =
        Wire.players(if (list.players.size > MAX_PLAYERS_SENT) list.copy(players = list.players.take(MAX_PLAYERS_SENT)) else list)

    /** 값이 없어도 키는 남긴다 (jsonOf 는 null 인 키를 빼므로 JSON null 로) */
    private fun orNull(v: String?): JsonElement = if (v != null) JsonPrimitive(v) else JsonNull.INSTANCE

    private fun boxJson(h: MemberHub, b: SessionBox): JsonObject {
        val t = b.run?.traffic()
        return jsonOf(
            "entry" to Wire.entry(b.entry),
            "account" to orNull(b.account),
            "status" to Wire.status(b.status),
            "players" to playersJson(b.players),
            "vitals" to Wire.vitals(b.vitals),
            "menu" to Wire.menu(b.menu),
            "window" to Wire.window(b.window.sent),
            "inventory" to Wire.inventory(b.inventory),
            "locked" to lockedSlots(h.memberId, b),
            "waypoints" to waypointsJson(h.memberId, b.entry.id),
            "door" to doorAimOf(b),
            "npc" to npcAimOf(b)?.json(),
            "death" to Wire.death(b.death),
            "packGlyphs" to b.packGlyphs,
            "packs" to packsJson(b),
            "phones" to phonesJson(h, b.entry.id),
            "traffic" to t?.let { jsonOf("rx" to it.received, "tx" to it.sent, "onlineMs" to it.onlineMs) },
            "pos" to Wire.pos(position(b)),
            "duplicateAt" to b.duplicateAt.takeIf { it > 0 },
        )
    }

    /**
     * 이 회원의 서버들이 지금 어느 매체에서 돌고 있는지 (화면의 "○○에서 실행 중" 표시). account = 그 접속에 쓰는 마인크래프트 계정.
     * [control] = 가벼운 소식에 실을 것: 게임이 끝나기를 기다리는 폰은 뺀다 — 모드는 그 자리에 다른 표시가 보이면 나올 때 잠수를 되돌리지 않는다
     */
    private fun presenceJson(h: MemberHub, control: Boolean = false): JsonArray {
        val out = JsonArray()
        for (b in h.boxes.values) {
            if (b.status.state.isActive()) {
                out.add(jsonOf("key" to Wire.addressKey(b.entry.address), "address" to b.entry.address, "holder" to "cloud",
                    "label" to "클라우드", "state" to b.status.state.name, "since" to b.status.onlineSinceMs, "sid" to b.entry.id, "account" to b.account))
            } else if (b.duplicateAt > 0 && System.currentTimeMillis() - b.duplicateAt < OTHER_HOLD_MS) {
                out.add(jsonOf("key" to Wire.addressKey(b.entry.address), "address" to b.entry.address, "holder" to "other",
                    "label" to "다른 클라이언트(PC 게임 등)", "since" to b.duplicateAt, "sid" to b.entry.id, "account" to b.account))
            }
        }
        // 모드를 넣은 게임으로 플레이 중 (3.10.0), 폰에서 잠수 중 (3.11.0 — rest = 게임에 비켜 주고 쉬는 중)
        for (p in h.games.live(System.currentTimeMillis())) {
            if (control && p.rest != null) continue
            out.add(jsonOf("key" to p.key, "address" to p.address, "holder" to if (p.phone) "app" else "game", "label" to p.label, "since" to p.since,
                "sid" to p.sid, "account" to p.account, "rest" to true.takeIf { !p.inside }))
        }
        return out
    }

    private fun publishPresence(h: MemberHub) {
        if (h.subs.isEmpty() && h.controls.isEmpty()) return
        publish(h, "presence", jsonOf("presence" to presenceJson(h)))
        publishControl(h, "presence", jsonOf("presence" to presenceJson(h, control = true)))
    }

    fun presenceOf(memberId: String): JsonArray = hub(memberId).let { h -> synchronized(h) { presenceJson(h) } }

    /** hub 잠금 안에서 부른다. 게임·폰이 들어오거나 나갔다: 표시와, 게임이 보는 잠수 상태를 다시 알린다 (그대로인 상태는 보내지 않는다) */
    private fun seatsChanged(h: MemberHub) {
        publishPresence(h)
        for (b in h.boxes.values) controlStatus(h, b)
    }

    /**
     * 클라우드 잠수를 쓸 수 있는지 (License.allowance). 회원 값은 지금 저장된 것으로 다시 읽는다
     * (넘겨받은 회원 값은 요청을 받을 때 읽은 것이라 그 사이 이용권이 바뀌었을 수 있다). 지워진 회원은 쓸 수 없음
     */
    private fun usable(memberId: String): Allowance =
        store.member(memberId)?.let { license.allowance(it) } ?: Allowance(false, "none", null, false, 0)

    /** 동시에 잠수할 수 있는 서버 수: 이용권에 적힌 수 (0 이면 설정값). 화면의 limits.sessions 와 시작할 때 세는 수가 같다 */
    fun sessionLimit(memberId: String): Int = sessionLimit(usable(memberId))

    private fun sessionLimit(a: Allowance): Int = if (a.sessions > 0) a.sessions else config.maxSessionsPerMember

    fun memberJson(m: MemberRec): JsonObject = jsonOf(
        "id" to m.id, "name" to m.name, "createdAt" to m.createdAt,
        "termsRequired" to (m.termsVersion < TERMS_VERSION), "ageGroup" to m.ageGroup,
        "settings" to WebSettings.clean(m.settings),
    ).also { o -> roleJson(m).entrySet().forEach { (k, v) -> o.add(k, v) } }

    /** 운영 화면을 쓸 수 있는가([Role]): admin = 관리자이거나 주인, owner = 주인 */
    private fun roleJson(m: MemberRec): JsonObject = roles.of(m).let { jsonOf("admin" to (it != Role.NONE), "owner" to (it == Role.OWNER)) }

    /** 권한이 바뀌었을 수 있다 (관리자 추가·빼기, 정지·풀기, 계정 연결·해제): 그 회원의 열려 있는 화면들과 게임에 지금 값을 알린다 */
    fun roleChanged(memberId: String) {
        // 이제 주인도 관리자도 아니면 게임의 운영 허용도 끈다 (정지된 관리자는 그대로 두고, 쓰지만 못한다)
        store.member(memberId)?.let { if (roles.marked(it) == Role.NONE) store.clearOps(memberId) }
        val h = hubs[memberId] ?: return
        // 값을 잠금 안에서 읽는다 — 잇따라 바뀌어도 마지막에 나간 소식이 지금 값이게
        synchronized(h) {
            val m = store.member(memberId) ?: return
            publish(h, "role", roleJson(m))
            publishControlRole(h, m)
        }
    }

    /** 게임 기기의 운영 허용을 켜거나 껐다: 게임에만 알린다 (웹의 권한은 그대로) */
    fun opsChanged(memberId: String) {
        val h = hubs[memberId] ?: return
        synchronized(h) { publishControlRole(h, store.member(memberId) ?: return) }
    }

    /**
     * 화면 설정을 바꾼다 (3.6.0): [changes] 의 키만 덮어 합치고(회원 잠금 안에서 — 두 기기가 동시에 다른 키를 바꿔도 둘 다 남음),
     * 이 회원의 모든 화면에 settings 소식. 모르는 키·틀린 값이면 저장하지 않고 IllegalArgumentException
     */
    fun saveSettings(memberId: String, changes: JsonObject): JsonObject {
        WebSettings.merge(null, changes)
        val h = hub(memberId)
        // 저장과 소식을 같은 잠금 안에서 — 동시에 바꾼 두 요청의 소식이 저장한 차례대로 나가게 (늦게 나간 옛 값이 화면에 남지 않게)
        synchronized(h) {
            val m = store.updateMember(memberId) { it.copy(settings = WebSettings.merge(it.settings, changes)) }
                ?: throw IllegalStateException("회원이 없습니다")
            val out = WebSettings.clean(m.settings)
            publish(h, "settings", jsonOf("settings" to out))
            return out
        }
    }

    fun accountJson(acc: AccountRec, m: MemberRec): JsonObject {
        val p = usable(m.id)
        return jsonOf("uuid" to acc.uuid, "name" to acc.name, "premium" to p.active, "premiumUntil" to p.until, "dev" to acc.dev.takeIf { it })
    }

    /** 회원의 마인크래프트 계정들. [needsLogin] = 저장된 로그인 정보가 없어 다시 로그인해야 잠수할 수 있음 */
    fun accountsJson(memberId: String): JsonArray {
        val out = JsonArray()
        for (a in store.accountsOf(memberId)) out.add(jsonOf("uuid" to a.uuid, "name" to a.name, "dev" to a.dev, "needsLogin" to (a.auth == null && !a.dev)))
        return out
    }

    /** [sub] = 이 소식을 받을 연결: 로그인할 때 쓴 계정(아직 이 회원 것이면 그것을, 아니면 회원의 첫 계정을 보여 준다)과 기기 id */
    private fun helloJson(h: MemberHub, member: MemberRec, sub: Subscriber): JsonObject {
        val sessions = JsonArray()
        for (b in h.boxes.values) sessions.add(boxJson(h, b))
        val acc = sub.account?.let { store.account(it) }?.takeIf { it.memberId == member.id } ?: store.accountsOf(member.id).firstOrNull()
        return jsonOf(
            "api" to Wire.API,
            "version" to CLOUD_VERSION,
            "serverTime" to System.currentTimeMillis(),
            "device" to sub.tokenHash.take(12),
            "account" to (acc?.let { accountJson(it, member) } ?: JsonNull.INSTANCE),
            "member" to memberJson(member),
            "accounts" to accountsJson(member.id),
            "limits" to jsonOf("sessions" to sessionLimit(member.id), "servers" to config.maxServersPerMember),
            "sessions" to sessions,
            "presence" to presenceJson(h),
            "blocks" to blocksJson(member.id),
            "license" to allowanceJson(usable(member.id)),
            "feedbackUnread" to feedbackUnread(member.id, sub),
            // 앱에만: 구글에 등록할 때 쓰는 값과 이 폰의 지금 등록 (3.15.0)
            "push" to store.tokenOf(sub.tokenHash)?.takeIf { it.kind == "app" }?.let { push?.helloJson(it.push) },
        )
    }

    /**
     * 실시간 연결을 붙인다. 먼저 현재 상태 전체(hello)를 보내고, [since] 보다 뒤의 채팅 줄을 이어서 보낸 뒤 실시간으로 넘어간다.
     * [since] 가 없으면(처음 여는 웹) 서버마다 최근 300줄.
     */
    fun attach(member: MemberRec, sub: Subscriber, since: Long?) {
        val h = hub(member.id)
        synchronized(h) {
            // 한 회원에 연결을 너무 많이 쌓지 않는다 (탭을 계속 여는 경우 가장 오래된 것부터 끊음)
            while (h.subs.size >= MAX_SUBS) h.subs.removeAt(0).close()
            // 회원 정보는 잠금 안에서 다시 읽는다 — 요청을 받은 뒤 바뀐 화면 설정(같은 잠금 안에서 바꾸고 알림)을 놓치지 않게
            sub.offer(Event("hello", helloJson(h, store.member(member.id) ?: member, sub).toString()))
            val replay = ArrayList<BufLine>()
            for (b in h.boxes.values) {
                if (since != null) b.lines.filterTo(replay) { it.seq > since }
                else replay.addAll(b.lines.toList().takeLast(300))
            }
            replay.sortBy { it.seq }
            for (l in replay) sub.offer(Event("line", l.json, l.seq))
            sub.offer(Event("ready", "{}"))
            h.subs.add(sub)
        }
    }

    /**
     * 게임의 가벼운 소식 연결을 붙인다 (3.10.0): 지금 상태(hello)부터. 같은 게임이 다시 붙은 것이면 앞의 연결을 대신한다.
     * 회원마다 [MAX_CONTROLS]개가 차 있으면 false — 화면용처럼 오래된 것을 끊으면 게임들이 서로 끝없이 밀어낸다.
     * [pending] = 기다리는 입금 수 (운영을 허용한 게임에만 싣는다)
     */
    fun attachControl(member: MemberRec, sub: Subscriber, pending: () -> Int): Boolean {
        val h = hub(member.id)
        synchronized(h) {
            for (s in h.controls) if (s.tokenHash == sub.tokenHash && s.run == sub.run) {
                h.controls.remove(s)
                goodbye(s, "replaced")
            }
            if (h.controls.count { !it.closed } >= MAX_CONTROLS) return false
            val m = store.member(member.id) ?: member
            val servers = JsonArray()
            for (b in h.boxes.values) servers.add(controlServer(h, b))
            val hello = jsonOf(
                "api" to Wire.API, "version" to CLOUD_VERSION, "serverTime" to System.currentTimeMillis(), "member" to jsonOf("id" to m.id, "name" to m.name),
                "license" to controlLicense(usable(m.id)), "servers" to servers, "presence" to presenceJson(h, control = true),
                "pendingDeposits" to if (opsOf(sub.tokenHash, m)) pending() else null,
            )
            controlRole(m, sub).entrySet().forEach { (k, v) -> hello.add(k, v) }
            sub.offer(Event("hello", hello.toString()))
            h.controls.add(sub)
        }
        return true
    }

    private fun goodbye(s: Subscriber, reason: String) {
        s.offer(Event("bye", jsonOf("reason" to reason).toString()))
        s.close()
    }

    fun detach(memberId: String, sub: Subscriber) {
        val h = hubs[memberId] ?: return
        h.subs.remove(sub)
        h.controls.remove(sub)
    }

    /** 이 기기(토큰)의 실시간 연결을 끊는다 (로그아웃). 게임·폰이었으면 들어가 있다는 표시도 지우고, 폰이 들어와 있던 클라우드 잠수에서도 뺀다 (마지막 폰이었어도 끄지는 않는다) */
    fun closeSubs(memberId: String, tokenHash: String) {
        val h = hubs[memberId] ?: return
        for (s in h.subs + h.controls) if (s.tokenHash == tokenHash) goodbye(s, "logout")
        synchronized(h) {
            if (h.games.dropDevice(tokenHash)) seatsChanged(h)
            for (id in h.boxes.keys) setPhones(h, id, phonesIn(h, id) - tokenHash)
        }
    }

    // ------------------------------------------------------------ 서버 목록

    /** 서버를 넣거나 고친다. [account] = 이 서버에서 쓸 계정 (null 이면 있던 값, 새 서버면 회원의 첫 계정). [onlyNew] = 있던 서버는 고치지 않는다 (게임) */
    fun putEntry(memberId: String, entry: CloudEntry, account: String?, onlyNew: Boolean = false): PutResult {
        val h = hub(memberId)
        val sf = store.servers(memberId)
        synchronized(h) {
            if (account != null && store.account(account)?.memberId != memberId) return PutResult.BadAccount
            val existing = h.boxes[entry.id]
            if (onlyNew && existing != null) return PutResult.Exists
            if (existing == null && h.boxes.size >= config.maxServersPerMember) return PutResult.Limit("서버는 ${config.maxServersPerMember}개까지 저장할 수 있습니다")
            // 잠수 중(자리 대기 포함)인 서버의 계정은 바꾸지 않는다: 지금 실행은 시작할 때의 계정으로 접속하고 있다.
            // 멈춰 둔(parked) 서버는 실행이 없고, 다시 맡길 때 startBlock 이 새 계정을 확인하므로 바꿀 수 있다
            if (existing != null && account != null && account != existing.account &&
                (existing.status.state.isActive() || existing.queued)
            ) return PutResult.Busy
            val box = existing ?: SessionBox(entry).also { h.boxes[entry.id] = it }
            box.entry = entry
            val acc = account ?: if (existing != null) existing.account else store.accountsOf(memberId).firstOrNull()?.uuid
            box.account = acc
            synchronized(sf) {
                sf.entries[entry.id] = entry
                if (acc != null) sf.accounts[entry.id] = acc else sf.accounts.remove(entry.id)
            }
            store.saveServers(memberId)
            publish(h, "entry", jsonOf("session" to boxJson(h, box)))
            publishControl(h, "entry", jsonOf("server" to controlServer(h, box)))
            if (existing != null) publishPresence(h)
        }
        return PutResult.Ok
    }

    fun deleteEntry(memberId: String, id: String): Boolean {
        val h = hub(memberId)
        val sf = store.servers(memberId)
        synchronized(h) {
            val box = h.boxes.remove(id) ?: return false
            discardRun(box)
            synchronized(sf) {
                sf.entries.remove(id)
                sf.running.remove(id)
                sf.accounts.remove(id)
                sf.locks.remove(id)
                sf.chatLog.remove(id)
                sf.waypoints.remove(id)
                sf.packOff.remove(id)
                sf.phones.remove(id)
            }
            store.saveServers(memberId)
            // 그 서버의 채팅 기록 (아직 안 적은 줄도 버린다 — 실행은 위에서 버려서 새 줄이 오지 않는다)
            chatLogs.deleteServer(memberId, id)
            h.games.dropServer(id)
            publish(h, "entryRemoved", jsonOf("id" to id))
            publishControl(h, "entryRemoved", jsonOf("id" to id))
            publishPresence(h)
        }
        return true
    }

    /** hub 잠금 안에서 부른다. 이 서버의 실행을 버리고(버린 실행은 더 로그인 정보를 받지 못한다) 자리 대기·멈춰 둠을 풀고 잠수 수에서 뺀다 */
    private fun discardRun(box: SessionBox) {
        box.gen = null
        box.run?.shutdown()
        box.run = null
        box.queued = false
        box.parked = false
        box.restart = false
        moving.remove(box)
        countActive(box, false)
    }

    /**
     * 계정이 이 회원에게서 떠났을 때 (다른 회원이 연결해 가져감, 연결 해제). 그 계정을 쓰는 서버마다 실행을 그 자리에서 버리고 멈춘 뒤
     * 계정을 비운다 → 화면에는 "계정 연결 필요", 서버 컴퓨터를 다시 켜도 이어서 접속하지 않는다. [why] 는 채팅·상태에 남길 안내.
     * 계정 파일이 이미 지워져 있어도 된다 (서버에 적힌 uuid 만 본다). 파일 저장이 실패해도 던지지 않는다:
     * 계정은 이미 옮겨졌거나 지워졌으므로, 서버 하나의 저장 실패로 나머지 서버의 잠수가 남의 계정으로 이어지면 안 된다.
     */
    fun accountGone(memberId: String, uuid: String, why: String) {
        val h = hub(memberId)
        val sf = store.servers(memberId)
        synchronized(h) {
            val boxes = h.boxes.values.filter { it.account == uuid }
            if (boxes.isEmpty()) return
            // 먼저 파일을 건드리지 않는 일을 모든 서버에: 실행을 버리고(로그인 정보를 더 받지 못한다) 계정을 비운다
            for (box in boxes) {
                discardRun(box)
                box.account = null
                synchronized(sf) { sf.accounts.remove(box.entry.id) }
            }
            // 상태 STOPPED + 안내 줄, "잠수 중이어야 하는 서버" 표시도 내린다 (표시를 내릴 때 파일을 쓰다 실패할 수 있다)
            for (box in boxes) {
                try {
                    halt(h, box, why, LogLine.Kind.ERROR)
                } catch (e: Exception) {
                    Log.w("계정이 떠난 잠수를 정리하다 저장하지 못했습니다 (${memberId.take(8)}/${box.entry.id})", e)
                }
            }
            try {
                store.saveServers(memberId)
            } catch (e: Exception) {
                Log.w("계정이 떠난 서버 목록을 저장하지 못했습니다 (${memberId.take(8)})", e)
            }
            for (box in boxes) {
                publish(h, "entry", jsonOf("session" to boxJson(h, box)))
                publishControl(h, "entry", jsonOf("server" to controlServer(h, box)))
            }
            publishPresence(h)
        }
    }

    /** 회원의 서버 목록을 모두 지운다 (이용 기간이 끝나고 7일이 지났을 때) */
    fun wipeServers(memberId: String) {
        val h = hub(memberId)
        val ids = synchronized(h) { h.boxes.keys.toList() }
        for (id in ids) deleteEntry(memberId, id)
    }

    // ------------------------------------------------------------ 시작·끊기

    /**
     * 잠수를 시작한다. [take] = 이 서버에 게임(3.10.0)이나 폰(3.11.0)이 들어가 있으면 나가게 하고 이어받는다: 먼저 켤 수 있는지부터 보고
     * (안 되면 그 이유로 거절하고 그쪽은 그대로 둔다), 나가라고 알린 뒤 나왔다는 답을 [TAKE_WAIT_MS] 까지 기다렸다가 켠다.
     * 답이 없으면 그냥 켠다 — 그러면 마인크래프트 서버가 그쪽을 내보낸다. 기다리는 동안 회원 잠금은 쥐지 않는다.
     * 그 사이 사람이 끊기를 눌렀거나 게임이 들어왔으면 켜지 않는다.
     * [by] = 켜 달라고 한 기기: 폰이면 그 잠수에 들어온다 (3.12.0). [restore] = 게임에서 나와 저절로 되돌리는 것 — 들어와 있던 폰을 그대로 둔다
     */
    fun start(member: MemberRec, id: String, force: Boolean, note: String? = null, take: Boolean = false, by: TokenRec? = null, restore: Boolean = false): StartResult {
        val h = hub(member.id)
        val phone = by?.takeIf { it.kind == "app" }?.hash
        val before: List<Playing>
        val back: Boolean
        val told = synchronized(h) {
            val holds = when (val r = prepare(h, member, id, force, take, phone)) {
                is Prepared.Answer -> return r.result
                is Prepared.Go -> r.holds
            }
            val box = h.boxes.getValue(id)
            // 그 게임이 끊었던 잠수를 되돌리는 것도 같다 (게임이 나가면 지워지는 표시라 기다리기 전에 본다)
            back = restore || by != null && h.games.tookFrom(id, by.hash)
            if (holds.isEmpty()) return begin(h, box, note, phone, back)
            // 맡길 실행기가 없으면 내보내지 않는다
            if (!box.stopping() && scheduler.pick(Wire.addressKey(box.entry.address)) == null) return StartResult.Limit(FULL_TEXT)
            box.turnedOff = false
            before = holds
            holds.filter { askLeave(h, it) }
        }
        val until = System.nanoTime() + TAKE_WAIT_MS * 1_000_000
        for (p in told) p.gone.await(until - System.nanoTime(), TimeUnit.NANOSECONDS)
        synchronized(h) {
            if (shuttingDown) return StartResult.Limit(FULL_TEXT)
            // 기다리는 사이 바뀐 것이 있을 수 있어 처음부터 다시 본다 (다른 화면이 켰거나, 서버를 지웠거나, 기간이 끝났거나)
            val holds = when (val r = prepare(h, member, id, force, take = true, phone)) {
                is Prepared.Answer -> return r.result
                is Prepared.Go -> r.holds
            }
            val box = h.boxes.getValue(id)
            if (box.turnedOff) return StartResult.Bad("그 사이 끊기를 눌러 시작하지 않았습니다")
            holds.firstOrNull { !it.phone && it !in before }?.let { return inUse(it) }
            holds.forEach { dropHold(h, it) }
            return begin(h, box, note, phone, back)
        }
    }

    /** [start] 의 앞부분: 바로 답할 것이 있거나([Answer]), 켜도 된다([Go] — 먼저 내보낼 게임·폰들) */
    private sealed class Prepared {
        class Answer(val result: StartResult) : Prepared()
        class Go(val holds: List<Playing>) : Prepared()
    }

    /** hub 잠금 안에서 부른다. [phone] = 켜 달라고 한 폰 */
    private fun prepare(h: MemberHub, member: MemberRec, id: String, force: Boolean, take: Boolean, phone: String?): Prepared {
        val box = h.boxes[id] ?: return Prepared.Answer(StartResult.NotFound)
        if (box.status.state.isActive() && !box.stopping() && usable(member.id).active && box.entry.address.isNotBlank()) {
            // 이미 잠수 중(자리를 기다리는 중 포함): 폰이면 들어온다. 요청한 쪽 화면이 지금 상태로 맞춰지도록 한 번 더 알린다
            if (phone != null) setPhones(h, id, phonesIn(h, id) + phone)
            tellAgain(h, box)
            return Prepared.Answer(StartResult.Ok)
        }
        startBlock(h, member, box, force, take)?.let { return Prepared.Answer(it.result) }
        return Prepared.Go(onSeat(h, box).filter { it.inside })
    }

    private fun inUse(p: Playing) = StartResult.InUse(if (p.phone) "app" else "game", p.label, canForce = false, canTake = true)

    /**
     * hub 잠금 안에서 부른다. 바로 켜거나, 아직 끊는 중이면 다 끊긴 뒤에 켜게 해 둔다 ([restartStopped]).
     * 새로 켜면 켠 폰([phone])만 들어와 있고, 켜 두었던(켜려던) 것이면 그 폰이 더해진다. [back] 이면 들어와 있던 폰 그대로
     */
    private fun begin(h: MemberHub, box: SessionBox, note: String?, phone: String?, back: Boolean): StartResult {
        val id = box.entry.id
        val phones = if (back) null else (if (holding(h, box)) phonesIn(h, id) else emptyList()) + listOfNotNull(phone)
        if (box.stopping()) {
            if (phones != null) setPhones(h, id, phones)
            box.restart = true
            tellAgain(h, box)
            return StartResult.Ok
        }
        return if (launch(h, box, note, phones)) StartResult.Ok else StartResult.Limit(FULL_TEXT)
    }

    /** 이 클라우드 잠수에 들어와 있는 폰들 (토큰 해시, 들어온 순서). 로그아웃한 폰은 세지 않는다 */
    private fun phonesIn(h: MemberHub, id: String): List<String> {
        val sf = store.servers(h.memberId)
        return synchronized(sf) { sf.phones[id].orEmpty().filter { store.tokenOf(it)?.memberId == h.memberId } }
    }

    /** hub 잠금 안에서 부른다. 들어와 있는 폰을 바꾸고, 달라졌으면 저장하고 화면들에 알린다 */
    private fun setPhones(h: MemberHub, id: String, phones: List<String>) {
        val now = LinkedHashSet(phones)
        val sf = store.servers(h.memberId)
        synchronized(sf) {
            if (sf.phones[id].orEmpty() == now) return
            sf.phones[id] = now
        }
        store.saveServers(h.memberId)
        publish(h, "phones", jsonOf("sid" to id, "phones" to phonesJson(h, id)))
    }

    private fun phonesJson(h: MemberHub, id: String): JsonArray {
        val out = JsonArray()
        for (hash in phonesIn(h, id)) store.tokenOf(hash)?.let { out.add(jsonOf("id" to hash.take(12), "label" to it.label)) }
        return out
    }

    private fun tellAgain(h: MemberHub, box: SessionBox) {
        publish(h, "status", jsonOf("sid" to box.entry.id, "status" to Wire.status(box.status)))
        controlStatus(h, box, again = true)
    }

    /** hub 잠금 안에서 1초마다 부른다. 끊는 중에 다시 켜라고 한 잠수가 다 끊겼으면 켠다 */
    private fun restartStopped(h: MemberHub, box: SessionBox) {
        if (!box.restart || box.status.state.isActive()) return
        box.restart = false
        val block = startBlock(h, store.member(h.memberId) ?: return, box, force = false)
        if (block == null && launch(h, box, null)) return
        addLine(h, box, LogLine(System.currentTimeMillis(), LogLine.Kind.ERROR, ChatText.of(block?.let { refusal(it.result) } ?: FULL_TEXT)))
        controlStatus(h, box)
    }

    // ------------------------------------------------------------ 게임에서 플레이 중 (3.10.0), 폰에서 잠수 중 (3.11.0)
    // 한 자리(같은 계정·같은 주소)에는 클라우드·게임·폰 가운데 하나만 들어간다. 게임은 늘 이기고, 클라우드와 폰은 나중에 켠 쪽이 이긴다.
    // 게임에 자리를 내준 폰은 끝난 것이 아니라 쉰다([Rest]) — 게임이 나가면 다시 들어간다.

    /** hub 잠금 안에서 부른다. 이 자리에 들어가 있는 게임과 폰들 (쉬는 폰도) */
    private fun onSeat(h: MemberHub, account: String?, key: String): List<Playing> =
        h.games.live(System.currentTimeMillis()).filter { it.account == account && it.key == key }

    /** 이 서버의 자리에 있는 것들. 들어간 뒤에 그 서버의 주소나 계정을 고쳤어도 그 서버의 것이다 */
    private fun onSeat(h: MemberHub, box: SessionBox): List<Playing> {
        val key = Wire.addressKey(box.entry.address)
        return h.games.live(System.currentTimeMillis()).filter { it.sid == box.entry.id || it.account == box.account && it.key == key }
    }

    /** hub 잠금 안에서 부른다. 이 자리를 쓰는 서버 항목들 (같은 서버를 두 번 넣어 두었을 수 있다) */
    private fun seatBoxes(h: MemberHub, account: String?, key: String): List<SessionBox> =
        h.boxes.values.filter { it.account == account && Wire.addressKey(it.entry.address) == key }

    /** hub 잠금 안에서 부른다. 이 자리의 잠수를 사람이 껐는지 적어 둔다 ([turnedOff]) */
    private fun turned(h: MemberHub, account: String?, key: String, off: Boolean) {
        for (b in seatBoxes(h, account, key)) b.turnedOff = off
    }

    /** 게임에서 나와 저절로 되돌리려는 잠수를 그 사이 사람이 껐는지 */
    fun turnedOff(memberId: String, id: String): Boolean {
        val h = hub(memberId)
        return synchronized(h) { h.boxes[id]?.turnedOff == true }
    }

    /** 그 게임(폰)에 이 서버에서 나가라고 알린다. 소식 연결이 없으면 false */
    private fun askLeave(h: MemberHub, p: Playing): Boolean = if (p.phone) tellPhone(h, p, "start") else askGame(h, p.device, p.run, p.sid)

    private fun askGame(h: MemberHub, device: String, run: String, sid: String): Boolean {
        val to = h.controls.filter { it.tokenHash == device && it.run == run && !it.closed }
        for (s in to) s.offer(Event("takeover", jsonOf("sid" to sid).toString()))
        return to.isNotEmpty()
    }

    /**
     * 폰에 알린다. [by] = 나가야 하는 까닭: game 게임이 들어온다(쉰다) · start 클라우드나 다른 폰이 이어받았다 · stop 누가 껐다 ·
     * end 게임은 끝났고 잠수를 다시 켜지 않는다. null 이면 다시 들어가도 된다는 소식(resume).
     * 폰은 잠수가 여럿이어도 소식 연결이 하나라 어느 잠수인지([Playing.run]) 함께 보낸다
     */
    private fun tellPhone(h: MemberHub, p: Playing, by: String?): Boolean {
        val to = h.controls.filter { it.tokenHash == p.device && !it.closed }
        val e = Event(if (by != null) "takeover" else "resume", jsonOf("sid" to p.sid, "run" to p.run, "by" to by).toString())
        for (s in to) s.offer(e)
        return to.isNotEmpty()
    }

    /** hub 잠금 안에서 부른다. 자리에서 뺀다. 소식을 못 들은 쪽이 아직 들어가 있다고 알려 오면 얼마 동안은 나가라고 답한다 */
    private fun dropHold(h: MemberHub, p: Playing) {
        h.games.drop(p)
        h.games.markYielded(p.run, p.sid, System.currentTimeMillis() + if (p.phone) PHONE_YIELD_MS else YIELD_MS)
    }

    private fun sendOut(h: MemberHub, p: Playing, by: String) {
        tellPhone(h, p, by)
        dropHold(h, p)
    }

    /**
     * 게임이 [sid] 서버에 들어가 있다고 알려 왔다 (있는 동안 1분마다 다시). 게임이 이긴다: 같은 계정으로 그 서버에 켜 두었거나 켜려던 잠수를 모두 끊고,
     * 폰은 쉬게 한다. 다만 잠수가 이어받았는데도 나가지 않은 게임이면 듣지 않고 다시 나가라고 한다 ([YIELD_MS] 동안). 없는 서버면 null
     */
    fun playing(memberId: String, token: TokenRec, run: String, sid: String): PlayReply? {
        val h = hub(memberId)
        val now = System.currentTimeMillis()
        synchronized(h) {
            val box = h.boxes[sid] ?: return null
            if (h.games.yielded(run, sid, now)) {
                askGame(h, token.hash, run, sid)
                return PlayReply(took = false, leave = true)
            }
            // 같은 PC 에서 튕긴 뒤 다시 켠 게임(새 번호)은 앞의 것을 대신한다 (한 계정은 한 서버에 둘이 들어갈 수 없다)
            for (p in onSeat(h, box)) if (!p.phone && p.device == token.hash && p.run != run) h.games.drop(p)
            val changed = h.games.enter(token.hash, run, token.label, sid, box.account, box.entry.address, now)
            val me = h.games.find(token.hash, run, now)!!
            val seat = onSeat(h, me.account, me.key)
            val boxes = seatBoxes(h, me.account, me.key)
            h.games.inherit(boxes.map { it.entry.id }, token.hash, run, now)
            val rested = restPhones(h, seat, token.hash, run)
            if (rested) h.games.markTook(sid, token.hash, run)
            // 게임이 들어와 있으면 폰은 답이 없어도(인터넷이 끊김) 나온 것이다
            for (p in seat) p.rest?.out = true
            var took = rested
            for (b in boxes) {
                giveWay(h, b, token.hash, run)
                took = took || h.games.took(b.entry.id, run)
            }
            if (changed || rested) seatsChanged(h)
            return PlayReply(took, leave = false)
        }
    }

    /** 게임이나 폰이 서버에서 나왔다 */
    fun notPlaying(memberId: String, token: TokenRec, run: String) {
        val h = hub(memberId)
        synchronized(h) {
            // 게임이 끝나기를 기다리던 폰을 사람이 껐다
            h.games.find(token.hash, run, System.currentTimeMillis())?.let { if (it.rest != null) turned(h, it.account, it.key, off = true) }
            if (h.games.leave(token.hash, run)) seatsChanged(h)
        }
    }

    /**
     * hub 잠금 안에서 부른다. 게임([device]·[run])이 들어왔거나 들어가려고 해서 이 잠수를 끊는다. 켜 둔 것이었으면 "이 게임이 이어받았다"고 적어 둔다.
     * 게임이 알리기 전에 마인크래프트 서버가 먼저 잠수를 튕겨 냈어도 마찬가지다 — 그 표시(duplicateAt)는 내 게임 때문이라 지운다.
     * [run] 이 없으면 폰이 이어받는 것이다
     */
    private fun giveWay(h: MemberHub, box: SessionBox, device: String, run: String?) {
        val kicked = System.currentTimeMillis() - box.duplicateAt < KICKED_MS
        box.duplicateAt = 0
        val on = holding(h, box)
        if (on) {
            addLine(h, box, LogLine(System.currentTimeMillis(), LogLine.Kind.SYSTEM, ChatText.of("${if (run != null) "게임" else "폰"}에서 이어받아 잠수를 끊었습니다")))
            stopBox(h, box)
        }
        if (run != null && (on || kicked)) h.games.markTook(box.entry.id, device, run)
    }

    /** 클라우드가 이 자리를 쓰고 있는지 (사용자가 이미 끊는 중이던 것은 아니다) */
    private fun holding(h: MemberHub, box: SessionBox): Boolean = wanted(h, box) && (box.restart || !box.stopping())

    /** hub 잠금 안에서 부른다. 게임([device]·[run])이 [seat] 의 자리에 들어왔거나 들어가려고 한다: 폰은 쉬게 한다. 폰이 있었으면 true */
    private fun restPhones(h: MemberHub, seat: List<Playing>, device: String, run: String): Boolean {
        val now = System.currentTimeMillis()
        val phones = seat.filter { it.phone }
        for (p in phones) {
            val rest = p.rest
            if (rest != null) {
                rest.hold(device, run, now)
            } else {
                p.rest = Rest(device, run, now)
                tellPhone(h, p, "game")
            }
        }
        return phones.isNotEmpty()
    }

    /**
     * 폰이 [sid] 서버에 들어가려 하거나, 들어가 있다고(1분마다) 알려 왔다 (3.11.0). 없는 서버면 null.
     * [take] = 그 자리의 클라우드·게임·다른 폰을 내보내고 들어간다 — 나왔다는 답을 [TAKE_WAIT_MS] 까지 (회원 잠금 밖에서) 기다린다.
     * 그 사이 사람이 끊기를 눌렀거나 게임이 들어왔으면 들어가지 않는다.
     * [resting] = 게임에 자리를 비켜 주고 쉬는 중이다
     */
    fun phone(memberId: String, token: TokenRec, run: String, sid: String, take: Boolean, resting: Boolean): SeatReply? {
        val h = hub(memberId)
        fun mine(p: Playing) = p.phone && p.device == token.hash && p.sid == sid
        val before: List<Playing>
        val (boxes, told) = synchronized(h) {
            val box = h.boxes[sid] ?: return null
            if (!take) return phoneReport(h, box, token, run, resting)
            box.turnedOff = false
            val boxes = seatBoxes(h, box.account, Wire.addressKey(box.entry.address))
            boxes.forEach { giveWay(h, it, token.hash, null) }
            before = onSeat(h, box)
            boxes to before.filter { it.inside && !mine(it) && askLeave(h, it) }
        }
        val until = System.nanoTime() + TAKE_WAIT_MS * 1_000_000
        for (p in told) p.gone.await(until - System.nanoTime(), TimeUnit.NANOSECONDS)
        while (boxes.any { it.status.state.isActive() } && System.nanoTime() < until) Thread.sleep(50)
        synchronized(h) {
            val box = h.boxes[sid] ?: return null
            if (box.turnedOff) return SeatReply(leave = true, rest = false)
            onSeat(h, box).firstOrNull { !it.phone && it !in before }?.let { return SeatReply(leave = true, rest = false, holder = "game", label = it.label) }
            // 기다리는 사이 다른 화면이 켠 것이 있어도 내보낸다
            for (b in seatBoxes(h, box.account, Wire.addressKey(box.entry.address))) giveWay(h, b, token.hash, null)
            for (p in onSeat(h, box)) if (!mine(p) && !p.phone) dropHold(h, p)
            h.games.forgetYielded(run, sid)
            enterPhone(h, box, token, run).rest = null
            seatsChanged(h)
            return SeatReply(leave = false, rest = false)
        }
    }

    /** hub 잠금 안에서 부른다. 이 폰이 자리에 들어간다. 그 자리의 다른 폰은(게임이 끝나기를 기다리던 것도) 이 폰이 대신하고, 클라우드 잠수에 들어와 있던 폰도 이제 없다 */
    private fun enterPhone(h: MemberHub, box: SessionBox, token: TokenRec, run: String): Playing {
        val now = System.currentTimeMillis()
        val sid = box.entry.id
        for (p in onSeat(h, box)) if (p.phone && !(p.device == token.hash && p.sid == sid)) sendOut(h, p, "start")
        for (b in seatBoxes(h, box.account, Wire.addressKey(box.entry.address))) setPhones(h, b.entry.id, emptyList())
        h.games.enter(token.hash, run, token.label, sid, box.account, box.entry.address, now, phone = true)
        turned(h, box.account, Wire.addressKey(box.entry.address), off = false)
        return h.games.find(token.hash, run, now)!!
    }

    /** hub 잠금 안에서 부른다. [phone] 의 이어받지 않는 쪽: 자리가 비어 있으면 들어가도(있어도) 된다고, 아니면 누가 있는지 답한다 */
    private fun phoneReport(h: MemberHub, box: SessionBox, token: TokenRec, run: String, resting: Boolean): SeatReply {
        val now = System.currentTimeMillis()
        val sid = box.entry.id
        val mine = h.games.find(token.hash, run, now)?.takeIf { it.sid == sid }
        val account = if (mine != null) mine.account else box.account
        val key = mine?.key ?: Wire.addressKey(box.entry.address)
        // 같은 폰의 앞 번호(앱이 다시 켜졌다)는 이번 것이 대신한다
        val others = onSeat(h, account, key).filter { it !== mine && it.inside && !(it.phone && it.device == token.hash && it.sid == sid) }
        val game = others.firstOrNull { !it.phone }
        val phone = others.firstOrNull { it.phone }
        val holder = when {
            seatBoxes(h, account, key).any { holding(h, it) } -> "cloud" to "클라우드"
            phone != null -> "app" to phone.label
            // 게임이 끝나기를 기다릴 수 있는 것은 들어가 있던 폰과, 쉬겠다고 한 폰뿐이다
            game != null && mine == null && !resting -> "game" to game.label
            else -> null
        }
        if (holder != null || h.games.yielded(run, sid, now)) {
            if (mine != null) {
                h.games.drop(mine)
                seatsChanged(h)
            }
            return SeatReply(leave = true, rest = false, holder = holder?.first, label = holder?.second)
        }
        if (mine == null) {
            val p = enterPhone(h, box, token, run)
            // 쉬는 중이라는데 모르는 번호: 우리 서버를 다시 켰다. 게임이 다시 알려 올 때까지 잠깐 기다리게 한다 (Rest.next)
            if (resting) p.rest = Rest(game?.device, game?.run, now).also { it.out = true }
            seatsChanged(h)
            return SeatReply(leave = false, rest = resting)
        }
        mine.seenAt = now
        val r = mine.rest ?: return SeatReply(leave = false, rest = false)
        val out = resting || game != null
        if (r.out != out) {
            r.out = out
            seatsChanged(h)
        }
        return SeatReply(leave = false, rest = true)
    }

    /**
     * 게임이 나온 뒤 잠수를 다시 켜 달라고 했다: 이 자리를 비켜 준 폰이 쉬고 있으면 클라우드를 켜지 않고 폰을 다시 들여보낸다.
     * 이 자리가 폰의 것이면 true
     */
    fun phoneBack(memberId: String, id: String): Boolean {
        val h = hub(memberId)
        synchronized(h) {
            val seat = onSeat(h, h.boxes[id] ?: return false)
            val phone = seat.firstOrNull { it.phone } ?: return false
            if (seat.any { !it.phone }) return false
            if (phone.rest != null) phoneResume(h, phone)
            return true
        }
    }

    private fun phoneResume(h: MemberHub, p: Playing) {
        p.rest = null
        h.games.started(p.sid)
        tellPhone(h, p, null)
        seatsChanged(h)
    }

    /** hub 잠금 안에서 1초마다 부른다. 쉬는 폰을 다시 들여보내거나, 게임이 끝났는데 잠수를 다시 켜지 않으면 그만두게 한다 */
    private fun checkResting(h: MemberHub) {
        val now = System.currentTimeMillis()
        for (p in h.games.live(now)) {
            val r = p.rest ?: continue
            val online = h.controls.any { !it.closed && it.run != null && r.waitsFor(it.tokenHash, it.run) }
            when (r.next(now, onSeat(h, p.account, p.key).firstOrNull { !it.phone }, online)) {
                Rest.Next.WAIT -> {}
                Rest.Next.RESUME -> phoneResume(h, p)
                Rest.Next.END -> {
                    sendOut(h, p, "end")
                    seatsChanged(h)
                }
            }
        }
    }

    /** 시작할 수 없는 이유. [noRoom] = 지금 자리가 없을 뿐이라 기다리면 풀릴 수 있는 것 */
    private class StartBlock(val result: StartResult, val noRoom: Boolean = false)

    /**
     * hub 잠금 안에서 부른다. 이 잠수를 지금 시작해도 되는지 확인한다 (되면 null). 직접 시작·이어서 접속·다시 배정이 같이 쓴다.
     * [take] = 게임이나 폰이 들어가 있는 것은 이유로 치지 않는다
     */
    private fun startBlock(h: MemberHub, member: MemberRec, box: SessionBox, force: Boolean, take: Boolean = false): StartBlock? {
        val allow = usable(member.id)
        if (!allow.active) return StartBlock(StartResult.NotLicensed(if (allow.source == "suspended") allow.reason.orEmpty() else null))
        // 이 서버에서 쓸 계정: 골라 두었고 아직 이 회원 것이어야 한다
        val acc = box.account?.let { store.account(it) }?.takeIf { it.memberId == member.id }
            ?: return StartBlock(StartResult.Bad("이 서버에서 쓸 마인크래프트 계정을 서버 설정에서 골라 주세요"))
        if (acc.auth == null && !acc.dev) {
            return StartBlock(StartResult.Bad("${acc.name} 계정의 로그인 정보가 없습니다. 계정 창의 [계정 추가]에서 같은 계정으로 다시 로그인해 주세요"))
        }
        if (box.entry.address.isBlank()) return StartBlock(StartResult.Bad("서버 주소를 먼저 입력해 주세요"))
        if (!config.allows(box.entry.address)) return StartBlock(StartResult.Bad(onlyText(config.allowedTargets.orEmpty())))
        val key = Wire.addressKey(box.entry.address)
        // 같은 서버에 이 계정이 이미 들어가 있으면 시작하지 않는다 (서로 튕겨 내는 것을 막음)
        h.boxes.values.firstOrNull { it !== box && it.status.state.isActive() && it.account == acc.uuid && Wire.addressKey(it.entry.address) == key }
            ?.let { return StartBlock(StartResult.InUse("cloud", "클라우드 (${it.entry.name.ifBlank { it.entry.address }})", canForce = false)) }
        if (!force && box.duplicateAt > 0 && System.currentTimeMillis() - box.duplicateAt < OTHER_HOLD_MS) {
            return StartBlock(StartResult.InUse("other", "다른 클라이언트(PC 게임 등)", canForce = true))
        }
        val mine = h.boxes.values.count { it !== box && it.status.state.isActive() }
        val limit = sessionLimit(allow)
        if (mine >= limit) {
            return StartBlock(StartResult.Limit("동시에 잠수할 수 있는 서버는 ${limit}개까지입니다. 다른 서버를 끊고 다시 시도해 주세요"))
        }
        // 같은 마인크래프트 서버에 넣는 계정 수는 회원마다 센다 (3.6.4 — 다른 회원의 잠수는 세지 않는다). 자리를 기다리는 것도 센다
        val perMember = config.maxAccountsPerTarget
        if (perMember > 0 && h.boxes.values.count { it !== box && it.status.state.isActive() && Wire.addressKey(it.entry.address) == key } >= perMember) {
            return StartBlock(StartResult.Limit(memberSeatsText(perMember)))
        }
        // 끊는 중인 잠수를 다시 켤 때는 자기 자리를 빼고 센다
        val self = if (box.activeKey != null) 1 else 0
        if (activeCount() - self >= config.maxActiveSessions) return StartBlock(StartResult.Limit(FULL_TEXT), noRoom = true)
        // targetLimits 에 적은 서버만 클라우드 전체 상한 (같은 IP 규칙이 엄한 서버). 접속용 서버를 늘려도 이 합계는 늘지 않는다 (전체 기준)
        val total = config.targetLimits[key] ?: 0
        if (total > 0 && (activeByKey[key]?.get() ?: 0) - (if (box.activeKey == key) 1 else 0) >= total) {
            return StartBlock(StartResult.Limit(fullSeatsText(total)), noRoom = true)
        }
        // 게임·폰이 들어가 있는지는 맨 끝에: 켤 수 없는 다른 이유가 있으면 "그쪽을 끊을까요" 를 묻지 않게 (쉬는 폰은 막지 않는다)
        if (!take) onSeat(h, box).filter { it.inside }.minByOrNull { it.phone }?.let { return StartBlock(inUse(it)) }
        return null
    }

    /** hub 잠금 안에서 부른다 (startBlock 이 계정을 확인한 뒤). 맡길 실행기(자리)가 없으면 false (상태는 바꾸지 않는다). [phones] = 이제 들어와 있을 폰들 (null 이면 그대로) */
    private fun launch(h: MemberHub, box: SessionBox, note: String?, phones: List<String>? = null): Boolean {
        // 이번 실행은 시작할 때의 계정으로 끝까지 접속한다 (도중에 서버 설정의 계정이 바뀌어도 다시 시작할 때까지)
        val uuid = box.account!!
        val id = box.entry.id
        val runner = scheduler.pick(Wire.addressKey(box.entry.address)) ?: return false
        val gen = Any()
        box.gen = gen
        box.run?.shutdown()
        box.run = null
        box.restart = false
        box.duplicateAt = 0
        box.packs.clear()
        box.packTried.clear()
        box.players = PlayerList.EMPTY
        box.vitals = null
        box.menu = null
        box.inventory = Inventory.EMPTY
        publish(h, "players", jsonOf("sid" to id).also { it.add("players", playersJson(PlayerList.EMPTY)) })
        publish(h, "vitals", jsonOf("sid" to id, "vitals" to Wire.vitals(null)))
        publish(h, "menu", jsonOf("sid" to id, "menu" to Wire.menu(null)))
        windowNews(h, box, box.window.offer(null, clock()))

        fun mine(block: () -> Unit) {
            if (shuttingDown) return
            synchronized(h) { if (box.gen === gen) block() }
        }

        val listener = object : SessionListener {
            override fun onStatus(status: SessionStatus) = mine { setStatus(h, box, status) }
            override fun onLine(line: LogLine) = mine {
                if (addLine(h, box, line) && line.kind == LogLine.Kind.CHAT) pushWhisper(h, box, line)
            }
            override fun onPlayers(list: PlayerList) = mine { box.players = list; box.playersDirty = true }
            override fun onVitals(vitals: Vitals?) = mine { box.vitals = vitals; box.vitalsDirty = true }
            override fun onInventory(inventory: Inventory) = mine { box.inventory = inventory; box.inventoryDirty = true }
            override fun onMenu(menu: Menu?) = mine {
                box.menu = menu
                publish(h, "menu", jsonOf("sid" to id, "menu" to Wire.menu(menu)))
            }
            override fun onWindow(window: ServerWindow?) = mine { windowNews(h, box, box.window.offer(window, clock())) }
            override fun onDeath(death: DeathInfo) = mine {
                box.death = death
                publish(h, "death", jsonOf("sid" to id, "death" to Wire.death(death)))
                push?.send(h.memberId, phonesIn(h, id), PushNote("death", id, box.entry.name, death = death, atMs = death.atMs)) { it.death }
            }
            override fun onResourcePack(url: String, hash: String) = mine {
                // 지금 보이는 것과 같은 팩을 다시 보내면 아무것도 안 한다 (받는 동안 다시 보내도 받기·알림은 한 번)
                if (url.startsWith("http") && box.packs[url] != hash && (box.packs.size < 8 || url in box.packs)) {
                    val pair = url + "\n" + hash
                    val fresh = pair !in box.packTried
                    // 한 접속에서 받게 하는 팩은 MAX_RUN_PACKS 개까지 — 넘는 것은 받지도 보이지도 않는다
                    if (!fresh || box.packTried.size < MAX_RUN_PACKS) {
                        // 이번 실행에서 처음 온 주소면 이미 받아 둔(또는 받지 못하는) 팩도 채팅 창에 한 줄 알린다
                        val first = url !in box.packs
                        box.packs[url] = hash
                        if (fresh) {
                            box.packTried += pair
                            requestPack(h, box, url, hash, announce = first)
                        }
                        publishPacks(h, box)
                    }
                }
            }
            override fun onDuplicateLogin() = mine { box.duplicateAt = System.currentTimeMillis() }
            // 서버 창의 주소 열기·복사 버튼 → 그 서버를 보고 있는 웹 화면이 묻고 한다 (남겨 두지 않음 — 화면을 닫아 두었으면 사라짐)
            override fun onDialogAction(action: String, value: String) = mine {
                if (action == "open_url" || action == "copy_to_clipboard") publish(h, "dialogAction", jsonOf("sid" to id, "action" to action, "value" to value))
            }
        }
        val hooks = object : LaunchHooks {
            override fun credentials(forceRefresh: Boolean): JoinCredentials {
                // 지금 돌고 있는 실행에만 준다 (끊었거나 다른 곳으로 옮긴 잠수를 맡았던 접속용 서버가 토큰을 계속 받아 가지 못하게).
                // 회원 잠금을 잡고 확인한다: 시작 직후에는 "준비 중" 상태가 적히기 전일 수 있다
                val live = synchronized(h) { box.gen === gen && box.status.state.isActive() }
                if (!live) throw AuthException("이미 끝난 잠수입니다", needsRelogin = false)
                return auth.credentials(uuid, h.memberId, forceRefresh)
            }
            override fun claimTarget(connectHost: String, connectPort: Int) {
                if (box.gen === gen) claimIp(h, box, gen, "$connectHost:$connectPort")
            }
            override fun motion(m: Motion) {
                // 초당 10번까지 오므로 회원 잠금을 잡지 않는다 (앞 실행의 늦은 소식만 버린다)
                if (box.gen === gen) publishMotion(h, box, m)
            }
        }
        // 실행기가 바로 접속을 시작하지만, 그쪽 소식은 이 회원의 잠금이 풀린 뒤에야 처리되므로 아래 "준비 중" 이 먼저 나간다
        box.run = try {
            runner.launch(LaunchRequest(randomId(), uuid, box.entry), listener, hooks)
        } catch (e: IllegalStateException) {
            // 고른 직후에 그 접속용 서버의 연결이 끊긴 경우
            Log.w("${runner.id} 에 잠수를 맡기지 못했습니다", e)
            return false
        }
        box.runner = runner.id
        box.queued = false
        box.parked = false
        box.queueNote = null
        box.stopAsked = false
        h.games.started(id)
        turned(h, box.account, Wire.addressKey(box.entry.address), off = false)
        // 이 자리에서 게임이 끝나기를 기다리던 폰은 더 기다릴 것이 없다 (들어가 있던 폰은 켜기 전에 내보냈다)
        for (p in onSeat(h, box)) if (p.phone) sendOut(h, p, "start")
        lastLaunchAt = System.currentTimeMillis()
        Log.i("[배정] ${store.account(uuid)?.name ?: uuid.take(8)}/$id → ${runner.id}")
        if (phones != null) setPhones(h, id, phones)
        setStatus(h, box, SessionStatus(SessionState.PREPARING, "준비 중…"))
        if (note != null) addLine(h, box, LogLine(System.currentTimeMillis(), LogLine.Kind.SYSTEM, ChatText.of(note)))
        return true
    }

    /** hub 잠금 안에서 부른다 */
    private fun setStatus(h: MemberHub, box: SessionBox, status: SessionStatus) {
        val wasActive = box.status.state.isActive()
        box.status = status
        val active = status.state.isActive()
        if (!active || box.queued) {
            // 끊긴 뒤에 예전 체력·메뉴·접속자가 남아 보이지 않게
            box.vitals = null; box.vitalsDirty = true
            box.players = PlayerList.EMPTY; box.playersDirty = true
            if (box.menu != null) {
                box.menu = null
                publish(h, "menu", jsonOf("sid" to box.entry.id, "menu" to Wire.menu(null)))
            }
            windowNews(h, box, box.window.offer(null, clock()))
        }
        publish(h, "status", jsonOf("sid" to box.entry.id, "status" to Wire.status(status)))
        // 자리를 기다리는 동안은 실제 접속이 없으므로 세지 않는다 (이미 맞으면 아무것도 하지 않는다)
        countActive(box, active && !box.queued)
        if (wasActive != active) {
            // "잠수 중이어야 하는 서버" 표시 (서버 컴퓨터가 다시 켜지면 이어서 접속). 자리가 없어 멈춰 둔 것은 표시를 남긴다
            if (active) mark(h, box, true) else if (!box.parked) mark(h, box, false)
            publishPresence(h)
        }
        controlStatus(h, box)
    }

    /** "잠수 중이어야 하는 서버" 표시를 올리거나 내린다 */
    private fun mark(h: MemberHub, box: SessionBox, on: Boolean) {
        val sf = store.servers(h.memberId)
        val changed = synchronized(sf) { if (on) sf.running.add(box.entry.id) else sf.running.remove(box.entry.id) }
        if (!changed) return
        controlStatus(h, box)
        store.saveServers(h.memberId)
    }

    /**
     * hub 잠금 안에서 부른다. 차단한 사람의 채팅 줄은 보내지도, 버퍼·채팅 기록에 남기지도 않는다 (안내·오류 줄은 거르지 않음).
     * 쓴 사람은 줄 앞 [AUTHOR_SCAN] 자로만 판단한다 — 악의적인 서버가 보낸 수만 자짜리 줄 때문에 네트워크 스레드가 붙잡히지 않게 (3.3.0 검토 C1)
     */
    private fun addLine(h: MemberHub, box: SessionBox, line: LogLine): Boolean {
        val chat = if (line.kind == LogLine.Kind.CHAT) line.text.plain.take(AUTHOR_SCAN) else null
        if (chat != null && blockedBy(chat, h.blocked)) return false
        if (box.chatLog) chatLogs.append(h.memberId, box.entry.id, line.timeMs, line.kind, line.text.plain)
        val seq = h.nextSeq()
        var o = Wire.line(line, seq)
        o.addProperty("sid", box.entry.id)
        var json = o.toString()
        if (json.length > MAX_LINE_CHARS) {
            // 비정상적으로 긴 줄(수십만 글자)은 앞부분만 남긴다. 1,500줄씩 쌓아 두므로 그대로 두면 메모리를 다 쓴다
            val cut = LogLine(line.timeMs, line.kind, ChatText.of(line.text.plain.take(2000) + " … (너무 긴 줄이라 잘랐습니다)"))
            o = Wire.line(cut, seq)
            o.addProperty("sid", box.entry.id)
            json = o.toString()
        }
        // 채팅 글자는 쓴 사람 판단에만 쓰므로 받을 때 판단한 앞부분 그대로 (차단할 때 버퍼를 지우는 판단도 같은 글자로)
        box.lines.addLast(BufLine(seq, json, chat))
        while (box.lines.size > MAX_LINES) box.lines.removeFirst()
        if (h.subs.isNotEmpty()) {
            val e = Event("line", json, seq)
            for (s in h.subs) s.offer(e)
        }
        return true
    }

    /** 내게 온 귓말이면 폰으로 (3.15.0). 채팅 줄마다 부른다 → 받을 폰이 없는 서버(열쇠 없음)에서는 줄을 보지 않는다 */
    private fun pushWhisper(h: MemberHub, box: SessionBox, line: LogLine) {
        val p = push?.takeIf { it.on } ?: return
        val w = Whispers.read(line.text.plain, box.account?.let { store.account(it)?.name }) { name -> box.players.players.any { it.name.equals(name, ignoreCase = true) } } ?: return
        if (w.isFrom(h.blocked)) return // 줄만 보고는 쓴 사람을 못 알아본 모양
        p.send(h.memberId, phonesIn(h, box.entry.id), PushNote("whisper", box.entry.id, box.entry.name, w.from, w.text, atMs = line.timeMs)) { it.whisper }
    }

    /** 끊는다 — 이 자리에서 잠수 중인(쉬는) 폰도. [device]·[takeBy] = 그 게임(실행 번호)이 이 서버에 들어가려고 끊는 것 (3.10.0). 없는 서버면 false */
    fun stop(memberId: String, id: String, device: String? = null, takeBy: String? = null): Boolean {
        val h = hub(memberId)
        synchronized(h) {
            val box = h.boxes[id] ?: return false
            if (device == null || takeBy == null) {
                turnOff(h, box)
                val phones = onSeat(h, box).filter { it.phone }
                phones.forEach { sendOut(h, it, "stop") }
                if (phones.isNotEmpty()) seatsChanged(h)
            } else {
                // 이제 사람이 들어가려는 것이므로, 앞서 잠수가 이어받은 일로 내보내지 않는다
                h.games.forgetYielded(takeBy, id)
                giveWay(h, box, device, takeBy)
                if (restPhones(h, onSeat(h, box), device, takeBy)) h.games.markTook(id, device, takeBy)
            }
            return true
        }
    }

    /**
     * 폰([phone] = 토큰 해시) 하나가 클라우드 잠수에서 나간다 (3.12.0). 다른 폰이 들어와 있으면 그 폰만 빠지고, 마지막 폰이면 끈다. 들어와 있지 않은 폰이면 아무 일도 없다.
     * 켜져 있지 않으면(게임·폰이 나오기를 기다리는 시작, 이미 끄는 중) 끈다 → 기다리던 시작이 취소된다.
     * [stop] 과 달리 이 자리에서 직접 잠수하는 폰은 내보내지 않는다. 없는 서버면 false
     */
    fun leave(memberId: String, id: String, phone: String): Boolean {
        val h = hub(memberId)
        synchronized(h) {
            val box = h.boxes[id] ?: return false
            if (holding(h, box)) {
                val phones = phonesIn(h, id)
                if (phone !in phones) return true
                if (phones.size > 1) {
                    setPhones(h, id, phones - phone)
                    return true
                }
            }
            turnOff(h, box)
            return true
        }
    }

    /** hub 잠금 안에서 부른다. 사람이 이 자리의 잠수를 껐다 */
    private fun turnOff(h: MemberHub, box: SessionBox) {
        turned(h, box.account, Wire.addressKey(box.entry.address), off = true)
        stopBox(h, box)
    }

    /** hub 잠금 안에서 부른다. 이 잠수를 끊는다 (자리 대기·멈춰 둔 것·이어 가려던 것도) */
    private fun stopBox(h: MemberHub, box: SessionBox) {
        box.restart = false
        if (box.queued || box.parked) return halt(h, box, "꺼짐", null)
        val s = box.run
        if (s == null || !box.status.state.isActive()) {
            if (box.status.state != SessionState.STOPPED) setStatus(h, box, box.status.copy(state = SessionState.STOPPED, message = "꺼짐", onlineSinceMs = null))
            // 서버를 다시 켠 뒤 아직 이어 가지 않은 것이면 이어 가지 않게
            mark(h, box, false)
        } else {
            box.stopAsked = true
            s.stop()
        }
    }

    /** hub 잠금 안에서 부른다. 자리를 기다리거나 멈춰 둔 잠수를 완전히 멈춘다 (다시 켜도 이어서 접속하지 않는다) */
    private fun halt(h: MemberHub, box: SessionBox, message: String, line: LogLine.Kind?) {
        box.queued = false
        box.parked = false
        box.restart = false
        box.queueNote = null
        if (line != null) addLine(h, box, LogLine(System.currentTimeMillis(), line, ChatText.of(message)))
        setStatus(h, box, SessionStatus(SessionState.STOPPED, message, reconnectCount = box.status.reconnectCount, totalOnlineMs = box.status.totalOnlineMs))
        // 멈춰 둔 것은 이미 STOPPED 라서 위에서 표시가 내려가지 않는다
        mark(h, box, false)
    }

    // ------------------------------------------------------------ 접속용 서버·자리 대기

    /** hub 잠금 안에서 부른다. 자리를 기다리는 줄에 넣는다 ([notBefore] 전에는 시도하지 않는다) */
    private fun enqueue(h: MemberHub, box: SessionBox, notBefore: Long, message: String, note: String?) {
        box.parked = false
        box.restart = false
        box.stopAsked = false
        box.queued = true
        // 기다린 시간은 처음 시도할 수 있는 때부터 잰다
        box.queuedAt = notBefore
        box.notBefore = notBefore
        box.queueNote = note
        setStatus(h, box, SessionStatus(SessionState.WAITING_RECONNECT, message, nextAttemptAtMs = notBefore,
            reconnectCount = box.status.reconnectCount, totalOnlineMs = box.status.totalOnlineMs))
    }

    /** 접속용 서버가 붙었을 때: 자리가 없어 멈춰 둔 잠수를 다시 줄에 넣는다 */
    fun runnerAttached(runnerId: String) {
        if (shuttingDown) return
        val now = System.currentTimeMillis()
        for (h in hubs.values) {
            synchronized(h) {
                for (b in h.boxes.values) if (b.parked) enqueue(h, b, now, WAIT_ROOM_TEXT, "자리가 나서 이어서 접속합니다")
            }
        }
    }

    /**
     * 접속용 서버의 연결이 끊겼을 때 ([graceful] = 그쪽에서 끄면서 알려 옴). 거기서 돌던 잠수를 다른 곳에 다시 맡긴다.
     * 그쪽이 살아 있는데 연결만 끊긴 경우에는 그쪽도 연결이 끊긴 것을 알아채고(15초) 잠수를 끊을 때까지 기다린 뒤에 옮긴다
     * — 바로 옮기면 한 계정이 두 곳에서 접속해 서로 튕겨 낸다.
     */
    fun runnerLost(runnerId: String, graceful: Boolean) {
        // 본 서버를 끄는 중이면 그대로 둔다 ("잠수 중" 표시가 남아 있어 다시 켜면 이어서 접속한다)
        if (shuttingDown) return
        val now = System.currentTimeMillis()
        for (h in hubs.values) {
            synchronized(h) {
                for (b in h.boxes.values) {
                    if (b.runner != runnerId || b.run == null) continue
                    // 잠수 하나를 정리하다 오류가 나도(저장 실패 등) 나머지는 계속 정리한다 — 건너뛰면 실행기도 없이 "접속 중" 으로 남는다
                    try {
                        lostRun(h, b, graceful, now)
                    } catch (e: Exception) {
                        Log.w("[노드] 끊긴 잠수를 정리하지 못했습니다 (${h.memberId.take(8)}/${b.entry.id})", e)
                    }
                }
            }
        }
    }

    /** hub 잠금 안에서 부른다. 이 잠수를 돌리던 접속용 서버가 끊겼다 */
    private fun lostRun(h: MemberHub, b: SessionBox, graceful: Boolean, now: Long) {
        b.gen = null
        b.run = null
        moving.remove(b)
        if (!b.status.state.isActive()) return
        if (b.stopAsked && !b.restart) {
            // 끊으라고 시켰는데 그 말이 닿기 전에 연결이 끊겼다: 다른 곳에서 되살리지 않고 그대로 멈춘다
            halt(h, b, "연결을 끊었습니다", null)
            return
        }
        // 접속용 서버를 정상 종료(업데이트 등)한 것은 횟수에 세지 않는다
        if (!graceful && !b.replaces.tryUse(now)) {
            halt(h, b, "접속용 서버가 자주 끊겨 잠수를 멈췄습니다", LogLine.Kind.ERROR)
            return
        }
        val text = "접속용 서버 연결이 끊겨 다른 곳에서 다시 접속합니다"
        // 엔진이 재접속을 미루고 있었다면(모장 요청 제한 등) 그 시각보다 앞당기지 않는다
        val at = maxOf(if (graceful) now else now + REPLACE_DELAY_MS, b.status.nextAttemptAtMs ?: 0)
        addLine(h, b, LogLine(now, LogLine.Kind.SYSTEM, ChatText.of(text)))
        enqueue(h, b, at, text, "다른 접속용 서버에서 이어서 접속합니다")
    }

    /** 자리를 기다리는 잠수를 맡겨 본다 (1초마다). 한꺼번에 로그인하지 않게 [PLACE_GAP_MS] 에 하나씩만 시작한다 */
    private fun placeQueued() {
        val now = System.currentTimeMillis()
        if (now - lastLaunchAt < PLACE_GAP_MS) return
        val due = ArrayList<Pair<MemberHub, SessionBox>>()
        for (h in hubs.values) {
            synchronized(h) { for (b in h.boxes.values) if (b.queued && now >= b.notBefore) due.add(h to b) }
        }
        if (due.isEmpty()) return
        // 오래 기다린 것부터
        due.sortBy { it.second.notBefore }
        for ((h, b) in due) {
            val started = synchronized(h) {
                if (hubs[h.memberId] !== h || h.boxes[b.entry.id] !== b || !b.queued) return@synchronized false
                val member = store.member(h.memberId)
                if (member == null) {
                    b.queued = false
                    return@synchronized false
                }
                val block = startBlock(h, member, b, force = true)
                when {
                    block == null -> if (launch(h, b, b.queueNote)) return@synchronized true else waitRoom(h, b, now)
                    block.noRoom -> waitRoom(h, b, now)
                    else -> halt(h, b, refusal(block.result), LogLine.Kind.ERROR)
                }
                false
            }
            if (started) return
        }
    }

    /** hub 잠금 안에서 부른다. 지금은 자리가 없다: 조금 뒤 다시 보고, 너무 오래되면 멈춰 둔다 */
    private fun waitRoom(h: MemberHub, b: SessionBox, now: Long) {
        if (now - b.queuedAt > QUEUE_MAX_MS) {
            val text = "접속할 자리가 없어 멈췄습니다. 자리가 나면 이어서 접속합니다"
            b.queued = false
            b.parked = true
            addLine(h, b, LogLine(now, LogLine.Kind.ERROR, ChatText.of(text)))
            setStatus(h, b, SessionStatus(SessionState.STOPPED, text, reconnectCount = b.status.reconnectCount, totalOnlineMs = b.status.totalOnlineMs))
            return
        }
        b.notBefore = now + QUEUE_RETRY_MS
        setStatus(h, b, SessionStatus(SessionState.WAITING_RECONNECT, WAIT_ROOM_TEXT, nextAttemptAtMs = b.notBefore,
            reconnectCount = b.status.reconnectCount, totalOnlineMs = b.status.totalOnlineMs))
    }

    /** 기다리던 잠수를 시작할 수 없게 됐을 때 화면에 남길 문구 */
    private fun refusal(r: StartResult): String = when (r) {
        is StartResult.NotLicensed -> if (r.reason != null) "이용이 정지돼 클라우드 잠수를 멈췄습니다" else "이용 기간이 끝나 클라우드 잠수를 멈췄습니다"
        is StartResult.InUse -> "${r.label}에서 이 서버에 접속 중이라 클라우드 잠수를 멈췄습니다"
        is StartResult.Limit -> r.message
        is StartResult.Bad -> r.message
        else -> "잠수를 이어서 시작하지 못했습니다"
    }

    /** 회원의 잠수를 모두 끊는다 (이용 기간 끝·정지 등). [why] 는 채팅에 남길 안내 */
    fun stopAll(memberId: String, why: String?) {
        val h = hubs[memberId] ?: return
        synchronized(h) {
            for (b in h.boxes.values) {
                if (b.queued || b.parked) {
                    halt(h, b, why ?: "꺼짐", if (why != null) LogLine.Kind.ERROR else null)
                    continue
                }
                if (!b.status.state.isActive()) continue
                if (why != null) addLine(h, b, LogLine(System.currentTimeMillis(), LogLine.Kind.ERROR, ChatText.of(why)))
                b.restart = false
                b.stopAsked = true
                b.run?.stop()
            }
        }
    }

    /** 회원을 지울 때: 세션·기록·연결을 모두 정리한다 */
    fun dropMember(memberId: String) {
        activeSeen.remove(memberId)
        val h = hubs.remove(memberId)
        if (h != null) synchronized(h) {
            for (b in h.boxes.values) {
                b.gen = null
                b.run?.shutdown()
                b.run = null
                b.queued = false
                b.parked = false
                moving.remove(b)
                countActive(b, false)
            }
            for (s in h.subs + h.controls) goodbye(s, "logout")
            h.subs.clear()
            h.controls.clear()
            h.boxes.clear()
        }
        // 채팅 기록 (화면을 연 적이 없어 hub 가 없는 회원도 — 위에서 실행을 버려서 새 줄은 오지 않는다)
        chatLogs.deleteMember(memberId)
    }

    // ------------------------------------------------------------ 조작

    /** 채팅·명령어 보내기. 실패하면 이유를 돌려준다 */
    fun chat(memberId: String, id: String, text: String): String? {
        val clean = cleanChat(text)
        if (clean.isEmpty()) return "보낼 내용이 없습니다"
        if (clean.length > 256) return "한 번에 256자까지 보낼 수 있습니다"
        val h = hub(memberId)
        synchronized(h) {
            val box = h.boxes[id] ?: return "서버를 찾을 수 없습니다"
            val now = System.currentTimeMillis()
            while (box.sentAt.isNotEmpty() && now - box.sentAt.first() > 10_000) box.sentAt.removeFirst()
            if (box.sentAt.size >= 20) return "너무 빨리 보내고 있습니다. 잠시 뒤 다시 보내 주세요"
            if (box.status.state != SessionState.ONLINE || box.run?.sendChat(clean) != true) return "서버에 접속해 있을 때만 보낼 수 있습니다"
            box.sentAt.addLast(now)
            // 보낸 명령어만 채팅에 남긴다 (앱과 같음 — 일반 채팅은 서버가 돌려준 줄로 보여서, 남기면 두 번 보인다).
            // 비밀번호가 든 명령어(/login …)는 가려서 — 서버에는 그대로 보냈다
            if (clean.startsWith("/")) addLine(h, box, LogLine(now, LogLine.Kind.SYSTEM, ChatText.of("나: " + CommandPrivacy.mask(clean))))
            return null
        }
    }

    // ------------------------------------------------------------ 차단·채팅 기록 (3.3.0)

    /** 차단한 사람들 (넣은 순서) */
    fun blocks(memberId: String): List<BlockRec> {
        val sf = store.servers(memberId)
        return synchronized(sf) { sf.blocks.toList() }
    }

    /** 화면에 보내는 차단 목록 [{name, uuid}] */
    fun blocksJson(memberId: String): JsonArray {
        val out = JsonArray()
        for (b in blocks(memberId)) out.add(jsonOf("name" to b.name, "uuid" to orNull(b.uuid)))
        return out
    }

    /**
     * 차단한다 (이름은 대소문자를 가리지 않고 하나만 — 이미 있으면 그대로 두고 성공). 거절하면 "bad_name"·"limit".
     * 버퍼에 있던 그 사람의 채팅 줄도 빼고, 이 회원의 모든 화면에 blocks 소식을 보낸다 (화면도 그 줄을 지운다). 이미 적은 채팅 기록 파일은 그대로
     */
    fun addBlock(memberId: String, name: String, uuid: String?): String? {
        val clean = cleanBlockName(name) ?: return "bad_name"
        val h = hub(memberId)
        val sf = store.servers(memberId)
        synchronized(h) {
            synchronized(sf) {
                if (sf.blocks.any { it.name.equals(clean, ignoreCase = true) }) return null
                if (sf.blocks.size >= MAX_BLOCKS) return "limit"
                sf.blocks.add(BlockRec(clean, cleanBlockUuid(uuid), System.currentTimeMillis()))
                h.blocked = sf.blocks.map { it.name }
            }
            store.saveServers(memberId)
            for (b in h.boxes.values) b.lines.removeIf { it.chat != null && blockedBy(it.chat, listOf(clean)) }
            publish(h, "blocks", jsonOf("blocks" to blocksJson(memberId)))
        }
        return null
    }

    /** 차단을 푼다 (대소문자 무시, 없는 이름이어도 그대로 성공). 숨긴 줄은 돌아오지 않는다 */
    fun removeBlock(memberId: String, name: String) {
        val wanted = name.trim()
        val h = hub(memberId)
        val sf = store.servers(memberId)
        synchronized(h) {
            val changed = synchronized(sf) {
                val removed = sf.blocks.removeIf { it.name.equals(wanted, ignoreCase = true) }
                if (removed) h.blocked = sf.blocks.map { it.name }
                removed
            }
            if (!changed) return
            store.saveServers(memberId)
            publish(h, "blocks", jsonOf("blocks" to blocksJson(memberId)))
        }
    }

    // ------------------------------------------------------------ 리소스팩 그림 글자 (3.5.0)

    /** box.packs 차례대로 팩마다 상태. 그림 글자를 껐거나 [packs] 가 없으면 "off", [Packs] 가 아직 모르면 "loading" */
    private fun packsJson(b: SessionBox): JsonArray {
        val out = JsonArray()
        for ((url, hash) in b.packs) {
            val st = if (b.packGlyphs) packs?.state(url, hash) else null
            val state = when {
                !b.packGlyphs || packs == null -> "off"
                st == null -> "loading"
                else -> st.state
            }
            out.add(jsonOf("id" to Packs.id(url, hash), "url" to url, "hash" to hash, "state" to state,
                "glyphs" to st?.glyphs, "fonts" to st?.fonts, "note" to st?.note, "report" to st?.report, "gen" to st?.gen?.takeIf { it > 0 }))
        }
        return out
    }

    /** hub 잠금 안에서 부른다 */
    private fun publishPacks(h: MemberHub, b: SessionBox) = publish(h, "pack", jsonOf("sid" to b.entry.id, "packs" to packsJson(b)))

    /**
     * hub 잠금 안에서 부른다. 그림 글자가 켜져 있으면 그 팩을 받게 한다 (이미 받았으면 바로 ready).
     * [announce] = 바로 돌아온 ready·failed 를 채팅 창에 알릴지. 받기가 끝나면(done) 그 실행이 그대로이고 그 팩이 아직 있으면 늘 알린다
     */
    private fun requestPack(h: MemberHub, box: SessionBox, url: String, hash: String, announce: Boolean) {
        val p = packs ?: return
        if (!box.packGlyphs) return
        val gen = box.gen
        val st = p.request(h.memberId, url, hash) { done ->
            if (shuttingDown) return@request
            synchronized(h) {
                if (box.gen !== gen || box.packs[url] != hash || !box.packGlyphs || h.boxes[box.entry.id] !== box) return@request
                publishPacks(h, box)
                addLine(h, box, packLine(done))
            }
        }
        if (announce && st.state != "loading") addLine(h, box, packLine(st))
    }

    /** 앱의 SessionHub 와 같은 글 */
    private fun packLine(st: Packs.State): LogLine {
        val text = when {
            st.state == "ready" && st.glyphs > 0 -> "리소스팩 그림 글자 ${st.glyphs}개를 불러왔습니다"
            st.state == "ready" -> "이 서버의 리소스팩에는 그림 글자가 없습니다"
            else -> "리소스팩 그림 글자를 불러오지 못했습니다: ${st.note ?: "알 수 없는 오류"}"
        }
        return LogLine(System.currentTimeMillis(), LogLine.Kind.SYSTEM, ChatText.of(text))
    }

    /** 이 서버의 리소스팩 그림 글자를 켰는지 (없는 서버 false) */
    fun packGlyphsOn(memberId: String, id: String): Boolean {
        val h = hub(memberId)
        synchronized(h) { return h.boxes[id]?.packGlyphs ?: false }
    }

    /** 리소스팩 그림 글자를 켜거나 끈다. 켜면 이번(마지막) 접속의 팩을 다시 받게 하고, 끄면 소식만. 없는 서버면 false */
    fun setPackGlyphs(memberId: String, id: String, on: Boolean): Boolean {
        val h = hub(memberId)
        val sf = store.servers(memberId)
        synchronized(h) {
            val box = h.boxes[id] ?: return false
            if (box.packGlyphs == on) return true
            box.packGlyphs = on
            synchronized(sf) { if (on) sf.packOff.remove(id) else sf.packOff.add(id) }
            store.saveServers(memberId)
            if (on) for ((url, hash) in box.packs.entries.toList()) requestPack(h, box, url, hash, announce = false)
            publishPacks(h, box)
            publish(h, "entry", jsonOf("session" to boxJson(h, box)))
        }
        return true
    }

    /** 이 회원이 그 팩의 표·그림을 받아도 되는지: 그림 글자를 켠 이 회원의 서버가 이번(마지막) 접속에서 그 팩을 받았다 */
    fun packAllowed(memberId: String, packId: String): Boolean {
        val h = hub(memberId)
        synchronized(h) {
            return h.boxes.values.any { b -> b.packGlyphs && b.packs.entries.any { (url, hash) -> Packs.id(url, hash) == packId } }
        }
    }

    /** 지금 세션들이 쓰는 팩 id (캐시 정리에서 지우지 않을 것). 회원마다 따로 잠근다 */
    fun packsInUse(): Set<String> {
        val out = HashSet<String>()
        for (h in hubs.values) synchronized(h) { for (b in h.boxes.values) for ((url, hash) in b.packs) out.add(Packs.id(url, hash)) }
        return out
    }

    /** 이 서버의 채팅 기록을 켰는지 (없는 서버 null) */
    fun chatLogOn(memberId: String, id: String): Boolean? {
        val h = hub(memberId)
        synchronized(h) { return h.boxes[id]?.chatLog }
    }

    /** 채팅 기록을 켜거나 끈다 (끄면 그때부터 남기지 않고, 이미 남긴 파일은 그대로). 없는 서버면 false */
    fun setChatLog(memberId: String, id: String, on: Boolean): Boolean {
        val h = hub(memberId)
        val sf = store.servers(memberId)
        synchronized(h) {
            val box = h.boxes[id] ?: return false
            if (box.chatLog == on) return true
            box.chatLog = on
            synchronized(sf) { if (on) sf.chatLog.add(id) else sf.chatLog.remove(id) }
            store.saveServers(memberId)
        }
        return true
    }

    // ------------------------------------------------------------ 이동

    private fun position(b: SessionBox): Wire.Pos? {
        if (b.status.state != SessionState.ONLINE) return null
        return b.run?.position()
    }

    /** hub 잠금 안에서 부른다. 위치가 바뀌었으면 알린다 */
    private fun publishPos(h: MemberHub, b: SessionBox) {
        if (h.subs.isEmpty()) return
        val json = Wire.pos(position(b)).toString()
        if (json == b.lastPos) return
        b.lastPos = json
        publish(h, "pos", jsonOf("sid" to b.entry.id).also { it.add("pos", com.google.gson.JsonParser.parseString(json)) })
    }

    /** 손이 닿는 문 (접속 중일 때만). 실행기 하나의 오류가 주기 작업을 멈추지 않게 */
    private fun doorAimOf(b: SessionBox): String? = if (b.status.state != SessionState.ONLINE) null else try {
        b.run?.doorAim()
    } catch (t: Throwable) {
        null
    }

    /** hub 잠금 안에서 부른다. 손이 닿는 문이 바뀌었으면 알린다 */
    private fun publishDoor(h: MemberHub, b: SessionBox) {
        if (h.subs.isEmpty()) return
        val aim = doorAimOf(b)
        if (aim == b.lastDoor) return
        b.lastDoor = aim
        publish(h, "door", jsonOf("sid" to b.entry.id).also { it.add("door", aim?.let { a -> JsonPrimitive(a) } ?: JsonNull.INSTANCE) })
    }

    /** 지금 누를 NPC ([doorAimOf] 와 같음) */
    private fun npcAimOf(b: SessionBox): NpcRef? = if (b.status.state != SessionState.ONLINE) null else try {
        b.run?.npcAim()
    } catch (t: Throwable) {
        null
    }

    /** hub 잠금 안에서 부른다. 지금 누를 NPC 가 바뀌었으면 알린다 */
    private fun publishNpc(h: MemberHub, b: SessionBox) {
        if (h.subs.isEmpty()) return
        val aim = npcAimOf(b)
        if (aim == b.lastNpc) return
        b.lastNpc = aim
        publish(h, "npc", jsonOf("sid" to b.entry.id).also { it.add("npc", aim?.json() ?: JsonNull.INSTANCE) })
    }

    /** hub 잠금 안에서 부른다. 서버 창 소식([WindowFeed] 가 내준 것 — 없으면 null)을 보낸다 */
    private fun windowNews(h: MemberHub, b: SessionBox, news: JsonElement?) {
        if (news != null) publish(h, "window", jsonOf("sid" to b.entry.id).also { it.add("window", news) })
        if (b.window.waiting) windowing[b] = h else windowing.remove(b)
    }

    /** 이 아이템의 버리기 잠금 열쇠 (종류 + 서버가 붙인 이름, 길면 해시) */
    private fun lockKeyOf(it: MenuItem): String = boundedLockKey(ItemNames.lockKey(it.itemId, it.name.plain))

    private fun lockKeys(memberId: String, id: String): Set<String> =
        store.servers(memberId).let { sf -> synchronized(sf) { sf.locks[id]?.toSet() ?: emptySet() } }

    /** 버리기 잠금 열쇠가 맞는 칸 번호들 (웹은 열쇠를 모르고 칸 번호로 안다) */
    private fun lockedSlots(memberId: String, b: SessionBox): JsonArray {
        val out = JsonArray()
        val keys = lockKeys(memberId, b.entry.id)
        if (keys.isEmpty()) return out
        for (it in b.inventory.slots) if (lockKeyOf(it) in keys) out.add(it.slot)
        return out
    }

    private fun inventoryEvent(h: MemberHub, b: SessionBox) =
        jsonOf("sid" to b.entry.id, "inventory" to Wire.inventory(b.inventory), "locked" to lockedSlots(h.memberId, b))

    /**
     * 이동 입력 (조이스틱 방향 + 점프). 실패하면 이유를 돌려준다.
     * 입력은 [MOVE_HOLD_MS] 동안만 유효하다 → 화면이 누르고 있는 동안 계속 다시 보내야 하고,
     * 브라우저를 닫거나 연결이 끊겨 "손 뗌"이 오지 않아도 캐릭터가 혼자 계속 걸어가지 않는다.
     */
    fun move(memberId: String, id: String, east: Float, south: Float, jump: Boolean, sneak: Boolean = false): String? {
        val h = hub(memberId)
        synchronized(h) {
            val box = h.boxes[id] ?: return "서버를 찾을 수 없습니다"
            val s = box.run
            if (s == null || box.status.state != SessionState.ONLINE) return "서버에 접속해 있을 때만 움직일 수 있습니다"
            val e = if (east.isFinite()) east.coerceIn(-1f, 1f) else 0f
            val so = if (south.isFinite()) south.coerceIn(-1f, 1f) else 0f
            // 웅크리기도 이동처럼: 켜 둔 동안 화면이 계속 다시 보내고, 소식이 끊기면 아래 moveTick 이 푼다
            val stop = e == 0f && so == 0f && !jump && !sneak
            if (!stop && s.position() == null) return "아직 움직일 수 없습니다 (주변 지형을 받는 중입니다. 잠시 뒤 다시 해 주세요)"
            s.setStick(e, so)
            s.setMovement(if (jump) 16 else 0)
            s.setSneak(sneak)
            if (stop) {
                box.moveUntil = 0
            } else {
                box.moveUntil = System.currentTimeMillis() + MOVE_HOLD_MS
                moving[box] = h
            }
            return null
        }
    }

    /** 입력 녹음 한 조각 (3.7.0): 화면이 먼저 걸은 그대로 실행기가 다시 걷는다. 실패하면 이유를 돌려준다 */
    fun steer(memberId: String, id: String, piece: TapePiece): String? {
        val h = hub(memberId)
        synchronized(h) {
            val box = h.boxes[id] ?: return "서버를 찾을 수 없습니다"
            val s = box.run
            if (s == null || box.status.state != SessionState.ONLINE) return "서버에 접속해 있을 때만 움직일 수 있습니다"
            if (s.position() == null) return "아직 움직일 수 없습니다 (주변 지형을 받는 중입니다. 잠시 뒤 다시 해 주세요)"
            s.steer(piece)
            box.moveUntil = System.currentTimeMillis() + MOVE_HOLD_MS
            moving[box] = h
            return null
        }
    }

    /** 0.25초마다: 움직이는 세션의 위치를 알리고, 입력이 끊긴 세션은 멈춘다 */
    private fun moveTick() {
        try {
            val now = System.currentTimeMillis()
            for ((box, h) in moving) {
                synchronized(h) {
                    // 녹음이 열려 있는 동안은 녹음이 몸을 움직인다. 닫히고 1.5초가 지나면 아래에서 남은 웅크리기까지 푼다
                    if (box.run?.steering() == true) box.moveUntil = now + MOVE_HOLD_MS
                    val stopped = now > box.moveUntil
                    if (stopped && box.moveUntil != MOVE_STOPPED) {
                        box.run?.setStick(0f, 0f)
                        box.run?.setMovement(0)
                        box.run?.setSneak(false)
                        box.moveUntil = MOVE_STOPPED
                    }
                    publishPos(h, box)
                    publishDoor(h, box)
                    publishNpc(h, box)
                    // 손을 뗀 뒤에도 몸이 미끄러지는(관성·공중) 동안은 0.25초마다 위치를 알린다. 위치가 그대로면(몸이 멈춤) 뺀다
                    val raw = position(box)
                    if (stopped && raw == box.moveRaw) moving.remove(box)
                    box.moveRaw = raw
                }
            }
            for ((box, h) in windowing) synchronized(h) { windowNews(h, box, box.window.next(clock())) }
        } catch (t: Throwable) {
            Log.w("이동 처리 오류", t)
        }
    }

    fun menuClick(memberId: String, id: String, slot: Int): Boolean {
        val h = hub(memberId)
        return synchronized(h) { h.boxes[id]?.run?.clickMenu(slot) ?: false }
    }

    /** 서버 창의 그림에서 누르기 (3.16.0). 답은 엔진의 sent·changed·closed (+ not_found·no_answer) */
    fun pressWindow(memberId: String, id: String, window: Int, rev: Int, k: Int): String {
        val h = hub(memberId)
        val run = synchronized(h) {
            val box = h.boxes[id] ?: return "not_found"
            if (box.status.state == SessionState.ONLINE) box.run else null
        } ?: return "closed"
        val latch = CountDownLatch(1)
        val out = AtomicReference<String?>(null)
        if (!run.pressWindow(window, rev, k) { r -> out.set(r); latch.countDown() }) return "no_answer"
        latch.await(6, TimeUnit.SECONDS)
        return out.get() ?: "no_answer"
    }

    /** 서버 메뉴(1.21.6+ 빠른 동작·일시 정지 화면 다이얼로그) 열기 (3.9.5). 실패하면 코드 */
    fun openServerMenu(memberId: String, id: String): String? {
        val h = hub(memberId)
        synchronized(h) {
            val box = h.boxes[id] ?: return "not_found"
            val run = box.run
            if (run == null || box.status.state != SessionState.ONLINE) return "not_online"
            if (!box.status.serverMenu) return "no_server_menu"
            return if (run.openServerMenu()) null else "not_sent"
        }
    }

    fun menuClose(memberId: String, id: String) {
        val h = hub(memberId)
        synchronized(h) { h.boxes[id]?.run?.closeMenu() }
    }

    fun clearDeath(memberId: String, id: String) {
        val h = hub(memberId)
        synchronized(h) {
            val box = h.boxes[id] ?: return
            if (box.death == null) return
            box.death = null
            publish(h, "death", jsonOf("sid" to id, "death" to Wire.death(null)))
        }
    }

    /** 명령어 자동완성 후보 (최대 3초 기다림) */
    fun suggest(memberId: String, id: String, text: String): CommandSuggestions? {
        val h = hub(memberId)
        val s = synchronized(h) { h.boxes[id]?.run } ?: return null
        val latch = CountDownLatch(1)
        val out = AtomicReference<CommandSuggestions?>(null)
        if (!s.requestSuggestions(text.take(256)) { r -> out.set(r); latch.countDown() }) return null
        latch.await(3, TimeUnit.SECONDS)
        return out.get()
    }

    // ------------------------------------------------------------ 지도 (3.4.0)

    /**
     * 위에서 본 지도. 반경은 4~162 로 자르고, 접속 중(ONLINE)이 아니면 실행기에 묻지 않는다.
     * [known] = 화면이 이미 가진 지도의 key (같으면 격자 없이), [nearKnown] = 발 둘레 지형의 열쇠 (같으면 지형 없이).
     * 실행기가 3초 안에 답하지 않으면 NoAnswer
     */
    fun map(memberId: String, id: String, radius: Int, known: String?, nearKnown: String? = null): MapReply {
        val h = hub(memberId)
        val run = synchronized(h) {
            val box = h.boxes[id] ?: return MapReply.NotFound
            if (box.status.state == SessionState.ONLINE) box.run else null
        } ?: return MapReply.NoView
        val latch = CountDownLatch(1)
        val out = AtomicReference<MapView?>(null)
        val r = radius.coerceIn(TopView.MIN_RADIUS, TopView.MAX_RADIUS)
        if (!run.mapView(r, known?.take(200), nearKnown?.take(NEAR_KEY)) { v -> out.set(v); latch.countDown() }) return MapReply.NoAnswer
        if (!latch.await(3, TimeUnit.SECONDS)) return MapReply.NoAnswer
        return out.get()?.let { MapReply.View(it) } ?: MapReply.NoView
    }

    // ------------------------------------------------------------ 조작 (3.1.0)
    // 실패하면 코드를 돌려준다 (화면은 코드로 자기 언어의 문구를 고른다, 문구는 controlMessage)

    /**
     * 문 우클릭. 보냈으면 실행기가 1.5초 뒤 확인까지 해서 답한다 (최대 6초 기다림).
     * [after] = 화면의 녹음에서 이 틱까지 걸은 뒤에 누른다 (3.7.0)
     */
    fun door(memberId: String, id: String, after: TapeSpot? = null): DoorReply {
        val h = hub(memberId)
        val run = synchronized(h) {
            val box = h.boxes[id] ?: return DoorReply("NOT_FOUND")
            if (box.status.state == SessionState.ONLINE) box.run else null
        } ?: return DoorReply("NOT_ONLINE")
        val latch = CountDownLatch(1)
        val out = AtomicReference<DoorReply?>(null)
        if (!run.useDoor(after) { r -> out.set(r); latch.countDown() }) return DoorReply("NO_ANSWER")
        latch.await(6, TimeUnit.SECONDS)
        return out.get() ?: DoorReply("NO_ANSWER")
    }

    /** NPC 우클릭. [npc] = 누를 NPC 의 번호, 답은 엔진 NpcUse 의 이름(+ NOT_FOUND·NOT_ONLINE·NO_ANSWER). [after] 는 [door] 와 같다 (3.14.0) */
    fun npc(memberId: String, id: String, npc: Int, after: TapeSpot? = null): String {
        val h = hub(memberId)
        val run = synchronized(h) {
            val box = h.boxes[id] ?: return "NOT_FOUND"
            if (box.status.state == SessionState.ONLINE) box.run else null
        } ?: return "NOT_ONLINE"
        val latch = CountDownLatch(1)
        val out = AtomicReference<String?>(null)
        if (!run.useNpc(npc, after) { r -> out.set(r); latch.countDown() }) return "NO_ANSWER"
        latch.await(6, TimeUnit.SECONDS)
        return out.get() ?: "NO_ANSWER"
    }

    /** 그 칸의 지금 아이템이 화면이 본 [item] 인지 (그린 뒤 바뀌었으면 null) */
    private fun itemAt(box: SessionBox, slot: Int, item: String) = box.inventory.slots.firstOrNull { it.slot == slot }?.takeIf { it.itemId == item }

    fun useItem(memberId: String, id: String, slot: Int, item: String): String? {
        val h = hub(memberId)
        synchronized(h) {
            val box = h.boxes[id] ?: return "not_found"
            val run = box.run
            if (run == null || box.status.state != SessionState.ONLINE) return "not_online"
            if (slot !in 9..45) return "bad_slot"
            itemAt(box, slot, item) ?: return "changed"
            return if (run.useItem(slot)) null else "not_sent"
        }
    }

    fun dropItem(memberId: String, id: String, slot: Int, item: String, all: Boolean): String? {
        val h = hub(memberId)
        synchronized(h) {
            val box = h.boxes[id] ?: return "not_found"
            val run = box.run
            if (run == null || box.status.state != SessionState.ONLINE) return "not_online"
            if (slot !in 5..45) return "bad_slot"
            val it = itemAt(box, slot, item) ?: return "changed"
            if (lockKeyOf(it) in lockKeys(memberId, id)) return "locked"
            if (box.menu != null) return "menu_open"
            return if (run.dropItem(slot, all)) null else "not_sent"
        }
    }

    // ------------------------------------------------------------ 웨이포인트 (3.4.0)

    /** 그 서버의 웨이포인트 (JSON 배열) */
    private fun waypointsJson(memberId: String, id: String): JsonArray {
        val sf = store.servers(memberId)
        val out = JsonArray()
        synchronized(sf) { sf.waypoints[id]?.forEach { out.add(waypointJson(it)) } }
        return out
    }

    /** 그 서버의 웨이포인트. 없는 서버면 null */
    fun waypoints(memberId: String, id: String): JsonArray? {
        val h = hub(memberId)
        synchronized(h) {
            if (id !in h.boxes) return null
            return waypointsJson(memberId, id)
        }
    }

    /**
     * 웨이포인트 만들기([wpId] 가 null — id 는 서버가 12자로) 또는 고치기. 되면 null, 아니면 오류 코드:
     * not_found(서버, 또는 고칠 id 가 없음)·bad_name(이름이 빔)·bad_request(좌표·색이 범위 밖)·limit(서버마다 100개)
     */
    fun putWaypoint(memberId: String, id: String, wpId: String?, name: String, world: String, x: Int, y: Int, z: Int, color: Int): String? {
        val cleanName = cleanWaypointName(name) ?: return "bad_name"
        if (!waypointInRange(x, y, z, color)) return "bad_request"
        val cleanWorld = cleanWaypointWorld(world)
        val h = hub(memberId)
        val sf = store.servers(memberId)
        synchronized(h) {
            if (id !in h.boxes) return "not_found"
            synchronized(sf) {
                val list = sf.waypoints[id] ?: ArrayList()
                if (wpId == null) {
                    if (list.size >= MAX_WAYPOINTS_PER_SERVER) return "limit"
                    var newId = randomId().take(12)
                    while (list.any { it.id == newId }) newId = randomId().take(12)
                    list.add(WaypointRec(newId, cleanName, cleanWorld, x, y, z, color))
                } else {
                    val i = list.indexOfFirst { it.id == wpId }
                    if (i < 0) return "not_found"
                    list[i] = WaypointRec(wpId, cleanName, cleanWorld, x, y, z, color)
                }
                sf.waypoints[id] = list
            }
            store.saveServers(memberId)
            publish(h, "waypoints", jsonOf("sid" to id, "waypoints" to waypointsJson(memberId, id)))
            return null
        }
    }

    /** 웨이포인트 지우기 (없는 id 면 그대로). 없는 서버면 false */
    fun removeWaypoint(memberId: String, id: String, wpId: String): Boolean {
        val h = hub(memberId)
        val sf = store.servers(memberId)
        synchronized(h) {
            if (id !in h.boxes) return false
            val removed = synchronized(sf) {
                val list = sf.waypoints[id]
                val gone = list?.removeIf { it.id == wpId } == true
                if (list != null && list.isEmpty()) sf.waypoints.remove(id)
                gone
            }
            if (removed) {
                store.saveServers(memberId)
                publish(h, "waypoints", jsonOf("sid" to id, "waypoints" to waypointsJson(memberId, id)))
            }
            return true
        }
    }

    /** 버리기 잠금 켜기·끄기. 열쇠 = 그 칸의 지금 아이템 (같은 종류·이름이면 다른 칸도 잠긴다) */
    fun setLock(memberId: String, id: String, slot: Int, item: String, on: Boolean): String? {
        val h = hub(memberId)
        val sf = store.servers(memberId)
        synchronized(h) {
            val box = h.boxes[id] ?: return "not_found"
            val it = itemAt(box, slot, item) ?: return "changed"
            val key = lockKeyOf(it)
            synchronized(sf) {
                val set = sf.locks.getOrPut(id) { LinkedHashSet() }
                if (on) {
                    if (key !in set && set.size >= MAX_LOCKS_PER_SERVER) return "too_many"
                    set.add(key)
                } else {
                    set.remove(key)
                }
                if (set.isEmpty()) sf.locks.remove(id)
            }
            store.saveServers(memberId)
            publish(h, "inventory", inventoryEvent(h, box))
            return null
        }
    }

    // ------------------------------------------------------------ 주기 작업

    private fun tick() {
        try {
            ticks++
            for (h in hubs.values) {
                synchronized(h) {
                    for (b in h.boxes.values) {
                        val id = b.entry.id
                        if (b.vitalsDirty) {
                            b.vitalsDirty = false
                            publish(h, "vitals", jsonOf("sid" to id, "vitals" to Wire.vitals(b.vitals)))
                        }
                        if (b.inventoryDirty) {
                            b.inventoryDirty = false
                            publish(h, "inventory", inventoryEvent(h, b))
                        }
                        // 접속자 목록은 핑이 바뀔 때마다 오므로 2초에 한 번만 내보낸다
                        if (b.playersDirty && ticks % 2 == 0L) {
                            b.playersDirty = false
                            publish(h, "players", jsonOf("sid" to id).also { it.add("players", playersJson(b.players)) })
                        }
                        publishPos(h, b)
                        publishDoor(h, b)
                        publishNpc(h, b)
                        restartStopped(h, b)
                        if (ticks % 60 == 0L && b.status.state.isActive()) {
                            b.run?.traffic()?.let { t ->
                                publish(h, "traffic", jsonOf("sid" to id, "traffic" to jsonOf("rx" to t.received, "tx" to t.sent, "onlineMs" to t.onlineMs)))
                            }
                        }
                    }
                    checkResting(h)
                }
            }
            placeQueued()
            if (ticks % 30 == 0L) {
                val now = System.currentTimeMillis()
                for (h in hubs.values) synchronized(h) { if (h.games.sweep(now, store::tokenAlive)) seatsChanged(h) }
            }
            if (ticks % 5 == 0L) auth.sweepDevices()
            if (ticks % 300 == 0L) {
                store.flush()
                // 회원이 지워졌는데 남아 있는 것이 있으면 정리한다 (지우는 도중에 시작 요청이 겹친 경우)
                for (h in hubs.values) if (store.member(h.memberId) == null) dropMember(h.memberId)
                sweepLicenses(System.currentTimeMillis())
            }
        } catch (t: Throwable) {
            Log.w("주기 작업 오류", t)
        }
    }

    /**
     * 이용 기간 정리 (5분마다, 시험은 직접 부른다). 쓸 수 없는 회원(기간 끝·정지)은 잠수·자리 대기·멈춰 둔 것을 모두 멈춘다.
     * 정지가 아니면 그때부터 [Config.lapseDeleteDays]일을 잰다(lapsedAt). 그동안 새 이용권이 없으면 계정들의 로그인 정보와 서버 목록을 지운다
     * (회원·계정·기기·기록 파일·키는 남긴다 — 다음 로그인 때 다시 저장). 정지 중에는 지우지 않고 시계도 재지 않는다
     * (이미 돌던 시계는 지운다 — 정지를 풀면 새로 [Config.lapseDeleteDays]일).
     * 다시 쓸 수 있게 되거나 다시 로그인하면 lapsedAt 이 지워져 다음에 끝날 때 시계를 새로 시작한다.
     */
    fun sweepLicenses(now: Long) {
        for (snap in store.allMembers()) {
            // 목록을 받은 뒤 그 사이 키를 넣었을 수 있어 지금 값으로 본다
            val m = store.member(snap.id) ?: continue
            noteLicense(m.id, now)
            val a = license.allowance(m, now)
            if (a.active) {
                if (m.lapsedAt != null) store.updateMember(m.id) { it.copy(lapsedAt = null) }
                continue
            }
            val suspended = a.source == "suspended"
            stopAll(m.id, if (suspended) "이용이 정지돼 클라우드 잠수를 멈췄습니다" else "이용 기간이 끝나 클라우드 잠수를 멈췄습니다")
            if (suspended) {
                // 이미 돌던 삭제 시계도 지운다: 정지를 풀면 다음 정리에서 처음부터 새로 잰다 (정지 전의 시계로 바로 지우지 않게)
                if (m.lapsedAt != null) store.updateMember(m.id) { it.copy(lapsedAt = null) }
                continue
            }
            val since = m.lapsedAt
            if (since == null) {
                store.updateMember(m.id) { it.copy(lapsedAt = it.lapsedAt ?: now) }
                continue
            }
            if (now - since <= lapseKeepMs()) continue
            var removed = false
            for (acc in store.accountsOf(m.id)) {
                if (acc.dev) continue
                // 로그인·토큰 갱신과 같은 잠금 안에서 다시 읽고 지운다 (갱신한 토큰이 되살아나거나, 그 사이 다시 로그인한 것을 지우지 않게)
                auth.withAccountLock(acc.uuid) {
                    val cur = store.account(acc.uuid)
                    if (cur != null && cur.auth != null && cur.memberId == m.id && lapsedLong(m.id, now)) {
                        store.saveAccount(cur.copy(auth = null))
                        removed = true
                    }
                }
            }
            val sf = store.servers(m.id)
            // 게임이나 앱을 연결해 쓰고 있으면 이용 기간이 없어도 서버 목록을 쓰는 중이다 (3.11.0)
            val linked = store.tokensOf(m.id).any { it.kind != "web" && now - it.lastSeenAt <= lapseKeepMs() }
            if (!linked && synchronized(sf) { sf.entries.isNotEmpty() }) {
                val h = hub(m.id)
                // 서버 넣기와 같은 잠금 안에서 한 번 더 본다
                synchronized(h) {
                    if (lapsedLong(m.id, now) && h.boxes.isNotEmpty()) {
                        wipeServers(m.id)
                        removed = true
                    }
                }
            }
            if (removed) Log.i("이용 기간이 끝난 지 ${config.lapseDeleteDays}일이 지난 회원의 로그인 정보·서버 목록을 지웁니다: ${m.name}")
        }
    }

    private fun lapseKeepMs(): Long = config.lapseDeleteDays * 86_400_000L

    /**
     * 지우기 바로 전에 다시 읽어 본다: 이용 기간이 끝난 지 [Config.lapseDeleteDays]일이 지났고, 그 사이 다시 로그인(lapsedAt 지워짐)·
     * 새 이용권·정지가 없었는지
     */
    private fun lapsedLong(memberId: String, now: Long): Boolean {
        val cur = store.member(memberId) ?: return false
        val since = cur.lapsedAt ?: return false
        return now - since > lapseKeepMs() && !cur.suspended && !license.allowance(cur, now).active
    }

    /**
     * 서버 컴퓨터가 켜졌을 때: 잠수 중이던 서버들에 2초 간격으로 다시 접속한다 (한꺼번에 로그인하면 모장 요청 제한에 걸림).
     * 아직 자리가 없으면(접속용 서버가 붙기 전 등) 자리를 기다리는 줄에 넣는다.
     * 게임을 연결한 회원의 잠수는 [GAME_BOOT_MS] 뒤부터 잇는다 (3.10.0): 그 사이 게임이 다시 붙어 그 서버에 들어가 있다고 알리면 잇지 않는다.
     */
    fun resumeAtBoot() {
        val list = store.runningAtBoot()
        if (list.isEmpty()) return
        Log.i("이어서 접속할 잠수 ${list.size}개")
        val (later, first) = list.partition { (memberId, _) -> store.tokensOf(memberId).any { it.kind == "game" } }
        var delay = 1000L
        for ((n, item) in (first + later).withIndex()) {
            val (memberId, id) = item
            if (n == first.size) delay = maxOf(delay, GAME_BOOT_MS)
            ticker.schedule({
                try {
                    val member = store.member(memberId) ?: return@schedule
                    val note = "클라우드 서버가 다시 켜져서 이어서 접속합니다"
                    val h = hub(memberId)
                    synchronized(h) {
                        val box = h.boxes[id] ?: return@schedule
                        // 이미 켰거나, 그사이 끊었거나, 게임이 들어와 비켜 준 것
                        if (box.status.state.isActive() || !resuming(h, id)) return@schedule
                        val block = startBlock(h, member, box, force = true)
                        when {
                            block == null -> if (!launch(h, box, note)) enqueue(h, box, System.currentTimeMillis(), WAIT_ROOM_TEXT, note)
                            block.noRoom -> enqueue(h, box, System.currentTimeMillis(), WAIT_ROOM_TEXT, note)
                            // 이용 기간이 끝났거나 이제 들어갈 수 없는 서버면 까닭을 남기고 "잠수 중" 표시를 내린다
                            else -> halt(h, box, refusal(block.result), LogLine.Kind.ERROR)
                        }
                    }
                } catch (t: Throwable) {
                    Log.w("이어서 접속 실패", t)
                }
            }, delay, TimeUnit.MILLISECONDS)
            delay += 2000
        }
    }

    /** 서버 프로그램을 끌 때: 접속을 정리한다. "잠수 중" 표시는 그대로 두어 다시 켜면 이어서 접속한다 */
    fun shutdown() {
        shuttingDown = true
        ticker.shutdownNow()
        for (h in hubs.values) {
            synchronized(h) {
                for (s in h.subs + h.controls) s.close()
                for (b in h.boxes.values) b.run?.shutdown()
            }
        }
        store.flush()
    }

    companion object {
        private const val MAX_LINES = 1500
        private const val MAX_SUBS = 8
        /** 한 회원의 가벼운 소식 연결 수 (게임 하나에 하나) */
        private const val MAX_CONTROLS = 8
        /** 잠수가 이어받은 뒤 이 시간 동안은 그 게임이 플레이 중이라고 해도 듣지 않고 나가라고 한다 */
        private const val YIELD_MS = 60_000L
        /** 폰은 1분마다만 알려 오므로 더 길게 */
        private const val PHONE_YIELD_MS = 150_000L
        /** 게임이 들어왔다고 알리기 전 이 시간 안에 "다른 곳에서 접속" 으로 튕긴 잠수는 그 게임 때문으로 본다 */
        private const val KICKED_MS = 120_000L
        /** 채팅 줄 하나(JSON)의 최대 크기. 넘으면 앞부분만 남긴다 */
        private const val MAX_LINE_CHARS = 24_000
        /** 이벤트 하나(JSON)의 최대 크기. 넘으면 내보내지 않는다 */
        private const val MAX_EVENT_CHARS = 600_000
        private const val MAX_PLAYERS_SENT = 500
        /**
         * 쓴 사람(차단)을 판단할 때 보는 줄 앞 글자 수. 버퍼에도 이만큼만 남긴다 (차단할 때 쓴 사람을 찾는 데만 쓴다).
         * 화면 web/author.js 의 AUTHOR_SCAN 과 같아야 한다 — 서버가 거르는 줄과 화면이 "쓴 사람"으로 고르는 줄이 같게
         */
        private const val AUTHOR_SCAN = 256
        /** 이동 입력 하나가 유효한 시간 (화면은 누르고 있는 동안 0.5초마다 다시 보낸다) */
        private const val MOVE_HOLD_MS = 1500L
        /** 내보낼 것이 이만큼 밀린 창에는 움직임 소식을 보내지 않는다 */
        private const val MOTION_BEHIND = 50
        /** 한 접속에서 그림 글자를 받게 하는 서로 다른 리소스팩 수 (엔진의 PackLimiter 와 같은 16) */
        const val MAX_RUN_PACKS = 16
        /** moveTick 이 멈춤 입력을 이미 보낸 세션의 moveUntil */
        private const val MOVE_STOPPED = -1L
        /** 다른 클라이언트(PC 게임)에 밀려난 뒤 이 시간 동안은 "다른 곳에서 접속 중일 수 있음"으로 표시하고 확인을 받는다 */
        const val OTHER_HOLD_MS = 30 * 60_000L
        private const val FULL_TEXT = "지금 클라우드 서버가 가득 찼습니다. 잠시 뒤 다시 시도해 주세요"
        private const val WAIT_ROOM_TEXT = "접속할 자리를 기다리는 중…"
        /** targetLimits 에 적은 주소가 가리키는 IP:포트를 보관하는 시간 ([listedCap]) */
        private const val LISTED_KEEP_MS = 10 * 60_000L
        /** 엔진(AfkSession)과 같은 곳에 SRV 를 묻는다 */
        private val listedDns = AddressResolver.UdpDns(listOf("1.1.1.1", "8.8.8.8"))

        /** 허락받지 않은 서버일 때 ([Config.allowedTargets], README 가 이 문구를 인용). 웹·앱·게임에 이 글 그대로 보인다 */
        private fun onlyText(servers: List<String>) = "지금 클라우드 잠수는 ${servers.joinToString(", ")} 에서만 됩니다. 같은 IP로 여러 명이 들어가는 것을 허락받은 서버만 열어 두었습니다. " +
            "다른 서버는 잠수크래프트 앱으로 폰에서 잠수해 주세요"
        /** 한 회원이 같은 서버에 넣을 수 있는 계정 수를 넘었을 때 (기다려도 풀리지 않는다) */
        private fun memberSeatsText(n: Int) = "같은 서버에 동시에 잠수할 수 있는 계정은 ${n}개까지입니다. 이 서버의 다른 잠수를 끊고 다시 시도해 주세요"
        /** targetLimits 에 적은 서버의 클라우드 전체 자리가 찼을 때 (README 가 이 문구를 인용) */
        private fun fullSeatsText(n: Int) = "지금 이 서버는 클라우드 자리(${n}개)가 모두 찼습니다. 자리가 나면 다시 시도하거나 폰 앱으로 접속해 주세요"

        /**
         * 서버 주소 [address] 로 접속하면 닿는 "IP:포트"들 — 엔진처럼 SRV 먼저, 포트 없이 적은 주소는 ":25565" 를 붙여 적은 것도
         * (주소 키에서는 ":25565" 가 빠진다). 적은 글자 그대로의 "호스트:포트"도 넣는다. 찾지 못한 것은 뺀다.
         */
        private fun ipKeysOf(address: String): Set<String> {
            val (host, port) = AddressResolver.split(address)
            val targets = ArrayList<ResolvedTarget>()
            try {
                targets += AddressResolver.resolve(address, listedDns)
            } catch (_: Exception) {
            }
            if (port == null) targets += ResolvedTarget(host, AddressResolver.DEFAULT_PORT, host, AddressResolver.DEFAULT_PORT)
            val out = HashSet<String>()
            for (t in targets) {
                out += "${t.connectHost}:${t.connectPort}"
                try {
                    for (a in InetAddress.getAllByName(t.connectHost)) out += "${a.hostAddress}:${t.connectPort}"
                } catch (_: Exception) {
                }
            }
            return out
        }

        // 아래 시간 값은 시험에서 줄일 수 있게 실행 옵션(-Djamsu.…)으로도 받는다
        /** 접속용 서버 연결이 끊긴 뒤 다른 곳에 다시 맡기기까지 기다리는 시간 (그쪽이 잠수를 끊을 시간) */
        private val REPLACE_DELAY_MS = java.lang.Long.getLong("jamsu.replaceDelayMs", 30_000L)
        /** 자리가 없을 때 다시 알아보는 간격, 이만큼 기다려도 없으면 멈춰 둔다 */
        private val QUEUE_RETRY_MS = java.lang.Long.getLong("jamsu.queueRetryMs", 10_000L)
        private val QUEUE_MAX_MS = java.lang.Long.getLong("jamsu.queueMaxMs", 600_000L)
        /** 이어받을 때 게임·폰이 나왔다고 알려 오기를 기다리는 시간 */
        private val TAKE_WAIT_MS = java.lang.Long.getLong("jamsu.takeWaitMs", 8_000L)
        /** 서버를 다시 켠 뒤 게임을 연결한 회원의 잠수를 잇기까지 (모드는 30초 안에 다시 붙는다) */
        private val GAME_BOOT_MS = java.lang.Long.getLong("jamsu.gameBootMs", 40_000L)
        /** 기다리던 잠수를 시작하는 간격 */
        private const val PLACE_GAP_MS = 2_000L
    }
}

/** 조작(사용·버리기·잠금) 거절 코드의 한국어 문구 (기록·예전 화면용 — 웹은 코드로 자기 언어의 문구를 고른다) */
fun controlMessage(code: String): String = when (code) {
    "not_found" -> "서버를 찾을 수 없습니다"
    "not_online" -> "접속 중일 때만 쓸 수 있습니다"
    "bad_slot" -> "쓸 수 없는 칸입니다"
    "changed" -> "아이템이 바뀌었습니다. 다시 확인해 주세요"
    "locked" -> "잠긴 아이템은 버릴 수 없습니다"
    "menu_open" -> "서버 메뉴가 열려 있으면 버릴 수 없습니다. 메뉴를 닫고 다시 해 주세요"
    "too_many" -> "잠금은 서버마다 ${MAX_LOCKS_PER_SERVER}개까지입니다"
    "no_server_menu" -> "이 서버에는 서버 메뉴가 없습니다"
    else -> "보내지 못했습니다"
}

private val CHAT_CLEAN = Regex("[\r\n\u0000-\u001f\u007f§]")

/** 보내기 전에 채팅을 다듬는다: 줄바꿈·제어 글자·§ 는 빈칸으로, 앞뒤 빈칸은 뺀다 (보내기와 "비밀번호 명령어인지" 판단이 같은 글자를 보게) */
fun cleanChat(text: String): String = text.replace(CHAT_CLEAN, " ").trim()

/**
 * 이 채팅 줄을 [names] 가운데 누가 쓴 것으로 보이는지 ([ChatAuthor.isFrom] 과 같은 판단). 부르는 쪽이 줄 앞부분만 넘긴다 (SessionManager.AUTHOR_SCAN).
 * 쓴 사람 자리를 한 번만 구해 대소문자를 접어 두고, 그 자리에 이름이 들어 있지 않으면 바로 넘어간다 (차단이 수백 명이어도 줄마다 가볍게)
 */
internal fun blockedBy(plain: String, names: List<String>): Boolean {
    if (names.isEmpty()) return false
    val where = foldCase(ChatAuthor.area(plain))
    return names.any { where.contains(foldCase(it.trim())) && ChatAuthor.isFrom(plain, it) }
}

/** 글자마다 대소문자를 접는다 — Kotlin 의 ignoreCase 비교(Char.equals)와 같은 기준이고 길이가 그대로다 */
private fun foldCase(s: String): String = buildString(s.length) { for (ch in s) append(ch.uppercaseChar().lowercaseChar()) }

/** 지도 요청의 결과 ([SessionManager.map]) */
sealed class MapReply {
    /** 없는 서버 */
    object NotFound : MapReply()

    /** 보여 줄 것이 없음 (접속 전·발밑 지형을 아직 못 받음) */
    object NoView : MapReply()

    /** 실행기가 답하지 않음 */
    object NoAnswer : MapReply()
    class View(val view: MapView) : MapReply()
}
