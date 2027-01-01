package kr.jamsuham.core.window

/**
 * 서버 창의 그림을 화면의 어디에 얼마나 크게 놓을지 (앱 2.14.0): [z] 키운 배율, ([x], [y]) 그림 왼쪽 위의 자리. 길이의 단위는 하나로만 맞으면 된다(앱은 dp).
 * 웹 windowrules.js 의 "크기와 키우기" 와 같은 식이다 — 한쪽을 고치면 다른 쪽도 (window-test.mjs 가 견줌)
 */
data class WindowZoom(val z: Double = 1.0, val x: Double = 0.0, val y: Double = 0.0) {
    data class Size(val w: Double, val h: Double)

    /** 방보다 작으면 가운데, 크면 끝이 비지 않게. [pic] = 배율 1 일 때의 크기 */
    fun inside(pic: Size, room: Size): WindowZoom {
        fun at(p: Double, size: Double, space: Double) = if (size <= space) (space - size) / 2 else minOf(0.0, maxOf(space - size, p))
        return WindowZoom(z, at(x, pic.w * z, room.w), at(y, pic.h * z, room.h))
    }

    /** 방의 ([px], [py]) 에 있는 점을 [want] 배로: 그 점이 손가락 아래에 그대로 있게, [center] 면 방 가운데로 */
    fun to(want: Double, px: Double, py: Double, pic: Size, room: Size, center: Boolean): WindowZoom {
        val next = minOf(maxOf(want, 1.0), MAX)
        val u = (px - x) / z
        val w = (py - y) / z
        return WindowZoom(next, (if (center) room.w / 2 else px) - u * next, (if (center) room.h / 2 else py) - w * next).inside(pic, room)
    }

    companion object {
        /** 작은 단추를 누르거나 빈 곳을 두 번 누르면 이만큼 */
        const val TAP = 2.5
        private const val MAX = 6.0
        /** 이보다 낮은 단추는 누르기 전에 먼저 키운다 */
        private const val MIN_TAP = 28
        /** 그림판의 한 변 (화소) */
        private const val MAX_SIDE = 4096

        /** 한 칸의 크기: [w]×[h] 칸이 방에 꼭 들어가게, 3까지 */
        fun fit(w: Int, h: Int, roomW: Double, roomH: Double): Double = minOf(roomW / w, roomH / h, 3.0)

        /** 그림판에 한 칸을 몇 화소로 그릴지. [d] = 화면에 보일 한 칸의 화소. 반 칸짜리 점이 많아 짝수로 그리고 줄인다 (정수 배면 고르게 줄도록 그 배수로) */
        fun drawScale(d: Double, w: Int, h: Int): Int {
            val max = MAX_SIDE / maxOf(w, h)
            val n = Math.floor(d + 0.5).toInt()
            if (n >= 1 && Math.abs(d - n) < 1e-6) {
                val even = if (n % 2 == 1) 2 * n else n
                if (even <= max) return even
                if (n <= max) return n
            }
            return maxOf(1, minOf(2 * Math.ceil(d / 2).toInt(), max - max % 2))
        }

        /** 손가락으로 누르기엔 낮은 단추인가 ([h] 칸, 한 칸의 크기 [fit]). 한 번 키운 뒤에는 그대로 눌린다 */
        fun tooSmall(h: Float, fit: Double, z: Double): Boolean = z < TAP && h * fit * z < MIN_TAP
    }
}
