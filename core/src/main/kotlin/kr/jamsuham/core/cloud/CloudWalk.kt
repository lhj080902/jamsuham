package kr.jamsuham.core.cloud

import kr.jamsuham.core.world.MoveState
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 클라우드 잠수를 보는 앱의 지도와 걷기 — 웹 `move.js`·`map.js` 의 판단을 옮긴 것 (규칙을 고치면 둘 다).
 *  - 걷기: 누르는 즉시 이 화면이 먼저 걷고([Pilot]) 그동안의 입력을 보낸다. 서서 웅크리기는 켜 둔 동안 되풀이해 알린다
 *    (클라우드는 1.5초 동안 소식이 없으면 스스로 멈춘다 — 앱이 꺼져도 혼자 걸어가지 않게)
 *  - 지도: 보이는 동안 1초마다, 걸어서 가장자리에 가까워지거나 둘레 블록이 바뀌면 더 일찍 묻는다
 *  - 움직임 소식은 조금 뒤에서 이어 그린다([Track])
 *
 * 화면과 네트워크는 [line] 에 맡기고, 한 스레드에서만 쓴다. 시각은 모두 멈추지 않는 시계의 ms.
 * 시험 `harness cloud … <walk포트>` (실제 클라우드를 이것으로 걷게 해 본다)
 */
class CloudWalk(id: String, private val line: Line) {
    interface Line {
        val now: Double
        /** 그 서버에 접속 중인지 */
        val online: Boolean
        /** 실시간 연결이 이어져 있는지 */
        val live: Boolean
        /** 늘 오는 위치 소식의 마지막 자리 */
        val heard: Wire.Pos?
        /** 녹음 조각을 보낸다. 답이 왔거나 실패했으면 [done] */
        fun steer(piece: TapePiece, done: () -> Unit)
        /** 서서 웅크리는 중인지 알린다 */
        fun sneak(on: Boolean)
        /** 지도를 묻는다. [done] = 답을 받았는지와 그 답 (볼 것이 없으면 null) */
        fun map(radius: Int, known: String?, nearKnown: String?, done: (ok: Boolean, view: MapView?) -> Unit)
    }

    /** 지도에 그릴 것: 내 자리, 화살표 방향(도, 0 = 남, 90 = 서), 다른 플레이어. [moving] = 움직이는 것이 있어 바로 이어서 또 그려야 한다 */
    class Frame(val me: Wire.Pos, val yaw: Double, val players: List<Dot>, val moving: Boolean)

    /** 다른 플레이어 한 명 ([uuid] = 누구인지 아직 모르면 null) */
    class Dot(val uuid: String?, val x: Double, val z: Double)

    private class Other {
        var uuid: String? = null
        var t = Double.NEGATIVE_INFINITY
        val path = Track(300.0, 200.0)

        fun push(at: Double, x: Double, z: Double) {
            t = max(t, at)
            path.push(at, Spot(x, 0.0, z))
        }
    }

    /** 내 자리를 아는 길: 이 화면이 걷는 중 / 움직임 소식을 이어 그림 / 마지막으로 들은 자리 */
    private enum class Way { STEER, FOLLOW, HEARD }

    // ---- 누르고 있는 것
    private val pilot = Pilot(id)
    private var east = 0
    private var south = 0
    private var bits = 0
    /** 서서 웅크리는 중이라고 알렸는지와 그 시각 */
    private var told = false
    private var toldAt = 0.0

    // ---- 지도 답
    var view: MapView? = null
        private set
    /** 마지막으로 받은 지형 (열쇠가 같은 답에는 들어 있지 않다) */
    var grid: MapGrid? = null
        private set
    /** 마지막으로 물은 지도를 못 받았는지 (앞의 지도는 그대로 둔다) */
    var failed = false
        private set
    private var busy = false
    private var radius = 0
    private var askedAt = Double.NEGATIVE_INFINITY
    /** 같은 구역의 블록만 바뀐 지형을 받은 때 */
    private var changedAt = Double.NEGATIVE_INFINITY
    /** 다 버릴 때마다 하나씩 오른다 — 그 전에 물은 지도의 늦은 답을 알아보려고 */
    private var life = 0

    // ---- 움직임: 클라우드가 마지막으로 알린 내 상태와 발 둘레 지형의 열쇠, 그 시각(클라우드의 시계), 받은 때
    private var last: MoveState? = null
    private var nk: String? = null
    private var lastT = Double.NEGATIVE_INFINITY
    private var heardAt = Double.NEGATIVE_INFINITY
    private var clock = ServerClock()
    private val mine = Track(150.0, 100.0)
    private val others = LinkedHashMap<Int, Other>()
    /** 안 보이게 된 사람의 번호 → 그 소식의 시각 */
    private val gone = HashMap<Int, Double>()

    // ---- 보이는 것: 내 자리, 그것을 안 길, 길이 바뀌어 없애는 중인 차이, 화살표 방향과 그린 때
    private var at: Spot? = null
    private var way: Way? = null
    private var off: Spot? = null
    private var offAt = 0.0
    private var yaw: Double? = null
    private var drawnAt = 0.0

    /** 지금 월드 이름 (모르면 빈 글자) */
    val world: String get() = line.heard?.world?.ifEmpty { null } ?: view?.world.orEmpty()

    /** 문 누르기에 붙일 차례: 클라우드가 누른 순간의 자리까지 걸은 뒤에 누르게 */
    val spot: TapeSpot? get() = pilot.spot

    /** 클라우드와 달라서 고친 횟수 (시험용) */
    val fixes: Int get() = pilot.fixes

    // ------------------------------------------------------------ 걷기

    /** 누르고 있는 것이 바뀜: 동·남 -100~100, [bits] 1 점프·2 웅크리기. 부른 뒤에 [step] */
    fun press(east: Int, south: Int, bits: Int) {
        this.east = east
        this.south = south
        this.bits = bits
        pilot.live(line.live && line.online)
        pilot.press(east, south, bits, line.now)
    }

    /** 틱을 세고 보낼 것을 보낸다. true 를 주는 동안은 25ms 마다 다시 부른다 (지도가 안 보여도 걷도록 그리기와 따로) */
    fun step(): Boolean {
        val now = line.now
        val on = line.online
        pilot.live(line.live && on)
        // 접속이 끊김: 녹음을 버린다. 계속 누르고 있으면 다시 들어가서 자리를 받았을 때 새로 연다
        if (!on && pilot.open) {
            pilot.hide()
            pilot.press(east, south, bits, now)
        }
        pilot.tick(now)
        pilot.out(now)?.let { piece -> line.steer(piece) { pilot.done(line.now - now) } }
        // 서서 웅크리기. 녹음이 열려 있는 동안은 녹음에 들어 있고, 닫히면 바로 이어받는다
        val sneaking = bits and SNEAK != 0
        if (!on || pilot.open) {
            told = false
        } else if (if (sneaking) !told || now - toldAt >= SNEAK_MS else told) {
            told = sneaking
            toldAt = now
            line.sneak(sneaking)
        }
        return pilot.open || east != 0 || south != 0 || bits != 0
    }

    /** 화면을 벗어남: 모두 뗀 것으로 보고, 몸이 멈추기를 기다리지 않고 마지막 조각을 바로 보낸다 */
    fun leave() {
        val piece = pilot.hide()
        if (piece != null) line.steer(piece) {} else if (told) line.sneak(false)
        told = false
        press(0, 0, 0)
    }

    // ------------------------------------------------------------ 지도

    /** 지도가 보이는 동안 그릴 때마다 부른다: 물을 때가 됐으면 묻는다. [reach] = 화면 가운데에서 가장자리까지 몇 칸 */
    fun look(reach: Int) {
        if (!line.online) {
            if (view != null) forget()
            return
        }
        if (busy) return
        val now = line.now
        val since = now - askedAt
        val want = reach.coerceIn(4, 160) + Follow.GRID_MARGIN
        if (since >= EVERY_MS || !failed && (since >= SOON_MS && want != radius || since >= EARLY_MS && early(now))) ask(want, now)
    }

    /**
     * 1초를 기다리지 않고 묻는 때: 지형 격자의 가운데에서 5칸 넘게 벗어남, 발 둘레 지형이 가진 것과 다름,
     * 누구인지 모르는 사람, 지도를 다시 봄
     */
    private fun early(now: Double): Boolean {
        val p = place()
        val g = grid
        return p != null && g != null && Follow.gridDrift(p.x, p.z, world, g) > Follow.GRID_MARGIN / 2.0 ||
            newRegion(now) || others.values.any { it.uuid == null } || now - heardAt > STALE_MS
    }

    /**
     * 발 둘레 지형이 가진 것과 다른가: 구역을 옮김(8칸 걸음), 문이 열림·블록이 바뀜. 블록만 바뀐 것은 방금도 바뀌어 새로 받은 참이면
     * 넘긴다 — 자동 농장 옆에서는 쉬지 않고 바뀌어서, 그때마다 물으면 지도 요청이 두세 배가 된다
     */
    private fun newRegion(now: Double): Boolean {
        val want = nk ?: return false
        val have = pilot.regionKey
        return want != have && (areaOf(want) != areaOf(have) || now - changedAt > CHANGED_MS)
    }

    /** 발 둘레 지형의 열쇠(x0:y0:z0:모양)에서 어느 구역인지 */
    private fun areaOf(key: String?) = key?.substringBeforeLast(':')

    private fun ask(want: Int, now: Double) {
        busy = true
        radius = want
        askedAt = now
        val asked = life
        line.map(want, view?.key, pilot.regionKey) { ok, v ->
            busy = false
            pilot.took(line.now - now)
            when {
                asked != life -> {} // 그 사이 접속이 끊겨 다 버렸다
                !ok -> failed = true
                v == null -> forget() // 접속 전·지형 받는 중
                else -> answered(v)
            }
        }
    }

    private fun answered(v: MapView) {
        failed = false
        v.grid?.let { grid = it }
        if (view.let { it != null && it.world != v.world }) forgetMotion()
        view = v
        v.near?.let {
            if (areaOf(it.key) == areaOf(pilot.regionKey)) changedAt = line.now
            pilot.region(it)
        }
        moved(v.t.toDouble(), v.me, v.nk, emptyList(), emptyList(), v.players)
    }

    // ------------------------------------------------------------ 움직임

    /** 움직임 소식 (초당 10번까지) */
    fun moved(m: Motion) = moved(m.t.toDouble(), m.me, m.nk, m.others, m.gone, null)

    /** [all] = 지도 답에 든 플레이어 전체 */
    private fun moved(t: Double, me: MoveState?, key: String?, changed: List<Moved>, left: List<Int>, all: List<MapPlayer>?) {
        val now = line.now
        if (me != null) pilot.me(me, t, now)
        // 다른 컴퓨터가 맡음(시계도 번호도 새것), 한참 못 들음(옛 자리에서 미끄러져 오지 않게)
        if (t < lastT - Follow.NEW_CLOCK || now - heardAt > STALE_MS) forgetMotion()
        clock.seen(t, now)
        heardAt = now
        if (me != null) {
            // 이 화면이 걷는 동안은 마지막 자리만 — 다 걷고 이어 그리기로 바뀔 때 0.15초 전 자리로 밀리지 않게
            if (pilot.view(now) != null) mine.clear()
            mine.push(t, Spot(me.x, me.y, me.z))
            if (t >= lastT) {
                last = me
                nk = key
                lastT = t
            }
        }
        for (m in changed) other(m.id).push(t, m.x, m.z)
        for (id in left) {
            others.remove(id)
            gone[id] = t
        }
        if (all != null) see(t, all)
    }

    private fun other(id: Int): Other = others.getOrPut(id) { Other() }

    /** 플레이어 전체 목록. 답을 만든 뒤에 사라졌다고 온 사람은 되살리지 않고, 그 뒤에 본 사람은 지우지 않는다 */
    private fun see(t: Double, all: List<MapPlayer>) {
        for (p in all) {
            if ((gone[p.id] ?: Double.NEGATIVE_INFINITY) > t) continue
            val o = other(p.id)
            o.uuid = p.uuid
            o.push(t, p.x, p.z)
        }
        val here = all.mapTo(HashSet()) { it.id }
        others.entries.removeAll { it.key !in here && it.value.t <= t }
        gone.values.removeAll { it <= t }
    }

    /** 움직임을 처음부터: 다음 자리는 이어 그리지 않고 바로 */
    private fun forgetMotion() {
        last = null
        nk = null
        lastT = Double.NEGATIVE_INFINITY
        heardAt = Double.NEGATIVE_INFINITY
        clock = ServerClock()
        mine.clear()
        others.clear()
        gone.clear()
        at = null
        way = null
        off = null
        yaw = null
    }

    /** 지난 지도를 버린다 (접속이 끊김) */
    private fun forget() {
        life++
        view = null
        grid = null
        failed = false
        pilot.region(null)
        forgetMotion()
    }

    // ------------------------------------------------------------ 보이는 것

    /** 화면 가운데에 그리는 내 자리 (모르면 null). 누르기·거리·좌표도 이것을 기준으로 해서 보이는 대로 눌린다 */
    fun place(): Spot? {
        if (!line.online) return null
        val now = line.now
        val steered = pilot.view(now)
        val followed = if (steered == null && now - heardAt < STALE_MS) clock.at(now)?.let(mine::at) else null
        val p = steered ?: followed ?: line.heard?.let { Spot(it.x, it.y, it.z) } ?: view?.let { Spot(it.x, it.y, it.z) } ?: return null
        val by = if (steered != null) Way.STEER else if (followed != null) Way.FOLLOW else Way.HEARD
        if (way != by) {
            // 아는 길이 바뀜: 보이던 자리에서 미끄러져 간다 (멀면 바로)
            off = at?.let { Spot(it.x - p.x, it.y - p.y, it.z - p.z) }?.takeIf { sqrt(it.x * it.x + it.y * it.y + it.z * it.z) <= Follow.SNAP }
            offAt = now
            way = by
        }
        val left = 1 - (now - offAt) / EASE_MS
        if (left <= 0) off = null
        val o = off
        return (if (o == null) p else Spot(p.x + o.x * left, p.y + o.y * left, p.z + o.z * left)).also { at = it }
    }

    /** 지금 그릴 것. 아직 지도를 못 받았거나 접속 중이 아니면 null */
    fun frame(): Frame? {
        val now = line.now
        pilot.tick(now)
        val v = view ?: return null
        val p = place() ?: return null
        val there = clock.at(now) // 클라우드의 시계로 지금
        var moving = pilot.open || off != null || there != null && mine.busy(there)
        val dots = ArrayList<Dot>(others.size)
        for (o in others.values) {
            val q = there?.let(o.path::at) ?: continue
            moving = moving || o.path.busy(there)
            dots += Dot(o.uuid, q.x, q.z)
        }
        // 걷는 중이면 누른 방향, 아니면 클라우드가 알린 방향으로 약 0.1초에 걸쳐 돈다 (쉬다가 그리면 그동안의 시간은 빼고)
        val want = pilot.yaw ?: (last?.yaw ?: v.yaw).toDouble()
        val was = yaw
        val turned = if (was == null) want else Follow.turn(was, want, min(34.0, now - drawnAt))
        moving = moving || was != null && abs(turned - was) > 0.01
        yaw = turned
        drawnAt = now
        return Frame(Wire.Pos(p.x, p.y, p.z, world), turned, dots, moving)
    }

    companion object {
        const val JUMP = 1
        const val SNEAK = 2

        /** 서서 웅크리는 중이라고 다시 알리는 간격 */
        private const val SNEAK_MS = 450.0

        /** 지도를 묻는 간격: 보통 / 걸어서 새 지형이 필요할 때 / 화면 크기·칸 크기가 바뀌었을 때 */
        private const val EVERY_MS = 1000.0
        private const val EARLY_MS = 400.0
        private const val SOON_MS = 200.0

        /** 내 자리를 아는 길이 바뀔 때 보이던 자리와의 차이를 없애는 시간 */
        private const val EASE_MS = 200.0

        /** 움직임 소식이 이만큼 없었으면(지도를 안 보던 동안) 이어 그리지 않고, 늘 오는 위치 소식의 자리를 쓴다 */
        private const val STALE_MS = 2500.0

        /** 둘레 블록이 바뀐 지형을 받은 뒤 이만큼은 또 바뀌어도 1초 간격에 맡긴다 */
        private const val CHANGED_MS = 1200.0
    }
}
