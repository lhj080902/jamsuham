package kr.jamsuham.app

import android.Manifest
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * 설정: 계정 · 화면(디자인 3종, 밝기, 언어, 글자 크기) · 채팅 · 새 서버 기본값(리소스팩, 이어서 잠수) · 알림 · 저장 공간 · 앱 정보.
 * 화면 모양이 바뀌는 설정은 고르면 바로 이 화면을 다시 만들어 보여 준다 (돌아가면 다른 화면도 다시 그려짐).
 */
class SettingsActivity : BaseActivity() {

    private lateinit var ui: Ui
    private lateinit var accounts: AccountsSection
    private lateinit var feedback: TextView
    /** 스크롤 위치를 다시 만든 뒤에도 유지 */
    private var scroll: ScrollView? = null
    /** 클라우드 잠수의 알림이 지금 어떤지 */
    private var pushState: TextView? = null

    override fun settingsAffectLayout() = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        build(savedInstanceState?.getInt(KEY_SCROLL) ?: 0)
    }

    override fun onResume() {
        super.onResume()
        feedback.setTextIfChanged(feedbackLabel())
        Push.onChange = ::showPushState
        showPushState() // 안드로이드 설정에서 알림을 켜고 돌아왔을 수 있다
    }

    override fun onPause() {
        super.onPause()
        Push.onChange = null
    }

    private fun feedbackLabel() = CloudHub.feedbackUnread.let { if (it > 0) tr("새 답 ${it}개 보기", "New replies ($it)") else tr("건의·문의 보내기", "Send feedback") }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_SCROLL, scroll?.scrollY ?: 0)
    }

    private fun build(scrollY: Int) {
        ui = Ui(this)
        val p = ui.p
        val root = ui.vertical()
        val header = ui.horizontal()
        header.addView(ui.button("←", "ghost") { finish() }, ui.lp(ui.dp(48), ui.dp(44)))
        header.addView(ui.title(tr("설정", "Settings")), ui.lp(0, Ui.WRAP, 1f))
        root.addView(header)

        val body = ui.vertical()

        // ---------------------------------------------------------------- 계정
        accounts = AccountsSection(this, ui)
        body.addView(accounts.listCard, ui.lp())
        body.addView(accounts.addCard, ui.gap(10))

        // ---------------------------------------------------------------- 웹·게임 연결
        body.addView(CloudSection(this, ui).card, ui.gap(10))

        // ---------------------------------------------------------------- 건의·문의
        val talk = ui.card()
        talk.addView(ui.section(tr("건의·문의", "Feedback")))
        talk.addView(ui.text(tr("있으면 좋겠는 것, 잘 안 되는 것, 궁금한 것을 보내 주세요.", "Tell us what you would like, what is not working, or what you want to know."), 13f, p.muted))
        feedback = ui.button(feedbackLabel()) { startActivity(Intent(this, FeedbackActivity::class.java)) }
        talk.addView(feedback, ui.gap(10).apply { height = ui.dp(44) })
        body.addView(talk, ui.gap(10))

        // ---------------------------------------------------------------- 화면
        val look = ui.card()
        look.addView(ui.section(tr("화면", "Appearance")))
        look.addView(ui.label(tr("디자인", "Design")))
        look.addView(themePicker())
        look.addView(ui.label(tr("밝기", "Brightness")))
        look.addView(choices(AppSettings.Night.entries, AppSettings.night, { tr(it.ko, it.en) }) { AppSettings.setNight(this, it); rebuild() })
        look.addView(ui.label(tr("언어 · Language", "Language · 언어")))
        look.addView(choices(AppSettings.Language.entries, AppSettings.language, { tr(it.ko, it.en) }) { AppSettings.setLanguage(it); rebuild() })
        look.addView(ui.hint(tr(
            "서버가 보내는 채팅과 메뉴 글자는 서버가 정한 언어 그대로 나옵니다.",
            "Chat and menu text sent by the server stays in the server's language.",
        )))
        look.addView(ui.label(tr("글자 크기", "Text size")))
        look.addView(choices(AppSettings.TextScale.entries, AppSettings.textScale, { tr(it.ko, it.en) }) { AppSettings.setTextScale(it); rebuild() })
        body.addView(look, ui.gap(10))

        // ---------------------------------------------------------------- 채팅
        val chat = ui.card()
        chat.addView(ui.section(tr("채팅", "Chat")))
        chat.addView(ui.label(tr("채팅 글자 크기", "Chat text size")))
        val sizeRow = ui.horizontal().apply { gravity = Gravity.CENTER_VERTICAL }
        val sample = ui.text("", 14f)
        fun showSize() {
            sample.text = tr("가나다 ABC 123 · ${AppSettings.chatTextSp}", "Hello ABC 123 · ${AppSettings.chatTextSp}")
            sample.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, AppSettings.chatTextSp.toFloat())
        }
        showSize()
        sizeRow.addView(ui.button("−", "plain") { AppSettings.setChatTextSp(AppSettings.chatTextSp - 1); showSize() }, ui.lp(ui.dp(48), ui.dp(42)))
        sizeRow.addView(sample, ui.lp(0, Ui.WRAP, 1f).apply { leftMargin = ui.dp(12) })
        sizeRow.addView(ui.button("+", "plain") { AppSettings.setChatTextSp(AppSettings.chatTextSp + 1); showSize() }, ui.lp(ui.dp(48), ui.dp(42)))
        chat.addView(sizeRow)
        chat.addView(toggle(tr("채팅 줄 앞에 시간 표시", "Show time before each chat line"), AppSettings.chatTimestamps) { AppSettings.setChatTimestamps(it) })
        chat.addView(toggle(tr("채팅 화면을 보는 동안 화면 켜 두기", "Keep the screen on while viewing chat"), AppSettings.keepScreenOn) { AppSettings.setKeepScreenOn(it) })
        body.addView(chat, ui.gap(10))

        // ---------------------------------------------------------------- 새 서버 기본값
        val defaults = ui.card()
        defaults.addView(ui.section(tr("새 서버 기본값", "Defaults for new servers")))
        defaults.addView(toggle(tr("리소스팩 그림 글자(칭호·아이콘) 표시", "Show resource pack glyphs (titles, icons)"), AppSettings.defaultPackGlyphs) { AppSettings.setDefaultPackGlyphs(it) })
        defaults.addView(toggle(tr("큰 리소스팩은 와이파이에서만 받기", "Download large packs on Wi-Fi only"), AppSettings.defaultPackWifiOnly) { AppSettings.setDefaultPackWifiOnly(it) })
        defaults.addView(toggle(tr("폰을 다시 켜거나 앱이 업데이트되면 이어서 잠수", "Resume AFK after reboot or app update"), AppSettings.defaultResumeOnBoot) { AppSettings.setDefaultResumeOnBoot(it) })
        defaults.addView(ui.hint(tr(
            "서버를 새로 추가할 때 이 값으로 시작합니다. 서버마다 서버 설정에서 따로 바꿀 수 있습니다.",
            "New servers start with these values. You can still change them per server.",
        )))
        defaults.addView(ui.button(tr("지금 있는 서버에도 모두 적용", "Apply to all existing servers"), "plain") { applyToAll() }, ui.gap(10).apply { height = ui.dp(44) })
        body.addView(defaults, ui.gap(10))

        // ---------------------------------------------------------------- 데이터
        val data = ui.card()
        data.addView(ui.section(tr("데이터 절약", "Data saver")))
        data.addView(choices(AppSettings.DataSaver.entries, AppSettings.dataSaver, { tr(it.ko, it.en) }) { AppSettings.setDataSaver(it); rebuild() })
        data.addView(ui.hint(tr(
            "켜 두면 접속자 얼굴 그림과 리소스팩 그림 글자를 새로 받지 않습니다 (이미 받아 둔 것은 그대로 보임). " +
                "지형은 원래부터 가장 적게(시야 2청크) 받고 있고, 주변 사람·몹 움직임처럼 서버가 보내는 데이터는 줄일 수 없습니다.",
            "When on, player faces and resource pack glyphs aren't downloaded (already saved ones still show). " +
                "Terrain is already kept to the minimum (2-chunk view distance); data the server sends, such as nearby players and mobs, can't be reduced.",
        )))
        body.addView(data, ui.gap(10))

        // ---------------------------------------------------------------- 알림
        val notify = ui.card()
        notify.addView(ui.section(tr("알림", "Notifications")))
        notify.addView(toggle(tr("귓말 알림", "Whisper alerts"), AppSettings.whisperAlerts) { AppSettings.setWhisperAlerts(it); alertsChanged(it) })
        notify.addView(toggle(tr("사망 알림", "Death alerts"), AppSettings.deathAlerts) { AppSettings.setDeathAlerts(it); alertsChanged(it) })
        notify.addView(ui.hint(tr("앱을 보고 있지 않을 때 알려 줍니다. 귓말은 보낸 사람과 글이 보입니다", "You're alerted when you aren't looking at the app. Whisper alerts show the sender and the message")))
        pushState = ui.hint("").also { notify.addView(it, ui.gap(4)) }
        notify.addView(ui.button(tr("시험 알림 보내기", "Send a test alert"), "plain") { testAlert() }, ui.gap(8).apply { height = ui.dp(44) })
        showPushState()
        notify.addView(toggle(tr("잠수 알림에 데이터 사용량 표시", "Show data usage in the AFK notification"), AppSettings.notifyDataUsage) { AppSettings.setNotifyDataUsage(it) })
        notify.addView(ui.button(tr("안드로이드 알림 설정 열기", "Open Android notification settings"), "plain") {
            try {
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            } catch (_: Throwable) {
                toast(tr("설정 화면을 열 수 없습니다", "Couldn't open settings"))
            }
        }, ui.gap(8).apply { height = ui.dp(44) })
        body.addView(notify, ui.gap(10))

        // ---------------------------------------------------------------- 저장 공간
        val storage = ui.card()
        storage.addView(ui.section(tr("저장 공간", "Storage")))
        val packSize = ui.text(tr("리소스팩 그림 글자: 계산 중…", "Resource pack glyphs: calculating…"), 14f)
        val logSize = ui.text(tr("채팅 기록: 계산 중…", "Chat logs: calculating…"), 14f)
        storage.addView(packSize)
        storage.addView(ui.button(tr("그림 글자 캐시 비우기", "Clear glyph cache"), "plain") {
            confirm(tr("받아 둔 리소스팩 그림 글자를 지울까요? 다음 접속 때 다시 받습니다.", "Delete downloaded glyphs? They'll be downloaded again on next join.")) {
                Glyphs.clearCache(this)
                measure(packSize, logSize)
            }
        }, ui.gap(6).apply { height = ui.dp(42) })
        storage.addView(logSize, ui.gap(12))
        storage.addView(ui.button(tr("채팅 기록 모두 지우기", "Delete all chat logs"), "danger") {
            confirm(tr("모든 서버의 채팅 기록(최근 30일)을 지울까요? 되돌릴 수 없습니다.", "Delete chat logs of all servers (last 30 days)? This can't be undone.")) {
                ChatLog.deleteAll()
                // 지우는 작업이 끝난 뒤 다시 잰다
                window.decorView.postDelayed({ measure(packSize, logSize) }, 500)
            }
        }, ui.gap(6).apply { height = ui.dp(42) })
        body.addView(storage, ui.gap(10))
        measure(packSize, logSize)

        // ---------------------------------------------------------------- 차단한 사용자
        val blocks = ui.card()
        blocks.addView(ui.section(tr("차단한 사용자", "Blocked users")))
        val blocked = BlockList.list()
        if (blocked.isEmpty()) {
            blocks.addView(ui.text(tr("차단한 사용자가 없습니다", "No blocked users"), 14f, p.muted))
        }
        for (b in blocked) {
            val row = ui.horizontal().apply { gravity = android.view.Gravity.CENTER_VERTICAL }
            row.addView(ui.text(b.name, 15f), ui.lp(0, Ui.WRAP, 1f))
            row.addView(ui.button(tr("해제", "Unblock"), "plain") {
                BlockList.remove(b.name)
                rebuild()
            }, ui.lp(Ui.WRAP, ui.dp(38)))
            blocks.addView(row, ui.gap(6))
        }
        blocks.addView(ui.hint(tr("차단한 사람의 채팅은 이 기기에서 보이지 않습니다. 채팅 화면의 접속자 탭이나 채팅 줄을 길게 눌러 차단할 수 있습니다.", "Chat from blocked users is hidden on this device. Block someone from the Players tab or by long-pressing a chat line.")))
        body.addView(blocks, ui.gap(10))

        // ---------------------------------------------------------------- 앱
        val app = ui.card()
        app.addView(ui.section(tr("앱", "App")))
        app.addView(ui.text(tr("잠수크래프트 ", "Jamsucraft ") + Updater.versionLabel(this), 14f, p.muted))
        app.addView(ui.button(tr("정보 · 라이선스 · 개인정보처리방침", "About · Licenses · Privacy"), "plain") { AppInfo.show(this, ui) }, ui.gap(8).apply { height = ui.dp(44) })
        // 체험 서버(로그인 없이 써 보기)를 지운 뒤 다시 넣을 수 있게
        if (!Demo.exists(Store(this))) {
            app.addView(ui.button(tr("체험 서버 추가", "Add demo server"), "plain") {
                Demo.add(Store(this))
                toast(tr("서버 목록에 체험 서버를 추가했습니다", "Added the demo server to the list"))
                rebuild()
            }, ui.gap(8).apply { height = ui.dp(44) })
        }
        if (!Flavor.PLAY && Build.VERSION.SDK_INT >= 23) {
            app.addView(ui.button(tr("배터리 최적화 설정", "Battery optimization settings"), "plain") {
                try {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                } catch (_: Throwable) {
                    toast(tr("설정 화면을 열 수 없습니다", "Couldn't open settings"))
                }
            }, ui.gap(8).apply { height = ui.dp(44) })
        }
        body.addView(app, ui.gap(10))

        val sv = ScrollView(this).apply {
            addView(body)
            // 안드로이드 8 은 화면을 열면 첫 글 칸(연결 코드)에 초점을 줘서 키보드가 뜨고 그 칸까지 내려간다 → 초점을 여기가 먼저 받는다
            if (Build.VERSION.SDK_INT < 28) {
                descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
                isFocusableInTouchMode = true
                defaultFocusHighlightEnabled = false
            }
        }
        scroll = sv
        root.addView(sv, ui.lp(Ui.MATCH, 0, 1f).apply { topMargin = ui.dp(8) })
        setupWindow(root, p)
        setContentView(root)
        if (scrollY > 0) sv.post { sv.scrollTo(0, scrollY) }
    }

    /** 디자인 고르기: 각 디자인의 색으로 그린 작은 견본 카드 */
    private fun themePicker(): HorizontalScrollView {
        val row = ui.horizontal()
        for (t in AppSettings.Theme.entries) {
            val sp = Palette(ui.p.dark, t)
            val r = sp.radius
            fun shape(color: Int, radius: Int) = android.graphics.drawable.GradientDrawable().apply {
                setColor(color)
                cornerRadius = ui.dp(radius) * r
                if (sp.stroke != 0) setStroke(ui.dp(2), sp.stroke)
            }
            val selected = t == AppSettings.theme
            val box = ui.vertical().apply {
                background = shape(sp.bg, 14).apply { if (selected) setStroke(ui.dp(3), ui.p.accent) }
                setPadding(ui.dp(10), ui.dp(10), ui.dp(10), ui.dp(10))
                setOnClickListener {
                    if (!selected) {
                        AppSettings.setTheme(t)
                        rebuild()
                    }
                }
            }
            val miniCard = ui.vertical().apply {
                background = shape(sp.card, 10)
                setPadding(ui.dp(8), ui.dp(6), ui.dp(8), ui.dp(8))
            }
            miniCard.addView(TextView(this).apply { text = tr("서버", "Server"); setTextColor(sp.text); textSize = 12f })
            miniCard.addView(TextView(this).apply { text = tr("● 잠수 중", "● AFK"); setTextColor(sp.ok); textSize = 10f })
            miniCard.addView(TextView(this).apply {
                text = tr("시작", "Start"); setTextColor(sp.onAccent); textSize = 11f; gravity = Gravity.CENTER
                background = shape(sp.accent, 8)
                setPadding(0, ui.dp(3), 0, ui.dp(3))
            }, ui.lp(Ui.MATCH, Ui.WRAP).apply { topMargin = ui.dp(6) })
            box.addView(miniCard, ui.lp(ui.dp(104), Ui.WRAP))
            box.addView(TextView(this).apply {
                text = (if (selected) "✓ " else "") + tr(t.ko, t.en)
                setTextColor(sp.text); textSize = 12f
                setPadding(0, ui.dp(6), 0, 0)
            })
            row.addView(box, ui.lp(Ui.WRAP, Ui.WRAP).apply { rightMargin = ui.dp(8) })
        }
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
    }

    /** 여러 개 중 하나 고르기 (칩 줄) */
    private fun <T> choices(options: List<T>, current: T, label: (T) -> String, onPick: (T) -> Unit): HorizontalScrollView {
        val row = ui.horizontal()
        for (o in options) {
            val chip = ui.chip(label(o)) { if (o != current) onPick(o) }
            if (o == current) {
                chip.background = ui.rounded(ui.p.accent, 14)
                chip.setTextColor(ui.p.onAccent)
            }
            row.addView(chip, ui.lp(Ui.WRAP, Ui.WRAP).apply { rightMargin = ui.dp(6) })
        }
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
    }

    /** 귓말·사망 스위치를 바꿨다: 웹에 알리고, 켰으면 알림이 허락되어 있는지도 본다 */
    private fun alertsChanged(on: Boolean) {
        Push.sync()
        if (on) askNotifications()
        showPushState()
    }

    /** 알림이 허락되지 않았으면 묻는다 (안드로이드 13+). 물었으면 true */
    private fun askNotifications(code: Int = 12): Boolean {
        if (Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return false
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), code)
        return true
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        showPushState()
        if (requestCode == ASK_THEN_TEST && results.firstOrNull() == PackageManager.PERMISSION_GRANTED) testAlert()
    }

    private fun showPushState() {
        val blocked = !(getSystemService(NOTIFICATION_SERVICE) as NotificationManager).areNotificationsEnabled()
        val text = if (blocked) tr("안드로이드 설정에서 이 앱의 알림이 꺼져 있어 아무 알림도 오지 않습니다", "Notifications for this app are off in Android settings, so nothing will arrive") else Push.state()
        pushState?.text = text.orEmpty()
        pushState?.visibility = if (text == null) View.GONE else View.VISIBLE
    }

    /** 클라우드 잠수의 알림까지 되는 폰이면 웹을 거쳐(구글 푸시로), 아니면 이 폰에서 바로 */
    private fun testAlert() {
        if (askNotifications(ASK_THEN_TEST)) return
        if (!Push.ready) return WhisperNotifier.test(this)
        CloudHub.ask({ it.pushTest() }) { failed ->
            toast(if (failed == null) tr("보냈습니다. 몇 초 안에 알림이 오면 됩니다", "Sent. The alert should arrive within a few seconds")
            else tr("보내지 못했습니다: ${failed.message}", "Couldn't send it: ${failed.message}"))
        }
    }

    private fun toggle(label: String, value: Boolean, onChange: (Boolean) -> Unit) = ui.switch(label).apply {
        isChecked = value
        setOnCheckedChangeListener { _, v -> onChange(v) }
    }

    private fun confirm(message: String, action: () -> Unit) {
        AlertDialog.Builder(this)
            .setMessage(message)
            .setPositiveButton(tr("확인", "OK")) { _, _ -> action() }
            .setNegativeButton(tr("취소", "Cancel"), null)
            .show()
    }

    private fun applyToAll() {
        val store = Store(this)
        val list = store.servers().filter { !it.demo } // 체험 서버의 설정은 정해져 있다
        if (list.isEmpty()) {
            toast(tr("저장된 서버가 없습니다", "No saved servers"))
            return
        }
        confirm(tr("서버 ${list.size}개의 리소스팩·이어서 잠수 설정을 위 값으로 바꿀까요?", "Change resource pack and resume settings of ${list.size} servers to these values?")) {
            for (s in list) {
                store.saveServer(
                    s.copy(
                        packGlyphs = AppSettings.defaultPackGlyphs,
                        packWifiOnly = AppSettings.defaultPackWifiOnly,
                        resumeOnBoot = AppSettings.defaultResumeOnBoot,
                    ),
                )
            }
            toast(tr("적용했습니다", "Applied"))
        }
    }

    /** 용량은 파일을 훑어야 해서 백그라운드에서 잰다 */
    private fun measure(packSize: TextView, logSize: TextView) {
        Thread {
            val pack = Glyphs.cacheBytes(this)
            val log = ChatLog.totalBytes()
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                packSize.text = tr("리소스팩 그림 글자: ", "Resource pack glyphs: ") + StatusPanel.bytes(pack)
                logSize.text = tr("채팅 기록: ", "Chat logs: ") + StatusPanel.bytes(log)
            }
        }.apply { isDaemon = true; start() }
    }

    /** 화면 모양이 바뀌는 설정: 이 화면을 바로 다시 만든다 */
    private fun rebuild() {
        val y = scroll?.scrollY ?: 0
        build(y)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        accounts.onLoginResult(requestCode, resultCode, data)
    }

    companion object {
        private const val KEY_SCROLL = "scroll"
        private const val ASK_THEN_TEST = 13
    }
}
