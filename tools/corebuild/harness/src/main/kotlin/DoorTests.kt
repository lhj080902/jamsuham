import kr.jamsuham.core.world.Doors

// 문 우클릭 시험. 설계: docs/superpowers/specs/2026-12-04-door-interaction-design.md

/** 시험이 쓰는 문 상태 번호 (tools/gen-doors.js 가 만든 door-states.properties) */
fun doorStates(): Map<String, Int> {
    val p = java.util.Properties()
    object {}.javaClass.getResourceAsStream("/door-states.properties")!!.use { p.load(it.reader()) }
    return p.entries.associate { it.key.toString() to it.value.toString().trim().toInt() }
}

/** 문 판별·고르기·빈손 규칙(`harness doors`) — 서버 없이 */
fun doorsTest(): Boolean {
    val c = Checks("doors")
    val ds = doorStates()
    fun info(name: String) = Doors.of(ds.getValue(name))

    // 1. 문 자료와 판별
    c.check("자료를 읽음", Doors.loaded)
    c.check("문 21종을 모두 앎", Doors.kinds == ds.getValue("door_kinds"))
    info("oak_lower_closed").let { c.check("나무 문 아랫칸 닫힘: 손으로 열림·닫힘·아랫칸", it != null && it.byHand && !it.open && !it.upper) }
    info("oak_upper_closed").let { c.check("나무 문 윗칸 닫힘", it != null && it.byHand && !it.open && it.upper) }
    info("oak_lower_open").let { c.check("나무 문 아랫칸 열림", it != null && it.open && !it.upper) }
    info("oak_upper_open").let { c.check("나무 문 윗칸 열림", it != null && it.open && it.upper) }
    info("oak_west_upper_closed").let { c.check("서쪽을 보는 나무 문 윗칸 닫힘", it != null && it.byHand && !it.open && it.upper) }
    info("iron_lower_closed").let { c.check("철문: 손으로 안 열림·닫힘", it != null && !it.byHand && !it.open && !it.upper) }
    info("iron_upper_open").let { c.check("철문 윗칸 열림", it != null && !it.byHand && it.open && it.upper) }
    info("copper_upper_open").let { c.check("구리 문(왁스·산화): 손으로 열림·열림·윗칸", it != null && it.byHand && it.open && it.upper) }
    info("oak_first").let { c.check("가장 작은 문 상태 번호(첫 칸)", it != null && it.open && it.upper) }
    info("copper_last").let { c.check("가장 큰 문 상태 번호(끝 칸)", it != null && it.byHand && !it.open && !it.upper) }
    c.check("마지막 문 바로 뒤는 문이 아님", Doors.of(ds.getValue("copper_last") + 1) == null)
    c.check("첫 문 바로 앞은 문이 아님", Doors.of(ds.getValue("oak_first") - 1) == null)
    c.check("돌·다락문·공기·청크 없음은 문이 아님",
        info("stone") == null && info("trapdoor") == null && Doors.of(0) == null && Doors.of(-1) == null)

    return c.done()
}
