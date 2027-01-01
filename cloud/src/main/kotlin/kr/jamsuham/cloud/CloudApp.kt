package kr.jamsuham.cloud

import kr.jamsuham.cloud.link.MasterLink
import java.io.File
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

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
internal class DataLock private constructor(private val channel: FileChannel, private val lock: FileLock, private val key: Path) {
    private val released = AtomicBoolean(false)

    /** 여러 번 불러도 한 번만 푼다 (열쇠를 두 번 빼면 그사이 같은 폴더를 다시 잠근 다른 [DataLock] 의 열쇠가 빠진다) */
    fun release() {
        if (!released.compareAndSet(false, true)) return
        try {
            lock.release()
        } catch (_: Exception) {
        }
        try {
            channel.close()
        } catch (_: Exception) {
        }
        held.remove(key)
    }

    companion object {
        /**
         * 이 JVM 이 잡고 있는 잠금 파일 (폴더의 실제 경로 + .lock). 같은 JVM 의 두 번째 시도는 파일을 열기 전에 여기서 거절한다 —
         * 리눅스(POSIX fcntl 잠금)에서는 같은 파일의 채널을 하나라도 닫으면 이 JVM 이 그 파일에 건 잠금이 모두 풀린다 (FileLock 설명)
         */
        private val held: MutableSet<Path> = ConcurrentHashMap.newKeySet()

        fun acquire(dataDir: File): DataLock {
            dataDir.mkdirs()
            // 같은 폴더를 다르게 적어도(상대 경로·..·링크) 같은 열쇠가 되게 폴더의 실제 경로에 .lock 을 붙인다
            val key = dataDir.toPath().toRealPath().resolve(".lock")
            if (!held.add(key)) throw DataLockedException(dataDir)
            var channel: FileChannel? = null
            var lock: FileLock? = null
            try {
                channel = FileChannel.open(key, StandardOpenOption.CREATE, StandardOpenOption.WRITE)
                CloudApp.lockChannelsOpenedForTest.incrementAndGet()
                lock = try {
                    channel.tryLock()
                } catch (_: OverlappingFileLockException) {
                    null // [held] 가 먼저 거르므로 이 클래스 밖에서 같은 파일을 잠갔을 때만 온다
                }
                if (lock == null) throw DataLockedException(dataDir)
                return DataLock(channel, lock, key)
            } finally {
                // 다른 프로그램이 잡고 있거나 오류: 연 채널을 닫은 뒤 열쇠를 뺀다
                if (lock == null) {
                    try {
                        channel?.close()
                    } catch (_: Exception) {
                    }
                    held.remove(key)
                }
            }
        }
    }
}

/**
 * 본 서버의 부품들. 만들고 켜고 끄는 순서를 여기 한 곳에 둔다 (Main 과 시험이 같이 쓴다).
 * 만들 때 데이터 폴더부터 잠그고 ([DataLock], 이미 잠겨 있으면 [DataLockedException]) 끌 때 푼다.
 */
class CloudApp private constructor(val config: Config, private val dataLock: DataLock) {
    companion object {
        /** 시험용: 이 프로그램에서 data/.lock 을 연 채널 수 ([DataLock.acquire]) — 같은 프로그램의 두 번째 시도가 파일을 열지 않는지 본다 */
        val lockChannelsOpenedForTest = AtomicInteger()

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
    private val vault = Vault(config.dataDir)
    val auth = MsAuth(config, store, vault)
    val redirect = RedirectLogin(config, auth)
    val site = Site(File(config.dataDir, "site.json"))
    val scheduler = Scheduler().also {
        if (config.localWorker) it.add(LocalRunner("local", config.localCapacity, File(config.dataDir, "engine"), config.allowPrivateTargets, cloudCoreLog))
    }
    val chatLogs = ChatLogs(File(config.dataDir, "chatlogs"))
    /** 리소스팩 그림 글자 (3.5.0). 데이터 폴더 옆 pack-cache — 백업(data/)에 넣지 않는 캐시 */
    val packs = Packs(File(config.dataDir.absoluteFile.parentFile, "pack-cache"), config.allowPrivateTargets)
    /** 건의·문의 (3.13.0). 사진은 data/ 밖 — 백업에 넣지 않는다 (글은 들어간다) */
    val feedback = Feedback(File(config.dataDir, "feedback.json"), File(config.dataDir.absoluteFile.parentFile, "feedback-pics"))
    /** 폰 알림 (3.15.0). 주인이 구글의 두 파일을 넣기 전에는 아무 일도 하지 않는다 */
    val push = Push(File(config.dataDir, "push.json"), vault, store)
    val sessions = SessionManager(config, store, license, auth, scheduler, chatLogs, packs, feedback, push)
    val members = Members(config, store, auth, sessions, feedback)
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
        chatLogs.start()
        packs.start(sessions::packsInUse)
        feedback.start()
        sessions.resumeAtBoot()
    }

    fun stop() {
        try {
            http.stop()
            // 잠수를 먼저 정리한다 (그 뒤에 접속용 서버 연결이 닫히는 것은 "끊김"으로 처리하지 않는다)
            sessions.shutdown()
            link?.stop()
            // 남은 채팅 기록 줄을 적는다 (잠수를 정리한 뒤에)
            chatLogs.close()
            packs.close()
            feedback.close()
            push.stop()
        } finally {
            dataLock.release()
        }
    }
}
