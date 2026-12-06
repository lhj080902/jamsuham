package kr.jamsuham.cloud

import kr.jamsuham.cloud.link.MasterLink
import java.io.File

/** 접속용 서버 포트를 열지 못했다 (웹 포트를 못 연 것과 안내를 나누려고 따로 둔다) */
class LinkPortException(cause: Throwable) : Exception(cause)

/** 본 서버의 부품들. 만들고 켜고 끄는 순서를 여기 한 곳에 둔다 (Main 과 시험이 같이 쓴다) */
class CloudApp(val config: Config) {
    val store = DataStore(config.dataDir)
    val premium = Premium(config)
    val ledger = Ledger(File(config.dataDir, "ledger.jsonl"))
    val keys = Keys(File(config.dataDir, "keys.json"))
    val license = License(config, store, premium, ledger, keys)
    val deposits = Deposits(File(config.dataDir, "deposits.json"), license)
    val auth = MsAuth(config, store, Vault(config.dataDir))
    val redirect = RedirectLogin(config, auth)
    val site = Site(File(config.dataDir, "site.json"))
    val scheduler = Scheduler().also {
        if (config.localWorker) it.add(LocalRunner("local", config.localCapacity, File(config.dataDir, "engine"), config.allowPrivateTargets, cloudCoreLog))
    }
    val sessions = SessionManager(config, store, license, auth, Presence(), scheduler)
    val members = Members(config, store, auth, sessions)
    val link: MasterLink? = if (config.workerPort > 0) MasterLink(config, scheduler, sessions::runnerAttached, sessions::runnerLost) else null
    val http = HttpApi(this)

    /**
     * v2 데이터 옮기기 → 이용권 기록 맞추기 → 웹 → 접속용 서버 포트 → 잠수 중이던 서버 이어서 접속.
     * 웹 포트를 못 열면 BindException, 접속용 서버 포트는 [LinkPortException]
     */
    fun start() {
        Migration.run(store, config.dataDir)
        license.recover()
        deposits.recover(ledger)
        http.start()
        try {
            link?.start()
        } catch (e: Exception) {
            throw LinkPortException(e)
        }
        sessions.resumeAtBoot()
    }

    fun stop() {
        http.stop()
        // 잠수를 먼저 정리한다 (그 뒤에 접속용 서버 연결이 닫히는 것은 "끊김"으로 처리하지 않는다)
        sessions.shutdown()
        link?.stop()
    }
}
