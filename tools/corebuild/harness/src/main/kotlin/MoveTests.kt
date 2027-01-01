import kr.jamsuham.core.*
import kr.jamsuham.core.world.Body
import kr.jamsuham.core.world.Collision
import kr.jamsuham.core.world.World
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** 시험이 쓰는 블록 상태 번호 (tools/gen-shapes.js 가 만든 shape-states.properties) */
fun shapeStates(): Map<String, Int> {
    val p = java.util.Properties()
    object {}.javaClass.getResourceAsStream("/shape-states.properties")!!.use { p.load(it.reader()) }
    return p.entries.associate { it.key.toString() to it.value.toString().trim().toInt() }
}

/** 시험용 월드: 청크 (0,0) 에 y -64~63 이 돌인 평평한 땅 (윗면 64). 그 위는 공기 */
fun flatWorld(): World = World().apply { setDimensionMinY(-64); loadFlat(this, 0, 0) }

/** 그 자리에 y -64~63 이 돌인 청크를 넣는다 */
fun loadFlat(w: World, cx: Int, cz: Int) {
    val buf = io.netty.buffer.Unpooled.buffer()
    repeat(24) { i ->
        val stone = i < 8
        buf.writeShort(if (stone) 4096 else 0)
        buf.writeByte(0); writeVar(buf, if (stone) 1 else 0); writeVar(buf, 0)
        buf.writeByte(0); writeVar(buf, 1); writeVar(buf, 0)
    }
    w.loadChunk(cx, cz, buf)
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
    c.check("닿는 바닥이 없으면 정확히 그 값 (65.0 에서 0.6)", w.dropDistance(7.5, 65.0, 7.5, 0.6) == 0.6)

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

open class Lines : SessionListener {
    val got = CopyOnWriteArrayList<String>()
    @Volatile var state: SessionState? = null
    override fun onLine(line: LogLine) { got += line.text.plain }
    override fun onStatus(status: SessionStatus) { state = status.state }
    fun has(text: String) = got.any { it.contains(text) }
}

fun moveSession(port: String, listener: SessionListener, log: CoreLog = CoreLog { _, _, _ -> }) = AfkSession(File("$TMP/data"),
    SessionConfig("127.0.0.1:$port", walkOnJoin = false), { JoinCredentials.offline("Tester") }, listener, log = log, dns = null)

/**
 * 넉백(`harness knock <포트>`, 시험 서버 장면 `knock` 1.21.4): 서버가 보낸 속도대로 밀려나는지.
 * 서버가 차례마다 채팅으로 알리고("KNOCK …") 여기서 그 뒤의 위치를 잰다. 처음 자리는 (10.5, 64, -3.5).
 */
fun knockTest(port: String): Boolean {
    val c = Checks("knock")
    val l = Lines()
    val s = moveSession(port, l)
    s.start()
    fun x() = s.liveConnection?.currentX ?: Double.NaN
    fun y() = s.liveConnection?.currentY ?: Double.NaN
    fun z() = s.liveConnection?.currentZ ?: Double.NaN
    fun mark(name: String) = waitFor(25_000) { l.has("KNOCK $name") }
    fun still(x0: Double, z0: Double) = kotlin.math.abs(x() - x0) < 0.01 && kotlin.math.abs(z() - z0) < 0.01 && y() == 64.0

    c.check("청크가 옴", mark("chunks") && waitFor(5_000) { s.liveConnection?.canWalk == true })
    Thread.sleep(1200)
    c.check("청크보다 먼저 온 속도는 버림 (x ${x()}, z ${z()})", l.has("KNOCK early") && still(10.5, -3.5))
    mark("other"); Thread.sleep(800)
    c.check("남의 속도로는 안 움직임", still(10.5, -3.5))
    mark("self"); Thread.sleep(2000)
    c.between("내 속도: 동쪽으로 밀려남", x() - 10.5, 1.5, 2.5)
    c.check("내 속도: 땅에 다시 섬, 옆으로는 그대로 (y ${y()}, z ${z()})", y() == 64.0 && kotlin.math.abs(z() + 3.5) < 0.01)
    val x1 = x()
    mark("empty"); Thread.sleep(1000)
    c.check("넉백 없는 폭발: 안 움직이고 접속 유지", still(x1, -3.5) && l.state == SessionState.ONLINE)
    mark("boom"); Thread.sleep(2000)
    c.between("폭발 넉백: 남쪽으로 밀려남", z() + 3.5, 1.5, 3.0)
    c.check("폭발 넉백: 땅에 다시 섬 (y ${y()})", y() == 64.0 && kotlin.math.abs(x() - x1) < 0.01)
    mark("tp"); Thread.sleep(1500)
    c.between("텔레포트에 실린 속도: 그 자리에서 동쪽으로 미끄러짐", x() - 10.5, 0.7, 1.1)
    c.check("텔레포트: 높이·옆은 그 자리 (y ${y()}, z ${z()})", y() == 64.0 && kotlin.math.abs(z() + 3.5) < 0.01)
    // 속도를 10ms 마다 받아도 초당 20틱(위치도 그만큼)을 넘기지 않는다 — 넘으면 서버에는 빠르게 움직이는 핵처럼 보인다
    waitFor(10_000) { l.has("KNOCK rate") }
    val rate = l.got.lastOrNull { it.contains("KNOCK rate") }?.substringAfter("KNOCK rate")?.trim()?.toIntOrNull() ?: -1
    c.between("속도를 아주 자주 받아도 1.2초 동안 보낸 위치는 초당 20번꼴", rate.toDouble(), 15.0, 40.0)
    c.check("끝까지 접속 유지", l.state == SessionState.ONLINE)
    s.stop(); Thread.sleep(500)
    return c.done()
}

/**
 * 웅크림이 서버와 어긋나지 않는지(`harness sneakroof <포트>`, 시험 서버 장면 `sneakroof` 1.21.4): 머리 위 1.5칸에 천장이 있는 땅.
 * 풀려 해도 못 푸는 자리에서 버튼이 실제 상태를 보여 주는지, 서버가 바뀌면(로그인을 다시 받음) 다시 알리는지, 죽으면 꺼지는지.
 */
fun sneakRoofTest(port: String): Boolean {
    val c = Checks("sneakroof")
    val l = Lines()
    val s = moveSession(port, l)
    s.start()
    fun count(text: String) = l.got.count { it.contains(text) }
    c.check("접속·청크", waitFor(15_000) { l.has("READY") } && waitFor(5_000) { s.liveConnection?.canWalk == true })
    s.setSneak(true)
    c.check("켜면 서버가 웅크림을 받음", waitFor(5_000) { l.has("SNEAK on") } && s.sneaking)
    s.setSneak(false)
    Thread.sleep(1500)
    c.check("낮은 천장 아래에서는 풀리지 않음 (서버에도 풀림을 안 보냄)", s.sneaking && !l.has("SNEAK off"))
    s.sendChat("relogin")
    c.check("서버가 로그인을 다시 보냄", waitFor(5_000) { l.has("RELOGIN") })
    c.check("서버가 바뀌면 웅크림을 다시 알림", waitFor(5_000) { count("SNEAK on") == 2 } && s.sneaking)
    s.sendChat("die")
    c.check("죽음", waitFor(5_000) { l.has("DIED") })
    c.check("죽으면 낮은 천장 아래에서도 꺼짐", waitFor(5_000) { l.has("SNEAK off") } && !s.sneaking)
    Thread.sleep(1200)
    c.check("꺼진 채로 있음 (${l.got.filter { it.contains("SNEAK") }})", !s.sneaking && count("SNEAK off") == 1 && count("SNEAK on") == 2)
    c.check("접속 유지", l.state == SessionState.ONLINE)
    s.stop(); Thread.sleep(500)
    return c.done()
}

/**
 * 웅크리기(`harness sneak <포트>`, 시험 서버 장면 `sneak` — 모든 버전): 켜고 끄는 것이 서버에 그대로 전해지는지.
 * 서버가 받은 웅크림을 채팅("SNEAK on"/"SNEAK off")으로 돌려준다. 청크를 보내지 않는 서버라 걸을 수 없는 상태에서의 확인이기도 하다.
 */
fun sneakTest(port: String): Boolean {
    val c = Checks("sneak")
    val l = Lines()
    val s = moveSession(port, l)
    s.start()
    c.check("접속", waitFor(15_000) { l.has("READY") })
    Thread.sleep(300)
    c.check("처음에는 꺼짐", !s.sneaking)
    s.setSneak(true)
    c.check("켜면 서버가 웅크림을 받음", waitFor(5_000) { l.has("SNEAK on") })
    c.check("켜진 상태로 보임", s.sneaking)
    s.setSneak(true) // 같은 값을 또 넣어도 다시 보내지 않는다
    Thread.sleep(1500)
    s.setSneak(false)
    c.check("끄면 서버가 풀림을 받음", waitFor(5_000) { l.has("SNEAK off") })
    c.check("꺼진 상태로 보임", !s.sneaking)
    Thread.sleep(1500)
    val echo = l.got.filter { it.contains("SNEAK") }
    c.check("한 번씩, 순서대로 ($echo)", echo.size == 2 && echo[0].contains("SNEAK on") && echo[1].contains("SNEAK off"))
    c.check("접속 유지", l.state == SessionState.ONLINE)
    s.stop(); Thread.sleep(500)
    return c.done()
}

/**
 * 이동 물리(`harness physics`): 서버 없이 Body 만으로 걷기·멈춤·점프·올라서기·넉백·웅크리기를 본다.
 * 값은 실제 게임(1.21.4)의 것: 가속 0.098, 마찰 0.546 → 걷기 틱당 0.2158칸.
 */
fun physicsTest(): Boolean {
    val c = Checks("physics")
    val st = shapeStates()
    fun World.put(x: Int, y: Int, z: Int, name: String) = setBlock(x, y, z, st.getValue(name))
    fun body(w: World, x: Double, z: Double, y: Double = 64.0) = Body(w).also { it.x = x; it.y = y; it.z = z }
    fun Body.run(ticks: Int, ax: Double = 0.0, az: Double = 0.0, jump: Boolean = false) = repeat(ticks) { tick(ax, az, jump) }
    /** 멈출 때까지 돌린 틱 수 (최대 [max]) */
    fun Body.settle(max: Int = 60): Int { var n = 0; while (active && n < max) { tick(0.0, 0.0, false); n++ }; return n }
    fun f(v: Double) = "%.3f".format(v)

    // ---- 걷기
    run {
        val b = body(flatWorld(), 8.5, 12.5)
        b.tick(0.0, -1.0, false)
        c.near("걷기: 첫 틱 0.098", 12.5 - b.z, 0.098)
        b.run(39, az = -1.0)
        val z = b.z
        b.tick(0.0, -1.0, false)
        c.near("걷기: 40틱 뒤 틱당 0.2158", z - b.z, 0.2158, 0.001)
        c.check("걷기: 땅에 그대로 서 있음", b.y == 64.0 && b.onGround)
        // 멈춤
        val z0 = b.z
        val ticks = b.settle()
        c.check("멈춤: 8틱 안에 멈춤 ($ticks)", ticks <= 8 && !b.active && b.vz == 0.0)
        c.between("멈춤: 미끄러진 거리", z0 - b.z, 0.2, 0.3)
        val zStop = b.z
        b.run(5)
        c.check("멈춤: 멈춘 뒤에는 안 움직임", b.z == zStop)
    }
    run {
        val b = body(flatWorld(), 4.5, 12.5)
        b.run(40, ax = 1.0, az = -1.0)
        val x = b.x
        val z = b.z
        b.tick(1.0, -1.0, false)
        c.near("걷기: 대각선도 같은 빠르기", kotlin.math.hypot(b.x - x, b.z - z), 0.2158, 0.001)
        val b2 = body(flatWorld(), 4.5, 12.5)
        b2.run(40, ax = 0.3)
        val x2 = b2.x
        b2.tick(0.3, 0.0, false)
        c.near("걷기: 조이스틱을 조금만 기울여도 같은 빠르기", b2.x - x2, 0.2158, 0.001)
    }
    run {
        // 접속 때의 한두 걸음: 북 8틱 → 남 8틱. 방향을 바꾼 직후에도 잠깐 더 가므로 가장 멀리 간 곳을 잰다
        val b = body(flatWorld(), 8.5, 8.5)
        var far = 0.0
        repeat(8) { b.tick(0.0, -1.0, false); far = maxOf(far, 8.5 - b.z) }
        repeat(8) { b.tick(0.0, 1.0, false); far = maxOf(far, 8.5 - b.z) }
        b.settle()
        c.check("접속 걸음: 1칸 넘게 갔다가 (${f(far)})", far > 1.0)
        c.check("접속 걸음: 딱 처음 자리로 돌아옴 (${f(b.z - 8.5)})", kotlin.math.abs(b.z - 8.5) < 0.01)
    }

    // ---- 점프
    run {
        val b = body(flatWorld(), 8.5, 8.5)
        b.tick(0.0, 0.0, true)
        var top = b.y
        var n = 0
        while (!b.onGround && n++ < 40) { b.tick(0.0, 0.0, false); top = maxOf(top, b.y) }
        c.between("점프: 가장 높은 곳", top - 64.0, 1.2, 1.3)
        c.check("점프: 다시 64.0 에 정확히 섬", b.y == 64.0 && b.onGround)
    }

    // ---- 올라서기
    run {
        val w = flatWorld()
        w.put(8, 64, 8, "slab"); w.setBlock(4, 64, 8, 1)
        w.put(12, 64, 8, "stairs_north"); w.setBlock(12, 64, 7, 1)
        val slab = body(w, 8.5, 10.5)
        var n = 0
        while (slab.z > 8.9 && n++ < 40) slab.tick(0.0, -1.0, false)
        c.near("반 블록: 점프 없이 올라섬", slab.y, 64.5)
        val block = body(w, 4.5, 10.5)
        block.run(40, az = -1.0)
        c.between("한 칸 블록: 막힘", block.z, 9.3, 9.45)
        c.check("한 칸 블록: 막힌 축의 속도 0, 높이 그대로", block.vz == 0.0 && block.y == 64.0)
        val hop = body(w, 4.5, 10.5)
        n = 0
        while (hop.z > 8.9 && n++ < 80) hop.tick(0.0, -1.0, true)
        c.check("한 칸 블록: 점프하며 걸으면 올라감 (z ${f(hop.z)}, y ${f(hop.y)})", hop.z <= 8.9 && hop.y >= 65.0)
        val stairs = body(w, 12.5, 10.5)
        n = 0
        while (stairs.z > 7.6 && n++ < 60) stairs.tick(0.0, -1.0, false)
        c.near("계단: 걸어서 한 칸(두 단) 올라감", stairs.y, 65.0)
        // 빠르게 밀려도 한 틱에 올라서는 것은 한 번(0.6칸 이하) — 실제 게임과 같다. 여러 단을 한꺼번에 오르면 서버에는 핵으로 보인다
        val shoved = body(w, 12.5, 9.5)
        shoved.knock(0.0, 0.0, -0.9); shoved.tick(0.0, 0.0, false)
        c.near("계단 쪽으로 빠르게 밀려도 한 틱에 한 단만", shoved.y, 64.5)
        c.check("계단: 둘째 단 앞에서 멈춤 (z ${f(shoved.z)})", shoved.z > 8.8 && shoved.vz == 0.0)
    }

    // ---- 문 (양옆은 돌 벽)
    run {
        val w = flatWorld()
        for (y in 64..65) { w.setBlock(3, y, 5, 1); w.setBlock(5, y, 5, 1) }
        w.put(4, 64, 5, "door_closed_lower"); w.put(4, 65, 5, "door_closed_upper")
        val closed = body(w, 4.5, 8.5)
        closed.run(40, az = -1.0)
        c.between("닫힌 문: 판(z 6.0) 앞에서 멈춤", closed.z - 6.0, 0.3, 0.6)
        w.put(4, 64, 5, "door_open_lower"); w.put(4, 65, 5, "door_open_upper")
        val open = body(w, 4.5, 8.5)
        open.run(30, az = -1.0)
        c.check("열린 문: 가운데로 걸어 지나감 (z ${f(open.z)})", open.z < 4.0 && open.y == 64.0)
    }

    // ---- 긴 벽 가운데의 열린 문: 조이스틱으로는 문 가운데를 정확히 못 맞추므로, 벽을 타고 비스듬히 밀어도 들어가야 한다
    run {
        fun wall(door: String) = flatWorld().also { w ->
            for (x in 0..9) if (x != 4) for (y in 64..65) w.setBlock(x, y, 5, 1)
            w.put(4, 64, 5, "door_${door}_lower"); w.put(4, 65, 5, "door_${door}_upper")
        }
        val west = body(wall("open"), 2.5, 6.5); west.run(60, ax = 1.0, az = -1.0)
        c.check("열린 문: 서쪽에서 벽을 타고 비스듬히 밀면 들어감 (x ${f(west.x)}, z ${f(west.z)})", west.z < 5.0)
        val east = body(wall("open"), 6.5, 6.5); east.run(60, ax = -1.0, az = -1.0)
        c.check("열린 문: 동쪽에서 벽을 타고 비스듬히 밀면 들어감 (x ${f(east.x)}, z ${f(east.z)})", east.z < 5.0)

        // 문간에 서 있는데 문이 닫혀 판(z 5.8125~6)이 몸과 겹친 경우: 실제 게임처럼 갇히지 않고 걸어 나온다
        // (이미 몸과 겹친 상자는 막는 것으로 치지 않는다 — 서버가 이동을 받아 주는 규칙도 같다)
        fun shut() = body(wall("closed"), 4.5, 5.7)
        val north = shut(); north.run(40, az = -1.0)
        c.check("몸 위로 닫힌 문: 북쪽으로 걸어 나옴 (z ${f(north.z)})", north.z < 5.0 && north.y == 64.0)
        val south = shut(); south.run(40, az = 1.0)
        c.check("몸 위로 닫힌 문: 남쪽으로도 걸어 나옴 (z ${f(south.z)})", south.z > 6.5 && south.y == 64.0)
        north.settle(); north.run(40, az = 1.0)
        c.between("몸 위로 닫힌 문: 나온 뒤에는 그 문이 다시 막음", north.z, 5.2, 5.5126)
        // 겹친 상자만 봐준다: 그 뒤의 다른 블록과 청크가 없는 곳은 그대로 막는다
        val stuck = flatWorld().also { w -> for (y in 64..65) { w.setBlock(8, y, 8, 1); w.setBlock(9, y, 8, 1) } }
        val deep = body(stuck, 7.8, 8.5); deep.run(40, ax = 1.0)
        c.between("블록에 묻힌 몸: 그 뒤의 다른 블록은 막음", deep.x, 7.8, 8.7001)
        val border = body(flatWorld(), 0.2, 8.5); border.run(20, ax = -1.0)
        c.check("청크가 없는 곳에 걸친 몸: 그쪽으로는 안 감 (x ${f(border.x)})", border.x == 0.2)
    }

    // ---- 넉백
    run {
        val b = body(flatWorld(), 4.5, 12.5)
        b.knock(0.4, 0.3608, 0.0)
        c.check("넉백: 속도가 있으면 빠른 틱이 필요", b.active)
        val ticks = b.settle(40)
        c.between("넉백: 밀려난 거리", b.x - 4.5, 1.5, 2.5)
        c.check("넉백: 40틱 안에 64.0 에 서서 멈춤 ($ticks)", ticks < 40 && b.y == 64.0 && b.onGround && !b.active)
        val p = body(flatWorld(), 4.5, 12.5)
        p.knock(0.1, 0.0, 0.0); p.push(0.2, 0.0, 0.05)
        c.check("폭발: 있던 속도에 더함", kotlin.math.abs(p.vx - 0.3) < 1e-9 && kotlin.math.abs(p.vz - 0.05) < 1e-9)
        p.knock(0.0, 0.0, -0.2)
        c.check("넉백: 속도를 바꿈(더하지 않음)", p.vx == 0.0 && p.vz == -0.2)
        p.stop()
        c.check("stop: 속도 0", p.vx == 0.0 && p.vy == 0.0 && p.vz == 0.0 && !p.active)
    }

    // ---- 빠른 넉백으로도 뚫지 않음
    run {
        val w = flatWorld()
        w.put(8, 64, 8, "door_west_closed_lower"); w.put(8, 65, 8, "door_west_closed_upper") // 판 x 8.8125~9
        w.put(8, 64, 12, "pane_ns"); w.put(8, 65, 12, "pane_ns") // 판 x 8.4375~8.5625
        w.setBlock(8, 64, 4, 1); w.setBlock(8, 65, 4, 1) // 벽 x 8~9
        w.put(12, 66, 12, "slab_top") // 머리 위의 얇은 천장 (y 66.5~67)
        val door = body(w, 6.5, 8.5); door.knock(3.9, 0.0, 0.0); door.settle()
        c.between("뚫지 않음: 닫힌 문", door.x, 8.2, 8.5126)
        val pane = body(w, 6.5, 12.5); pane.knock(3.9, 0.0, 0.0); pane.settle()
        c.between("뚫지 않음: 유리판", pane.x, 7.85, 8.1376)
        val wall = body(w, 6.5, 4.5); wall.knock(3.9, 0.0, 0.0); wall.settle()
        c.between("뚫지 않음: 한 칸 벽", wall.x, 7.4, 7.7001)
        val up = body(w, 12.5, 12.5); up.knock(0.0, 3.9, 0.0)
        var top = up.y
        var n = 0
        while (up.active && n++ < 60) { up.tick(0.0, 0.0, false); top = maxOf(top, up.y) }
        c.between("뚫지 않음: 머리 위 천장 (머리가 66.5 를 못 넘음)", top + 1.8, 66.0, 66.5001)
    }

    // ---- 이상한 값
    run {
        val b = body(flatWorld(), 2.5, 2.5)
        b.knock(Double.NaN, 0.0, 0.0); b.knock(0.0, Double.POSITIVE_INFINITY, 0.0); b.push(0.0, 0.0, Double.NaN)
        b.run(3)
        c.check("이상한 값: 숫자가 아니면 무시", !b.active && b.x == 2.5 && b.y == 64.0 && b.z == 2.5)
        b.knock(100.0, 0.0, -100.0)
        c.check("이상한 값: 축마다 ±3.9 로 자름", b.vx == 3.9 && b.vz == -3.9)
        val far = body(flatWorld(), 2.5, 2.5)
        far.knock(100.0, 0.0, 0.0); far.tick(0.0, 0.0, false)
        c.between("이상한 값: 첫 틱 이동은 3.9 이하", far.x - 2.5, 3.5, 3.9000001)
    }

    // ---- 웅크리기
    run {
        val b = body(flatWorld(), 4.5, 12.5)
        b.sneaking = true
        b.run(40, ax = 1.0)
        val x = b.x
        b.tick(1.0, 0.0, false)
        c.near("웅크리기: 틱당 0.0648", b.x - x, 0.0648, 0.001)
        c.check("웅크리기: 키 1.5", b.height == 1.5 && body(flatWorld(), 1.5, 1.5).height == 1.8)

        val w = flatWorld()
        w.setBlock(4, 64, 8, 1) // 한 칸 높이 발판 (윗면 65, 동쪽 끝 x 5.0)
        w.put(8, 64, 8, "slab") // 반 칸 발판 (윗면 64.5)
        val edge = body(w, 4.5, 8.5, 65.0); edge.sneaking = true
        edge.run(80, ax = 1.0)
        c.between("웅크리기: 한 칸 높이 끝에서 멈춤", edge.x, 5.2, 5.3)
        c.check("웅크리기: 끝에서 안 떨어짐", edge.y == 65.0 && edge.onGround)
        val walk = body(w, 4.5, 8.5, 65.0)
        walk.run(80, ax = 1.0)
        c.check("웅크리지 않으면 떨어짐", walk.y == 64.0 && walk.x > 5.3)
        val low = body(w, 8.5, 8.5, 64.5); low.sneaking = true
        low.run(80, ax = 1.0)
        c.check("웅크리기: 반 칸 높이는 내려감", low.y == 64.0 && low.x > 9.3)
    }

    // ---- 낮은 천장 (1.5칸 틈: 윗 반 블록의 아랫면 65.5)
    run {
        val w = flatWorld()
        for (z in 6..8) w.put(12, 65, z, "slab_top")
        val tall = body(w, 12.5, 10.5)
        tall.run(40, az = -1.0)
        c.between("낮은 천장: 서서는 못 들어감", tall.z, 9.3, 9.45)
        val low = body(w, 12.5, 10.5); low.sneaking = true
        c.check("낮은 천장: 바깥에서는 설 수 있음", low.canStand())
        var n = 0
        while (low.z > 7.6 && n++ < 120) low.tick(0.0, -1.0, false)
        c.check("낮은 천장: 웅크리면 들어감 (z ${f(low.z)})", low.z <= 7.6 && low.y == 64.0)
        c.check("낮은 천장: 그 안에서는 설 수 없음", !low.canStand())
        // 웅크린 채 점프해도 공중에 멈추지 않고 다시 내려선다
        low.tick(0.0, 0.0, true); low.settle()
        c.check("낮은 천장: 점프해도 다시 64.0 에 섬", low.y == 64.0 && low.onGround)
    }
    return c.done()
}
