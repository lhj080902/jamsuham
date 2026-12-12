package kr.jamsuham.core.world

import kr.jamsuham.core.tr
import io.netty.buffer.ByteBuf
import kr.jamsuham.core.net.readVarInt
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream
import kotlin.math.floor

/**
 * 주변 청크(블록)와 다른 플레이어 위치를 기억한다. 이동할 때 벽/바닥 판정과 미니맵에 쓴다.
 * 1.21.4 청크 형식만 읽으면 된다 (다른 버전은 ViaVersion 이 1.21.4 형식으로 바꿔 준다).
 *
 * 네트워크 스레드가 쓰고 화면 스레드가 읽는다. 화면이 잠깐 덜 갱신된 값을 보는 정도는 괜찮다.
 */
class World {
    private class Chunk(val sections: Array<ShortArray?>)

    private val chunks = ConcurrentHashMap<Long, Chunk>()
    @Volatile var minY = -64
        private set

    /** 다른 플레이어들 (엔티티 id → 정보) */
    val players = ConcurrentHashMap<Int, Entity>()

    data class Entity(val id: Int, val uuid: UUID, @Volatile var x: Double, @Volatile var y: Double, @Volatile var z: Double)

    /** 블록이 바뀔 때마다 1씩 오른다 (미니맵이 다시 그릴지 판단용) */
    @Volatile var version = 0L
        private set

    /** 접속·리스폰 패킷의 차원 종류에서 알아낸 아래 끝 높이 (데이터팩으로 높이를 바꾼 월드 대응). 모르면 null */
    @Volatile private var dimensionMinY: Int? = null

    fun setDimensionMinY(y: Int?) {
        dimensionMinY = y
        if (y != null) minY = y
    }

    fun clear() {
        version++
        chunks.clear()
        players.clear()
    }

    private fun key(cx: Int, cz: Int) = (cx.toLong() shl 32) or (cz.toLong() and 0xFFFFFFFFL)

    fun isLoaded(bx: Int, bz: Int) = chunks.containsKey(key(bx shr 4, bz shr 4))

    /** 그 청크의 섹션들 (아래부터, 공기뿐이면 null). 청크가 없으면 null. 고치지 말 것 ([NearShapes] 가 칸마다 청크를 찾지 않고 훑는 데 씀) */
    internal fun sections(cx: Int, cz: Int): Array<ShortArray?>? = chunks[key(cx, cz)]?.sections

    // ------------------------------------------------------------ 블록

    fun stateAt(bx: Int, by: Int, bz: Int): Int {
        val c = chunks[key(bx shr 4, bz shr 4)] ?: return -1
        val si = (by - minY) shr 4
        if (by < minY || si >= c.sections.size) return 0
        val sec = c.sections[si] ?: return 0
        return sec[(((by - minY) and 15) shl 8) or ((bz and 15) shl 4) or (bx and 15)].toInt() and 0xFFFF
    }

    fun setBlock(bx: Int, by: Int, bz: Int, state: Int) {
        val c = chunks[key(bx shr 4, bz shr 4)] ?: return
        val si = (by - minY) shr 4
        if (by < minY || si >= c.sections.size) return
        var sec = c.sections[si] ?: ShortArray(4096).also { c.sections[si] = it }
        // 여러 섹션이 같이 쓰는 "한 가지 블록뿐인 섹션" 배열이면 고치기 전에 이 섹션만의 사본을 만든다
        if (uniform[sec[0].toInt() and 0xFFFF] === sec) {
            sec = sec.copyOf()
            c.sections[si] = sec
        }
        sec[(((by - minY) and 15) shl 8) or ((bz and 15) shl 4) or (bx and 15)] = state.toShort()
        version++
    }

    fun unload(cx: Int, cz: Int) {
        chunks.remove(key(cx, cz))
        version++
    }

    /** LEVEL_CHUNK_WITH_LIGHT 의 청크 데이터 부분 */
    fun loadChunk(cx: Int, cz: Int, data: ByteBuf) {
        val sections = ArrayList<ShortArray?>(24)
        try {
            while (data.isReadable) {
                if (data.readableBytes() < 3) break
                val nonAir = data.readShort().toInt()
                val blocks = readContainer(data, 4096, 4, 8, keep = true)
                readContainer(data, 64, 1, 3, keep = false) // 바이옴은 버림
                sections.add(if (nonAir == 0 && blocks == null) null else blocks)
                if (sections.size > MAX_SECTIONS) throw IllegalArgumentException(tr("섹션이 너무 많음", "Too many sections"))
            }
        } catch (t: Exception) {
            // 이상한 청크 하나 때문에 잠수 연결이 끊기지 않도록 그 청크만 버린다 (미니맵·이동에 그 칸만 비어 보임)
            return
        }
        // 서버가 알려 준 차원 높이가 있으면 그걸 쓰고, 없으면 섹션 수로 짐작한다 (오버월드 24칸 = -64, 16칸 = 0)
        minY = dimensionMinY ?: when (sections.size) {
            24 -> -64
            16 -> 0
            else -> if (sections.size > 16) -64 else 0
        }
        // 서버가 청크를 끝없이 보내 메모리를 채우지 못하게 한다 (이미 있는 자리의 갱신은 받는다)
        val k = key(cx, cz)
        if (chunks.size >= maxChunks && !chunks.containsKey(k)) return
        chunks[k] = Chunk(sections.toTypedArray())
        version++
    }

    /**
     * 한 가지 블록으로만 된 섹션(전부 돌 등)은 블록 값마다 배열 하나를 만들어 모든 청크가 같이 쓴다.
     * 섹션마다 8KB 씩 새로 만들면 주변 청크 수백 개 × 여러 서버 동시 잠수에서 메모리가 많이 든다. 고칠 때는 [setBlock] 이 사본을 만든다.
     */
    private val uniform = ConcurrentHashMap<Int, ShortArray>()

    /** 서버가 보낸 개수를 그대로 배열 크기로 쓰기 전에 확인한다 (잘못된 값이면 큰 배열을 만들다 앱이 죽을 수 있음) */
    private fun count(buf: ByteBuf, max: Int): Int {
        val n = buf.readVarInt()
        if (n < 0 || n > max) throw IllegalArgumentException(tr("잘못된 개수 $n", "Invalid count $n"))
        return n
    }

    /** 팔레트 컨테이너를 읽어 값 배열로. 전부 공기(0)이거나 [keep] 이 false 면 null */
    private fun readContainer(buf: ByteBuf, size: Int, minIndirect: Int, maxIndirect: Int, keep: Boolean): ShortArray? {
        val bits = buf.readUnsignedByte().toInt()
        if (bits == 0) {
            val v = buf.readVarInt()
            val len = count(buf, size)
            buf.skipBytes(len * 8)
            if (!keep || v == 0) return null
            val value = v and 0xFFFF
            return uniform.getOrPut(value) { ShortArray(size) { value.toShort() } }
        }
        if (bits > 32) throw IllegalArgumentException(tr("잘못된 비트 수 $bits", "Invalid bit count $bits"))
        var palette: IntArray? = null
        val bpe: Int
        if (bits <= maxIndirect) {
            bpe = maxOf(bits, minIndirect)
            palette = IntArray(count(buf, size)) { buf.readVarInt() }
        } else {
            bpe = bits
        }
        val longs = LongArray(count(buf, size)) { buf.readLong() }
        if (!keep) return null
        val perLong = 64 / bpe
        val mask = (1L shl bpe) - 1
        val out = ShortArray(size)
        for (i in 0 until size) {
            val li = i / perLong
            if (li >= longs.size) break
            val raw = ((longs[li] ushr ((i % perLong) * bpe)) and mask).toInt()
            out[i] = (if (palette != null) palette.getOrElse(raw) { 0 } else raw).toShort()
        }
        return out
    }

    // ------------------------------------------------------------ 충돌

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
                    val state = stateAt(bx, by, bz)
                    val b = Collision.boxes(state)
                    var i = 0
                    while (i < b.size) {
                        if (bx + b[i] < ax1 && bx + b[i + 3] > ax0 && by + b[i + 1] < ay1 && by + b[i + 4] > ay0 &&
                            bz + b[i + 2] < az1 && bz + b[i + 5] > az0) {
                            // 옮기기 전에도 겹쳐 있던 상자는 넘어간다 (높이는 그대로라 옆 두 축만 본다). 청크가 없는 곳(음수)은 언제나 막는다
                            if (!moved || state < 0 ||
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
                    val b = Collision.boxes(stateAt(bx, by, bz))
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

    companion object {
        const val HALF = 0.3
        const val HEIGHT = 1.8
        const val EPS = 1e-4
        /** 충돌 상자가 자기 칸 위(뒤)로 / 아래(앞)로 나올 수 있는 최대 길이 (자료의 좌표는 -0.25 ~ 1.5) */
        private const val ABOVE_CELL = 0.5
        private const val BELOW_CELL = 0.25
        /** 세계 높이 최대 4064칸 = 254 섹션 */
        private const val MAX_SECTIONS = 256

        /**
         * 한 접속이 담아 두는 청크 수의 상한. 앱은 미니맵에 쓰므로 넉넉히, 클라우드 서버는 지도를 그리지 않으므로
         * 발밑 주변만 있으면 돼서 시작할 때 작게 줄인다 (여러 사람의 잠수가 한 프로그램에서 돌기 때문에 메모리를 지킴).
         */
        @Volatile var maxChunks = 2500
    }
}

/**
 * 블록 상태 id → 충돌 상자들 (1.21.4 기준). 자료는 tools/gen-shapes.js 가 만든 resources 의 shapes-1.21.4.bin.
 * 상자 하나에 숫자 6개(minX, minY, minZ, maxX, maxY, maxZ — 그 블록 칸 안의 좌표, 칸 밖으로 조금 나올 수 있음).
 */
object Collision {
    private val NONE = DoubleArray(0)
    private val FULL = doubleArrayOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)

    /** [ids] = 상태 번호 → 모양 번호, [shapes] = 모양 번호 → 상자들(1/32칸). 0 = 빈 모양, 1 = 한 칸 블록 */
    private class Shapes(val ids: ShortArray, val shapes: List<IntArray>)

    private val data: Shapes by lazy {
        val shapes = arrayListOf(IntArray(0), intArrayOf(0, 0, 0, 32, 32, 32))
        try {
            Collision::class.java.getResourceAsStream("/jamsuham/shapes-1.21.4.bin")!!.use { raw ->
                val d = java.io.DataInputStream(GZIPInputStream(raw).buffered())
                val states = d.readInt()
                val id = IntArray(d.readInt()) {
                    val shape = IntArray(d.readUnsignedByte() * 6) { d.readByte().toInt() }
                    val known = (0..1).firstOrNull { shapes[it].contentEquals(shape) }
                    known ?: shapes.size.also { shapes.add(shape) }
                }
                Shapes(ShortArray(states) { id[d.readUnsignedShort()].toShort() }, shapes)
            }
        } catch (t: Throwable) {
            Shapes(ShortArray(0), shapes.take(2))
        }
    }

    private val table: Array<DoubleArray> by lazy {
        val boxes = data.shapes.map { s -> DoubleArray(s.size) { s[it] / 32.0 } }
        Array(data.ids.size) { boxes[shapeId(it)] }
    }

    /** 공기·통과하는 블록은 빈 배열. 청크가 없는 곳(음수)과 표에 없는 번호는 한 칸 블록으로 본다. 돌려준 배열은 고치지 말 것 */
    fun boxes(state: Int): DoubleArray {
        if (state == 0) return NONE
        val t = table
        if (state < 0 || state >= t.size) return FULL
        return t[state]
    }

    val loaded: Boolean get() = table.isNotEmpty()

    internal val shapeCount: Int get() = data.shapes.size

    /** [boxes] 와 같은 규칙의 모양 번호 (0 = 통과). [state] 는 0 이상 */
    internal fun shapeId(state: Int): Int {
        if (state == 0) return 0
        val ids = data.ids
        return if (state >= ids.size) 1 else ids[state].toInt() and 0xFFFF
    }

    /** 그 번호의 상자들 (1/32칸). 고치지 말 것 */
    internal fun shape(id: Int): IntArray = data.shapes[id]
}

/** 미니맵 색: 1.21.4 블록 상태 번호 → ARGB (0 = 투명, 위에서 내려다볼 때 지나침) */
object BlockColors {
    private val table: IntArray by lazy {
        try {
            BlockColors::class.java.getResourceAsStream("/jamsuham/colors-1.21.4.bin")!!.use { raw ->
                val d = java.io.DataInputStream(GZIPInputStream(raw).buffered())
                IntArray(d.readInt()) { d.readInt() }
            }
        } catch (t: Throwable) {
            IntArray(0)
        }
    }

    fun of(state: Int): Int {
        val t = table
        if (state <= 0) return 0
        if (state >= t.size) return 0xFF808080.toInt()
        return t[state]
    }
}
