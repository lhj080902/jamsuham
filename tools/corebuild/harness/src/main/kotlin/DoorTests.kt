import kr.jamsuham.core.SessionState
import kr.jamsuham.core.world.DoorRules
import kr.jamsuham.core.world.DoorTargeting
import kr.jamsuham.core.world.DoorUse
import kr.jamsuham.core.world.Doors
import kr.jamsuham.core.world.World
import kr.jamsuham.core.world.TapeFrame
import kotlin.math.abs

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
 * 핫바가 가득이면 손의 아이템을 가방 빈칸으로 잠깐 옮긴다 (설계 6.3.1: 1.17 이상 서버, 이동 입력이 없을 때만).
 */
private fun rulesChecks(c: Checks) {
    fun case(name: String, byHand: Boolean, sneaking: Boolean, mainEmpty: Boolean, offEmpty: Boolean, emptyHotbar: Int?,
             refuse: DoorUse?, switchTo: Int?, emptyBackpack: Int? = null, moving: Boolean = false, backpackOk: Boolean = true, stashTo: Int? = null) {
        val p = DoorRules.plan(byHand, sneaking, mainEmpty, offEmpty, emptyHotbar, emptyBackpack, moving, backpackOk)
        c.check("$name (거절 ${p.refuse}, 바꿔 들 칸 ${p.switchTo}, 가방 ${p.stashTo})", p.refuse == refuse && p.switchTo == switchTo && p.stashTo == stashTo)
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
    // 핫바가 가득이면 손에 든 아이템을 가방 빈칸으로 잠깐 옮겨 빈손으로 누른다 (1.17 이상 서버, 멈춰 있을 때만)
    case("철문·아이템·핫바 가득·가방 빈칸 12 → 가방으로 옮겨 누름", byHand = false, sneaking = false, mainEmpty = false, offEmpty = true, emptyHotbar = null, refuse = null, switchTo = null, emptyBackpack = 12, stashTo = 12)
    case("철문·아이템·빈 핫바 칸이 있으면 가방보다 바꿔 들기", byHand = false, sneaking = false, mainEmpty = false, offEmpty = true, emptyHotbar = 4, refuse = null, switchTo = 4, emptyBackpack = 12)
    case("철문·아이템·핫바·가방 가득 → 거절", byHand = false, sneaking = false, mainEmpty = false, offEmpty = true, emptyHotbar = null, refuse = DoorUse.NO_EMPTY_SLOT, switchTo = null, emptyBackpack = null)
    case("철문·아이템·핫바 가득·걷는 중 → 거절 (사람도 인벤토리를 열면 멈춤)", byHand = false, sneaking = false, mainEmpty = false, offEmpty = true, emptyHotbar = null, refuse = DoorUse.MOVING, switchTo = null, emptyBackpack = 12, moving = true)
    case("철문·아이템·핫바 가득·1.16 이하 서버 → 거절", byHand = false, sneaking = false, mainEmpty = false, offEmpty = true, emptyHotbar = null, refuse = DoorUse.NO_EMPTY_HOTBAR, switchTo = null, emptyBackpack = 12, backpackOk = false)
    case("웅크림·나무 문·아이템·핫바 가득·가방 빈칸 9 → 가방으로", byHand = true, sneaking = true, mainEmpty = false, offEmpty = true, emptyHotbar = null, refuse = null, switchTo = null, emptyBackpack = 9, stashTo = 9)
    case("웅크림·왼손 아이템·핫바 가득·가방 빈칸 → 왼손 때문에 거절", byHand = true, sneaking = true, mainEmpty = false, offEmpty = false, emptyHotbar = null, refuse = DoorUse.SNEAK_OFFHAND, switchTo = null, emptyBackpack = 9)
    case("철문·빈손·걷는 중 → 바로 (옮길 것 없음)", byHand = false, sneaking = false, mainEmpty = true, offEmpty = true, emptyHotbar = null, refuse = null, switchTo = null, emptyBackpack = 9, moving = true)
    case("나무 문·아이템·핫바 가득·걷는 중 → 바로 (문이 먼저)", byHand = true, sneaking = false, mainEmpty = false, offEmpty = true, emptyHotbar = null, refuse = null, switchTo = null, emptyBackpack = 9, moving = true)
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
    // 바라보는 쪽(좌우 60도 안)의 문이 먼저: 북쪽 문의 판까지 2.5칸, 남쪽 문의 판까지 0.5칸인 z 7.5
    c.check("뒤의 가까운 문보다 바라보는 쪽의 문 (z ${find(w6, 8.5, 7.5, yaw = 180f)?.z})", find(w6, 8.5, 7.5, yaw = 180f)?.z == 4)
    c.check("돌아서면 그쪽의 문", find(w6, 8.5, 7.5, yaw = 0f)?.z == 8)
    c.check("둘 다 앞이 아니면(동쪽을 봄) 가까운 문", find(w6, 8.5, 7.5, yaw = -90f)?.z == 8)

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

/** LOOK 줄의 yaw (없으면 NaN) */
private fun lookYaw(line: String?): Float = line?.substringAfter("LOOK ")?.split(' ')?.getOrNull(0)?.toFloatOrNull() ?: Float.NaN

/** LOOK 줄의 n= (서버가 앞의 우클릭 뒤에 받은 이동 패킷 수, 없으면 -1) */
private fun lookCount(line: String?): Int = line?.substringAfter("n=", "")?.trim()?.toIntOrNull() ?: -1

/** [from] 에서 [to] 로 고개를 돌리는 각도 (0~180) */
private fun turn(to: Float, from: Float): Float = abs(((to - from) % 360f + 540f) % 360f - 180f)

/**
 * 문 우클릭 (`harness door <포트>`, 시험 서버 장면 `door` 1.21.4). 서버는 받은 회전("LOOK")·우클릭("USE")·팔("SWING")·든 칸("HELD")을
 * 채팅으로 돌려준다. 처음 자리 (10.5, 64, -3.5): 북쪽 1.5칸에 나무 문 A(10, 64~65, -6), 철문 B 는 x 16, 벽 뒤 문 C 는 x 4. 주 손에 돌.
 */
fun doorTest(port: String): Boolean {
    val c = Checks("door")
    val l = Lines()
    val s = moveSession(port, l)
    s.start()
    c.check("접속", waitFor(15_000) { l.has("READY") && s.liveConnection?.canWalk == true })
    val conn = s.liveConnection ?: return c.done()
    Thread.sleep(500)
    fun since(mark: Int) = l.got.toList().drop(mark)
    fun waitLine(mark: Int, text: String, ms: Long = 5_000) = waitFor(ms) { since(mark).any { it.contains(text) } }
    fun cmd(text: String, reply: String): Boolean { val m = l.got.size; s.sendChat(text); return waitLine(m, reply) }
    fun tp(place: String, x: Double, z: Double): Boolean {
        val ok = cmd("tp $place", "TP $place") &&
            waitFor(5_000) { abs(conn.currentX - x) < 0.01 && abs(conn.currentZ - z) < 0.01 }
        Thread.sleep(400)
        return ok
    }
    fun opened(x: Int) = Doors.of(conn.world.stateAt(x, 64, -6))?.open

    // 1. 손이 닿는 문
    val t0 = conn.doorTarget()
    c.check("손이 닿는 문 = 나무 문 A 윗칸, 남쪽 면, 1.5칸 (${t0?.let { "${it.x},${it.y},${it.z} 면 ${it.face} ${"%.2f".format(it.distance)}" }})",
        t0 != null && t0.x == 10 && t0.y == 65 && t0.z == -6 && t0.face == 3 && t0.distance in 1.45..1.56 && t0.door.byHand && !t0.door.open)
    c.check("리치 = 서바이벌 4.5 (${conn.reach})", conn.reach == 4.5)

    // 2. 나무 문 열기: 고개 → 우클릭 → 팔, 바꿔 들지 않음
    var m = l.got.size
    c.check("나무 문 누르기 → 보냄", s.useDoor().result == DoorUse.SENT)
    c.check("서버가 나무 문을 엶", waitLine(m, "DOOR open"))
    Thread.sleep(300)
    val a = since(m)
    val iLook = a.indexOfFirst { it.contains("LOOK") }
    val iUse = a.indexOfFirst { it.contains("USE 10 6") }
    val iSwing = a.indexOfFirst { it.contains("SWING 0") }
    c.check("순서: 고개 → 우클릭 → 팔 ($a)", iLook in 0 until iUse && iUse < iSwing)
    c.check("고개: 북쪽 yaw ≈ ±180 (${a.getOrNull(iLook)})", abs(abs(lookYaw(a.getOrNull(iLook))) - 180f) < 2f)
    c.check("우클릭: 문 A 윗칸·남쪽 면·커서(0.50, z 1.00)·주 손 (${a.getOrNull(iUse)})",
        a.getOrNull(iUse)?.let { it.contains("USE 10 65 -6 3 0.50 ") && it.contains(" 1.00 0 ") } == true)
    c.check("나무 문은 바꿔 들지 않음", a.none { it.contains("HELD") })
    c.check("앱의 월드에서도 열림", waitFor(2_000) { opened(10) == true })

    // 3. 나무 문 닫기
    Thread.sleep(400)
    val t1 = conn.doorTarget()
    c.check("열린 문을 앎 (버튼은 '문 닫기')", t1 != null && t1.x == 10 && t1.door.open)
    m = l.got.size
    c.check("다시 누르기 → 보냄", s.useDoor().result == DoorUse.SENT)
    c.check("서버가 나무 문을 닫음", waitLine(m, "DOOR closed"))
    c.check("앱의 월드에서도 닫힘", waitFor(2_000) { opened(10) == false })

    // 4. 철문: 빈 칸으로 바꿔 듦 → 고개 → 우클릭(팔 없음) → 되돌림, 서버가 안 열어 줌
    Thread.sleep(400)
    c.check("철문 앞으로", tp("iron", 16.5, -3.5))
    val t2 = conn.doorTarget()
    c.check("손이 닿는 문 = 철문 B", t2 != null && t2.x == 16 && !t2.door.byHand)
    m = l.got.size
    c.check("철문 누르기 → 보냄", s.useDoor().result == DoorUse.SENT)
    c.check("철문은 그냥은 안 열림", waitLine(m, "DOOR denied"))
    c.check("원래 칸(0)으로 되돌림", waitLine(m, "HELD 0"))
    Thread.sleep(300)
    val b = since(m)
    val iHeld2 = b.indexOfFirst { it.contains("HELD 2") }
    val iLookB = b.indexOfFirst { it.contains("LOOK") }
    val iUseB = b.indexOfFirst { it.contains("USE 16 6") }
    val iHeld0 = b.indexOfFirst { it.contains("HELD 0") }
    c.check("순서: 빈 칸(2)으로 바꿔 듦 → 고개 → 우클릭 → 되돌림 ($b)", iHeld2 >= 0 && iHeld2 < iLookB && iLookB < iUseB && iUseB < iHeld0)
    c.check("철문에는 팔을 휘두르지 않음", b.none { it.contains("SWING") })
    c.check("앱의 월드에서도 닫힌 채", opened(16) == false)

    // 5. 잠금 표지판 플러그인 흉내: 서버가 철문을 열어 줌
    Thread.sleep(400)
    c.check("잠금 플러그인 흉내 켜기", cmd("lock", "LOCKED"))
    m = l.got.size
    c.check("잠긴 철문 누르기 → 보냄", s.useDoor().result == DoorUse.SENT)
    c.check("서버(플러그인)가 철문을 엶", waitLine(m, "DOOR open"))
    c.check("되돌림", waitLine(m, "HELD 0"))
    c.check("앱의 월드에서도 열림", waitFor(2_000) { opened(16) == true })

    // 6. 핫바가 가득: 손에 든 돌을 가방 빈칸(9)으로 잠깐 옮겨(숫자 키 바꾸기 + 인벤토리 닫기) 빈손으로 누르고 되돌린다 — 든 칸은 그대로.
    //    서버가 옮긴 결과를 보내 준 뒤에만 누른다. 가방도 가득·걷는 중이면 거절, 서버가 막거나 답하지 않으면 누르지 않고 알림
    Thread.sleep(400)
    c.check("핫바 가득 채우기", cmd("fill", "FILLED"))
    Thread.sleep(500)
    m = l.got.size
    val rStash = s.useDoor()
    c.check("핫바 가득 → 가방으로 옮겨서 누름 (${rStash.result}, 가방 ${rStash.backpack})", rStash.result == DoorUse.SENT && rStash.backpack && rStash.target?.x == 16)
    c.check("가방으로: 서버(잠금 플러그인)가 철문을 누름", waitLine(m, "DOOR "))
    val swap = "CLICK window=0 slot=9 button=0 mode=2"
    c.check("가방으로: 되돌리는 클릭까지", waitFor(5_000) { since(m).count { it.contains(swap) } >= 2 && since(m).count { it.contains("CLOSE 0") } >= 2 })
    Thread.sleep(300)
    val st = since(m)
    val iSwap1 = st.indexOfFirst { it.contains(swap) }
    val iClose1 = st.indexOfFirst { it.contains("CLOSE 0") }
    val iLookS = st.indexOfFirst { it.contains("LOOK") }
    val iUseS = st.indexOfFirst { it.contains("USE 16 6") }
    val iSwap2 = st.indexOfLast { it.contains(swap) }
    val iClose2 = st.indexOfLast { it.contains("CLOSE 0") }
    c.check("순서: 가방으로 옮김 → 닫기 → 고개 → 우클릭 → 되돌림 → 닫기 ($st)",
        iSwap1 >= 0 && iSwap1 < iClose1 && iClose1 < iLookS && iLookS < iUseS && iUseS < iSwap2 && iSwap2 < iClose2)
    c.check("가방으로: 든 칸은 바꾸지 않고 철문이라 팔도 안 휘두름", st.none { it.contains("HELD") || it.contains("SWING") })
    c.check("가방으로: 서버 인벤토리가 처음대로 (손에 돌, 가방 9 빔)", cmd("inv", "INV h0=stone b9=-"))

    c.check("가방까지 가득 채우기", cmd("fillall", "FILLALL"))
    Thread.sleep(500)
    m = l.got.size
    val rFull = s.useDoor()
    c.check("핫바·가방 가득 → 누르지 않음 (${rFull.result})", rFull.result == DoorUse.NO_EMPTY_SLOT && rFull.target?.x == 16)
    Thread.sleep(800)
    c.check("핫바·가방 가득: 아무것도 안 보냄 (${since(m)})", since(m).none { it.contains("USE") || it.contains("HELD") || it.contains("CLICK") })

    c.check("핫바만 가득 (걷기 시험)", cmd("fill", "FILLED"))
    Thread.sleep(500)
    m = l.got.size
    s.setStick(0f, 1f)
    val rMove = s.useDoor()
    s.setStick(0f, 0f)
    c.check("걷는 중 → 가방으로 옮기지 않음 (${rMove.result})", rMove.result == DoorUse.MOVING)
    Thread.sleep(800)
    c.check("걷는 중: 클릭·우클릭 없음 (${since(m)})", since(m).none { it.contains("USE") || it.contains("CLICK") })
    c.check("철문 앞으로 다시", tp("iron", 16.5, -3.5))

    c.check("서버가 인벤토리 클릭을 막음", cmd("lockinv", "LOCKINV"))
    m = l.got.size
    val rLock = s.useDoor()
    c.check("막는 서버: 가방으로 보냄 (${rLock.result})", rLock.result == DoorUse.SENT && rLock.backpack)
    c.check("막는 서버: 옮기지 못해 안 눌렀다고 알림", waitLine(m, "가방"))
    Thread.sleep(600)
    val lk = since(m)
    c.check("막는 서버: 클릭 한 번뿐·우클릭 없음 ($lk)", lk.count { it.contains("CLICK") } == 1 && lk.none { it.contains("USE") })

    c.check("서버가 인벤토리 클릭에 답하지 않음", cmd("muteinv", "MUTEINV"))
    Thread.sleep(400)
    m = l.got.size
    val rMute = s.useDoor()
    c.check("답 없는 서버: 가방으로 보냄 (${rMute.result})", rMute.result == DoorUse.SENT && rMute.backpack)
    c.check("답 없는 서버: 기다리다 그만두고 알림", waitLine(m, "가방", 5_000))
    Thread.sleep(300)
    val mu = since(m)
    c.check("답 없는 서버: 클릭 한 번뿐·우클릭 없음 ($mu)", mu.count { it.contains("CLICK") } == 1 && mu.none { it.contains("USE") })

    // 6-1. 누르는 사이 서버가 메뉴를 열면 되돌리기는 메뉴가 닫힌 뒤에 (메뉴가 열려 있으면 서버는 창 0 클릭을 받지 않는다)
    c.check("인벤토리 처음대로 → 핫바 가득 (메뉴)", cmd("reset", "RESET") && cmd("fill", "FILLED"))
    Thread.sleep(500)
    c.check("우클릭을 받으면 메뉴를 여는 서버", cmd("menuonuse", "MENUONUSE"))
    m = l.got.size
    c.check("메뉴 서버: 가방으로 보냄", s.useDoor().let { it.result == DoorUse.SENT && it.backpack })
    c.check("메뉴 서버: 우클릭 뒤 메뉴가 열림", waitLine(m, "MENUOPENED") && waitFor(3_000) { conn.hasOpenMenu })
    Thread.sleep(600)
    c.check("메뉴가 열려 있는 동안은 되돌리지 않음 (${since(m)})", since(m).count { it.contains(swap) } == 1)
    s.closeMenu()
    c.check("메뉴를 닫으면 되돌림", waitFor(5_000) { since(m).count { it.contains(swap) } == 2 })
    Thread.sleep(300)
    val mn = since(m)
    val mnUse = mn.indexOfFirst { it.contains("USE 16 6") }
    val mnClose = mn.indexOfFirst { it.contains("CLOSE 7") }
    c.check("메뉴 순서: 우클릭 → 메뉴 닫기(창 7) → 되돌림 ($mn)", mnUse in 0 until mnClose && mnClose < mn.indexOfLast { it.contains(swap) })
    c.check("메뉴 서버: 서버 인벤토리가 처음대로", cmd("inv", "INV h0=stone b9=-"))

    // 6-2. 옮긴 결과와 함께 텔레포트가 오면 우클릭 없이 되돌림
    c.check("인벤토리 처음대로 → 핫바 가득 (텔레포트)", cmd("reset", "RESET") && cmd("fill", "FILLED"))
    Thread.sleep(500)
    c.check("옮기면 바로 텔레포트하는 서버", cmd("tponswap", "TPONSWAP"))
    m = l.got.size
    c.check("텔레포트 서버: 가방으로 보냄", s.useDoor().let { it.result == DoorUse.SENT && it.backpack })
    c.check("텔레포트 서버: 되돌림", waitFor(5_000) { since(m).count { it.contains(swap) } == 2 })
    Thread.sleep(500)
    val tq = since(m)
    c.check("텔레포트 서버: 우클릭 없음·알림 없음 ($tq)", tq.any { it.contains("TP swap") } && tq.none { it.contains("USE") || it.contains("가방으로 옮기지") })
    c.check("텔레포트 서버: 서버 인벤토리가 처음대로", cmd("inv", "INV h0=stone b9=-"))

    // 6-3. 누르는 동안은 걷지 않음 (인벤토리를 연 사람처럼) — 누른 뒤 조이스틱을 밀어도 되돌린 뒤에야 걷기 시작
    c.check("인벤토리 처음대로 → 핫바 가득 (멈춤)", cmd("reset", "RESET") && cmd("fill", "FILLED"))
    c.check("철문 앞으로 (멈춤 시험)", tp("iron", 16.5, -3.5))
    m = l.got.size
    c.check("멈춤 시험: 가방으로 보냄", s.useDoor().let { it.result == DoorUse.SENT && it.backpack })
    s.setStick(0f, 1f)
    c.check("멈춤 시험: 되돌림", waitFor(5_000) { since(m).count { it.contains(swap) } == 2 })
    Thread.sleep(400)
    s.setStick(0f, 0f)
    val fr = since(m)
    val frBack = fr.indexOfLast { it.contains(swap) }
    val frWalk = fr.indexOfFirst { it.startsWith("LOOK 0.0") }
    c.check("멈춤 시험: 걷기(남쪽을 봄)는 되돌린 뒤에 ($fr)", frBack >= 0 && frWalk > frBack && fr.any { it.contains("USE 16 6") })
    c.check("인벤토리 처음대로", cmd("reset", "RESET"))
    Thread.sleep(500)

    // 7. 웅크림: 왼손에 아이템이면 거절, 주 손만이면 빈 칸으로 바꿔 듦 (나무 문도)
    c.check("집으로", tp("home", 10.5, -3.5))
    c.check("왼손에 횃불", cmd("offhand", "OFFHAND"))
    Thread.sleep(500)
    s.setSneak(true)
    c.check("웅크림", waitFor(3_000) { s.sneaking })
    Thread.sleep(300)
    m = l.got.size
    val rOff = s.useDoor()
    c.check("웅크린 채 왼손에 아이템 → 누르지 않음 (${rOff.result})", rOff.result == DoorUse.SNEAK_OFFHAND)
    Thread.sleep(600)
    c.check("웅크림+왼손: 아무것도 안 보냄 (${since(m)})", since(m).none { it.contains("USE") || it.contains("HELD") })
    c.check("왼손 비우기", cmd("reset", "RESET"))
    Thread.sleep(500)
    m = l.got.size
    c.check("웅크린 채 주 손에 블록 → 보냄", s.useDoor().result == DoorUse.SENT)
    c.check("웅크림: 서버가 문을 누름", waitLine(m, "DOOR "))
    c.check("웅크림: 되돌림", waitLine(m, "HELD 0"))
    Thread.sleep(300)
    val sn = since(m)
    val sHeld2 = sn.indexOfFirst { it.contains("HELD 2") }
    val sUse = sn.indexOfFirst { it.contains("USE 10 6") }
    val sSwing = sn.indexOfFirst { it.contains("SWING 0") }
    val sHeld0 = sn.indexOfFirst { it.contains("HELD 0") }
    c.check("웅크림 순서: 바꿔 듦 → 우클릭 → 팔 → 되돌림 ($sn)", sHeld2 >= 0 && sHeld2 < sUse && sUse < sSwing && sSwing < sHeld0)
    s.setSneak(false)
    c.check("웅크림 풀기", waitFor(3_000) { !s.sneaking })

    // 8. 서버 메뉴가 열려 있으면 누르지 않음
    Thread.sleep(400)
    c.check("메뉴 열기", cmd("menu", "MENU") && waitFor(3_000) { conn.hasOpenMenu })
    m = l.got.size
    c.check("메뉴가 열려 있으면 누르지 않음", s.useDoor().result == DoorUse.MENU_OPEN)
    Thread.sleep(500)
    c.check("메뉴: 아무것도 안 보냄", since(m).none { it.contains("USE") })
    s.closeMenu()
    c.check("메뉴 닫기", waitFor(3_000) { !conn.hasOpenMenu })

    // 8-1. 메뉴가 열려 있는 동안 받은 아이템도 안다 (서버는 내 인벤토리 변화도 메뉴 창 번호로 보내고, 닫을 때 창 0 으로 다시 보내지 않는다).
    //      메뉴가 비워서 보낸 칸은 믿지 않는다 (믿으면 손에 든 돌을 빈손으로 알고 철문을 눌러 돌을 놓는다)
    Thread.sleep(400)
    c.check("철문 앞으로 (메뉴로 받은 아이템)", tp("iron", 16.5, -3.5))
    fun ironPress(label: String, want: Int) {
        val mk = l.got.size
        c.check("$label: 철문 누르기 → 보냄", s.useDoor().result == DoorUse.SENT)
        c.check("$label: 되돌림", waitLine(mk, "HELD 0"))
        Thread.sleep(300)
        val held = since(mk).filter { it.contains("HELD") }
        c.check("$label: 빈 칸 $want 으로 바꿔 듦 ($held)", held.firstOrNull()?.contains("HELD $want") == true)
    }
    for ((kind, want) in listOf("menugive" to 3, "menucontent" to 3, "menuempty" to 2)) {
        c.check("메뉴 $kind 열고 닫힘", cmd(kind, kind.uppercase()) && waitFor(3_000) { !conn.hasOpenMenu })
        Thread.sleep(500)
        ironPress(when (kind) {
            "menugive" -> "메뉴 칸 하나로 핫바 2 에 조약돌"
            "menucontent" -> "메뉴 전체로 핫바 2 에 조약돌"
            else -> "메뉴가 아래쪽을 비워서 보내도 손에는 돌"
        }, want)
        c.check("인벤토리 처음대로 ($kind 뒤)", cmd("reset", "RESET"))
        Thread.sleep(500)
    }

    // 9. 리치 밖 / 벽 너머
    c.check("멀리 (문 A 판까지 5.5칸)", tp("far", 10.5, 0.5))
    c.check("리치 밖: 대상 없음·누르지 않음", conn.doorTarget() == null && s.useDoor().result == DoorUse.NO_DOOR)
    c.check("벽 앞 (문 C 는 벽 너머)", tp("wall", 4.5, -3.5))
    c.check("벽 너머: 대상 없음·누르지 않음", conn.doorTarget() == null && s.useDoor().result == DoorUse.NO_DOOR)

    // 10. 서버가 줄인 리치, 4.5 를 넘는 리치, 다시 로그인
    c.check("집으로", tp("home", 10.5, -3.5))
    c.check("서버가 리치를 1.4 로", cmd("reach 1.4", "REACH 1.4") && waitFor(3_000) { conn.reach == 1.4 })
    c.check("1.5칸 문은 줄인 리치 밖", conn.doorTarget() == null && s.useDoor().result == DoorUse.NO_DOOR)
    c.check("서버가 리치를 6 으로 → 4.5 를 넘지 않음", cmd("reach 6", "REACH 6") && waitFor(3_000) { conn.reach == 4.5 } && conn.reach == 4.5)
    c.check("다시 1.4", cmd("reach 1.4", "REACH 1.4") && waitFor(3_000) { conn.reach == 1.4 })
    c.check("다시 로그인(프록시가 다른 서버로 옮김) → 리치 4.5", cmd("relogin", "RELOGIN") && waitFor(3_000) { conn.reach == 4.5 })
    c.check("다시 로그인 뒤 문 A 가 다시 대상", waitFor(3_000) { conn.doorTarget()?.x == 10 })

    // 11. 걷는 중에 누르기: 우클릭 앞의 회전이 문 쪽이고, 우클릭 다음 틱의 이동 패킷까지 그 회전을 유지
    Thread.sleep(400)
    c.check("집으로 (걷기)", tp("home", 10.5, -3.5))
    m = l.got.size
    s.setStick(-1f, 0f) // 서쪽으로 걷기 = yaw 90
    Thread.sleep(300)
    val rWalk = s.useDoor()
    c.check("걷는 중 누르기 → 보냄", rWalk.result == DoorUse.SENT && rWalk.target?.x == 10)
    c.check("걷는 중: 서버가 우클릭을 받음", waitLine(m, "USE 10 6"))
    Thread.sleep(400)
    s.setStick(0f, 0f)
    Thread.sleep(300)
    val w = since(m)
    val wUse = w.indexOfFirst { it.contains("USE 10 6") }
    val lookBefore = if (wUse > 0) w.subList(0, wUse).lastOrNull { it.contains("LOOK") } else null
    val lookAfter = if (wUse >= 0) w.drop(wUse + 1).firstOrNull { it.contains("LOOK") } else null
    val wantYaw = rWalk.target?.yaw ?: Float.NaN
    c.check("걷는 중: 우클릭 앞의 회전은 문 쪽 ($lookBefore, 문 yaw $wantYaw)",
        turn(lookYaw(lookBefore), 90f) > 45f && turn(lookYaw(lookBefore), wantYaw) < 25f)
    c.check("걷는 중: 우클릭 다음 틱까지 회전 유지, 그 뒤 걷는 방향 ($lookAfter)", lookCount(lookAfter) >= 2 && turn(lookYaw(lookAfter), 90f) < 1f)

    // 12. 연타하며 걷기: 이동 패킷은 초당 20번 이하, 우클릭은 겹치지 않음
    Thread.sleep(500)
    c.check("집으로 (연타)", tp("home", 10.5, -3.5))
    m = l.got.size
    s.sendChat("count")
    Thread.sleep(50)
    s.setStick(-1f, 0f)
    var sent = 0
    val end = System.currentTimeMillis() + 900
    while (System.currentTimeMillis() < end) {
        if (s.useDoor().result == DoorUse.SENT) sent++
        Thread.sleep(25)
    }
    s.setStick(0f, 0f)
    c.check("연타: 서버가 셈", waitLine(m, "COUNT", 3_000))
    val count = since(m).lastOrNull { it.contains("COUNT") } ?: ""
    val moves = count.substringAfter("moves=", "").substringBefore(' ').toIntOrNull() ?: -1
    val uses = count.substringAfter("uses=", "").trim().toIntOrNull() ?: -1
    c.check("연타: 1초에 이동 패킷 21개 이하 ($count)", moves in 10..21)
    c.check("연타: 우클릭이 겹치지 않음 (보냄 $sent, 서버가 받은 우클릭 $uses)", sent in 1..5 && uses in 1..5 && uses <= sent)

    // 13. 바꿔 든 뒤 텔레포트: 우클릭 없이 원래 칸으로 되돌림
    Thread.sleep(500)
    c.check("철문 앞으로 (텔레포트)", tp("iron", 16.5, -3.5))
    c.check("다음 바꿔 들기에 텔레포트", cmd("tpnext", "TPNEXT"))
    m = l.got.size
    c.check("철문 누르기 → 보냄 (텔레포트)", s.useDoor().result == DoorUse.SENT)
    c.check("바꿔 든 뒤 텔레포트됨", waitFor(5_000) { since(m).any { it.trim() == "TP" } })
    Thread.sleep(800)
    val tpl = since(m)
    c.check("텔레포트로 취소: 우클릭 없이 원래 칸으로 되돌림 ($tpl)",
        tpl.any { it.contains("HELD 2") } && tpl.any { it.contains("HELD 0") } && tpl.none { it.contains("USE") })

    // 14. 누르는 사이 문이 없어짐: 우클릭을 보내지 않음
    c.check("집으로 (문 없어짐)", tp("home", 10.5, -3.5))
    c.check("다음 회전에 문 A 없애기", cmd("breaknext", "BREAKNEXT"))
    m = l.got.size
    c.check("누르기 → 보냄 (문 없어짐)", s.useDoor().result == DoorUse.SENT)
    c.check("고개를 돌리자 문이 없어짐", waitLine(m, "BROKE"))
    Thread.sleep(600)
    c.check("없어진 문에는 우클릭을 보내지 않음 (${since(m)})", since(m).none { it.contains("USE") })
    c.check("문 되돌리기", cmd("doors", "DOORS"))

    // 15. 입력 녹음의 차례 (웹): 화면은 노트북보다 앞서 걷는다 — 문까지 걷는 녹음의 마지막 틱 뒤에 눌러야 손이 닿는다
    c.check("인벤토리 처음대로 (녹음)", cmd("reset", "RESET"))
    c.check("손이 닿지 않는 곳으로 (녹음)", tp("far", 10.5, 0.5))
    val walk = List(18) { TapeFrame(0, -100, 0) } + List(8) { TapeFrame(0, 0, 0) }
    m = l.got.size
    c.check("걷는 녹음을 보냄", conn.offerTape("door-1", 0, walk, true))
    val pressed = java.util.concurrent.atomic.AtomicReference<DoorUse>()
    conn.afterTape("door-1", walk.size) { pressed.set(s.useDoor().result) }
    val early = s.useDoor().result
    c.check("바로 누르면 아직 손이 닿는 문이 없음 ($early)", early == DoorUse.NO_DOOR)
    c.check("그 틱까지 걸은 뒤에 누르면 열림 (${pressed.get()})", waitLine(m, "DOOR open") && pressed.get() == DoorUse.SENT)
    // 가방을 쓰는 누르기(핫바 가득): 녹음이 열려 있어도 빈 틱이면 되고, 눌린 틱이면 걷는 중이라 거절
    Thread.sleep(400)
    c.check("핫바 가득 (녹음)", cmd("fill", "FILLED"))
    c.check("철문 앞으로 (녹음)", tp("iron", 16.5, -3.5))
    m = l.got.size
    conn.offerTape("door-2", 0, List(40) { TapeFrame(0, 0, 0) }, false)
    waitFor(2_000) { (conn.moveState?.tick ?: 0) >= 2 }
    val still = s.useDoor()
    c.check("빈 틱을 재생하는 중에는 가방으로 옮겨 누름 (${still.result})", still.result == DoorUse.SENT && still.backpack && waitLine(m, "DOOR "))
    Thread.sleep(1_000)
    conn.offerTape("door-3", 0, List(20) { TapeFrame(0, 100, 0) }, true)
    waitFor(2_000) { conn.moveState?.let { it.run == "door-3" && it.tick >= 3 } == true }
    val walking = s.useDoor().result
    c.check("걷는 틱을 재생하는 중에는 거절 ($walking)", walking == DoorUse.MOVING)
    Thread.sleep(1_500)

    c.check("접속 유지", l.state == SessionState.ONLINE)
    s.stop(); Thread.sleep(500)
    return c.done()
}

/**
 * 낮은 단계 우클릭(`harness doorvia <포트>`, 시험 서버 장면 `door` 1.21.4 밖의 버전): 우클릭·팔 휘두르기가 ViaVersion 을 거쳐
 * 제자리·제 면으로 가는지. 그 버전의 청크를 이 시험 서버가 못 만들어서 고르기 없이 `useBlockAt` 으로 바로 보낸다.
 */
fun doorViaTest(port: String): Boolean {
    val c = Checks("doorvia")
    val l = Lines()
    val s = moveSession(port, l)
    s.start()
    c.check("접속", waitFor(20_000) { l.has("READY") })
    Thread.sleep(300)
    val m = l.got.size
    c.check("낮은 단계 우클릭 보냄", s.liveConnection?.useBlockAt(10, 64, -6, 3, 0.5f, 0.5f, 1.0f, swing = true) == true)
    c.check("서버가 제자리(10, 64, -6)·제 면(3)으로 받음", waitFor(5_000) { l.got.toList().drop(m).any { it.contains("USE 10 64 -6 3 ") } })
    c.check("팔 휘두르기도 받음", waitFor(3_000) { l.got.toList().drop(m).any { it.contains("SWING") } })
    val v = l.got.toList().drop(m)
    c.check("순서: 우클릭 → 팔 ($v)", v.indexOfFirst { it.contains("USE 10 64 -6") } in 0 until v.indexOfFirst { it.contains("SWING") })
    c.check("접속 유지", l.state == SessionState.ONLINE)
    s.stop(); Thread.sleep(500)
    return c.done()
}
