package kr.jamsuham.app

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView

/**
 * 처음 켰을 때의 화면 (약관이 크게 바뀌었을 때도 — [Terms.VERSION]): [시작하기] 하나로 이용 약관과 개인정보처리방침에 동의하고 시작한다.
 * 동의하기 전에는 어느 화면을 열어도 여기로 온다 ([BaseActivity]). 뒤로 가면 앱이 닫힌다.
 */
class StartActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ui = Ui(this)
        val hello = ui.vertical().apply { gravity = Gravity.CENTER }
        hello.addView(ImageView(this).apply { setImageDrawable(applicationInfo.loadIcon(packageManager)) }, ui.lp(ui.dp(112), ui.dp(112)))
        hello.addView(centered(ui.text(tr("잠수크래프트", "Jamsucraft"), 26f, bold = true)), ui.gap(18))
        hello.addView(centered(ui.text(tr("마인크래프트 서버에 잠수해 두고 채팅도 하는 앱", "Stay AFK on Minecraft servers and keep chatting"), 15f, ui.p.muted)), ui.gap(6))

        val root = ui.vertical().apply { gravity = Gravity.CENTER_HORIZONTAL }
        // 초점 표시는 끈다: 안드로이드 8 이나 키보드로 켠 기기에서는 이 칸이 첫 초점을 받아 회색 네모로 덮인다
        root.addView(ScrollView(this).apply { isFillViewport = true; defaultFocusHighlightEnabled = false; addView(hello) }, ui.lp(Ui.MATCH, 0, 1f))
        // 태블릿·가로 화면에서 단추가 끝에서 끝까지 늘어나지 않게
        val width = if (resources.configuration.screenWidthDp > 480) ui.dp(420) else Ui.MATCH
        root.addView(ui.button(tr("시작하기", "Get started"), "primary") {
            Terms.accept(this)
            // 약관이 바뀐 뒤 잠수 알림을 눌러 왔으면 서버 목록이 이미 아래에 있다 → 하나만 남게 새로 시작한다
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        }, ui.lp(width, ui.dp(52)).apply { topMargin = ui.dp(12) })
        root.addView(centered(ui.hint(tr("시작하기를 누르면 아래에 동의하는 것으로 봅니다", "By pressing Get started, you agree to these"))), ui.gap(6))
        val papers = ui.horizontal().apply { gravity = Gravity.CENTER }
        fun paper(title: String, file: String) = papers.addView(ui.button(title, "ghost") { AppInfo.showDocument(this, ui, title, file) }.apply {
            textSize = 13f * ui.scale
            setTextColor(ui.p.accent)
        }, ui.lp(Ui.WRAP, ui.dp(44)))
        paper(tr("이용 약관", "Terms of Use"), Terms.file)
        paper(tr("개인정보처리방침", "Privacy policy"), "privacy-policy.md")
        root.addView(papers, ui.lp())
        setupWindow(root, ui.p, 20)
        setContentView(root)
    }

    private fun centered(tv: TextView) = tv.apply { gravity = Gravity.CENTER }
}
