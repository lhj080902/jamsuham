package kr.jamsuham.app

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.view.Gravity
import android.view.WindowManager
import android.widget.ScrollView
import android.widget.Toast

/**
 * 게임(마인크래프트 모드)에 적을 연결 코드를 만들어 보여 주는 창 (2.10.0). 웹과 연결한 폰의 카드([CloudSection])에서 연다.
 * 게임이 그 코드로 이어지면 저절로 닫힌다. 코드는 창에만 보인다 (기록에 남기지 않는다).
 */
class GameCode(private val activity: Activity, private val ui: Ui) {
    private var window: AlertDialog? = null

    /** 코드를 만들어 창을 띄운다. [done] = 답이 온 뒤 (단추를 다시 켜게). 메인 스레드에서 */
    fun make(done: () -> Unit) = CloudHub.gameCode { made, problem ->
        done()
        when {
            activity.isFinishing || activity.isDestroyed -> {}
            made != null -> show(made.first, made.second)
            problem != null -> AlertDialog.Builder(activity)
                .setTitle(TITLE)
                .setMessage(problem)
                .setPositiveButton(tr("닫기", "Close"), null)
                .show()
        }
    }

    fun close() {
        window?.dismiss()
        window = null
    }

    private fun show(code: String, until: Long) {
        close()
        val box = ui.vertical().apply { setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(4)) }
        val big = ui.fit(ui.text(code, 30f, bold = true), 30f, 14f).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = ui.rounded(ui.p.input, 12)
            setPadding(ui.dp(8), 0, ui.dp(8), 0)
        }
        val left = ui.hint("")
        box.addView(big, ui.lp(Ui.MATCH, ui.dp(60)))
        box.addView(left)
        box.addView(ui.text(tr(
            "1. 컴퓨터의 마인크래프트(자바 에디션, Fabric)에 잠수크래프트 모드를 넣습니다. 모드는 jamsucraft.com의 [마인크래프트 모드 받기]에서 받습니다 (로그인했으면 계정 → [모드 받기]).\n" +
                "2. 게임의 멀티플레이 화면 오른쪽 위에 있는 [잠수크래프트] 단추를 누릅니다.\n" +
                "3. 이 코드를 적고 [연결]을 누릅니다.",
            "1. Install the Jamsucraft mod in Minecraft (Java Edition, Fabric) on your computer. Get it at jamsucraft.com with [Get the Minecraft mod] (if you're signed in: Account → [Get the mod]).\n" +
                "2. Press the [Jamsucraft] button at the top right of the game's Multiplayer screen.\n" +
                "3. Enter this code and press [Link].",
        ), 14f).apply { setLineSpacing(0f, 1.15f) }, ui.gap(12))
        box.addView(ui.text(tr("이 코드를 다른 사람에게 알려 주지 마세요.", "Don't share this code with anyone."), 13f, ui.p.warn), ui.gap(10))

        val tick = object : Runnable {
            override fun run() {
                val sec = (until - System.currentTimeMillis()) / 1000
                if (sec > 0) {
                    left.text = tr("${sec / 60}분 ${sec % 60}초 안에 적어 주세요", "Enter it within ${sec / 60}m ${sec % 60}s")
                    box.postDelayed(this, 1000)
                } else {
                    big.alpha = 0.35f
                    window?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    left.text = tr("시간이 지났습니다. 창을 닫고 새 코드를 만들어 주세요", "The time is up. Close this and create a new code")
                }
            }
        }
        val joined: (String) -> Unit = { label ->
            close()
            Toast.makeText(activity.applicationContext, tr("게임과 연결했습니다: $label", "Linked with the game: $label"), Toast.LENGTH_LONG).show()
        }
        window = AlertDialog.Builder(activity)
            .setTitle(TITLE)
            .setView(ScrollView(activity).apply { addView(box) })
            .setPositiveButton(tr("닫기", "Close"), null)
            .setOnDismissListener {
                box.removeCallbacks(tick)
                if (CloudHub.onGame === joined) CloudHub.onGame = null // (닫혔다는 소식은 늦게 온다 — 그 사이 새로 연 창의 것은 두고)
            }
            .show()
        // 화면이 꺼지면 30초 뒤 실시간 소식이 끊겨 이어진 것을 모른다 (JamsuApp) → 코드를 쓸 수 있는 동안은 화면을 켜 둔다
        window?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        CloudHub.onGame = joined
        tick.run()
    }

    private companion object {
        val TITLE get() = tr("게임 연결 코드", "Game link code")
    }
}
