package kr.jamsuham.app

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import kr.jamsuham.core.cloud.ListSync
import kr.jamsuham.core.via.ViaSetup

/** 서버 추가/편집: 이름, 주소, 버전, 계정, 접속 후 자동 명령어, 재접속 옵션 */
class ServerEditActivity : BaseActivity() {

    /** 입력하던 내용이 사라지지 않게, 설정이 바뀌어도 이 화면은 다시 만들지 않는다 */
    override fun settingsAffectLayout() = false

    private lateinit var ui: Ui
    private lateinit var store: Store
    private lateinit var accounts: AccountStore
    private var original: ServerEntry? = null

    private lateinit var nameInput: EditText
    private lateinit var addressInput: EditText
    private lateinit var versionSpinner: Spinner
    private lateinit var accountSpinner: Spinner
    private lateinit var commandsInput: EditText
    private lateinit var delayInput: EditText
    private lateinit var intervalInput: EditText
    private lateinit var rulesInput: EditText
    private lateinit var autoReconnect: Switch
    private lateinit var reconnectOnKick: Switch
    private lateinit var packGlyphs: Switch
    private lateinit var resumeOnBoot: Switch
    private lateinit var walkOnJoin: Switch
    private lateinit var packWifiOnly: Switch
    /** 웹과 연결했을 때만 있다 */
    private var shareSwitch: Switch? = null
    private var cloudSwitch: Switch? = null

    private val versionNames = ArrayList<String>()
    /** 계정 칸의 줄마다 계정 id (이 폰에 없는 계정이나 "계정 없음" 줄은 null) */
    private var accountIds: List<String?> = emptyList()
    private var pendingAccountId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        store = Store(this)
        accounts = AccountStore(this)
        original = intent.getStringExtra(EXTRA_ID)?.let { store.server(it) }
        original?.takeIf { it.demo }?.let {
            buildDemoEditor(it)
            return
        }
        val s = (original ?: ServerEntry(
            packGlyphs = AppSettings.defaultPackGlyphs,
            packWifiOnly = AppSettings.defaultPackWifiOnly,
            resumeOnBoot = AppSettings.defaultResumeOnBoot,
        ))
        pendingAccountId = s.accountId?.takeIf { accounts.get(it) != null } ?: firstAccount()

        val root = ui.vertical()
        val header = ui.horizontal()
        header.addView(ui.button("←", "ghost") { finish() }, ui.lp(ui.dp(48), ui.dp(44)))
        header.addView(ui.title(if (original == null) tr("서버 추가", "Add server") else tr("서버 설정", "Server settings")), ui.lp(0, Ui.WRAP, 1f))
        header.addView(ui.button(tr("저장", "Save"), "primary") { save() }, ui.lp(Ui.WRAP, ui.dp(42)))
        root.addView(header)

        val scroll = ScrollView(this).apply { isFillViewport = true }
        val form = ui.vertical()

        // 서버
        val serverCard = ui.card()
        serverCard.addView(ui.section(tr("서버", "Server")))
        serverCard.addView(ui.label(tr("이름 (목록에 보이는 이름)", "Name (shown in the list)")))
        nameInput = ui.input(tr("예: 메인서버", "e.g. Main server")).apply { setText(s.name) }
        serverCard.addView(nameInput, ui.lp())
        serverCard.addView(ui.label(tr("주소", "Address")))
        addressInput = ui.input(tr("예: play.example.kr 또는 1.2.3.4:25565", "e.g. play.example.com or 1.2.3.4:25565")).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(s.address)
        }
        serverCard.addView(addressInput, ui.lp())
        serverCard.addView(ui.label(tr("버전", "Version")))
        versionNames.add(tr(AUTO_LABEL, "Auto-detect (recommended)"))
        try {
            ViaSetup.selectableVersions().forEach { versionNames.add(it.name) }
        } catch (t: Throwable) {
            SessionHub.log.e("버전 목록 오류", t)
        }
        versionSpinner = spinner(versionNames)
        versionSpinner.setSelection(s.fixedVersion?.let { versionNames.indexOf(it).coerceAtLeast(0) } ?: 0)
        serverCard.addView(versionSpinner, ui.lp(Ui.MATCH, ui.dp(48)))
        serverCard.addView(ui.hint(tr("자동 감지는 서버가 알려 주는 버전으로 접속합니다. 접속이 안 되면 버전을 직접 골라 보세요.", "Auto-detect connects with the version the server reports. If you can't connect, try picking the version yourself.")))
        form.addView(serverCard, ui.lp())

        // 계정
        val accountCard = ui.card()
        accountCard.addView(ui.section(tr("계정", "Account")))
        accountSpinner = Spinner(this)
        accountCard.addView(accountSpinner, ui.lp(Ui.MATCH, ui.dp(48)))
        accountCard.addView(ui.button(tr("계정 관리 / 추가", "Manage / add accounts"), "plain") {
            startActivityForResult(Intent(this, AccountsActivity::class.java), REQ_ACCOUNTS)
        }, ui.gap(8))
        form.addView(accountCard, ui.gap(10))

        // 자동 명령어
        val cmdCard = ui.card()
        cmdCard.addView(ui.section(tr("접속 후 자동 실행", "Run after joining")))
        commandsInput = ui.input(tr("예: /잠수\n/server afk", "e.g. /afk\n/server afk"), singleLine = false).apply {
            minLines = 2
            maxLines = 8
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setText(s.joinCommands.joinToString("\n"))
        }
        cmdCard.addView(commandsInput, ui.lp())
        val delayRow = ui.horizontal().apply { setPadding(0, ui.dp(10), 0, 0) }
        delayRow.addView(ui.text(tr("접속 후 첫 명령어까지", "Delay before first command"), 14f), ui.lp(0, Ui.WRAP, 1f))
        delayInput = ui.input("3").apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            gravity = Gravity.CENTER
            setText(s.joinDelaySec.toString())
        }
        delayRow.addView(delayInput, ui.lp(ui.dp(70), Ui.WRAP))
        delayRow.addView(ui.text(tr("초", "s"), 14f).apply { setPadding(ui.dp(6), 0, 0, 0) })
        cmdCard.addView(delayRow, ui.lp())
        val intervalRow = ui.horizontal().apply { setPadding(0, ui.dp(6), 0, 0) }
        intervalRow.addView(ui.text(tr("명령어 사이 간격", "Interval between commands"), 14f), ui.lp(0, Ui.WRAP, 1f))
        intervalInput = ui.input("3").apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            gravity = Gravity.CENTER
            setText(s.joinIntervalSec.toString())
        }
        intervalRow.addView(intervalInput, ui.lp(ui.dp(70), Ui.WRAP))
        intervalRow.addView(ui.text(tr("초", "s"), 14f).apply { setPadding(ui.dp(6), 0, 0, 0) })
        cmdCard.addView(intervalRow, ui.lp())
        cmdCard.addView(ui.hint(tr("한 줄에 하나씩 적으면 접속·재접속할 때마다 위에서부터 차례로 보냅니다. " +
            "재접속하면 로비로 돌아가는 서버에서 잠수 서버로 다시 이동할 때 쓰세요. " +
            "접속 중에 서버가 로비로 옮겨도 알아채고 다시 보냅니다 (/ 로 시작하는 것만).\n" +
            "명령어가 가끔 무시되면 서버가 너무 빠른 입력을 막는 것이니 '명령어 사이 간격'을 늘려 주세요 (예: 5초).",
            "One command per line; they are sent in order from the top every time you join or reconnect. " +
            "Use this to move back to the AFK server on servers that send you to the lobby after reconnecting. " +
            "If the server moves you to the lobby while you're connected, the ones starting with / are sent again.\n" +
            "If commands are sometimes ignored, the server is blocking fast input, so increase 'Interval between commands' (e.g. 5 s).")))
        form.addView(cmdCard, ui.gap(10))

        // 메뉴 자동 클릭
        val ruleCard = ui.card()
        ruleCard.addView(ui.section(tr("메뉴 자동 클릭", "Auto-click menus")))
        rulesInput = ui.input(tr("예: 리소스팩 > 적용", "e.g. Resource pack > Apply"), singleLine = false).apply {
            minLines = 2
            maxLines = 8
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setText(s.autoClickRules.joinToString("\n"))
        }
        ruleCard.addView(rulesInput, ui.lp())
        ruleCard.addView(ui.hint(tr("서버가 상자 같은 메뉴 창을 띄우면 규칙대로 자동으로 누릅니다. 한 줄에 하나씩:\n" +
            "  메뉴 제목에 들어간 글자 > 누를 아이템 이름(또는 설명)에 들어간 글자\n" +
            "  예) 리소스팩 > 적용      제목 상관없이: * > 적용      칸 번호로: 리소스팩 > #13\n" +
            "채팅 화면의 메뉴 창에서 아이템을 길게 눌러도 규칙이 추가됩니다.",
            "When the server opens a chest-like menu, it is clicked automatically by these rules. One per line:\n" +
            "  text in the menu title > text in the item name (or lore) to click\n" +
            "  e.g. Resource pack > Apply      any title: * > Apply      by slot number: Resource pack > #13\n" +
            "You can also add a rule by long-pressing an item in a menu on the chat screen.")))
        form.addView(ruleCard, ui.gap(10))

        // 재접속
        val optCard = ui.card()
        optCard.addView(ui.section(tr("재접속", "Reconnect")))
        autoReconnect = ui.switch(tr("튕기면 자동으로 다시 접속", "Reconnect automatically when disconnected")).apply { isChecked = s.autoReconnect }
        reconnectOnKick = ui.switch(tr("서버가 내보내도 다시 접속 (차단·화이트리스트 제외)", "Reconnect even when kicked (except bans/whitelist)")).apply { isChecked = s.reconnectOnKick }
        optCard.addView(autoReconnect)
        optCard.addView(reconnectOnKick)
        resumeOnBoot = ui.switch(tr("폰을 다시 켜거나 앱이 업데이트되면 이어서 잠수", "Resume AFK after phone restart or app update")).apply { isChecked = s.resumeOnBoot }
        optCard.addView(resumeOnBoot)
        walkOnJoin = ui.switch(tr("들어가면 한두 걸음 걸었다가 돌아오기", "Take a step or two after joining, then return")).apply { isChecked = s.walkOnJoin }
        optCard.addView(walkOnJoin)
        optCard.addView(ui.hint(tr("한 번도 움직이지 않으면 채팅·명령어를 막는 서버가 있어서, 걷기를 켜 두면 접속할 때마다 약 1.5칸 걸었다가 제자리로 돌아옵니다. " +
            "직접 '끊기'를 누른 경우에는 다시 접속하지 않습니다. 폰 전원이 꺼져 있는 동안은 끊기지만, 위 옵션을 켜 두면 다시 켰을 때 이어서 접속합니다. " +
            "\"이미 프록시에 접속 중\"이라고 나오면 서버가 예전 접속을 정리할 때까지 기다렸다 다시 시도합니다.",
            "Some servers block chat and commands until you have moved, so with walking on you walk about 1.5 blocks and back every time you join. " +
            "If you press 'Disconnect' yourself, it won't reconnect. While the phone is off you'll be disconnected, but with the option above on it reconnects when the phone turns back on. " +
            "If you see \"already connected to this proxy\", it waits until the server clears the old connection and then tries again.")))
        form.addView(optCard, ui.gap(10))

        // 웹과 함께 쓰기 (설정 → 웹·게임 연결에서 이 폰을 연결했을 때만)
        if (CloudHub.linked) {
            val share = ui.switch(tr("웹과 함께 쓰기", "Share with the web")).apply { isChecked = original == null || s.cloudId != null }
            val cloud = ui.switch(tr("클라우드에서 잠수 (폰을 꺼도 유지)", "AFK in the cloud (stays on when the phone is off)")).apply { isChecked = s.cloud }
            // 클라우드는 웹의 목록에 있는 서버에만 들어갈 수 있다
            share.setOnCheckedChangeListener { _, on -> if (!on) cloud.isChecked = false }
            cloud.setOnCheckedChangeListener { _, on -> if (on) share.isChecked = true }
            shareSwitch = share
            cloudSwitch = cloud
            val cloudCard = ui.card()
            cloudCard.addView(ui.section(tr("웹 · 클라우드", "Web and cloud")))
            cloudCard.addView(share)
            cloudCard.addView(cloud)
            cloudCard.addView(ui.hint(tr(
                "함께 쓰면 이 서버의 이름·주소·계정·자동 명령어 같은 설정과 웨이포인트가 웹에 저장되어 웹과 게임에서도 보입니다. " +
                    "클라우드에서 잠수를 켜 두면 [시작]을 눌렀을 때 이 폰 대신 클라우드가 접속하고, 폰을 끄거나 앱을 지워도 직접 끊을 때까지 접속해 있습니다.",
                "Sharing saves this server's name, address, account, auto commands and other settings plus its waypoints on the web, so they also show up on the web and in the game. " +
                    "With cloud AFK on, [Start] connects from the cloud instead of this phone, and it stays connected until you disconnect it, even if you turn the phone off or remove the app.",
            )))
            form.addView(cloudCard, ui.gap(10))
        }

        // 리소스팩 그림 글자
        val packCard = ui.card()
        packCard.addView(ui.section(tr("리소스팩 그림 글자", "Resource pack glyphs")))
        packGlyphs = ui.switch(tr("리소스팩 그림 글자(칭호·아이콘) 표시", "Show resource pack glyphs (titles, icons)")).apply { isChecked = s.packGlyphs }
        packWifiOnly = ui.switch(tr("큰 리소스팩은 와이파이에서만 받기", "Download large resource packs on Wi-Fi only")).apply { isChecked = s.packWifiOnly }
        packCard.addView(packGlyphs)
        packCard.addView(packWifiOnly)
        packCard.addView(ui.hint(tr("서버 리소스팩에서 글꼴 그림만 골라 받습니다(보통 1MB 이하). 부분 다운로드가 안 되는 팩은 통째로 받아야 해서, 위 옵션을 켜 두면 와이파이에서만 받습니다.", "Only the font images are downloaded from the server resource pack (usually under 1 MB). Packs that don't support partial download must be downloaded whole, so with the option above on they are downloaded only on Wi-Fi.")))
        form.addView(packCard, ui.gap(10))

        if (original != null) {
            form.addView(ui.button(tr("이 서버 삭제", "Delete this server"), "danger") { confirmDelete() }, ui.gap(16))
        }
        scroll.addView(form)
        root.addView(scroll, ui.lp(Ui.MATCH, 0, 1f).apply { topMargin = ui.dp(8) })
        setupWindow(root, ui.p)
        setContentView(root)
        loadAccounts()
    }

    private fun spinner(items: List<String>) = Spinner(this).apply {
        adapter = ArrayAdapter(this@ServerEditActivity, android.R.layout.simple_spinner_dropdown_item, items)
        onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                (view as? TextView)?.setTextColor(ui.p.text)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    /** 고른 계정이 없을 때 쓸 것: 웹에서 고른 계정, 그것이 이 폰에 없으면 비워 둔다 (저절로 다른 계정으로 바꾸지 않는다). 이 폰에만 있는 서버면 첫 계정 */
    private fun firstAccount(): String? {
        val s = original
        if (s != null && CloudHub.webOnlyAccount(s) != null) return null
        return s?.let(CloudHub::webAccount) ?: accounts.list().firstOrNull()?.id
    }

    private fun loadAccounts() {
        val lines = ArrayList<Pair<String?, String>>()
        original?.let(CloudHub::webOnlyAccount)?.let { lines += null to tr("$it (웹에만 있는 계정)", "$it (only on the web)") }
        accounts.list().mapTo(lines) { it.id to it.label }
        if (lines.isEmpty()) lines += null to tr("계정 없음 - 아래 버튼으로 추가", "No account - add one with the button below")
        accountIds = lines.map { it.first }
        accountSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, lines.map { it.second })
        accountSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                (view as? TextView)?.setTextColor(ui.p.text)
                pendingAccountId = accountIds.getOrNull(position)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        val idx = accountIds.indexOf(pendingAccountId)
        if (idx >= 0) accountSpinner.setSelection(idx)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_ACCOUNTS) {
            data?.getStringExtra(AccountsActivity.EXTRA_SELECTED)?.let { pendingAccountId = it }
            if (accounts.get(pendingAccountId) == null) pendingAccountId = firstAccount()
            loadAccounts()
        }
    }

    private fun save() {
        val address = addressInput.text.toString().trim()
        if (address.isEmpty()) {
            toast(tr("서버 주소를 입력해 주세요", "Please enter the server address"))
            return
        }
        val pos = versionSpinner.selectedItemPosition
        val old = original ?: ServerEntry(
            packGlyphs = AppSettings.defaultPackGlyphs,
            packWifiOnly = AppSettings.defaultPackWifiOnly,
            resumeOnBoot = AppSettings.defaultResumeOnBoot,
        )
        // 웹과 함께 쓰는 서버는 이 화면을 연 뒤에 웹에서 바뀌었거나 지워졌을 수 있다
        val now = original?.let { store.server(it.id) }
        val share = shareSwitch?.isChecked.let { if (it == null || (now != null && it == (old.cloudId != null))) now?.cloudId != null else it }
        val typed = old.copy(
            name = nameInput.text.toString().trim(),
            address = address,
            fixedVersion = if (pos <= 0) null else versionNames[pos],
            accountId = pendingAccountId,
            joinCommands = commandsInput.text.toString().lines().map { it.trim() }.filter { it.isNotEmpty() }.take(10),
            joinDelaySec = delayInput.text.toString().toIntOrNull()?.coerceIn(0, 120) ?: 3,
            joinIntervalSec = intervalInput.text.toString().toIntOrNull()?.coerceIn(0, 120) ?: 3,
            autoClickRules = rulesInput.text.toString().lines().map { it.trim() }.filter { it.contains('>') }.take(ServerEntry.MAX_RULES),
            autoReconnect = autoReconnect.isChecked,
            reconnectOnKick = reconnectOnKick.isChecked,
            packGlyphs = packGlyphs.isChecked,
            resumeOnBoot = resumeOnBoot.isChecked,
            walkOnJoin = walkOnJoin.isChecked,
            packWifiOnly = packWifiOnly.isChecked,
            cloud = CloudHub.linked && share && (cloudSwitch?.isChecked ?: now?.cloud ?: false),
            cloudId = now?.cloudId,
            cloudAccount = now?.cloudAccount,
        )
        // 여기서 손대지 않은 칸은 그 사이 웹에서 바뀐 것을 따른다
        val entry = if (now == null) typed else typed.withShared(ListSync.rebase(old.cloudEntry(), typed.cloudEntry(), now.cloudEntry())).copy(
            accountId = if (typed.accountId == old.accountId) now.accountId else typed.accountId,
        )
        if (share || !CloudHub.shared(entry)) return finishSave(now, entry, share)
        AlertDialog.Builder(this)
            .setTitle(tr("이 폰에만 둘까요?", "Keep it only on this phone?"))
            .setMessage(tr(
                "'${entry.displayName}' 을(를) 웹의 목록에서 빼고 이 폰에만 둡니다. 웹의 채팅 기록과 웨이포인트도 지워지고, 클라우드에서 잠수 중이면 끊깁니다.",
                "'${entry.displayName}' will be removed from the web and stay only on this phone. Its chat logs and waypoints on the web are deleted too, and cloud AFK is disconnected if it is running.",
            ))
            .setPositiveButton(tr("이 폰에만 두기", "Keep on this phone")) { _, _ -> finishSave(now, entry, share) }
            .setNegativeButton(tr("취소", "Cancel"), null)
            .show()
    }

    private fun finishSave(before: ServerEntry?, entry: ServerEntry, share: Boolean) {
        store.saveServer(entry)
        when {
            !share -> CloudHub.unshare(entry.id)
            entry.cloudId == null -> CloudHub.share(entry.id)
            else -> CloudHub.entrySaved(before, entry)
        }
        if (SessionHub.isActive(entry.id)) toast(tr("저장했습니다. 바뀐 설정은 다음 접속부터 적용됩니다", "Saved. Changes apply from the next connection")) else toast(tr("저장했습니다", "Saved"))
        finish()
    }

    /** 체험 서버: 이름을 바꾸거나 지우는 것만 (주소·계정·자동 명령어는 정해져 있다) */
    private fun buildDemoEditor(s: ServerEntry) {
        val root = ui.vertical()
        val header = ui.horizontal()
        header.addView(ui.button("←", "ghost") { finish() }, ui.lp(ui.dp(48), ui.dp(44)))
        header.addView(ui.title(tr("체험 서버", "Demo server")), ui.lp(0, Ui.WRAP, 1f))
        header.addView(ui.button(tr("저장", "Save"), "primary") {
            // 다른 값은 그대로 두고 이름만 바꾼다
            store.saveServer(s.copy(name = nameInput.text.toString().trim()))
            toast(tr("저장했습니다", "Saved"))
            finish()
        }, ui.lp(Ui.WRAP, ui.dp(42)))
        root.addView(header)
        val card = ui.card()
        card.addView(ui.section(tr("서버", "Server")))
        card.addView(ui.label(tr("이름 (목록에 보이는 이름)", "Name (shown in the list)")))
        nameInput = ui.input(tr("체험 서버", "Demo server")).apply { setText(s.name) }
        card.addView(nameInput, ui.lp())
        card.addView(ui.hint(tr(
            "앱 안에서 도는 연습용 서버입니다. 로그인 없이 채팅·지도·인벤토리·접속자·서버 메뉴 화면을 써 볼 수 있습니다. " +
                "인터넷의 실제 서버가 아니며, 보이는 서버 이름과 닉네임은 모두 지어낸 것입니다.",
            "A practice server that runs inside the app. You can try the chat, map, inventory, players and server menu screens without signing in. " +
                "It isn't a real server on the internet, and every server name and nickname shown is made up.",
        )))
        root.addView(card, ui.lp().apply { topMargin = ui.dp(8) })
        root.addView(ui.button(tr("이 서버 삭제", "Delete this server"), "danger") { confirmDelete() }, ui.gap(16))
        setupWindow(root, ui.p)
        setContentView(root)
    }

    private fun confirmDelete() {
        val s = original?.let { store.server(it.id) } ?: return
        AlertDialog.Builder(this)
            .setTitle(tr("서버 삭제", "Delete server"))
            .setMessage(
                tr("'${s.displayName}' 을(를) 목록에서 지울까요?", "Remove '${s.displayName}' from the list?") +
                    if (CloudHub.shared(s)) tr("\n웹의 목록에서도 지워지고, 클라우드에서 잠수 중이면 끊깁니다.", "\nIt is removed from the web too, and cloud AFK is disconnected if it is running.") else "",
            )
            .setPositiveButton(tr("삭제", "Delete")) { _, _ ->
                if (SessionHub.isActive(s.id)) AfkService.stop(this, s.id)
                store.deleteServer(s.id)
                CloudHub.entryDeleted(s)
                ServerInfos.forget(this, s.id)
                finish()
            }
            .setNegativeButton(tr("취소", "Cancel"), null)
            .show()
    }

    companion object {
        const val EXTRA_ID = "server_id"
        private const val REQ_ACCOUNTS = 21
        private const val AUTO_LABEL = "자동 감지 (권장)"
    }
}
