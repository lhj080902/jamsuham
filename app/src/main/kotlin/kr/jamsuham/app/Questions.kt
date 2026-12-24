package kr.jamsuham.app

import android.app.Activity
import android.app.AlertDialog
import android.widget.CheckBox
import android.widget.FrameLayout
import kr.jamsuham.core.cloud.PhoneSeat

/**
 * 답을 들어야 이어지는 물음 (웹과 연결한 폰의 이어받기·서버 넣기). 보이는 화면이 없으면 다음에 보이는 화면에서 묻고,
 * 떠 있던 화면이 사라지면(다시 만들어지면) 그다음 화면에서 다시 묻는다. 모두 메인 스레드에서.
 */
object Questions {
    private class Question(val key: String, val build: (Activity) -> AlertDialog) {
        var on: Activity? = null
        var dialog: AlertDialog? = null
    }

    private val open = ArrayList<Question>()
    private var visible: Activity? = null

    /** [build] 는 아직 띄우지 않은 창을 만든다. 창이 닫히면(어느 단추든 뒤로 가기든) 답을 들은 것으로 친다. 같은 [key] 의 앞 물음은 거둔다 */
    fun ask(key: String, build: (Activity) -> AlertDialog) {
        cancel(key)
        val q = Question(key, build)
        open += q
        visible?.let { show(q, it) }
    }

    /** 알리기만 하는 창 */
    fun tell(title: String, message: String) = ask("tell:$title") { a ->
        AlertDialog.Builder(a).setTitle(title).setMessage(message).setPositiveButton(tr("확인", "OK"), null).create()
    }

    /** 아직 답을 듣지 못한 물음인지 */
    fun waiting(key: String): Boolean = open.any { it.key == key }

    fun cancel(key: String) {
        val q = open.firstOrNull { it.key == key } ?: return
        open -= q
        q.dialog?.dismiss()
    }

    private fun show(q: Question, a: Activity) {
        q.on = a
        q.dialog = q.build(a).apply {
            setOnDismissListener { if (q.on === a) open -= q }
            show()
        }
    }

    fun resumed(a: Activity) {
        visible = a
        for (q in open.toList()) if (q.on == null) show(q, a)
    }

    fun paused(a: Activity) {
        if (visible === a) visible = null
    }

    fun destroyed(a: Activity) {
        for (q in open.toList()) {
            if (q.on !== a) continue
            q.on = null
            q.dialog?.dismiss()
            q.dialog = null
            visible?.takeIf { it !== a }?.let { show(q, it) }
        }
    }

    // ------------------------------------------------------------ 이어받기

    /**
     * 같은 계정으로 그 서버에 들어가 있는 쪽을 내보내고 시작할지 묻는다. [holder] = cloud·app(폰)·game, [label] = 그 이름표, [toCloud] = 클라우드에서 켜려는 것 (아니면 이 폰).
     * 게임을 끊는 것은 늘 묻고, 클라우드와 폰 사이는 '다음부터 묻지 않기' 를 고를 수 있다
     */
    fun askTake(serverId: String, holder: String, label: String, toCloud: Boolean, answer: (Boolean) -> Unit) = ask("take:$serverId") { a ->
        // 여러 서버를 함께 켜면 어느 서버를 묻는 것인지 알 수 없다
        val server = Store(a).server(serverId)?.displayName ?: "?"
        val phone = PhoneSeat.shortLabel(label).ifBlank { "?" }
        val message = when {
            holder == "game" -> tr("이 서버에서 게임을 하고 있습니다 ($phone). 게임을 끊고 잠수를 시작할까요?", "You are playing on this server ($phone). Disconnect the game and start AFK?")
            holder == "cloud" -> tr("클라우드에서 잠수 중입니다. 끊고 이 폰에서 시작할까요?", "Already AFK in the cloud. Disconnect it and start on this phone?")
            toCloud -> tr("폰($phone)에서 잠수 중입니다. 끊고 클라우드에서 시작할까요?", "AFK on a phone ($phone). Disconnect it and start in the cloud?")
            else -> tr("다른 폰($phone)에서 잠수 중입니다. 끊고 이 폰에서 시작할까요?", "AFK on another phone ($phone). Disconnect it and start on this phone?")
        }
        val never = CheckBox(a).apply { text = tr("다음부터 묻지 않기", "Don't ask again") }
        AlertDialog.Builder(a)
            .setTitle(if (holder == "game") tr("'$server' 에서 플레이 중입니다", "Playing on '$server'") else tr("'$server' 에 이미 잠수 중입니다", "Already AFK on '$server'"))
            .setMessage(message)
            .apply {
                if (holder != "game") {
                    val pad = (18 * a.resources.displayMetrics.density).toInt()
                    setView(FrameLayout(a).apply { setPadding(pad, 0, pad, 0); addView(never) })
                }
            }
            .setPositiveButton(tr("끊고 시작", "Disconnect and start")) { _, _ ->
                if (never.isChecked) CloudHub.setNoAsk(true)
                answer(true)
            }
            .setNegativeButton(tr("취소", "Cancel")) { _, _ -> answer(false) }
            .setOnCancelListener { answer(false) }
            .create()
    }

    /** 자리가 정해졌거나 잠수를 그만둬서 더 물을 것이 없다 */
    fun cancelTake(serverId: String) = cancel("take:$serverId")
}
