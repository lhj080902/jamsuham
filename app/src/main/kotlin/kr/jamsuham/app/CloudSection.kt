package kr.jamsuham.app

import android.app.Activity
import android.app.AlertDialog
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/**
 * 설정 화면의 "웹·게임 연결" 카드: 웹의 계정 창에서 만든 코드로 이 폰을 연결하고, 연결한 뒤에는 상태를 보여 주고, 게임을 이을 코드를 만들고, 끊는다 ([CloudHub]).
 * 연결하지 않으면 앱은 이 카드가 없는 것과 똑같이 돈다.
 */
class CloudSection(private val activity: Activity, private val ui: Ui) {
    private val box: LinearLayout = ui.vertical()
    private lateinit var who: TextView
    private lateinit var state: TextView
    private lateinit var noAsk: Switch
    private val gameCode = GameCode(activity, ui)
    /** 그려 둔 것이 연결된 모습인지 (아직 안 그렸으면 null) */
    private var drawn: Boolean? = null

    val card: LinearLayout = ui.card().apply {
        addView(ui.section(tr("웹·게임 연결", "Link the web and game")))
        addView(box)
    }

    /** 카드가 보이는 동안 1초마다 (연결 상태·이용 기간은 웹의 소식으로 바뀐다) */
    private val watch = object : Runnable {
        override fun run() {
            refresh()
            card.postDelayed(this, 1000)
        }
    }

    init {
        refresh()
        card.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                card.postDelayed(watch, 1000)
            }

            override fun onViewDetachedFromWindow(v: View) {
                card.removeCallbacks(watch)
                gameCode.close()
            }
        })
    }

    private fun refresh() {
        val linked = CloudHub.linked
        if (drawn != linked) {
            drawn = linked
            box.removeAllViews()
            if (linked) drawLinked() else drawUnlinked()
        }
        if (!linked) return
        who.setTextIfChanged(tr("${CloudHub.member} 님의 웹과 연결됨", "Linked to ${CloudHub.member}'s web account"))
        state.setTextIfChanged(CloudHub.describe())
        if (noAsk.isChecked != CloudHub.noAsk) noAsk.isChecked = CloudHub.noAsk
    }

    private fun drawUnlinked() {
        val site = CloudHub.url.substringAfter("://")
        box.addView(ui.hint(tr(
            "이 폰과 웹($site), 마인크래프트 게임이 같은 서버 목록을 쓰고 서로의 잠수를 보고 이어받습니다. 클라우드에서 도는 잠수도 이 앱에서 조작합니다. " +
                "연결하면 함께 쓰는 서버의 이름·주소·자동 명령어·웨이포인트와 차단 목록이 웹에 저장되고, 이 폰이 그 서버에서 잠수 중인지도 웹과 게임이 알게 됩니다. " +
                "양쪽에 있는 서버의 설정이 서로 다르면 어느 쪽 것을 쓸지 물어봅니다.",
            "This phone, the web ($site) and the Minecraft game share one server list, and see and take over each other's AFK. You can control cloud AFK in this app too. " +
                "Once linked, the name, address, auto commands and waypoints of shared servers and your block list are saved on the web, and the web and the game know when this phone is AFK on them. " +
                "If a server is on both sides with different settings, you're asked which ones to use.",
        )))
        box.addView(ui.label(tr("연결 코드", "Link code")))
        val code = ui.input(tr("예: K7PM-4XQD", "e.g. K7PM-4XQD")).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        val problem = ui.text("", 13f, ui.p.err).apply { visibility = View.GONE }
        lateinit var go: Button
        go = ui.button(tr("연결", "Link"), "primary") {
            val text = code.text.toString().trim()
            if (text.isEmpty()) return@button
            go.isEnabled = false
            problem.visibility = View.GONE
            CloudHub.link(text) { error ->
                go.isEnabled = true
                if (error == null) toast(tr("웹과 연결했습니다", "Linked with the web"))
                else {
                    problem.text = error
                    problem.visibility = View.VISIBLE
                }
                refresh()
            }
        }
        val row = ui.horizontal()
        row.addView(code, ui.lp(0, Ui.WRAP, 1f))
        row.addView(go, ui.lp(Ui.WRAP, ui.dp(44)).apply { leftMargin = ui.dp(8) })
        box.addView(row, ui.lp())
        box.addView(problem, ui.gap(6))
        box.addView(ui.hint(tr(
            "웹에 로그인한 뒤 계정 → '게임·앱 연결' → [연결 코드 만들기]를 누르면 나옵니다. 코드는 5분 안에 한 번만 쓸 수 있습니다. 게임을 잇는 코드는 이 폰을 연결한 뒤 여기서 만들 수 있습니다.",
            "Sign in on the web, then open Account → 'Link the game or app' → [Create a link code]. A code works once, within 5 minutes. Once this phone is linked, you can create the code for the game right here.",
        )), ui.gap(6))
    }

    private fun drawLinked() {
        who = ui.text("", 15f, ui.p.text, bold = true)
        state = ui.hint("")
        noAsk = ui.switch(tr("폰과 클라우드 사이에서 이어받을 때 묻지 않기", "Don't ask when taking over between the phone and the cloud")).apply {
            isChecked = CloudHub.noAsk
            setOnCheckedChangeListener { _, on -> if (on != CloudHub.noAsk) CloudHub.setNoAsk(on) }
        }
        box.addView(who)
        box.addView(state)
        lateinit var game: Button
        game = ui.button(tr("게임 연결 코드 만들기", "Create a game link code"), "plain") {
            game.isEnabled = false
            gameCode.make { game.isEnabled = true }
        }
        box.addView(game, ui.gap(10))
        box.addView(ui.hint(tr(
            "마인크래프트에 잠수크래프트 모드를 넣고 이 코드를 적으면 게임과도 이어집니다. 잠수 중인 서버에 게임으로 들어가면 잠수가 비켜 주고, 나오면 돌아옵니다.",
            "Install the Jamsucraft mod in Minecraft and enter this code to link the game too. Join a server you're AFK on with the game and AFK steps aside, then comes back when you leave.",
        )))
        box.addView(noAsk, ui.gap(8))
        box.addView(ui.button(tr("연결 끊기", "Unlink"), "danger") { confirmUnlink() }, ui.gap(8))
        // Play 의 계정 삭제 규칙: 회원 정보를 지우는 길이 앱 안에서도 보여야 한다. 지우는 것은 웹에서 (앱 토큰으로는 못 한다)
        box.addView(ui.button(tr("회원 탈퇴 · 정보 지우기", "Delete membership and data"), "ghost") { AppInfo.open(activity, CloudHub.url + "/delete-account.html" + tr("", "#en")) }, ui.gap(4))
    }

    private fun confirmUnlink() {
        AlertDialog.Builder(activity)
            .setTitle(tr("웹과 연결 끊기", "Unlink from the web"))
            .setMessage(tr(
                "이 폰의 연결만 끊습니다. 웹에 있는 서버와 클라우드에서 도는 잠수는 그대로이고, 이 폰의 서버 목록도 남습니다.",
                "Only this phone is unlinked. The servers on the web and cloud AFK stay as they are, and this phone keeps its server list.",
            ))
            .setPositiveButton(tr("연결 끊기", "Unlink")) { _, _ ->
                CloudHub.unlink()
                refresh()
            }
            .setNegativeButton(tr("취소", "Cancel"), null)
            .show()
    }

    private fun toast(s: String) = Toast.makeText(activity.applicationContext, s, Toast.LENGTH_LONG).show()
}
