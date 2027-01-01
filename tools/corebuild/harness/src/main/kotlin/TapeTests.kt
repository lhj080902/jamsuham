import kr.jamsuham.cloud.LaunchHooks
import kr.jamsuham.cloud.LaunchRequest
import kr.jamsuham.cloud.LocalRunner
import kr.jamsuham.core.CoreLog
import kr.jamsuham.core.JoinCredentials
import kr.jamsuham.core.SessionState
import kr.jamsuham.core.cloud.CloudEntry
import kr.jamsuham.core.cloud.MapView
import kr.jamsuham.core.cloud.Motion
import kr.jamsuham.core.cloud.TapePiece
import kr.jamsuham.core.cloud.TapeSpot
import kr.jamsuham.core.cloud.json
import kr.jamsuham.core.world.Body
import kr.jamsuham.core.world.InputTape
import kr.jamsuham.core.world.InputTape.Poll
import kr.jamsuham.core.world.MoveState
import kr.jamsuham.core.world.NearShapes
import kr.jamsuham.core.world.TapeFrame
import kr.jamsuham.core.world.World
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.math.abs

private fun f(e: Int, s: Int, b: Int = 0) = TapeFrame(e, s, b)

/** 꺼낼 틱이 없을 때까지 꺼내 모은 동쪽 값들 */
private fun xs(t: InputTape, now: Long): List<Int> {
    val out = ArrayList<Int>()
    while (true) {
        val p = t.poll(now) as? Poll.Play ?: return out
        out += p.frame.east
    }
}

/**
 * 입력 녹음 재생기(`harness tape`, 서버 없이): 웹이 보낸 틱을 순서대로 하나씩 꺼내는 규칙과, 한 틱의 판단(Body.wantSneak·advance).
 */
fun tapeTest(): Boolean {
    val c = Checks("tape")

    // 시작 여유
    val t = InputTape()
    c.check("열린 녹음이 없으면 None", t.poll(0) is Poll.None && t.run == null && t.tick == 0 && t.next == 0)
    c.check("처음부터 온 조각이 아니면 안 열림", !t.offer("a-1", 2, listOf(f(1, 0)), false, 900) && t.run == null)
    c.check("빈 조각으로는 안 열림", !t.offer("a-1", 0, emptyList(), false, 900) && !t.offer("a-1", 0, emptyList(), true, 900) && t.run == null)
    c.check("첫 조각으로 열림", t.offer("a-1", 0, listOf(f(1, 0), f(2, 0)), false, 1000) && t.run == "a-1")
    c.check("0.1초 동안 기다림", t.poll(1050) is Poll.Wait && t.tick == 0 && t.next == 2)
    c.check("0.1초 뒤부터 차례대로", xs(t, 1100) == listOf(1, 2) && t.tick == 2)

    // 빠짐·겹침·순서 바뀜
    c.check("중간이 빈 조각은 버림", !t.offer("a-1", 5, listOf(f(9, 0)), false, 1150) && t.next == 2)
    c.check("겹치면 새 틱만", t.offer("a-1", 0, listOf(f(1, 0), f(2, 0), f(3, 0)), false, 1160) && xs(t, 1160) == listOf(3))
    c.check("뒤늦은 조각은 그대로", !t.offer("a-1", 0, listOf(f(1, 0)), false, 1170) && t.next == 3)

    // 기다리다 버리기
    c.check("1.5초 안에는 기다림", t.poll(2600) is Poll.Wait && t.run == "a-1")
    c.check("1.5초가 지나면 버림", t.poll(2700) is Poll.None && t.run == null && t.tick == 0 && t.next == 0)
    c.check("버린 번호는 다시 안 열림", !t.offer("a-1", 0, listOf(f(1, 0)), false, 2710) && t.run == null)

    // 기다리던 틱이 오면 다시 처음부터 1.5초
    val t1 = InputTape()
    t1.offer("a-2", 0, listOf(f(1, 0)), false, 0)
    xs(t1, 100)
    t1.poll(1500)
    t1.offer("a-2", 1, listOf(f(2, 0)), false, 1550)
    c.check("늦게라도 오면 이어서 재생", xs(t1, 1560) == listOf(2) && t1.poll(3000) is Poll.Wait && t1.run == "a-2")

    // end
    val t2 = InputTape()
    t2.offer("b-1", 0, listOf(f(1, 0)), true, 0)
    c.check("end 면 바로 시작하고 마지막 틱에 닫힘", xs(t2, 0) == listOf(1) && t2.run == null && !t2.pressed)
    t2.offer("b-2", 0, listOf(f(1, 0)), false, 0)
    xs(t2, 100)
    c.check("재생한 틱이 눌려 있었으면 pressed", t2.pressed)
    c.check("꺼낼 틱이 없을 때 온 end 는 바로 닫음", t2.offer("b-2", 1, emptyList(), true, 150) && t2.run == null && !t2.pressed)

    // 나중 창이 이김
    val t3 = InputTape()
    t3.offer("c-1", 0, List(5) { f(1, 0) }, false, 0)
    t3.offer("d-1", 0, listOf(f(7, 0)), false, 10)
    c.check("나중에 연 녹음이 이기고 앞 녹음의 뒤 조각은 무시", t3.run == "d-1" && !t3.offer("c-1", 5, listOf(f(1, 0)), false, 20) && xs(t3, 200) == listOf(7))

    // 버린 번호는 최근 8개까지
    val many = InputTape()
    repeat(9) { i -> many.offer("r-$i", 0, listOf(f(1, 0)), false, 0) }
    many.drop()
    c.check("최근 8개는 기억해서 다시 안 열고, 그보다 오래된 것은 잊음",
        (1..8).none { many.offer("r-$it", 0, listOf(f(1, 0)), false, 0) } && many.offer("r-0", 0, listOf(f(1, 0)), false, 0))

    // 상한
    val t4 = InputTape()
    c.check("60틱까지만, 잘린 조각의 end 는 무시", t4.offer("e-1", 0, List(80) { f(1, 0) }, true, 0) && t4.next == 60 && xs(t4, 0).isEmpty() && t4.run == "e-1")

    // 문 차례
    val t5 = InputTape()
    t5.offer("f-1", 0, List(3) { f(1, 0) }, false, 0)
    val unknown = t5.played("zz", 1)
    t5.poll(100)
    val before = t5.played("f-1", 2)
    t5.poll(100)
    val after = t5.played("f-1", 2)
    t5.drop()
    val closed = t5.played("f-1", 99)
    c.check("문 차례: 아직 → 재생한 뒤 → 닫힌 뒤, 모르는 번호는 아직", !before && after && closed && !unknown)

    // 한 틱의 입력
    val joy = f(37, -81, 3)
    c.check("틱의 입력: n / 100.0, 비트 1 = 점프, 2 = 웅크리기",
        joy.dx == 0.37 && joy.dz == -0.81 && joy.jump && joy.sneak && !f(0, 0, 2).pressed && f(0, 0, 1).pressed && f(0, 5).pressed)

    // Body: 연결이 하던 한 틱의 판단과 같은 뜻
    val st = shapeStates()
    val w = flatWorld()
    // 반 블록 위(64.5) + 머리 위 66 에 돌 = 1.5칸 높이의 틈
    w.setBlock(7, 64, 7, st.getValue("slab"))
    w.setBlock(7, 66, 7, 1)
    val body = Body(w).apply { x = 7.5; y = 64.5; z = 7.5; sneaking = true }
    c.check("천장 아래에서는 웅크리기가 안 풀림", body.wantSneak(false, true) && body.sneaking)
    c.check("발밑 청크가 없으면 머리 위를 따지지 않고 풂", !body.wantSneak(false, false) && !body.sneaking)
    c.check("켜는 것은 언제나", body.wantSneak(true, true) && body.sneaking)
    val b2 = Body(flatWorld()).apply { x = 8.5; y = 64.0; z = 8.5; knock(0.5, 0.0, 0.3) }
    c.check("청크가 없으면 속도를 버리고 false", !b2.advance(1.0, 0.0, false, loaded = false) && b2.vx == 0.0 && b2.vz == 0.0 && b2.x == 8.5)
    val b3 = Body(flatWorld()).apply { x = 8.5; y = 64.0; z = 8.5; knock(0.5, 0.0, 0.0) }
    c.check("입력이 없어도 속도가 남아 있으면 움직임", b3.advance(0.0, 0.0, false, true) && b3.x > 8.5)
    val b4 = Body(flatWorld()).apply { x = 8.5; y = 64.0; z = 8.5 }
    c.check("입력도 속도도 없으면 그대로 false", !b4.advance(0.0, 0.0, false, true) && b4.x == 8.5)
    return c.done()
}

/** 틱 하나가 끝난 순간의 몸 */
private class Step(val x: Double, val y: Double, val z: Double, val vx: Double, val vy: Double, val vz: Double, val ground: Boolean, val sneak: Boolean)

/** 같은 입력을 서버 없이 걸어 본 자취 (0번 = 시작 자리) */
private fun walkTrack(world: World, from: MoveState, frames: List<TapeFrame>): List<Step> {
    val b = Body(world).apply { x = from.x; y = from.y; z = from.z; onGround = from.ground; sneaking = from.sneak; knock(from.vx, from.vy, from.vz) }
    fun now() = Step(b.x, b.y, b.z, b.vx, b.vy, b.vz, b.onGround, b.sneaking)
    return listOf(now()) + frames.map { f ->
        val loaded = world.isLoaded(kotlin.math.floor(b.x).toInt(), kotlin.math.floor(b.z).toInt())
        b.wantSneak(f.sneak, loaded)
        b.advance(f.dx, f.dz, f.jump, loaded)
        now()
    }
}

/**
 * 입력 녹음을 실제 연결로 재생(`harness tapewalk <포트>`, 시험 서버 장면 `course` 1.21.4):
 * 서버 없이 같은 입력으로 걸은 자리와 한 치도 다르지 않은지, 알리는 상태가 늘 그 틱의 값인지,
 * 인터넷이 흔들려도 서버에는 초당 20번보다 빨리 움직이지 않는지.
 */
fun tapeWalkTest(port: String): Boolean {
    val c = Checks("tapewalk")
    val l = Lines()
    val s = moveSession(port, l)
    s.start()
    c.check("접속", waitFor(15_000) { l.has("READY") && s.liveConnection?.canWalk == true })
    val conn = s.liveConnection ?: return c.done()
    fun state() = conn.moveState
    fun x() = conn.currentX
    fun z() = conn.currentZ
    fun cmd(text: String, reply: String): String? {
        val m = l.got.size
        s.sendChat(text)
        waitFor(5_000) { l.got.toList().drop(m).any { it.contains(reply) } }
        return l.got.toList().drop(m).firstOrNull { it.contains(reply) }
    }
    /** 멈춰서 처음 자리에 다시 섬 */
    fun home() {
        waitFor(4_000) { state()?.run == null }
        cmd("tp 10.5 64 -3.5", "TP")
        waitFor(3_000) { abs(x() - 10.5) < 1e-9 && abs(z() + 3.5) < 1e-9 && state()?.let { it.x == 10.5 && it.vx == 0.0 } == true }
        Thread.sleep(150)
    }
    fun String?.num(key: String) = this?.substringAfter(" $key=")?.substringBefore(' ')?.toDoubleOrNull() ?: Double.NaN
    fun stat(key: String) = cmd("stat", "STAT").num(key)
    /** 그 녹음이 열렸다가 닫힐 때까지 */
    fun closed(run: String) = waitFor(1_000) { state()?.run == run } && waitFor(8_000) { state()?.run == null }
    fun same(a: Double, b: Double) = abs(a - b) < 1e-9
    var runs = 0
    fun name() = "t-${++runs}"
    /** 화면처럼 0.1초마다 그때까지 적은 틱을 보낸다 (확인받은 다음부터 전부) */
    fun play(run: String, frames: List<TapeFrame>, hold: () -> Long = { 100L }) {
        var sent = 0
        var due = System.nanoTime()
        while (sent < frames.size) {
            sent = minOf(frames.size, sent + 2)
            val from = state()?.takeIf { it.run == run }?.next ?: 0
            conn.offerTape(run, from, frames.subList(from, sent), sent == frames.size)
            due += hold() * 1_000_000
            Thread.sleep(maxOf(0L, (due - System.nanoTime()) / 1_000_000))
        }
    }

    Thread.sleep(400)
    c.check("가만히 있을 때의 상태: 녹음 없음, 지금 자리", state()?.let { it.run == null && it.tick == 0 && it.next == 0 && it.x == 10.5 && it.z == -3.5 && it.ground } == true)

    // ---- 40틱 걷고 멈춤: 같은 계산, 알린 상태는 그 틱의 값
    val run1 = name()
    val f1 = List(40) { f(71, -71) } + List(12) { f(0, 0) }
    val want = walkTrack(conn.world, state()!!, f1)
    val seen = java.util.concurrent.ConcurrentHashMap<Int, MoveState>()
    val watching = AtomicBoolean(true)
    val watcher = kotlin.concurrent.thread {
        while (watching.get()) {
            state()?.let { if (it.run == run1) seen[it.tick] = it }
            Thread.sleep(5)
        }
    }
    play(run1, f1)
    waitFor(3_000) { state()?.run == null }
    Thread.sleep(200)
    watching.set(false)
    watcher.join()
    c.check("40틱 걷기: 멈춘 자리가 계산과 똑같음 (${x()}, ${z()})", same(x(), want.last().x) && same(z(), want.last().z) && x() - 10.5 > 5)
    val wrong = seen.values.filter { val w = want[it.tick]; !(it.x == w.x && it.y == w.y && it.z == w.z && it.vx == w.vx && it.vz == w.vz && it.ground == w.ground && it.sneak == w.sneak) }
    c.check("알린 상태는 모두 그 틱의 값 (${seen.size}개, 다른 것 ${wrong.map { it.tick }})", seen.size > 30 && wrong.isEmpty())
    c.check("서버가 받은 마지막 자리도 같음", same(stat("x"), want.last().x) && same(stat("z"), want.last().z))

    // ---- 조각이 겹치고·빠지고·순서가 바뀌어 와도
    home()
    val run2 = name()
    val f2 = List(16) { f(100, if (it % 3 == 0) 40 else -20) }
    val want2 = walkTrack(conn.world, state()!!, f2 + List(20) { f(0, 0) })
    fun part(run: String, all: List<TapeFrame>, from: Int, to: Int, end: Boolean = false) = conn.offerTape(run, from, all.subList(from, to), end)
    part(run2, f2, 0, 4); part(run2, f2, 0, 2); part(run2, f2, 6, 9); part(run2, f2, 2, 10); part(run2, f2, 8, 12); part(run2, f2, 0, 16, end = true)
    closed(run2)
    Thread.sleep(700)
    c.check("조각이 겹치고 순서가 바뀌어도 같은 자리", same(x(), want2.last().x) && same(z(), want2.last().z))

    // ---- 도중에 비면 그 자리에서 기다렸다 이어 걸음 (속도도 그대로)
    home()
    val run3 = name()
    val f3 = List(20) { f(0, 100) }
    val want3 = walkTrack(conn.world, state()!!, f3 + List(20) { f(0, 0) })
    part(run3, f3, 0, 10)
    waitFor(3_000) { state()?.tick == 10 }
    Thread.sleep(150)
    val z1 = z()
    Thread.sleep(300)
    val stillDuringGap = z() == z1 && same(z1, want3[10].z) && state()?.run == run3
    part(run3, f3, 10, 20, end = true)
    closed(run3)
    Thread.sleep(700)
    c.check("비면 그 자리에서 기다렸다 이어 걸음", stillDuringGap && same(z(), want3.last().z))

    // ---- 1.5초 넘게 비면 버림
    home()
    val run4 = name()
    part(run4, List(6) { f(100, 0) }, 0, 6)
    Thread.sleep(2_600)
    val x4 = x()
    Thread.sleep(300)
    c.check("1.5초 넘게 비면 버리고 멈춤", state()?.let { it.run == null && it.vx == 0.0 } == true && x() == x4 && x4 > 11)
    part(run4, List(8) { f(100, 0) }, 0, 8)
    Thread.sleep(400)
    c.check("버린 번호의 뒤늦은 조각으로는 다시 안 걸음", x() == x4 && state()?.run == null)

    // ---- 녹음이 열리면 예전 방식의 방향·점프는 꺼짐 (녹음이 닫힌 뒤 저절로 걸어가지 않게)
    home()
    s.setStick(1f, 0f)
    Thread.sleep(150)
    val run5 = name()
    part(run5, List(3) { f(0, 0) }, 0, 3, end = true)
    closed(run5)
    Thread.sleep(700)
    val x5 = x()
    Thread.sleep(300)
    c.check("녹음이 열리면 조이스틱 입력은 지워짐", x() == x5)

    // ---- 차례를 기다렸다 하는 일
    home()
    val run6 = name()
    val f6 = List(12) { f(100, 0) }
    val want6 = walkTrack(conn.world, state()!!, f6)
    val at = java.util.concurrent.ConcurrentHashMap<String, Double>()
    conn.afterTape(run6, 12) { at["after"] = x() } // 조각보다 먼저 와도 기다린다
    part(run6, f6, 0, 12)
    conn.afterTape(run6, 4) { at["mid"] = x() }
    waitFor(3_000) { at.containsKey("after") }
    conn.afterTape(run6, 3) { at["past"] = x() }
    Thread.sleep(200)
    c.check("차례: 그 틱이 끝난 뒤에, 이미 지난 틱은 바로", same(at["mid"] ?: 0.0, want6[4].x) && same(at["after"] ?: 0.0, want6[12].x) && at.containsKey("past"))
    val t0 = System.nanoTime()
    conn.afterTape("nobody", 1) { at["unknown"] = (System.nanoTime() - t0) / 1e6 }
    waitFor(4_000) { at.containsKey("unknown") }
    c.check("차례: 모르는 번호는 2초까지만 기다림 (${at["unknown"]}ms)", (at["unknown"] ?: 0.0) in 1_900.0..2_500.0)

    // ---- 흔들리게 보내고 웅크리기·순간이동·밀림을 섞어도 초당 20번
    home()
    cmd("clear", "CLEAR")
    val rnd = java.util.Random(7)
    val busy = kotlin.concurrent.thread {
        repeat(4) { i ->
            Thread.sleep(700)
            s.sendChat(if (i % 2 == 0) "vel 0.3 0.35 -0.2" else "tp ${10.5 + i} 64 -3.5")
        }
    }
    repeat(3) {
        play(name(), List(22) { i -> f(if (i / 5 % 2 == 0) 80 else -80, 30, (if (i % 9 == 0) 1 else 0) or (if (i / 6 % 2 == 1) 2 else 0)) }) { (20 + rnd.nextInt(180)).toLong() }
    }
    busy.join()
    waitFor(3_000) { state()?.run == null }
    val max = stat("max").toInt()
    c.check("흔들리게 보내고 웅크리기·순간이동·밀림을 섞어도 1초에 21개까지 (max $max)", max in 1..21)

    // ---- 쉬다가 톡톡 눌러도 (녹음과 예전 방식 모두)
    home()
    cmd("clear", "CLEAR")
    repeat(14) {
        part(name(), listOf(f(if (it % 2 == 0) 100 else -100, 0), f(0, 0)), 0, 2, end = true)
        Thread.sleep(60L + rnd.nextInt(200))
    }
    Thread.sleep(300)
    repeat(20) {
        s.setStick(if (it % 2 == 0) 1f else -1f, 0f)
        Thread.sleep(15L + rnd.nextInt(60))
        s.setStick(0f, 0f)
        s.setSneak(it % 3 == 0)
        Thread.sleep(15L + rnd.nextInt(120))
    }
    s.setSneak(false)
    Thread.sleep(500)
    val max2 = stat("max").toInt()
    c.check("쉬다가 톡톡 눌러도 1초에 21개까지 (max $max2)", max2 in 1..21)

    // ---- 곧게 오래 걷는 동안 틱이 밀리지 않음 (예전에는 '처리가 끝난 뒤 50ms' 라 조금씩 늦어졌다)
    home()
    cmd("clear", "CLEAR")
    s.setStick(0f, 1f)
    Thread.sleep(5_000)
    val walked = cmd("stat", "STAT")
    s.setStick(0f, 0f)
    val rate = (walked.num("n") - 1) / (walked.num("span") / 1000)
    c.check("곧게 걷는 동안 초당 20번 (${"%.2f".format(rate)})", rate in 19.9..20.1)

    c.check("끝까지 접속 유지", l.state == SessionState.ONLINE)
    s.stop(); Thread.sleep(500)
    c.check("끊으면 상태도 없음", conn.moveState == null && !conn.offerTape(name(), 0, listOf(f(1, 0)), false))
    runnerTape(c, port, f1, want.last())
    return c.done()
}

/** 시험 서버 장면 `course` 에 붙은 접속 하나. 처음 자리 (10.5, 64, -3.5) */
private class StepsScene(private val c: Checks, port: String) {
    private val l = Lines()
    val s = moveSession(port, l)
    val done = AtomicInteger()
    /** 가장 북쪽으로 간 곳 */
    var north = -3.5

    init { s.start() }
    private val ready = waitFor(15_000) { l.has("READY") && s.liveConnection?.canWalk == true }
    val conn = s.liveConnection ?: error("접속하지 못함 $ready")
    val x get() = conn.currentX
    val z get() = conn.currentZ

    fun check(what: String, pass: Boolean) = synchronized(c) { c.check("$what (${"%.3f".format(x)}, ${"%.3f".format(z)}, 북 ${"%.2f".format(-3.5 - north)}칸, 끝 $done)", pass) }

    /** 한두 걸음을 시작하고 [after] ms 뒤에 [then] 을 한 다음 다 멈출 때까지 */
    fun steps(after: Long = 0, then: () -> Unit = {}) {
        conn.stepAndBack { done.incrementAndGet() }
        val t = System.currentTimeMillis()
        var todo: (() -> Unit)? = then
        while (System.currentTimeMillis() - t < 2_800) {
            if (System.currentTimeMillis() - t >= after) { todo?.invoke(); todo = null }
            north = minOf(north, z)
            Thread.sleep(5)
        }
    }
}

/**
 * 들어간 직후의 한두 걸음(`harness steps <포트>`, 시험 서버 장면 `course`): 딱 제자리로 돌아오고, 사용자가 걷기 시작하면 그쪽에 맡기고,
 * 도중에 서버가 옮기면 옮겨진 자리로 돌아온다. 묶음마다 제 접속으로 한꺼번에.
 */
fun stepsTest(port: String): Boolean {
    val c = Checks("steps")
    val parts: List<StepsScene.() -> Unit> = listOf(
        {
            steps()
            check("1칸 넘게 북쪽으로 갔다가 딱 제자리로, 끝은 한 번", -3.5 - north > 1.0 && abs(z + 3.5) < 0.01 && x == 10.5 && done.get() == 1)
            check("사용자가 걸은 것으로 적지 않음", conn.walkedAt == null)
        },
        {
            conn.stepAndBack { done.incrementAndGet() }
            Thread.sleep(200)
            steps()
            check("걷는 중에 또 시작해도 처음 것 하나만", abs(z + 3.5) < 0.01 && done.get() == 1)
        },
        {
            steps(250) { conn.offerTape("mine", 0, List(20) { f(100, 0) }, end = true) }
            check("도중에 화면이 걷기 시작하면 그쪽에 맡김 — 20틱을 한 틱도 안 빼고", abs(x - 10.5 - 20 * 0.098 / 0.454) < 0.01 && -3.5 - z > 0.3 && done.get() == 0)
        },
        {
            conn.setStick(0f, 1f)
            Thread.sleep(200)
            steps(500) { conn.setStick(0f, 0f) }
            check("이미 걷고 있으면 하지 않음", north == -3.5 && z > -3.5 + 2 && done.get() == 0)
        },
        {
            steps(150) { s.sendChat("tp 20.5 64 -3.5") }
            check("가는 길에 서버가 옮기면 옮겨진 자리로", x == 20.5 && abs(z + 3.5) < 0.01 && done.get() == 1)
        },
        {
            steps(620) { s.sendChat("tp 20.5 64 -3.5") }
            check("오는 길에 서버가 옮겨도", x == 20.5 && abs(z + 3.5) < 0.01 && done.get() == 1)
        },
    )
    parts.map { part -> thread { try { StepsScene(c, port).run { part(); s.stop() } } catch (t: Throwable) { synchronized(c) { c.check("멈춤: $t", false) } } } }.forEach { it.join() }
    Thread.sleep(300)
    return c.done()
}

/**
 * 클라우드의 내장 실행기(LocalRunner)를 거친 녹음: 움직임 소식이 언제 무엇을 담아 오는지, 지도 답의 내 상태·발 둘레 지형, 문의 차례.
 * [want] = 처음 자리에서 [frames] 로 걸은 끝
 */
private fun runnerTape(c: Checks, port: String, frames: List<TapeFrame>, want: Step) {
    val l = Lines()
    val got = CopyOnWriteArrayList<Motion>()
    val h = LocalRunner("local", 2, File(TMP, "data"), true, CoreLog { _, _, _ -> }).launch(
        LaunchRequest("r1", "u", CloudEntry(id = "h1", name = "시험", address = "127.0.0.1:$port", walkOnJoin = false)), l,
        object : LaunchHooks {
            override fun credentials(forceRefresh: Boolean) = JoinCredentials.offline("Tester_R")
            override fun claimTarget(connectHost: String, connectPort: Int) {}
            override fun motion(m: Motion) { got += m }
        },
    )
    c.check("실행기: 접속", waitFor(15_000) { l.has("READY") && h.position() != null })
    fun map(nk: String? = null): MapView? {
        var v: MapView? = null
        h.mapView(20, null, nk) { v = it }
        waitFor(3_000) { v != null }
        return v
    }
    fun last() = got.lastOrNull { it.me != null }?.me
    fun at(x: Double, z: Double) = last()?.let { it.run == null && abs(it.x - x) < 1e-9 && abs(it.z - z) < 1e-9 && it.vx == 0.0 && it.vz == 0.0 } == true

    h.setStick(1f, 0f); Thread.sleep(300); h.setStick(0f, 0f); Thread.sleep(400)
    c.check("실행기: 보는 창도 녹음도 없으면 소식 없음", got.isEmpty())
    h.sendChat("tp 10.5 64 -3.5")
    waitFor(3_000) { l.has("TP") }
    Thread.sleep(400)

    // ---- 녹음만
    h.steer(TapePiece("r-1", 0, frames, true))
    waitFor(1_000) { h.steering() }
    val opened = h.steering()
    h.setStick(0f, 1f); h.setMovement(16); h.setSneak(true) // 예전 방식의 요청은 무시
    waitFor(6_000) { at(want.x, want.z) }
    Thread.sleep(300)
    val ticks = got.mapNotNull { it.me }.filter { it.run == "r-1" }.map { it.tick }
    val busiest = got.maxOf { a -> got.count { it.t >= a.t && it.t - a.t < 1000 } }
    c.check("실행기: 녹음대로 걷고, 멈춘 자리와 녹음이 닫힌 것까지 알림 (예전 방식 요청은 무시)", opened && !h.steering() && at(want.x, want.z) && last()?.sneak == false)
    c.check("실행기: 녹음만 있으면 me 만, 틱은 늘어나기만, 1초에 11번까지 (${ticks.size}번, $busiest)", got.all { it.others.isEmpty() && it.gone.isEmpty() && it.nk == null } &&
        ticks.size > 20 && ticks == ticks.sorted() && busiest <= 11)
    Thread.sleep(3_200)
    got.clear()
    h.setStick(1f, 0f); Thread.sleep(300); h.setStick(0f, 0f); Thread.sleep(400)
    c.check("실행기: 녹음이 닫히고 3초가 지나면 다시 조용함", got.isEmpty())

    // ---- 지도를 보는 동안
    val v1 = map()
    val me = v1?.me
    val v2 = map(v1?.nk)
    c.check("실행기: 지도 답에 시계·내 상태·발 둘레 지형, 가진 열쇠와 같으면 지형은 뺌", me != null && me.run == null && me.ground && v1.t > 0 && v1.near?.key == v1.nk &&
        v1.near?.x0 == NearShapes.start(me.x) && v2?.near == null && v2?.nk == v1.nk && v2!!.t > v1.t)
    h.sendChat("set 12 64 -5 stone")
    c.check("실행기: 블록이 바뀌면 새 열쇠를 알림", waitFor(1_500) { got.any { it.nk != null && it.nk != v1?.nk } })
    c.check("실행기: 소식과 지도 답은 같은 시계", got.all { it.t > v1!!.t })

    // ---- 문의 차례: 화면은 먼저 문 앞에 가 있고, 여기는 아직 멀다
    h.sendChat("tp 10.5 64 -3.5"); h.sendChat("set 10 64 -14 oak_door"); h.sendChat("set 10 65 -14 oak_door:3")
    Thread.sleep(700)
    val answers = java.util.concurrent.ConcurrentHashMap<String, String>()
    h.useDoor(null) { answers["far"] = it?.result ?: "null" }
    h.steer(TapePiece("r-2", 0, List(30) { f(0, -100) } + List(14) { f(0, 0) }, true))
    h.useDoor(TapeSpot("r-2", 30)) { answers["turn"] = "${it?.result} ${it?.check}" }
    waitFor(8_000) { answers.size == 2 }
    c.check("실행기: 문은 그 틱까지 걸은 뒤에 고르고 누름 $answers", answers["far"] == "NO_DOOR" && answers["turn"] == "SENT not_opened")

    h.stop()
    waitFor(3_000) { l.state == SessionState.STOPPED }
    c.check("실행기: 끊으면 녹음을 받지 않음", !h.steer(TapePiece("r-3", 0, listOf(f(1, 0)), false)) && !h.steering() && map() == null)
    h.shutdown()
}

/**
 * 브라우저의 걷기 계산(web/walk.js)이 엔진과 같은지 볼 자취를 파일로 쓴다 (`harness walktrace <파일>` → `node tools/test-server/cloud/walk-test.mjs <파일>`).
 * 장면마다 {name, near, start, f: [[틱 수, 동, 남, 비트]…], path: [[x, y, z, vx, vy, vz, ground, sneak]…]}.
 * 장면은 모두 청크 하나 안에 있다: 밖은 안 받은 청크라 막히므로 처음에 받은 구역을 벗어나지 않는다.
 */
fun walkTrace(file: String): Boolean {
    val s = shapeStates()
    val out = com.google.gson.JsonArray()
    fun scene(name: String, w: World, x: Double, y: Double, z: Double, v: Triple<Double, Double, Double>, inputs: List<List<Int>>, sneak: Boolean = false, air: Boolean = false) {
        val b = Body(w).apply { this.x = x; this.y = y; this.z = z; knock(v.first, v.second, v.third); sneaking = sneak; onGround = !air }
        fun now() = com.google.gson.JsonArray().apply {
            for (n in listOf(b.x, b.y, b.z, b.vx, b.vy, b.vz)) add(n)
            add(b.onGround); add(b.sneaking)
        }
        val keys = listOf("x", "y", "z", "vx", "vy", "vz", "ground", "sneak")
        val start = com.google.gson.JsonObject().apply { now().forEachIndexed { i, e -> add(keys[i], e) } }
        val near = kr.jamsuham.core.world.NearShapes.of(w, x, y, z)!!
        val path = com.google.gson.JsonArray()
        for ((n, e, south, bits) in inputs) repeat(n) {
            val loaded = w.isLoaded(kotlin.math.floor(b.x).toInt(), kotlin.math.floor(b.z).toInt())
            val t = TapeFrame(e, south, bits)
            b.wantSneak(t.sneak, loaded)
            b.advance(t.dx, t.dz, t.jump, loaded)
            path.add(now())
        }
        out.add(com.google.gson.JsonObject().apply {
            addProperty("name", name)
            add("near", near.json())
            add("start", start)
            add("f", com.google.gson.Gson().toJsonTree(inputs))
            add("path", path)
        })
    }
    fun world(vararg blocks: Pair<Triple<Int, Int, Int>, String>) = flatWorld().apply { for ((p, n) in blocks) setBlock(p.first, p.second, p.third, if (n == "air") 0 else s.getValue(n)) }
    val rest = Triple(0.0, 0.0, 0.0)
    fun at(x: Int, y: Int, z: Int) = Triple(x, y, z)

    scene("평지 대각선", world(), 3.5, 64.0, 3.5, rest, listOf(listOf(40, 71, 71, 0), listOf(14, 0, 0, 0)))
    scene("조이스틱 방향 (37, -81)", world(), 6.5, 64.0, 13.5, rest, listOf(listOf(45, 37, -81, 0), listOf(14, 0, 0, 0)))
    val wall = (2..13).flatMap { z -> listOf(at(9, 64, z) to "stone", at(9, 65, z) to "stone") }.toTypedArray()
    scene("벽 타기", world(*wall), 7.5, 64.0, 3.5, rest, listOf(listOf(40, 100, 60, 0), listOf(20, 100, 0, 1), listOf(14, 0, 0, 0)))
    scene("계단·반 블록 오르기", world(at(5, 64, 8) to "slab", at(6, 64, 8) to "stone", at(7, 64, 8) to "stone", at(7, 65, 8) to "stairs_north", at(8, 64, 8) to "stone", at(9, 64, 8) to "slab"),
        3.5, 64.0, 8.5, rest, listOf(listOf(45, 100, 0, 0), listOf(20, -100, 10, 0), listOf(14, 0, 0, 0)))
    scene("울타리", world(*(5..11).map { at(8, 64, it) to "fence" }.toTypedArray()), 6.5, 64.0, 8.5, rest, listOf(listOf(20, 100, 0, 0), listOf(30, 100, 20, 1), listOf(14, 0, 0, 0)))
    val doorway = (2..13).filter { it != 8 }.flatMap { listOf(at(it, 64, 8) to "stone", at(it, 65, 8) to "stone") }.toTypedArray()
    scene("열린 문", world(*doorway, at(8, 64, 8) to "door_open_lower", at(8, 65, 8) to "door_open_upper"), 8.5, 64.0, 5.5, rest,
        listOf(listOf(25, 20, 100, 0), listOf(25, -20, 100, 0), listOf(14, 0, 0, 0)))
    scene("닫힌 문 (문간에 선 채로 닫힘)", world(*doorway, at(8, 64, 8) to "door_closed_lower", at(8, 65, 8) to "door_closed_upper"), 8.5, 64.0, 8.4, rest,
        listOf(listOf(15, 0, -100, 0), listOf(25, 0, 100, 0), listOf(25, 30, -100, 1), listOf(14, 0, 0, 0)))
    val roof2 = (4..12).flatMap { x -> (6..10).map { z -> at(x, 66, z) to "stone" } }.toTypedArray()
    scene("낮은 천장에서 점프", world(*roof2), 5.5, 64.0, 8.5, rest, listOf(listOf(40, 100, 0, 1), listOf(14, 0, 0, 0)))
    val roof15 = (6..9).flatMap { x -> (6..10).map { z -> at(x, 65, z) to "slab_top" } }.toTypedArray()
    scene("천장 아래에서 웅크리기 풀기", world(*roof15), 4.5, 64.0, 8.5, rest,
        listOf(listOf(50, 100, 0, 2), listOf(12, 0, 0, 0), listOf(20, 100, 0, 0), listOf(40, 100, 0, 0), listOf(14, 0, 0, 0)))
    val stage = (5..8).flatMap { x -> (5..8).map { z -> at(x, 64, z) to "stone" } }.toTypedArray()
    scene("웅크리고 모서리", world(*stage), 6.5, 65.0, 6.5, rest, listOf(listOf(60, 100, 40, 2), listOf(15, 0, -100, 2), listOf(12, 100, 0, 3), listOf(20, 100, 0, 0), listOf(14, 0, 0, 0)))
    scene("5칸 구멍에 떨어지기", world(*(59..63).map { at(9, it, 8) to "air" }.toTypedArray()), 6.5, 64.0, 8.5, rest, listOf(listOf(40, 100, 0, 0), listOf(30, 100, 50, 1), listOf(14, 0, 0, 0)))
    scene("속도 (3.9, 0.4, -2) 로 시작", world(at(12, 64, 9) to "pane_ns", at(12, 65, 9) to "pane_ns"), 2.5, 64.0, 14.5, Triple(3.9, 0.4, -2.0), listOf(listOf(30, 0, 0, 0), listOf(20, -50, 100, 1)))
    scene("청크 끝", world(), 13.5, 64.0, 8.5, rest, listOf(listOf(30, 100, 0, 0), listOf(25, 100, 30, 1), listOf(14, 0, 0, 0)))
    scene("안 받은 청크에 걸쳐 섬", world(), 15.9, 64.0, 8.5, rest, listOf(listOf(10, 100, 0, 0), listOf(10, 0, 100, 0), listOf(30, -100, 0, 0)))
    scene("공허로 떨어짐", world(), 8.5, -120.0, 8.5, rest, listOf(listOf(30, 100, 0, 0)), air = true)

    val kinds = listOf("stone", "slab", "slab_top", "stairs_north", "fence", "lantern", "pane", "pane_ns", "ladder", "trapdoor_open", "trapdoor_closed", "door_open_lower", "door_closed_lower", "door_west_closed_lower", "piston_head_east", "sign")
    for (seed in 1..20) {
        val rnd = java.util.Random(seed * 7919L)
        val cx = if (seed % 2 == 0) 0 else -3
        val cz = if (seed % 2 == 0) 0 else 5
        val w = World().apply { setDimensionMinY(-64) }
        loadFlat(w, cx, cz)
        fun put(y: Int, state: Int) = w.setBlock(cx * 16 + rnd.nextInt(16), y, cz * 16 + rnd.nextInt(16), state)
        repeat(60) { put(64 + rnd.nextInt(3) * rnd.nextInt(2), s.getValue(kinds[rnd.nextInt(kinds.size)])) }
        repeat(20) { put(61 + rnd.nextInt(3), 0) }
        val inputs = ArrayList<List<Int>>()
        var left = 200
        while (left > 0) {
            val n = minOf(left, 1 + rnd.nextInt(16))
            left -= n
            val idle = rnd.nextInt(6) == 0
            inputs.add(listOf(n, if (idle) 0 else rnd.nextInt(201) - 100, if (idle) 0 else rnd.nextInt(201) - 100, rnd.nextInt(4) and rnd.nextInt(4)))
        }
        val kicked = rnd.nextInt(3) == 0
        val v = if (kicked) Triple(rnd.nextDouble() * 3 - 1.5, rnd.nextDouble() * 0.7, rnd.nextDouble() * 3 - 1.5) else rest
        scene("무작위 $seed", w, cx * 16 + 2 + rnd.nextDouble() * 12, 64.0 + rnd.nextInt(2), cz * 16 + 2 + rnd.nextDouble() * 12, v, inputs, sneak = rnd.nextBoolean(), air = rnd.nextBoolean())
    }
    java.io.File(file).writeText(out.toString())
    println("자취 ${out.size()}개 → $file")
    return true
}
