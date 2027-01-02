package kr.jamsuham.app

import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.google.gson.JsonObject
import kr.jamsuham.core.DeathInfo
import kr.jamsuham.core.Inventory
import kr.jamsuham.core.LogLine
import kr.jamsuham.core.Menu
import kr.jamsuham.core.PlayerList
import kr.jamsuham.core.SessionState
import kr.jamsuham.core.SessionStatus
import kr.jamsuham.core.Traffic
import kr.jamsuham.core.Vitals
import kr.jamsuham.core.cloud.CloudClient
import kr.jamsuham.core.cloud.CloudEntry
import kr.jamsuham.core.cloud.CloudException
import kr.jamsuham.core.cloud.CloudStream
import kr.jamsuham.core.cloud.FeedbackDesk
import kr.jamsuham.core.cloud.FeedbackItem
import kr.jamsuham.core.cloud.ListSync
import kr.jamsuham.core.cloud.NpcRef
import kr.jamsuham.core.cloud.PhoneIn
import kr.jamsuham.core.cloud.PhoneSeat
import kr.jamsuham.core.cloud.PhonesIn
import kr.jamsuham.core.cloud.Wire
import kr.jamsuham.core.cloud.arr
import kr.jamsuham.core.cloud.bool
import kr.jamsuham.core.cloud.int
import kr.jamsuham.core.cloud.long
import kr.jamsuham.core.cloud.PushServer
import kr.jamsuham.core.cloud.npcRef
import kr.jamsuham.core.cloud.obj
import kr.jamsuham.core.cloud.str
import kr.jamsuham.core.net.CommandSuggestions
import kr.jamsuham.core.window.ServerWindow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.Executors

/**
 * 웹(잠수크래프트 클라우드)과의 연결. 웹의 계정 창에서 만든 코드로 이 폰을 회원 하나에 잇고(설정 → 웹·게임 연결),
 * 서버 목록·웨이포인트·차단 목록을 함께 쓰며, 클라우드에서 도는 잠수를 이 앱의 화면으로 보고 조작한다.
 *
 * 클라우드에서 온 내용은 [SessionHub] 의 remote* 함수로 넣어서 채팅 화면이 폰 잠수와 똑같이 그린다. 이 폰의 잠수가 웹·게임과 자리를 맞추는 것은 [PhoneSeats].
 * 함수는 모두 메인 스레드에서 부르고, 네트워크는 백그라운드 스레드에서 한다.
 */
object CloudHub {
    private const val PREFS = "jamsuham_cloud"
    /** 연결 기록의 모양. 1 = 예전(v2 클라우드)의 계정마다 하나인 연결 — 지금 서버에서는 쓸 수 없다 */
    private const val FORMAT = 2
    /** 폰에서 고쳤는데 아직 웹에 못 올린 서버 (폰의 id) */
    private const val DIRTY = "dirty"
    /** 폰에서 지웠는데 웹에서도 지워졌는지 모르는 서버 (웹의 id) */
    private const val GONE = "gone"
    /** 연결할 때 폰과 웹의 설정이 달라서 어느 쪽 것을 쓸지 아직 안 고른 서버 (폰의 id) */
    private const val UNDECIDED = "undecided"
    /** 이 폰에서 고른 계정을 아직 웹에 못 알린 서버 (폰의 id). 웹에 없는 계정이면 웹에 생길 때까지 남는다 */
    private const val ACCOUNT = "account"
    /** 웨이포인트가 웹의 한도를 넘어 일부가 이 폰에만 있다고 알린 서버 (폰의 id) */
    private const val OVER = "over"
    /** 이 폰에만 있는 서버를 웹에도 넣을지 아직 답을 듣지 못했다 */
    private const val OFFER = "offer"
    /** 아직 웹에 못 올린 차단·해제: "+이름\tuuid" 또는 "-이름" */
    private const val BLOCKS = "blk"
    private const val DRAFT = "fbDraft"
    /** 건의·문의에 붙이기로 하고 아직 다 올리지 못한 사진 ("건의 id 장수") */
    private const val PICS = "fbPics"
    /** 화면에 안 보이는 동안 모아 두는 채팅 줄 수 (처음 붙을 때 서버가 주는 수와 같다) */
    private const val SPARE_LINES = 300
    /** 웹이 만든 웨이포인트 번호는 이보다 길지 않다 → 더 긴 것(폰이 만든 UUID 36자)은 아직 웹에 못 올린 것 */
    private const val WEB_WAYPOINT_ID = 32
    private const val WAYPOINT_NAME = 30
    /** 웹은 웨이포인트를 서버마다 이만큼 받는다 */
    private const val WEB_WAYPOINTS = 100

    private val main = Handler(Looper.getMainLooper())
    /** 채팅·클릭 같은 조작은 보낸 순서대로 */
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "jamsuham-cloud").apply { isDaemon = true } }
    private lateinit var app: Context
    /** 서버 목록 (이벤트마다 새로 만들면 목록을 매번 다시 해석하므로 하나를 계속 쓴다) */
    private val store: Store by lazy { Store(app) }
    private val accounts: AccountStore by lazy { AccountStore(app) }
    private val sp: SharedPreferences get() = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private class Conn(val token: String) {
        val client = CloudClient(url, token, userAgent)
        var stream: CloudStream? = null
        var connected = false
        var error: String? = null
        /** 앱과 웹의 형식 번호가 다를 때의 안내 (연결돼 있어도 보여 준다) */
        var notice: String? = null
        /** 클라우드 잠수에 들어와 있는 폰들([Box.phones]) 가운데 이 폰의 번호. 3.12.0 보다 예전 서버면 null */
        var me: String? = null
        /** 폰 시계 - 서버 시계 (접속 시간·재접속까지 남은 시간을 폰 시계로 맞춰 보여 주려고) */
        var skew = 0L
        /** 이 프로세스에서 받은 마지막 줄 순번 (끊겼다 붙을 때 이어 받는 기준) */
        @Volatile var memSeq = 0L
        /** 건의·문의. 화면이 아니라 연결마다 하나라서, 화면을 닫아도 보내던 것이 이어진다 */
        val feedback: FeedbackDesk = FeedbackDesk(client, back = ::background, main = { main.post(it) }, changed = { onFeedback?.invoke() }, lost = { if (conn === this) authLost() },
            kept = ids(PICS).associate { it.substringBefore(' ') to (it.substringAfter(' ').toIntOrNull() ?: 0) },
            keep = { now -> if (conn === this) sp.edit().putStringSet(PICS, now.map { (id, n) -> "$id $n" }.toSet()).apply() })
    }

    /** 웹의 서버 하나의 지금 모습: 붙을 때 통째로 받고(hello), 그 뒤로는 소식마다 고친다 */
    private class Box(var entry: CloudEntry) {
        /** 웹에서 고른 마인크래프트 계정 ([plain]) */
        var account: String? = null
        var status = SessionStatus(SessionState.IDLE, tr("꺼짐", "Off"))
        var players: PlayerList = PlayerList.EMPTY
        var vitals: Vitals? = null
        var menu: Menu? = null
        var window: ServerWindow? = null
        var inventory: Inventory = Inventory.EMPTY
        /** 버리기를 잠근 칸 */
        var locked: Set<Int> = emptySet()
        /** 손이 닿는 문 (open·close·ironOpen·ironClose, 없으면 null) */
        var door: String? = null
        /** 손이 닿는 것 가운데 누를 것이 NPC 면 그것 (문이 먼저거나 없으면 null. 예전 서버는 보내지 않는다) */
        var npc: NpcRef? = null
        var death: DeathInfo? = null
        /** 이번 접속에서 서버가 보낸 리소스팩 (주소, SHA-1) */
        var packs: List<Pair<String, String>> = emptyList()
        var traffic: Traffic? = null
        var pos: Wire.Pos? = null
        var waypoints: List<CloudClient.Spot> = emptyList()
        /** 이 잠수에 들어와 있는 폰들 (꺼져 있으면 마지막으로 들은 것). 예전 서버면 null */
        var phones: List<PhoneIn>? = null
        /** 화면에 안 보이는 동안(이 폰에서 잠수 중인 서버 등) 온 채팅과, 그것을 기록 파일에도 남길지 → 클라우드 화면으로 바뀔 때 채운다 */
        val spare = ArrayDeque<Pair<LogLine, Boolean>>()
    }

    /** 웹에 연결된 마인크래프트 계정. [uuid] 는 웹이 쓰는 모양 그대로 */
    private class WebAccount(val uuid: String, val name: String)

    private class License(val active: Boolean, val until: Long?, val suspended: Boolean)

    private var conn: Conn? = null
    private val boxes = LinkedHashMap<String, Box>()
    private var webAccounts: Map<String, WebAccount> = emptyMap()
    /** 웹이 알려 준 "누가 어디에 들어가 있는지" (클라우드·게임·폰) */
    private var holders: List<CloudClient.Holder> = emptyList()
    private var license: License? = null
    /** 채팅 기록 파일에 남긴 마지막 줄 순번 (순번은 시각이 바탕이라 다시 연결해도 늘 커진다) */
    private var loggedSeq = 0L
    private var foreground = false
    private var seqSavePending = false
    private val saveSeq = Runnable { persistSeq() }

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        if (sp.getInt("v", 1) < FORMAT) {
            for (s in store.servers()) if (s.cloud) store.saveServer(s.copy(cloud = false))
            sp.edit().clear().putInt("v", FORMAT).apply()
        }
        loggedSeq = sp.getLong("seq", 0L)
        sp.getString("token", null)?.let { sealed ->
            val token = AccountStore.openSecret(sealed)
            if (token != null) conn = Conn(token) else drop()
        }
        SessionHub.addObserver(object : SessionHub.Observer {
            override fun onStatus(serverId: String, status: SessionStatus) {
                // 이 폰의 잠수가 끝났다: 클라우드가 이어받았으면(또는 클라우드용 서버면) 클라우드의 모습으로 바꾼다
                if (conn != null && !status.state.isActive() && !SessionHub.isRemote(serverId)) main.post { show(serverId) }
            }
        })
    }

    private val userAgent: String by lazy {
        val v = try {
            app.packageManager.getPackageInfo(app.packageName, 0).versionName
        } catch (_: Throwable) {
            null
        }
        "Jamsucraft/${v ?: "?"} (Android)"
    }

    /** 웹의 주소: 빌드할 때 넣은 값 (저장소 변수 CLOUD_URL), 없으면 공식 주소 */
    val url: String by lazy {
        try {
            app.packageManager.getApplicationInfo(app.packageName, PackageManager.GET_META_DATA).metaData?.getString("kr.jamsuham.CLOUD_URL")?.trim()
        } catch (_: Throwable) {
            null
        }?.takeIf { it.isNotEmpty() } ?: "https://jamsucraft.com"
    }

    // ------------------------------------------------------------ 연결·해제

    val linked: Boolean get() = conn != null

    /** 지금 웹과 이어져 있는지 (앱을 보는 동안만) */
    val connected: Boolean get() = conn?.connected == true

    /** 연결한 회원의 이름 */
    val member: String get() = sp.getString("member", null).orEmpty()

    /** '다음부터 묻지 않기': 클라우드와 폰 사이에서 이어받을 때 묻지 않는다 (웹의 ⚙ 설정과 같은 값) */
    val noAsk: Boolean get() = sp.getBoolean("noAsk", false)

    fun setNoAsk(on: Boolean) {
        sp.edit().putBoolean("noAsk", on).apply()
        val c = conn ?: return
        io.execute {
            val failed = attempt { c.client.setting("takeNoAsk", on) } ?: return@execute
            main.post { if (conn === c && !lost(failed)) say(tr("웹에 저장하지 못했습니다: ${why(failed)}", "Couldn't save to the web: ${why(failed)}")) }
        }
    }

    /** 같은 연결로 요청을 보낼 다른 객체 ([PhoneSeats] 용). 연결돼 있지 않으면 null */
    fun newClient(): CloudClient? = conn?.let { CloudClient(url, it.token, userAgent) }

    /** 웹에서 만든 [code] 로 이 폰을 연결한다. [done] = 성공이면 null, 아니면 이유 (메인 스레드에서) */
    fun link(code: String, done: (String?) -> Unit) = background {
        val client = CloudClient(url, null, userAgent)
        var name = ""
        val failed = attempt {
            val api = client.info().int("api") ?: 0
            if (api > Wire.API) throw CloudException(426, "old_app", tr("앱을 업데이트한 뒤 다시 연결해 주세요", "Please update the app, then link again"))
            if (api < Wire.API) throw CloudException(426, "old_web", tr("웹이 아직 이 앱의 연결을 지원하지 않습니다", "The web doesn't support linking this app yet"))
            name = client.claim(code.trim(), Build.MODEL ?: "Android")
        }
        main.post {
            if (failed != null) return@post done(why(failed))
            if (conn != null) drop()
            val token = client.token ?: return@post done("?")
            sp.edit().putString("token", AccountStore.sealSecret(token)).putString("member", name).putBoolean("fresh", true).apply()
            conn = Conn(token)
            listen()
            done(null)
        }
    }

    /** 게임 연결 코드 창([GameCode])이 떠 있는 동안: 이어진 게임의 이름을 듣는다 */
    var onGame: ((String) -> Unit)? = null

    /** 게임에 적을 연결 코드를 만든다. [done] = 코드와 끝나는 때(이 폰의 시계) 또는 안 된 까닭 (둘 다 없으면 그 사이 연결이 풀린 것). 메인 스레드에서 */
    fun gameCode(done: (made: Pair<String, Long>?, problem: String?) -> Unit) {
        val c = conn ?: return done(null, null)
        background {
            var made: Pair<String, Long>? = null
            val failed = attempt { made = c.client.linkCode() }
            main.post {
                when {
                    conn !== c || failed != null && lost(failed) -> done(null, null)
                    // 3.11.2 보다 예전 서버
                    (failed as? CloudException)?.code == "not_allowed" -> done(null, tr(
                        "웹이 아직 앱에서 코드 만들기를 지원하지 않습니다. 웹의 계정 → '게임·앱 연결' → [연결 코드 만들기]에서 만들어 주세요.",
                        "The web can't create codes for the app yet. Create one on the web under Account → 'Link the game or app' → [Create a link code].",
                    ))
                    failed != null -> done(null, why(failed))
                    else -> done(made?.let { (code, until) -> code to until + c.skew }, null)
                }
            }
        }
    }

    /** 건의·문의 ([FeedbackActivity]). 연결돼 있지 않으면 null */
    val feedback: FeedbackDesk? get() = conn?.feedback

    /** 아직 안 본 답이 있는 건의·문의의 수 */
    var feedbackUnread = 0
        private set

    /** 건의·문의 화면이 보이는 동안: 보일 것이 바뀌었다고 듣는다 */
    var onFeedback: (() -> Unit)? = null

    /** 건의·문의 화면에서 쓰던 글 (앱이 꺼져도 남게). 연결이 풀리면 지운다 */
    var feedbackDraft: String?
        get() = sp.getString(DRAFT, null)
        set(v) = sp.edit().putString(DRAFT, v).apply()

    /** 운영자가 이 회원의 이용을 막았다 */
    val suspended: Boolean get() = license?.suspended == true

    /** 이 폰의 연결만 끊는다. 웹에 있는 서버와 클라우드 잠수는 그대로다 */
    fun unlink() {
        val c = conn ?: return
        drop()
        background { attempt { c.client.logout() } }
    }

    /** 웹에서 이 기기를 로그아웃시켰거나 연결이 만료됐다 */
    fun authLost() {
        if (conn == null) return
        drop()
        say(tr("웹과의 연결이 풀렸습니다. 다시 쓰려면 설정 → 웹·게임 연결에서 코드를 적어 주세요", "The link with the web was removed. To use it again, enter a code in Settings → Link the web and game"))
    }

    private fun drop() {
        persistSeq()
        val c = conn
        conn = null
        PhoneSeats.unlink()
        Push.unlinked()
        c?.stream?.stop()
        Questions.cancel("settings")
        Questions.cancel("share")
        val e = sp.edit()
        for (key in listOf("token", "member", "fresh", DIRTY, GONE, UNDECIDED, ACCOUNT, OVER, OFFER, BLOCKS, DRAFT, PICS)) e.remove(key)
        e.apply()
        boxes.clear()
        pushing.clear()
        starting.clear()
        refused.clear()
        webAccounts = emptyMap()
        holders = emptyList()
        license = null
        feedbackUnread = 0
        onFeedback?.invoke()
        // 함께 쓰던 표시(cloudId)는 남겨 둔다 — 같은 회원에 다시 연결하면 그대로 이어진다. 그동안은 이 폰에서 잠수하는 서버
        for (s in store.servers()) {
            if (SessionHub.isRemote(s.id)) SessionHub.remoteEnd(s.id)
            if (s.cloud) store.saveServer(s.copy(cloud = false))
        }
    }

    // ------------------------------------------------------------ 실시간 연결

    /** 앱을 열었다: 클라우드의 상태·채팅을 다시 받기 시작한다 */
    fun onForeground() {
        // 화면을 꺼 둔 사이 말없이 죽었을 수 있는 연결은 알아챌 때까지 기다리지 않고 새로 붙는다
        if (conn?.stream?.stale == true) onBackground()
        foreground = true
        listen()
    }

    /** 앱을 안 보는 동안은 끊어 둔다 (잠수는 클라우드에서 계속 돌고, 다시 열면 그 사이의 채팅을 이어 받는다) */
    fun onBackground() {
        foreground = false
        persistSeq()
        val c = conn ?: return
        c.stream?.stop()
        c.stream = null
        c.connected = false
        c.error = null
        for (e in ears.toList()) e.live(false)
    }

    fun onNetworkAvailable() {
        conn?.stream?.retryNow()
    }

    private fun listen() {
        val c = conn ?: return
        if (!foreground || c.stream != null) return
        // 소식 연결은 요청과 다른 객체로 (한 객체를 같이 쓰면 끊을 때 엉킨다)
        val client = newClient() ?: return
        lateinit var mine: CloudStream
        mine = CloudStream(client, { c.memSeq.takeIf { it > 0 } }, object : CloudStream.Listener {
            private fun here(job: () -> Unit) = main.post { if (conn === c && c.stream === mine) job() }
            override fun onConnection(connected: Boolean, error: String?) {
                here {
                    // 붙었다는 표시는 지금 모습(hello)을 받은 뒤에 켠다
                    if (connected) return@here
                    c.connected = false
                    c.error = error ?: "?"
                    for (e in ears.toList()) e.live(false)
                }
            }
            override fun onEvent(type: String, data: JsonObject, id: Long?) {
                here { heard(c, type, data) }
            }
            override fun onAuthLost() {
                here { authLost() }
            }
        })
        c.stream = mine
        mine.start()
    }

    private var rejoinedAt = 0L

    /** 소식이 이어지지 않는다: 다시 붙어서 지금 모습(hello)을 통째로 받는다. 10초에 한 번까지 */
    private fun rejoin(c: Conn): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - rejoinedAt < 10_000) return false
        rejoinedAt = now
        c.stream?.stop()
        c.stream = null
        listen()
        return true
    }

    private fun heard(c: Conn, type: String, d: JsonObject) {
        when (type) {
            "hello" -> return hello(c, d)
            "line" -> return line(c, d)
            "presence" -> {
                holders = CloudClient.parseHolders(d)
                return
            }
            "license" -> {
                license = license(d)
                onFeedback?.invoke()
                return
            }
            "feedback" -> return feedbackNews(c, d)
            "settings" -> return settings(d.obj("settings"))
            "blocks" -> return takeBlocks(d)
            "newDevice" -> return onGame?.takeIf { d.str("kind") == "game" }?.invoke(d.str("label") ?: "?") ?: say(tr("웹에 새 기기가 연결되었습니다: ${d.str("label") ?: "?"} (본인이 아니면 웹의 계정 창에서 로그아웃시키세요)", "A new device was linked on the web: ${d.str("label") ?: "?"} (if this wasn't you, sign it out in the web's Account window)"))
            "entry" -> {
                val b = d.obj("session")?.let(::box) ?: return
                boxes.put(b.entry.id, b)?.let { b.spare.addAll(it.spare) }
                sync()
                rowOf(b.entry.id)?.let { show(it.id) }
                return
            }
            "entryRemoved" -> {
                val web = d.str("id") ?: return
                boxes.remove(web)
                mark(GONE, web, false)
                rowOf(web)?.let(::orphan)
                return
            }
        }
        // 서버 하나의 소식: 모습을 적어 두고, 클라우드 화면으로 보고 있는 서버면 화면에도
        val web = d.str("sid") ?: return
        val b = boxes[web] ?: return
        val row = rowOf(web)?.id
        val id = row?.takeIf(SessionHub::isRemote)
        when (type) {
            "status" -> {
                b.status = Wire.parseStatus(d.obj("status"))
                if (id != null && (!b.status.state.isActive() || inside(id, b))) SessionHub.remoteStatus(id, local(b.status)) else row?.let(::show)
            }
            // 이 폰이 들어갔거나 나갔으면 화면을 바꾼다
            "phones" -> {
                b.phones = PhonesIn.parse(d)
                if (row != null && b.status.state.isActive() && inside(row, b) != (id != null)) show(row)
            }
            "players" -> {
                b.players = Wire.parsePlayers(d.obj("players"))
                id?.let { SessionHub.remotePlayers(it, b.players) }
            }
            "vitals" -> {
                b.vitals = Wire.parseVitals(d.get("vitals"))
                id?.let { SessionHub.remoteVitals(it, b.vitals) }
            }
            "menu" -> {
                b.menu = Wire.parseMenu(d.get("menu"))
                id?.let { SessionHub.remoteMenu(it, b.menu) }
            }
            "window" -> {
                val e = d.get("window")
                b.window = Wire.readWindow(b.window, e)
                // 바뀐 줄만 온 소식인데 앞 모습이 달라 잇지 못했다: 다시 붙어서 통째로 받는다
                if (b.window == null && (e as? JsonObject)?.has("from") == true && rejoin(c)) return
                id?.let { SessionHub.remoteWindow(it, b.window) }
            }
            "inventory" -> {
                b.inventory = Wire.parseInventory(d.obj("inventory"))
                b.locked = slots(d)
                id?.let { SessionHub.remoteInventory(it, b.inventory) }
            }
            "death" -> {
                b.death = Wire.parseDeath(d.get("death"))
                id?.let { SessionHub.remoteDeath(it, b.death) }
            }
            "traffic" -> {
                b.traffic = traffic(d.obj("traffic"))
                id?.let { SessionHub.remoteTraffic(it, b.traffic) }
            }
            "pack" -> {
                b.packs = packs(d)
                id?.let { SessionHub.remotePacks(it, b.packs) }
            }
            "dialogAction" -> id?.let { SessionHub.remoteDialogAction(it, d.str("action") ?: "", d.str("value") ?: "") }
            "waypoints" -> {
                b.waypoints = CloudClient.parseWaypoints(d.get("waypoints"))
                row?.let { takeWaypoints(it, b) }
            }
            "pos" -> b.pos = Wire.parsePos(d.get("pos"))
            "door" -> b.door = d.str("door")
            "npc" -> b.npc = npcRef(d.get("npc"))
        }
        if (id != null) for (e in ears.toList()) if (e.serverId == id) e.heard(type, d)
    }

    private fun hello(c: Conn, d: JsonObject) {
        c.connected = true
        c.error = null
        val api = d.int("api") ?: Wire.API
        c.notice = when {
            api > Wire.API -> tr("앱을 업데이트해 주세요 (웹이 더 새 버전)", "Please update the app (the web is newer)")
            api < Wire.API -> tr("웹이 아직 예전 버전이라 일부가 다르게 보일 수 있습니다", "The web is an older version, so some things may look different")
            else -> null
        }
        c.me = d.str("device")
        d.long("serverTime")?.let { c.skew = System.currentTimeMillis() - it }
        d.obj("member")?.let { m ->
            m.str("name")?.let { sp.edit().putString("member", it).apply() }
            settings(m.obj("settings"))
        }
        license = d.obj("license")?.let(::license)
        Push.hello(PushServer.parse(d.obj("push")))
        feedbackUnread = d.int("feedbackUnread") ?: 0
        if (onFeedback != null) c.feedback.load()
        webAccounts = d.arr("accounts").mapNotNull { it as? JsonObject }.mapNotNull { a -> a.str("uuid")?.let { WebAccount(it, a.str("name") ?: "?") } }.associateBy { plain(it.uuid) }
        holders = CloudClient.parseHolders(d)
        val before = HashMap(boxes)
        boxes.clear()
        for (el in d.arr("sessions")) {
            val b = (el as? JsonObject)?.let(::box) ?: continue
            before[b.entry.id]?.let { b.spare.addAll(it.spare) }
            boxes[b.entry.id] = b
        }
        for (web in ids(GONE)) if (web !in boxes) mark(GONE, web, false)
        if (sp.getBoolean("fresh", false)) firstMeet()
        takeBlocks(d)
        sendBlocks(blockQueue())
        // 이 폰에서 고른 계정을 그 사이 웹에 연결했으면 이제 알린다
        for (id in ids(ACCOUNT)) if (store.server(id)?.let(::accountFor) != null) mark(DIRTY, id, true)
        sync()
        for (s in store.servers()) show(s.id)
        for (e in ears.toList()) e.live(true)
        askFirst()
    }

    /** 내 건의·문의가 바뀌었다: 답이 왔거나([item][FeedbackItem]), 웹이나 다른 폰에서 보내거나 봤다 */
    private fun feedbackNews(c: Conn, d: JsonObject) {
        feedbackUnread = d.int("unread") ?: 0
        if (onFeedback != null) c.feedback.load()
        val item = d.obj("item") ?: return
        val what = FeedbackItem.kindName(item.str("kind").orEmpty()) + " · " + FeedbackItem.statusName(item.str("status").orEmpty())
        say(tr("건의·문의에 새 답이 있습니다 ($what)", "There is a new reply to your feedback ($what)"))
    }

    private fun line(c: Conn, d: JsonObject) {
        val (seq, line) = Wire.parseLine(d)
        if (seq <= c.memSeq) return
        c.memSeq = seq
        val save = seq > loggedSeq
        if (save) {
            loggedSeq = seq
            // 5초에 한 번만 저장한다 (줄이 올 때마다 미루면 채팅이 계속 오는 서버에서는 영영 저장되지 않는다)
            if (!seqSavePending) {
                seqSavePending = true
                main.postDelayed(saveSeq, 5000)
            }
        }
        val web = d.str("sid") ?: return
        val id = rowOf(web)?.id?.takeIf(SessionHub::isRemote)
        if (id != null) return SessionHub.remoteLine(id, line, save)
        val spare = boxes[web]?.spare ?: return
        spare.addLast(line to save)
        while (spare.size > SPARE_LINES) spare.removeFirst()
    }

    /** 채팅 기록 파일에 남긴 마지막 줄 순번을 저장한다 (앱이 꺼졌다 켜져도 같은 줄을 두 번 남기지 않게) */
    fun persistSeq() {
        if (!::app.isInitialized) return
        main.removeCallbacks(saveSeq)
        seqSavePending = false
        if (loggedSeq > 0 && sp.getLong("seq", 0L) != loggedSeq) sp.edit().putLong("seq", loggedSeq).apply()
    }

    // ------------------------------------------------------------ 받은 것 읽기

    private fun box(o: JsonObject): Box? {
        val b = Box(Wire.parseEntry(o.obj("entry") ?: return null) ?: return null)
        b.account = o.str("account")?.let(::plain)
        b.status = Wire.parseStatus(o.obj("status"))
        b.players = Wire.parsePlayers(o.obj("players"))
        b.vitals = Wire.parseVitals(o.get("vitals"))
        b.menu = Wire.parseMenu(o.get("menu"))
        b.window = Wire.readWindow(null, o.get("window"))
        b.inventory = Wire.parseInventory(o.obj("inventory"))
        b.locked = slots(o)
        b.door = o.str("door")
        b.npc = npcRef(o.get("npc"))
        b.death = Wire.parseDeath(o.get("death"))
        b.packs = packs(o)
        b.traffic = traffic(o.obj("traffic"))
        b.pos = Wire.parsePos(o.get("pos"))
        b.waypoints = CloudClient.parseWaypoints(o.get("waypoints"))
        b.phones = PhonesIn.parse(o)
        return b
    }

    private fun slots(o: JsonObject): Set<Int> = o.arr("locked").mapNotNull { runCatching { it.asInt }.getOrNull() }.toSet()

    private fun packs(o: JsonObject): List<Pair<String, String>> =
        o.arr("packs").mapNotNull { it as? JsonObject }.mapNotNull { p -> p.str("url")?.let { it to (p.str("hash") ?: "") } }

    private fun traffic(o: JsonObject?): Traffic? = if (o == null) null else Traffic(o.long("rx") ?: 0L, o.long("tx") ?: 0L, o.long("onlineMs") ?: 0L)

    private fun license(o: JsonObject) = License(o.bool("active") == true, o.long("until"), o.str("source") == "suspended")

    private fun settings(o: JsonObject?) {
        val on = o?.bool("takeNoAsk") ?: return
        if (on != noAsk) sp.edit().putBoolean("noAsk", on).apply()
    }

    private fun local(s: SessionStatus): SessionStatus {
        val skew = conn?.skew ?: 0L
        return if (skew == 0L) s else s.copy(onlineSinceMs = s.onlineSinceMs?.plus(skew), nextAttemptAtMs = s.nextAttemptAtMs?.plus(skew))
    }

    private fun ids(key: String): Set<String> = sp.getStringSet(key, null) ?: emptySet()

    private fun mark(key: String, id: String, on: Boolean) {
        val now = ids(key)
        if ((id in now) != on) sp.edit().putStringSet(key, if (on) now + id else now - id).apply()
    }

    // ------------------------------------------------------------ 계정

    /** 마인크래프트 계정의 uuid 를 견줄 수 있는 모양으로 (줄표가 있는 것과 없는 것이 섞여 있다) */
    private fun plain(uuid: String) = uuid.replace("-", "").lowercase(Locale.ROOT)

    private fun uuidOf(a: Account): String = plain(a.uuid ?: a.id.removePrefix("ms:"))

    private fun uuidOf(accountId: String?): String? = accounts.get(accountId)?.let(::uuidOf)

    /** 이 폰에 있는 그 마인크래프트 계정 */
    private fun accountOf(uuid: String?): String? = if (uuid == null) null else accounts.list().firstOrNull { uuidOf(it) == uuid }?.id

    /** 클라우드가 이 서버에 쓰는 계정의 이름 (이 폰에 없는 계정일 수 있다) */
    fun accountName(server: ServerEntry): String? = server.cloudAccount?.let { webAccounts[it]?.name ?: accounts.get(accountOf(it))?.name }

    /** 웹에서 이 서버에 고른 계정이 이 폰에도 있으면 그 id */
    fun webAccount(server: ServerEntry): String? = if (shared(server)) accountOf(server.cloudAccount) else null

    /** 이 폰에서 고르고 아직 웹에 못 알린 계정. 알릴 것이 없거나 웹에 없는 계정이면 null */
    private fun accountFor(s: ServerEntry): WebAccount? = if (s.id in ids(ACCOUNT)) webAccounts[uuidOf(s.accountId)] else null

    /** 웹에서 고른 계정이 이 폰에 없으면 그 이름 */
    fun webOnlyAccount(server: ServerEntry): String? =
        if (!shared(server) || server.cloudAccount == null || accountOf(server.cloudAccount) != null) null else accountName(server) ?: "?"

    // ------------------------------------------------------------ 서버 목록

    /** 웹과 함께 쓰는 서버인지 */
    fun shared(server: ServerEntry): Boolean = conn != null && server.cloudId != null

    /** 이 폰에서 잠수하면 웹·게임과 같은 자리(같은 계정 + 같은 서버)인 서버의 웹 id. 아니면 null (예전 그대로의 폰 잠수) */
    fun seatOf(server: ServerEntry): String? = server.cloudId?.takeIf { ListSync.sameSeat(shared(server), uuidOf(server.accountId), server.cloudAccount) }

    private fun rowOf(web: String): ServerEntry? = store.servers().firstOrNull { it.cloudId == web }

    private fun phones(): List<ListSync.Phone> {
        val dirty = ids(DIRTY)
        val undecided = ids(UNDECIDED)
        return store.servers().filter { !it.demo }.map { ListSync.Phone(it.id, it.cloudId, it.address, uuidOf(it.accountId), it.id in dirty, it.id in undecided) }
    }

    private fun webs(): List<ListSync.Web> = boxes.values.map { ListSync.Web(it.entry.id, it.entry.address, it.account) }

    /**
     * 연결하고 처음 받은 목록: 같은 서버는 한 줄로 묶고 웨이포인트는 합친다. 설정이 서로 다르면 말없이 덮지 않는다 —
     * 고를 때까지 둘 다 그대로 두고 [askFirst] 가 묻는다 (연결을 끊은 동안 이 폰에서 고친 것도 마찬가지)
     */
    private fun firstMeet() {
        // 예전 연결의 표시가 남은 줄: 그 서버가 웹에 없거나 그 사이 주소를 바꿨으면 처음 보는 서버로 친다
        for (s in store.servers()) {
            val b = boxes[s.cloudId ?: continue]
            if (b == null || Wire.addressKey(b.entry.address) != Wire.addressKey(s.address)) store.saveServer(alone(s))
        }
        for (b in BlockList.list()) queueBlock("+${b.name}\t${b.uuid.orEmpty()}")
        for ((phone, web) in ListSync.first(phones(), webs()).pairs) {
            store.server(phone)?.let { store.saveServer(it.copy(cloudId = web, cloudAccount = boxes.getValue(web).account)) }
        }
        for (s in store.servers()) {
            if (boxes[s.cloudId] == null) continue
            freshWaypoints(s.id)
            mark(UNDECIDED, s.id, differences(s).isNotEmpty())
        }
        sp.edit().remove("fresh").putBoolean(OFFER, true).apply()
    }

    /** 이 폰과 웹에서 서로 다른 설정의 이름들 */
    private fun differences(s: ServerEntry): List<String> = boxes[s.cloudId]?.let { ListSync.differences(s.cloudEntry(), it.entry) } ?: emptyList()

    /** 연결하고 나서 들어야 할 답 둘을 차례로. 답을 듣기 전에 앱이 꺼지면 다음에 붙을 때 다시 묻는다 */
    private fun askFirst() {
        val differ = ids(UNDECIDED).mapNotNull(store::server)
        if (differ.isEmpty()) return askShare()
        if (Questions.waiting("settings")) return
        val list = differ.take(6).joinToString("\n") { "· ${it.displayName}: ${differences(it).joinToString(", ")}" } +
            if (differ.size > 6) tr("\n· 그 밖에 ${differ.size - 6}개", "\n· and ${differ.size - 6} more") else ""
        Questions.ask("settings") { a ->
            AlertDialog.Builder(a)
                .setTitle(tr("어느 쪽 설정을 쓸까요?", "Which settings should be used?"))
                .setMessage(tr(
                    "웹에도 있는 서버인데 이 폰과 설정이 다릅니다.\n\n$list\n\n고른 쪽의 설정을 웹과 이 폰이 함께 쓰고, 다른 쪽의 것은 지워집니다. 웨이포인트는 합칩니다.",
                    "These servers are on the web too, but their settings differ from this phone's.\n\n$list\n\nThe web and this phone will both use the settings you choose, and the other ones are deleted. Waypoints are merged.",
                ))
                .setPositiveButton(tr("이 폰의 설정", "This phone's")) { _, _ -> decide(mine = true) }
                .setNegativeButton(tr("웹의 설정", "The web's")) { _, _ -> decide(mine = false) }
                .setCancelable(false)
                .create()
        }
    }

    private fun decide(mine: Boolean) {
        for (id in ids(UNDECIDED)) {
            mark(UNDECIDED, id, false)
            val s = store.server(id) ?: continue
            val b = boxes[s.cloudId] ?: continue
            if (mine) {
                if (uuidOf(s.accountId) != b.account) mark(ACCOUNT, id, s.accountId != null)
                mark(DIRTY, id, true)
                push(id)
            } else {
                store.saveServer(webs(s, b))
                takeWaypoints(id, b)
            }
        }
        askFirst()
    }

    private fun askShare() {
        if (!sp.getBoolean(OFFER, false) || Questions.waiting("share")) return
        val only = ListSync.first(phones(), webs()).only.mapNotNull(store::server).filter { it.address.isNotBlank() }
        fun answered() = sp.edit().remove(OFFER).apply()
        if (only.isEmpty()) return answered()
        val away = only.mapNotNull { accounts.get(it.accountId) }.filter { uuidOf(it) !in webAccounts }.map { it.name }.distinct().joinToString(", ")
        Questions.ask("share") { a ->
            AlertDialog.Builder(a)
                .setTitle(tr("웹에도 넣을까요?", "Add them to the web too?"))
                .setMessage(tr(
                    "이 폰에만 있는 서버 ${only.size}개를 웹에도 넣을까요? 넣으면 이름·주소·자동 명령어·웨이포인트가 웹에 저장되어 웹과 게임에서도 보이고, 클라우드에서도 잠수할 수 있습니다.",
                    "Add the ${only.size} server(s) that are only on this phone to the web too? Their names, addresses, auto commands and waypoints are saved on the web, so they show up on the web and in the game, and you can AFK on them in the cloud.",
                ) + if (away.isEmpty()) "" else tr(
                    "\n\n웹에 없는 계정($away)의 서버는 클라우드에서 웹에 있는 다른 계정으로 들어갑니다. 웹의 계정 창에서 연결하면 그 계정으로 바뀝니다.",
                    "\n\nServers whose account isn't on the web ($away) use another account from the web in the cloud. Link that account in the web's Account window and they switch to it.",
                ))
                .setPositiveButton(tr("넣기", "Add")) { _, _ ->
                    answered()
                    for (s in only) share(s.id, tell = false)
                }
                .setNegativeButton(tr("이 폰에만 두기", "Keep on this phone")) { _, _ -> answered() }
                .setOnCancelListener { answered() }
                .create()
        }
    }

    /** 웹의 목록이 바뀔 때마다: 폰의 목록을 맞추고, 폰에서 고친 것을 올린다 */
    private fun sync() {
        // 고르기 전에 웹에서 지워졌거나 같아졌으면 물을 것이 없다
        for (id in ids(UNDECIDED)) if (store.server(id)?.let(::differences).isNullOrEmpty()) mark(UNDECIDED, id, false)
        val plan = ListSync.plan(phones(), webs(), ids(GONE))
        for (web in plan.add) {
            val b = boxes.getValue(web)
            val id = web.takeIf { store.server(it) == null } ?: UUID.randomUUID().toString()
            store.saveServer(merged(ServerEntry(
                id = id, accountId = accountOf(b.account), cloud = true, resumeOnBoot = false,
                packGlyphs = AppSettings.defaultPackGlyphs, packWifiOnly = AppSettings.defaultPackWifiOnly,
            ), b))
            takeWaypoints(id, b)
        }
        for (id in plan.update) {
            val s = store.server(id) ?: continue
            val b = boxes[s.cloudId] ?: continue
            follow(s, b)
            takeWaypoints(id, b)
        }
        for (id in plan.upload) {
            // 웹에서 지워진 것을 이 폰의 것으로 다시 만든다: 웨이포인트도 다시 올라가게 (안 그러면 빈 목록을 따라 지워진다)
            if (boxes[store.server(id)?.cloudId] == null) freshWaypoints(id)
            push(id)
        }
        for (id in plan.gone) store.server(id)?.let(::orphan)
        for (web in plan.delete) deleteOnWeb(web)
    }

    /** 웹의 설정을 얹은 것. 이 폰에서만 뜻이 있는 것(잠수할 곳·이어서 잠수·그림 글자)은 그대로 */
    private fun merged(s: ServerEntry, b: Box): ServerEntry {
        val mine = uuidOf(s.accountId)
        val next = ListSync.account(mine, s.cloudAccount, b.account)
        return s.withShared(b.entry).copy(
            cloudId = b.entry.id, cloudAccount = b.account,
            // 웹에서 바꾼 계정이 이 폰에 없으면 비운다 (다른 계정으로 들어가지 않게)
            accountId = if (next == mine) s.accountId else accountOf(next) ?: s.accountId.takeIf { mine == null },
        )
    }

    /** 계정까지 웹의 것으로 (이 폰에 없는 계정이면 쓰던 것) */
    private fun webs(s: ServerEntry, b: Box) = merged(s, b).copy(accountId = accountOf(b.account) ?: s.accountId)

    private fun follow(s: ServerEntry, b: Box) {
        // 웹에서 계정을 새로 골랐다: 이 폰에서 고르고 못 알린 것보다 나중이다
        if (s.cloudAccount != null && b.account != null && s.cloudAccount != b.account) mark(ACCOUNT, s.id, false)
        val next = merged(s, b)
        if (next != s) store.saveServer(next)
    }

    private fun alone(s: ServerEntry) = s.copy(cloudId = null, cloudAccount = null, cloud = false)

    /** 웹과 맞출 것이 더 없는 서버의 표시를 치운다 */
    private fun forget(id: String) {
        for (key in listOf(DIRTY, UNDECIDED, ACCOUNT, OVER)) mark(key, id, false)
    }

    /** 이 폰에서 고른 계정이 웹에 없으면, 클라우드에서는 다른 계정으로 들어간다고 알린다 */
    private fun tellAway(s: ServerEntry) {
        val a = accounts.get(s.accountId) ?: return
        if (webAccounts.isEmpty() || uuidOf(a) in webAccounts) return
        Questions.tell(
            tr("'${a.name}' 계정이 웹에 없습니다", "'${a.name}' isn't on the web"),
            tr(
                "'${s.displayName}' 을(를) 클라우드에서 잠수하면 웹에 있는 다른 계정으로 들어갑니다. 웹의 계정 창에서 '${a.name}' 을(를) 연결하면 그 계정으로 바뀝니다.",
                "Cloud AFK on '${s.displayName}' uses another account from the web. Link '${a.name}' in the web's Account window and it switches to that account.",
            ),
        )
    }

    /** 웹에서 지워진 서버: 이 폰에만 있는 서버로 남긴다 */
    private fun orphan(s: ServerEntry) {
        if (SessionHub.isRemote(s.id)) SessionHub.remoteEnd(s.id)
        store.saveServer(alone(s))
        forget(s.id)
        say(tr("'${s.displayName}': 웹의 목록에서 지워져 이 폰에만 남겼습니다", "'${s.displayName}' was removed on the web, so it stays only on this phone"))
    }

    /** 이 폰에만 있던 서버를 웹과 함께 쓴다 */
    fun share(serverId: String, tell: Boolean = true) {
        if (conn == null) return
        val s = store.server(serverId)?.takeIf { !it.demo && it.cloudId == null && it.address.isNotBlank() } ?: return
        freshWaypoints(serverId)
        store.saveServer(s.copy(cloudId = s.id.takeIf { it !in boxes } ?: UUID.randomUUID().toString()))
        mark(ACCOUNT, serverId, s.accountId != null)
        mark(DIRTY, serverId, true)
        push(serverId)
        if (tell) tellAway(s)
    }

    /** 웹의 목록에서 빼고 이 폰에만 둔다 */
    fun unshare(serverId: String) {
        val s = store.server(serverId) ?: return
        val web = s.cloudId ?: return
        if (SessionHub.isRemote(serverId)) SessionHub.remoteEnd(serverId)
        store.saveServer(alone(s))
        forget(serverId)
        forgetOnWeb(web)
    }

    /** 이 폰에서 서버를 저장했다: 함께 쓰는 서버의 설정이 달라졌으면 웹에도 올린다. 계정은 이 폰에서 바꿨을 때만 (웹에서 고른 계정을 말없이 바꾸지 않게) */
    fun entrySaved(old: ServerEntry?, new: ServerEntry) {
        val account = old?.accountId != new.accountId
        if (!shared(new) || (old != null && old.cloudEntry() == new.cloudEntry() && !account)) return
        if (new.id in ids(UNDECIDED)) return // 어느 쪽 설정을 쓸지 고를 때 함께 간다
        if (account) mark(ACCOUNT, new.id, new.accountId != null)
        mark(DIRTY, new.id, true)
        push(new.id)
        if (account) tellAway(new)
    }

    /** 이 폰에서 서버를 지웠다: 함께 쓰던 서버면 웹에서도 지운다 */
    fun entryDeleted(old: ServerEntry) {
        if (SessionHub.isRemote(old.id)) SessionHub.remoteEnd(old.id)
        forget(old.id)
        if (shared(old)) old.cloudId?.let(::forgetOnWeb)
    }

    private fun forgetOnWeb(web: String) {
        if (conn == null) return
        boxes.remove(web)
        mark(GONE, web, true)
        deleteOnWeb(web)
    }

    /** 못 닿으면 표시([GONE])가 남아 다음에 붙을 때 다시 지운다 */
    private fun deleteOnWeb(web: String) {
        val c = conn ?: return
        io.execute {
            val failed = attempt { c.client.deleteEntry(web) }
            main.post { if (conn === c && (failed == null || (failed as? CloudException)?.status == 404)) mark(GONE, web, false) }
        }
    }

    /** 지금 올리고 있는 서버 (폰의 id) */
    private val pushing = HashSet<String>()

    /** 폰의 설정을 웹에 올린다. 못 닿으면 표시([DIRTY])가 남아 다음에 붙을 때 다시 올린다 */
    private fun push(id: String) {
        val c = conn ?: return
        val s = store.server(id) ?: return
        val web = s.cloudId ?: return
        if (!pushing.add(id)) return
        val account = accountFor(s)
        io.execute {
            val failed = attempt { c.client.putEntry(s.cloudEntry(), account?.uuid) }
            main.post {
                if (conn !== c) return@post
                pushing -= id
                pushed(s, web, account?.let { plain(it.uuid) }, failed)
            }
        }
    }

    private fun pushed(sent: ServerEntry, web: String, account: String?, failed: Exception?) {
        val now = store.server(sent.id)?.takeIf { it.cloudId == web } ?: return // 그 사이 지웠거나 이 폰에만 두기로 했다
        if (failed == null) {
            // 웹이 곧 알려 올 모습을 미리 적어 둔다 (그보다 먼저 온 다른 소식이 옛 설정으로 되돌리지 않게)
            val b = boxes.getOrPut(web) { Box(sent.cloudEntry()) }
            b.entry = sent.cloudEntry()
            if (account != null) {
                b.account = account
                if (now.accountId == sent.accountId) mark(ACCOUNT, sent.id, false)
            }
            if (now.cloudEntry() != sent.cloudEntry() || now.accountId != sent.accountId) return push(sent.id) // 올리는 사이 또 고쳤다
            mark(DIRTY, sent.id, false)
            if (b.account != null && now.cloudAccount != b.account) store.saveServer(now.copy(cloudAccount = b.account))
            takeWaypoints(sent.id, b)
            return
        }
        if (lost(failed) || !refused(failed)) return
        val b = boxes[web]
        // 계정만 안 되는 것이면 계정만 빼고 나머지 설정은 다시 올린다
        when ((failed as? CloudException)?.code.takeIf { account != null }) {
            "bad_account" -> { // 그 사이 웹에서 뺀 계정
                webAccounts = webAccounts - account!!
                return push(sent.id)
            }
            "busy" -> { // 클라우드에서 잠수하는 동안에는 바꿀 수 없다
                mark(ACCOUNT, sent.id, false)
                accountOf(b?.account)?.let { store.saveServer(now.copy(accountId = it)) }
                say(tr("'${now.displayName}': 클라우드에서 잠수 중이라 계정은 바꾸지 않았습니다. 끊은 뒤에 바꿔 주세요", "'${now.displayName}': the account wasn't changed because cloud AFK is running. Disconnect first, then change it"))
                return push(sent.id)
            }
        }
        forget(sent.id)
        say(tr("'${now.displayName}': 웹에 저장하지 못했습니다. ${why(failed)}", "'${now.displayName}' wasn't saved on the web. ${why(failed)}"))
        store.saveServer(if (b == null) alone(now) else webs(now, b))
    }

    // ------------------------------------------------------------ 클라우드 잠수 보기

    /** 이 폰이 그 클라우드 잠수에 들어와 있는지. 들어가는 중이면 아직 [끊기] 를 누르지 않았을 때 */
    private fun inside(id: String, b: Box): Boolean = starting[id]?.not() ?: PhonesIn.joined(b.phones, conn?.me)

    /** 이 폰은 들어가지 않은 채 클라우드에서 돌고 있는 잠수면 들어와 있는 폰들의 이름 (웹·게임에서 켰으면 비어 있다), 아니면 null */
    fun joinable(server: ServerEntry): List<String>? {
        val b = boxes[server.cloudId ?: return null] ?: return null
        return if (!b.status.state.isActive() || SessionHub.isActive(server.id) || inside(server.id, b)) null else PhonesIn.others(b.phones, conn?.me)
    }

    /** 이 폰과 같은 클라우드 잠수에 들어와 있는 다른 폰들의 이름 */
    fun others(serverId: String): List<String> {
        val b = boxOf(serverId)
        return if (b == null || !b.status.state.isActive() || !SessionHub.isRemote(serverId)) emptyList() else PhonesIn.others(b.phones, conn?.me)
    }

    /** 이 서버를 클라우드의 모습으로 보여 줄지 정하고, 보여 줄 것이면 지금 모습을 넣는다. 이 폰이 들어와 있지 않은 잠수면 내린다 */
    private fun show(id: String) {
        val s = store.server(id) ?: return
        val b = boxes[s.cloudId ?: return] ?: return
        if (b.status.state.isActive() && !inside(id, b)) return SessionHub.remoteEnd(id)
        if (!SessionHub.isRemote(id) && (SessionHub.isActive(id) || (!s.cloud && !b.status.state.isActive()))) return
        begin(id, b)
        SessionHub.remoteStatus(id, local(b.status))
        SessionHub.remoteState(id, b.players, b.vitals, b.window, b.menu, b.inventory)
        SessionHub.remoteDeath(id, b.death)
        SessionHub.remoteTraffic(id, b.traffic)
        SessionHub.remotePacks(id, b.packs)
    }

    /** 클라우드 화면으로 바꾼다. 화면에 있던 줄(폰에서 잠수하던 때의 것)은 두고, 그 뒤에 클라우드에서 온 줄을 잇는다 */
    private fun begin(id: String, b: Box?) {
        if (!SessionHub.remoteBegin(app, id) || b == null) return
        val last = SessionHub.lines(id).lastOrNull()?.timeMs ?: 0L
        for ((line, save) in b.spare) if (line.timeMs > last) SessionHub.remoteLine(id, line, save)
        b.spare.clear()
    }

    /** 클라우드 상태를 지금 받고 있지 못하면 그 까닭 (보이는 것이 마지막으로 받은 상태라는 표시) */
    fun linkProblem(): String? {
        val c = conn ?: return null
        return if (c.connected) null else if (c.error == null) tr("연결 중", "connecting") else tr("연결 끊김", "disconnected")
    }

    /** 이 서버에 클라우드·이 폰 말고 누가 들어가 있으면 그 표시 */
    fun elsewhereLabel(server: ServerEntry): String? {
        val here = holders.filter { it.sid != null && it.sid == server.cloudId && it.holder != "cloud" && shared(server) }
        if (here.isEmpty()) return null
        here.firstOrNull { it.holder == "game" }?.let { return tr("게임에서 플레이 중", "Playing in the game") }
        // 이 폰이 잠수 중이면 폰 표시는 이 폰의 것이다
        here.firstOrNull { it.holder == "app" }?.let { p ->
            if (server.id in SessionHub.activeIds()) return null
            val name = PhoneSeat.shortLabel(p.label)
            return if (p.rest) tr("다른 폰이 쉬는 중 ($name)", "Another phone is waiting ($name)") else tr("다른 폰에서 잠수 중 ($name)", "AFK on another phone ($name)")
        }
        return tr("다른 클라이언트(PC 게임 등)에서 접속함", "Joined from another client (e.g. PC)")
    }

    /** 설정 카드에 보일 연결 상태와 이용 기간 */
    fun describe(): String {
        val c = conn ?: return ""
        val state = when {
            c.connected -> c.notice ?: tr("연결됨", "Connected")
            c.error != null -> tr("웹에 닿지 못해 다시 시도하는 중입니다 (${c.error})", "Can't reach the web, retrying (${c.error})")
            else -> tr("연결하는 중…", "Connecting…")
        }
        val l = license ?: return state
        return state + "\n" + when {
            l.suspended -> tr("이용이 정지되어 클라우드에서 잠수할 수 없습니다", "Suspended, so cloud AFK isn't available")
            !l.active -> noLicense()
            l.until == null -> tr("클라우드 잠수를 쓸 수 있습니다", "Cloud AFK is available")
            else -> tr("클라우드 이용 기간: ${day(l.until)}까지", "Cloud AFK available until ${day(l.until)}")
        }
    }

    /** 끝나는 때는 그날 밤 12시라서 1밀리초 앞의 날짜가 마지막으로 쓸 수 있는 날 (웹과 같게 한국 날짜) */
    private fun day(until: Long): String =
        SimpleDateFormat("yyyy. M. d.", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("Asia/Seoul") }.format(Date(until - 1))

    // ------------------------------------------------------------ 클라우드 잠수 조작

    /** 클라우드에 시작을 시키고 답을 기다리는 서버 → 그 사이 [끊기] 를 눌렀는지 */
    private val starting = HashMap<String, Boolean>()

    /** 클라우드에서 잠수를 시작하거나, 이미 돌고 있으면 이 폰도 들어간다. [take] = 들어가 있는 폰·게임을 내보내고, [force] = 다른 곳에서 접속 중일 수 있어도 */
    fun start(server: ServerEntry, force: Boolean = false, take: Boolean = false): Boolean {
        val c = conn
        val web = server.cloudId
        if (c == null || web == null) {
            Questions.tell(tr("웹과 연결이 필요합니다", "Link with the web first"), tr("클라우드에서 잠수하려면 설정 → 웹·게임 연결에서 이 폰을 연결하고, 서버 설정에서 '웹과 함께 쓰기' 를 켜 주세요.", "To AFK in the cloud, link this phone in Settings → Link the web and game, then turn on 'Share with the web' in the server settings."))
            return false
        }
        // 돌고 있는 잠수에 들어가는 것이면 새로 접속하는 것이 없으니 물을 것도 먼저 올릴 설정도 없다
        val join = joinable(server) != null
        // 이 폰의 다른 줄이 같은 계정으로 같은 서버에 들어가 있으면 서로 튕겨 낸다
        val twin = if (join) null else SessionHub.activeIds().mapNotNull(store::server).firstOrNull {
            it.id != server.id && Wire.addressKey(it.address) == Wire.addressKey(server.address) && server.cloudAccount != null && uuidOf(it.accountId) == server.cloudAccount
        }
        if (twin != null) {
            Questions.tell(tr("이 폰에서 잠수 중입니다", "Already AFK on this phone"), tr("'${twin.displayName}' 에서 같은 계정으로 이 서버에 잠수하고 있습니다. 먼저 끊어 주세요.", "'${twin.displayName}' is already AFK on this server with the same account. Disconnect it first."))
            return false
        }
        val account = accountFor(server)
        // 이 폰에서 고른 계정이 웹에 없으면 클라우드는 웹의 계정으로 들어간다. 자동 명령어(로그인 등)도 그 계정으로 나가므로 먼저 묻는다
        val mine = accounts.get(server.accountId)?.name
        if (!join && server.id in ids(ACCOUNT) && account == null && mine != null) {
            val other = accountName(server) ?: tr("웹에 있는 다른 계정", "another account on the web")
            Questions.ask("take:${server.id}") { a ->
                AlertDialog.Builder(a)
                    .setTitle(tr("다른 계정으로 들어갑니다", "A different account will join"))
                    .setMessage(tr(
                        "이 폰에서 고른 계정($mine)이 웹에 없어서, 클라우드는 '$other' 계정으로 '${server.displayName}' 에 들어갑니다. 자동 명령어도 그 계정으로 보냅니다. 그대로 시작할까요?",
                        "The account chosen on this phone ($mine) isn't on the web, so the cloud joins '${server.displayName}' as '$other' and sends the auto commands as that account. Start anyway?",
                    ))
                    .setPositiveButton(tr("그대로 시작", "Start anyway")) { _, _ ->
                        mark(ACCOUNT, server.id, false)
                        start(store.server(server.id) ?: server, force, take)
                    }
                    .setNegativeButton(tr("취소", "Cancel"), null)
                    .create()
            }
            return false
        }
        begin(server.id, boxes[web])
        SessionHub.remoteStatus(server.id, SessionStatus(SessionState.PREPARING, tr("클라우드에 요청 중…", "Asking the cloud…")))
        c.stream?.retryNow()
        val dirty = !join && server.id in ids(DIRTY)
        starting[server.id] = false
        // 이어받기는 그쪽이 나올 때까지 답이 오지 않으므로 다른 조작이 밀리지 않게 따로 보낸다
        background {
            val failed = attempt {
                if (dirty) c.client.putEntry(server.cloudEntry(), account?.uuid)
                c.client.start(web, force, take)
            }
            main.post {
                if (conn !== c) return@post
                val stopped = starting.remove(server.id) == true
                if (failed != null) startFailed(server, failed, force, take, stopped) else if (stopped) stop(server.id) else entered(c, server.id)
            }
        }
        return true
    }

    /** 들어갔다는 답을 받았다. 그 소식(phones)이 답보다 늦게 와도 화면이 잠깐 내려가지 않게 미리 적어 둔다 */
    private fun entered(c: Conn, id: String) {
        val b = boxOf(id) ?: return
        val me = c.me
        if (me != null && !PhonesIn.joined(b.phones, me)) b.phones = b.phones.orEmpty() + PhoneIn(me, "")
        if (b.status.state.isActive()) show(id)
    }

    private fun startFailed(server: ServerEntry, e: Exception, force: Boolean, take: Boolean, stopped: Boolean) {
        val id = server.id
        if (boxes[server.cloudId] != null) show(id) else SessionHub.remoteStatus(id, SessionStatus(SessionState.STOPPED, tr("꺼짐", "Off")))
        if (lost(e) || stopped) return
        val data = (e as? CloudException)?.takeIf { it.code == "in_use" }?.data
        if (data?.bool("canTake") == true) {
            val holder = data.str("holder").orEmpty()
            if (noAsk && holder != "game" && !take) start(server, force, take = true)
            else Questions.askTake(id, holder, data.str("label").orEmpty(), toCloud = true) { yes -> if (yes) start(server, force, take = true) }
            return
        }
        if (data?.bool("canForce") == true) {
            Questions.ask("take:$id") { a ->
                AlertDialog.Builder(a)
                    .setTitle(tr("다른 곳에서 접속 중일 수 있습니다", "May be connected elsewhere"))
                    .setMessage("'${server.displayName}': ${why(e)}")
                    .setPositiveButton(tr("그래도 시작", "Start anyway")) { _, _ -> start(server, force = true, take = take) }
                    .setNegativeButton(tr("취소", "Cancel"), null)
                    .create()
            }
            return
        }
        SessionHub.note(id, tr("클라우드에서 시작하지 못했습니다: ${why(e)}", "Couldn't start in the cloud: ${why(e)}"), LogLine.Kind.ERROR)
        Questions.tell(tr("클라우드에서 시작하지 못했습니다", "Couldn't start in the cloud"), why(e))
    }

    /** 클라우드 잠수에 시키는 일 하나 (보낸 차례대로). 되면 [done], 실패하면 까닭을 [tell] 로 (보통은 그 서버의 채팅에 적는다) */
    private fun run(
        serverId: String, what: String, done: () -> Unit = {}, tell: (String) -> Unit = { SessionHub.note(serverId, it, LogLine.Kind.ERROR) },
        job: (CloudClient, String) -> Unit,
    ): Boolean {
        val c = conn ?: return false
        val web = store.server(serverId)?.cloudId ?: return false
        io.execute {
            val failed = attempt { job(c.client, web) }
            main.post {
                if (conn !== c) return@post
                if (failed == null) done() else if (!lost(failed)) tell("$what: ${why(failed)}")
            }
        }
        return true
    }

    /** 이 폰만 나간다 — 다른 폰이 들어와 있으면 잠수는 계속되고, 마지막 폰이면 꺼진다. [all] = 다른 폰이 있어도 끈다 */
    fun stop(serverId: String, all: Boolean = false): Boolean {
        // 자리에 있던 쪽이 나오기를 기다리는 동안(8초까지)에는 아직 끊을 것이 없다: 켜졌다는 답이 오면 그때 끊는다
        if (serverId in starting) {
            starting[serverId] = true
            SessionHub.remoteStatus(serverId, SessionStatus(SessionState.STOPPED, tr("꺼짐", "Off")))
            show(serverId)
        }
        return run(serverId, tr("끊지 못했습니다", "Couldn't disconnect"), done = {
            // 다른 폰이 남아 있으면 잠수는 계속되고 이 폰의 화면만 내린다
            val b = boxOf(serverId)
            val me = conn?.me
            val rest = b?.phones?.filter { it.id != me }
            if (!all && me != null && !rest.isNullOrEmpty()) {
                b.phones = rest
                show(serverId)
            }
        }) { c, web -> if (all) c.stop(web) else c.leave(web) }
    }

    fun sendChat(serverId: String, text: String) = run(serverId, tr("보내지 못했습니다", "Not sent")) { c, web -> c.chat(web, text) }

    fun clickMenu(serverId: String, slot: Int) = run(serverId, tr("메뉴를 누르지 못했습니다", "Menu click failed")) { c, web -> c.menuClick(web, slot) }

    /** 서버 창의 그림에서 누르기. [done] = sent·changed·closed·no_answer. 실패는 잠깐 뜨는 글로 (그림 창이 채팅을 가린다 — [closeMenu] 도) */
    fun pressWindow(serverId: String, window: ServerWindow, press: Int, done: (String) -> Unit): Boolean {
        var result = ""
        return run(serverId, tr("메뉴를 누르지 못했습니다", "Menu click failed"), { done(result) }, ::say) { c, web -> result = c.pressWindow(web, window.id, window.rev, press) }
    }

    fun closeMenu(serverId: String) = run(serverId, tr("메뉴를 닫지 못했습니다", "Couldn't close the menu"), tell = ::say) { c, web -> c.menuClose(web) }

    fun openServerMenu(serverId: String) = run(serverId, tr("서버 메뉴를 열지 못했습니다", "Couldn't open the server menu")) { c, web -> c.openServerMenu(web) }

    fun clearDeath(serverId: String) = run(serverId, tr("사망 알림을 지우지 못했습니다", "Couldn't clear the death notice")) { c, web -> c.clearDeath(web) }

    /** [item] = 화면이 그 칸에서 본 아이템 (그 사이 바뀌었으면 웹이 거절한다 — 엉뚱한 것을 쓰거나 버리지 않게) */
    fun useItem(serverId: String, slot: Int, item: String, done: () -> Unit) =
        run(serverId, tr("사용하지 못했습니다", "Couldn't use it"), done) { c, web -> c.useItem(web, slot, item) }

    fun dropItem(serverId: String, slot: Int, item: String, all: Boolean, done: () -> Unit) =
        run(serverId, tr("버리지 못했습니다", "Couldn't drop it"), done) { c, web -> c.dropItem(web, slot, item, all) }

    fun lockItem(serverId: String, slot: Int, item: String, on: Boolean) = run(serverId, tr("잠그지 못했습니다", "Couldn't change the lock")) { c, web -> c.lockItem(web, slot, item, on) }

    /** 버리기를 잠근 칸 (웹의 잠금 — 클라우드 잠수에서는 이것을 쓴다) */
    fun lockedSlots(serverId: String): Set<Int> = boxOf(serverId)?.locked ?: emptySet()

    /** 자동완성 후보. 답이 늦을 수 있어 채팅·클릭과 따로 보낸다. 결과는 아무 스레드로 */
    fun requestSuggestions(serverId: String, text: String, callback: (CommandSuggestions?) -> Unit): Boolean {
        val c = conn ?: return false
        val web = store.server(serverId)?.cloudId ?: return false
        background {
            var found: CommandSuggestions? = null
            attempt { found = c.client.suggest(web, text) }
            callback(found)
        }
        return true
    }

    // ------------------------------------------------------------ 지도 ([CloudMap])

    /** 지도 화면이 듣는 것: 그 서버의 소식(motion·pos·door·npc·status)과, 웹과의 연결이 살아 있는지. 메인 스레드에서 부른다 */
    interface Ear {
        val serverId: String
        fun heard(type: String, d: JsonObject)
        fun live(on: Boolean)
    }

    private val ears = LinkedHashSet<Ear>()

    fun listen(e: Ear) {
        ears += e
    }

    fun unlisten(e: Ear) {
        ears -= e
    }

    /** 요청을 보낼 곳과 그 서버의 웹 id */
    class Target(val client: CloudClient, val web: String)

    fun target(serverId: String): Target? {
        val c = conn ?: return null
        return Target(c.client, store.server(serverId)?.cloudId ?: return null)
    }

    private fun boxOf(serverId: String): Box? = store.server(serverId)?.cloudId?.let { boxes[it] }

    /** 웹의 소식을 받고 있는지 */
    val live: Boolean get() = conn?.connected == true

    /** 클라우드 잠수가 서버에 들어가 있는지 (연결이 잠깐 끊겼으면 마지막으로 들은 대로) */
    fun online(serverId: String): Boolean = SessionHub.isRemote(serverId) && boxOf(serverId)?.status?.state == SessionState.ONLINE

    fun position(serverId: String): Wire.Pos? = boxOf(serverId)?.pos

    /** 손이 닿는 문 (open·close·ironOpen·ironClose). 없으면 null */
    fun door(serverId: String): String? = boxOf(serverId)?.door

    /** 문 버튼이 누를 NPC. 문이 먼저거나 없으면 null */
    fun npc(serverId: String): NpcRef? = boxOf(serverId)?.npc

    /** 지도 화면이 보낸 요청이 실패한 까닭. 연결이 풀려서면 정리하고 null */
    fun explain(e: Exception): String? = if (lost(e)) null else why(e)

    // ------------------------------------------------------------ 웨이포인트

    /** 지금 올리고 있는 것 / 웹이 받지 않은 것 (다시 붙을 때까지 또 보내지 않는다) */
    private val sending = HashSet<String>()
    private val refused = HashSet<String>()

    private fun phoneWaypoint(s: CloudClient.Spot) = Waypoint(s.id ?: UUID.randomUUID().toString(), s.name, s.world, s.x, s.y, s.z, s.color or 0xFF000000.toInt())

    private fun webWaypoint(w: Waypoint, id: String?) = CloudClient.Spot(id, w.name.trim().take(WAYPOINT_NAME).ifBlank { tr("웨이포인트", "Waypoint") }, w.world, w.x, w.y, w.z, w.color and 0xFFFFFF)

    private fun fromPhone(w: Waypoint) = w.id.length > WEB_WAYPOINT_ID

    /** 함께 쓰기 시작할 때: 예전에 웹에서 받아 둔 웨이포인트도 이 폰의 것으로 다시 올리게 번호를 새로 붙인다 */
    private fun freshWaypoints(serverId: String) =
        store.setWaypoints(serverId, store.waypoints(serverId).map { if (fromPhone(it)) it else it.copy(id = UUID.randomUUID().toString()) })

    /** 웹의 웨이포인트로 맞춘다. 아직 못 올린 것은 남겨 두고 올린다 */
    private fun takeWaypoints(serverId: String, b: Box) {
        val web = b.waypoints
        val mine = store.waypoints(serverId).filter { w -> fromPhone(w) && web.none { it.copy(id = null) == webWaypoint(w, null) } }
        val next = web.map(::phoneWaypoint) + mine
        if (next != store.waypoints(serverId)) store.setWaypoints(serverId, next)
        val up = mine.filter { it.id !in refused }
        val room = (WEB_WAYPOINTS - web.size).coerceAtLeast(0)
        // 넘는 것은 이 폰에만 둔다 (그렇게 됐다고 한 번만 알린다)
        if (up.size > room && serverId !in ids(OVER)) sayOver(up.size - room)
        mark(OVER, serverId, up.size > room)
        for (w in up.take(room)) upload(serverId, w)
    }

    private fun sayOver(n: Int) = say(tr("웹에는 웨이포인트가 서버마다 ${WEB_WAYPOINTS}개까지라 ${n}개는 이 폰에만 있습니다", "The web keeps up to $WEB_WAYPOINTS waypoints per server, so $n stay only on this phone"))

    private fun upload(serverId: String, w: Waypoint) {
        val c = conn ?: return
        val web = store.server(serverId)?.cloudId ?: return
        if (serverId in ids(DIRTY) && web !in boxes) return // 서버부터 올라가야 한다 (올라가면 다시 부른다)
        if (!sending.add(w.id)) return
        change(c, serverId, web, w.id) { c.client.putWaypoint(web, webWaypoint(w, if (fromPhone(w)) null else w.id)) }
    }

    /** 웹에서 바꾸고, 받은 목록으로 맞춘다 */
    private fun change(c: Conn, serverId: String, web: String, id: String, job: () -> List<CloudClient.Spot>) = io.execute {
        var list: List<CloudClient.Spot> = emptyList()
        val failed = attempt { list = job() }
        main.post {
            sending -= id
            if (conn !== c) return@post
            if (failed == null) {
                // 올린 것은 웹의 번호로 돌아온다
                if (id.length > WEB_WAYPOINT_ID) store.deleteWaypoint(serverId, id)
                boxes[web]?.let {
                    it.waypoints = list
                    takeWaypoints(serverId, it)
                }
            } else if (!lost(failed)) {
                if (refused(failed)) refused += id
                say(tr("웨이포인트를 웹에 저장하지 못했습니다: ${why(failed)}", "Couldn't save the waypoint to the web: ${why(failed)}"))
            }
        }
    }

    /** 만들거나 고친다. 웹에 있는 것을 고치는 것은 웹이 받아야 바뀐다 */
    fun saveWaypoint(serverId: String, w: Waypoint) {
        val shared = store.server(serverId)?.let(::shared) == true
        if (!shared || fromPhone(w)) store.saveWaypoint(serverId, w)
        if (!shared) return
        refused -= w.id
        if (fromPhone(w) && (boxOf(serverId)?.waypoints?.size ?: 0) >= WEB_WAYPOINTS) {
            mark(OVER, serverId, true)
            return sayOver(1)
        }
        upload(serverId, w)
    }

    fun deleteWaypoint(serverId: String, id: String) {
        val c = conn
        val web = store.server(serverId)?.cloudId
        if (c == null || web == null || id.length > WEB_WAYPOINT_ID) return store.deleteWaypoint(serverId, id)
        if (sending.add(id)) change(c, serverId, web, id) { c.client.removeWaypoint(web, id) }
    }

    // ------------------------------------------------------------ 차단 목록

    /** 아직 못 올린 것 (차례대로, 줄마다 하나) */
    private fun blockQueue(): List<String> = sp.getString(BLOCKS, null)?.split('\n')?.filter { it.length > 1 } ?: emptyList()

    private fun blockName(op: String) = op.drop(1).substringBefore('\t')

    private fun queueBlock(op: String) {
        val rest = blockQueue().filterNot { blockName(it).equals(blockName(op), ignoreCase = true) }
        sp.edit().putString(BLOCKS, (rest + op).joinToString("\n")).apply()
    }

    /** 이 폰에서 차단하거나 풀었다 ([BlockList]) */
    fun blockChanged(name: String, uuid: String?, on: Boolean) {
        if (!::app.isInitialized || conn == null) return
        val op = if (on) "+$name\t${uuid.orEmpty()}" else "-$name"
        queueBlock(op)
        sendBlocks(listOf(op))
    }

    /** 웹의 목록이 기준이고, 아직 못 올린 것만 그 위에 얹는다 */
    private fun takeBlocks(d: JsonObject) {
        val before = BlockList.list()
        val list = d.arr("blocks").mapNotNull { it as? JsonObject }.mapNotNull { b ->
            val name = b.str("name") ?: return@mapNotNull null
            Blocked(name, b.str("uuid"), before.firstOrNull { it.name.equals(name, ignoreCase = true) }?.addedAtMs ?: System.currentTimeMillis())
        }.toMutableList()
        for (op in blockQueue()) {
            val name = blockName(op)
            val had = list.firstOrNull { it.name.equals(name, ignoreCase = true) }
            if ((op[0] == '-') == (had == null)) sentBlock(op) // 웹이 이미 그렇게 알고 있다
            else if (had != null) list -= had
            else list += before.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: Blocked(name, op.substringAfter('\t', "").ifEmpty { null }, System.currentTimeMillis())
        }
        BlockList.replace(list)
    }

    private fun sentBlock(op: String) = sp.edit().putString(BLOCKS, blockQueue().filter { it != op }.joinToString("\n")).apply()

    private fun sendBlocks(ops: List<String>) {
        val c = conn ?: return
        for (op in ops) io.execute {
            val failed = attempt {
                if (op[0] == '-') c.client.unblock(blockName(op)) else c.client.block(blockName(op), op.substringAfter('\t', "").ifEmpty { null })
            }
            // 웹이 받지 않은 것도 남겨 둔다 — 이 폰에서는 계속 차단된 채로. 다음에 붙을 때 다시 보낸다
            main.post { if (conn === c && (failed == null || lost(failed))) sentBlock(op) }
        }
    }

    // ------------------------------------------------------------ 도우미

    private fun background(job: () -> Unit) {
        Thread(job, "jamsuham-cloud-ask").apply { isDaemon = true; start() }
    }

    /** 연결한 웹에 하나 시킨다. [done] = 성공이면 null (메인 스레드에서. 그사이 연결이 바뀌었으면 부르지 않는다) */
    fun ask(job: (CloudClient) -> Unit, done: (Exception?) -> Unit) {
        val c = conn ?: return
        background {
            val failed = attempt { job(c.client) }
            main.post { if (conn === c && (failed == null || !lost(failed))) done(failed) }
        }
    }

    private fun attempt(job: () -> Unit): Exception? = try {
        job()
        null
    } catch (e: Exception) {
        e
    }

    /** 연결이 풀려서 실패했으면 정리하고 true */
    private fun lost(e: Exception): Boolean {
        if ((e as? CloudException)?.status != 401) return false
        authLost()
        return true
    }

    /** 다시 보내도 받지 않을 거절인지 (못 닿았거나 붐비는 것은 아니다) */
    private fun refused(e: Exception): Boolean = e is CloudException && e.status in 400..499 && e.status != 429

    /** 앱에는 결제 안내를 넣지 않는다 — 웹의 글("이용권을 확인해 주세요") 대신 사실만 */
    private fun noLicense() = tr("이용 기간이 없어 클라우드에서 잠수할 수 없습니다", "Cloud AFK isn't available because there is no active access period")

    private fun why(e: Exception): String = when {
        e is CloudException && e.status == 402 && e.code == "no_license" -> noLicense()
        e is CloudException -> e.message ?: e.code
        else -> tr("웹에 닿지 못했습니다 (${e.message ?: e.javaClass.simpleName})", "Couldn't reach the web (${e.message ?: e.javaClass.simpleName})")
    }

    private fun say(s: String) = try {
        Toast.makeText(app, s, Toast.LENGTH_LONG).show()
    } catch (_: Throwable) {
    }
}
