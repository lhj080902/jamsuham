package kr.jamsuham.core.world

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 1.21.4 문 블록 상태 → 문 정보. 자료는 tools/gen-doors.js 가 만든 resources 의 doors-1.21.4.txt
 * (줄마다 "첫 상태 번호 이름 hand|iron"). 문 하나의 상태 64개는
 * facing(4) × half(upper, lower) × hinge(left, right) × open(true, false) × powered(true, false) 순서다 (참이 먼저).
 */
object Doors {
    /** [byHand] 손으로 열리는 문(나무·구리). 철문은 false — 서버(잠금 플러그인 등)가 열어 줄 때만 열린다 */
    class Info(val byHand: Boolean, val open: Boolean, val upper: Boolean)

    private class Kind(val first: Int, val byHand: Boolean)

    private val table: Array<Kind> by lazy {
        try {
            Doors::class.java.getResourceAsStream("/jamsuham/doors-1.21.4.txt")!!.bufferedReader().useLines { lines ->
                lines.filter { it.isNotBlank() }.map { line ->
                    val p = line.trim().split(' ')
                    Kind(p[0].toInt(), p[2] == "hand")
                }.toList().toTypedArray()
            }
        } catch (t: Throwable) {
            emptyArray()
        }
    }

    /** 문이면 정보, 아니면(공기·청크 없음 포함) null */
    fun of(state: Int): Info? {
        if (state <= 0) return null
        for (k in table) {
            val i = state - k.first
            if (i in 0 until STATES) {
                // i = facing×16 + half×8 + hinge×4 + open×2 + powered — half 0 = 윗칸, open 0 = 열림
                return Info(k.byHand, open = (i shr 1) and 1 == 0, upper = (i shr 3) and 1 == 0)
            }
        }
        return null
    }

    /** 아는 문 종류 수 (1.21.4 = 21) */
    val kinds: Int get() = table.size

    val loaded: Boolean get() = table.isNotEmpty()

    private const val STATES = 64
}

/** 손이 닿는 것(문·NPC) 하나를 누르는 방법: [yaw] 로 고개를 돌리면 보이고, 눈에서 누르는 점까지 [distance] */
interface Aim {
    val yaw: Float
    val distance: Double
}

/** [yaw] 쪽을 보고 있을 때 [a] 를 [b] 보다 먼저 고를지: 바라보는 쪽(좌우 60도 안)에 있는 것 → 가까운 것 → 고개를 덜 돌리는 것 */
fun aimBefore(a: Aim, b: Aim, yaw: Float): Boolean {
    val ta = turn(a.yaw, yaw)
    val tb = turn(b.yaw, yaw)
    if ((ta <= FRONT) != (tb <= FRONT)) return ta <= FRONT
    if (abs(a.distance - b.distance) > TIE) return a.distance < b.distance
    return ta < tb
}

/** 바라보는 쪽으로 보는 각도 (정면에서 좌우로) */
private const val FRONT = 60f
/** 이만큼 안 차이 나면 거리가 같다고 보고 바라보는 방향으로 고른다 */
private const val TIE = 1e-4

/** [from] 에서 [to] 로 고개를 돌리는 각도 (0~180) */
private fun turn(to: Float, from: Float): Float = abs(((to - from) % 360f + 540f) % 360f - 180f)

/**
 * 손이 닿는 문 하나를 누르는 방법. [x]·[y]·[z] 누를 칸(문의 윗칸 또는 아랫칸), [face] 누르는 면(0 아래 1 위 2 북 3 남 4 서 5 동),
 * [hitX]·[hitY]·[hitZ] 누르는 점(월드 좌표, 그 칸의 문 상자 겉면 위), [yaw]·[pitch] 눈에서 그 점을 보는 방향
 * (실제 게임 방식: yaw 0 = 남쪽, pitch + = 아래), [distance] 눈에서 그 점까지.
 */
class DoorAim(
    val x: Int, val y: Int, val z: Int, val face: Int,
    val hitX: Double, val hitY: Double, val hitZ: Double,
    override val yaw: Float, val pitch: Float,
    val door: Doors.Info, override val distance: Double,
) : Aim

/**
 * 손이 닿는 문 고르기 (설계 6.2) — 실제 게임보다 멀리·벽 너머로 누르지 않게.
 * 문 상자마다 상자 가운데를 향한 광선이 상자에 들어가는 점을 누르고, 그 점이 멀거나 가렸으면 상자에서 눈에 가장 가까운 쪽
 * (조금 안쪽)을 향해 한 번 더 본다. 가림은 충돌 상자로 판단한다(그 문의 두 칸은 빼고, 청크가 없는 곳은 막힘).
 */
object DoorTargeting {
    /** 서바이벌의 블록 리치 (block_interaction_range 기본값). 크리에이티브(5)여도 이것을 넘지 않는다 */
    const val SURVIVAL_REACH = 4.5
    /** 발에서 눈까지 */
    const val EYE = 1.62
    /** 웅크렸을 때 발에서 눈까지 */
    const val SNEAK_EYE = 1.27

    /** 가까운 쪽을 겨눌 때 상자 겉면에서 안쪽으로 들어가는 거리 */
    private const val INSET = 0.05
    /** 가림 판단에서 상자를 이만큼 줄인다 (겉면을 스치기만 하는 것은 막힌 것이 아님) */
    private const val SHRINK = 1e-7

    /**
     * 눈([ex],[ey],[ez])에서 [reach] 안에 있고 가리지 않은 문 칸 가운데 바라보는 쪽([yaw])의 가장 가까운 것 ([aimBefore]).
     * 없으면 null
     */
    fun find(world: World, ex: Double, ey: Double, ez: Double, reach: Double, yaw: Float): DoorAim? {
        var best: DoorAim? = null
        for (bx in floor(ex - reach).toInt()..floor(ex + reach).toInt()) {
            for (by in floor(ey - reach).toInt()..floor(ey + reach).toInt()) {
                for (bz in floor(ez - reach).toInt()..floor(ez + reach).toInt()) {
                    // 칸에서 눈에 가장 가까운 점도 리치 밖이면 볼 것 없음
                    val nx = ex.coerceIn(bx.toDouble(), bx + 1.0) - ex
                    val ny = ey.coerceIn(by.toDouble(), by + 1.0) - ey
                    val nz = ez.coerceIn(bz.toDouble(), bz + 1.0) - ez
                    if (nx * nx + ny * ny + nz * nz > reach * reach) continue
                    val a = aimAt(world, bx, by, bz, ex, ey, ez, reach) ?: continue
                    if (best == null || aimBefore(a, best, yaw)) best = a
                }
            }
        }
        return best
    }

    /** 칸 하나([bx],[by],[bz])가 문이고 눈에서 누를 수 있으면 누르는 방법, 아니면 null */
    fun aimAt(world: World, bx: Int, by: Int, bz: Int, ex: Double, ey: Double, ez: Double, reach: Double): DoorAim? {
        val state = world.stateAt(bx, by, bz)
        val door = Doors.of(state) ?: return null
        val other = if (door.upper) by - 1 else by + 1
        val b = Collision.boxes(state)
        var best: DoorAim? = null
        var i = 0
        while (i + 5 < b.size) {
            val minX = bx + b[i]; val minY = by + b[i + 1]; val minZ = bz + b[i + 2]
            val maxX = bx + b[i + 3]; val maxY = by + b[i + 4]; val maxZ = bz + b[i + 5]
            i += 6
            // 눈이 상자 안(문이 머리 위로 닫힘)이면 그 상자는 누르지 않는다
            if (ex > minX && ex < maxX && ey > minY && ey < maxY && ez > minZ && ez < maxZ) continue
            fun aim(tx: Double, ty: Double, tz: Double): DoorAim? {
                val dx = tx - ex; val dy = ty - ey; val dz = tz - ez
                // 광선이 상자에 들어가는 곳 (슬랩 방식). 겨누는 점이 상자 안이므로 늘 들어간다
                var enter = Double.NEGATIVE_INFINITY
                var axis = -1
                for (k in 0..2) {
                    val o = when (k) { 0 -> ex; 1 -> ey; else -> ez }
                    val d = when (k) { 0 -> dx; 1 -> dy; else -> dz }
                    val lo = when (k) { 0 -> minX; 1 -> minY; else -> minZ }
                    val hi = when (k) { 0 -> maxX; 1 -> maxY; else -> maxZ }
                    if (abs(d) < 1e-12) continue
                    val t = (if (d > 0) lo - o else hi - o) / d
                    if (t > enter) { enter = t; axis = k }
                }
                if (axis < 0 || enter < 0 || enter > 1) return null
                var px = ex + dx * enter; var py = ey + dy * enter; var pz = ez + dz * enter
                val face = when (axis) {
                    0 -> if (dx > 0) { px = minX; 4 } else { px = maxX; 5 }
                    1 -> if (dy > 0) { py = minY; 0 } else { py = maxY; 1 }
                    else -> if (dz > 0) { pz = minZ; 2 } else { pz = maxZ; 3 }
                }
                val hx = px - ex; val hy = py - ey; val hz = pz - ez
                val dist = sqrt(hx * hx + hy * hy + hz * hz)
                if (dist > reach) return null
                if (!clear(world, ex, ey, ez, px, py, pz) { x, y, z -> x == bx && z == bz && (y == by || y == other) }) return null
                val yaw = Math.toDegrees(atan2(-hx, hz)).toFloat()
                val pitch = Math.toDegrees(-atan2(hy, sqrt(hx * hx + hz * hz))).toFloat()
                return DoorAim(bx, by, bz, face, px, py, pz, yaw, pitch, door, dist)
            }
            fun near(o: Double, lo: Double, hi: Double): Double =
                if (lo + INSET > hi - INSET) (lo + hi) / 2 else o.coerceIn(lo + INSET, hi - INSET)
            val a = aim((minX + maxX) / 2, (minY + maxY) / 2, (minZ + maxZ) / 2)
                ?: aim(near(ex, minX, maxX), near(ey, minY, maxY), near(ez, minZ, maxZ))
            if (a != null && (best == null || a.distance < best.distance)) best = a
        }
        return best
    }

    /** 눈 → P 선분이 블록의 충돌 상자에 막히지 않는지 ([skip] 인 칸은 안 본다 — 누르려는 문의 두 칸) */
    internal fun clear(world: World, ex: Double, ey: Double, ez: Double, px: Double, py: Double, pz: Double,
                       skip: (Int, Int, Int) -> Boolean = { _, _, _ -> false }): Boolean {
        val dx = px - ex; val dy = py - ey; val dz = pz - ez
        // 상자가 칸 밖으로 나오는 블록(울타리 1.5칸 등)이 있어 한 칸씩 더 본다
        for (x in floor(min(ex, px)).toInt() - 1..floor(max(ex, px)).toInt() + 1) {
            for (y in floor(min(ey, py)).toInt() - 1..floor(max(ey, py)).toInt() + 1) {
                for (z in floor(min(ez, pz)).toInt() - 1..floor(max(ez, pz)).toInt() + 1) {
                    if (skip(x, y, z)) continue
                    val s = world.stateAt(x, y, z)
                    if (s == 0) continue
                    val b = Collision.boxes(s)
                    var i = 0
                    while (i + 5 < b.size) {
                        if (crosses(x + b[i] + SHRINK, y + b[i + 1] + SHRINK, z + b[i + 2] + SHRINK,
                                x + b[i + 3] - SHRINK, y + b[i + 4] - SHRINK, z + b[i + 5] - SHRINK, ex, ey, ez, dx, dy, dz)) return false
                        i += 6
                    }
                }
            }
        }
        return true
    }

    /** 선분 (o, o + d) 가 상자 안을 지나는지 (슬랩 방식) */
    private fun crosses(minX: Double, minY: Double, minZ: Double, maxX: Double, maxY: Double, maxZ: Double,
                        ox: Double, oy: Double, oz: Double, dx: Double, dy: Double, dz: Double): Boolean {
        var t0 = 0.0
        var t1 = 1.0
        for (k in 0..2) {
            val o = when (k) { 0 -> ox; 1 -> oy; else -> oz }
            val d = when (k) { 0 -> dx; 1 -> dy; else -> dz }
            val lo = when (k) { 0 -> minX; 1 -> minY; else -> minZ }
            val hi = when (k) { 0 -> maxX; 1 -> maxY; else -> maxZ }
            if (abs(d) < 1e-12) {
                if (o <= lo || o >= hi) return false
            } else {
                var a = (lo - o) / d
                var b = (hi - o) / d
                if (a > b) { val t = a; a = b; b = t }
                if (a > t0) t0 = a
                if (b < t1) t1 = b
                if (t0 >= t1) return false
            }
        }
        return true
    }
}

/**
 * 문 누르기 결과. [SENT] 보냄(열릴지는 서버가 정함) / [NOT_READY] 접속·위치·충돌 자료가 아직 없음 / [MENU_OPEN] 서버 메뉴가 열려 있음 /
 * [NO_DOOR] 손이 닿는 문이 없음 / [SNEAK_OFFHAND] 웅크린 채 왼손에 아이템(실제 게임에서도 안 열림) /
 * [NO_EMPTY_SLOT] 빈손이 필요한데 빈 핫바 칸도 가방 빈칸도 없음 / [BUSY] 앞의 누르기가 아직 진행 중 /
 * [MOVING] 핫바가 가득이라 가방을 써야 하는데 걷는 중(사람도 인벤토리를 열면 멈춘다) /
 * [NO_EMPTY_HOTBAR] 핫바가 가득인데 1.16 이하 서버(인벤토리 클릭의 결과를 알려 주지 않아 빈손이 됐는지 알 수 없음)
 */
enum class DoorUse { SENT, NOT_READY, MENU_OPEN, NO_DOOR, SNEAK_OFFHAND, NO_EMPTY_SLOT, BUSY, MOVING, NO_EMPTY_HOTBAR }

/** [target] 누른(누르려던) 문. 문을 고르기 전에 거절했으면 null. [backpack] 손에 든 아이템을 가방 빈칸으로 잠깐 옮겨서 누름 */
class DoorUseResult(val result: DoorUse, val target: DoorAim?, val backpack: Boolean = false)

/**
 * 빈손 규칙 (설계 6.3). 나무·구리 문은 무엇을 들고 있어도 문이 먼저 열린다. 철문은 손으로 안 열려 들고 있는 아이템이
 * 그 자리에 쓰이고(블록이면 놓임), 웅크리면 어느 손에든 아이템이 있을 때 문 대신 아이템이 쓰인다.
 * 그래서 철문·웅크림은 주 손을 빈 핫바 칸으로 바꿔 들고, 웅크린 채 왼손에 아이템이 있으면 누르지 않는다.
 * 핫바가 가득이면 손에 든 아이템을 가방 빈칸으로 잠깐 옮긴다(숫자 키 바꾸기 — 사람이 인벤토리를 열고 하는 것과 같은 클릭).
 * 서버가 옮긴 결과를 알려 줘야 하므로 1.17 이상 서버에서만, 인벤토리를 연 사람처럼 멈춰 있을 때만 한다.
 */
object DoorRules {
    /** [refuse] 누르지 않는 이유(누르면 null), [switchTo] 먼저 바꿔 들 핫바 칸(0~8, 그대로면 null), [stashTo] 손의 아이템을 잠깐 옮길 가방 칸(창 0 의 9~35) */
    class Plan(val refuse: DoorUse?, val switchTo: Int?, val stashTo: Int? = null)

    /**
     * [emptyHotbar] 빈 핫바 칸 하나(0~8, 없으면 null), [emptyBackpack] 빈 가방 칸 하나(9~35, 없으면 null),
     * [moving] 이동 입력(조이스틱·방향·점프)이 있음, [backpackOk] 서버가 인벤토리 클릭의 결과를 알려 줌(1.17 이상)
     */
    fun plan(byHand: Boolean, sneaking: Boolean, mainEmpty: Boolean, offEmpty: Boolean, emptyHotbar: Int?,
             emptyBackpack: Int? = null, moving: Boolean = false, backpackOk: Boolean = true): Plan {
        if (sneaking && !offEmpty) return Plan(DoorUse.SNEAK_OFFHAND, null)
        if ((byHand && !sneaking) || mainEmpty) return Plan(null, null)
        if (emptyHotbar != null) return Plan(null, emptyHotbar)
        if (!backpackOk) return Plan(DoorUse.NO_EMPTY_HOTBAR, null)
        if (emptyBackpack == null) return Plan(DoorUse.NO_EMPTY_SLOT, null)
        if (moving) return Plan(DoorUse.MOVING, null)
        return Plan(null, null, emptyBackpack)
    }
}
