package kr.jamsuham.app

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.InputType
import android.text.TextPaint
import android.text.TextUtils
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kr.jamsuham.core.PlayerList
import kr.jamsuham.core.cloud.CloudClient
import kr.jamsuham.core.cloud.CloudWalk
import kr.jamsuham.core.cloud.MapNpc
import kr.jamsuham.core.cloud.NpcRef
import kr.jamsuham.core.cloud.Wire
import kr.jamsuham.core.world.BlockColors
import kr.jamsuham.core.world.DoorAim
import kr.jamsuham.core.world.DoorUse
import kr.jamsuham.core.world.Doors
import kr.jamsuham.core.world.NpcUse
import kr.jamsuham.core.world.World
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 미니맵 + 이동 버튼 + 웨이포인트. 지도는 위가 북쪽.
 *  - 블록은 위에서 내려다본 색 (내 머리 높이 아래에서 가장 위 블록). 높을수록 밝고 낮을수록 어둡다
 *  - 노란 화살표 = 나, 파란 점 = 다른 플레이어, 주황 네모 = NPC, 마름모 = 웨이포인트 (같은 월드에 있는 것만)
 *  - 지도를 누르거나 길게 누르면 그 자리에 웨이포인트를 만든다 (가까운 웨이포인트를 누르면 수정)
 *  - 강조색 테두리 = 문 버튼이 누를 문이나 NPC (손이 닿는 것 가운데 하나)
 * 폰 잠수는 연결([SessionHub.live])에서 바로 읽고, 클라우드 잠수는 [CloudMap] 이 받아 온 것을 그린다.
 * [expectMenu] = NPC 를 눌러 열리는 메뉴를 창으로 바로 보여 달라 (누르지 못했으면 false 로 없던 일로)
 */
class MapPanel(private val activity: Activity, private val ui: Ui, private val serverId: String, private val expectMenu: (Boolean) -> Unit) : LinearLayout(activity) {

    private val p = ui.p
    private val store = Store(activity)
    /** 그릴 때마다 저장소를 읽지 않도록 들고 있는 웨이포인트 목록과, 그것을 읽은 때([Store.waypointEdits]) */
    private var wps: List<Waypoint> = store.waypoints(serverId)
    private var wpsAt = Store.waypointEdits
    val mapView = MinimapView()
    private val cloud = CloudMap(serverId) { mapView.invalidate() }
    private val remote: Boolean get() = SessionHub.isRemote(serverId)
    private val coords: TextView
    private val sneakButton: Button
    /** 웅크리기 버튼에 지금 보이는 상태 */
    private var sneakShown = false
    private val doorButton: Button
    /** 문 버튼에 지금 보이는 글자 (null = 손이 닿는 것이 없어 흐리게) */
    private var doorShown: String? = ""
    /** 문 버튼이 누를 NPC (null = 문) */
    private var npcShown: NpcRef? = null
    private var mask = 0

    init {
        orientation = VERTICAL
        val mapCard = ui.card().apply { setPadding(ui.dp(8) + ui.cardPad, ui.dp(8) + ui.cardPad, ui.dp(8) + ui.cardPad, ui.dp(8) + ui.cardPad) }
        mapCard.addView(mapView, ui.lp(Ui.MATCH, 0, 1f))
        val infoRow = ui.horizontal().apply { setPadding(ui.dp(4), ui.dp(6), 0, 0); gravity = Gravity.CENTER_VERTICAL }
        // 움직일 때마다 글씨가 바뀌므로 흐르는 글씨(마키)로 두면 매번 처음으로 돌아간다 → 두 줄로 나눠 그대로 보여 준다
        coords = ui.text("", 13f, p.muted).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        infoRow.addView(coords, ui.lp(0, Ui.WRAP, 1f))
        infoRow.addView(ui.button("−", "plain") { mapView.zoom(-1) }, ui.lp(ui.dp(44), ui.dp(38)))
        infoRow.addView(ui.button("+", "plain") { mapView.zoom(+1) }, ui.lp(ui.dp(44), ui.dp(38)).apply { leftMargin = ui.dp(6) })
        mapCard.addView(infoRow, ui.lp())
        val wpRow = ui.horizontal().apply { setPadding(0, ui.dp(6), 0, 0) }
        wpRow.addView(ui.fit(ui.button(tr("+ 웨이포인트", "+ Waypoint"), "primary") { openWaypointDialog(null, null) }), ui.lp(0, ui.dp(40), 1f))
        wpRow.addView(ui.fit(ui.button(tr("웨이포인트 목록", "Waypoints"), "plain") { openWaypointList() }), ui.lp(0, ui.dp(40), 1f).apply { leftMargin = ui.dp(6) })
        mapCard.addView(wpRow, ui.lp())
        addView(mapCard, ui.lp(Ui.MATCH, 0, 1f))

        // 이동: 왼쪽 조이스틱(누른 채 끌면 그 방향으로 걷기, 위 = 북쪽) + 오른쪽 점프, 그 아래 웅크리기·문 버튼 나란히
        val pad = ui.card().apply { setPadding(ui.dp(12) + ui.cardPad, ui.dp(10) + ui.cardPad, ui.dp(12) + ui.cardPad, ui.dp(10) + ui.cardPad) }
        val grid = ui.horizontal().apply { gravity = Gravity.CENTER_VERTICAL }
        grid.addView(Joystick(), ui.lp(ui.dp(150), ui.dp(150)))
        val right = ui.vertical().apply { gravity = Gravity.CENTER }
        right.addView(JumpButton(), ui.lp(ui.dp(88), ui.dp(88)))
        // 웅크리기는 누르고 있는 것이 아니라 눌러서 켜고 끈다 (한 손으로 조이스틱을 잡은 채로도 쓸 수 있게)
        sneakButton = ui.button(tr("웅크리기", "Sneak"), "plain") {
            if (remote) {
                cloud.toggleSneak()
                showSneak(cloud.sneaking)
            } else {
                SessionHub.setSneak(serverId, !sneakShown)
                showSneak(SessionHub.sneaking(serverId))
            }
        }
        // 문·NPC: 손이 닿는(서바이벌 리치) 것 가운데 하나를 우클릭한다. 대상은 지도를 그릴 때마다 다시 본다.
        // 웅크리기 옆에 반씩 나란히 둔다 — 한 줄을 더 쓰면 폰에서 지도가 그만큼 작아진다
        doorButton = ui.button("", "plain") { press() }
        val buttons = ui.horizontal()
        buttons.addView(ui.fit(sneakButton), ui.lp(0, ui.dp(40), 1f))
        buttons.addView(ui.fit(doorButton), ui.lp(0, ui.dp(40), 1f).apply { leftMargin = ui.dp(6) })
        right.addView(buttons, ui.lp().apply { topMargin = ui.dp(8); leftMargin = ui.dp(12); rightMargin = ui.dp(12) })
        showDoor(null)
        grid.addView(right, ui.lp(0, Ui.WRAP, 1f))
        pad.addView(grid)
        pad.addView(ui.hint(tr("조이스틱을 누른 채 끌면 그 방향으로 걷습니다 (위 = 북쪽, 지도와 같음). 0.6칸 이하 턱은 자동으로 올라가고, 웅크리기를 켜면 천천히 걸으며 모서리에서 떨어지지 않습니다. 문 버튼은 손이 닿는 문이나 NPC(지도에 테두리)를 우클릭합니다. 아이템 사용은 인벤 탭에서 합니다.", "Hold and drag the joystick to walk that way (up = north, same as the map). Steps of 0.6 blocks or less are climbed automatically; with Sneak on you walk slowly and don't fall off edges. The door button right-clicks the door or NPC within reach (outlined on the map). Use items in the Inventory tab.")))
        addView(pad, ui.lp().apply { topMargin = ui.dp(8) })
    }

    /**
     * 웅크리기 버튼을 실제 상태에 맞춘다: 꺼짐 = "웅크리기", 켜짐 = 강조색 "웅크리는 중".
     * 죽거나 다시 접속하면 꺼지고, 머리 위가 막혀 있으면 끄려 해도 켜진 채라서 지도를 그릴 때마다 다시 본다.
     */
    private fun showSneak(on: Boolean) {
        if (on == sneakShown) return
        sneakShown = on
        sneakButton.text = if (on) tr("웅크리는 중", "Sneaking") else tr("웅크리기", "Sneak")
        ui.style(sneakButton, if (on) "primary" else "plain")
    }

    /**
     * 문 버튼을 지금 누를 것에 맞춘다: [npc] 가 있으면 "NPC 누르기", 나무·구리 문 "문 열기"·"문 닫기", 철문 "철문 열기"·"철문 닫기"
     * ([kind] 는 클라우드의 문 소식과 같은 이름). 손이 닿는 것이 없거나 접속 전이면 흐린 "문 · NPC"(누를 수 없음)
     */
    private fun showDoor(kind: String?, npc: NpcRef? = null) {
        npcShown = npc
        val label = if (npc != null) tr("NPC 누르기", "Use NPC") else when (kind) {
            "open" -> tr("문 열기", "Open door")
            "close" -> tr("문 닫기", "Close door")
            "ironOpen" -> tr("철문 열기", "Open iron door")
            "ironClose" -> tr("철문 닫기", "Close iron door")
            else -> null
        }
        if (label == doorShown) return
        doorShown = label
        doorButton.text = label ?: tr("문 · NPC", "Door · NPC")
        doorButton.isEnabled = label != null
        doorButton.alpha = if (label != null) 1f else 0.4f
    }

    private fun kindOf(aim: DoorAim?): String? = aim?.door?.let { if (it.byHand) (if (it.open) "close" else "open") else if (it.open) "ironClose" else "ironOpen" }

    /** 문 버튼: 지금 버튼에 적힌 것을 누른다 */
    private fun press() {
        val npc = npcShown
        if (npc != null) pressNpc(npc) else pressDoor()
    }

    /** NPC 우클릭 (무슨 일이 일어날지는 서버가 정함). 그것이 연 메뉴는 창으로 바로 보인다 */
    private fun pressNpc(npc: NpcRef) {
        expectMenu(true) // 메뉴가 답보다 먼저 올 수 있어서 누르기 전에
        if (remote) cloud.pressNpc(npc.id) { r, failed -> npcPressed(npc, r, failed) }
        else SessionHub.useNpc(serverId, npc.id) { npcPressed(npc, it.name, null) }
    }

    /** [r] = 엔진 [NpcUse] 의 이름 (클라우드는 + NOT_ONLINE·NO_ANSWER), [failed] = 보내지 못한 까닭 */
    private fun npcPressed(npc: NpcRef, r: String?, failed: String?) {
        if (r != NpcUse.SENT.name && r != NpcUse.BUSY.name) expectMenu(false) // BUSY 면 앞의 누르기가 곧 메뉴를 연다
        val s = failed ?: when (r) {
            null -> null
            NpcUse.SENT.name -> tr("${npc.name} — 눌렀습니다", "${npc.name} — clicked")
            NpcUse.NO_NPC.name -> tr("손이 닿는 곳에 NPC가 없습니다", "No NPC within reach")
            NpcUse.MOVED.name -> tr("NPC가 움직여서 누르지 못했습니다", "The NPC moved — couldn't click it")
            else -> refusal(r)
        }
        s?.let { Toast.makeText(activity, it, Toast.LENGTH_SHORT).show() }
    }

    /** 문 우클릭: 보내지 않았으면 이유를 알리고, 보냈으면 1.5초 뒤 문이 그대로인지 본다 (열지 말지는 서버가 정함. 클라우드 잠수면 클라우드가 봐 준다) */
    private fun pressDoor() {
        if (remote) return cloud.pressDoor { r, failed -> (failed ?: r?.let(::doorText))?.let { Toast.makeText(activity, it, Toast.LENGTH_LONG).show() } }
        val pressedAt = System.currentTimeMillis()
        val r = SessionHub.useDoor(serverId)
        if (r.result == DoorUse.SENT) r.target?.let { checkDoorLater(it, pressedAt) }
        doorText(r.result)?.let { Toast.makeText(activity, it, Toast.LENGTH_SHORT).show() }
    }

    /** 문을 누르지 않은 까닭 */
    private fun doorText(r: DoorUse): String? = when (r) {
        DoorUse.SENT -> null
        DoorUse.BUSY -> null // 연달아 누름: 앞의 누르기가 끝나기 전에는 조용히 넘긴다
        DoorUse.NOT_READY -> tr("아직 주변 정보를 받는 중입니다", "Still loading the surroundings")
        DoorUse.MENU_OPEN -> tr("서버 메뉴가 열려 있어 누를 수 없습니다", "Can't click while a server menu is open")
        DoorUse.NO_DOOR -> tr("손이 닿는 곳에 문이나 NPC가 없습니다", "No door or NPC within reach")
        DoorUse.SNEAK_OFFHAND -> tr("웅크린 채 왼손에 아이템이 있으면 문 대신 그 아이템이 쓰여서 누르지 않았습니다",
            "While sneaking with an item in your off hand, the item would be used instead, so the door wasn't clicked")
        DoorUse.NO_EMPTY_SLOT -> tr("핫바와 가방에 빈칸이 없어 누르지 않았습니다 (손에 든 아이템이 대신 쓰이지 않게 빈손으로 누릅니다)",
            "No empty slot in your hotbar or backpack, so the door wasn't clicked (it's clicked with an empty hand so your held item isn't used)")
        DoorUse.MOVING -> tr("핫바가 가득이라 손에 든 아이템을 가방에 잠깐 넣고 누릅니다 — 멈춘 뒤에 다시 눌러 주세요",
            "Your hotbar is full, so the held item goes into the backpack for a moment — stop walking and press again")
        DoorUse.NO_EMPTY_HOTBAR -> tr("이 서버(1.16 이하)에서는 핫바에 빈칸이 있어야 누를 수 있습니다 (손에 든 아이템이 대신 쓰이지 않게 빈손으로 누릅니다)",
            "On this server (1.16 or older) you need an empty hotbar slot (the door is clicked with an empty hand so your held item isn't used)")
    }

    /** 클라우드가 문을 누른 결과 (1.5초 뒤 확인까지 한 것) */
    private fun doorText(r: CloudClient.Door): String? = when (r.result) {
        "SENT" -> when (r.check) {
            "stash_failed" -> stashFailed()
            "not_closed" -> doorStuck(wasOpen = true, iron = r.iron)
            "not_opened" -> doorStuck(wasOpen = false, iron = r.iron)
            else -> null
        }
        else -> refusal(r.result)
    }

    /** 누르지 않은 까닭을 이름으로 (문과 NPC 가 같이 쓰는 것 + 클라우드의 NOT_ONLINE·NO_ANSWER) */
    private fun refusal(name: String): String? = when (name) {
        "NOT_ONLINE" -> tr("접속 중일 때만 쓸 수 있습니다", "Only available while connected")
        "NO_ANSWER" -> tr("서버가 답하지 않았습니다", "The server didn't answer")
        else -> DoorUse.values().firstOrNull { it.name == name }?.let(::doorText)
    }

    private fun stashFailed() = tr("손에 든 아이템을 가방으로 옮기지 못해 누르지 않았어요 (서버가 막았거나 답이 없음) — 핫바 한 칸을 비우면 누를 수 있어요",
        "Couldn't move the held item into the backpack, so the door wasn't clicked (blocked or no answer) — free a hotbar slot")

    private fun doorStuck(wasOpen: Boolean, iron: Boolean): String {
        val base = if (wasOpen) tr("문이 닫히지 않았어요 — 서버가 막았을 수 있어요", "The door didn't close — the server may have blocked it")
        else tr("문이 열리지 않았어요 — 서버가 막았을 수 있어요", "The door didn't open — the server may have blocked it")
        return base + if (iron) tr(" (철문은 서버가 허락할 때만 열려요)", " (iron doors only open when the server allows it)") else ""
    }

    /**
     * 누른 문이 1.5초 뒤에도 그대로면 알린다 (서버나 플러그인이 막았을 수 있음). 그 칸이 문이 아니게 됐으면 말하지 않는다.
     * 핫바가 가득이라 손의 아이템을 가방으로 옮기려다 못 해서 누르지 않았으면 그것을 알린다
     */
    private fun checkDoorLater(t: DoorAim, pressedAt: Long) {
        postDelayed({
            val conn = SessionHub.live(serverId) ?: return@postDelayed
            if (conn.doorStashFailedAt >= pressedAt) {
                Toast.makeText(activity, stashFailed(), Toast.LENGTH_LONG).show()
                return@postDelayed
            }
            val now = Doors.of(conn.world.stateAt(t.x, t.y, t.z)) ?: return@postDelayed
            if (now.open != t.door.open) return@postDelayed
            Toast.makeText(activity, doorStuck(t.door.open, iron = !t.door.byHand), Toast.LENGTH_LONG).show()
        }, 1500)
    }

    /** 페이지를 벗어나거나 화면이 꺼질 때 멈춘다 (웅크리기는 그대로 둔다 — 다른 탭으로 가도 유지) */
    fun stopMoving() {
        jump(false)
        stick(0f, 0f)
    }

    // 떼는 것은 양쪽에 다 알린다 — 누르는 사이에 폰 잠수와 클라우드 잠수가 바뀌어도 계속 걷지 않게

    /** 조이스틱의 동쪽·남쪽 성분 (-1~1) */
    private fun stick(east: Float, south: Float) {
        val off = east == 0f && south == 0f
        if (off || !remote) SessionHub.setStick(serverId, east, south)
        if (off || remote) cloud.stick(east, south)
    }

    private fun jump(on: Boolean) {
        mask = if (on) 16 else 0
        if (!on || !remote) SessionHub.setMovement(serverId, mask)
        if (!on || remote) cloud.jump(on)
    }

    /**
     * 조이스틱: 가운데에서 손가락까지의 방향으로 걷는다 (위 = 북쪽, 오른쪽 = 동쪽).
     * 가운데 근처(반지름의 20%)는 멈춤. 페이지 넘기기 동작이 끼어들지 않게 누르는 동안 부모의 터치 가로채기를 막는다.
     */
    @SuppressLint("ClickableViewAccessibility")
    private inner class Joystick : View(this@MapPanel.context) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private var kx = 0f
        private var ky = 0f
        private var active = false

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            val cx = width / 2f
            val cy = height / 2f
            val r = minOf(width, height) / 2f - ui.dp(22)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    active = true
                    var dx = ev.x - cx
                    var dy = ev.y - cy
                    val len = kotlin.math.hypot(dx, dy)
                    if (len > r) { dx = dx / len * r; dy = dy / len * r }
                    kx = dx; ky = dy
                    if (len < r * 0.2f) stick(0f, 0f) else stick(dx / r, dy / r) // 화면 아래 = 남쪽(+Z)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    active = false
                    kx = 0f; ky = 0f
                    stick(0f, 0f)
                }
            }
            invalidate()
            return true
        }

        override fun onDetachedFromWindow() {
            stick(0f, 0f)
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val outer = minOf(width, height) / 2f - ui.dp(2)
            fill.color = p.input
            canvas.drawCircle(cx, cy, outer, fill)
            if (p.stroke != 0) {
                fill.style = Paint.Style.STROKE; fill.strokeWidth = ui.dp(2).toFloat(); fill.color = p.stroke
                canvas.drawCircle(cx, cy, outer, fill)
                fill.style = Paint.Style.FILL
            }
            // 손잡이
            fill.color = if (active) p.accent else p.muted
            canvas.drawCircle(cx + kx, cy + ky, ui.dp(26).toFloat(), fill)
        }
    }

    /** 점프: 조이스틱과 같은 모양의 둥근 버튼에 위쪽 꺾쇠. 누르고 있는 동안 점프 */
    @SuppressLint("ClickableViewAccessibility")
    private inner class JumpButton : View(this@MapPanel.context) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val arrow = Path()
        private var pressed = false

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> pressed = true
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> pressed = false
                else -> return true
            }
            jump(pressed)
            invalidate()
            return true
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val r = minOf(width, height) / 2f - ui.dp(2)
            fill.color = if (pressed) p.accent else p.input
            canvas.drawCircle(cx, cy, r, fill)
            if (p.stroke != 0) {
                fill.style = Paint.Style.STROKE; fill.strokeWidth = ui.dp(2).toFloat(); fill.color = p.stroke
                canvas.drawCircle(cx, cy, r, fill)
                fill.style = Paint.Style.FILL
            }
            // 위쪽 꺾쇠 두 개 (점프)
            line.color = if (pressed) p.onAccent else p.text
            line.strokeWidth = ui.dp(4).toFloat()
            val w = r * 0.38f
            val h = r * 0.22f
            arrow.reset()
            for (dy in floatArrayOf(-r * 0.12f, r * 0.2f)) {
                arrow.moveTo(cx - w, cy + dy + h / 2)
                arrow.lineTo(cx, cy + dy - h / 2)
                arrow.lineTo(cx + w, cy + dy + h / 2)
            }
            canvas.drawPath(arrow, line)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        CloudHub.listen(cloud)
    }

    override fun onDetachedFromWindow() {
        stopMoving()
        cloud.leave()
        CloudHub.unlisten(cloud)
        super.onDetachedFromWindow()
    }

    /** 화면이 꺼지거나 앱이 뒤로 감: 클라우드 잠수는 이 화면이 걷게 하는 것이라 바로 멈춘다 */
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != VISIBLE) cloud.leave()
    }

    // ------------------------------------------------------------ 웨이포인트

    /** 지도에 보이는 내 자리와 월드. 접속 중이 아니면 null */
    private fun here(): Wire.Pos? =
        if (remote) cloud.place() else SessionHub.live(serverId)?.let { Wire.Pos(it.currentX, it.currentY, it.currentZ, it.worldName) }

    /** [existing] 가 있으면 수정, 없으면 새로 만들기. [at] = 처음 채울 좌표 (없으면 내 위치) */
    private fun openWaypointDialog(existing: Waypoint?, at: IntArray?) {
        val me = here()
        val start = at ?: me?.let { intArrayOf(floor(it.x).toInt(), floor(it.y).toInt(), floor(it.z).toInt()) } ?: intArrayOf(0, 64, 0)
        val box = ui.vertical().apply { setPadding(ui.dp(20), ui.dp(4), ui.dp(20), ui.dp(4)) }
        fun label(s: String) = ui.text(s, 12f, p.muted).apply { setPadding(0, ui.dp(8), 0, ui.dp(2)) }

        box.addView(label(tr("이름", "Name")))
        val nameIn = ui.input(tr("예: 집, 광산 입구", "e.g. Home, Mine entrance")).apply { setText(existing?.name ?: tr("웨이포인트 ${store.waypoints(serverId).size + 1}", "Waypoint ${store.waypoints(serverId).size + 1}")) }
        box.addView(nameIn, ui.lp())
        box.addView(label(tr("월드 (멀티버스 등 월드가 여러 개인 서버 구분용)", "World (to tell worlds apart on multi-world servers)")))
        val worldIn = ui.input(tr("예: minecraft:overworld", "e.g. minecraft:overworld")).apply { setText(existing?.world ?: me?.world.orEmpty()) }
        box.addView(worldIn, ui.lp())
        box.addView(label(tr("좌표 X / Y / Z", "Coordinates X / Y / Z")))
        val xyz = ui.horizontal()
        fun numIn(v: Int) = ui.input("0").apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
            setText(v.toString())
        }
        val xIn = numIn(existing?.x ?: start[0])
        val yIn = numIn(existing?.y ?: start[1])
        val zIn = numIn(existing?.z ?: start[2])
        xyz.addView(xIn, ui.lp(0, Ui.WRAP, 1f))
        xyz.addView(yIn, ui.lp(0, Ui.WRAP, 1f).apply { leftMargin = ui.dp(6) })
        xyz.addView(zIn, ui.lp(0, Ui.WRAP, 1f).apply { leftMargin = ui.dp(6) })
        box.addView(xyz, ui.lp())
        if (me != null) {
            box.addView(ui.button(tr("지금 내 위치로", "Use my position"), "ghost") {
                val now = here() ?: me
                xIn.setText(floor(now.x).toInt().toString())
                yIn.setText(floor(now.y).toInt().toString())
                zIn.setText(floor(now.z).toInt().toString())
                worldIn.setText(now.world)
            }, ui.lp(Ui.WRAP, ui.dp(36)))
        }
        box.addView(label(tr("색", "Color")))
        var color = existing?.color ?: COLORS[store.waypoints(serverId).size % COLORS.size]
        val colorRow = ui.horizontal()
        val swatches = ArrayList<View>()
        fun refreshSwatches() {
            swatches.forEachIndexed { i, v ->
                v.background = ui.rounded(COLORS[i], 20).apply { if (COLORS[i] == color) setStroke(ui.dp(3), p.text) }
            }
        }
        for (c in COLORS) {
            val v = View(activity)
            v.setOnClickListener { color = c; refreshSwatches() }
            swatches.add(v)
            colorRow.addView(v, ui.lp(ui.dp(32), ui.dp(32)).apply { rightMargin = ui.dp(6) })
        }
        refreshSwatches()
        box.addView(colorRow, ui.lp().apply { bottomMargin = ui.dp(8) })

        val b = AlertDialog.Builder(activity)
            .setTitle(if (existing == null) tr("웨이포인트 만들기", "New waypoint") else tr("웨이포인트 수정", "Edit waypoint"))
            .setView(ScrollView(activity).apply { addView(box) })
            .setPositiveButton(tr("저장", "Save")) { _, _ ->
                val x = xIn.text.toString().toIntOrNull()
                val y = yIn.text.toString().toIntOrNull()
                val z = zIn.text.toString().toIntOrNull()
                if (x == null || y == null || z == null) {
                    Toast.makeText(activity, tr("좌표를 숫자로 입력해 주세요", "Please enter numbers for the coordinates"), Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val name = nameIn.text.toString().trim().ifBlank { tr("웨이포인트", "Waypoint") }.take(30)
                val wp = existing?.copy(name = name, world = worldIn.text.toString().trim(), x = x, y = y, z = z, color = color)
                    ?: Waypoint(name = name, world = worldIn.text.toString().trim(), x = x, y = y, z = z, color = color)
                CloudHub.saveWaypoint(serverId, wp)
                mapView.invalidate()
            }
            .setNegativeButton(tr("취소", "Cancel"), null)
        if (existing != null) {
            b.setNeutralButton(tr("삭제", "Delete")) { _, _ ->
                CloudHub.deleteWaypoint(serverId, existing.id)
                mapView.invalidate()
            }
        }
        b.show()
    }

    private fun openWaypointList() {
        val list = store.waypoints(serverId)
        if (list.isEmpty()) {
            Toast.makeText(activity, tr("웨이포인트가 없습니다. 지도를 누르거나 + 웨이포인트로 만드세요", "No waypoints. Tap the map or use + Waypoint to create one"), Toast.LENGTH_LONG).show()
            return
        }
        val me = here()
        val world = me?.world.orEmpty()
        val box = ui.vertical().apply { setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(8)) }
        var dialog: AlertDialog? = null
        for (wp in list.sortedWith(compareBy({ it.world != world }, { it.name }))) {
            val row = ui.horizontal().apply {
                gravity = Gravity.CENTER_VERTICAL
                background = ui.rounded(p.input, 10)
                setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8))
                isClickable = true
            }
            row.addView(View(activity).apply { background = ui.rounded(wp.color, 8) }, ui.lp(ui.dp(16), ui.dp(16)).apply { rightMargin = ui.dp(10) })
            val texts = ui.vertical()
            texts.addView(ui.marquee(ui.text(wp.name, 15f, bold = true)))
            val dist = if (me != null && (wp.world == world || wp.world.isBlank())) " · ${hypot(wp.x - me.x, wp.z - me.z).toInt()}m" else ""
            texts.addView(ui.marquee(ui.text("${wp.x}, ${wp.y}, ${wp.z} · ${wp.world.ifBlank { tr("월드 미지정", "No world") }}$dist", 12f, p.muted)))
            row.addView(texts, ui.lp(0, Ui.WRAP, 1f))
            row.setOnClickListener {
                dialog?.dismiss()
                openWaypointDialog(wp, null)
            }
            box.addView(row, ui.lp().apply { topMargin = ui.dp(6) })
        }
        dialog = AlertDialog.Builder(activity)
            .setTitle(tr("웨이포인트 (${list.size}개)", "Waypoints (${list.size})"))
            .setView(ScrollView(activity).apply { addView(box) })
            .setPositiveButton(tr("닫기", "Close"), null)
            .show()
    }

    // ------------------------------------------------------------ 지도

    inner class MinimapView : View(activity) {
        private var cell = ui.dp(6).toFloat() // 블록 한 칸 크기
        private val fill = Paint()
        private val bmpPaint = Paint().apply { isFilterBitmap = false }
        private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = ui.dp(11).toFloat(); typeface = Typeface.DEFAULT_BOLD }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ui.dp(2).toFloat() }
        private val arrow = Path()
        private val diamond = Path()
        private val rect = RectF()
        private val colGap = if (p.dark) 0xFF101720.toInt() else 0xFFE9EEF4.toInt()
        private val colOther = 0xFF4DABF7.toInt()
        private val colNpc = 0xFFFF922B.toInt()

        // 위에서 본 색을 1블록 = 1픽셀 비트맵으로 만들어 두고 확대해서 그린다
        private var bmp: Bitmap? = null
        private var tops = IntArray(0)
        private var bmpX0 = 0
        private var bmpZ0 = 0
        private var bmpSize = 0
        private var bmpFeet = Int.MIN_VALUE
        private var bmpVersion = -1L
        /** 무엇으로 만든 그림인지: 폰 잠수는 [World], 클라우드 잠수는 [MapImage] */
        private var bmpOf: Any? = null
        private var bmpBuiltAt = 0L

        /** 다음에 그릴 때를 하나만 잡아 둔다 (그릴 때마다 새로 잡으면 다른 까닭으로 그린 만큼 쌓여 쉬지 않고 그리게 된다) */
        private val redraw = Runnable { invalidate() }

        private fun again(ms: Long) {
            removeCallbacks(redraw)
            postDelayed(redraw, ms)
        }

        /** 접속자의 이름 (목록이 그대로면 다시 만들지 않는다) */
        private var names: Map<String, String> = emptyMap()
        private var namesOf: PlayerList? = null

        private val gestures = GestureDetector(activity, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                tapAt(e.x, e.y)
                return true
            }
            override fun onLongPress(e: MotionEvent) {
                performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                tapAt(e.x, e.y)
            }
        })

        /** ChatPanel 이 좌우 넘기기와 같이 쓰도록 터치를 넘겨준다 */
        fun touch(ev: MotionEvent) = gestures.onTouchEvent(ev)

        fun zoom(dir: Int) {
            cell = (cell + dir * ui.dp(2)).coerceIn(ui.dp(2).toFloat(), ui.dp(16).toFloat())
            invalidate()
        }

        private fun tapAt(tx: Float, ty: Float) {
            val me = here()
            if (me == null) {
                openWaypointDialog(null, null)
                return
            }
            val px = me.x
            val pz = me.z
            val cx = width / 2f
            val cy = height / 2f
            // 가까운 웨이포인트를 눌렀으면 수정
            val world = me.world
            val near = wps.filter { it.world == world || it.world.isBlank() }.minByOrNull {
                val sx = cx + ((it.x + 0.5 - px).toFloat()) * cell
                val sy = cy + ((it.z + 0.5 - pz).toFloat()) * cell
                hypot(sx - tx, sy - ty)
            }
            if (near != null) {
                val sx = cx + ((near.x + 0.5 - px).toFloat()) * cell
                val sy = cy + ((near.z + 0.5 - pz).toFloat()) * cell
                if (hypot(sx - tx, sy - ty) < ui.dp(22)) {
                    openWaypointDialog(near, null)
                    return
                }
            }
            val bx = floor(px + (tx - cx) / cell).toInt()
            val bz = floor(pz + (ty - cy) / cell).toInt()
            val i = bx - bmpX0
            val j = bz - bmpZ0
            val y = if (i in 0 until bmpSize && j in 0 until bmpSize && tops[j * bmpSize + i] != Int.MIN_VALUE) tops[j * bmpSize + i] + 1 else floor(me.y).toInt()
            openWaypointDialog(null, intArrayOf(bx, y, bz))
        }

        /** 백그라운드에서 만든 지도 한 장 (메인 스레드에서 비트맵에 옮긴다) */
        private inner class Built(
            val pixels: IntArray, val tops: IntArray, val size: Int,
            val x0: Int, val z0: Int, val feet: Int, val version: Long, val world: World,
        )

        /** 지금 백그라운드에서 만드는 중인지 (한 번에 하나만) */
        private var building = false

        /**
         * 지도 비트맵을 백그라운드 스레드에서 다시 만든다. 반경이 크면(최대 325×325칸 × 높이 수십 칸) 수백만 번 블록을 읽어서
         * 메인 스레드에서 하면 걸을 때마다 버벅이거나 "응답 없음" 이 뜰 수 있다. 만드는 동안은 이전 비트맵을 제자리에 그린다.
         */
        private fun requestRebuild(world: World, bx0: Int, bz0: Int, feet: Int, radius: Int) {
            if (building) return
            building = true
            // 만드는 도중에 청크가 바뀌면 다음 그리기에서 다시 만들도록 시작 전에 버전을 읽어 둔다
            val version = world.version
            MAP_BUILDER.execute {
                val built = try {
                    build(world, bx0, bz0, feet, radius, version)
                } catch (t: Throwable) {
                    SessionHub.log.w("지도 만들기 실패", t)
                    null
                }
                post {
                    building = false
                    if (built != null) apply(built)
                    invalidate()
                }
            }
        }

        private fun apply(b: Built) {
            put(b.pixels, b.tops, b.size, b.x0, b.z0, b.world)
            bmpFeet = b.feet
            bmpVersion = b.version
            bmpBuiltAt = System.currentTimeMillis()
        }

        private fun put(pixels: IntArray, tops: IntArray, size: Int, x0: Int, z0: Int, of: Any) {
            if (bmp == null || bmpSize != size) {
                bmp?.recycle()
                bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                bmpSize = size
            }
            bmp!!.setPixels(pixels, 0, size, 0, 0, size, size)
            this.tops = tops
            bmpX0 = x0
            bmpZ0 = z0
            bmpOf = of
        }

        /** 백그라운드 스레드에서 실행 (뷰의 필드는 건드리지 않는다) */
        private fun build(world: World, bx0: Int, bz0: Int, feet: Int, radius: Int, version: Long): Built {
            val size = radius * 2 + 1
            val pixels = IntArray(size * size)
            val tops = IntArray(size * size)
            val x0 = bx0 - radius
            val z0 = bz0 - radius
            // 밖에 있으면(머리 위가 뚫려 있으면) 나무 같은 높은 것도 보이게 위에서부터, 안이면 지붕을 건너뛰게 머리 높이부터
            var outdoors = true
            for (yy in feet + 2..feet + 24) {
                val st = world.stateAt(bx0, yy, bz0)
                if (st > 0 && BlockColors.of(st) != 0) { outdoors = false; break }
            }
            val startY = if (outdoors) feet + 24 else feet + 2
            for (j in 0 until size) {
                for (i in 0 until size) {
                    val bx = x0 + i
                    val bz = z0 + j
                    var color = 0
                    var top = Int.MIN_VALUE
                    // 위에서 아래로 내려가며 처음 보이는 블록
                    var y = startY
                    val bottom = feet - 40
                    while (y >= bottom) {
                        val s = world.stateAt(bx, y, bz)
                        if (s < 0) break // 아직 안 받은 청크
                        val c = BlockColors.of(s)
                        if (c != 0) {
                            color = shade(c, y - feet)
                            top = y
                            break
                        }
                        y--
                    }
                    pixels[j * size + i] = color
                    tops[j * size + i] = top
                }
            }
            return Built(pixels, tops, size, x0, z0, feet, version, world)
        }

        /** 발밑(-1)이 기본 밝기. 벽(발 높이 이상)은 밝게, 낮은 곳은 어둡게 */
        private fun shade(c: Int, dy: Int): Int {
            val f = if (dy >= 0) 1.3f else max(0.4f, 1f - 0.07f * (-1 - dy))
            val r = min(255, (Color.red(c) * f).toInt())
            val g = min(255, (Color.green(c) * f).toInt())
            val b = min(255, (Color.blue(c) * f).toInt())
            return Color.rgb(r, g, b)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            canvas.drawColor(colGap)
            if (wpsAt != Store.waypointEdits) {
                wpsAt = Store.waypointEdits
                wps = store.waypoints(serverId)
            }
            if (remote) drawCloud(canvas) else drawPhone(canvas)
        }

        /** 지도 대신, 또는 지도의 아래쪽에 겹쳐 보이는 안내 한 줄 */
        private fun message(canvas: Canvas, s: String, y: Float) {
            text.color = p.muted
            text.textAlign = Paint.Align.CENTER
            canvas.drawText(TextUtils.ellipsize(s, text, width - ui.dp(16).toFloat(), TextUtils.TruncateAt.END).toString(), width / 2f, y, text)
        }

        private fun nothing(canvas: Canvas, s: String) {
            message(canvas, s, height / 2f)
            coords.setTextIfChanged("")
            showDoor(null)
        }

        /** 클라우드 잠수: 지형은 1초마다 받고, 움직이는 것이 있는 동안은 그림마다 이어 그린다 */
        private fun drawCloud(canvas: Canvas) {
            val f = cloud.frame(ceil(max(width, height) / 2 / cell).toInt())
            showSneak(cloud.sneaking)
            if (f == null) {
                nothing(canvas, when {
                    !cloud.online -> tr("접속하면 지도가 보입니다", "Connect to see the map")
                    else -> cloud.trouble ?: tr("주변 지형을 받는 중…", "Receiving terrain…")
                })
                again(250)
                return
            }
            val img = cloud.image
            // 다른 월드의 지형은 그리지 않는다 — 월드를 옮긴 직후
            if (img != null && img.grid.world == f.me.world) {
                if (bmpOf !== img) put(img.pixels, img.tops, img.grid.size, img.grid.x0, img.grid.z0, img)
                drawTerrain(canvas, f.me)
            }
            val door = cloud.door
            val npc = cloud.npc
            showDoor(door, npc)
            val v = cloud.view
            // 월드를 막 옮겼으면 옛 월드의 NPC 는 그리지 않는다
            val npcs = v?.npcs?.takeIf { v.world == f.me.world } ?: emptyList()
            drawOver(canvas, f.me, v?.doorX.takeIf { door != null && npc == null }, v?.doorZ, npcs, npc?.id, f.players, f.yaw)
            cloud.trouble?.let { message(canvas, it, height - ui.dp(8).toFloat()) }
            if (f.moving) postInvalidateOnAnimation() else again(250)
        }

        private fun drawPhone(canvas: Canvas) {
            val conn = SessionHub.live(serverId)
            if (conn == null) {
                nothing(canvas, tr("접속하면 지도가 보입니다", "Connect to see the map"))
                showSneak(false)
                again(500)
                return
            }
            val w = width.toFloat()
            val h = height.toFloat()
            val world = conn.world
            val px = conn.currentX
            val py = conn.currentY
            val pz = conn.currentZ
            val feet = floor(py + 0.01).toInt()
            val bx0 = floor(px).toInt()
            val bz0 = floor(pz).toInt()
            val radius = (max(w, h) / 2 / cell).toInt().coerceIn(4, 160) + 2
            val now = System.currentTimeMillis()
            val stale = bmp == null || bmpSize != radius * 2 + 1 || bmpOf !== world ||
                abs(bx0 - (bmpX0 + bmpSize / 2)) > 0 || abs(bz0 - (bmpZ0 + bmpSize / 2)) > 0 || feet != bmpFeet ||
                (world.version != bmpVersion && now - bmpBuiltAt > 400)
            if (stale) requestRebuild(world, bx0, bz0, feet, radius)
            val me = Wire.Pos(px, py, pz, conn.worldName)
            drawTerrain(canvas, me)
            val door = conn.doorTarget()
            val npc = conn.npcTarget()?.npc
            showDoor(kindOf(door), npc?.let { NpcRef(it.id, it.name) })
            val npcs = world.npcs.near(px, py, pz).map { MapNpc(it.id, it.name, it.x, it.z) }
            // 다른 플레이어는 내 발 높이에서 위아래 5칸 안에 있는 사람만 (NPC 도 같음)
            val near = world.players.values.filter { abs(it.y - py) <= 5.0 }.map { CloudWalk.Dot(it.uuid.toString(), it.x, it.z) }
            drawOver(canvas, me, door?.x.takeIf { npc == null }, door?.z, npcs, npc?.id, near, conn.currentYaw.toDouble())
            showSneak(SessionHub.sneaking(serverId))
            again(100)
        }

        private fun drawTerrain(canvas: Canvas, me: Wire.Pos) {
            val b = bmp ?: return
            canvas.save()
            canvas.translate(width / 2f + ((bmpX0 - me.x).toFloat()) * cell, height / 2f + ((bmpZ0 - me.z).toFloat()) * cell)
            canvas.scale(cell, cell)
            canvas.drawBitmap(b, 0f, 0f, bmpPaint)
            canvas.restore()
        }

        /** 지형 위에: 누를 문([doorX], [doorZ]), 웨이포인트, NPC([npc] = 누를 것의 번호), 다른 플레이어, 나, 북쪽 표시. 그리고 지도 아래의 좌표 줄 */
        private fun drawOver(canvas: Canvas, me: Wire.Pos, doorX: Int?, doorZ: Int?, npcs: List<MapNpc>, npc: Int?, near: List<CloudWalk.Dot>, yaw: Double) {
            val w = width.toFloat()
            val h = height.toFloat()
            val cx = w / 2
            val cy = h / 2
            val px = me.x
            val pz = me.z

            // 문 버튼이 누를 문 — 강조색 테두리
            if (doorX != null && doorZ != null) {
                val sx = cx + ((doorX - px).toFloat()) * cell
                val sy = cy + ((doorZ - pz).toFloat()) * cell
                rect.set(sx, sy, sx + cell, sy + cell)
                stroke.color = p.accent
                canvas.drawRect(rect, stroke)
            }

            // 웨이포인트 (같은 월드만, 화면 밖이면 가장자리에 방향 표시)
            val worldName = me.world
            text.textAlign = Paint.Align.CENTER
            val edge = ui.dp(14).toFloat()
            for (wp in wps) {
                if (wp.world.isNotBlank() && worldName.isNotBlank() && wp.world != worldName) continue
                var sx = cx + ((wp.x + 0.5 - px).toFloat()) * cell
                var sy = cy + ((wp.z + 0.5 - pz).toFloat()) * cell
                val inside = sx in edge..(w - edge) && sy in edge..(h - edge)
                if (!inside) {
                    // 중심에서 그 방향으로 가장자리까지
                    val dx = sx - cx
                    val dy = sy - cy
                    val t = min((w / 2 - edge) / max(abs(dx), 0.001f), (h / 2 - edge) / max(abs(dy), 0.001f))
                    sx = cx + dx * t
                    sy = cy + dy * t
                }
                val r = if (inside) ui.dp(7).toFloat() else ui.dp(5).toFloat()
                diamond.reset()
                diamond.moveTo(sx, sy - r); diamond.lineTo(sx + r, sy); diamond.lineTo(sx, sy + r); diamond.lineTo(sx - r, sy); diamond.close()
                dot.color = wp.color
                canvas.drawPath(diamond, dot)
                stroke.color = Color.WHITE
                canvas.drawPath(diamond, stroke)
                val dist = hypot(wp.x + 0.5 - px, wp.z + 0.5 - pz).toInt()
                val label = if (inside) wp.name else "${wp.name} ${dist}m"
                text.color = if (p.dark) Color.WHITE else 0xFF1B2430.toInt()
                text.setShadowLayer(ui.dp(2).toFloat(), 0f, 0f, if (p.dark) Color.BLACK else Color.WHITE)
                val ly = if (sy - r - ui.dp(4) < edge) sy + r + ui.dp(12) else sy - r - ui.dp(4)
                canvas.drawText(label, sx.coerceIn(ui.dp(40).toFloat(), w - ui.dp(40)), ly, text)
                text.clearShadowLayer()
            }

            // NPC: 사람과 헷갈리지 않게 네모로. 버튼이 누를 것은 흰 테두리 밖에 강조색 테두리 하나 더 (웹 map.js 와 같은 모양)
            for (n in npcs) {
                val sx = cx + ((n.x - px).toFloat()) * cell
                val sy = cy + ((n.z - pz).toFloat()) * cell
                if (sx < -20 || sy < -20 || sx > w + 20 || sy > h + 20) continue
                val r = ui.dp(9) / 2f
                val edgeWidth = ui.dp(2).toFloat()
                rect.set(sx - r, sy - r, sx + r, sy + r)
                dot.color = colNpc
                canvas.drawRect(rect, dot)
                stroke.color = Color.WHITE
                canvas.drawRect(rect, stroke)
                if (n.id == npc) {
                    rect.inset(-edgeWidth, -edgeWidth)
                    stroke.color = p.accent
                    canvas.drawRect(rect, stroke)
                }
                text.color = colNpc
                text.setShadowLayer(edgeWidth, 0f, 0f, if (p.dark) Color.BLACK else Color.WHITE)
                canvas.drawText(n.name, sx, rect.top - ui.dp(4), text)
                text.clearShadowLayer()
            }

            // 다른 플레이어
            val list = SessionHub.players(serverId)
            if (namesOf !== list) {
                namesOf = list
                names = list.players.associateBy({ it.uuid.toString() }, { it.name })
            }
            for (e in near) {
                val sx = cx + ((e.x - px).toFloat()) * cell
                val sy = cy + ((e.z - pz).toFloat()) * cell
                if (sx < -20 || sy < -20 || sx > w + 20 || sy > h + 20) continue
                dot.color = colOther
                canvas.drawCircle(sx, sy, ui.dp(5).toFloat(), dot)
                stroke.color = Color.WHITE
                canvas.drawCircle(sx, sy, ui.dp(5).toFloat(), stroke)
                val label = names[e.uuid] ?: continue
                text.color = colOther
                text.setShadowLayer(ui.dp(2).toFloat(), 0f, 0f, if (p.dark) Color.BLACK else Color.WHITE)
                canvas.drawText(label, sx, sy - ui.dp(8), text)
                text.clearShadowLayer()
            }

            // 나 (바라보는 방향으로 향한 화살표)
            val yawRad = Math.toRadians(yaw)
            val fx = -sin(yawRad).toFloat()
            val fz = cos(yawRad).toFloat()
            val s = ui.dp(9).toFloat()
            arrow.reset()
            arrow.moveTo(cx + fx * s * 1.4f, cy + fz * s * 1.4f)
            arrow.lineTo(cx - fz * s * 0.8f - fx * s * 0.6f, cy + fx * s * 0.8f - fz * s * 0.6f)
            arrow.lineTo(cx + fz * s * 0.8f - fx * s * 0.6f, cy - fx * s * 0.8f - fz * s * 0.6f)
            arrow.close()
            dot.color = p.accent
            canvas.drawPath(arrow, dot)
            stroke.color = Color.BLACK
            canvas.drawPath(arrow, stroke)

            // 북쪽 표시
            text.color = p.text
            text.textAlign = Paint.Align.LEFT
            rect.set(ui.dp(6).toFloat(), ui.dp(6).toFloat(), ui.dp(30).toFloat(), ui.dp(28).toFloat())
            fill.color = p.card
            canvas.drawRoundRect(rect, ui.dp(6).toFloat(), ui.dp(6).toFloat(), fill)
            canvas.drawText("N ↑", ui.dp(9).toFloat(), ui.dp(22).toFloat(), text)

            val worldShort = worldName.removePrefix("minecraft:")
            coords.setTextIfChanged("X ${floor(px).toInt()}  Y ${floor(me.y).toInt()}  Z ${floor(pz).toInt()}\n" +
                (if (worldShort.isNotBlank()) "$worldShort  ·  " else "") + tr("주변 ${near.size}명", "${near.size} nearby"))
        }
    }

    companion object {
        /** 지도 비트맵을 만드는 스레드 하나 (모든 지도 화면이 같이 쓴다. 화면을 열 때마다 스레드가 늘지 않도록) */
        private val MAP_BUILDER = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "jamsuham-map").apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY
            }
        }

        val COLORS = intArrayOf(
            0xFFFF5252.toInt(), 0xFFFFA726.toInt(), 0xFFFFEB3B.toInt(), 0xFF66BB6A.toInt(),
            0xFF26C6DA.toInt(), 0xFF42A5F5.toInt(), 0xFFAB47BC.toInt(), 0xFFEC407A.toInt(),
        )
    }
}
