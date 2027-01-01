package kr.jamsuham.app

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kr.jamsuham.core.cloud.CloudClient
import kr.jamsuham.core.cloud.PushBox
import kr.jamsuham.core.cloud.PushDesk
import kr.jamsuham.core.cloud.PushServer
import kr.jamsuham.core.text.Whisper

/**
 * 클라우드 잠수의 귓말·사망 알림 (2.13.0): 앱을 안 보는 동안에는 웹과의 연결을 끊어 두므로 서버가 구글 푸시로 보낸다.
 *
 * 구글에 등록할 때 쓰는 값은 앱에 넣어 빌드하지 않고 연결한 웹이 알려 준다([PushServer]). 받은 값은 적어 두었다가 앱이 켜질 때마다
 * 구글 라이브러리를 켠다 — 푸시가 꺼져 있던 앱을 깨웠을 때도 풀 수 있게. 내용은 이 폰이 만든 열쇠로 잠겨 온다([PushBox]).
 * 연결하지 않았거나 두 스위치가 모두 꺼져 있으면 구글에 등록하지 않는다. 언제 등록하고 알리고 지울지는 [PushDesk].
 * 메인 스레드에서 부른다. [received] 만 구글 라이브러리의 스레드.
 */
object Push {
    private const val PREFS = "jamsuham_push"
    private const val ANSWER_MS = 60_000L
    private val main = Handler(Looper.getMainLooper())
    private lateinit var app: Context
    private val sp: SharedPreferences get() = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 연결한 웹이 알려 준 값. null = 아직 안 이어졌거나, 웹이 푸시를 켜지 않음 */
    private var server: PushServer? = null
    /** 이번 실행에서 구글 라이브러리를 켠 프로젝트 */
    private var project: String? = null
    /** 구글에 등록하는 중 / 웹에 알리는 중 (한 번에 하나만. 끝나면 [sync] 가 다시 본다) */
    private var registering = false
    private var telling = false
    /** 이번 실행에서 구글에 등록을 물어봤는지 (실패하면 다음에 이어질 때 다시) */
    private var asked = false
    /** 구글에 등록하지 못한 까닭 (구글 플레이 서비스가 없는 폰 등) */
    private var trouble: String? = null
    /** 설정 화면이 상태 글을 다시 그리게 */
    var onChange: (() -> Unit)? = null

    /** 구글이 이 앱에 준 번호 */
    private val fid: String? get() = sp.getString("fid", null)

    fun init(context: Context) {
        app = context.applicationContext
        saved()?.let(::open)
    }

    private fun saved(): PushServer? {
        val s = sp
        fun v(k: String) = s.getString(k, null)
        return PushServer(v("project") ?: return null, v("sender") ?: return null, v("app") ?: return null, v("key") ?: return null, null)
    }

    /** 구글 라이브러리를 켠다. 웹이 다른 프로젝트로 바꿨으면 이번 실행에서는 못 바꾸고 다음에 켤 때부터 */
    private fun open(s: PushServer): Boolean {
        if (project != null) return project == s.project
        return try {
            FirebaseApp.initializeApp(app, FirebaseOptions.Builder().setProjectId(s.project).setGcmSenderId(s.sender).setApplicationId(s.app).setApiKey(s.key).build())
            project = s.project
            true
        } catch (t: Throwable) {
            trouble = t.message ?: t.javaClass.simpleName
            false
        }
    }

    // ------------------------------------------------------------ 등록

    /** 웹과 이어졌다 ([s] = 웹이 알려 준 값) */
    fun hello(s: PushServer?) {
        server = s
        if (trouble != null) asked = false
        if (s != null && s.copy(mine = null) != saved()) {
            sp.edit().clear().putString("project", s.project).putString("sender", s.sender).putString("app", s.app).putString("key", s.key).apply()
        }
        sync()
    }

    /** 이어졌거나, 스위치를 바꿨거나, 구글이 번호를 줬다 → 할 일을 하나 한다 */
    fun sync() {
        val s = server
        val id = fid
        val whisper = AppSettings.whisperAlerts
        val death = AppSettings.deathAlerts
        when (PushDesk.next(s, id, asked, whisper, death)) {
            PushDesk.Do.NOTHING -> {}
            PushDesk.Do.REGISTER -> {
                register(s!!)
                asked = true
                if (id != null) return sync() // 아는 번호가 있으면 구글의 답을 기다리지 않고 웹과 맞춘다
            }
            PushDesk.Do.UPLOAD -> {
                val key = sp.getString("box", null) ?: PushBox.newKey().also { sp.edit().putString("box", it).apply() }
                tell(s!!.copy(mine = PushServer.Mine(id!!, whisper, death))) { it.push(id, key, whisper, death) }
            }
            PushDesk.Do.FORGET -> tell(s!!.copy(mine = null)) { it.pushOff() }
        }
        onChange?.invoke()
    }

    private fun register(s: PushServer) {
        if (registering || !open(s)) return
        registering = true
        // 구글 플레이 서비스가 아예 답하지 않는 폰이 있다 (예전 판) → 준비하는 중이라고 계속 적어 두지 않는다. 늦게라도 답이 오면 그것을 따른다
        main.postDelayed({
            if (registering) {
                registering = false
                trouble = tr("구글 플레이 서비스가 답하지 않음", "Google Play services didn't answer")
                onChange?.invoke()
            }
        }, ANSWER_MS)
        try {
            FirebaseMessaging.getInstance().register().addOnCompleteListener { t ->
                main.post {
                    // 번호는 여기가 아니라 [PushService.onRegistered] 로 온다. 안 됐으면 다음에 이어질 때 다시 해 본다
                    registering = false
                    trouble = if (t.isSuccessful) null else t.exception?.message ?: "?"
                    onChange?.invoke()
                }
            }
        } catch (t: Throwable) {
            registering = false
            trouble = t.message ?: t.javaClass.simpleName
        }
    }

    /** 웹에 알린다. 닿았으면 웹이 아는 값이 [then] 이 된다. 안 닿았으면 다음에 이어질 때 다시 맞춘다 */
    private fun tell(then: PushServer, job: (CloudClient) -> Unit) {
        if (telling) return
        telling = true
        CloudHub.ask(job) { failed ->
            telling = false
            if (failed == null) {
                server = then
                sync() // 그사이 스위치를 또 바꿨을 수 있다
            } else onChange?.invoke()
        }
    }

    fun registered(id: String) = main.post {
        if (!CloudHub.linked) return@post // 연결을 끊은 뒤에 늦게 온 것
        if (fid != id) sp.edit().putString("fid", id).apply()
        sync()
    }

    /** 구글의 등록이 지워졌다. 우리가 지운 것([unlinked])이 아니면 다시 등록한다 */
    fun unregistered(id: String) = main.post {
        if (fid != id) return@post
        sp.edit().remove("fid").apply()
        sync()
    }

    /** 웹과의 연결이 풀렸다: 늦게 오는 것을 풀 수 없게 열쇠를 지우고, 구글의 등록도 지운다 */
    fun unlinked() {
        server = null
        telling = false
        if (fid != null && project != null) {
            try {
                FirebaseMessaging.getInstance().unregister()
            } catch (_: Throwable) {
            }
        }
        sp.edit().remove("fid").remove("box").apply()
    }

    // ------------------------------------------------------------ 설정 화면

    /** 클라우드 잠수의 알림을 받을 수 있는지 (웹이 이 폰의 번호를 안다) */
    val ready: Boolean get() = server?.mine != null && server?.mine?.fid == fid

    /** 클라우드 잠수의 알림이 지금 어떤지. null = 할 말 없음 (연결하지 않았거나 둘 다 끔) */
    fun state(): String? = when {
        !CloudHub.linked || (!AppSettings.whisperAlerts && !AppSettings.deathAlerts) -> null
        ready -> tr("클라우드 잠수의 알림도 이 폰으로 옵니다", "Alerts for cloud AFK come to this phone too")
        server == null && CloudHub.connected -> tr("클라우드 잠수의 알림은 웹에서 아직 준비되지 않았습니다. 이 폰으로 하는 잠수의 알림은 옵니다", "Alerts for cloud AFK aren't ready on the web yet. Alerts for AFK on this phone do work")
        server != null && project != null && project != server?.project -> tr("웹의 구글 설정이 바뀌었습니다. 앱을 껐다가 다시 켜면 클라우드 잠수의 알림을 준비합니다", "The web's Google setup has changed. Close and reopen the app to set up alerts for cloud AFK")
        server == null -> tr("웹에 닿으면 클라우드 잠수의 알림을 준비합니다", "Alerts for cloud AFK are set up once the web is reached")
        trouble != null -> tr("구글 푸시에 등록하지 못해 클라우드 잠수의 알림은 오지 않습니다 ($trouble)", "Couldn't register with Google push, so alerts for cloud AFK won't arrive ($trouble)")
        else -> tr("클라우드 잠수의 알림을 준비하는 중입니다…", "Setting up alerts for cloud AFK…")
    }

    // ------------------------------------------------------------ 받기

    /** 푸시가 왔다 (앱이 꺼져 있었으면 막 켜진 참이라 저장해 둔 것만 쓴다) */
    fun received(data: Map<String, String>) {
        val key = sp.getString("box", null) ?: return // 연결을 끊은 뒤 늦게 온 것
        val n = PushBox.open(data["e"] ?: return, key) ?: return
        if (n.kind == "test") return WhisperNotifier.test(app)
        if (JamsuApp.inForeground) return
        // 웹의 서버 id → 이 폰의 서버. 웹에서 막 추가해 아직 목록에 없으면 웹의 id 그대로 (누르면 서버 목록이 열린다)
        val serverId = Store(app).servers().firstOrNull { it.cloudId == n.sid }?.id ?: n.sid ?: return
        when (n.kind) {
            "whisper" -> if (AppSettings.whisperAlerts) WhisperNotifier.show(app, serverId, n.server, Whisper(n.from ?: return, n.text ?: return), n.atMs)
            "death" -> if (AppSettings.deathAlerts) DeathNotifier.show(app, serverId, n.death ?: return, n.server)
        }
    }
}

/** 구글 라이브러리가 부르는 곳 */
class PushService : FirebaseMessagingService() {
    override fun onRegistered(installationId: String) {
        Push.registered(installationId)
    }

    override fun onUnregistered(installationId: String) {
        Push.unregistered(installationId)
    }

    override fun onMessageReceived(message: RemoteMessage) = Push.received(message.data)
}
