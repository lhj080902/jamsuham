package kr.jamsuham.core.world

import kr.jamsuham.core.world.World.Companion.EPS
import kr.jamsuham.core.world.World.Companion.HALF
import kr.jamsuham.core.world.World.Companion.HEIGHT
import kotlin.math.floor

/**
 * 몸([Body])이 부딪히는 곳. 어느 칸에 무엇이 있는지는 [World](접속이 받은 청크)와 [NearRegion](앱이 클라우드에서 받은 발 둘레 모양)이
 * 따로 알고, 부딪힘 계산은 여기 하나뿐이다 — 앱이 먼저 걸은 자리와 클라우드가 걸은 자리가 어긋나지 않는다.
 */
abstract class Terrain {
    /** 월드 아래 끝 높이 */
    abstract val minY: Int

    /** 그 칸의 충돌 상자들 ([Collision.boxes] 와 같은 모양, 고치지 말 것). 안 받은 곳은 [UNKNOWN] */
    protected abstract fun boxesAt(bx: Int, by: Int, bz: Int): DoubleArray

    /**
     * 발 위치(x, y, z)의 플레이어 상자(폭 0.6, 키 [height])가 블록의 충돌 상자와 겹치는지.
     * 블록마다 실제 게임의 충돌 모양으로 본다 (열린 문은 얇은 판, 계단은 두 단, 울타리는 1.5칸 기둥 …).
     * 청크가 아직 없는 곳은 벽으로 본다 (모르는 곳으로는 움직이지 않음).
     */
    fun collides(x: Double, y: Double, z: Double, height: Double = HEIGHT): Boolean = hits(x, y, z, height, Double.NaN, Double.NaN)

    /**
     * (fromX, fromZ) 에서 (x, z) 로 옆으로 옮기면 막히는지 (높이 y 는 그대로). 옮긴 자리에서 몸과 겹치는 상자가 있으면 막힌 것이지만,
     * 옮기기 전에 이미 몸과 겹쳐 있던 상자는 세지 않는다 — 실제 게임이 그렇고, 서버가 이동을 받아 주는 규칙도 그렇다.
     * (문간에 서 있는데 문이 닫히면 판이 몸과 겹친다. 그것까지 막힌 것으로 치면 어느 쪽으로도 못 움직인다.)
     * 청크가 없는 곳은 겹쳐 있었더라도 막는다.
     */
    fun blocksMove(fromX: Double, fromZ: Double, x: Double, y: Double, z: Double, height: Double = HEIGHT): Boolean =
        hits(x, y, z, height, fromX, fromZ)

    /** [collides]·[blocksMove] 의 본체. fromX 가 숫자가 아니면 옮기기 전 자리를 따지지 않는다 */
    private fun hits(x: Double, y: Double, z: Double, height: Double, fromX: Double, fromZ: Double): Boolean {
        val moved = !fromX.isNaN()
        val fx0 = fromX - HALF + EPS
        val fx1 = fromX + HALF - EPS
        val fz0 = fromZ - HALF + EPS
        val fz1 = fromZ + HALF - EPS
        val ax0 = x - HALF + EPS
        val ax1 = x + HALF - EPS
        val ay0 = y + EPS
        val ay1 = y + height - EPS
        val az0 = z - HALF + EPS
        val az1 = z + HALF - EPS
        // 상자는 자기 칸 밖으로 나올 수 있어서(울타리는 위로 0.5, 피스톤 팔은 옆·아래로 0.25) 그만큼 넓게 훑는다
        for (bx in floor(ax0 - ABOVE_CELL).toInt()..floor(ax1 + BELOW_CELL).toInt())
            for (bz in floor(az0 - ABOVE_CELL).toInt()..floor(az1 + BELOW_CELL).toInt())
                for (by in floor(ay0 - ABOVE_CELL).toInt()..floor(ay1 + BELOW_CELL).toInt()) {
                    val b = boxesAt(bx, by, bz)
                    var i = 0
                    while (i < b.size) {
                        if (bx + b[i] < ax1 && bx + b[i + 3] > ax0 && by + b[i + 1] < ay1 && by + b[i + 4] > ay0 &&
                            bz + b[i + 2] < az1 && bz + b[i + 5] > az0) {
                            // 옮기기 전에도 겹쳐 있던 상자는 넘어간다 (높이는 그대로라 옆 두 축만 본다). 안 받은 곳은 언제나 막는다
                            if (!moved || b === UNKNOWN ||
                                !(bx + b[i] < fx1 && bx + b[i + 3] > fx0 && bz + b[i + 2] < fz1 && bz + b[i + 5] > fz0)) return true
                        }
                        i += 6
                    }
                }
        return false
    }

    /**
     * 발 아래로 얼마나 떨어질 수 있는지 (최대 maxDrop): 발밑(0.6 x 0.6)이 내려가며 처음 닿는 상자 윗면까지의 거리.
     * 닿는 것이 없으면 maxDrop, 몸(키 [height])이 이미 블록과 겹쳐 있으면 0.
     * 조금씩 내려 보며 재지 않고 윗면 높이로 바로 계산한다 — 발이 블록 안에 0.0001칸이라도 묻히면
     * 서버가 "블록에 낀 이동"으로 보고 제자리로 되돌려서(바들바들 떨림·점프해야만 이동) 정확한 윗면에 서야 한다.
     */
    fun dropDistance(x: Double, y: Double, z: Double, maxDrop: Double, height: Double = HEIGHT): Double {
        val ax0 = x - HALF + EPS
        val ax1 = x + HALF - EPS
        val az0 = z - HALF + EPS
        val az1 = z + HALF - EPS
        var top = Double.NEGATIVE_INFINITY // 내려설 높이
        for (bx in floor(ax0 - ABOVE_CELL).toInt()..floor(ax1 + BELOW_CELL).toInt())
            for (bz in floor(az0 - ABOVE_CELL).toInt()..floor(az1 + BELOW_CELL).toInt())
                for (by in floor(y - maxDrop - ABOVE_CELL).toInt()..floor(y + height + BELOW_CELL).toInt()) {
                    val b = boxesAt(bx, by, bz)
                    var i = 0
                    while (i < b.size) {
                        if (bx + b[i] < ax1 && bx + b[i + 3] > ax0 && bz + b[i + 2] < az1 && bz + b[i + 5] > az0) {
                            val boxTop = by + b[i + 4]
                            if (boxTop <= y + EPS) {
                                if (boxTop > top) top = boxTop
                            } else if (by + b[i + 1] < y + height - EPS) {
                                return 0.0
                            }
                        }
                        i += 6
                    }
                }
        // 닿는 것이 없으면 정확히 maxDrop (y - (y - maxDrop) 처럼 계산하면 0.6 이 0.5999… 가 된다)
        return if (y - top < maxDrop) maxOf(y - top, 0.0) else maxDrop
    }

    protected companion object {
        /** 안 받은 곳: 한 칸 벽. 이미 몸과 겹쳐 있어도 막는다 (이 배열인지로 알아본다) */
        val UNKNOWN: DoubleArray = doubleArrayOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)

        /** 충돌 상자가 자기 칸 위(뒤)로 / 아래(앞)로 나올 수 있는 최대 길이 (자료의 좌표는 -0.25 ~ 1.5) */
        private const val ABOVE_CELL = 0.5
        private const val BELOW_CELL = 0.25
    }
}
