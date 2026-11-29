import kr.jamsuham.core.world.Collision
import kr.jamsuham.core.world.World

/** 시험이 쓰는 블록 상태 번호 (tools/gen-shapes.js 가 만든 shape-states.properties) */
fun shapeStates(): Map<String, Int> {
    val p = java.util.Properties()
    object {}.javaClass.getResourceAsStream("/shape-states.properties")!!.use { p.load(it.reader()) }
    return p.entries.associate { it.key.toString() to it.value.toString().trim().toInt() }
}

/** 시험용 월드: 청크 (0,0) 에 y -64~63 이 돌인 평평한 땅 (윗면 64). 그 위는 공기 */
fun flatWorld(): World {
    val w = World()
    val buf = io.netty.buffer.Unpooled.buffer()
    repeat(24) { i ->
        val stone = i < 8
        buf.writeShort(if (stone) 4096 else 0)
        buf.writeByte(0); writeVar(buf, if (stone) 1 else 0); writeVar(buf, 0)
        buf.writeByte(0); writeVar(buf, 1); writeVar(buf, 0)
    }
    w.setDimensionMinY(-64)
    w.loadChunk(0, 0, buf)
    return w
}

private fun Checks.near(name: String, got: Double, want: Double, tolerance: Double = 1e-6) =
    check("$name (값 ${"%.4f".format(got)}, 기대 $want)", kotlin.math.abs(got - want) <= tolerance)

private fun Checks.between(name: String, got: Double, lo: Double, hi: Double) =
    check("$name (값 ${"%.4f".format(got)}, 기대 $lo ~ $hi)", got in lo..hi)

/**
 * 블록 충돌 상자(`harness shapes`): 블록마다 실제 게임의 충돌 모양으로 판단하는지.
 * 돌 바닥(윗면 y=64) 위에 블록을 놓고, 플레이어 상자(폭 0.6, 키 1.8)가 겹치는지·어디에 내려서는지 본다.
 */
fun shapesTest(): Boolean {
    val c = Checks("shapes")
    val st = shapeStates()
    val w = flatWorld()
    fun put(x: Int, y: Int, z: Int, name: String) = w.setBlock(x, y, z, st.getValue(name))
    /** (x, z) 위 높이 66 에서 떨어뜨렸을 때 발이 닿는 높이 */
    fun landing(x: Double, z: Double) = 66.0 - w.dropDistance(x, 66.0, z, 3.0)

    // 자료
    c.check("자료를 읽음", Collision.loaded)
    c.check("돌 = 한 칸 상자 하나", Collision.boxes(1).contentEquals(doubleArrayOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)))
    c.check("공기 = 상자 없음", Collision.boxes(0).isEmpty())
    c.check("마지막 상태(27865, 화분)는 표에 있음", Collision.boxes(27865).let { it.size == 6 && it[3] - it[0] < 1.0 })
    c.check("표 밖의 상태(27866)는 한 칸 블록", Collision.boxes(27866).contentEquals(doubleArrayOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)))

    // 평평한 땅
    c.check("땅 위에 서면 안 겹침", !w.collides(7.5, 64.0, 7.5))
    c.check("땅에 묻히면 겹침", w.collides(7.5, 63.9, 7.5))
    c.near("땅에 서 있으면 떨어질 거리 0", w.dropDistance(7.5, 64.0, 7.5, 0.001), 0.0)
    c.near("0.3 위에서는 0.3", w.dropDistance(7.5, 64.3, 7.5, 1.0), 0.3)
    c.near("닿는 바닥이 없으면 끝까지", w.dropDistance(7.5, 66.0, 7.5, 1.0), 1.0)

    // 통과하는 블록
    put(2, 64, 2, "sign"); put(2, 64, 4, "wall_sign"); put(4, 64, 2, "torch"); put(6, 64, 2, "wall_torch")
    c.check("서 있는 표지판 통과", !w.collides(2.5, 64.0, 2.5))
    c.check("벽 표지판 통과", !w.collides(2.5, 64.0, 4.5))
    c.check("횃불 통과", !w.collides(4.5, 64.0, 2.5))
    c.check("벽 횃불 통과", !w.collides(6.5, 64.0, 2.5))

    // 문 (북쪽을 보는 문: 닫히면 판이 칸의 남쪽 끝 z 13/16~1, 열리면 서쪽 끝 x 0~3/16)
    put(4, 64, 4, "door_closed_lower"); put(4, 65, 4, "door_closed_upper")
    c.check("닫힌 문: 판에 닿으면 겹침", w.collides(4.5, 64.0, 4.7))
    c.check("닫힌 문: 윗칸의 판도 겹침", w.collides(4.5, 65.0, 4.7))
    c.check("닫힌 문: 판이 없는 북쪽 절반은 안 겹침", !w.collides(4.5, 64.0, 4.3))
    put(6, 64, 6, "door_open_lower"); put(6, 65, 6, "door_open_upper")
    c.check("열린 문: 가운데 북쪽 안 겹침", !w.collides(6.5, 64.0, 6.3))
    c.check("열린 문: 가운데 남쪽 안 겹침", !w.collides(6.5, 64.0, 6.7))
    c.check("열린 문: 옆으로 간 판에는 겹침", w.collides(6.2, 64.0, 6.5))

    // 다락문
    put(8, 64, 8, "trapdoor_closed"); put(10, 64, 10, "trapdoor_open")
    c.near("닫힌 다락문 위에 섬 (3/16)", landing(8.5, 8.5), 64.1875)
    c.check("열린 다락문: 가운데 안 겹침", !w.collides(10.5, 64.0, 10.5))
    c.check("열린 다락문: 세워진 판에는 겹침", w.collides(10.5, 64.0, 10.7))

    // 반 블록·계단 (북쪽을 보는 계단: 남쪽 절반이 낮고 북쪽 절반이 높다)
    put(12, 64, 2, "slab"); put(12, 64, 5, "stairs_north")
    c.near("반 블록 위", landing(12.5, 2.5), 64.5)
    c.near("계단 낮은 쪽", landing(12.5, 5.85), 64.5)
    c.near("계단 높은 쪽", landing(12.5, 5.2), 65.0)

    // 울타리 (가운데 기둥, 높이 1.5)
    put(2, 64, 8, "fence")
    c.check("울타리: 옆 칸 가운데는 안 겹침", !w.collides(3.5, 64.0, 8.5))
    c.check("울타리: 기둥에 붙으면 겹침", w.collides(2.9, 64.0, 8.5))
    c.check("울타리 위 칸(65.2)에서도 겹침", w.collides(2.5, 65.2, 8.5))
    c.check("울타리: 65.5 에서는 안 겹침", !w.collides(2.5, 65.5, 8.5))

    // 얇은 블록
    put(5, 64, 9, "lantern"); put(8, 64, 12, "ladder"); put(11, 64, 8, "pane")
    c.check("랜턴: 가운데는 겹침", w.collides(5.5, 64.0, 9.5))
    c.check("랜턴: 칸 모서리 쪽은 안 겹침", !w.collides(6.0, 64.0, 9.5))
    c.check("사다리: 벽 쪽 판에는 겹침", w.collides(8.5, 64.0, 12.7))
    c.check("사다리: 판이 없는 쪽은 안 겹침", !w.collides(8.5, 64.0, 12.3))
    c.check("유리판: 가운데 기둥은 겹침", w.collides(11.5, 64.0, 8.5))
    c.check("유리판: 기둥 옆은 안 겹침", !w.collides(11.95, 64.0, 8.5))

    // 옆 칸으로 나온 상자 (피스톤 머리의 팔이 서쪽 칸으로 0.25 나온다, 높이 0.375~0.625)
    put(8, 64, 2, "piston_head_east")
    c.check("옆 칸에서 넘어온 상자에 겹침", w.collides(7.5, 64.0, 2.5))
    c.check("그 상자 위로 올라가면 안 겹침", !w.collides(7.5, 64.7, 2.5))

    // 그대로 두는 것
    put(14, 64, 12, "scaffolding")
    c.check("비계는 통과", !w.collides(14.5, 64.0, 12.5))
    w.setBlock(2, 64, 12, 40000)
    c.check("모르는 상태는 한 칸 블록", w.collides(2.5, 64.0, 12.5) && kotlin.math.abs(landing(2.5, 12.5) - 65.0) < 1e-6)
    c.check("청크가 없는 곳은 벽", w.collides(-5.5, 64.0, 5.5))
    return c.done()
}
