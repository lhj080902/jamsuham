package kr.jamsuham.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import kr.jamsuham.core.SessionStatus
import kr.jamsuham.core.cloud.SeatDesk
import java.util.UUID

/**
 * 이 폰의 잠수가 웹·게임과 자리를 맞추는 곳. 자리 = 같은 마인크래프트 계정 + 같은 서버라서 클라우드·게임·폰 가운데 하나만 들어가 있는다:
 * 게임이 들어오면 폰은 쉬었다가 게임이 끝나면 돌아가고, 클라우드와 폰은 나중에 켠 쪽이 이어받는다. 판단은 엔진의 [SeatDesk] 가 하고 여기는 잠수([SessionHub])·화면과 잇기만 한다.
 * 웹과 함께 쓰는 서버의 폰 잠수만 여기를 거친다 (그 밖의 폰 잠수는 예전 그대로). 모두 메인 스레드에서.
 */
object PhoneSeats : SeatDesk.Host {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var app: Context
    private var desk: SeatDesk? = null

    private val ticker = object : Runnable {
        override fun run() {
            desk?.tick()
            if (SessionHub.anyActive) main.postDelayed(this, 1000)
        }
    }

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        SessionHub.addObserver(object : SessionHub.Observer {
            override fun onStatus(serverId: String, status: SessionStatus) {
                // 사람이 끊었거나 잠수가 스스로 멈췄다: 자리를 비운다
                if (status.state.isActive()) return
                // 클라우드 잠수의 '꺼짐' 은 웹에 다시 붙을 때마다 온다: 클라우드에서 켤지 묻고 있던 창은 그대로 둔다
                if (!SessionHub.isRemote(serverId)) Questions.cancelTake(serverId)
                desk?.close(serverId)
            }
        })
    }

    /** 자리부터 물어보고, 들어가도 되면 [enter]. [web] = 웹에서의 id, [auto] = 앱·폰이 다시 켜져 저절로 잇는 것 */
    fun open(serverId: String, web: String, auto: Boolean): Boolean {
        val d = desk ?: SeatDesk(
            CloudHub.newClient() ?: return false, CloudHub.newClient() ?: return false,
            { UUID.randomUUID().toString() }, { job -> main.post(job) }, this,
        ).also { desk = it }
        d.open(serverId, web, auto, CloudHub.noAsk)
        main.removeCallbacks(ticker)
        main.postDelayed(ticker, 1000)
        return true
    }

    /** 같은 계정이 다른 곳에서 들어와 튕겼다: 게임이면 쉬었다 돌아가려고 기다리기 시작하고 true. 자리를 맞추는 잠수가 아니면 false (예전처럼 멈춘다) */
    fun kicked(serverId: String): Boolean = desk?.kicked(serverId) == true

    /** 게임에 비켜 주고 쉬는 중인지 (접속은 안 했지만 잠수는 켜 둔 것) */
    fun resting(serverId: String): Boolean = desk?.resting(serverId) == true

    fun retryNow() {
        desk?.retryNow()
    }

    /** 웹과의 연결을 끊는다: 잠수 중인 것은 자리와 상관없는 폰 잠수로 이어진다 */
    fun unlink() {
        desk?.unlink()
        desk = null
    }

    // ------------------------------------------------------------ SeatDesk 가 시키는 일

    override fun enter(key: String, back: Boolean) {
        Questions.cancelTake(key)
        val ready = AfkService.prepare(app, key) ?: return SessionHub.leave(key, "")
        SessionHub.start(app, key, ready.config, ready.credentials, keep = true)
        if (back) SessionHub.note(key, tr("게임이 끝나 다시 잠수합니다", "The game ended, so AFK resumes"))
    }

    override fun leave(key: String, message: String) {
        Questions.cancelTake(key)
        SessionHub.leave(key, message)
    }

    override fun rest(key: String, message: String) {
        Questions.cancelTake(key)
        SessionHub.rest(key, message)
    }

    override fun ask(key: String, holder: String, label: String) =
        Questions.askTake(key, holder, label, toCloud = false) { yes -> desk?.choose(key, yes) }

    override fun unlinked() = CloudHub.authLost()
}
