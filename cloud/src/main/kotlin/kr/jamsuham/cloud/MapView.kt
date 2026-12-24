package kr.jamsuham.cloud

import kr.jamsuham.core.cloud.MapGrid
import kr.jamsuham.core.world.BlockColors
import kr.jamsuham.core.world.World
import kotlin.math.max
import kotlin.math.min

/**
 * 위에서 본 색 (앱 `MapPanel.build`·`shade` 와 같은 계산 — 설계 부록 A "지도 계산"):
 * 내 칸의 발+2 ~ 발+24 에 색 있는 블록이 있으면 실내로 보고 발+2 부터, 아니면 발+24 부터 발−40 까지 내려가며
 * 처음 보이는 블록(`World.stateAt` 이 −1 = 아직 안 받은 청크면 멈춤)의 `BlockColors` 색. 그늘은 [shade].
 */
object TopView {
    const val MIN_RADIUS = 4
    const val MAX_SIZE = MapGrid.MAX_SIZE
    const val MAX_RADIUS = MAX_SIZE / 2 // 162
    const val NONE: Byte = MapGrid.NONE

    /** 발밑(dy −1)이 기본 밝기. 벽(발 높이 이상)은 ×1.3, 낮은 곳은 어둡게(0.4배까지). 0xRRGGBB */
    fun shade(argb: Int, dy: Int): Int {
        val f = if (dy >= 0) 1.3f else max(0.4f, 1f - 0.07f * (-1 - dy))
        val r = min(255, (((argb shr 16) and 0xFF) * f).toInt())
        val g = min(255, (((argb shr 8) and 0xFF) * f).toInt())
        val b = min(255, ((argb and 0xFF) * f).toInt())
        return (r shl 16) or (g shl 8) or b
    }

    /** ([bx0], [bz0]) 를 가운데로 반경 [radius](4~162 로 자름)칸 */
    fun grid(world: World, bx0: Int, bz0: Int, feet: Int, radius: Int, worldName: String): MapGrid {
        val r = radius.coerceIn(MIN_RADIUS, MAX_RADIUS)
        val size = r * 2 + 1
        val x0 = bx0 - r
        val z0 = bz0 - r
        val cells = ByteArray(size * size * 4)
        // 밖에 있으면(머리 위가 뚫려 있으면) 나무 같은 높은 것도 보이게 위에서부터, 안이면 지붕을 건너뛰게 머리 높이부터
        var outdoors = true
        for (yy in feet + 2..feet + 24) {
            val st = world.stateAt(bx0, yy, bz0)
            if (st > 0 && BlockColors.of(st) != 0) {
                outdoors = false
                break
            }
        }
        val startY = if (outdoors) feet + 24 else feet + 2
        val bottom = feet - 40
        var i = 0
        for (j in 0 until size) {
            for (k in 0 until size) {
                val bx = x0 + k
                val bz = z0 + j
                var color = 0
                var dy = NONE.toInt()
                var y = startY
                while (y >= bottom) {
                    val s = world.stateAt(bx, y, bz)
                    if (s < 0) break // 아직 안 받은 청크
                    val c = BlockColors.of(s)
                    if (c != 0) {
                        color = shade(c, y - feet)
                        dy = y - feet
                        break
                    }
                    y--
                }
                cells[i] = (color shr 16).toByte()
                cells[i + 1] = (color shr 8).toByte()
                cells[i + 2] = color.toByte()
                cells[i + 3] = dy.toByte()
                i += 4
            }
        }
        return MapGrid(x0, z0, size, feet, worldName, cells)
    }
}

/**
 * 잠수(실행) 하나의 지도 캐시 — 창이 여럿이어도(창마다 반경이 달라도) 같이 쓴다 (3.4.0 검토 I1).
 * 자리(월드 이름·칸·발 높이·반경)마다 최근 [MAX_PLACES]개를 둔다. 같은 World 에서 블록만 바뀐 것(World.version)은
 * 그 자리를 마지막으로 만든 지 1초 안이면 옛 지도(옛 key)를 그대로 준다 — 바쁜 서버에서도 자리마다 1초에 한 번까지만 만든다.
 * 화면이 이미 가진 key([known])를 줄 때는 만들지 않고 격자 없이 돌려준다.
 */
class MapCache {
    var builds = 0
        private set

    private class Entry(val world: World, val key: String, val grid: MapGrid, val builtAt: Long)

    // 쓴 순서대로 (가장 오래 안 쓴 자리부터 밀려남)
    private val entries = object : LinkedHashMap<String, Entry>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean = size > MAX_PLACES
    }

    /** (key, 격자 — 화면이 가진 key 와 같으면 null) */
    @Synchronized
    fun get(world: World, worldName: String, bx0: Int, bz0: Int, feet: Int, radius: Int, nowMs: Long, known: String? = null): Pair<String, MapGrid?> {
        val r = radius.coerceIn(TopView.MIN_RADIUS, TopView.MAX_RADIUS)
        val version = world.version // 만들기 전에 읽는다 — 만드는 도중에 바뀌면 다음 번에 다시 만들게
        val place = "$worldName:$bx0:$bz0:$feet:$r"
        val key = "${System.identityHashCode(world)}:$version:$place"
        if (key == known) return key to null
        val e = entries[place]
        if (e != null && e.world === world && (e.key == key || nowMs - e.builtAt < 1000)) {
            return e.key to (if (e.key == known) null else e.grid)
        }
        val g = TopView.grid(world, bx0, bz0, feet, r, worldName)
        builds++
        entries[place] = Entry(world, key, g, nowMs)
        return key to g
    }

    companion object {
        /** 자리를 몇 개까지 둘지 (폰·컴퓨터 창 + 하나) */
        const val MAX_PLACES = 3
    }
}
