package kr.jamsuham.core.world

import java.util.zip.CRC32
import kotlin.math.floor

/**
 * 발 둘레의 충돌 모양 한 벌 (가로 40 × 높이 32 × 세로 40칸). 웹 화면이 누르는 즉시 엔진과 같은 길을 걸으려고 받아 간다.
 *
 * 벽 속 블록의 모양까지 들어 있으므로 **화면에 그리지 않는다** (광물 찾기가 된다). 그래서 블록 이름·상태 번호는 넣지 않고 모양만 넣는다.
 *
 * 시작 칸은 발 칸을 8의 배수로 내려 16칸 뺀 자리 → 8칸 움직일 때마다 새로 받고, 어느 쪽으로든 8칸 넘게 여유가 있다.
 * [key] 는 내용으로 만든다: 같은 자리·같은 모양이면 같다.
 */
class NearShapes(
    val key: String, val x0: Int, val y0: Int, val z0: Int,
    /** 월드 아래 끝 높이 ([Body] 가 공허 아래로 끝없이 떨어지지 않게 멈추는 높이를 화면도 알아야 한다) */
    val minY: Int,
    /** 0 = 빈 모양, 1 = 꽉 찬 칸(안 받은 청크 — 이미 겹쳐 있어도 막는다), 그 뒤 = 나온 순서. 상자마다 숫자 6개, 1/32칸 */
    val shapes: List<IntArray>,
    /** 칸마다 [shapes] 의 번호(0~255): `((y−y0)*40 + (z−z0))*40 + (x−x0)` */
    val cells: ByteArray,
) {
    companion object {
        const val SX = 40
        const val SY = 32
        const val SZ = 40
        private const val UNKNOWN: Byte = 1

        /** 그 축의 시작 칸 */
        fun start(v: Double): Int = (floor(v).toInt() and 7.inv()) - 16

        /** 발 자리 둘레. 모양이 254가지를 넘으면 null (번호가 한 바이트라서 — 그런 곳에서는 화면이 예전처럼 노트북의 위치를 따라간다) */
        fun of(world: World, x: Double, y: Double, z: Double): NearShapes? {
            val x0 = start(x)
            val y0 = start(y)
            val z0 = start(z)
            val minY = world.minY
            val cells = ByteArray(SX * SY * SZ)
            val shapes = arrayListOf(IntArray(0), intArrayOf(0, 0, 0, 32, 32, 32))
            val local = ByteArray(Collision.shapeCount) // 모양 번호 → 여기서의 번호 (0 = 아직 안 나옴)
            for (cx in (x0 shr 4)..((x0 + SX - 1) shr 4)) for (cz in (z0 shr 4)..((z0 + SZ - 1) shr 4)) {
                val sections = world.sections(cx, cz)
                val fromX = maxOf(x0, cx shl 4)
                val toX = minOf(x0 + SX, (cx + 1) shl 4)
                for (by in y0 until y0 + SY) {
                    val sec = if (sections == null || by < minY) null else sections.getOrNull((by - minY) shr 4)
                    if (sections != null && sec == null) continue // 공기뿐이거나 월드 높이 밖
                    for (bz in maxOf(z0, cz shl 4) until minOf(z0 + SZ, (cz + 1) shl 4)) {
                        val row = ((by - y0) * SZ + (bz - z0)) * SX - x0
                        if (sec == null) {
                            cells.fill(UNKNOWN, row + fromX, row + toX)
                            continue
                        }
                        val at = (((by - minY) and 15) shl 8) or ((bz and 15) shl 4)
                        for (bx in fromX until toX) {
                            val id = Collision.shapeId(sec[at or (bx and 15)].toInt() and 0xFFFF)
                            if (id == 0) continue
                            if (local[id].toInt() == 0) {
                                if (shapes.size == 256) return null
                                local[id] = shapes.size.toByte()
                                shapes.add(Collision.shape(id))
                            }
                            cells[row + bx] = local[id]
                        }
                    }
                }
            }
            val crc = CRC32()
            crc.update(minY)
            for (s in shapes) {
                crc.update(s.size)
                for (v in s) crc.update(v)
            }
            crc.update(cells)
            return NearShapes("$x0:$y0:$z0:${java.lang.Long.toHexString(crc.value)}", x0, y0, z0, minY, shapes, cells)
        }
    }
}

/** 받은 [NearShapes] 위를 걷는 땅 (앱이 클라우드 잠수를 먼저 걸을 때). 구역 밖은 안 받은 청크처럼 막는다. **화면에 그리지 않는다** */
class NearRegion(private val near: NearShapes) : Terrain() {
    val key: String get() = near.key
    override val minY: Int get() = near.minY

    private val boxes = Array(near.shapes.size) { i -> if (i == 1) UNKNOWN else near.shapes[i].let { s -> DoubleArray(s.size) { s[it] / 32.0 } } }

    override fun boxesAt(bx: Int, by: Int, bz: Int): DoubleArray {
        val x = bx - near.x0
        val y = by - near.y0
        val z = bz - near.z0
        if (x !in 0 until NearShapes.SX || y !in 0 until NearShapes.SY || z !in 0 until NearShapes.SZ) return UNKNOWN
        return boxes[near.cells[(y * NearShapes.SZ + z) * NearShapes.SX + x].toInt() and 0xFF]
    }

    /** 발이 있는 칸을 받았는지 ([World.isLoaded] 자리) */
    fun loaded(x: Double, y: Double, z: Double): Boolean = boxesAt(floor(x).toInt(), floor(y).toInt(), floor(z).toInt()) !== UNKNOWN

    /** 이 자리에서 한 틱을 계산해도 되는지: 옆 5칸·아래 6칸·위 4칸까지 구역 안 */
    fun covers(x: Double, y: Double, z: Double): Boolean {
        val dx = floor(x).toInt() - near.x0
        val dy = floor(y).toInt() - near.y0
        val dz = floor(z).toInt() - near.z0
        return dx >= 5 && dx + 5 < NearShapes.SX && dz >= 5 && dz + 5 < NearShapes.SZ && dy >= 6 && dy + 4 < NearShapes.SY
    }
}

/**
 * 잠수 하나의 [NearShapes] 캐시. 구역이나 월드가 바뀌면 바로 다시 만들고, 블록만 바뀌면 0.25초에 한 번까지만 만든다
 * (바쁜 서버에서는 블록이 쉬지 않고 바뀐다).
 */
class NearCache {
    var builds = 0
        private set
    private var world: World? = null
    private var x0 = 0
    private var y0 = 0
    private var z0 = 0
    private var version = 0L
    private var builtAt = 0L
    private var last: NearShapes? = null

    @Synchronized
    fun get(world: World, x: Double, y: Double, z: Double, nowMs: Long): NearShapes? {
        val sx = NearShapes.start(x)
        val sy = NearShapes.start(y)
        val sz = NearShapes.start(z)
        val same = world === this.world && sx == x0 && sy == y0 && sz == z0
        if (same && (world.version == version || nowMs - builtAt < REBUILD_MS)) return last
        version = world.version // 만들기 전에 읽는다 — 만드는 도중에 바뀌면 다음 번에 다시 만들게
        last = NearShapes.of(world, x, y, z)
        builds++
        this.world = world
        x0 = sx
        y0 = sy
        z0 = sz
        builtAt = nowMs
        return last
    }

    private companion object {
        const val REBUILD_MS = 250L
    }
}
