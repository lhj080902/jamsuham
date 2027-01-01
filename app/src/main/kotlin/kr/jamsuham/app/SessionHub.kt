package kr.jamsuham.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import kr.jamsuham.core.AfkSession
import kr.jamsuham.core.CoreLog
import kr.jamsuham.core.CredentialsProvider
import kr.jamsuham.core.DeathInfo
import kr.jamsuham.core.Inventory
import kr.jamsuham.core.LogLine
import kr.jamsuham.core.Menu
import kr.jamsuham.core.MenuItem
import kr.jamsuham.core.PlayerList
import kr.jamsuham.core.SessionConfig
import kr.jamsuham.core.SessionListener
import kr.jamsuham.core.SessionState
import kr.jamsuham.core.SessionStatus
import kr.jamsuham.core.Vitals
import kr.jamsuham.core.net.CommandSuggestions
import kr.jamsuham.core.text.ChatText
import kr.jamsuham.core.text.Whispers
import kr.jamsuham.core.window.ServerWindow
import kr.jamsuham.core.world.DoorUse
import kr.jamsuham.core.world.DoorUseResult
import kr.jamsuham.core.world.NpcUse
import java.util.ArrayDeque

/**
 * 서버별 잠수 세션 상태. 여러 서버에 동시에 잠수할 수 있다.
 * 화면과 서비스가 함께 보며, 모든 콜백은 메인 스레드에서 전달된다.
 */
object SessionHub {

    interface Observer {
        fun onStatus(serverId: String, status: SessionStatus) {}
        fun onLine(serverId: String, line: LogLine) {}
        fun onPlayers(serverId: String, list: PlayerList) {}
        fun onMenu(serverId: String, menu: Menu?) {}
        /** 메뉴로 보여 주는 서버 창(다이얼로그)을 게임처럼 그릴 정보. 열릴 때도 닫힐 때도 [onMenu] 보다 먼저 온다 */
        fun onWindow(serverId: String, window: ServerWindow?) {}
        fun onInventory(serverId: String, inventory: Inventory) {}
        fun onVitals(serverId: String, vitals: Vitals?) {}
        /** 사망했을 때, 또는 사망 알림을 지웠을 때(null) */
        fun onDeath(serverId: String, death: DeathInfo?) {}
        /** 리소스팩 그림 글자를 새로 불러왔을 때 (채팅을 다시 그림) */
        fun onGlyphs(serverId: String) {}
        /** 이미 보낸 줄 가운데 일부가 빠졌을 때 (차단·숨기기). [lines] 로 다시 채운다 */
        fun onLinesReset(serverId: String) {}
        /** 서버 창(다이얼로그)의 주소 열기(open_url)·복사(copy_to_clipboard) 버튼 — 그 서버를 보고 있는 화면이 묻고 한다 */
        fun onDialogAction(serverId: String, action: String, value: String) {}
    }

    private class Entry {
        var session: AfkSession? = null
        var token: Any? = null
        /** 이 잠수에 쓰는 닉네임 (귓말이 내게 온 것인지) */
        var me: String? = null
        /** 클라우드에서 도는 잠수 (이 폰에는 세션이 없고, 상태·채팅을 클라우드에서 받아 보여 준다) */
        var remote = false
        /** 클라우드가 알려 준 데이터 사용량 (클라우드 쪽 컴퓨터가 쓴 양) */
        var remoteTraffic: kr.jamsuham.core.Traffic? = null
        var status = SessionStatus(SessionState.IDLE, tr("꺼짐", "Off"))
        val lines = ArrayDeque<LogLine>()
        var players: PlayerList = PlayerList.EMPTY
        var menu: Menu? = null
        var window: ServerWindow? = null
        /** 앞에 있는 이 서버의 채팅 화면 수 ([watching]). 네트워크 스레드도 읽는다 */
        @Volatile var watchers = 0
        var inventory: Inventory = Inventory.EMPTY
        var notifiedMenuWindow = -1
        var vitals: Vitals? = null
        /** 마지막 사망 (화면 위 알림 줄에 띄움. 닫으면 null) */
        var lastDeath: DeathInfo? = null
        /** 이번 접속에서 서버가 보낸 리소스팩 주소 (순서대로, 뒤의 팩이 덮어씀) */
        val packUrls = ArrayList<String>()
        /** 팩 주소 → 서버가 알려 준 SHA-1 (캐시 위치를 찾는 데 씀) */
        val packHashes = HashMap<String, String>()
        /** 팩별 그림 글자 상태 (상태 탭에 보여 줌) */
        val packStates = LinkedHashMap<String, PackState>()
        /** 그 팩들에서 읽은 그림 글자 (아직 없으면 null) */
        var glyphs: kr.jamsuham.core.pack.PackFonts.FontSet? = null
    }

    /** 리소스팩 하나의 그림 글자 상태. [glyphs] 읽은 그림 글자 수 (받는 중·실패면 null), [error] 실패 이유 */
    data class PackState(
        val url: String,
        val glyphs: Int?,
        val fonts: Int = 0,
        val error: String? = null,
        val skipped: Boolean = false,
        val report: String? = null,
        /** 앱이 뒤에 있어서 메모리에 올리지 않음 (앱을 열면 다시 읽음) */
        val deferred: Boolean = false,
    )

    /** 1분마다 다시 계산하는 시간당 데이터 사용량 (알림과 상태 탭이 같은 값을 보도록) */
    private val rates = HashMap<String, Long>()

    /** 화면에 남기는 채팅 줄 수 (서버마다, v2.7.0). 한 줄에 약 0.5KB(PC 측정) → 약 5MB */
    const val MAX_LINES = 10_000
    private const val UNSEEN_MS = 120_000L
    private val main = Handler(Looper.getMainLooper())
    private val observers = LinkedHashSet<Observer>()
    private val entries = HashMap<String, Entry>()

    val log = CoreLog { level, message, error ->
        when (level) {
            CoreLog.INFO -> Log.i("Jamsuham", message)
            CoreLog.WARN -> Log.w("Jamsuham", message, error)
            else -> Log.e("Jamsuham", message, error)
        }
        // 이용자가 "오류 보내기"로 보낼 수 있게 경고·오류만 기기에 모아 둔다 (앱을 끄면 사라짐)
        CrashLog.note(level, message, error)
    }

    private lateinit var appContext: Context

    private fun entry(id: String) = entries.getOrPut(id) { Entry() }

    fun addObserver(o: Observer) {
        observers.add(o)
    }

    fun removeObserver(o: Observer) {
        observers.remove(o)
    }

    fun status(serverId: String): SessionStatus = entries[serverId]?.status ?: SessionStatus(SessionState.IDLE, tr("꺼짐", "Off"))

    fun lines(serverId: String): List<LogLine> = entries[serverId]?.lines?.let { ArrayList(it) } ?: emptyList()

    fun menu(serverId: String): Menu? = entries[serverId]?.menu

    /** 지금 메뉴가 서버 창(다이얼로그)이면 게임처럼 그릴 정보 */
    fun window(serverId: String): ServerWindow? = entries[serverId]?.window

    fun clickMenu(serverId: String, slot: Int): Boolean {
        val e = entries[serverId] ?: return false
        if (e.remote) return e.menu != null && CloudHub.clickMenu(serverId, slot)
        return e.session?.clickMenu(slot) ?: false
    }

    /** 서버 창의 그림에서 [press] 번 자리를 누른다. [done] = sent·changed·closed·no_answer (보내지 못했으면 부르지 않고 채팅에 적는다) */
    fun pressWindow(serverId: String, window: ServerWindow, press: Int, done: (String) -> Unit) {
        val e = entries[serverId] ?: return
        if (e.remote) CloudHub.pressWindow(serverId, window, press, done)
        else e.session?.pressWindow(window.id, window.rev, press) { result -> main.post { done(result) } }
    }

    /** 인벤토리 아이템 사용. 보냈으면 true, 되면 [done] (클라우드 잠수는 웹의 답이 온 뒤) */
    fun useItem(serverId: String, slot: Int, done: () -> Unit): Boolean {
        val e = entries[serverId] ?: return false
        if (e.remote) return itemAt(e, slot)?.let { CloudHub.useItem(serverId, slot, it.itemId, done) } ?: false
        if (e.session?.useItem(slot) != true) return false
        done()
        return true
    }

    /** 인벤토리 아이템 버리기. 돌려주는 값과 [done] 은 [useItem] 과 같다 */
    fun dropItem(serverId: String, slot: Int, all: Boolean, done: () -> Unit): Boolean {
        val e = entries[serverId] ?: return false
        val item = itemAt(e, slot)
        // 잠근 아이템은 어디서 부르든 버리지 않는다 (화면도 버튼을 감추지만 여기서 한 번 더 막는다)
        if (item != null && dropLocked(serverId, item)) return false
        if (e.remote) return item != null && CloudHub.dropItem(serverId, slot, item.itemId, all, done)
        if (e.session?.dropItem(slot, all) != true) return false
        done()
        return true
    }

    /** 클라우드 잠수가 접속 중일 때 그 칸의 아이템 (폰 잠수면 상태와 상관없이) */
    private fun itemAt(e: Entry, slot: Int): MenuItem? =
        if (e.remote && e.status.state != SessionState.ONLINE) null else e.inventory.slots.firstOrNull { it.slot == slot }

    /** 버리지 못하게 잠근 아이템인지: 폰 잠수는 이 폰의 잠금, 클라우드 잠수는 웹의 잠금 */
    fun dropLocked(serverId: String, item: MenuItem): Boolean =
        if (isRemote(serverId)) item.slot in CloudHub.lockedSlots(serverId) else DropLocks.isLocked(serverId, item)

    /** 버리기 잠금을 뒤집는다 (클라우드 잠수는 웹이 받으면 인벤토리 소식으로 바뀐다) */
    fun toggleDropLock(serverId: String, item: MenuItem) {
        if (isRemote(serverId)) CloudHub.lockItem(serverId, item.slot, item.itemId, !dropLocked(serverId, item))
        else DropLocks.toggle(serverId, item)
    }

    /** 서버 메뉴 열기 — 1.21.6+ 서버의 빠른 동작 키·일시 정지 화면 버튼으로 여는 다이얼로그 (v2.8.3). 메뉴 창으로 열린다 */
    fun openServerMenu(serverId: String): Boolean {
        val e = entries[serverId] ?: return false
        return if (e.remote) hasServerMenu(serverId) && CloudHub.openServerMenu(serverId) else e.session?.openServerMenu() ?: false
    }

    /** 이 서버 화면에 [서버 메뉴] 버튼을 보일지 (접속 중이고 서버가 서버 메뉴를 보냈을 때) */
    fun hasServerMenu(serverId: String): Boolean = status(serverId).let { it.state == SessionState.ONLINE && it.serverMenu }

    /** 서버 메뉴(상자 창 등)가 열려 있는지 */
    fun menuOpen(serverId: String): Boolean = entries[serverId]?.menu != null

    fun closeMenu(serverId: String) {
        val e = entries[serverId] ?: return
        if (e.remote) CloudHub.closeMenu(serverId) else e.session?.closeMenu()
    }

    /**
     * 채팅 화면이 이 서버를 보여 주기 시작하거나([on]) 그만둘 때. 내가 연 서버 창을 둔 채 2분 동안 안 보면 닫는다 —
     * 도스온라인 같은 서버는 열린 창을 0.45초마다 다시 보내서 한 시간에 30MB 쯤 든다. 클라우드 잠수는 이 폰의 데이터가 아니라서 그대로 둔다
     */
    fun watching(serverId: String, on: Boolean) {
        val e = entry(serverId)
        e.watchers += if (on) 1 else -1
        main.removeCallbacksAndMessages(e)
        if (e.watchers == 0) main.postAtTime({ e.session?.closeUnseenWindow { e.watchers == 0 } }, e, SystemClock.uptimeMillis() + UNSEEN_MS)
    }

    fun inventory(serverId: String): Inventory = entries[serverId]?.inventory ?: Inventory.EMPTY

    fun players(serverId: String): PlayerList = entries[serverId]?.players ?: PlayerList.EMPTY

    fun vitals(serverId: String): Vitals? = entries[serverId]?.vitals

    /** 이 서버 잠수를 시작한 뒤의 데이터 사용량 (시작한 적 없으면 null) */
    fun traffic(serverId: String): kr.jamsuham.core.Traffic? = entries[serverId]?.let { if (it.remote) it.remoteTraffic else it.session?.traffic }

    /**
     * 시간당 데이터 사용량 (접속해 있던 시간 기준 평균). 알림과 상태 탭이 똑같이 보이도록 [refreshRates] 를 부를 때(1분마다)만 바뀐다.
     * 1분 미만 접속이면 null (측정 중).
     */
    fun ratePerHour(serverId: String): Long? = rates[serverId]

    /** 서비스가 1분마다 부른다 */
    fun refreshRates() {
        for ((id, e) in entries) {
            val r = (if (e.remote) e.remoteTraffic else e.session?.traffic)?.perHour
            if (r == null) rates.remove(id) else rates[id] = r
        }
    }

    /** 이 서버 리소스팩들의 그림 글자 상태 */
    fun packStates(serverId: String): List<PackState> = entries[serverId]?.packStates?.values?.toList() ?: emptyList()

    fun lastDeath(serverId: String): DeathInfo? = entries[serverId]?.lastDeath

    /** 이 서버 리소스팩의 그림 글자 (없으면 null → 그림 글자는 숨김) */
    fun glyphs(serverId: String): kr.jamsuham.core.pack.PackFonts.FontSet? = entries[serverId]?.glyphs

    /**
     * 팩 [url] 의 그림 글자를 읽어 [e] 에 겹친다 (받아 둔 것이 있으면 기기에서 바로 읽음).
     * 앱이 뒤로 가 있으면 메모리를 아끼려고 읽지 않고, 앱을 다시 열 때 [restoreGlyphs] 가 읽는다.
     * [announce] 채팅에 "N개를 불러왔습니다" 를 남길지 (앱을 다시 열 때 다시 읽는 경우는 조용히).
     */
    private fun loadPack(serverId: String, e: Entry, url: String, announce: Boolean) {
        val token = e.token
        if (!JamsuApp.inForeground) {
            e.packStates[url] = PackState(url, null, error = null, deferred = true)
            notifyGlyphs(serverId)
            return
        }
        // 데이터 절약 모드: 받아 둔 팩이 없으면 새로 받지 않는다 (와이파이에서 다시 접속하면 받음)
        if (AppSettings.saveDataNow() && Glyphs.cached(url) == null &&
            !kr.jamsuham.core.pack.PackFonts.isCached(java.io.File(appContext.filesDir, "packfonts"), url, e.packHashes[url])
        ) {
            e.packStates[url] = PackState(url, null, error = tr("데이터 절약 모드라 받지 않았습니다 (와이파이에서 접속하면 받습니다)", "Not downloaded in data saver mode (downloads on Wi-Fi)"))
            notifyGlyphs(serverId)
            return
        }
        e.packStates[url] = PackState(url, null)
        notifyGlyphs(serverId)
        val server = Store(appContext).server(serverId)
        Glyphs.load(appContext, url, e.packHashes[url].orEmpty(), server?.packWifiOnly ?: true) { set, why ->
            if (e.token !== token) return@load
            if (set == null) {
                e.packStates[url] = PackState(url, null, error = why ?: tr("알 수 없는 오류", "Unknown error"))
                publishLine(serverId, LogLine(System.currentTimeMillis(), LogLine.Kind.SYSTEM, ChatText.of(tr("리소스팩 그림 글자를 불러오지 못했습니다: $why", "Couldn't load resource pack glyphs: $why"))))
                notifyGlyphs(serverId)
                return@load
            }
            e.packStates[url] = PackState(url, set.glyphCount, set.fonts.size, report = set.report)
            // 받아 둔 팩들을 서버가 보낸 순서대로 겹친다
            val sets = e.packUrls.mapNotNull { u -> if (u == url) set else Glyphs.cached(u) }
            e.glyphs = kr.jamsuham.core.pack.PackFonts.FontSet.merge(sets)
            if (announce) {
                val msg = if (set.glyphCount > 0) tr("리소스팩 그림 글자 ${set.glyphCount}개를 불러왔습니다", "Loaded ${set.glyphCount} resource pack glyphs")
                else tr("이 서버의 리소스팩에는 그림 글자가 없습니다", "This server's resource pack has no glyphs")
                publishLine(serverId, LogLine(System.currentTimeMillis(), LogLine.Kind.SYSTEM, ChatText.of(msg)))
            }
            // 지금 쓰는 팩만 기기에 남기고 예전 서버의 팩은 지운다 (저장 공간 절약)
            Glyphs.pruneCache(appContext, entries.values.flatMap { en -> en.packUrls.map { it to en.packHashes[it].orEmpty() } })
            notifyGlyphs(serverId)
        }
    }

    /** 앱이 뒤로 갔다: 그림 글자를 메모리에서 내린다 (큰 팩은 수십 MB). 기기에 받아 둔 파일은 그대로 */
    fun releaseGlyphs() {
        var any = false
        for ((id, e) in entries) {
            if (e.glyphs == null) continue
            e.glyphs = null
            for (url in e.packUrls) e.packStates[url]?.let { if (it.glyphs != null) e.packStates[url] = it.copy(deferred = true) }
            any = true
            notifyGlyphs(id)
        }
        if (any) Glyphs.releaseMemory()
    }

    /** 앱을 다시 열었다: 내렸던(또는 뒤에 있을 때 미뤘던) 그림 글자를 기기에서 다시 읽는다 */
    fun restoreGlyphs() {
        if (!::appContext.isInitialized) return
        for ((id, e) in entries) {
            if (!e.status.state.isActive() && e.session == null && !e.remote) continue
            for (url in e.packUrls.toList()) {
                val st = e.packStates[url]
                if (e.glyphs == null && st != null && !st.skipped && (st.deferred || st.glyphs != null)) loadPack(id, e, url, announce = false)
            }
        }
    }

    private fun notifyGlyphs(serverId: String) {
        for (o in observers.toList()) o.onGlyphs(serverId)
    }

    /** 사망 알림 줄 닫기 */
    fun clearDeath(serverId: String) {
        val e = entries[serverId] ?: return
        if (e.lastDeath == null) return
        e.lastDeath = null
        if (e.remote) CloudHub.clearDeath(serverId)
        for (o in observers.toList()) o.onDeath(serverId, null)
    }

    /** 잠수 중인지 (이 폰에서든 클라우드에서든) */
    fun isActive(serverId: String): Boolean = status(serverId).state.isActive()

    /** 클라우드에서 도는 잠수인지 */
    fun isRemote(serverId: String): Boolean = entries[serverId]?.remote == true

    /**
     * 이 폰에서 직접 잠수 중인 서버들. 알림·서비스 유지·동시 잠수 제한·"이어서 잠수"는 이것만 본다
     * (클라우드 잠수는 폰이 꺼져도 클라우드에서 계속 돌므로 여기 들어가지 않는다).
     */
    fun activeIds(): Set<String> = entries.filter { !it.value.remote && it.value.status.state.isActive() }.keys.toSet()

    val anyActive: Boolean get() = activeIds().isNotEmpty()

    /** 앞의 잠수를 치우고 새로 시작할 자리를 만든다. [keep] 이면 화면의 채팅은 그대로 */
    private fun clear(context: Context, serverId: String, keep: Boolean): Entry {
        appContext = context.applicationContext
        val e = entry(serverId)
        e.token = Any()
        e.session?.shutdown()
        e.session = null
        e.remote = false
        e.remoteTraffic = null
        if (!keep) e.lines.clear()
        // 새 접속에서 서버가 리소스팩을 다시 보내면 그 순서대로 다시 겹친다 (그림 글자는 받기 전까지 이전 것을 그대로 씀)
        e.packUrls.clear()
        e.packHashes.clear()
        e.packStates.clear()
        rates.remove(serverId)
        // 이전 세션의 체력·메뉴·인벤·접속자가 새 접속에 남아 보이지 않게 비운다
        // (토큰을 먼저 바꿔서 이전 세션의 "비움" 알림은 무시되므로 여기서 직접 비움)
        empty(serverId, e)
        return e
    }

    private fun empty(serverId: String, e: Entry) {
        e.vitals = null
        e.menu = null
        e.window = null
        e.inventory = Inventory.EMPTY
        e.players = PlayerList.EMPTY
        for (o in observers.toList()) {
            o.onVitals(serverId, null)
            o.onMenu(serverId, null)
            o.onInventory(serverId, Inventory.EMPTY)
            o.onPlayers(serverId, PlayerList.EMPTY)
        }
    }

    /** 웹과 함께 쓰는 서버의 폰 잠수: 자리를 확인하는 동안([PhoneSeats]) 아직 접속하지 않고 "준비 중" 으로 둔다. 다음은 [start]·[rest]·[leave] */
    fun hold(context: Context, serverId: String) {
        clear(context, serverId, keep = false)
        publishStatus(serverId, SessionStatus(SessionState.PREPARING, tr("다른 곳에서 잠수 중인지 확인하는 중…", "Checking whether you're AFK elsewhere…")))
    }

    /** 게임에 비켜 주고 쉰다: 접속은 끝내되 잠수는 켜 둔 것으로 남긴다 (서비스·알림이 살아 있어야 돌아갈 수 있다) */
    fun rest(serverId: String, message: String) {
        val e = entries[serverId]?.takeIf { !it.remote } ?: return
        end(serverId, e)
        note(serverId, message)
        publishStatus(serverId, SessionStatus(SessionState.WAITING_RECONNECT, message))
    }

    /** 이 폰의 잠수를 그만둔다. [message] = 까닭 (비었으면 사람이 그만둔 것) */
    fun leave(serverId: String, message: String) {
        val e = entries[serverId]?.takeIf { !it.remote } ?: return
        end(serverId, e)
        if (message.isNotEmpty()) note(serverId, message)
        publishStatus(serverId, SessionStatus(SessionState.STOPPED, tr("꺼짐", "Off")))
    }

    private fun end(serverId: String, e: Entry) {
        e.token = Any()
        e.session?.shutdown()
        e.session = null
        empty(serverId, e)
        if (::appContext.isInitialized) MenuNotifier.cancel(appContext, serverId)
    }

    /** 서비스와 [PhoneSeats] 만 부른다. [keep] = 앞의 채팅을 지우지 않는다 */
    fun start(context: Context, serverId: String, config: SessionConfig, credentials: CredentialsProvider, keep: Boolean = false) {
        val e = clear(context, serverId, keep)
        val myToken = Any()
        e.token = myToken
        e.me = Store(context).server(serverId)?.let { if (it.demo) kr.jamsuham.core.demo.DemoServer.NAME else AccountStore(context).get(it.accountId)?.name }
        val listener = object : SessionListener {
            override fun onDuplicateLogin() {
                // 웹과 자리를 맞추는 잠수면 게임인지 확인하고 쉰다. 아니면 이어서 오는 "멈춤" 소식대로 멈춘다
                main.post { if (e.token === myToken) PhoneSeats.kicked(serverId) }
            }

            override fun onStatus(status: SessionStatus) {
                main.post { if (e.token === myToken) publishStatus(serverId, status) }
            }

            override fun onLine(line: LogLine) {
                main.post {
                    if (e.token === myToken) {
                        publishLine(serverId, line)
                        if (line.kind == LogLine.Kind.CHAT && !JamsuApp.inForeground && AppSettings.whisperAlerts) alertWhisper(serverId, e, line)
                    }
                }
            }

            override fun onMenu(menu: Menu?) {
                main.post {
                    if (e.token === myToken) {
                        e.menu = menu
                        for (o in observers.toList()) o.onMenu(serverId, menu)
                        // 앱을 안 보고 있을 때 자동 클릭 규칙에 안 걸리는 메뉴가 열리면 알림으로 알려 준다 (보상 받기 등)
                        if (menu == null) {
                            e.notifiedMenuWindow = -1
                            MenuNotifier.cancel(appContext, serverId)
                        } else if (menu.windowId != e.notifiedMenuWindow && !JamsuApp.inForeground &&
                            config.autoClickRules.none { it.matches(menu) != null }
                        ) {
                            e.notifiedMenuWindow = menu.windowId
                            MenuNotifier.show(appContext, serverId, menu.title.plain)
                        }
                    }
                }
            }

            override fun onWindow(window: ServerWindow?) {
                main.post {
                    if (e.token === myToken) {
                        e.window = window
                        for (o in observers.toList()) o.onWindow(serverId, window)
                    }
                }
            }

            override fun onInventory(inventory: Inventory) {
                main.post {
                    if (e.token === myToken) {
                        e.inventory = inventory
                        for (o in observers.toList()) o.onInventory(serverId, inventory)
                    }
                }
            }

            override fun onVitals(vitals: Vitals?) {
                main.post {
                    if (e.token === myToken) {
                        e.vitals = vitals
                        for (o in observers.toList()) o.onVitals(serverId, vitals)
                    }
                }
            }

            override fun onDialogAction(action: String, value: String) {
                main.post { if (e.token === myToken) for (o in observers.toList()) o.onDialogAction(serverId, action, value) }
            }

            override fun onResourcePack(url: String, hash: String) {
                main.post {
                    if (e.token !== myToken) return@post
                    val server = Store(appContext).server(serverId)
                    if (!url.startsWith("http")) return@post
                    if (server?.packGlyphs == false) {
                        e.packStates[url] = PackState(url, null, skipped = true)
                        notifyGlyphs(serverId)
                        return@post
                    }
                    if (url !in e.packUrls) e.packUrls.add(url)
                    e.packHashes[url] = hash
                    loadPack(serverId, e, url, announce = true)
                }
            }

            override fun onDeath(death: DeathInfo) {
                main.post {
                    if (e.token === myToken) {
                        e.lastDeath = death
                        for (o in observers.toList()) o.onDeath(serverId, death)
                        // 앱을 안 보고 있을 때 죽으면 알림으로 알려 준다
                        if (!JamsuApp.inForeground && AppSettings.deathAlerts) DeathNotifier.show(appContext, serverId, death)
                    }
                }
            }

            override fun onPlayers(list: PlayerList) {
                main.post {
                    if (e.token === myToken) {
                        e.players = list
                        for (o in observers.toList()) o.onPlayers(serverId, list)
                    }
                }
            }
        }
        val s = AfkSession(context.filesDir, config, credentials, listener, log, AndroidDns(context))
        e.session = s
        publishStatus(serverId, SessionStatus(SessionState.PREPARING, tr("준비 중…", "Preparing…")))
        s.start()
    }

    /** 사용자가 끊기 (재접속 안 함) */
    fun stop(serverId: String) {
        val e = entries[serverId] ?: return
        if (e.remote) {
            CloudHub.stop(serverId)
            return
        }
        val s = e.session
        if (s == null || !e.status.state.isActive()) {
            publishStatus(serverId, e.status.copy(state = SessionState.STOPPED, message = tr("꺼짐", "Off"), onlineSinceMs = null))
        } else {
            s.stop()
        }
    }

    /** 서비스가 사라질 때 모든 세션 정리 */
    fun releaseAll() {
        for ((id, e) in entries) {
            if (e.remote) continue
            e.token = null
            e.session?.shutdown()
            e.session = null
            e.players = PlayerList.EMPTY
            e.menu = null
            e.window = null
            e.inventory = Inventory.EMPTY
            if (::appContext.isInitialized) MenuNotifier.cancel(appContext, id)
            if (e.status.state.isActive()) publishStatus(id, e.status.copy(state = SessionState.STOPPED, message = tr("꺼짐", "Off"), onlineSinceMs = null))
        }
    }

    /** 이동 버튼 입력 (이동·웅크리기·문·NPC·[live] 는 폰 잠수만 — 클라우드 잠수는 [CloudMap]) */
    fun setMovement(serverId: String, mask: Int) {
        entries[serverId]?.session?.setMovement(mask)
    }

    /** 조이스틱 입력 (동쪽·남쪽 성분) */
    fun setStick(serverId: String, east: Float, south: Float) {
        entries[serverId]?.session?.setStick(east, south)
    }

    /** 웅크리기 켜기·끄기 */
    fun setSneak(serverId: String, on: Boolean) {
        entries[serverId]?.session?.setSneak(on)
    }

    /** 지금 웅크리는 중인지. 죽거나 다시 접속하면 꺼지고, 머리 위가 막혀 있으면 끄려 해도 켜진 채다 */
    fun sneaking(serverId: String): Boolean = entries[serverId]?.session?.sneaking ?: false

    /** 손이 닿는 가장 가까운 문 우클릭 (열지 말지는 서버가 정함) */
    fun useDoor(serverId: String): DoorUseResult {
        val e = entries[serverId]
        if (e == null || e.remote) return DoorUseResult(DoorUse.NOT_READY, null)
        return e.session?.useDoor() ?: DoorUseResult(DoorUse.NOT_READY, null)
    }

    /** [id] NPC 우클릭 (무슨 일이 일어날지는 서버가 정함). 결과는 [done] 으로 꼭 한 번, 메인 스레드로 */
    fun useNpc(serverId: String, id: Int, done: (NpcUse) -> Unit) {
        val s = entries[serverId]?.takeIf { !it.remote }?.session ?: return done(NpcUse.NOT_READY)
        s.useNpc(id) { r -> main.post { done(r) } }
    }

    /** 미니맵용: 지금 접속 중인 연결 (위치·주변 블록·다른 플레이어) */
    fun live(serverId: String): kr.jamsuham.core.net.McConnection? {
        val e = entries[serverId] ?: return null
        if (e.status.state != SessionState.ONLINE) return null
        return e.session?.liveConnection
    }

    fun sendChat(serverId: String, text: String): Boolean {
        val e = entries[serverId] ?: return false
        if (e.remote) return CloudHub.sendChat(serverId, text)
        return e.session?.sendChat(text) ?: false
    }

    /** 자동완성 후보 요청. 결과는 메인 스레드로 */
    fun requestSuggestions(serverId: String, text: String, callback: (CommandSuggestions?) -> Unit): Boolean {
        val e = entries[serverId] ?: return false
        if (e.remote) return CloudHub.requestSuggestions(serverId, text) { result -> main.post { callback(result) } }
        val s = e.session ?: return false
        return s.requestSuggestions(text) { result -> main.post { callback(result) } }
    }

    // ------------------------------------------------------------ 클라우드 잠수 (CloudHub 가 메인 스레드에서 부른다)

    /**
     * 이 서버를 클라우드 잠수로 표시한다 (이 폰의 세션이 있었으면 정리). 화면에 있던 채팅은 그대로 두고 그 뒤에 잇는다.
     * 돌려주는 값 = 방금 바뀌었는지 (이미 클라우드 화면이면 false)
     */
    fun remoteBegin(context: Context, serverId: String): Boolean {
        appContext = context.applicationContext
        val e = entry(serverId)
        if (e.remote) return false
        val hadLocal = e.session != null || e.status.state.isActive()
        e.token = Any()
        e.session?.shutdown()
        e.session = null
        e.remote = true
        e.remoteTraffic = null
        e.packUrls.clear()
        e.packHashes.clear()
        e.packStates.clear()
        rates.remove(serverId)
        if (hadLocal) {
            // 이 폰에서 잠수하던 서버를 클라우드로 바꿨다: 예전 접속의 체력·메뉴·접속자를 치우고 "꺼짐"으로 알린다
            // → 잠수 서비스가 알림·이어서 잠수 목록을 정리한다
            e.players = PlayerList.EMPTY
            e.vitals = null
            e.menu = null
            e.window = null
            e.inventory = Inventory.EMPTY
            e.lastDeath = null
            for (o in observers.toList()) {
                o.onVitals(serverId, null)
                o.onMenu(serverId, null)
                o.onInventory(serverId, Inventory.EMPTY)
                o.onPlayers(serverId, PlayerList.EMPTY)
                o.onDeath(serverId, null)
            }
            MenuNotifier.cancel(appContext, serverId)
            publishStatus(serverId, SessionStatus(SessionState.IDLE, tr("꺼짐", "Off")))
        }
        return true
    }

    /** 클라우드 잠수 표시를 내린다 (웹과 연결을 끊었거나 이 폰에만 두기로 한 서버) */
    fun remoteEnd(serverId: String, message: String = tr("꺼짐", "Off")) {
        val e = entries[serverId] ?: return
        if (!e.remote) return
        remoteState(serverId, PlayerList.EMPTY, null, null, null, Inventory.EMPTY)
        e.remote = false
        e.remoteTraffic = null
        e.token = Any()
        publishStatus(serverId, SessionStatus(SessionState.STOPPED, message))
    }

    fun remoteStatus(serverId: String, status: SessionStatus) {
        val e = entries[serverId] ?: return
        if (e.remote) publishStatus(serverId, status)
    }

    /** [save] 채팅 기록 파일에도 남길지 (이미 남긴 줄을 다시 받아 화면에만 채울 때는 false) */
    fun remoteLine(serverId: String, line: LogLine, save: Boolean) {
        val e = entries[serverId] ?: return
        if (!e.remote) return
        // 차단한 사람의 채팅은 화면에도 기록에도 남기지 않는다
        if (BlockList.blocks(line)) return
        val buf = e.lines
        buf.addLast(line)
        while (buf.size > MAX_LINES) buf.removeFirst()
        if (save) ChatLog.append(serverId, line)
        noteError(serverId, line)
        for (o in observers.toList()) o.onLine(serverId, line)
    }

    /** 접속자·체력·메뉴·인벤토리를 한꺼번에 맞춘다 (바뀌지 않은 것은 그대로 두려면 remotePlayers 등 개별 함수를 쓴다) */
    fun remoteState(serverId: String, players: PlayerList, vitals: Vitals?, window: ServerWindow?, menu: Menu?, inventory: Inventory) {
        remotePlayers(serverId, players)
        remoteVitals(serverId, vitals)
        remoteWindow(serverId, window)
        remoteMenu(serverId, menu)
        remoteInventory(serverId, inventory)
    }

    fun remotePlayers(serverId: String, list: PlayerList) {
        val e = entries[serverId] ?: return
        if (!e.remote) return
        e.players = list
        for (o in observers.toList()) o.onPlayers(serverId, list)
    }

    fun remoteVitals(serverId: String, vitals: Vitals?) {
        val e = entries[serverId] ?: return
        if (!e.remote) return
        e.vitals = vitals
        for (o in observers.toList()) o.onVitals(serverId, vitals)
    }

    fun remoteMenu(serverId: String, menu: Menu?) {
        val e = entries[serverId] ?: return
        if (!e.remote) return
        e.menu = menu
        for (o in observers.toList()) o.onMenu(serverId, menu)
        if (menu == null) {
            e.notifiedMenuWindow = -1
            if (::appContext.isInitialized) MenuNotifier.cancel(appContext, serverId)
        }
    }

    fun remoteWindow(serverId: String, window: ServerWindow?) {
        val e = entries[serverId] ?: return
        if (!e.remote) return
        e.window = window
        for (o in observers.toList()) o.onWindow(serverId, window)
    }

    fun remoteInventory(serverId: String, inventory: Inventory) {
        val e = entries[serverId] ?: return
        if (!e.remote) return
        e.inventory = inventory
        for (o in observers.toList()) o.onInventory(serverId, inventory)
    }

    fun remoteDialogAction(serverId: String, action: String, value: String) {
        if (entries[serverId]?.remote == true) for (o in observers.toList()) o.onDialogAction(serverId, action, value)
    }

    fun remoteDeath(serverId: String, death: DeathInfo?) {
        val e = entries[serverId] ?: return
        if (!e.remote || e.lastDeath == death) return
        e.lastDeath = death
        for (o in observers.toList()) o.onDeath(serverId, death)
    }

    fun remoteTraffic(serverId: String, traffic: kr.jamsuham.core.Traffic?) {
        val e = entries[serverId] ?: return
        if (!e.remote) return
        e.remoteTraffic = traffic
        val r = traffic?.perHour
        if (r == null) rates.remove(serverId) else rates[serverId] = r
    }

    /** 클라우드 세션이 받은 리소스팩 주소들 (순서대로). 그림 글자는 이 폰이 직접 받아 채팅에 그린다 */
    fun remotePacks(serverId: String, packs: List<Pair<String, String>>) {
        val e = entries[serverId] ?: return
        if (!e.remote || !::appContext.isInitialized) return
        val server = Store(appContext).server(serverId)
        val urls = packs.map { it.first }.filter { it.startsWith("http") }
        // 이미 다 읽었으면 그대로 둔다 (실패했던 팩이 있으면 아래에서 다시 시도)
        if (urls == e.packUrls && urls.all { u -> e.packStates[u]?.let { it.error == null } == true }) return
        // 새 접속에서 팩이 바뀌었으면 예전 팩 표시를 지운다
        e.packUrls.retainAll(urls.toSet())
        e.packStates.keys.retainAll(urls.toSet())
        for ((url, hash) in packs) {
            if (!url.startsWith("http")) continue
            if (server?.packGlyphs == false) {
                e.packStates[url] = PackState(url, null, skipped = true)
                continue
            }
            // 이미 읽었거나 읽는 중이면 다시 받지 않는다 (실패했던 것만 다시 시도)
            val st = e.packStates[url]
            val known = url in e.packUrls && st != null && st.error == null && !st.skipped
            if (url !in e.packUrls) e.packUrls.add(url)
            e.packHashes[url] = hash
            if (!known) loadPack(serverId, e, url, announce = false)
        }
        notifyGlyphs(serverId)
    }

    fun onNetworkAvailable() {
        for (e in entries.values) e.session?.onNetworkAvailable()
    }

    fun clearLines(serverId: String) {
        entries[serverId]?.lines?.clear()
    }

    /** 방금 차단한 사람의 줄을 모든 서버의 화면에서 지운다 ([BlockList.add] 가 부른다) */
    fun purgeBlocked() {
        for ((id, e) in entries) {
            if (e.lines.removeAll { BlockList.blocks(it) }) for (o in observers.toList()) o.onLinesReset(id)
        }
    }

    /** 채팅 한 줄을 화면에서 숨긴다 (이 줄만. 채팅 기록 파일에는 이미 적힌 대로 남는다) */
    fun hideLine(serverId: String, line: LogLine) {
        val e = entries[serverId] ?: return
        if (e.lines.removeAll { it === line }) for (o in observers.toList()) o.onLinesReset(serverId)
    }

    fun note(serverId: String, text: String, kind: LogLine.Kind = LogLine.Kind.SYSTEM) {
        publishLine(serverId, LogLine(System.currentTimeMillis(), kind, ChatText.of(text)))
    }

    private fun publishStatus(serverId: String, s: SessionStatus) {
        entry(serverId).status = s
        for (o in observers.toList()) o.onStatus(serverId, s)
    }

    private fun publishLine(serverId: String, line: LogLine) {
        // 차단한 사람의 채팅은 화면에도 기록에도 남기지 않는다
        if (BlockList.blocks(line)) return
        val buf = entry(serverId).lines
        buf.addLast(line)
        while (buf.size > MAX_LINES) buf.removeFirst()
        ChatLog.append(serverId, line)
        noteError(serverId, line)
        for (o in observers.toList()) o.onLine(serverId, line)
    }

    /** 폰 잠수에 온 귓말을 알린다 (클라우드 잠수의 것은 서버가 푸시로 보낸다). 차단한 사람의 것은 아니다 */
    private fun alertWhisper(serverId: String, e: Entry, line: LogLine) {
        if (BlockList.blocks(line)) return
        val w = Whispers.read(line.text.plain, e.me) { name -> e.players.players.any { it.name.equals(name, ignoreCase = true) } } ?: return
        if (w.isFrom(BlockList.list().map { it.name })) return
        WhisperNotifier.show(appContext, serverId, Store(appContext).server(serverId)?.displayName ?: tr("서버", "Server"), w, line.timeMs)
    }

    /** 화면에 나온 오류 줄(킥 사유, 멈춘 이유)을 "오류 보내기"의 최근 기록에 넣는다 */
    private fun noteError(serverId: String, line: LogLine) {
        if (line.kind != LogLine.Kind.ERROR) return
        val name = if (::appContext.isInitialized) Store(appContext).server(serverId)?.displayName else null
        CrashLog.noteLine("[" + (name ?: serverId) + "] " + line.text.plain)
    }
}

fun SessionState.isActive(): Boolean =
    this == SessionState.PREPARING || this == SessionState.CONNECTING ||
        this == SessionState.ONLINE || this == SessionState.WAITING_RECONNECT
