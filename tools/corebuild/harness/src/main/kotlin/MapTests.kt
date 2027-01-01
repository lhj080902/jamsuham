import kr.jamsuham.core.cloud.MapGrid
import kr.jamsuham.core.cloud.MapNpc
import kr.jamsuham.core.cloud.MapPlayer
import kr.jamsuham.core.cloud.MapView
import kr.jamsuham.core.cloud.NpcRef
import kr.jamsuham.core.cloud.json
import kr.jamsuham.core.cloud.npcRef
import kr.jamsuham.core.cloud.parseNear
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kr.jamsuham.cloud.MapCache
import kr.jamsuham.cloud.TopView
import kr.jamsuham.core.world.BlockColors
import kr.jamsuham.core.world.MoveState
import kr.jamsuham.core.world.NearShapes
import java.util.Base64

// 지도 격자 시험 (`harness mapgrid`, 서버 없이). 계획: docs/superpowers/plans/2026-12-08-web-phase4-map.md Task 1
// 땅은 MoveTests 의 flatWorld() — 청크 (0,0) 하나(블록 x·z 0~15), y −64~63 이 돌(상태 1), 그 위는 공기. 발 높이 64.

/** 격자의 (x, z) 칸 → (0xRRGGBB, dy) */
private fun cellOf(g: MapGrid, x: Int, z: Int): Pair<Int, Int> {
    val i = ((z - g.z0) * g.size + (x - g.x0)) * 4
    val rgb = ((g.cells[i].toInt() and 0xFF) shl 16) or ((g.cells[i + 1].toInt() and 0xFF) shl 8) or (g.cells[i + 2].toInt() and 0xFF)
    return rgb to g.cells[i + 3].toInt()
}

/** 앱 MapPanel.shade 와 같은 계산을 시험 쪽에서 따로 */
private fun times(argb: Int, f: Float): Int {
    val r = minOf(255, (((argb shr 16) and 0xFF) * f).toInt())
    val g = minOf(255, (((argb shr 8) and 0xFF) * f).toInt())
    val b = minOf(255, ((argb and 0xFF) * f).toInt())
    return (r shl 16) or (g shl 8) or b
}

fun mapGridTest(): Boolean {
    val c = Checks("mapgrid")
    val stone = BlockColors.of(1)
    val plain = stone and 0xFFFFFF
    val none = TopView.NONE.toInt()
    c.check("돌 색을 읽음", stone != 0)

    // ---- 위에서 본 색
    val g1 = TopView.grid(flatWorld(), 8, 8, 64, 4, "w")
    c.check("땅: 크기·시작 칸·발 높이·월드", g1.size == 9 && g1.x0 == 4 && g1.z0 == 4 && g1.cells.size == 9 * 9 * 4 && g1.feet == 64 && g1.world == "w")
    c.check("땅: 돌 색 그대로(dy −1)", cellOf(g1, 8, 8) == (plain to -1) && cellOf(g1, 4, 12) == (plain to -1))

    val w2 = flatWorld().also { it.setBlock(9, 64, 8, 1) }
    val g2 = TopView.grid(w2, 8, 8, 64, 4, "w")
    c.check("발 높이의 벽은 ×1.3 (줄은 북→남, 칸은 서→동)",
        cellOf(g2, 9, 8) == (times(stone, 1.3f) to 0) && TopView.shade(stone, 0) == times(stone, 1.3f) && cellOf(g2, 8, 9).second == -1)

    val w3 = flatWorld()
    for (y in 62..63) w3.setBlock(12, y, 8, 0)
    for (y in 54..63) w3.setBlock(10, y, 8, 0)
    for (y in 20..63) w3.setBlock(11, y, 8, 0)
    val g3 = TopView.grid(w3, 8, 8, 64, 4, "w")
    c.check("얕은 구덩이는 조금 어둡게 (dy −3 → ×0.86)", cellOf(g3, 12, 8) == (times(stone, maxOf(0.4f, 1f - 0.07f * 2)) to -3))
    c.check("깊은 구덩이는 0.4 아래로 안 내려감 (dy −11)", cellOf(g3, 10, 8) == (times(stone, 0.4f) to -11))
    c.check("발−40 까지 블록이 없으면 빈칸", cellOf(g3, 11, 8) == (0 to none))

    val w4 = flatWorld().also { it.setBlock(8, 70, 8, 1); it.setBlock(6, 80, 6, 1) }
    val g4 = TopView.grid(w4, 8, 8, 64, 4, "w")
    c.check("실내: 머리 위에 블록이 있으면 모든 칸이 지붕을 건너뜀", cellOf(g4, 8, 8) == (plain to -1) && cellOf(g4, 6, 6) == (plain to -1))

    val w5 = flatWorld().also { it.setBlock(6, 80, 6, 1) }
    c.check("실외: 높은 블록도 보임 (dy 16 → ×1.3)", cellOf(TopView.grid(w5, 8, 8, 64, 4, "w"), 6, 6) == (times(stone, 1.3f) to 16))

    val top = flatWorld().also { it.setBlock(8, 88, 8, 1); it.setBlock(6, 80, 6, 1) }
    val above = flatWorld().also { it.setBlock(8, 89, 8, 1); it.setBlock(6, 80, 6, 1) }
    c.check("실내 판단은 내 칸의 발+2 ~ 발+24",
        cellOf(TopView.grid(top, 8, 8, 64, 4, "w"), 6, 6).second == -1 && cellOf(TopView.grid(above, 8, 8, 64, 4, "w"), 6, 6).second == 16)

    val g6 = TopView.grid(flatWorld(), 1, 1, 64, 4, "w")
    c.check("불러온 청크 밖은 빈칸", cellOf(g6, -2, -2) == (0 to none) && cellOf(g6, 2, 2).second == -1)

    c.check("반경은 4~162 로 자름",
        TopView.grid(flatWorld(), 8, 8, 64, 1000, "w").size == 325 && TopView.grid(flatWorld(), 8, 8, 64, 0, "w").size == 9)

    // ---- 응답 모양
    val uuid = "0f3c1f9e-7f3a-4a66-9d1e-2b9c0e4a1b2c"
    val me = MoveState(null, 0, 0, 10.500000000000002, 64.0, -3.5, 0.0, 0.0, 0.0, true, false, 90f)
    val near = NearShapes.of(w2, 8.5, 64.0, 8.5)!!
    val v = MapView("k1", 10.5, 64.0, -3.5, 90f, "minecraft:overworld", listOf(MapPlayer(77, uuid, 1.256, -2.0)), 10, -6, g2, 4321, me, near.key, near)
    val back = MapView.parse(v.json())
    val bg = back?.grid
    c.check("JSON 왕복",
        back != null && back.key == "k1" && back.world == "minecraft:overworld" && back.x == 10.5 && back.y == 64.0 && back.z == -3.5 && back.yaw == 90f &&
            back.doorX == 10 && back.doorZ == -6 && bg != null && bg.size == 9 && bg.x0 == 4 && bg.z0 == 4 &&
            bg.feet == 64 && bg.world == "w" && bg.cells.contentEquals(g2.cells) &&
            back.players.singleOrNull()?.let { it.id == 77 && it.uuid == uuid && it.x == 1.26 && it.z == -2.0 } == true)
    val nb = back?.near
    c.check("JSON 왕복: 시계·내 상태(반올림 없이)·발 둘레 지형 (3.7.0)", back != null && back.t == 4321L && back.me == me && back.nk == near.key && nb != null && nb.key == near.key &&
        nb.x0 == near.x0 && nb.y0 == near.y0 && nb.z0 == near.z0 && nb.minY == near.minY && nb.cells.contentEquals(near.cells) &&
        nb.shapes.map { it.toList() } == near.shapes.map { it.toList() })
    fun nearWith(change: (JsonObject) -> Unit) = parseNear(near.json().also(change))
    fun shapes(vararg s: List<Int>) = JsonArray().also { a -> for (l in s) a.add(JsonArray().also { b -> for (n in l) b.add(n) }) }
    val full = listOf(0, 0, 0, 32, 32, 32)
    c.check("망가진 발 둘레 지형은 null", nearWith {} != null &&
        nearWith { it.addProperty("cells", Base64.getEncoder().encodeToString(ByteArray(100))) } == null && nearWith { it.addProperty("cells", "!!") } == null &&
        nearWith { it.add("shapes", shapes(emptyList())) } == null && nearWith { it.add("shapes", shapes(emptyList(), full.dropLast(1))) } == null &&
        nearWith { it.add("shapes", shapes(emptyList(), listOf(0, 0, 0, 32, 65, 32))) } == null && nearWith { it.add("shapes", shapes(emptyList(), listOf(0, -33, 0, 32, 32, 32))) } == null &&
        nearWith { it.add("shapes", shapes(*Array(257) { full })) } == null && nearWith { it.addProperty("sx", 41) } == null && nearWith { it.remove("k") } == null && nearWith { it.remove("minY") } == null &&
        nearWith { o -> o.addProperty("cells", Base64.getEncoder().encodeToString(ByteArray(near.cells.size) { -1 })) } == null)
    val bare = MapView("k2", 0.0, 64.0, 0.0, 0f, "w", emptyList(), null, null, null).json()
    c.check("격자·문·내 상태·지형이 없으면 JSON 에도 없음", !bare.has("grid") && !bare.has("door") && !bare.has("me") && !bare.has("near") && MapView.parse(bare)?.let { it.grid == null && it.doorX == null } == true)

    // NPC (3.14.0)
    val nv = MapView("k3", 0.5, 64.0, 0.5, 0f, "w", emptyList(), null, null, null, npcs = listOf(MapNpc(-7, "상점 주인", 1.256, -2.0), MapNpc(9, "NPC", 3.0, 4.5)), npc = -7)
    fun npcsOf(o: JsonObject) = MapView.parse(o)?.npcs?.map { listOf(it.id, it.name, it.x, it.z) }
    c.check("JSON 왕복: NPC 의 번호·이름·자리와 지금 누를 것", npcsOf(nv.json()) == listOf(listOf(-7, "상점 주인", 1.26, -2.0), listOf(9, "NPC", 3.0, 4.5)) && MapView.parse(nv.json())?.npc == -7)
    c.check("NPC 를 모르는 예전 서버의 답도 읽음, NPC 가 없으면 JSON 에도 없음", npcsOf(v.json()) == emptyList<List<Any>>() && MapView.parse(v.json())?.npc == null && !v.json().has("npcs") && !v.json().has("npc"))
    fun many(n: Int, name: String) = nv.json().also { o -> o.add("npcs", JsonArray().also { a -> repeat(n) { i -> a.add(JsonObject().apply { addProperty("id", i); addProperty("n", name); addProperty("x", 0); addProperty("z", 0) }) } }) }
    c.check("NPC 는 500개까지, 이름은 24자까지", npcsOf(many(500, "가".repeat(40)))?.let { it.size == 500 && it[0][1] == "가".repeat(24) } == true && npcsOf(many(501, "가")) == null)
    c.check("누를 NPC 한 줄: 왕복, 없거나 모양이 틀리면 null", npcRef(NpcRef(-7, "상점 주인").json()) == NpcRef(-7, "상점 주인") && npcRef(null) == null && npcRef(JsonObject()) == null &&
        npcRef(JsonObject().apply { addProperty("id", "7"); addProperty("n", "가") }) == null && npcRef(JsonObject().apply { addProperty("id", 7); addProperty("n", "가".repeat(40)) }) == NpcRef(7, "가".repeat(24)))

    fun withGrid(size: Int, bytes: Int): JsonObject = v.json().also {
        it.getAsJsonObject("grid").addProperty("size", size)
        it.getAsJsonObject("grid").addProperty("cells", Base64.getEncoder().encodeToString(ByteArray(bytes)))
    }
    c.check("격자 길이가 틀리면 null", MapView.parse(withGrid(9, 10)) == null)
    c.check("격자 크기는 1~325", MapView.parse(withGrid(325, 325 * 325 * 4)) != null && MapView.parse(withGrid(326, 326 * 326 * 4)) == null &&
        MapView.parse(withGrid(0, 0)) == null)
    val crowd = v.json().also { o -> o.add("players", JsonArray().also { a -> repeat(501) { a.add(JsonObject().apply { addProperty("id", 1); addProperty("u", uuid); addProperty("x", 0); addProperty("z", 0) }) } }) }
    c.check("플레이어는 500명까지", MapView.parse(crowd) == null)
    c.check("엉뚱한 JSON 은 null (예외 없음)", MapView.parse(JsonObject()) == null && MapView.parse(JsonObject().apply { addProperty("key", 3) }) == null)

    // ---- 캐시
    val cw = flatWorld()
    val cache = MapCache()
    val k1 = cache.get(cw, "w", 8, 8, 64, 4, 1000).first
    val builtOnce = cache.builds == 1
    cw.setBlock(9, 64, 8, 1)
    val k2 = cache.get(cw, "w", 8, 8, 64, 4, 1500).first
    c.check("캐시: 같은 자리에서 블록만 바뀌면 1초 안에는 다시 만들지 않음", builtOnce && cache.builds == 1 && k2 == k1)
    val (k3, g3c) = cache.get(cw, "w", 8, 8, 64, 4, 2100)
    c.check("캐시: 1초가 지나면 새로 만듦(바뀐 블록이 보임)", cache.builds == 2 && k3 != k1 && cellOf(g3c!!, 9, 8).second == 0)
    val k4 = cache.get(cw, "w", 8, 8, 64, 4, 2200).first
    c.check("캐시: 아무것도 안 바뀌면 그대로", cache.builds == 2 && k4 == k3)
    cache.get(cw, "w", 9, 8, 64, 4, 2200)
    val movedBuilt = cache.builds == 3
    cache.get(cw, "w", 9, 8, 65, 4, 2200)
    val feetBuilt = cache.builds == 4
    cache.get(cw, "w", 9, 8, 65, 6, 2200)
    c.check("캐시: 자리·발 높이·반경이 바뀌면 바로 다시 만듦", movedBuilt && feetBuilt && cache.builds == 5)

    // 검토 I1 (3.4.0): 반경이 다른 두 창(폰·컴퓨터)이 같은 잠수를 봐도 캐시를 같이 쓰고, 화면이 이미 가진 지도는 만들지 않는다
    val tw = flatWorld()
    val two = MapCache()
    repeat(3) {
        two.get(tw, "w", 8, 8, 64, 20, 5000)
        two.get(tw, "w", 8, 8, 64, 37, 5000)
    }
    c.check("캐시: 반경이 다른 두 창이 번갈아 물어도 반경마다 한 번만 만듦", two.builds == 2)
    val (kA, gA) = two.get(tw, "w", 8, 8, 64, 4, 5000)
    two.get(tw, "w", 8, 8, 64, 6, 5000)
    two.get(tw, "w", 8, 8, 64, 8, 5000)
    val k10 = two.get(tw, "w", 8, 8, 64, 10, 5000).first // 자리는 셋까지 — 반경 4 는 밀려남
    val (kA2, gA2) = two.get(tw, "w", 8, 8, 64, 4, 5000, known = kA)
    c.check("캐시: 화면이 가진 key 와 같으면 만들지 않고 격자 없이 (캐시에서 밀려난 자리여도)", gA != null && kA2 == kA && gA2 == null && two.builds == 6)
    tw.setBlock(9, 64, 8, 1)
    val (kB, gB) = two.get(tw, "w", 8, 8, 64, 10, 5300, known = k10)
    c.check("캐시: 바쁜 서버에서 1초 안이면 화면이 가진 옛 key 그대로 격자 없이", kB == k10 && gB == null && two.builds == 6)
    two.get(tw, "w", 8, 8, 64, 4, 5000)
    c.check("캐시: 자리는 셋까지 (밀려난 반경을 다시 물으면 새로 만듦)", two.builds == 7)

    val wa = flatWorld()
    val wb = flatWorld()
    val other = MapCache()
    val ka = other.get(wa, "w", 8, 8, 64, 4, 0).first
    val kb = other.get(wb, "w", 8, 8, 64, 4, 0).first
    val kn = other.get(wb, "minecraft:the_nether", 8, 8, 64, 4, 0).first
    c.check("캐시: 다른 World·다른 월드 이름이면 key 가 다르고 바로 새로 만듦", ka != kb && kb != kn && other.builds == 3)

    return c.done()
}
