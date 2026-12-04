import kr.jamsuham.core.world.DoorRules
import kr.jamsuham.core.world.DoorTargeting
import kr.jamsuham.core.world.DoorUse
import kr.jamsuham.core.world.Doors
import kr.jamsuham.core.world.World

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

    targetingChecks(c, ds)
    rulesChecks(c)
    return c.done()
}

/**
 * 3. 빈손 규칙 (설계 6.3): 나무·구리 문은 무엇을 들고 있어도 문이 먼저. 철문은 손으로 안 열려 들고 있는 아이템이 쓰이므로 빈 칸으로 바꿔 든다.
 * 웅크리면 어느 손에든 아이템이 있을 때 문 대신 아이템이 쓰인다 → 주 손은 빈 칸으로, 왼손에 있으면 누르지 않는다.
 */
private fun rulesChecks(c: Checks) {
    fun case(name: String, byHand: Boolean, sneaking: Boolean, mainEmpty: Boolean, offEmpty: Boolean, emptyHotbar: Int?,
             refuse: DoorUse?, switchTo: Int?) {
        val p = DoorRules.plan(byHand, sneaking, mainEmpty, offEmpty, emptyHotbar)
        c.check("$name (거절 ${p.refuse}, 바꿔 들 칸 ${p.switchTo})", p.refuse == refuse && p.switchTo == switchTo)
    }
    case("나무 문·빈손 → 바로", byHand = true, sneaking = false, mainEmpty = true, offEmpty = true, emptyHotbar = 3, refuse = null, switchTo = null)
    case("나무 문·아이템 → 바로 (문이 먼저)", byHand = true, sneaking = false, mainEmpty = false, offEmpty = true, emptyHotbar = 3, refuse = null, switchTo = null)
    case("나무 문·두 손 다 아이템 → 바로", byHand = true, sneaking = false, mainEmpty = false, offEmpty = false, emptyHotbar = null, refuse = null, switchTo = null)
    case("철문·아이템·빈 칸 2 → 2 로 바꿔 듦", byHand = false, sneaking = false, mainEmpty = false, offEmpty = true, emptyHotbar = 2, refuse = null, switchTo = 2)
    case("철문·아이템·빈 칸 없음 → 거절", byHand = false, sneaking = false, mainEmpty = false, offEmpty = true, emptyHotbar = null, refuse = DoorUse.NO_EMPTY_SLOT, switchTo = null)
    case("철문·빈손 → 바로", byHand = false, sneaking = false, mainEmpty = true, offEmpty = true, emptyHotbar = null, refuse = null, switchTo = null)
    case("철문·빈손·왼손 아이템 → 바로 (왼손 패킷은 안 보냄)", byHand = false, sneaking = false, mainEmpty = true, offEmpty = false, emptyHotbar = null, refuse = null, switchTo = null)
    case("웅크림·나무 문·아이템 → 빈 칸 5 로", byHand = true, sneaking = true, mainEmpty = false, offEmpty = true, emptyHotbar = 5, refuse = null, switchTo = 5)
    case("웅크림·나무 문·아이템·빈 칸 없음 → 거절", byHand = true, sneaking = true, mainEmpty = false, offEmpty = true, emptyHotbar = null, refuse = DoorUse.NO_EMPTY_SLOT, switchTo = null)
    case("웅크림·왼손 아이템 → 거절", byHand = true, sneaking = true, mainEmpty = true, offEmpty = false, emptyHotbar = 1, refuse = DoorUse.SNEAK_OFFHAND, switchTo = null)
    case("웅크림·두 손 다 아이템 → 왼손 때문에 거절", byHand = true, sneaking = true, mainEmpty = false, offEmpty = false, emptyHotbar = 1, refuse = DoorUse.SNEAK_OFFHAND, switchTo = null)
    case("웅크림·빈손 → 바로", byHand = true, sneaking = true, mainEmpty = true, offEmpty = true, emptyHotbar = null, refuse = null, switchTo = null)
    case("웅크림·철문·아이템 → 빈 칸 0 으로", byHand = false, sneaking = true, mainEmpty = false, offEmpty = true, emptyHotbar = 0, refuse = null, switchTo = 0)
}

private fun f(v: Double) = "%.3f".format(v)

/**
 * 2. 고르기·겨누기 (flatWorld: 청크 (0,0) 만, 땅 윗면 y=64).
 * 기본 장면: 북쪽을 보는 닫힌 나무 문 (8, 64~65, 4) — 판은 z 4.8125~5.0. 눈은 문 남쪽.
 */
private fun targetingChecks(c: Checks, ds: Map<String, Int>) {
    val eye = DoorTargeting.EYE
    fun world(vararg doors: Triple<Int, Int, String>): World {
        val w = flatWorld()
        for ((x, z, kind) in doors) {
            w.setBlock(x, 64, z, ds.getValue("${kind}_lower_closed"))
            w.setBlock(x, 65, z, ds.getValue("${kind}_upper_closed"))
        }
        return w
    }
    fun find(w: World, x: Double, z: Double, feetY: Double = 64.0, reach: Double = DoorTargeting.SURVIVAL_REACH, yaw: Float = 180f) =
        DoorTargeting.find(w, x, feetY + eye, z, reach, yaw)

    c.check("눈 높이·리치 = 서바이벌 (1.62, 웅크림 1.27, 4.5)", eye == 1.62 && DoorTargeting.SNEAK_EYE == 1.27 && DoorTargeting.SURVIVAL_REACH == 4.5)

    // 바로 앞(판까지 1.5칸)
    val w1 = world(Triple(8, 4, "oak"))
    val a = find(w1, 8.5, 6.5)
    c.check("1.5칸 앞 문을 고름 (${a?.let { "${it.x},${it.y},${it.z}" }})", a != null && a.x == 8 && a.z == 4)
    if (a != null) {
        c.check("눈높이에 가까운 윗칸을 누름 (y ${a.y})", a.y == 65)
        c.check("남쪽 면(3)을 누름 (면 ${a.face})", a.face == 3)
        c.check("누르는 점이 판의 남쪽 면 위 (${f(a.hitX)}, ${f(a.hitY)}, ${f(a.hitZ)})",
            kotlin.math.abs(a.hitZ - 5.0) < 1e-6 && a.hitX in 8.0..9.0 && a.hitY in 65.0..66.0)
        c.check("거리 ≈ 1.5 (${f(a.distance)})", a.distance in 1.45..1.56)
        c.check("북쪽을 봄 yaw ≈ ±180 (${a.yaw})", kotlin.math.abs(kotlin.math.abs(a.yaw) - 180f) < 1f)
        c.check("거의 수평, 살짝 아래 pitch 0~10 (${a.pitch})", a.pitch in 0f..10f)
        c.check("닫힌 나무 문이라고 앎", a.door.byHand && !a.door.open)
    }

    // 리치 경계: 판까지 4.4 는 닿고 4.6 은 안 닿음
    c.check("판까지 4.4칸 = 닿음", find(w1, 8.5, 9.4) != null)
    c.check("판까지 4.6칸 = 안 닿음", find(w1, 8.5, 9.6) == null)
    // 판 뒤쪽(북쪽)에서: 칸의 북쪽 끝(z 4)까지는 3.9칸이어도 판(z 4.8125)까지는 4.71칸 = 안 닿음
    c.check("뒤쪽에서 칸은 가까워도 판까지 4.71칸 = 안 닿음", find(w1, 8.5, 0.1, yaw = 0f) == null)
    val back = find(w1, 8.5, 0.5, yaw = 0f)
    c.check("뒤쪽에서 판까지 4.31칸 = 북쪽 면(2)을 누름 (면 ${back?.face}, ${back?.let { f(it.distance) }})",
        back != null && back.face == 2 && kotlin.math.abs(back.hitZ - 4.8125) < 1e-6)
    // 서버가 줄인 리치
    c.check("판까지 3.2칸: 리치 4.5 면 닿음", find(w1, 8.5, 8.2) != null)
    c.check("판까지 3.2칸: 리치 3.0 이면 안 닿음", find(w1, 8.5, 8.2, reach = 3.0) == null)
    // 가운데가 리치 밖이어도 가까운 쪽을 겨누면 닿으면 고른다 (가운데 4.01, 가까운 쪽 3.77)
    val diag = find(w1, 4.6, 6.6, reach = 4.0)
    c.check("가운데는 멀어도 가까운 쪽을 겨눠 닿음 (${diag?.let { "면 ${it.face}, ${f(it.distance)}" }})", diag != null && diag.distance <= 4.0)

    // 벽에 가림: 문 바로 남쪽 두 칸이 돌
    val w2 = world(Triple(8, 4, "oak"))
    w2.setBlock(8, 64, 5, ds.getValue("stone")); w2.setBlock(8, 65, 5, ds.getValue("stone"))
    c.check("앞에 돌벽이 있으면 안 고름", find(w2, 8.5, 6.5) == null)

    // 청크가 없는 곳 너머: 서쪽을 보는 문(판 x 0.8125~1)을 청크 밖(x<0)에서
    val w3 = flatWorld()
    w3.setBlock(0, 64, 4, ds.getValue("oak_west_lower_closed")); w3.setBlock(0, 65, 4, ds.getValue("oak_west_upper_closed"))
    c.check("청크가 없는 곳을 지나야 하면 안 고름", find(w3, -1.5, 4.5) == null)

    // 둘이면 가까운 것
    val w4 = world(Triple(6, 4, "oak"), Triple(10, 4, "oak"))
    c.check("문이 둘이면 가까운 것 (x ${find(w4, 9.5, 6.5)?.x})", find(w4, 9.5, 6.5)?.x == 10)
    // 거리가 같으면 바라보는 쪽: 북쪽 문(판 z 4.8125~5)과 남쪽을 보는 문(8, 64~65, 8 — 판 z 8~8.1875) 사이 z 6.5
    val w6 = world(Triple(8, 4, "oak"))
    w6.setBlock(8, 64, 8, ds.getValue("oak_south_lower_closed")); w6.setBlock(8, 65, 8, ds.getValue("oak_south_upper_closed"))
    c.check("거리가 같으면 바라보는 쪽 — 남쪽을 보면 남쪽 문 (z ${find(w6, 8.5, 6.5, yaw = 0f)?.z})", find(w6, 8.5, 6.5, yaw = 0f)?.z == 8)
    c.check("거리가 같으면 바라보는 쪽 — 북쪽을 보면 북쪽 문 (z ${find(w6, 8.5, 6.5, yaw = 180f)?.z})", find(w6, 8.5, 6.5, yaw = 180f)?.z == 4)
    c.check("거리가 같으면 바라보는 쪽 — yaw -170 도 북쪽 (z ${find(w6, 8.5, 6.5, yaw = -170f)?.z})", find(w6, 8.5, 6.5, yaw = -170f)?.z == 4)

    // 눈이 윗칸 판 안(문이 몸 위로 닫힘): 윗칸은 안 고르고 같은 문의 아랫칸을 위에서 누른다
    val inside = find(w1, 8.5, 4.9)
    c.check("눈이 윗칸 판 안이면 아랫칸을 위에서 누름 (${inside?.let { "${it.y} 면 ${it.face}" }})",
        inside != null && inside.x == 8 && inside.z == 4 && inside.y == 64 && inside.face == 1)

    // 동쪽 문 (서쪽을 보는 문: 판 x 10.8125~11)
    val w5 = flatWorld()
    w5.setBlock(10, 64, 8, ds.getValue("oak_west_lower_closed")); w5.setBlock(10, 65, 8, ds.getValue("oak_west_upper_closed"))
    val e = find(w5, 7.5, 8.5, yaw = -90f)
    c.check("동쪽 문: yaw ≈ -90, 서쪽 면(4) (${e?.yaw}, 면 ${e?.face})", e != null && kotlin.math.abs(e.yaw + 90f) < 1f && e.face == 4)

    // 위에서 내려다봄 (발 67)
    val down = find(w1, 8.5, 6.5, feetY = 67.0)
    c.check("위에서 아래 문을 누르면 아래를 봄 pitch > 30 (${down?.pitch})", down != null && down.pitch > 30f)

    // 칸 하나 겨누기
    c.check("aimAt: 문이 아닌 칸은 null", DoorTargeting.aimAt(w1, 8, 64, 9, 8.5, 64 + eye, 6.5, 4.5) == null)
    val one = DoorTargeting.aimAt(w1, 8, 65, 4, 8.5, 64 + eye, 6.5, 4.5)
    c.check("aimAt: 그 칸을 find 와 같게 겨눔", one != null && a != null && one.face == a.face && kotlin.math.abs(one.hitY - a.hitY) < 1e-9)
}
