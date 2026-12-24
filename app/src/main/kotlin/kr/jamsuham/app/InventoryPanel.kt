package kr.jamsuham.app

import android.app.Activity
import android.app.AlertDialog
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kr.jamsuham.core.Inventory
import kr.jamsuham.core.MenuItem
import kr.jamsuham.core.text.ChatText

/** 채팅 화면의 "인벤" 페이지: 내 인벤토리 보기 + 아이템 우클릭 사용·버리기 (옮기기 없음) */
class InventoryPanel(private val activity: Activity, private val ui: Ui, private val serverId: String) : LinearLayout(activity) {

    private val p = ui.p
    private val countView: TextView
    private val box: LinearLayout
    val scrollView: ScrollView
    private var shown: Inventory? = null
    /** 그려 둔 것 가운데 버리기를 잠근 칸 */
    private var shownLocks: Set<Int> = emptySet()
    private val expanded = HashSet<Int>()

    init {
        orientation = VERTICAL
        background = ui.rounded(p.card, 16)
        setPadding(ui.dp(14) + ui.cardPad, ui.dp(12) + ui.cardPad, ui.dp(14) + ui.cardPad, ui.dp(12) + ui.cardPad)
        elevation = ui.dp(8).toFloat()
        countView = ui.text(tr("인벤토리", "Inventory"), 16f, p.accent, bold = true)
        addView(countView)
        addView(ui.hint(tr("아이템을 누르면 설명과 [사용]·[버리기]·[잠금] 버튼이 나옵니다. 사용 = 손에 들고 우클릭 한 번 (가방 아이템은 지금 든 핫바 칸과 바뀝니다). 잠금 = 그 아이템을 버리지 못하게.", "Tap an item for details and [Use]/[Drop]/[Lock] buttons. Use = hold it and right-click once (backpack items swap with the selected hotbar slot). Lock = keeps that item from being dropped.")))
        box = ui.vertical()
        scrollView = ScrollView(activity).apply { addView(box) }
        addView(scrollView, ui.lp(Ui.MATCH, 0, 1f).apply { topMargin = ui.dp(6) })
        show(Inventory.EMPTY)
    }

    fun show(inv: Inventory) {
        val locks = inv.slots.filter { SessionHub.dropLocked(serverId, it) }.map { it.slot }.toSet()
        if (inv == shown && locks == shownLocks) return
        shown = inv
        shownLocks = locks
        val bySlot = inv.slots.associateBy { it.slot }
        countView.text = tr("인벤토리 · ${inv.slots.count { it.slot in 5..45 }}칸 사용 중", "Inventory · ${inv.slots.count { it.slot in 5..45 }} slots used")
        box.removeAllViews()
        if (inv.slots.none { it.slot in 5..45 }) {
            box.addView(ui.text(tr("비어 있거나 아직 서버에서 받지 못했습니다", "Empty, or not received from the server yet"), 14f, p.muted).apply { setPadding(0, ui.dp(12), 0, 0) })
            return
        }
        val heldSlot = 36 + inv.selectedHotbar
        section(tr("손에 든 것", "In hand"), listOf(heldSlot), bySlot, heldSlot) { tr("${inv.selectedHotbar + 1}번", "#${inv.selectedHotbar + 1}") }
        section(tr("핫바", "Hotbar"), (36..44).toList(), bySlot, heldSlot) { "${it - 35}" }
        section(tr("갑옷 · 왼손", "Armor · Offhand"), listOf(5, 6, 7, 8, 45), bySlot, heldSlot) {
            when (it) { 5 -> tr("머리", "Head"); 6 -> tr("몸통", "Chest"); 7 -> tr("다리", "Legs"); 8 -> tr("발", "Feet"); else -> tr("왼손", "Offhand") }
        }
        section(tr("가방", "Backpack"), (9..35).toList(), bySlot, heldSlot) { "${it - 8}" }
    }

    private fun section(title: String, slots: List<Int>, bySlot: Map<Int, MenuItem>, heldSlot: Int, label: (Int) -> String) {
        val items = slots.mapNotNull { bySlot[it] }
        if (items.isEmpty()) {
            if (title == tr("손에 든 것", "In hand")) {
                box.addView(ui.text(title, 13f, p.muted, bold = true).apply { setPadding(0, ui.dp(10), 0, ui.dp(2)) })
                box.addView(ui.text(tr("빈손", "Empty hand"), 14f, p.muted).apply { setPadding(ui.dp(12), ui.dp(4), 0, ui.dp(4)) })
            }
            return
        }
        box.addView(ui.text(title, 13f, p.muted, bold = true).apply { setPadding(0, ui.dp(10), 0, ui.dp(2)) })
        for (item in items) box.addView(row(item, label(item.slot), item.slot == heldSlot && title != tr("손에 든 것", "In hand")), ui.lp().apply { topMargin = ui.dp(4) })
    }

    private fun row(item: MenuItem, label: String, held: Boolean): LinearLayout {
        val row = ui.vertical().apply {
            background = ui.rounded(p.input, 10)
            setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8))
        }
        val head = ui.horizontal().apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(ui.text(label, 12f, if (held) p.accent else p.muted, bold = held), ui.lp(ui.dp(44), Ui.WRAP))
        head.addView(ui.marquee(ui.text(spans(item.name), 15f, bold = true)), ui.lp(0, Ui.WRAP, 1f))
        val locked = item.slot in shownLocks
        if (locked) head.addView(ui.text(tr("잠김", "Locked"), 11f, p.accent, bold = true).apply { setPadding(ui.dp(8), 0, 0, 0) })
        if (item.count > 1) head.addView(ui.text("x${item.count}", 13f, p.muted).apply { setPadding(ui.dp(8), 0, 0, 0) })
        row.addView(head)
        val details = ui.vertical().apply { setPadding(ui.dp(44), ui.dp(2), 0, 0) }
        for (l in item.lore.take(12)) {
            if (l.plain.isBlank()) continue
            details.addView(ui.text(spans(l), 12f, p.muted))
        }
        details.addView(ui.text(item.itemId, 11f, p.muted))
        if (item.slot in 9..45) {
            details.addView(ui.button(tr("사용 (우클릭)", "Use (right-click)"), "primary") {
                val sent = SessionHub.useItem(serverId, item.slot) {
                    SessionHub.note(serverId, tr("아이템 사용: ${item.name.plain}", "Used item: ${item.name.plain}"))
                    toast(tr("'${item.name.plain}' 사용", "Used '${item.name.plain}'"))
                }
                if (!sent) toast(unavailable())
            }, ui.lp(Ui.WRAP, ui.dp(38)).apply { topMargin = ui.dp(6) })
        }
        // 폰 폭에서 넘치지 않게 사용 버튼과 줄을 나눈다
        val buttons = ui.horizontal()
        // 잠근 아이템: 버리기 버튼 대신 안내 글 (사용은 그대로 된다)
        if (locked) details.addView(ui.text(tr("잠긴 아이템은 버릴 수 없습니다", "Locked items can't be dropped"), 12f, p.muted).apply { setPadding(0, ui.dp(8), 0, 0) })
        // 기본 버튼 배경은 아이템 칸과 같은 색이라 안 보인다 → 카드 색으로
        if (!locked) buttons.addView(ui.button(if (item.count > 1) tr("1개 버리기", "Drop 1") else tr("버리기", "Drop")) {
            drop(item, all = false)
        }.apply { background = ui.rounded(p.card, 12) }, ui.lp(Ui.WRAP, ui.dp(38)).apply { rightMargin = ui.dp(6) })
        if (!locked && item.count > 1) {
            buttons.addView(ui.button(tr("전부 버리기", "Drop all")) {
                AlertDialog.Builder(activity)
                    .setTitle(tr("전부 버리기", "Drop all"))
                    .setMessage(tr("'${item.name.plain}' ${item.count}개를 모두 버릴까요?", "Drop all ${item.count} of '${item.name.plain}'?"))
                    .setPositiveButton(tr("버리기", "Drop")) { _, _ -> drop(item, all = true) }
                    .setNegativeButton(tr("취소", "Cancel"), null)
                    .show()
            }.apply { background = ui.rounded(p.card, 12) }, ui.lp(Ui.WRAP, ui.dp(38)))
        }
        details.addView(buttons, ui.lp().apply { topMargin = ui.dp(6) })
        // 버리기 잠금: 같은 종류·같은 이름의 아이템을 이 서버에서 버리지 못하게 (실수 방지)
        details.addView(ui.button(if (locked) tr("잠금 해제", "Unlock") else tr("잠금", "Lock")) {
            SessionHub.toggleDropLock(serverId, item)
            shown?.let(::show)
        }.apply { background = ui.rounded(p.card, 12) }, ui.lp(Ui.WRAP, ui.dp(38)).apply { topMargin = ui.dp(6) })
        details.visibility = if (item.slot in expanded) VISIBLE else GONE
        row.addView(details)
        row.isClickable = true
        row.setOnClickListener {
            if (!expanded.remove(item.slot)) expanded.add(item.slot)
            details.visibility = if (item.slot in expanded) VISIBLE else GONE
        }
        return row
    }

    private fun drop(item: MenuItem, all: Boolean) {
        val sent = SessionHub.dropItem(serverId, item.slot, all) {
            val n = if (all) item.count else 1
            SessionHub.note(serverId, tr("아이템 버림: ${item.name.plain} x$n", "Dropped item: ${item.name.plain} x$n"))
            toast(tr("'${item.name.plain}' ${n}개 버림", "Dropped $n '${item.name.plain}'"))
        }
        if (!sent) toast(
            if (SessionHub.dropLocked(serverId, item)) tr("잠긴 아이템은 버릴 수 없습니다", "Locked items can't be dropped")
            else if (SessionHub.menuOpen(serverId)) tr("서버 메뉴가 열려 있으면 버릴 수 없습니다. 메뉴를 닫고 다시 해 주세요", "Can't drop while a server menu is open. Close it and try again")
            else unavailable()
        )
    }

    private fun unavailable() = tr("접속 중일 때만 쓸 수 있습니다", "Only available while connected")

    private fun toast(msg: String) = android.widget.Toast.makeText(activity, msg, android.widget.Toast.LENGTH_SHORT).show()

    private fun spans(t: ChatText): CharSequence =
        Glyphs.build(t, { s -> s.color?.let { p.readable(it) } ?: p.text }, ui.dp(14).toFloat(), SessionHub.glyphs(serverId))
}
