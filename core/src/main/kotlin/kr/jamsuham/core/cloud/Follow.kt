package kr.jamsuham.core.cloud

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max

/*
 * 따라가기 — 웹 `follow.js` 를 그대로 옮긴 것 (고치면 둘 다): 클라우드가 0.1~0.2초마다 알려 오는 자리를 조금 뒤에서 이어 그려 걷는 것처럼 보이게 한다.
 * 다른 플레이어는 늘, 나는 이 화면이 걷고 있지 않을 때([Pilot.view] 가 null) 쓴다.
 * 화면·서버를 모르는 순수 계산, 시각은 모두 ms. 시험 `harness pilot` (웹의 시험이 부른 차례를 되풀이해 같은 답인지 본다)
 */

/** 화면에 그리는 자리 */
data class Spot(val x: Double, val y: Double, val z: Double)

object Follow {
    /** 지형 격자를 화면 밖으로 이만큼(칸) 더 받는다 — 걸어도 가장자리가 비지 않게 */
    const val GRID_MARGIN = 10

    /** 이만큼(칸) 넘게 떨어진 새 자리는 순간이동으로 보고 바로 옮긴다 */
    const val SNAP = 8.0

    /** 클라우드의 시계가 이만큼 넘게 어긋나면 다른 컴퓨터가 맡은 것이다 (시계가 처음부터 다시 센다) */
    const val NEW_CLOCK = 5000.0

    /** 격자의 가운데에서 (x, z) 가 몇 칸 떨어졌나 (가로·세로 중 큰 쪽). 월드가 둘 다 있고 다르면 무한대 */
    fun gridDrift(x: Double, z: Double, world: String, g: MapGrid): Double {
        if (world.isNotEmpty() && g.world.isNotEmpty() && world != g.world) return Double.POSITIVE_INFINITY
        return max(abs(x - (g.x0 + g.size / 2.0)), abs(z - (g.z0 + g.size / 2.0)))
    }

    /** 화살표를 [cur] 에서 [to] 로(도) [dt] ms 만큼 돌린다: 가까운 쪽으로, 약 0.1초. 0~360 밖의 값도 그대로 쓴다 (한 바퀴 도는 것을 막으려고) */
    fun turn(cur: Double, to: Double, dt: Double): Double {
        val d = (((to - cur) % 360) + 540) % 360 - 180
        return if (abs(d) < 0.5) cur + d else cur + d * (1 - exp(-dt / 30))
    }
}

/** 클라우드 시계의 지금 값. 소식마다 걸린 시간이 달라서, 최근 30개 가운데 가장 빨리 온 것을 기준으로 한다 */
class ServerClock {
    /** 받은 때 − 클라우드가 적은 때 */
    private val late = ArrayDeque<Double>()

    fun seen(t: Double, now: Double) {
        val d = now - t
        if (late.isNotEmpty() && d > late.min() + Follow.NEW_CLOCK) late.clear()
        late.addLast(d)
        if (late.size > 30) late.removeFirst()
    }

    fun at(now: Double): Double? = if (late.isEmpty()) null else now - late.min()
}

/**
 * 한 명의 자리를 [delay] ms 뒤에서 이어 그린다. 소식은 달라졌을 때만 오므로, 한참 만에 온 자리는
 * 그 [hold] ms 전까지 앞 자리에 있던 것으로 본다 (안 그러면 가만히 있던 시간 내내 천천히 미끄러진다).
 * 클라우드의 차례 하나(0.1초)쯤 늦은 것은 걷던 중으로 본다 (서 있던 것으로 보면 걷는 사람이 멈췄다 뛴다).
 */
class Track(private val delay: Double, private val hold: Double) {
    private class Point(val t: Double, val p: Spot)

    private val pts = ArrayDeque<Point>()

    fun push(t: Double, p: Spot) {
        val prev = pts.lastOrNull()
        if (prev != null) {
            if (t < prev.t - Follow.NEW_CLOCK) pts.clear()
            else if (t <= prev.t || p == prev.p) return // 옛 소식, 서 있는 동안 되풀이되는 자리
        }
        if (prev != null && pts.isNotEmpty()) {
            if (hypot(p.x - prev.p.x, p.z - prev.p.z) > Follow.SNAP) pts.clear()
            else if (t - prev.t > hold + 150) pts.addLast(Point(t - hold, prev.p))
        }
        pts.addLast(Point(t, p))
        // 이어 그리는 데 쓰지 않는 앞 자리는 버린다
        while (pts.size > 2 && pts[1].t < t - delay - 1000) pts.removeFirst()
    }

    fun at(serverNow: Double): Spot? {
        if (pts.isEmpty()) return null
        val want = serverNow - delay
        var i = pts.size - 1
        while (i > 0 && pts[i].t > want) i--
        val a = pts[i]
        val b = pts.getOrNull(i + 1)
        if (b == null || want <= a.t) return a.p
        val k = (want - a.t) / (b.t - a.t)
        fun mid(from: Double, to: Double) = from + (to - from) * k
        return Spot(mid(a.p.x, b.p.x), mid(a.p.y, b.p.y), mid(a.p.z, b.p.z))
    }

    /** 아직 옮겨 그리는 중인가 */
    fun busy(serverNow: Double): Boolean = pts.size > 1 && serverNow - delay < pts.last().t

    fun clear() = pts.clear()
}
