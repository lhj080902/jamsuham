package kr.jamsuham.cloud

import kr.jamsuham.core.cloud.MapPlayer
import kr.jamsuham.core.cloud.Motion
import kr.jamsuham.core.cloud.Moved
import kr.jamsuham.core.cloud.round2
import kr.jamsuham.core.world.MoveState

/**
 * 잠수 하나의 움직임 소식에서 무엇을 언제 보낼지 (3.7.0): 달라진 것만, 다른 플레이어는 지도를 보는 창이 있을 때만 0.2초에 한 번까지.
 * 시각을 재고 상태를 읽어 [next] 를 부르기까지를 이 객체로 잠근다 ([LocalRunner])
 */
class MotionFeed {
    private var askedAt: Long? = null
    private var lastMe: MoveState? = null
    private var lastNk: String? = null
    private var othersAt: Long? = null
    private val seen = HashMap<Int, Moved>()

    /** 지도 요청이 왔다 (= 보고 있는 창이 있다) */
    fun watch(now: Long) {
        askedAt = now
    }

    fun watched(now: Long): Boolean = askedAt.let { it != null && now - it < WATCH_MS }

    /** 보낼 것이 없으면 null. [players] 는 볼 차례일 때만 부른다 */
    fun next(now: Long, me: MoveState?, nk: String?, players: () -> List<MapPlayer>): Motion? {
        val changed = me.takeIf { it != lastMe || nk != lastNk }
        lastMe = me
        lastNk = nk
        val moved = ArrayList<Moved>()
        var gone = emptyList<Int>()
        if (watched(now) && othersAt.let { it == null || now - it >= OTHERS_MS }) {
            othersAt = now
            val here = HashSet<Int>()
            for (p in players()) {
                here += p.id
                val m = Moved(p.id, round2(p.x), round2(p.z))
                if (seen[p.id]?.let { it.x == m.x && it.z == m.z } == true) continue
                seen[p.id] = m
                moved += m
            }
            gone = seen.keys.filter { it !in here }
            seen.keys.removeAll(gone.toSet())
        }
        return if (changed == null && moved.isEmpty() && gone.isEmpty()) null else Motion(now, changed, nk, moved, gone)
    }

    private companion object {
        const val WATCH_MS = 3000L

        /** 차례가 0.1초마다라 실제로는 0.2초 간격. 차례가 몇 ms 일찍 와도 다음 차례(0.3초)로 밀리지 않게 사이의 값으로 */
        const val OTHERS_MS = 150L
    }
}
