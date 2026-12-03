package kr.jamsuham.core.report

import java.io.File

/**
 * 앱이 갑자기 꺼졌을 때의 오류 글을 기기에 두는 곳 (`files/errors/`). 마지막 하나만 둔다.
 * - 새 기록(`crash.txt`): 아직 보내지 않은 것 — 메인 화면이 알림 줄로 알린다.
 * - 보낸 기록(`crash-sent.txt`): [메일로 보내기]를 누른 것. 실제로 보냈는지는 앱이 알 수 없어서(메일 앱에서 취소할 수 있다)
 *   바로 지우지 않고 [keepSentMs] 동안 남겨, 오류 보내기 창에서 다시 보낼 수 있게 한다. 알림 줄은 다시 뜨지 않는다.
 * 앱 쪽 `CrashLog` 가 쓴다. 여기는 안드로이드와 떼어 두어 PC 에서 시험한다 (`harness errorreport`).
 */
class CrashStore(private val dir: File, private val keepSentMs: Long = 7L * 24 * 3600 * 1000, private val now: () -> Long = System::currentTimeMillis) {
    private val fresh = File(dir, "crash.txt")
    private val sent = File(dir, "crash-sent.txt")

    /** 꺼지는 순간에 부른다 — 되도록 적은 일만 한다 */
    fun write(text: String) {
        dir.mkdirs()
        fresh.writeText(text)
    }

    /** 아직 보내지 않은 꺼진 기록이 있는지 */
    fun hasNew(): Boolean = fresh.isFile && fresh.length() > 0

    /** 보여 줄 꺼진 기록: 새 기록이 먼저, 없으면 보낸 지 얼마 안 된 기록. 기한이 지난 보낸 기록은 지운다 */
    fun text(): String? {
        if (hasNew()) return fresh.readText().takeIf { it.isNotBlank() }
        purge()
        if (!sent.isFile) return null
        return sent.readText().takeIf { it.isNotBlank() }
    }

    /** 기한이 지난 보낸 기록을 지운다 (앱을 켤 때 — 창을 열지 않아도 기기에 남아 있지 않게) */
    fun purge() {
        if (sent.isFile && now() - sent.lastModified() >= keepSentMs) sent.delete()
    }

    /** 새 기록을 보낸 기록으로 옮긴다 (보낼 것이 없으면 아무 일도 없다) */
    fun markSent() {
        if (!hasNew()) return
        sent.delete()
        if (!fresh.renameTo(sent)) {
            sent.writeText(fresh.readText())
            fresh.delete()
        }
        sent.setLastModified(now())
    }

    /** 새 기록과 보낸 기록을 모두 지운다 */
    fun clear() {
        fresh.delete()
        sent.delete()
    }
}
