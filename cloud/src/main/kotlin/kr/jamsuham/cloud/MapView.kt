package kr.jamsuham.cloud

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kr.jamsuham.core.world.BlockColors
import kr.jamsuham.core.world.MoveState
import kr.jamsuham.core.world.NearShapes
import kr.jamsuham.core.world.World
import java.util.Base64
import kotlin.math.max
import kotlin.math.min

/**
 * 위에서 본 지도 한 장 (3.4.0, 설계 7절 4단계). 칸마다 4바이트 `r, g, b, dy` — dy = 찾은 블록 높이 − [feet], 빈칸이면 [TopView.NONE] 이고 색은 0.
 * 줄은 북→남(z 증가), 칸은 서→동(x 증가).
 */
class MapGrid(val x0: Int, val z0: Int, val size: Int, val feet: Int, val world: String, val cells: ByteArray)

/** 지도에 찍을 다른 플레이어 (이름은 화면이 접속자 목록의 uuid 로 찾는다, [id] = 움직임 소식이 쓰는 엔티티 번호) */
class MapPlayer(val id: Int, val uuid: String, val x: Double, val z: Double)

/**
 * 지도 요청의 답: 내 위치·방향, 주변 플레이어(내 발 높이 ±5칸), 손이 닿는 문, 격자. [key] 가 화면이 알고 있는 것과 같으면 격자는 빠진다.
 * 3.7.0: [t] = 실행기의 시계, [me] = 마지막 틱이 끝난 순간의 내 상태 (둘 다 움직임 소식 [Motion] 과 같은 것), [nk] = 지금 발 둘레 지형의 열쇠,
 * [near] = 그 지형 (화면이 가진 열쇠와 다를 때만 — **화면에 그리지 않는다**, 벽 속 블록까지 들어 있다).
 * 본 서버와 접속용 서버 사이(link `mapR`)와 웹 응답(`POST servers/{id}/map` 의 `view`)이 같은 모양을 쓴다.
 */
class MapView(
    val key: String,
    val x: Double,
    val y: Double,
    val z: Double,
    val yaw: Float,
    val world: String,
    val players: List<MapPlayer>,
    val doorX: Int?,
    val doorZ: Int?,
    val grid: MapGrid?,
    val t: Long = 0,
    val me: MoveState? = null,
    val nk: String? = null,
    val near: NearShapes? = null,
) {
    fun json(): JsonObject = JsonObject().apply {
        addProperty("key", key)
        addProperty("x", round1(x))
        addProperty("y", round1(y))
        addProperty("z", round1(z))
        addProperty("yaw", Math.round(yaw * 10) / 10f)
        addProperty("world", world)
        add("players", JsonArray().also { a ->
            for (p in players) a.add(jsonOf("id" to p.id, "u" to p.uuid, "x" to round2(p.x), "z" to round2(p.z)))
        })
        if (doorX != null && doorZ != null) add("door", JsonObject().apply { addProperty("x", doorX); addProperty("z", doorZ) })
        grid?.let { g ->
            add("grid", JsonObject().apply {
                addProperty("x0", g.x0)
                addProperty("z0", g.z0)
                addProperty("size", g.size)
                addProperty("feet", g.feet)
                addProperty("world", g.world)
                addProperty("cells", Base64.getEncoder().encodeToString(g.cells))
            })
        }
        addProperty("t", t)
        me?.json(nk)?.let { add("me", it) }
        near?.let { add("near", it.json()) }
    }

    companion object {
        const val MAX_PLAYERS = 500

        private fun round1(v: Double) = Math.round(v * 10) / 10.0

        /** [json] 의 반대. 모양이 틀리면(격자 크기 1~[TopView.MAX_SIZE] 밖, 칸 수가 맞지 않음, 플레이어 [MAX_PLAYERS] 명 넘음) null */
        fun parse(o: JsonObject): MapView? {
            return try {
                parseOrThrow(o)
            } catch (e: RuntimeException) {
                null
            }
        }

        private fun parseOrThrow(o: JsonObject): MapView? {
            val list = o.getAsJsonArray("players") ?: JsonArray()
            if (list.size() > MAX_PLAYERS) return null
            val players = list.map { el -> el.asJsonObject.let { MapPlayer(it.get("id").asInt, it.get("u").asString, it.get("x").asDouble, it.get("z").asDouble) } }
            val grid = o.getAsJsonObject("grid")?.let { g ->
                val size = g.get("size").asInt
                if (size !in 1..TopView.MAX_SIZE) return null
                val cells = Base64.getDecoder().decode(g.get("cells").asString)
                if (cells.size != size * size * 4) return null
                MapGrid(g.get("x0").asInt, g.get("z0").asInt, size, g.get("feet").asInt, g.get("world").asString, cells)
            }
            val door = o.getAsJsonObject("door")
            val me = o.getAsJsonObject("me")
            return MapView(
                o.get("key").asString, o.get("x").asDouble, o.get("y").asDouble, o.get("z").asDouble, o.get("yaw").asFloat, o.get("world").asString,
                players, door?.get("x")?.asInt, door?.get("z")?.asInt, grid,
                o.get("t").asLong, me?.let { moveState(it) }, me?.nk(), o.getAsJsonObject("near")?.let { parseNear(it) },
            )
        }
    }
}

/**
 * 위에서 본 색 (앱 `MapPanel.build`·`shade` 와 같은 계산 — 설계 부록 A "지도 계산"):
 * 내 칸의 발+2 ~ 발+24 에 색 있는 블록이 있으면 실내로 보고 발+2 부터, 아니면 발+24 부터 발−40 까지 내려가며
 * 처음 보이는 블록(`World.stateAt` 이 −1 = 아직 안 받은 청크면 멈춤)의 `BlockColors` 색. 그늘은 [shade].
 */
object TopView {
    const val MIN_RADIUS = 4
    const val MAX_RADIUS = 162
    const val MAX_SIZE = MAX_RADIUS * 2 + 1
    const val NONE: Byte = -128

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
