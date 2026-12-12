import kr.jamsuham.core.world.Collision
import kr.jamsuham.core.world.NearCache
import kr.jamsuham.core.world.NearShapes
import kr.jamsuham.core.world.World

/** [n] 의 칸 가운데 실제 충돌 상자와 다른 것의 수 (안 받은 청크는 1번, 받은 곳은 1번이 아니어야 한다) */
private fun wrongCells(w: World, n: NearShapes): Int {
    var wrong = 0
    for (y in 0 until NearShapes.SY) for (z in 0 until NearShapes.SZ) for (x in 0 until NearShapes.SX) {
        val state = w.stateAt(n.x0 + x, n.y0 + y, n.z0 + z)
        val cell = n.cells[(y * NearShapes.SZ + z) * NearShapes.SX + x].toInt() and 0xFF
        val same = n.shapes[cell].map { it / 32.0 } == Collision.boxes(state).toList()
        if (!same || (state < 0) != (cell == 1)) wrong++
    }
    return wrong
}

/** 발 둘레 충돌 모양(`harness near`): 웹 화면이 같은 길을 계산하려고 받는 것이 엔진이 보는 것과 똑같은지 — 서버 없이 */
fun nearTest(): Boolean {
    val c = Checks("near")
    val s = shapeStates()
    val w = flatWorld()
    val put = listOf("door_closed_lower", "door_open_lower", "stairs_north", "fence", "lantern", "piston_head_east", "slab", "trapdoor_open", "torch", "sign", "stone")
    put.forEachIndexed { i, name -> w.setBlock(2 + i, 64 + i % 3, 4 + i % 5, s.getValue(name)) }
    w.setBlock(7, 66, 12, 60_000) // 표에 없는 상태 번호 = 한 칸 블록
    val n = NearShapes.of(w, 8.5, 64.0, 8.5)!!
    c.check("구역: 발 칸을 8의 배수로 내려 −16 부터", n.x0 == -8 && n.y0 == 48 && n.z0 == -8)
    c.check("월드 아래 끝을 같이 줌", n.minY == -64)
    c.check("크기 40×32×40", n.cells.size == 51_200)
    val wrong = wrongCells(w, n)
    c.check("모든 칸이 실제 충돌 상자와 같음 (다른 칸 $wrong)", wrong == 0)
    c.check("0 = 빈 모양, 1 = 꽉 찬 칸(안 받은 청크), 그 뒤는 겹치지 않음 (${n.shapes.size}가지)",
        n.shapes[0].isEmpty() && n.shapes[1].contentEquals(intArrayOf(0, 0, 0, 32, 32, 32)) &&
            n.shapes.drop(2).map { it.toList() }.let { it.toSet().size == it.size && emptyList<Int>() !in it } && n.shapes.size in 8..12)
    c.check("7칸 옮겨도 같은 구역, 8칸이면 다른 구역", NearShapes.of(w, 15.5, 64.0, 8.5)!!.x0 == -8 && NearShapes.of(w, 16.5, 64.0, 8.5)!!.x0 == 0)
    val neg = NearShapes.of(w, -0.5, -10.5, -8.1)!!
    c.check("음수 자리도 내림 (${neg.x0}, ${neg.y0}, ${neg.z0})", neg.x0 == -24 && neg.y0 == -32 && neg.z0 == -32 && wrongCells(w, neg) == 0)
    val low = NearShapes.of(w, 8.5, -60.0, 8.5)!!
    c.check("월드 아래 끝 밖은 빈칸 (청크가 있는 곳만)", low.y0 == -80 && wrongCells(w, low) == 0)

    // 열쇠: 내용이 같으면 같다
    val key0 = n.key
    w.setBlock(8, 100, 8, s.getValue("stone"))
    val keyFar = NearShapes.of(w, 8.5, 64.0, 8.5)!!.key
    w.setBlock(8, 66, 8, s.getValue("stone"))
    val keyNear = NearShapes.of(w, 8.5, 64.0, 8.5)!!.key
    w.setBlock(8, 66, 8, 0)
    val keyBack = NearShapes.of(w, 8.5, 64.0, 8.5)!!.key
    c.check("구역 밖 블록이 바뀌면 열쇠 그대로, 안이면 바뀜", keyFar == key0 && keyNear != key0)
    c.check("되돌리면 열쇠도 되돌아옴 ($key0)", keyBack == key0 && key0.startsWith("-8:48:-8:"))
    c.check("같은 자리라도 구역이 다르면 열쇠가 다름", NearShapes.of(w, 16.5, 64.0, 8.5)!!.key != key0)

    // 캐시
    val cache = NearCache()
    val first = cache.get(w, 8.5, 64.0, 8.5, 1000)
    c.check("그대로면 다시 만들지 않음", cache.get(w, 9.5, 64.0, 8.5, 5000) === first && cache.builds == 1)
    w.setBlock(8, 66, 8, s.getValue("stone"))
    c.check("오래 쉬었으면 블록이 바뀌자마자", cache.get(w, 8.5, 64.0, 8.5, 5001) !== first && cache.builds == 2)
    repeat(10) { w.setBlock(8, 66, 8, if (it % 2 == 0) 0 else 1); cache.get(w, 8.5, 64.0, 8.5, 5010L + it * 10) }
    val burst = cache.builds
    cache.get(w, 8.5, 64.0, 8.5, 5001 + 260)
    c.check("블록만 바뀌면 0.25초에 한 번까지 ($burst → ${cache.builds})", burst == 2 && cache.builds == 3)
    c.check("구역이 바뀌면 바로", cache.get(w, 16.5, 64.0, 8.5, 5270)!!.x0 == 0 && cache.builds == 4)
    c.check("다른 월드(다시 접속)면 바로", cache.get(flatWorld(), 16.5, 64.0, 8.5, 5280)!!.x0 == 0 && cache.builds == 5)

    // 모양이 너무 많은 곳
    val kinds = LinkedHashMap<List<Double>, Int>()
    for (state in 1..30_000) Collision.boxes(state).toList().let { if (it.isNotEmpty()) kinds.putIfAbsent(it, state) }
    val many = flatWorld()
    val stone = Collision.boxes(1).toList()
    val others = kinds.filterKeys { it != stone }.values.toList()
    others.take(253).forEachIndexed { i, state -> many.setBlock(i % 16, 64 + i / 256, i / 16 % 16, state) }
    val full = NearShapes.of(many, 8.5, 64.0, 8.5)
    c.check("모양 254가지까지는 됨 (표에 ${kinds.size}가지)", others.size > 254 && full != null && full.shapes.size == 256 && wrongCells(many, full) == 0)
    many.setBlock(0, 70, 0, others[253])
    c.check("모양 254가지 넘으면 null", NearShapes.of(many, 8.5, 64.0, 8.5) == null)
    val mc = NearCache()
    mc.get(many, 8.5, 64.0, 8.5, 0); mc.get(many, 8.5, 64.0, 8.5, 1000)
    c.check("못 만든 것도 기억해서 되풀이하지 않음", mc.builds == 1)

    // 걸리는 시간 (바쁜 월드: 아홉 청크가 다 있고 블록이 섞여 있음)
    val busy = World().apply { setDimensionMinY(-64) }
    val rnd = java.util.Random(3)
    for (cx in -2..2) for (cz in -2..2) loadFlat(busy, cx, cz)
    repeat(6_000) { busy.setBlock(rnd.nextInt(40) - 8, 48 + rnd.nextInt(32), rnd.nextInt(40) - 8, others[rnd.nextInt(60)]) }
    repeat(300) { NearShapes.of(busy, 8.5, 64.0, 8.5) }
    val ms = LongArray(101) { val t = System.nanoTime(); NearShapes.of(busy, 8.5, 64.0, 8.5); System.nanoTime() - t }.sorted()[50] / 1e6
    println("        → 만들기 중앙값 ${"%.3f".format(ms)}ms")
    c.check("만들기가 느리지 않음", ms < 2.0)
    return c.done()
}
