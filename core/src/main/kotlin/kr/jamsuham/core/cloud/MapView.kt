package kr.jamsuham.core.cloud

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kr.jamsuham.core.world.MoveState
import kr.jamsuham.core.world.NearShapes
import java.util.Base64

/**
 * 위에서 본 지도 한 장 (3.4.0, 설계 7절 4단계). 칸마다 4바이트 `r, g, b, dy` — dy = 찾은 블록 높이 − [feet], 빈칸이면 [NONE] 이고 색은 0.
 * 줄은 북→남(z 증가), 칸은 서→동(x 증가).
 */
class MapGrid(val x0: Int, val z0: Int, val size: Int, val feet: Int, val world: String, val cells: ByteArray) {
    companion object {
        const val NONE: Byte = -128
        const val MAX_SIZE = 325
    }
}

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

        /** [json] 의 반대. 모양이 틀리면(격자 크기 1~[MapGrid.MAX_SIZE] 밖, 칸 수가 맞지 않음, 플레이어 [MAX_PLAYERS] 명 넘음) null */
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
                if (size !in 1..MapGrid.MAX_SIZE) return null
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
