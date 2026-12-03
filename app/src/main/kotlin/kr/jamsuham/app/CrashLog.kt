package kr.jamsuham.app

import android.content.Context
import android.os.Build
import kr.jamsuham.core.CoreLog
import kr.jamsuham.core.report.CrashStore
import kr.jamsuham.core.report.ErrorReport
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 오류 내용을 **기기 안에** 모아 둔다 — 이용자가 "오류 보내기"([ErrorReports])로 보낼 수 있게.
 * 앱이 스스로 보내는 것은 없다 (개인정보처리방침 2-3).
 * - 앱이 갑자기 꺼질 때: 그 오류를 `files/errors/crash.txt` 에 쓴다 (마지막 하나만). 다음에 켜면 메인 화면 배너로 알린다.
 *   [메일로 보내기]를 누르면 배너는 사라지지만 기록은 7일 동안 남는다 (메일 앱에서 취소해도 다시 보낼 수 있게 — [CrashStore]).
 * - 꺼지지 않은 오류: 경고·오류 기록과 화면에 나온 오류 줄(킥 사유 등)을 최근 것만 메모리에 둔다 (앱을 끄면 사라짐).
 * 무엇을 가리고 어떻게 자를지는 core 의 [ErrorReport] (PC 시험 `harness errorreport`).
 */
object CrashLog {
    private val ring = ErrorReport.Ring(150, maxLine = 1200)
    @Volatile private var store: CrashStore? = null

    // 꺼지는 순간에는 되도록 아무것도 새로 계산하지 않게, 빌드 정보는 미리 만들어 둔다.
    // 파일에 적어 두는 까닭: 업데이트한 뒤에 켜면 빌드 번호가 달라져, 줄인 이름(R8)을 풀 맵핑을 못 찾는다
    @Volatile private var build = ""
    private var installed = false

    // 같은 경고가 줄줄이 이어질 때(패킷 변환 실패 등) 다른 기록을 밀어내지 않게 한 번만 적는다
    private val lock = Any()
    private var lastKey: String? = null
    private var repeats = 0

    /** 꺼지는 오류를 잡는 처리기를 건다. 원래 처리기(시스템의 앱 종료·Play 의 충돌 보고)는 그대로 부른다 */
    fun init(app: Context) {
        if (installed) return
        installed = true
        store = CrashStore(File(app.filesDir, "errors")).also {
            try {
                it.purge()
            } catch (_: Throwable) {
            }
        }
        build = try {
            "Build ${Updater.currentBuild(app)} (${Updater.versionLabel(app)}, ${flavor()})"
        } catch (_: Throwable) {
            "Build ?"
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            // 적다가 또 오류가 나도(저장 공간·메모리 부족) 앱은 원래대로 꺼져야 한다
            try {
                write(thread, error)
            } catch (_: Throwable) {
            }
            if (previous != null) {
                previous.uncaughtException(thread, error)
            } else {
                android.os.Process.killProcess(android.os.Process.myPid())
                kotlin.system.exitProcess(10)
            }
        }
    }

    private fun write(thread: Thread, error: Throwable) {
        val s = store ?: return
        s.write(
            build + "\n" +
                "Time " + SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date()) + "\n" +
                "Thread " + thread.name + "\n" +
                ErrorReport.describe(error),
        )
    }

    /** 엔진·앱의 경고·오류 기록 ([SessionHub.log]). 정보 기록은 넣지 않는다 */
    fun note(level: Int, message: String, error: Throwable?) {
        if (level < CoreLog.WARN) return
        val tag = if (level >= CoreLog.ERROR) "E" else "W"
        val detail = if (error == null) "" else "\n" + ErrorReport.describe(error, framesPerCause = 3, maxCauses = 5)
        add("$tag $message", detail)
    }

    /** 화면에 나온 오류 줄 (킥 사유, 접속을 멈춘 이유) */
    fun noteLine(text: String) = add("! $text", "")

    private fun add(head: String, detail: String) {
        synchronized(lock) {
            if (head == lastKey) {
                repeats++
                return
            }
            if (repeats > 0) ring.add("  (x${repeats + 1})")
            lastKey = head
            repeats = 0
            ring.add(SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date()) + " " + head + detail)
        }
    }

    /** 지난번에 앱이 갑자기 꺼진 기록 가운데 아직 보내지 않은 것이 있는지 (메인 화면 배너) */
    fun hasCrash(): Boolean = try {
        store?.hasNew() == true
    } catch (_: Throwable) {
        false
    }

    /** 보낼 꺼진 기록: 아직 보내지 않은 것, 없으면 보낸 지 7일이 안 된 것 */
    private fun crashText(): String? = try {
        store?.text()?.take(64_000)?.takeIf { it.isNotBlank() }
    } catch (_: Throwable) {
        null
    }

    /** [메일로 보내기]를 눌렀다: 메인 화면 배너는 사라지고, 기록은 다시 보낼 수 있게 얼마 동안 남는다 */
    fun markSent() {
        try {
            store?.markSent()
        } catch (_: Throwable) {
        }
    }

    /** 꺼진 기록과 최근 기록을 모두 지운다 */
    fun clear() {
        try {
            store?.clear()
        } catch (_: Throwable) {
        }
        synchronized(lock) {
            ring.clear()
            lastKey = null
            repeats = 0
        }
    }

    /** 보낼 글. [maxChars] 를 넘지 않게 자른다 (메일 본문용. 복사는 넉넉히) */
    fun report(context: Context, maxChars: Int): String {
        val pending = synchronized(lock) { if (repeats > 0) listOf("  (x${repeats + 1})") else emptyList() }
        return ErrorReport.compose(header(context), crashText(), ring.snapshot() + pending, maxChars)
    }

    /** 메일 제목 */
    fun subject(context: Context): String =
        tr("[잠수크래프트] 오류 보내기 ", "[Jamsucraft] Error report ") + version(context) + if (crashText() != null) tr(" — 앱 꺼짐", " — crash") else ""

    private fun header(context: Context): String = listOf(
        tr("잠수크래프트 ", "Jamsucraft ") + version(context),
        "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
        tr("기기: ", "Device: ") + Build.MANUFACTURER + " " + Build.MODEL,
        tr("앱 언어: 한국어", "App language: English"),
        tr("보낸 시각: ", "Sent at: ") + SimpleDateFormat("yyyy-MM-dd HH:mm Z", Locale.US).format(Date()),
    ).joinToString("\n")

    private fun version(context: Context): String = try {
        Updater.versionLabel(context) + tr(" (빌드 ${Updater.currentBuild(context)}, ${flavor()})", " (build ${Updater.currentBuild(context)}, ${flavor()})")
    } catch (_: Throwable) {
        "?"
    }

    private fun flavor(): String = if (Flavor.PLAY) "Play" else "GitHub"
}
