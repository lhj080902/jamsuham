package kr.jamsuham.core.cloud

import kr.jamsuham.core.world.Body
import kr.jamsuham.core.world.BodyState
import kr.jamsuham.core.world.MoveState
import kr.jamsuham.core.world.NearRegion
import kr.jamsuham.core.world.NearShapes
import kr.jamsuham.core.world.TapeFrame
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.sqrt

/**
 * 조종 — 웹 `steer.js` 를 그대로 옮긴 것 (고치면 둘 다): 누르는 즉시 화면이 혼자 걷고, 그동안의 입력을 한 틱(50ms)마다 적어 클라우드에 보낸다.
 * 클라우드는 같은 입력을 같은 계산([Body])으로 따라 걷고 틱마다의 결과를 알려 온다 → 같은 틱끼리 견주어 다를 때만(밀려남·순간이동·닫힌 문) 화면을 고친다.
 *
 * 화면·서버를 모르는 순수 계산. 시각은 모두 멈추지 않는 시계의 ms, 한 스레드(화면)에서만 쓴다. [id] = 화면마다 다른 글자 — 녹음 번호의 앞부분.
 * 시험 `harness pilot` (웹의 시험이 부른 차례를 되풀이해 같은 답인지 본다)
 */
class Pilot(private val id: String) {
    /** 틱 하나: 입력과 그 틱이 끝난 몸 (모르면 null). 0번째 틱은 시작 자리라 입력이 없다 */
    private class Tick(val f: TapeFrame?, var b: BodyState?)

    /** 열린 녹음. log[0] 이 [first] 번째 틱. [prev]·[cur] = 앞 틱과 지금 틱의 몸 ([cur] 가 null 이면 계산하지 않고 기록만), [at]·[len] = 지금 틱을 한 때와 길이 */
    private class Tape(val run: String, start: BodyState?, now: Double) {
        var first = 0
        val log = arrayListOf(Tick(null, start))
        var prev = start
        var cur = start
        var at = now
        var len = TICK_MS
        val openedAt = now
        var sentAt = Double.NEGATIVE_INFINITY
        var heard = 0
        var confirmed = false
        var lastPressed = 0
        var still = false
        var dir: Double? = null
        var off: Spot? = null
        var offAt = 0.0
        val count: Int get() = first + log.size - 1
    }

    private var seq = 0
    private var alive = false
    private var waiting = 0
    private var keys = NOTHING

    /** 마지막 답이 걸린 시간 */
    private var answer = 0.0

    /** 다른 화면에 졌다: 모두 뗄 때까지 새로 열지 않는다 */
    private var lost = false

    /** 누르고 있는데 녹음이 없어졌고 클라우드의 새 자리를 받았다: 다음 틱에 다시 연다 */
    private var again = false
    private var region: NearRegion? = null
    private var body: Body? = null

    /** 마지막으로 받은 클라우드의 내 상태와 그 시각 */
    private var last: MoveState? = null
    private var lastT = 0.0
    private var tape: Tape? = null

    /** 클라우드와 달라서 고친 횟수 */
    var fixes = 0
        private set

    /** 가진 지형의 열쇠 (없으면 null) */
    val regionKey: String? get() = region?.key

    val open: Boolean get() = tape != null

    /** 화살표 방향(도, 0 = 남, 90 = 서): 이 녹음에서 마지막으로 누른 방향. 열린 녹음이 없거나 방향을 안 눌렀으면 null */
    val yaw: Double? get() = tape?.dir

    /** 문 누르기에 붙일 차례: 클라우드가 이 틱까지 걸은 뒤에 누른다 */
    val spot: TapeSpot? get() = tape?.let { TapeSpot(it.run, it.count) }

    /** 한 틱 뒤의 몸. 구역이 없거나 벗어났으면 null */
    private fun walk(b: BodyState?, f: TapeFrame): BodyState? {
        val r = region ?: return null
        if (b == null || !r.covers(b.x, b.y, b.z)) return null
        val body = body ?: Body(r).also { body = it }
        val loaded = r.loaded(b.x, b.y, b.z)
        body.state = b
        body.wantSneak(f.sneak, loaded)
        body.advance(f.dx, f.dz, f.jump, loaded)
        return body.state
    }

    private fun begin(now: Double) {
        again = false
        tape = Tape("$id-${++seq}", last?.body(), now)
        advance()
    }

    /** 지금 누르고 있는 것으로 한 틱 */
    private fun advance() {
        val t = tape ?: return
        val f = keys
        val b = walk(t.cur, f)
        t.log.add(Tick(f, b))
        if (t.log.size > REMEMBER + 1) {
            t.log.removeAt(0)
            t.first++
        }
        t.prev = t.cur
        t.cur = b
        if (f.pressed) {
            t.lastPressed = t.count
            t.still = false
        }
        t.dir = facing(f) ?: t.dir
        t.len = if (last?.let { it.run == t.run && it.next - it.tick > BEHIND } == true) SLOW_TICK_MS else TICK_MS
        if (t.count - t.heard > UNHEARD) tape = null
    }

    /** 지난 시간만큼 틱을 한다 (그릴 때마다, 그리고 타이머로) */
    fun tick(now: Double) {
        if (tape == null) {
            if (again && alive) begin(now)
            return
        }
        var n = 0
        while (true) {
            val t = tape ?: return
            if (now - t.at < t.len) return
            if (n++ == CATCH_UP) {
                t.at = now
                return
            }
            t.at += t.len
            advance()
        }
    }

    /** 지금 화면에 보일 내 자리: 앞 틱과 지금 틱 사이 + 고치는 중인 차이. 계산하지 않는 동안은 null (따라가기) */
    fun view(now: Double): Spot? {
        val t = tape ?: return null
        val cur = t.cur ?: return null
        val prev = t.prev ?: return null
        val k = ((now - t.at) / t.len).coerceIn(0.0, 1.0)
        val off = t.off
        val left = if (off != null) max(0.0, 1 - (now - t.offAt) / FIX_MS) else 0.0
        fun mid(a: Double, b: Double, o: Double?) = a + (b - a) * k + (if (left != 0.0 && o != null) o * left else 0.0)
        return Spot(mid(prev.x, cur.x, off?.x), mid(prev.y, cur.y, off?.y), mid(prev.z, cur.z, off?.z))
    }

    /** 클라우드가 재생한 틱의 결과를 내 결과와 견준다. 다르면(또는 계산을 쉬고 있었으면) 그 자리에서 남은 입력을 다시 걷는다 */
    private fun compare(t: Tape, me: MoveState, now: Double) {
        val i = me.tick - t.first
        val mine = t.log.getOrNull(i) ?: return
        val b = mine.b
        if (t.cur != null && b != null && abs(b.x - me.x) <= SAME && abs(b.y - me.y) <= SAME && abs(b.z - me.z) <= SAME) return
        val shown = view(now)
        var prev: BodyState? = null
        var cur = me.body().takeIf { region?.covers(me.x, me.y, me.z) == true }
        mine.b = cur
        for (j in i + 1 until t.log.size) {
            prev = cur
            cur = walk(cur, t.log[j].f ?: NOTHING)
            t.log[j].b = cur
        }
        t.prev = prev ?: cur
        t.cur = cur
        t.off = null
        if (shown == null) return
        fixes++
        val to = view(now) ?: return
        val off = Spot(shown.x - to.x, shown.y - to.y, shown.z - to.z)
        if (sqrt(off.x * off.x + off.y * off.y + off.z * off.z) <= Follow.SNAP) {
            t.off = off
            t.offAt = now
        }
    }

    /** 확인받지 못한 틱 전부 (+ [extra]) */
    private fun piece(t: Tape, end: Boolean, extra: List<TapeFrame> = emptyList()): TapePiece {
        val from = (t.heard - t.first + 1).coerceIn(0, t.log.size)
        return TapePiece(t.run, t.heard, t.log.subList(from, t.log.size).map { it.f ?: NOTHING } + extra, end)
    }

    /** 실시간 연결이 살아 있는지 — 끊긴 동안은 새로 열지 않는다 */
    fun live(on: Boolean) {
        alive = on
    }

    /** 지도 답의 발 둘레 지형. **화면에는 절대 그리지 않는다** */
    fun region(near: NearShapes?) {
        region = near?.let { NearRegion(it) }
        body = null
    }

    /** 클라우드가 알린 내 상태 (motion·지도 답). [t] = 클라우드의 시계 */
    fun me(me: MoveState, t: Double, now: Double) {
        if (last != null && t < lastT && t > lastT - Follow.NEW_CLOCK) return // 늦게 온 옛 소식
        last = me
        lastT = t
        val open = tape
        if (open != null && me.run == open.run) {
            open.confirmed = true
            open.heard = max(open.heard, me.next)
            open.still = me.tick > open.lastPressed && me.ground && me.vx == 0.0 && me.vz == 0.0 && me.vy == 0.0
            compare(open, me, now)
            return
        }
        if (open != null && !open.confirmed && now - open.openedAt < FIRST_MS) return
        if (open != null && me.run != null) lost = true
        tape = null
        again = me.run == null && !lost && keys.pressed
    }

    /** 누르고 있는 것이 바뀜: 동·남(-100~100 정수), 비트(1 점프, 2 웅크리기). 그때까지의 틱은 앞의 입력으로 한다 */
    fun press(east: Int, south: Int, bits: Int, now: Double) {
        tick(now)
        val was = keys.pressed
        keys = TapeFrame(east, south, bits)
        val t = tape
        if (!keys.pressed) {
            lost = false
            again = false
        } else if (t != null) {
            t.dir = facing(keys) ?: t.dir
        } else if (!was && alive) {
            begin(now)
        }
    }

    /** 지금 보낼 조각. 없으면 null. 몸이 멈춘 것을 확인했으면 end 를 붙이고 닫는다. 보냈으면 답이 온 뒤 [done] */
    fun out(now: Double): TapePiece? {
        val t = tape ?: return null
        if (waiting >= WAITING) return null
        val end = !keys.pressed && (t.still || t.count - t.lastPressed >= LINGER)
        if (!end && now - t.sentAt < max(SEND_MS, answer / WAITING)) return null
        val p = piece(t, end)
        if (end) tape = null else t.sentAt = now
        waiting++
        return p
    }

    /** 보낸 조각의 답이 [ms] 만에 옴 */
    fun done(ms: Double) {
        waiting--
        answer = ms
    }

    /** 지도 답이 [ms] 만에 옴 — 걷기 전부터 인터넷이 얼마나 느린지 안다 */
    fun took(ms: Double) {
        answer = ms
    }

    /** 화면이 가려지거나 닫힘: 모두 뗀 것으로 보고, 바로 보낼 마지막 조각을 준다 (답은 기다리지 않는다 — [done] 없음) */
    fun hide(): TapePiece? {
        keys = NOTHING
        lost = false
        again = false
        val t = tape ?: return null
        tape = null
        return piece(t, true, listOf(NOTHING))
    }

    /** 다른 서버를 고름: 다 잊는다 (앞 서버에 보낼 조각은 먼저 [hide] 로) */
    fun reset() {
        tape = null
        last = null
        region(null)
        keys = NOTHING
        lost = false
        again = false
    }

    private companion object {
        val NOTHING = TapeFrame(0, 0, 0)
        const val TICK_MS = 50.0

        /** 클라우드에 밀린 틱이 이만큼을 넘으면 한 틱을 조금 길게 세어 따라잡게 한다 (클라우드는 초당 20틱보다 빨리 재생하지 않는다) */
        const val BEHIND = 6
        const val SLOW_TICK_MS = 52.5

        /** 화면이 멈췄다 돌아오면 밀린 틱은 이만큼만 하고 나머지 시간은 버린다 */
        const val CATCH_UP = 4

        /** 조각은 0.1초마다, 답을 기다리는 것은 4개까지. 답이 늦는 인터넷에서는 넷을 몰아 보내고 쉬지 않게 답이 걸린 시간에 나누어 보낸다 */
        const val SEND_MS = 100.0
        const val WAITING = 4

        /** 클라우드가 받았다는 말이 없는 틱이 이만큼을 넘으면 녹음을 버린다 */
        const val UNHEARD = 40

        /** 견주어 볼 앞 틱 수 */
        const val REMEMBER = 60

        /** 첫 확인이 올 때까지 다른 녹음의 소식을 넘기는 시간 */
        const val FIRST_MS = 2000.0

        /** 뗀 뒤 몸이 안 멈춰도(떨어지는 중) 닫는 틱 수 = 3초 */
        const val LINGER = 60
        const val SAME = 0.001
        const val FIX_MS = 200.0

        fun MoveState.body() = BodyState(x, y, z, vx, vy, vz, ground, sneak)

        /** 바라보는 방향(도): 0 = 남, 90 = 서, 180 = 북, -90 = 동. 방향을 안 눌렀으면 null (엔진과 같은 식) */
        fun facing(f: TapeFrame): Double? = if (f.east != 0 || f.south != 0) atan2(-f.east.toDouble(), f.south.toDouble()) * 180 / PI else null
    }
}
