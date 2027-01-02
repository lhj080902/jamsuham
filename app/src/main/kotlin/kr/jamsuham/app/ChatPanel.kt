package kr.jamsuham.app

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.ClickableSpan
import android.text.style.StyleSpan
import android.text.style.BackgroundColorSpan
import android.text.TextUtils
import android.text.TextPaint
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import kr.jamsuham.core.DeathInfo
import kr.jamsuham.core.Inventory
import kr.jamsuham.core.LogLine
import kr.jamsuham.core.Menu
import kr.jamsuham.core.PlayerList
import kr.jamsuham.core.SessionState
import kr.jamsuham.core.SessionStatus
import kr.jamsuham.core.Vitals
import kr.jamsuham.core.cloud.PhonesIn
import kr.jamsuham.core.text.ChatSearch
import kr.jamsuham.core.text.ReadingAnchor
import kr.jamsuham.core.text.SearchHits
import kr.jamsuham.core.window.ServerWindow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * 서버 하나의 채팅 화면: 상단 상태 줄(접속/끊기), 채팅 기록, 명령어 자동완성 칩, ▲▼ 이전 명령어, 입력창.
 * ChatActivity(폰)와 MainActivity 오른쪽 칸(태블릿)에서 같이 쓴다.
 */
class ChatPanel(
    private val activity: Activity,
    private val ui: Ui,
    val serverId: String,
    private val showBack: Boolean,
    private val onBack: () -> Unit,
    private val onEdit: () -> Unit,
) : LinearLayout(activity), SessionHub.Observer {

    private val store = Store(activity)
    private val p = ui.p
    private val main = Handler(Looper.getMainLooper())

    private val statusDot: View
    private val titleView: TextView
    private val detailView: TextView
    private val clockView: TextView
    private val menuBanner: LinearLayout
    private val menuBannerText: TextView
    private var menuDialog: android.app.Dialog? = null
    /** 떠 있는 메뉴 창이 버튼 목록이면 그 칸, 게임 화면 같은 그림이면 그 틀 */
    private var menuDialogBox: LinearLayout? = null
    private var menuFrame: WindowFrame? = null
    /** 그림 대신 목록인 까닭 ([planMenu]) */
    private var menuWhy: String? = null
    /** 그림을 다 그리면 띄우려고 기다리는 중 */
    private var menuSoon = false
    /** 이 메뉴 창의 그림과 마지막으로 그려 본 결과. 목록으로 보여 주는 동안에도 새 모습이 오면 그려 본다 — 그릴 수 있게 되면 그림으로 */
    private var windowView: WindowView? = null
    private var windowFail: String? = null
    /** 그림을 기다리는 창: 이때([until])까지는 받는 중이라고, 그 뒤에는 목록으로 */
    private class WindowWait(val id: Int, val until: Long, val why: String)
    private var windowWait: WindowWait? = null
    private var lastMenuWindow = -1
    /** 이때까지 새로 열린 메뉴는 자동 클릭 규칙이 있어도 바로 보여 준다 — [서버 메뉴] 버튼을 눌렀거나, 보고 있던 메뉴를 서버가 닫고 다시 열 때(다이얼로그의 목록 → 고른 창) */
    private var showNextMenuUntil = 0L
    /** 그때 이미 열려 있던 메뉴 ([menuKey] — 화면에서만 닫아 둔 창) */
    private var showNextWas: String? = null
    private val showHidden = Runnable { showNextWas = null; popUp() }
    private val actionButton: Button
    private val serverMenuButton: Button
    private val playerPanel: PlayerPanel
    private val mapPage: MapPanel
    private val invPanel: InventoryPanel
    private val statusPanel: StatusPanel
    private val deathBanner: LinearLayout
    private val deathBannerText: TextView
    /** 메뉴 알림을 눌러 들어왔으면 화면이 뜨자마자 메뉴 창을 연다 */
    var openMenuOnAttach = false
    private var backDialog: android.app.AlertDialog? = null
    private val chatPage: LinearLayout
    private val pages: FrameLayout
    private var tabs: List<Button> = emptyList()
    private var page = 0
    private val list: ListView
    private val chipScroll: HorizontalScrollView
    private val chipRow: LinearLayout
    private val input: EditText
    private val adapter = LineAdapter()
    /** 위로 올려 읽는 중일 때 맨 위에 보이는 줄의 번호와 그 위치(목록 위에서 몇 픽셀) */
    private class Spot(val first: Int, val top: Int)
    /** 마지막으로 정한 자리 — 다음에 그리기 전까지는 ListView 의 firstVisiblePosition 이 옛 값이라, 그 사이에 줄이 더 와도 이 자리에서 다시 계산한다 */
    private var pendingSpot: Spot? = null
    /** pendingSpot 이 이것이면 맨 아래(최신)로 가는 중 */
    private val BOTTOM = Spot(-1, 0)
    /** 좌우로 밀어 페이지 넘기기 (링크 위에서 밀어도 넘어가도록 링크 터치 처리에서도 같이 씀) */
    private lateinit var swipe: GestureDetector

    private var historyIndex = -1 // -1 = 입력 중인 새 글
    private var draft = ""
    private var suggestSeq = 0
    private val suggestTask = Runnable { requestSuggestions() }

    // --- 채팅 검색 (v2.7.0, 설계 docs/superpowers/specs/2026-12-04-chat-search-design.md)
    private val hits = SearchHits<LogLine> { it.text.plain }
    private val searchTask = Runnable { runSearch() }
    /** 빠른 스크롤 막대는 손으로 스크롤하는 동안과 그 뒤 1.5초(막대가 보이는 동안)만 켠다 — 늘 켜 두면 막대가 안 보일 때도 목록 오른쪽 끝(48dp)이
     *  막대 자리로 잡혀서, 그쪽에서 시작한 스크롤·탭 넘기기가 목록을 엉뚱한 곳으로 뛰게 하고 그 자리의 링크·길게 누르기도 안 된다 (FastScroller 는 보이는지 보지 않는다) */
    private val fastScrollOff = Runnable { list.isFastScrollEnabled = false }
    /** 안드로이드 13+ 새 뒤로 가기 방식의 콜백 — 검색 줄이 열려 있는 동안만 건다 ([syncSearchBack]) */
    private var searchBack: Any? = null
    private val searchBar: LinearLayout
    private val searchInput: EditText
    private val searchCount: TextView
    private val searchOlder: Button
    private val searchNewer: Button
    /** 찾은 글자의 배경 (강조색 약 45%) / 지금 보는 찾은 줄의 배경 (약 15%) */
    private val hitColor = (p.accent and 0x00FFFFFF) or 0x73000000
    private val currentHitColor = (p.accent and 0x00FFFFFF) or 0x26000000

    private val ticker = object : Runnable {
        override fun run() {
            render(SessionHub.status(serverId))
            // 상태 탭을 보고 있으면 데이터 사용량·접속 시간도 1초마다 갱신
            if (page == 4) refreshStatus(SessionHub.vitals(serverId))
            main.postDelayed(this, 1000)
        }
    }

    init {
        orientation = VERTICAL

        // --- 상단 상태 줄
        val top = ui.card().apply { setPadding(ui.dp(12) + ui.cardPad, ui.dp(10) + ui.cardPad, ui.dp(12) + ui.cardPad, ui.dp(10) + ui.cardPad) }
        val row = ui.horizontal()
        if (showBack) row.addView(ui.button("←", "ghost") { requestBack() }, ui.lp(ui.dp(44), ui.dp(40)))
        statusDot = ui.dot(p.muted)
        row.addView(statusDot, ui.lp(ui.dp(10), ui.dp(10)).apply { rightMargin = ui.dp(8); leftMargin = ui.dp(4) })
        val titles = ui.vertical()
        titleView = ui.marquee(ui.text("", 17f, bold = true))
        clockView = ui.text("", 12f, p.muted).apply { setSingleLine(true); visibility = GONE }
        // 상태·시간·재접속 횟수·버전을 한 줄에: 흐르지 않고 넘치면 끝을 "…" 로 줄인다 (따로 흐르며 엇갈리지 않게)
        detailView = ui.text("", 12f, p.muted).apply {
            setSingleLine(true)
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        titles.addView(titleView)
        val detailRow = ui.horizontal()
        detailRow.addView(clockView, ui.lp(Ui.WRAP, Ui.WRAP))
        detailRow.addView(detailView, ui.lp(0, Ui.WRAP, 1f))
        titles.addView(detailRow)
        row.addView(titles, ui.lp(0, Ui.WRAP, 1f))
        // 서버 메뉴 (v2.8.3): 게임의 빠른 동작 키·ESC 화면 버튼으로 여는 1.21.6+ 다이얼로그. 서버가 보냈을 때만 보인다 (접속 중에는 [접속] 버튼이 숨어 자리가 남음)
        serverMenuButton = ui.button("☰", "ghost") { openServerMenu() }.apply {
            contentDescription = tr("서버 메뉴", "Server menu")
            tooltipText = contentDescription
            visibility = GONE
        }
        row.addView(serverMenuButton, ui.lp(ui.dp(44), ui.dp(40)))
        row.addView(ui.button("🔍", "ghost") { openSearch() }, ui.lp(ui.dp(44), ui.dp(40)))
        row.addView(ui.button("💾", "ghost") { (activity as? BaseActivity)?.exportChatLog(serverId) }, ui.lp(ui.dp(44), ui.dp(40)))
        row.addView(ui.button("⚙", "ghost") { onEdit() }, ui.lp(ui.dp(44), ui.dp(40)))
        // 접속 중에는 버튼을 숨겨 제목·상태 글씨 자리를 넓힌다 (끊기는 ← 버튼에서)
        actionButton = ui.button(tr("접속", "Connect"), "primary") { toggle() }
        row.addView(actionButton, ui.lp(Ui.WRAP, ui.dp(40)).apply { leftMargin = ui.dp(4) })
        top.addView(row)
        addView(top, ui.lp())

        // --- 사망 알림 줄: 언제·누구에 의해·무엇으로 죽었는지 (✕ 로 닫기)
        deathBanner = ui.horizontal().apply {
            background = ui.rounded(if (p.dark) 0xFF3A1E22.toInt() else 0xFFFFE3E3.toInt(), 14)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(12), ui.dp(8), ui.dp(6), ui.dp(8))
            visibility = GONE
            setOnClickListener { showPage(4) }
        }
        deathBannerText = ui.text("", 13f, p.text).apply { maxLines = 3 }
        deathBanner.addView(deathBannerText, ui.lp(0, Ui.WRAP, 1f))
        deathBanner.addView(ui.button("✕", "ghost") { SessionHub.clearDeath(serverId) }, ui.lp(ui.dp(40), ui.dp(36)))
        addView(deathBanner, ui.lp().apply { topMargin = ui.dp(8) })

        // --- 페이지 탭: 채팅 / 지도 / 인벤 / 접속자 (좌우로 밀어서 넘김)
        val tabBar = ui.horizontal()
        tabs = listOf(tr("채팅", "Chat"), tr("지도", "Map"), tr("인벤", "Inv"), tr("접속자", "Players"), tr("상태", "Status")).mapIndexed { i, label ->
            ui.button(label, "plain") { showPage(i) }.also { b ->
                ui.fit(b)
                b.setPadding(ui.dp(4), 0, ui.dp(4), 0)
                tabBar.addView(b, ui.lp(0, ui.dp(40), 1f).apply { if (i > 0) leftMargin = ui.dp(4) })
            }
        }
        addView(tabBar, ui.lp().apply { topMargin = ui.dp(8) })

        val logCard = ui.card().apply { setPadding(ui.dp(12) + ui.cardPad, ui.dp(8) + ui.cardPad, ui.dp(12) + ui.cardPad, ui.dp(8) + ui.cardPad) }
        list = object : ListView(activity) {
            override fun layoutChildren() {
                // 정해 둔 자리를 그리기 바로 전에 다시 건넨다 — 그 사이에 목록 크기가 바뀌거나(검색 줄을 닫음·키보드) 다른 곳에서 notifyDataSetChanged 를 부르면
                // ListView 가 동기화 자리를 화면의 옛 값으로 덮어써서(rememberSyncState) 검색을 닫아도 맨 아래로 가지 않고 새 줄도 따라가지 않았다
                pendingSpot?.let { applySpot(it) }
                super.layoutChildren()
                // 그리고 나면 ListView 가 정한 자리가 화면에 있으므로 그 뒤로는 화면의 값을 쓴다
                pendingSpot = null
            }
        }.apply {
            adapter = this@ChatPanel.adapter
            // 줄을 길게 누르면: 채팅 줄은 신고·숨기기·차단 메뉴, 그 밖의 줄은 그림 글자 구성(칭호·배경 띠 문제 진단용, 복사해서 보낼 수 있음)
            setOnItemLongClickListener { _, _, position, _ ->
                val line = this@ChatPanel.adapter.getItem(position) as? LogLine ?: return@setOnItemLongClickListener false
                if (line.kind == LogLine.Kind.CHAT) showLineMenu(line) else showGlyphInfo(line)
                true
            }
            divider = null
            isStackFromBottom = true
            transcriptMode = ListView.TRANSCRIPT_MODE_NORMAL
            setBackgroundColor(Color.TRANSPARENT)
            cacheColorHint = Color.TRANSPARENT
            // 1만 줄은 손가락으로 끝까지 내리기 힘들어서 오른쪽에 끌어 내리는 막대 — 손으로 스크롤하기 시작하면 켜고 멈춘 뒤 1.5초에 끈다 (fastScrollOff)
            setOnScrollListener(object : android.widget.AbsListView.OnScrollListener {
                override fun onScrollStateChanged(view: android.widget.AbsListView, scrollState: Int) {
                    main.removeCallbacks(fastScrollOff)
                    if (scrollState == android.widget.AbsListView.OnScrollListener.SCROLL_STATE_IDLE) main.postDelayed(fastScrollOff, 1500)
                    else view.isFastScrollEnabled = true
                }
                override fun onScroll(view: android.widget.AbsListView, firstVisibleItem: Int, visibleItemCount: Int, totalItemCount: Int) {}
            })
        }
        logCard.addView(list, ui.lp(Ui.MATCH, Ui.MATCH))
        chatPage = ui.vertical()
        // 서버가 메뉴 창을 띄우면 채팅 위에 알림 줄
        menuBanner = ui.card().apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8))
            visibility = GONE
        }
        menuBannerText = ui.marquee(ui.text("", 14f, bold = true))
        menuBanner.addView(menuBannerText, ui.lp(0, Ui.WRAP, 1f))
        menuBanner.addView(ui.button(tr("메뉴 보기", "View menu"), "primary") { showMenuDialog() }, ui.lp(Ui.WRAP, ui.dp(38)).apply { leftMargin = ui.dp(8) })
        chatPage.addView(menuBanner, ui.lp().apply { bottomMargin = ui.dp(6) })
        // 채팅 검색 줄 (🔍 를 누르면 열림): [검색 칸] [개수] [▲ 더 예전] [▼ 더 최근] [✕]
        searchBar = ui.horizontal().apply {
            gravity = Gravity.CENTER_VERTICAL
            visibility = GONE
        }
        searchInput = ui.input(tr("채팅에서 찾기", "Search chat")).apply {
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            // 글자를 칠 때마다 바로 찾으므로 키보드의 검색(엔터)은 키보드만 내린다 (결과가 가려지지 않게)
            setOnEditorActionListener { _, actionId, event ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH || (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)) {
                    hideKeyboard(); true
                } else false
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    main.removeCallbacks(searchTask)
                    if (searchBar.visibility == VISIBLE) main.postDelayed(searchTask, 200)
                }
            })
        }
        searchBar.addView(searchInput, ui.lp(0, Ui.WRAP, 1f))
        searchCount = ui.text("", 13f, p.muted).apply {
            setSingleLine(true)
            setPadding(ui.dp(8), 0, ui.dp(4), 0)
        }
        searchBar.addView(searchCount, ui.lp(Ui.WRAP, Ui.WRAP))
        searchOlder = ui.button("▲", "plain") { moveSearch(older = true) }
        searchBar.addView(searchOlder, ui.lp(ui.dp(42), ui.dp(46)).apply { leftMargin = ui.dp(4) })
        searchNewer = ui.button("▼", "plain") { moveSearch(older = false) }
        searchBar.addView(searchNewer, ui.lp(ui.dp(42), ui.dp(46)).apply { leftMargin = ui.dp(4) })
        searchBar.addView(ui.button("✕", "ghost") { closeSearch() }, ui.lp(ui.dp(42), ui.dp(46)).apply { leftMargin = ui.dp(2) })
        chatPage.addView(searchBar, ui.lp().apply { bottomMargin = ui.dp(6) })
        chatPage.addView(logCard, ui.lp(Ui.MATCH, 0, 1f))
        mapPage = MapPanel(activity, ui, serverId, ::expectMenu)
        playerPanel = PlayerPanel(activity, ui)
        playerPanel.selfName = selfName()
        playerPanel.onBlock = { player -> confirmBlock(player.name, player.uuid) }
        playerPanel.onUnblock = { player ->
            BlockList.remove(player.name)
            playerPanel.show(SessionHub.players(serverId))
        }
        playerPanel.onReport = { player ->
            Reports.show(activity, ui, serverId, player.name, player.uuid, null) { playerPanel.show(SessionHub.players(serverId)) }
        }
        invPanel = InventoryPanel(activity, ui, serverId)
        statusPanel = StatusPanel(activity, ui)
        pages = FrameLayout(activity)
        listOf<View>(chatPage, mapPage, invPanel, playerPanel, statusPanel).forEachIndexed { i, v ->
            v.visibility = if (i == 0) VISIBLE else GONE
            pages.addView(v, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        }
        addView(pages, ui.lp(Ui.MATCH, 0, 1f).apply { topMargin = ui.dp(8) })

        swipe = GestureDetector(activity, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (abs(vx) < ui.dp(400) || abs(vx) < abs(vy) * 1.5f) return false
                // 끝에서 더 넘기면 처음으로, 처음에서 거꾸로 넘기면 끝으로 (한 바퀴 돎)
                val step = if (vx < 0) 1 else -1
                showPage(page + step, step)
                return true
            }
        })
        list.setOnTouchListener { _, ev -> swipe.onTouchEvent(ev); false }
        playerPanel.listView.setOnTouchListener { _, ev -> swipe.onTouchEvent(ev); false }
        invPanel.scrollView.setOnTouchListener { _, ev -> swipe.onTouchEvent(ev); false }
        statusPanel.scrollView.setOnTouchListener { _, ev -> swipe.onTouchEvent(ev); false }
        mapPage.mapView.setOnTouchListener { _, ev -> swipe.onTouchEvent(ev); mapPage.mapView.touch(ev); true }
        styleTabs()

        // --- 자동완성 칩
        chipRow = ui.horizontal()
        chipScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRow)
            visibility = GONE
        }
        chatPage.addView(chipScroll, ui.lp().apply { topMargin = ui.dp(6) })

        // --- 입력 줄: ▲ ▼ [입력] [전송]
        val inputRow = ui.horizontal()
        inputRow.addView(ui.button("▲", "plain") { historyMove(+1) }, ui.lp(ui.dp(42), ui.dp(46)))
        inputRow.addView(ui.button("▼", "plain") { historyMove(-1) }, ui.lp(ui.dp(42), ui.dp(46)).apply { leftMargin = ui.dp(4) })
        input = ui.input(tr("채팅 또는 /명령어", "Chat or /command")).apply {
            imeOptions = EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, actionId, event ->
                if (actionId == EditorInfo.IME_ACTION_SEND || (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)) {
                    send(); true
                } else false
            }
            // 블루투스 키보드: 방향키 위/아래 = 이전 명령어, Tab = 첫 번째 후보
            setOnKeyListener { _, keyCode, event ->
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> { historyMove(+1); true }
                    KeyEvent.KEYCODE_DPAD_DOWN -> { historyMove(-1); true }
                    KeyEvent.KEYCODE_TAB -> { (chipRow.getChildAt(0) as? TextView)?.performClick(); true }
                    else -> false
                }
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    main.removeCallbacks(suggestTask)
                    val t = s?.toString() ?: ""
                    if (t.startsWith("/")) main.postDelayed(suggestTask, 250) else hideChips()
                }
            })
        }
        inputRow.addView(input, ui.lp(0, Ui.WRAP, 1f).apply { leftMargin = ui.dp(6) })
        inputRow.addView(ui.button(tr("전송", "Send"), "primary") { send() }, ui.lp(Ui.WRAP, ui.dp(46)).apply { leftMargin = ui.dp(6) })
        chatPage.addView(inputRow, ui.lp().apply { topMargin = ui.dp(6) })
    }

    /**
     * [target] 페이지로 넘긴다. 범위를 넘으면 반대쪽 끝으로 돈다 (상태 → 채팅, 채팅 → 상태).
     * [swipeDir] 밀어서 넘긴 방향(+1 = 다음, -1 = 이전). 한 바퀴 돌 때도 민 방향대로 화면이 움직이게 쓴다.
     */
    private fun showPage(target: Int, swipeDir: Int = 0) {
        val views = listOf<View>(chatPage, mapPage, invPanel, playerPanel, statusPanel)
        val next = ((target % views.size) + views.size) % views.size
        if (next == page) return
        // 채팅 입력 중에 다른 페이지로 넘기면 키보드를 닫는다 (키보드가 열린 채로 지도·인벤이 가려지지 않게)
        if (page == 0) hideKeyboard()
        val from = views[page]
        val to = views[next]
        val dir = if (swipeDir != 0) swipeDir else if (next > page) 1 else -1
        val w = pages.width.toFloat().takeIf { it > 0 } ?: ui.dp(360).toFloat()
        if (page == 1) mapPage.stopMoving()
        page = next
        to.translationX = dir * w
        to.visibility = VISIBLE
        to.animate().translationX(0f).setDuration(200).start()
        from.animate().translationX(-dir * w).setDuration(200).withEndAction {
            if (views[page] !== from) from.visibility = GONE
            from.translationX = 0f
        }.start()
        if (next == 2) invPanel.show(SessionHub.inventory(serverId))
        if (next == 3) playerPanel.show(SessionHub.players(serverId))
        if (next == 4) refreshStatus(SessionHub.vitals(serverId))
        styleTabs()
    }

    private fun hideKeyboard() {
        val imm = activity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
        imm.hideSoftInputFromWindow(input.windowToken, 0)
        input.clearFocus()
        hideChips()
    }

    private fun styleTabs() {
        tabs.forEachIndexed { i, b -> ui.style(b, if (i == page) "primary" else "plain") }
    }

    /** 화면에 보이는 동안만 1초 갱신과 세션 알림을 받는다 (홈으로 나가 밤새 잠수할 때 배터리 절약) */
    private var live = false

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (windowVisibility == VISIBLE) resume()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (!isAttachedToWindow) return
        if (visibility == VISIBLE) resume() else pause()
    }

    private fun resume() {
        if (live) return
        live = true
        syncSearchBack()
        SessionHub.addObserver(this)
        SessionHub.watching(serverId, true)
        WhisperNotifier.clear(activity, serverId)
        playerPanel.glyphs = SessionHub.glyphs(serverId)
        adapter.reload()
        onPlayers(serverId, SessionHub.players(serverId))
        lastMenuWindow = SessionHub.menu(serverId)?.windowId ?: -1
        onMenu(serverId, SessionHub.menu(serverId))
        onInventory(serverId, SessionHub.inventory(serverId))
        showDeathBanner(SessionHub.lastDeath(serverId))
        if (page == 4) refreshStatus(SessionHub.vitals(serverId))
        render(SessionHub.status(serverId))
        if (openMenuOnAttach) {
            openMenuOnAttach = false
            main.post { if (SessionHub.menu(serverId) != null && menuDialog?.isShowing != true) showMenuDialog() }
        }
        main.removeCallbacks(ticker)
        main.post(ticker)
    }

    private fun pause() {
        if (!live) return
        live = false
        SessionHub.removeObserver(this)
        SessionHub.watching(serverId, false)
        main.removeCallbacks(ticker)
        main.removeCallbacks(suggestTask)
        main.removeCallbacks(searchTask)
        menuSoon = false
        syncSearchBack()
    }

    override fun onDetachedFromWindow() {
        pause()
        // 화면이 닫히거나 다른 서버의 채팅으로 바뀌면 메뉴 창도 닫는다 (태블릿을 돌릴 때는 뗐다가 곧바로 다시 붙이므로 조금 뒤에 본다)
        if (activity.isDestroyed) endMenuDialog() else main.post { if (!isAttachedToWindow && !activity.isDestroyed) endMenuDialog() }
        super.onDetachedFromWindow()
    }

    override fun onStatus(serverId: String, status: SessionStatus) {
        if (serverId == this.serverId) render(status)
    }

    override fun onLine(serverId: String, line: LogLine) {
        if (serverId == this.serverId) adapter.add(line)
    }

    override fun onLinesReset(serverId: String) {
        if (serverId == this.serverId) adapter.reload()
    }

    /** 이 서버에서 내 닉네임 (체험 서버는 지어낸 이름) */
    private fun selfName(): String? {
        val server = store.server(serverId) ?: return null
        return if (server.demo) kr.jamsuham.core.demo.DemoServer.NAME else AccountStore(activity).get(server.accountId)?.name
    }

    /** 채팅 줄을 길게 눌렀을 때: 신고 / 숨기기 / 쓴 사람 차단 / 그림 글자 정보 */
    private fun showLineMenu(line: LogLine) {
        val items = arrayOf(
            tr("이 채팅 신고", "Report this message"),
            tr("이 채팅 숨기기", "Hide this message"),
            tr("쓴 사람 차단", "Block the sender"),
            tr("그림 글자 정보", "Glyph info"),
        )
        android.app.AlertDialog.Builder(activity)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> {
                        val sender = senders(line).singleOrNull()
                        Reports.show(activity, ui, serverId, sender?.name, sender?.uuid, line.text.plain) { playerPanel.show(SessionHub.players(serverId)) }
                    }
                    1 -> SessionHub.hideLine(serverId, line)
                    2 -> blockSender(line)
                    3 -> showGlyphInfo(line)
                }
            }
            .show()
    }

    /** 이 줄을 쓴 것으로 보이는 접속자 (나는 뺀다). 글자로 짐작하므로 없거나 여럿일 수 있다 */
    private fun senders(line: LogLine): List<kr.jamsuham.core.PlayerInfo> {
        val players = SessionHub.players(serverId).players
        val me = selfName()
        val names = kr.jamsuham.core.text.ChatAuthor.namesIn(line.text.plain, players.map { it.name })
            .filter { !it.equals(me, ignoreCase = true) }
        return names.mapNotNull { n -> players.firstOrNull { it.name == n } }.distinctBy { it.name }
    }

    private fun blockSender(line: LogLine) {
        val found = senders(line)
        when {
            found.size == 1 -> confirmBlock(found[0].name, found[0].uuid)
            found.size > 1 -> android.app.AlertDialog.Builder(activity)
                .setTitle(tr("누구를 차단할까요?", "Who do you want to block?"))
                .setItems(found.map { it.name }.toTypedArray()) { _, i -> confirmBlock(found[i].name, found[i].uuid) }
                .setNegativeButton(tr("취소", "Cancel"), null)
                .show()
            else -> {
                // 줄에서 접속자 이름을 찾지 못했다: 닉네임을 직접 적는다
                val nameInput = ui.input(tr("차단할 닉네임", "Nickname to block"))
                val box = ui.vertical().apply {
                    setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0)
                    addView(ui.hint(tr("이 줄에서 쓴 사람을 찾지 못했습니다. 차단할 닉네임을 적어 주세요.", "Couldn't tell who wrote this line. Enter the nickname to block.")))
                    addView(nameInput, ui.gap(6))
                }
                android.app.AlertDialog.Builder(activity)
                    .setTitle(tr("쓴 사람 차단", "Block the sender"))
                    .setView(box)
                    .setPositiveButton(tr("차단", "Block")) { _, _ ->
                        val typed = nameInput.text.toString().trim()
                        if (typed.isNotEmpty()) {
                            BlockList.add(typed, null)
                            playerPanel.show(SessionHub.players(serverId))
                        }
                    }
                    .setNegativeButton(tr("취소", "Cancel"), null)
                    .show()
            }
        }
    }

    /** 차단: 물어본 뒤 그 사람의 채팅을 숨긴다 (이미 화면에 있던 줄도) */
    private fun confirmBlock(name: String, uuid: java.util.UUID?) {
        android.app.AlertDialog.Builder(activity)
            .setTitle(tr("차단", "Block"))
            .setMessage(tr("'${name}' 님의 채팅을 숨길까요? 설정 → 차단한 사용자에서 풀 수 있습니다.", "Hide chat from '${name}'? You can undo this in Settings → Blocked users."))
            .setPositiveButton(tr("차단", "Block")) { _, _ ->
                BlockList.add(name, uuid)
                playerPanel.show(SessionHub.players(serverId))
            }
            .setNegativeButton(tr("취소", "Cancel"), null)
            .show()
    }

    /** 링크 열기 (채팅의 링크·서버 창의 주소 버튼) — 서버가 보낸 링크라 어디로 가는지 먼저 보여 준다 */
    private fun confirmOpenUrl(raw: String, hover: String?) {
        val url = raw.trim()
        val uri = android.net.Uri.parse(url)
        if (uri.scheme?.lowercase() !in setOf("http", "https")) {
            Toast.makeText(activity, tr("열 수 없는 주소입니다", "This address cannot be opened"), Toast.LENGTH_SHORT).show()
            return
        }
        android.app.AlertDialog.Builder(activity)
            .setTitle(tr("링크 열기", "Open link"))
            .setMessage(url + (hover?.let { "\n\n$it" } ?: ""))
            .setPositiveButton(tr("열기", "Open")) { _, _ ->
                try {
                    activity.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri))
                } catch (_: Throwable) {
                    Toast.makeText(activity, tr("링크를 열 앱이 없습니다", "No app can open this link"), Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton(tr("복사", "Copy")) { _, _ -> copyText(url) }
            .setNegativeButton(tr("취소", "Cancel"), null)
            .show()
    }

    override fun onDialogAction(serverId: String, action: String, value: String) {
        if (serverId != this.serverId || !isShown) return
        when (action) {
            "open_url" -> confirmOpenUrl(value, null)
            "copy_to_clipboard" -> android.app.AlertDialog.Builder(activity)
                .setTitle(tr("복사", "Copy"))
                .setMessage(value)
                .setPositiveButton(tr("복사", "Copy")) { _, _ -> copyText(value) }
                .setNegativeButton(tr("취소", "Cancel"), null)
                .show()
        }
    }

    override fun onMenu(serverId: String, menu: Menu?) {
        if (serverId != this.serverId) return
        if (menu == null) {
            menuBanner.visibility = GONE
            if (menuSoon || menuDialog?.isShowing == true) {
                showNextMenuUntil = System.currentTimeMillis() + 1500
                showNextWas = null
            }
            endMenuDialog()
            lastMenuWindow = -1
            return
        }
        menuBannerText.setTextIfChanged(tr("서버 메뉴: ", "Server menu: ") + menu.title.plain.ifBlank { tr("(제목 없음)", "(untitled)") })
        menuBanner.visibility = VISIBLE
        if (menuDialog?.isShowing == true) {
            refreshMenuDialog()
            fillMenu(menu)
        } else if (menu.windowId != lastMenuWindow && isShown &&
            (store.server(serverId)?.autoClickRules.isNullOrEmpty() || System.currentTimeMillis() < showNextMenuUntil)
        ) {
            // 자동 클릭 규칙이 없으면 새 메뉴가 열릴 때 바로 보여 준다
            showNextMenuUntil = 0L
            showMenuDialog()
        } else popUp()
        lastMenuWindow = menu.windowId
    }

    override fun onWindow(serverId: String, window: ServerWindow?) {
        if (serverId != this.serverId) return
        if (menuDialog == null) return popUp()
        // 창이 닫혔다는 소식은 메뉴가 닫혔다는 소식보다 먼저 온다 → 닫히는 사이에 버튼 목록이 번쩍하지 않게 잠깐 두고 본다
        if (window != null) refreshMenuDialog() else main.postDelayed({ refreshMenuDialog() }, 300)
    }

    /**
     * 메뉴를 무엇으로 보여 줄까: null = 게임 화면 같은 그림(받는 중이기도 하다), 그 밖 = 버튼 목록 ("" 상자 메뉴나 본문 없이 단추만 있는 창, "wanted" 사람이 고름, 나머지는 까닭 — [windowWhy]).
     * 그릴 수 있으면 그리기도 시킨다 (결과는 [onPainted]). 웹 window.js 의 planWindow 와 같은 규칙
     */
    private fun planMenu(): String? {
        val w = SessionHub.window(serverId)?.takeIf { it.why != "empty" } ?: return ""
        w.why?.let { return it }
        if (AppSettings.windowList) return "wanted"
        val packs = SessionHub.packStates(serverId)
        if (packs.any { it.skipped }) return "off"
        val view = windowView ?: WindowView(ui, ::onPainted, ::pressWindow).also { windowView = it }
        val failed = packs.any { it.error != null }
        if (failed || packs.none { it.glyphs == null || it.deferred }) {
            if (!failed) view.show(w, SessionHub.glyphs(serverId) ?: kr.jamsuham.core.pack.PackFonts.FontSet.EMPTY)
            val why = if (failed) "image" else windowFail
            // 못 받아서 목록인 창은 다시 받아 보는 동안에도 목록 그대로
            windowWait = if (why == "image") WindowWait(w.id, 0L, why) else null
            return why
        }
        view.show(w, null)
        val now = android.os.SystemClock.elapsedRealtime()
        val wait = windowWait?.takeIf { it.id == w.id } ?: WindowWait(w.id, now + 5000, "slow").also {
            windowWait = it
            main.postDelayed({ refreshMenuDialog() }, 5050)
        }
        return if (now < wait.until) null else wait.why
    }

    private fun onPainted(why: String?) {
        windowFail = why
        if (menuSoon) showMenuDialog() else refreshMenuDialog()
    }

    private fun pressWindow(window: ServerWindow, press: Int) = SessionHub.pressWindow(serverId, window, press) { result ->
        val news = when (result) {
            "changed" -> tr("그사이 창이 바뀌어 누르지 않았습니다. 다시 눌러 주세요", "The window changed, so nothing was pressed. Please press again")
            "closed" -> tr("이미 닫힌 창이라 누르지 않았습니다", "That window is already closed, so nothing was pressed")
            "no_answer" -> tr("눌렀지만 답이 없습니다. 잠시 뒤 다시 해 주세요", "No reply to the press. Please try again shortly")
            else -> null
        }
        if (news != null) Toast.makeText(activity, news, Toast.LENGTH_SHORT).show()
    }

    /** 창 소식·그림이 왔다: 보여 주는 방법이 바뀌었으면 창을 바꿔 띄우고, 그림이면 제목과 단추를 맞춘다 */
    private fun refreshMenuDialog() {
        if (!live || menuDialog?.isShowing != true || SessionHub.menu(serverId) == null) return
        if (planMenu() != menuWhy) showMenuDialog() else showWindowFrame()
    }

    private fun showWindowFrame() {
        val title = SessionHub.menu(serverId)?.title ?: return
        menuFrame?.show(if (title.plain.isBlank()) tr("서버 메뉴", "Server menu") else spans(title), SessionHub.window(serverId) ?: return)
    }

    private fun wantWindowList(on: Boolean) {
        AppSettings.setWindowList(on)
        showMenuDialog()
    }

    /** 서버가 띄운 메뉴 창을 보여 준다. 서버 창(다이얼로그)이면 게임 화면처럼 그리고, 그릴 수 없으면 버튼 목록으로 */
    private fun showMenuDialog() {
        val menu = SessionHub.menu(serverId) ?: return
        val why = planMenu()
        // 곧 다 그린다: 빈 창이 번쩍하지 않게 그때([onPainted]) 띄운다. 오래 걸리면 기다리지 않고
        if (why == null && menuDialog == null && !menuSoon && windowView?.ready != true) {
            menuSoon = true
            main.postDelayed({ if (menuSoon) showMenuDialog() }, 300)
            return
        }
        menuSoon = false
        menuWhy = why
        val old = menuDialog
        menuFrame = null
        menuDialogBox = null
        (windowView?.parent as? ViewGroup)?.removeView(windowView)
        val d = if (why == null) {
            WindowFrame(ui, windowView!!, ::spans, ::pressWindow, list = { wantWindowList(true) }, close = { SessionHub.closeMenu(serverId) }).also { menuFrame = it }
        } else {
            val box = ui.vertical().apply { setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(4)) }
            menuDialogBox = box
            android.app.AlertDialog.Builder(activity)
                .setTitle(menu.title.plain.ifBlank { tr("서버 메뉴", "Server menu") })
                .setView(android.widget.ScrollView(activity).apply { addView(box) })
                .setPositiveButton(tr("숨기기", "Hide"), null)
                .setNegativeButton(tr("메뉴 닫기", "Close menu")) { _, _ -> SessionHub.closeMenu(serverId) }
                .apply { if (why == "wanted") setNeutralButton(tr("그림으로", "Picture")) { _, _ -> wantWindowList(false) } }
                .create()
        }
        menuDialog = d
        d.setOnDismissListener { if (menuDialog === d) endMenuDialog() }
        showWindowFrame()
        fillMenu(menu)
        d.show()
        old?.dismiss()
    }

    private fun endMenuDialog() {
        val d = menuDialog
        menuDialog = null
        menuFrame = null
        menuDialogBox = null
        menuSoon = false
        windowView?.close()
        windowView = null
        windowFail = null
        windowWait = null
        d?.dismiss()
    }

    private fun fillMenu(menu: Menu) {
        val box = menuDialogBox ?: return
        box.removeAllViews()
        menuWhy?.takeIf { it != "" && it != "wanted" }?.let { box.addView(ui.hint(windowWhy(it))) }
        if (menu.dialog) {
            box.addView(ui.hint(tr("서버 창입니다. 버튼을 누르면 바로 누릅니다. 길게 누르면 설명을 봅니다.", "Server window. Tap a button to press it; long-press to see details.")))
        } else {
            box.addView(ui.hint(tr("누르면 설명이 보이고, 그 창의 '클릭'을 눌러야 실제로 누릅니다 (구매 등). 길게 누르면 자동 클릭 규칙에 추가합니다.", "Tap to see details; the item is only clicked when you press 'Click' in that window (purchases etc.). Long-press to add an auto-click rule.")))
        }
        val items = menu.items.filter { it.slot < menu.containerSlots }.sortedBy { it.slot }
        if (items.isEmpty()) box.addView(ui.text(tr("빈 메뉴입니다", "Empty menu"), 14f, p.muted).apply { setPadding(0, ui.dp(12), 0, 0) })
        for (item in items) {
            if (menu.dialog) {
                box.addView(dialogRow(menu, item), ui.lp().apply { topMargin = ui.dp(6) })
                continue
            }
            val row = ui.vertical().apply {
                background = ui.rounded(p.input, 10)
                setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8))
                isClickable = true
                // 바로 누르지 않고 설명(가격 등)을 먼저 보여 준다 — PC 에서 마우스를 올려 보는 것과 같음
                setOnClickListener { showMenuItem(menu, item) }
                setOnLongClickListener { addRule(menu, item); true }
            }
            val head = ui.horizontal()
            head.addView(ui.text("#${item.slot}", 12f, p.muted), ui.lp(ui.dp(40), Ui.WRAP))
            head.addView(ui.marquee(ui.text(spans(item.name), 15f, bold = true)), ui.lp(0, Ui.WRAP, 1f))
            if (item.count > 1) head.addView(ui.text("x${item.count}", 12f, p.muted))
            row.addView(head)
            // 목록에는 설명을 2줄만 미리 보여 주고, 전체는 눌러서 본다
            val lore = item.lore.filter { it.plain.isNotBlank() }
            for (l in lore.take(2)) {
                row.addView(ui.text(spans(l), 12f, p.muted).apply { setPadding(ui.dp(40), 0, 0, 0); maxLines = 1 })
            }
            if (lore.size > 2) row.addView(ui.text(tr("… 설명 ${lore.size - 2}줄 더 (눌러서 보기)", "… ${lore.size - 2} more lines (tap to view)"), 11f, p.muted).apply { setPadding(ui.dp(40), 0, 0, 0) })
            box.addView(row, ui.lp().apply { topMargin = ui.dp(6) })
        }
    }

    /**
     * 서버 창(다이얼로그)의 한 줄: 창의 글(종이)은 누르지 않는 글로 전부, 버튼은 누르면 바로 (서버 창의 버튼은 게임에서도 바로 눌리고,
     * 구매처럼 되돌릴 수 없는 것은 서버가 확인 단계를 따로 둔다). 칸 번호·자동 클릭 규칙은 없음
     */
    private fun dialogRow(menu: Menu, item: kr.jamsuham.core.MenuItem): android.view.View {
        val lore = item.lore.filter { it.plain.isNotBlank() }
        if (item.itemId == "minecraft:paper") {
            return ui.vertical().apply {
                setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4))
                addView(ui.text(spans(item.name), 14f))
                for (l in lore) addView(ui.text(spans(l), 13f, p.muted))
            }
        }
        val row = ui.vertical().apply {
            background = ui.rounded(p.input, 10)
            setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
            isClickable = true
            setOnClickListener {
                val now = SessionHub.menu(serverId)
                if (now == null || now.windowId != menu.windowId) {
                    Toast.makeText(activity, tr("창이 닫혔거나 바뀌어서 누르지 않았습니다", "Not pressed: the window was closed or changed"), Toast.LENGTH_SHORT).show()
                } else if (!SessionHub.clickMenu(serverId, item.slot)) {
                    Toast.makeText(activity, tr("누르지 못했습니다", "Could not press"), Toast.LENGTH_SHORT).show()
                }
            }
            setOnLongClickListener { showMenuItem(menu, item); true }
        }
        row.addView(ui.marquee(ui.text(spans(item.name), 15f, bold = true)))
        for (l in lore.take(2)) row.addView(ui.text(spans(l), 12f, p.muted).apply { maxLines = 1 })
        if (lore.size > 2) row.addView(ui.text(tr("… 설명 ${lore.size - 2}줄 더 (길게 눌러서 보기)", "… ${lore.size - 2} more lines (long-press to view)"), 11f, p.muted))
        return row
    }

    /** 메뉴 아이템 설명 창: 이름·개수·설명 전체. '클릭'을 눌러야 서버에 실제로 클릭을 보낸다 */
    private fun showMenuItem(menu: Menu, item: kr.jamsuham.core.MenuItem) {
        val box = ui.vertical().apply { setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(4)) }
        box.addView(ui.text(spans(item.name).ifEmpty { item.itemId }, 17f, bold = true))
        val info = buildString {
            append(tr("#${item.slot}번 칸", "Slot #${item.slot}"))
            if (item.count > 1) append(tr(" · ${item.count}개", " · ×${item.count}"))
            if (item.itemId.isNotBlank()) append(" · ").append(kr.jamsuham.core.text.ItemNames.name(item.itemId))
        }
        // 서버 창(다이얼로그)의 칸 번호·아이템 종류(참나무 버튼)는 뜻이 없다
        if (!menu.dialog) box.addView(ui.text(info, 12f, p.muted).apply { setPadding(0, ui.dp(2), 0, ui.dp(8)) })
        val lore = item.lore
        if (lore.none { it.plain.isNotBlank() }) {
            box.addView(ui.text(tr("설명이 없습니다", "No description"), 13f, p.muted))
        } else {
            for (l in lore) box.addView(ui.text(spans(l).ifEmpty { " " }, 14f))
        }
        val dialog = android.app.AlertDialog.Builder(activity)
            .setView(android.widget.ScrollView(activity).apply { addView(box) })
            .setPositiveButton(tr("클릭", "Click")) { _, _ ->
                // 설명을 보는 사이 메뉴가 닫혔거나 바뀌었으면 누르지 않는다
                val now = SessionHub.menu(serverId)
                if (now == null || now.windowId != menu.windowId) {
                    Toast.makeText(activity, tr("메뉴가 닫혔거나 바뀌어서 누르지 않았습니다", "Not clicked: the menu was closed or changed"), Toast.LENGTH_SHORT).show()
                } else if (SessionHub.clickMenu(serverId, item.slot)) {
                    SessionHub.note(serverId, tr("메뉴 클릭: ${item.slot}번 칸 '${item.name.plain}'", "Menu click: slot ${item.slot} '${item.name.plain}'"))
                } else {
                    Toast.makeText(activity, tr("누르지 못했습니다", "Could not click"), Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(tr("닫기", "Close"), null)
        // 체험 서버에는 자동 클릭 규칙을 만들지 않는다 (체험 서버 설정에는 규칙을 지우는 칸이 없다). 서버 창(다이얼로그)에도 없음
        if (store.server(serverId)?.demo != true && !menu.dialog) {
            dialog.setNeutralButton(tr("자동 클릭 규칙", "Auto-click rule")) { _, _ -> addRule(menu, item) }
        }
        dialog.show()
    }

    private fun spans(t: kr.jamsuham.core.text.ChatText): CharSequence =
        Glyphs.build(t, { s -> s.color?.let { p.readable(it) } ?: p.text }, ui.dp(15).toFloat(), SessionHub.glyphs(serverId))

    private fun addRule(menu: Menu, item: kr.jamsuham.core.MenuItem) {
        val title = menu.title.plain.trim().ifBlank { "*" }
        val rule = "$title > ${item.name.plain.trim()}"
        android.app.AlertDialog.Builder(activity)
            .setTitle(tr("자동 클릭 규칙 추가", "Add auto-click rule"))
            .setMessage(tr("다음부터 이 메뉴가 열리면 자동으로 누릅니다.\n\n$rule\n\n(서버 설정에서 고치거나 지울 수 있습니다)", "From now on this will be clicked automatically when this menu opens.\n\n$rule\n\n(You can edit or delete it in server settings)"))
            .setPositiveButton(tr("추가", "Add")) { _, _ ->
                val now = store.server(serverId) ?: return@setPositiveButton
                val rules = now.autoClickRules.filter { it != rule } + rule
                if (rules.size > ServerEntry.MAX_RULES) {
                    Toast.makeText(activity, tr("규칙은 서버마다 ${ServerEntry.MAX_RULES}개까지라 추가하지 않았습니다. 서버 설정에서 안 쓰는 규칙을 지워 주세요", "Not added: a server can have up to ${ServerEntry.MAX_RULES} rules. Delete one you don't use in the server settings"), Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val updated = now.copy(autoClickRules = rules)
                store.saveServer(updated)
                // 클라우드 잠수면 실제로 누르는 쪽은 클라우드이므로 규칙을 올려 준다
                CloudHub.entrySaved(now, updated)
                Toast.makeText(activity, tr("추가했습니다. 다음 접속부터 적용됩니다", "Added. Applies from the next connection"), Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(tr("취소", "Cancel"), null)
            .show()
    }

    override fun onInventory(serverId: String, inventory: Inventory) {
        if (serverId != this.serverId) return
        if (page == 2) invPanel.show(inventory)
    }

    /** ← 버튼이나 뒤로 가기: 잠수 중이면 끊을지 물어본다 */
    fun requestBack() {
        // 검색 줄이 열려 있으면 뒤로 가기는 검색만 닫는다
        if (closeSearchIfOpen()) return
        if (!SessionHub.isActive(serverId)) {
            onBack()
            return
        }
        if (backDialog?.isShowing == true) return
        // 다른 폰도 들어와 있는 클라우드 잠수면 이 폰만 나가는 것과 잠수를 끄는 것이 다르다
        val others = CloudHub.others(serverId)
        val box = ui.vertical().apply { setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(4)) }
        box.addView(ui.hint(
            if (others.isNotEmpty()) PhonesIn.leaveText(others)
            else if (SessionHub.isRemote(serverId)) tr("클라우드 잠수는 화면을 나가거나 폰을 꺼도 클라우드에서 계속 접속해 있습니다.", "Cloud AFK stays connected in the cloud even if you leave this screen or turn off your phone.")
            else tr("잠수를 유지하면 화면을 나가도 알림 줄에서 계속 접속해 있습니다.", "If you keep AFK, you stay connected from the notification even after leaving this screen."),
        ))
        val dialog = android.app.AlertDialog.Builder(activity)
            .setTitle(tr("서버 목록으로 나갈까요?", "Back to the server list?"))
            .setView(box)
            .create()
        box.addView(ui.button(if (others.isEmpty()) tr("잠수 유지하고 나가기", "Keep AFK and leave") else tr("화면만 닫기", "Just close the screen"), "primary") { dialog.dismiss(); onBack() }, ui.lp(Ui.MATCH, ui.dp(46)).apply { topMargin = ui.dp(10) })
        box.addView(ui.button(if (others.isEmpty()) tr("연결 끊고 나가기", "Disconnect and leave") else tr("이 폰만 나가기", "Leave on this phone"), "danger") {
            dialog.dismiss()
            AfkService.stop(activity, serverId)
            onBack()
        }, ui.lp(Ui.MATCH, ui.dp(46)).apply { topMargin = ui.dp(8) })
        if (others.isNotEmpty()) box.addView(ui.button(tr("잠수 끄기", "Turn off AFK"), "danger") {
            dialog.dismiss()
            CloudHub.stop(serverId, all = true)
            onBack()
        }, ui.lp(Ui.MATCH, ui.dp(46)).apply { topMargin = ui.dp(8) })
        box.addView(ui.button(tr("머무르기", "Stay"), "plain") { dialog.dismiss() }, ui.lp(Ui.MATCH, ui.dp(46)).apply { topMargin = ui.dp(8); bottomMargin = ui.dp(8) })
        backDialog = dialog
        dialog.show()
    }

    override fun onVitals(serverId: String, vitals: Vitals?) {
        if (serverId != this.serverId) return
        if (page == 4) refreshStatus(vitals)
    }

    override fun onDeath(serverId: String, death: DeathInfo?) {
        if (serverId != this.serverId) return
        showDeathBanner(death)
        if (page == 4) refreshStatus(SessionHub.vitals(serverId))
    }

    private fun showDeathBanner(death: DeathInfo?) {
        if (death == null) {
            deathBanner.visibility = GONE
            return
        }
        deathBannerText.text = tr("☠ ${StatusPanel.timeOf(death.atMs)} 사망\n${death.describe()}", "☠ Died ${StatusPanel.timeOf(death.atMs)}\n${death.describe()}")
        deathBanner.visibility = VISIBLE
    }

    override fun onGlyphs(serverId: String) {
        if (serverId != this.serverId) return
        // 그림 글자가 생겼으니 채팅·접속자·인벤·메뉴를 다시 그린다
        playerPanel.glyphs = SessionHub.glyphs(serverId)
        adapter.notifyDataSetChanged()
        playerPanel.show(SessionHub.players(serverId))
        if (page == 2) invPanel.show(SessionHub.inventory(serverId))
        refreshMenuDialog()
        SessionHub.menu(serverId)?.let { if (menuDialog?.isShowing == true) fillMenu(it) }
        if (page == 4) refreshStatus(SessionHub.vitals(serverId))
    }

    private fun refreshStatus(vitals: kr.jamsuham.core.Vitals?) {
        statusPanel.show(
            vitals, SessionHub.lastDeath(serverId), SessionHub.traffic(serverId),
            SessionHub.ratePerHour(serverId), SessionHub.packStates(serverId), SessionHub.isRemote(serverId),
        )
    }

    override fun onPlayers(serverId: String, list: PlayerList) {
        if (serverId != this.serverId) return
        tabs.getOrNull(3)?.text = tr("접속자 ${list.players.size}", "Players ${list.players.size}")
        playerPanel.show(list)
    }

    fun refreshTitle() {
        playerPanel.selfName = selfName() // 서버 설정에서 계정을 바꾸고 돌아왔을 수 있다
        render(SessionHub.status(serverId))
    }

    private fun render(s: SessionStatus) {
        val server = store.server(serverId)
        titleView.setTextIfChanged(server?.displayName ?: tr("삭제된 서버", "Deleted server"))
        val joinable = server?.let(CloudHub::joinable)
        val (label, color) = if (joinable != null) PhonesIn.onText(joinable) to p.muted else stateLabel(s.state)
        (statusDot.background as? android.graphics.drawable.GradientDrawable)?.setColor(color)
        val now = System.currentTimeMillis()
        val parts = ArrayList<String>()
        parts.add(
            when (s.state) {
                SessionState.ONLINE -> s.onlineSinceMs?.let { "$label · ${Formats.clock(now - it)}" } ?: label
                // 다시 붙을 때가 정해지지 않은 것(게임에 비켜 주고 쉬는 중 등)은 까닭을 보여 준다
                SessionState.WAITING_RECONNECT -> s.nextAttemptAtMs?.let { ((it - now).coerceAtLeast(0) / 1000).let { sec -> tr("$label · ${sec}초 뒤", "$label · in ${sec}s") } } ?: s.message.ifBlank { label }
                else -> label
            },
        )
        if ((s.state == SessionState.PREPARING || s.state == SessionState.CONNECTING) && s.message.isNotBlank()) parts.add(s.message)
        if (s.reconnectCount > 0) parts.add(tr("재접속 ${s.reconnectCount}회", "Reconnects ${s.reconnectCount}"))
        s.serverVersion?.let { parts.add(it) }
        detailView.setTextIfChanged(parts.joinToString(" · "))
        actionButton.setTextIfChanged(if (joinable != null) tr("들어가기", "Join") else tr("접속", "Connect"))
        val vis = if (s.state.isActive()) GONE else VISIBLE
        if (actionButton.visibility != vis) actionButton.visibility = vis
        val menuVis = if (SessionHub.hasServerMenu(serverId)) VISIBLE else GONE
        if (serverMenuButton.visibility != menuVis) serverMenuButton.visibility = menuVis
    }

    /**
     * 메뉴를 열려고 했다(☰·NPC·명령어): 5초 안에 열린 메뉴는 자동 클릭 규칙이 있어도 창으로. 누르지 못했으면 false 로 없던 일로.
     * 화면에서만 닫아 둔 창이 있으면 다른 것으로 바뀔 때 보여 준다. 같은 창을 다시 연 것이면 바뀐 것이 없어 소식이 오지 않는다 → [again] 이면 1초 뒤에는 그 창이라도 (웹 session.js 와 같음)
     */
    private fun expectMenu(on: Boolean, again: Boolean = true) {
        showNextMenuUntil = if (on) System.currentTimeMillis() + 5000 else 0L
        showNextWas = if (on) menuKey() else null
        main.removeCallbacks(showHidden)
        if (again && showNextWas != null) main.postDelayed(showHidden, 1000)
    }

    /** 열려 있는 메뉴의 번호. 서버 창은 제목이 같으면 같은 상자에서 바뀌므로 창의 번호로 */
    private fun menuKey(): String? = SessionHub.window(serverId)?.let { "window ${it.id}" } ?: SessionHub.menu(serverId)?.let { "chest ${it.windowId}" }

    private fun popUp() {
        if (!live || !isShown || menuDialog?.isShowing == true || SessionHub.menu(serverId) == null) return
        if (System.currentTimeMillis() >= showNextMenuUntil || (showNextWas != null && showNextWas == menuKey())) return
        showNextMenuUntil = 0L
        showMenuDialog()
    }

    /** 명령어로 연 서버 창(/메뉴)은 바로 보여 준다. 말이 붙은 명령어(/w 친구 안녕)로는 화면에서만 닫아 둔 창을 도로 띄우지 않는다 */
    private fun sendChat(text: String): Boolean {
        if (text.startsWith("/")) expectMenu(true, ' ' !in text)
        return SessionHub.sendChat(serverId, text)
    }

    private fun openServerMenu() {
        expectMenu(true)
        if (!SessionHub.openServerMenu(serverId)) {
            expectMenu(false)
            Toast.makeText(activity, tr("지금은 서버 메뉴를 열 수 없습니다", "Can't open the server menu right now"), Toast.LENGTH_SHORT).show()
        }
    }

    private fun stateLabel(st: SessionState) = when (st) {
        SessionState.ONLINE -> tr("잠수 중", "AFK") to p.ok
        SessionState.WAITING_RECONNECT -> tr("재접속 대기", "Waiting to reconnect") to p.warn
        SessionState.PREPARING, SessionState.CONNECTING -> tr("접속 중", "Connecting") to p.warn
        else -> tr("꺼짐", "Off") to p.muted
    }

    private fun toggle() {
        if (SessionHub.isActive(serverId)) {
            AfkService.stop(activity, serverId)
        } else {
            (activity as? Starter)?.startServer(serverId)
        }
    }

    // ------------------------------------------------------------ 보내기 / 기록

    private fun send() {
        val msg = input.text.toString().trim()
        if (msg.isEmpty()) return
        if (SessionHub.status(serverId).state != SessionState.ONLINE) {
            Toast.makeText(activity, tr("서버에 접속한 뒤에 보낼 수 있습니다", "Connect to the server before sending"), Toast.LENGTH_SHORT).show()
            return
        }
        if (sendChat(msg)) {
            // 보낸 명령어만 채팅에 적는다 — 일반 채팅은 서버가 돌려준 줄로 보여서, 적으면 두 번 보인다.
            // 비밀번호가 든 명령어(/login …)는 가려서 적는다 (입력 기록에는 Store 가 넣지 않는다)
            store.addHistory(serverId, msg)
            if (msg.startsWith("/")) SessionHub.note(serverId, tr("나: ${kr.jamsuham.core.text.CommandPrivacy.mask(msg)}", "Me: ${kr.jamsuham.core.text.CommandPrivacy.mask(msg)}"))
            historyIndex = -1
            draft = ""
            input.setText("")
            hideChips()
        } else {
            Toast.makeText(activity, tr("보내지 못했습니다", "Could not send"), Toast.LENGTH_SHORT).show()
        }
    }

    /** dir = +1 이전(위), -1 다음(아래) */
    private fun historyMove(dir: Int) {
        val history = store.history(serverId)
        if (history.isEmpty()) return
        if (historyIndex == -1) draft = input.text.toString()
        val next = (historyIndex + dir).coerceIn(-1, history.size - 1)
        if (next == historyIndex) return
        historyIndex = next
        val text = if (next == -1) draft else history[history.size - 1 - next]
        input.setText(text)
        input.setSelection(text.length)
    }

    // ------------------------------------------------------------ 자동완성

    private fun requestSuggestions() {
        val text = input.text.toString()
        if (!text.startsWith("/") || SessionHub.status(serverId).state != SessionState.ONLINE) {
            hideChips()
            return
        }
        val seq = ++suggestSeq
        SessionHub.requestSuggestions(serverId, text) { result ->
            if (seq != suggestSeq || input.text.toString() != text) return@requestSuggestions
            if (result == null || result.matches.isEmpty()) {
                hideChips()
                return@requestSuggestions
            }
            chipRow.removeAllViews()
            result.matches.take(40).forEach { m ->
                val chip = ui.chip(m) {
                    val applied = result.apply(text, m)
                    input.setText(applied)
                    input.setSelection(applied.length)
                }
                chipRow.addView(chip, ui.lp(Ui.WRAP, Ui.WRAP).apply { rightMargin = ui.dp(6) })
            }
            chipScroll.visibility = VISIBLE
            chipScroll.scrollTo(0, 0)
        }
    }

    private fun hideChips() {
        chipRow.removeAllViews()
        chipScroll.visibility = GONE
    }

    // ------------------------------------------------------------ 목록

    /** 채팅 속 누를 수 있는 글자 (색은 원래대로 두고 밑줄만) */
    private inner class ChatLinkSpan(val span: kr.jamsuham.core.text.ChatSpan) : ClickableSpan() {
        override fun onClick(widget: View) = onChatClick(span)
        override fun updateDrawState(ds: TextPaint) {
            // 링크만 밑줄. 서버가 거의 모든 채팅에 설명·귓속말 버튼을 붙이는 경우가 많아서, 다 밑줄을 그으면 읽기 어렵다
            ds.isUnderlineText = span.click?.action == kr.jamsuham.core.text.ChatClick.Action.OPEN_URL
        }
    }

    /**
     * 목록 줄 안의 링크만 눌리게 하는 터치 처리. LinkMovementMethod 를 쓰면 줄 전체가 터치를 가져가
     * 목록 스크롤·좌우 넘기기가 어색해지므로, 손가락 아래에 링크가 있을 때만 터치를 받는다.
     */
    private val LinkTouch = View.OnTouchListener { v, ev ->
        val tv = v as TextView
        // 줄이 터치를 가져가도 좌우 넘기기는 되게 한다
        if (::swipe.isInitialized) swipe.onTouchEvent(ev)
        val text = tv.text as? Spanned ?: return@OnTouchListener false
        val layout = tv.layout ?: return@OnTouchListener false
        val x = ev.x.toInt() - tv.totalPaddingLeft + tv.scrollX
        val y = ev.y.toInt() - tv.totalPaddingTop + tv.scrollY
        val lineIdx = layout.getLineForVertical(y)
        val inLine = x >= layout.getLineLeft(lineIdx) && x <= layout.getLineRight(lineIdx)
        val off = layout.getOffsetForHorizontal(lineIdx, x.toFloat())
        val link = if (inLine) text.getSpans(off, off, ChatLinkSpan::class.java).firstOrNull() else null
        when (ev.action) {
            android.view.MotionEvent.ACTION_DOWN -> {
                pressedLink = link
                pressedAt = ev.eventTime
                downX = ev.x
                downY = ev.y
                link != null
            }
            android.view.MotionEvent.ACTION_UP -> {
                // 손가락을 움직였으면(밀기) 누른 것으로 보지 않는다
                val slop = android.view.ViewConfiguration.get(tv.context).scaledTouchSlop
                val moved = abs(ev.x - downX) > slop || abs(ev.y - downY) > slop
                val hit = link != null && link === pressedLink && !moved
                pressedLink = null
                if (hit) {
                    val long = ev.eventTime - pressedAt >= LONG_PRESS_MS
                    val hover = link!!.span.hover
                    // 길게 누르면 설명 글, 짧게 누르면 클릭 동작 (클릭 동작이 없으면 짧게 눌러도 아무 일 없음)
                    if (long && hover != null) showHover(link.span.text, hover)
                    else if (!long && link.span.click != null) link.onClick(tv)
                    else if (long) link.onClick(tv)
                }
                hit
            }
            android.view.MotionEvent.ACTION_CANCEL -> {
                pressedLink = null
                false
            }
            else -> pressedLink != null
        }
    }
    private var pressedLink: ChatLinkSpan? = null
    private var downX = 0f
    private var downY = 0f
    private var pressedAt = 0L
    private val LONG_PRESS_MS = 450L

    /** 채팅 글자를 눌렀을 때: 링크 열기(확인) · 명령어 보내기 · 입력창에 넣기 · 복사 · 설명 보기 */
    private fun onChatClick(span: kr.jamsuham.core.text.ChatSpan) {
        val click = span.click ?: return
        when (click.action) {
            kr.jamsuham.core.text.ChatClick.Action.OPEN_URL -> confirmOpenUrl(click.value, span.hover)
            kr.jamsuham.core.text.ChatClick.Action.RUN_COMMAND -> {
                if (click.value.isBlank()) return
                // "/" 로 시작하는 명령어만 바로 보낸다. 아니면 누르는 순간 내 이름으로 채팅이 나가므로,
                // 입력창에 넣기만 하고 보낼지는 직접 정하게 한다 (실제 게임은 이런 값을 아예 실행하지 않는다)
                val cmd = kr.jamsuham.core.text.ClickRules.commandToRun(click.value) ?: return suggest(click.value.trim())
                if (SessionHub.status(serverId).state != SessionState.ONLINE) {
                    Toast.makeText(activity, tr("서버에 접속한 뒤에 누를 수 있습니다", "Connect to the server before tapping"), Toast.LENGTH_SHORT).show()
                    return
                }
                // 바닐라처럼 바로 보낸다 ([수락]·[거절] 같은 버튼)
                val shown = kr.jamsuham.core.text.CommandPrivacy.mask(cmd)
                if (sendChat(cmd)) SessionHub.note(serverId, tr("눌러서 실행: $shown", "Ran by tap: $shown"))
                else Toast.makeText(activity, tr("보내지 못했습니다", "Could not send"), Toast.LENGTH_SHORT).show()
            }
            kr.jamsuham.core.text.ChatClick.Action.SUGGEST_COMMAND -> suggest(click.value)
            kr.jamsuham.core.text.ChatClick.Action.COPY -> copyText(click.value)
        }
    }

    /** 글을 입력창에 넣고 자판을 올린다 (보내지는 않는다) */
    private fun suggest(text: String) {
        if (page != 0) showPage(0)
        input.setText(text)
        input.setSelection(input.text.length)
        input.requestFocus()
        (activity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
            .showSoftInput(input, 0)
    }

    private fun copyText(s: String) {
        val cm = activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText(tr("잠수크래프트", "Jamsucraft"), s))
        Toast.makeText(activity, tr("복사했습니다", "Copied"), Toast.LENGTH_SHORT).show()
    }

    private fun showGlyphInfo(line: LogLine) {
        val info = Glyphs.describe(line.text.spans, SessionHub.glyphs(serverId))
        val body = ui.text(line.text.plain.take(80) + "\n\n" + info, 12f).apply {
            setTextIsSelectable(true)
            typeface = android.graphics.Typeface.MONOSPACE
            setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(8))
        }
        android.app.AlertDialog.Builder(activity)
            .setTitle(tr("이 줄의 그림 글자", "Glyphs in this line"))
            .setView(android.widget.ScrollView(activity).apply { addView(body) })
            .setPositiveButton(tr("복사", "Copy")) { _, _ ->
                val cm = activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("glyphs", line.text.plain + "\n" + info))
                android.widget.Toast.makeText(activity, tr("복사했습니다", "Copied"), android.widget.Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(tr("닫기", "Close"), null)
            .show()
    }

    private fun showHover(title: String, text: String) {
        android.app.AlertDialog.Builder(activity)
            .setTitle(title.trim().take(40).ifBlank { tr("설명", "Details") })
            .setMessage(text)
            .setPositiveButton(tr("닫기", "Close"), null)
            .show()
    }

    /**
     * 위로 올려 읽는 중이면 맨 위에 보이는 줄과 그 위치, 맨 아래에 있거나 줄이 없으면 null (그때는 ListView 가 새 줄을 따라간다).
     * 맨 아래 판단은 ListView 의 판단과 같게: 마지막 줄이 보이고 그 아래끝이 목록 안에 있다.
     */
    private fun readingSpot(): Spot? {
        pendingSpot?.let { return if (it === BOTTOM) null else it }
        val n = list.childCount
        if (n == 0) return null
        // 검색하는 동안은 맨 아래여도 새 줄을 따라가지 않으므로(TRANSCRIPT_MODE_DISABLED) 지금 자리를 지킨다
        if (searchBar.visibility != VISIBLE) {
            val atBottom = list.firstVisiblePosition + n >= adapter.count && list.getChildAt(n - 1).bottom <= list.height - list.paddingBottom
            if (atBottom) return null
        }
        return Spot(list.firstVisiblePosition, list.getChildAt(0).top - list.paddingTop)
    }

    /** [spot] 의 줄을 그 위치에 둔다 (다음에 그릴 때 적용) */
    private fun holdAt(spot: Spot) {
        applySpot(spot)
        pendingSpot = spot
    }

    /** [spot] 을 ListView 에 건넨다 (다음에 그릴 때 적용) */
    private fun applySpot(spot: Spot) {
        if (spot === BOTTOM) list.setSelection(adapter.count - 1) else list.setSelectionFromTop(spot.first, spot.top)
    }

    /** 맨 아래(최신)로 — 다음에 그리기 전에 줄이 와도 맨 아래로 가게 표시해 둔다 */
    private fun goBottom() {
        holdAt(BOTTOM)
    }

    /** 검색 줄이 열려 있으면 닫고 true — 뒤로 가기가 먼저 검색을 닫게 (폰의 채팅 화면과 넓은 화면의 두 칸 화면이 함께 쓴다) */
    fun closeSearchIfOpen(): Boolean {
        if (searchBar.visibility != VISIBLE) return false
        closeSearch()
        return true
    }

    /**
     * 안드로이드 13+ 의 새 뒤로 가기 방식(이 앱처럼 안드로이드 16 을 대상으로 하면 기본)에서는 onBackPressed 가 불리지 않으므로,
     * 화면에 붙어 있고 검색 줄이 열려 있는 동안만 뒤로 가기를 먼저 받는 콜백을 건다. 그 밖의 뒤로 가기는 원래대로 (채팅 화면의 끊기 확인·두 칸 화면의 앱 나가기)
     */
    private fun syncSearchBack() {
        if (android.os.Build.VERSION.SDK_INT < 33) return
        val want = live && searchBar.visibility == VISIBLE
        val on = searchBack as android.window.OnBackInvokedCallback?
        if (want && on == null) {
            val cb = android.window.OnBackInvokedCallback { closeSearch() }
            activity.onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, cb)
            searchBack = cb
        } else if (!want && on != null) {
            activity.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(on)
            searchBack = null
        }
    }

    /** 🔍: 채팅 탭으로 넘어가 검색 줄을 연다 (이미 열려 있으면 검색 칸에 커서만) */
    private fun openSearch() {
        if (page != 0) showPage(0)
        if (searchBar.visibility != VISIBLE) {
            searchBar.visibility = VISIBLE
            // 검색하는 동안은 새 채팅을 따라 내려가지 않는다 (찾은 줄을 보고 있으므로)
            list.transcriptMode = ListView.TRANSCRIPT_MODE_DISABLED
            refreshSearchViews()
            syncSearchBack()
        }
        searchInput.requestFocus()
        // 방금 보이게 한 칸은 키보드 쪽이 아직 모를 수 있어서 한 번 미뤄 연다
        searchInput.post {
            (activity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                .showSoftInput(searchInput, 0)
        }
    }

    /** ✕ 또는 뒤로 가기: 검색어·색을 지우고 맨 아래(최신)로 */
    private fun closeSearch() {
        searchBar.visibility = GONE
        syncSearchBack()
        main.removeCallbacks(searchTask)
        searchInput.setText("")
        searchInput.clearFocus()
        hits.clear()
        refreshSearchViews()
        hideKeyboard()
        list.transcriptMode = ListView.TRANSCRIPT_MODE_NORMAL
        adapter.notifyDataSetChanged()
        goBottom()
    }

    /** 검색 칸의 글자로 다시 찾고 가장 최근 찾은 줄로 */
    private fun runSearch() {
        hits.search(searchInput.text.toString(), adapter.items)
        adapter.notifyDataSetChanged()
        hits.current?.let { scrollToLine(it) }
        refreshSearchViews()
    }

    /** ▲ (더 예전) / ▼ (더 최근) */
    private fun moveSearch(older: Boolean) {
        val line = (if (older) hits.older() else hits.newer()) ?: return
        adapter.notifyDataSetChanged()
        scrollToLine(line)
        refreshSearchViews()
    }

    /** 찾은 줄을 목록 위에서 1/3쯤에 둔다 (앞뒤 대화가 같이 보이게) */
    private fun scrollToLine(line: LogLine) {
        val i = adapter.indexOf(line)
        if (i >= 0) holdAt(Spot(i, list.height / 3))
    }

    /** 개수 글자와 ▲▼ (끝에 닿은 쪽은 흐리게, 안 눌림) */
    private fun refreshSearchViews() {
        searchCount.text = ChatSearch.label(hits.query, hits.position, hits.count)
        for ((b, on) in listOf(searchOlder to hits.canOlder, searchNewer to hits.canNewer)) {
            b.isEnabled = on
            b.alpha = if (on) 1f else 0.35f
        }
    }

    private inner class LineAdapter : BaseAdapter() {
        private val lines = ArrayList<LogLine>()
        /** 화면에 있는 줄 (오래된 것 → 새것) */
        val items: List<LogLine> get() = lines
        private val time = SimpleDateFormat("HH:mm", Locale.KOREA)

        /** 그 줄(같은 객체)의 번호, 없으면 -1 */
        fun indexOf(line: LogLine): Int = lines.indexOfFirst { it === line }

        fun reload() {
            val keep = readingSpot()
            val goingBottom = pendingSpot === BOTTOM
            val old = if (keep != null) ArrayList(lines) else null
            lines.clear()
            lines.addAll(SessionHub.lines(serverId))
            hits.refill(lines)
            notifyDataSetChanged()
            if (goingBottom) {
                list.setSelection(lines.size - 1)
            } else if (keep != null && old != null) {
                // 위로 올려 읽던 중이면 그 줄(숨겨졌으면 다음 줄)을 제자리에
                val i = ReadingAnchor.afterRefill(old, lines, keep.first)
                if (i >= 0) holdAt(Spot(i, keep.top))
            }
            if (hits.query != null) refreshSearchViews()
        }

        fun add(line: LogLine) {
            val keep = readingSpot()
            val goingBottom = pendingSpot === BOTTOM
            lines.add(line)
            hits.appended(line)
            val dropped = maxOf(0, lines.size - SessionHub.MAX_LINES)
            if (dropped > 0) {
                val front = lines.subList(0, dropped)
                hits.dropped(front)
                front.clear()
            }
            notifyDataSetChanged()
            // 맨 앞 줄이 빠지면 ListView 는 같은 번호(= 다음 줄)를 맨 위에 두므로 빠진 만큼 당긴다.
            // 정해 둔 자리가 있으면 빠진 줄이 없어도 다시 정한다 — notifyDataSetChanged 가 그 자리를 화면의 옛 값으로 덮어쓴다
            // 맨 아래로 가는 중이면 다시 맨 아래로 (그 자리도 같은 까닭으로 덮어쓰인다)
            if (goingBottom) list.setSelection(lines.size - 1)
            else if (keep != null && (dropped > 0 || pendingSpot != null)) holdAt(Spot(ReadingAnchor.afterDrop(keep.first, dropped), keep.top))
            if (hits.query != null) refreshSearchViews()
        }

        override fun getCount() = lines.size
        override fun getItem(position: Int) = lines[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val tv = (convertView as? TextView) ?: TextView(activity).apply {
                setPadding(ui.dp(2), ui.dp(3), ui.dp(2), ui.dp(3))
            }
            // 설정의 채팅 글자 크기 (바꾸면 바로 반영)
            val sizeSp = AppSettings.chatTextSp.toFloat()
            if (tv.tag != sizeSp) {
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
                tv.tag = sizeSp
            }
            val line = lines[position]
            val sb = SpannableStringBuilder()
            val glyphs = SessionHub.glyphs(serverId)
            if (AppSettings.chatTimestamps) append(sb, time.format(Date(line.timeMs)) + "  ", p.muted, false)
            val base = when (line.kind) {
                LogLine.Kind.CHAT -> p.text
                LogLine.Kind.SYSTEM -> p.info
                LogLine.Kind.ERROR -> p.err
            }
            // 배경으로 깔리는 그림 글자(뒤에 음수 빈칸이 오는 것)는 건너뛰고, 점을 찍어 만든 그림은 한 장으로 겹쳐 그린다
            val plan = Glyphs.plan(line.text.spans, glyphs)
            // 검색 중이면 찾은 글자의 자리 (줄 글자 좌표)
            val q = hits.query
            val occ = if (q != null) ChatSearch.find(line.text.plain, q) else emptyList()
            var plainPos = 0
            for ((spanIndex, span) in line.text.spans.withIndex()) {
                val c = if (line.kind == LogLine.Kind.CHAT && span.color != null) p.readable(span.color!!) else base
                val start = sb.length
                // 글자 + 리소스팩 그림 글자 (그림이 없으면 숨김)
                Glyphs.append(sb, span, c, tv.textSize, glyphs, plan = plan, spanIndex = spanIndex)
                // 찾은 글자에 색: 조각 글자가 그대로 들어간 곳만 (리소스팩 그림으로 바뀐 조각은 건너뜀)
                val text = span.text
                if (occ.isNotEmpty() && text.isNotEmpty() && sb.length - start >= text.length && TextUtils.regionMatches(sb, start, text, 0, text.length)) {
                    for (r in ChatSearch.within(occ, plainPos, text.length)) {
                        sb.setSpan(BackgroundColorSpan(hitColor), start + r.first, start + r.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
                plainPos += text.length
                // 서버가 붙인 클릭 동작(링크·명령어 버튼 등)이나 설명 글이 있으면 누를 수 있게 (빈 조각은 건너뜀)
                if ((span.click != null || span.hover != null) && sb.length > start) {
                    sb.setSpan(ChatLinkSpan(span), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            tv.text = sb
            // 지금 보는 찾은 줄은 줄 전체에 옅은 색 (재사용하는 뷰라 매번 정한다)
            tv.setBackgroundColor(if (q != null && line === hits.current) currentHitColor else Color.TRANSPARENT)
            tv.setOnTouchListener(LinkTouch)
            return tv
        }

        private fun append(sb: SpannableStringBuilder, s: String, color: Int, bold: Boolean) = Glyphs.appendText(sb, s, color, bold)
    }
}

/** 서버 시작은 권한 확인 등 액티비티 쪽 일이 있어서 액티비티가 구현한다 */
interface Starter {
    fun startServer(serverId: String): Boolean
}
