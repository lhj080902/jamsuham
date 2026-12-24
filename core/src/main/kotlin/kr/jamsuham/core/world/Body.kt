package kr.jamsuham.core.world

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt

/** 한 틱이 끝난 순간의 몸 (칸, 칸/틱) */
data class BodyState(
    val x: Double, val y: Double, val z: Double, val vx: Double, val vy: Double, val vz: Double, val ground: Boolean, val sneak: Boolean,
)

/**
 * 플레이어 몸 하나의 위치·속도와 한 틱의 움직임. 서버 없이 시험할 수 있게 연결(McConnection)에서 떼어 냈다.
 *
 * 값과 순서는 실제 게임(1.21.4)을 따른다: 입력으로 가속 → 속도만큼 이동(블록에 막힘) → 마찰.
 * 그래서 걷기에는 짧은 가속·감속이 있고(최고 틱당 0.2158칸 = 초당 4.3칸), 서버가 보낸 속도(피격 넉백·폭발)를
 * 넣으면 실제 게임처럼 밀려난다. 밀려나지 않으면 서버·다른 사람 눈에 넉백을 무시하는 것처럼 보인다.
 *
 * 없는 것: 물·용암·사다리 오르기·거미줄·얼음 같은 특수 물리, 다른 엔티티와 몸이 부딪히는 것.
 * 한 스레드(연결의 네티 이벤트 루프)에서만 쓴다.
 */
class Body(private val world: Terrain) {
    var x = 0.0
    var y = 0.0
    var z = 0.0

    /** 속도 (칸/틱). 밖에서는 [knock]·[push]·[stop] 으로만 바꾼다 */
    var vx = 0.0
        private set
    var vy = 0.0
        private set
    var vz = 0.0
        private set

    var onGround = true

    /** 웅크린 상태: 키 1.5칸, 느리게 걷고, 땅에서는 모서리 밖으로 나가지 않는다 */
    var sneaking = false

    val height: Double get() = if (sneaking) SNEAK_HEIGHT else World.HEIGHT

    /** 이번 틱에 이미 올라섰는지 — 올라서기(0.6칸)는 실제 게임처럼 한 틱에 한 번뿐이다 */
    private var stepped = false

    /** 다음에도 빠른 틱(50ms)이 필요한지: 공중이거나 속도가 남아 있음 */
    val active: Boolean get() = !onGround || vx != 0.0 || vz != 0.0 || vy > 0.0

    /** 몸 전체를 한 번에 읽고 쓴다 (앱이 클라우드의 몸에서 이어 걸을 때 — cloud/Pilot.kt) */
    var state: BodyState
        get() = BodyState(x, y, z, vx, vy, vz, onGround, sneaking)
        set(s) {
            x = s.x
            y = s.y
            z = s.z
            vx = s.vx
            vy = s.vy
            vz = s.vz
            onGround = s.ground
            sneaking = s.sneak
        }

    /** 지금 자리에 선 키(1.8칸)가 들어가는지 (웅크리기를 풀 수 있는지) */
    fun canStand(): Boolean = !world.collides(x, y, z, World.HEIGHT)

    /** 서버가 정해 준 속도로 바꾼다 (피격 넉백). 숫자가 아닌 값이 섞여 있으면 통째로 무시하고, 축마다 ±[MAX_SPEED] 로 자른다 */
    fun knock(vx: Double, vy: Double, vz: Double) {
        if (!vx.isFinite() || !vy.isFinite() || !vz.isFinite()) return
        this.vx = vx.coerceIn(-MAX_SPEED, MAX_SPEED)
        this.vy = vy.coerceIn(-MAX_SPEED, MAX_SPEED)
        this.vz = vz.coerceIn(-MAX_SPEED, MAX_SPEED)
    }

    /** 지금 속도에 더한다 (폭발) */
    fun push(vx: Double, vy: Double, vz: Double) = knock(this.vx + vx, this.vy + vy, this.vz + vz)

    fun stop() {
        vx = 0.0
        vy = 0.0
        vz = 0.0
    }

    /**
     * 웅크리기를 켜거나 끈다. 풀려는데 머리 위가 막혀 있으면 켜진 채로 둔다 ([loaded] = 발밑 청크가 있음 — 없으면 따지지 않는다).
     * 돌려주는 값은 실제 상태
     */
    fun wantSneak(on: Boolean, loaded: Boolean): Boolean {
        if (on != sneaking && (on || !loaded || canStand())) sneaking = on
        return sneaking
    }

    /**
     * 한 틱의 판단: 입력이나 남은 속도가 있고 발밑 청크가 있으면([loaded]) [tick] 하고 true.
     * 아니면 멈추고 false — 걸을 수 없는 동안 받은 속도는 버린다(청크가 온 뒤에 뒤늦게 날아가지 않게).
     */
    fun advance(ax: Double, az: Double, jump: Boolean, loaded: Boolean): Boolean {
        if (!loaded || (ax == 0.0 && az == 0.0 && !jump && !active)) {
            stop()
            return false
        }
        tick(ax, az, jump)
        return true
    }

    /**
     * 한 틱(1/20초). [ax]·[az] = 가려는 방향의 동(+X)·남(+Z) 성분(길이는 상관없음, 0·0 이면 입력 없음), [jump] = 점프 입력.
     */
    fun tick(ax: Double, az: Double, jump: Boolean) {
        // 가속·마찰·올라서기는 틱을 시작할 때 땅에 있었는지로 정한다 (점프하는 틱은 땅 값 — 실제 게임과 같음)
        val grounded = onGround
        val len = sqrt(ax * ax + az * az)
        if (len > 0.0) {
            val accel = (if (grounded) GROUND_ACCEL else AIR_ACCEL) * (if (sneaking) SNEAK_SPEED else 1.0)
            vx += ax / len * accel
            vz += az / len * accel
        }
        if (jump && onGround) {
            vy = JUMP
            onGround = false
        }

        stepped = false
        if (!slide(vx, true, grounded)) vx = 0.0
        if (!slide(vz, false, grounded)) vz = 0.0

        if (vy > 0.0) {
            // 빠르게 솟구쳐도 얇은 천장을 건너뛰지 않게 나눠서 올라간다
            val steps = ceil(vy / MAX_RISE).toInt()
            val part = vy / steps
            for (i in 0 until steps) {
                if (world.collides(x, y + part, z, height)) {
                    var lo = 0.0
                    var hi = part
                    repeat(10) { val mid = (lo + hi) / 2; if (world.collides(x, y + mid, z, height)) hi = mid else lo = mid }
                    y += lo
                    vy = 0.0
                    break
                }
                y += part
            }
            onGround = false
        } else {
            val fall = -vy
            val probe = maxOf(fall, 0.001)
            val d = world.dropDistance(x, y, z, probe, height)
            if (d < probe - 1e-6) {
                y -= d
                onGround = true
                vy = 0.0
            } else {
                y -= fall
                onGround = false
            }
        }

        val friction = if (grounded) GROUND_FRICTION else AIR_FRICTION
        vx *= friction
        vz *= friction
        if (abs(vx) < MIN_SPEED) vx = 0.0
        if (abs(vz) < MIN_SPEED) vz = 0.0
        if (!onGround) vy = (vy - GRAVITY) * 0.98
        if (y < world.minY - 64) y = (world.minY - 64).toDouble() // 공허 아래로 끝없이 떨어지지 않게
    }

    /**
     * 한 축으로 [d]칸 옮긴다. 끝까지 갔으면 true, 막혔으면 false.
     * 빠른 속도(넉백)로 얇은 문·유리판을 건너뛰지 않게 [MAX_SLIDE]칸 이하로 나눠 옮긴다.
     * 이미 몸과 겹쳐 있는 상자(몸 위로 닫힌 문)는 막는 것으로 치지 않는다 ([World.blocksMove]).
     */
    private fun slide(d: Double, alongX: Boolean, grounded: Boolean): Boolean {
        if (d == 0.0) return true
        val steps = ceil(abs(d) / MAX_SLIDE).toInt()
        val part = d / steps
        for (i in 0 until steps) {
            val nx = if (alongX) x + part else x
            val nz = if (alongX) z else z + part
            if (!world.blocksMove(x, z, nx, y, nz, height)) {
                // 웅크린 채 땅에 있으면 발밑 0.6칸 안에 바닥이 없는 곳으로는 가지 않는다 (위로 튕겨 오르는 중에는 예외)
                if (sneaking && grounded && vy <= 0.0 && world.dropDistance(nx, y, nz, STEP, height) >= STEP) return false
                x = nx
                z = nz
            } else if (grounded && !stepped && !world.collides(x, y + STEP, z, height) && !world.collides(nx, y + STEP, nz, height)) {
                // 막혔지만 0.6칸까지는 자동으로 올라선다 (계단, 반 블록). 빠르게 밀려도 한 틱에 여러 단을 오르지 않는다
                stepped = true
                val drop = world.dropDistance(nx, y + STEP, nz, STEP, height)
                x = nx
                z = nz
                y = y + STEP - drop
            } else {
                return false
            }
        }
        return true
    }

    companion object {
        /** 입력 가속 (칸/틱²): 땅 = 걷기 속성 0.1 × 0.98, 공중 = 0.02 × 0.98 */
        const val GROUND_ACCEL = 0.098
        const val AIR_ACCEL = 0.0196
        /** 틱마다 수평 속도에 곱하는 값: 땅 = 블록 미끄러움 0.6 × 0.91 */
        const val GROUND_FRICTION = 0.546
        const val AIR_FRICTION = 0.91
        const val GRAVITY = 0.08
        const val JUMP = 0.42
        /** 이보다 느린 수평 속도는 0 으로 */
        const val MIN_SPEED = 0.003
        /** 서버가 준 속도의 축마다 한도 (실제 게임이 보낼 수 있는 가장 큰 값) */
        const val MAX_SPEED = 3.9
        /** 자동으로 올라서는 높이 */
        const val STEP = 0.6
        const val SNEAK_HEIGHT = 1.5
        const val SNEAK_SPEED = 0.3
        /** 한 번에 옮기는 최대 거리 — 플레이어 폭(0.6)·키보다 작아야 얇은 상자를 건너뛰지 않는다 */
        private const val MAX_SLIDE = 0.25
        private const val MAX_RISE = 0.5
    }
}
