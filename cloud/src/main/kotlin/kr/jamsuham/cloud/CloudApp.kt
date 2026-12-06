package kr.jamsuham.cloud

import kr.jamsuham.cloud.link.MasterLink
import java.io.File
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.StandardOpenOption

/** 접속용 서버 포트를 열지 못했다 (웹 포트를 못 연 것과 안내를 나누려고 따로 둔다) */
class LinkPortException(cause: Throwable) : Exception(cause)

/** 다른 jamsu-cloud 가 이 데이터 폴더를 잠가 두었다 ([DataLock]). 메시지는 그대로 서버 기록에 남긴다 (README.txt 가 인용) */
class DataLockedException(dataDir: File) :
    Exception("다른 jamsu-cloud 가 이 데이터 폴더를 쓰고 있습니다 (${dataDir.absolutePath}). 그쪽을 먼저 끈 뒤 다시 켜 주세요")

/**
 * 데이터 폴더 잠금 `data/.lock`: 두 서버가 한 데이터 폴더를 같이 쓰면 서로의 파일(기록 파일·회원 파일)을 덮어쓴다.
 * 운영체제가 쥐고 있는 잠금이라 서버가 갑자기 꺼져도 남지 않는다. 파일은 지우지 않는다 (지우면 다른 서버가 새 파일을 잠글 수 있다).
 * 본 서버만 잠근다 — 접속용 서버(worker)와 grant/revoke 명령은 데이터 폴더를 쓰지 않거나 켜진 서버와 같이 쓰는 것이 정상이다
 */
internal class DataLock private constructor(private val channel: FileChannel, private val lock: FileLock) {
    fun release() {
        try {
            lock.release()
        } catch (_: Exception) {
        }
        try {
            channel.close()
        } catch (_: Exception) {
        }
    }

    companion object {
        fun acquire(dataDir: File): DataLock {
            dataDir.mkdirs()
            val channel = FileChannel.open(File(dataDir, ".lock").toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
            val lock = try {
                channel.tryLock()
            } catch (_: OverlappingFileLockException) {
                null // 같은 프로그램 안에서 이미 잠갔다 (시험이 한 프로그램에서 서버를 여럿 켤 때)
            } catch (t: Throwable) {
                channel.close()
                throw t
            }
            if (lock == null) {
                channel.close()
                throw DataLockedException(dataDir)
            }
            return DataLock(channel, lock)
        }
    }
}

/**
 * 본 서버의 부품들. 만들고 켜고 끄는 순서를 여기 한 곳에 둔다 (Main 과 시험이 같이 쓴다).
 * 만들 때 데이터 폴더부터 잠그고 ([DataLock], 이미 잠겨 있으면 [DataLockedException]) 끌 때 푼다.
 */
class CloudApp private constructor(val config: Config, private val dataLock: DataLock) {
    companion object {
        /** 데이터 폴더를 잠근 뒤 부품을 만든다 — 파일을 읽거나 옮기기 전에. 만들다 실패하면 잠금을 푼다 */
        operator fun invoke(config: Config): CloudApp {
            val lock = DataLock.acquire(config.dataDir)
            return try {
                CloudApp(config, lock)
            } catch (t: Throwable) {
                lock.release()
                throw t
            }
        }
    }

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
        try {
            http.stop()
            // 잠수를 먼저 정리한다 (그 뒤에 접속용 서버 연결이 닫히는 것은 "끊김"으로 처리하지 않는다)
            sessions.shutdown()
            link?.stop()
        } finally {
            dataLock.release()
        }
    }
}
