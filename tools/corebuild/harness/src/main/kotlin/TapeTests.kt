import kr.jamsuham.core.world.Body
import kr.jamsuham.core.world.InputTape
import kr.jamsuham.core.world.InputTape.Poll
import kr.jamsuham.core.world.TapeFrame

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
