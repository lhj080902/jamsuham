import kr.jamsuham.core.AfkSession
import kr.jamsuham.core.Menu
import kr.jamsuham.core.PlayerInfo
import kr.jamsuham.core.SessionState
import kr.jamsuham.core.net.McConnection
import kr.jamsuham.core.text.ChatText
import kr.jamsuham.core.world.DoorTargeting
import kr.jamsuham.core.world.DoorUse
import kr.jamsuham.core.world.EntityKinds
import kr.jamsuham.core.world.Npc
import kr.jamsuham.core.world.NpcTargeting
import kr.jamsuham.core.world.NpcUse
import kr.jamsuham.core.world.Npcs
import kr.jamsuham.core.world.TapeFrame
import kr.jamsuham.core.world.World
import kr.jamsuham.core.world.aimBefore
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

// NPC 누르기 · 지도에 NPC 시험. 설계: docs/superpowers/specs/2027-01-01-npc-interaction-design.md

private const val PLAYER = 147
private const val INTERACTION = 66
private const val VILLAGER = 132
private const val TRADER = 134
private const val FOX = 52
private const val GOLEM = 67
private const val TEXT = 124
private const val STAND = 5

/** 보통 계정(버전 4)과 Citizens 가 만드는 NPC(버전 2)의 UUID */
private val HUMAN = UUID.fromString("0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0f1")
private val CITIZENS = UUID.fromString("0f1e2d3c-4b5a-2978-8695-a4b3c2d1e0f1")

private fun millis(job: () -> Unit): Double { val t = System.nanoTime(); job(); return (System.nanoTime() - t) / 1e6 }

private fun info(uuid: UUID, name: String, shown: String? = null) = PlayerInfo(uuid, name, shown?.let { ChatText.fromLegacy(it) }, 0, 0, null, 0)

/** 내 자리 (8.5, 64, 8.5) 에서 보이는 NPC */
private fun Npcs.seen(): List<Npc> = near(8.5, 64.0, 8.5)

/** 두 칸 앞에 선 것 하나 */
private fun Npcs.put(id: Int, type: Int, x: Double = 8.5, y: Double = 64.0, z: Double = 6.5, uuid: UUID = HUMAN, mannequin: Boolean = false, info: PlayerInfo? = null) =
    add(id, uuid, type, x, y, z, mannequin, info)

/** NPC 기억하기 · 고르기(`harness npcs`) — 서버 없이 */
fun npcsTest(): Boolean {
    val c = Checks("npcs")
    npcMemory(c)
    npcTargets(c)
    npcRecords(c)
    return c.done()
}

/** 무엇을 NPC 로 보는지·이름·겹친 것·크기·한도 */
private fun npcMemory(c: Checks) {
    fun npcs(fill: Npcs.() -> Unit) = Npcs().apply(fill)
    fun nameOf(fill: Npcs.() -> Unit) = npcs(fill).seen().singleOrNull()?.name

    // 1. 자료
    fun role(type: Int) = EntityKinds.of(type)?.role
    c.check("자료: 사람·interaction·주민·떠돌이 상인·글자·갑옷 거치대·여우를 앎",
        role(PLAYER) == EntityKinds.Role.PLAYER && role(INTERACTION) == EntityKinds.Role.INTERACTION && role(VILLAGER) == EntityKinds.Role.TRADER &&
            role(TRADER) == EntityKinds.Role.TRADER && role(TEXT) == EntityKinds.Role.TEXT && role(STAND) == EntityKinds.Role.STAND && role(FOX) == EntityKinds.Role.ANIMAL)
    c.check("자료: 좀비(143)·스켈레톤(108)·말(63)·낙타(19)·액자(70)·보트(84)·광산 수레(81)·아이템 표시(69)는 없음",
        listOf(143, 108, 63, 19, 70, 84, 81, 69, -1, 9999).all { EntityKinds.of(it) == null })

    // 2. 무엇을 NPC 로 보는지
    c.check("마네킹", npcs { put(1, PLAYER, mannequin = true) }.seen().size == 1)
    c.check("Citizens(UUID 버전 2)", npcs { put(1, PLAYER, uuid = CITIZENS, info = info(CITIZENS, "Shop")) }.seen().size == 1)
    c.check("FancyNpcs(계정 이름이 색 코드)", npcs { put(1, PLAYER, info = info(HUMAN, "§a§1§k§r§0§b§c§d")) }.seen().size == 1)
    c.check("interaction", npcs { put(1, INTERACTION) }.seen().size == 1)
    c.check("주민·떠돌이 상인", npcs { put(1, VILLAGER); put(2, TRADER, x = 10.5) }.seen().size == 2)
    c.check("이름표가 늘 보이는 여우", npcs { put(1, FOX); data(1, 2, "여우 상인"); data(1, 3, true) }.seen().singleOrNull()?.name == "여우 상인")
    c.check("표시가 없는 사람 모양은 사람: 받지 않음(false)",
        Npcs().run { !put(1, PLAYER, info = info(HUMAN, "Steve")) && !put(2, PLAYER, info = null) && seen().isEmpty() && !knows(1) })
    c.check("NPC 로 본 사람 모양은 true (사람 목록에 넣지 말 것)", Npcs().put(1, PLAYER, uuid = CITIZENS))
    c.check("비정품(버전 3)·베드락(버전 0) 사람도 사람",
        Npcs().run { !put(1, PLAYER, uuid = UUID.nameUUIDFromBytes("OfflinePlayer:Steve".toByteArray())) && !put(2, PLAYER, uuid = UUID(0L, 2535412345678901L)) })
    c.check("이름표가 없는 여우는 안 봄", npcs { put(1, FOX) }.seen().isEmpty())
    c.check("이름표가 있어도 늘 보이지 않는 여우는 안 봄", npcs { put(1, FOX); data(1, 2, "뭉치") }.seen().isEmpty())
    c.check("늘 보이게만 하고 이름이 없는 여우는 안 봄", npcs { put(1, FOX); data(1, 3, true) }.seen().isEmpty())
    c.check("갑옷 거치대·떠 있는 글자는 NPC 가 아님",
        npcs { put(1, STAND); data(1, 2, "잠수 상점"); data(1, 3, true); put(2, TEXT, x = 10.5); data(2, 23, "안내") }.seen().isEmpty())
    c.check("좀비는 안 봄", Npcs().run { !put(1, 143) && seen().isEmpty() && !knows(1) })

    // 3. 이름
    c.check("이름표가 먼저", nameOf { put(1, PLAYER, uuid = CITIZENS, info = info(CITIZENS, "Npc", "목록 이름")); data(1, 2, "잠수 상점") } == "잠수 상점")
    c.check("그다음 목록 이름", nameOf { put(1, PLAYER, uuid = CITIZENS, info = info(CITIZENS, "Npc", "§e목록 이름")) } == "목록 이름")
    c.check("그다음 계정 이름", nameOf { put(1, PLAYER, uuid = CITIZENS, info = info(CITIZENS, "§6Shop")) } == "Shop")
    c.check("아무 이름도 없으면 NPC", nameOf { put(1, INTERACTION) } == "NPC" && nameOf { put(1, VILLAGER) } == "NPC")
    c.check("색 코드를 뺌", nameOf { put(1, VILLAGER); data(1, 2, "§a§l잠수 §r상점") } == "잠수 상점")
    for (fake in listOf("Mannequin", "CIT-0f1e2d3c4b5a", "<empty>", "  ", "§a§r", "\u3164", "\uE123", "\u200B"))
        c.check("쓸 수 없는 이름은 건너뜀: ${fake.map { if (it.code in 33..126) it.toString() else "U+%04X".format(it.code) }.joinToString("")}",
            nameOf { put(1, PLAYER, mannequin = true, info = info(HUMAN, "§a§b", fake)) } == "NPC")
    c.check("Citizens 의 가짜 계정 이름 대신 머리 위 글자",
        nameOf { put(1, PLAYER, uuid = CITIZENS, info = info(CITIZENS, "CIT-0f1e2d3c4b5a")); put(2, TEXT, y = 66.0); data(2, 23, "잠수 상점") } == "잠수 상점")
    c.check("진짜 목록 이름이 있으면 머리 위 글자보다 먼저",
        nameOf { put(1, PLAYER, uuid = CITIZENS, info = info(CITIZENS, "Shop")); put(2, TEXT, y = 66.0); data(2, 23, "우클릭하세요") } == "Shop")
    c.check("여러 줄이면 글이 있는 첫 줄", nameOf { put(1, VILLAGER); data(1, 2, "\n  \n§e잠수  상점\n우클릭하세요") } == "잠수 상점")
    c.check("24자까지", nameOf { put(1, VILLAGER); data(1, 2, "가".repeat(40)) } == "가".repeat(24))
    c.check("잘린 이모지 반쪽이 안 남음", nameOf { put(1, VILLAGER); data(1, 2, "가".repeat(23) + "\uD83D\uDE00") } == "가".repeat(23))
    c.check("제어 문자·그림 글자를 뺌", nameOf { put(1, VILLAGER); data(1, 2, "\uE000상\u0007점\u200B") } == "상 점")
    c.check("interaction 의 이름표: 늘 보이게 한 것은 게임도 그림(Citizens 의 이름표 방식 하나)", nameOf { put(1, INTERACTION); data(1, 2, "잠수 상점"); data(1, 3, true) } == "잠수 상점")
    c.check("숨긴 것은 플러그인이 적어 둔 번호라 쓰지 않음", nameOf { put(1, INTERACTION); data(1, 2, "shop_1") } == "NPC")
    c.check("목록 이름이 나중에 옴(FancyNpcs)", Npcs().run {
        put(1, PLAYER, info = info(HUMAN, "§a§b§c§d"))
        val before = seen().single().name
        named(info(HUMAN, "§a§b§c§d", "강화 상인"))
        before == "NPC" && seen().single().name == "강화 상인"
    })
    c.check("같은 UUID 로 새로 나타나고 옛것이 사라져도 목록 이름을 받음", Npcs().run {
        put(1, PLAYER, info = info(HUMAN, "§a§b")); put(2, PLAYER, info = info(HUMAN, "§a§b")); remove(1)
        named(info(HUMAN, "§a§b", "강화 상인"))
        seen().single().name == "강화 상인"
    })
    c.check("남의 목록 이름은 상관없음", nameOf { put(1, PLAYER, uuid = CITIZENS, info = info(CITIZENS, "Shop")); named(info(HUMAN, "Steve", "스티브")) } == "Shop")
    c.check("이름표를 지우면 다시 계정 이름", nameOf { put(1, PLAYER, uuid = CITIZENS, info = info(CITIZENS, "Shop")); data(1, 2, "잠깐"); data(1, 2, null) } == "Shop")

    // 4. 머리 위 글자
    c.check("바로 위의 글자(옆 0.6·위 3.4)", nameOf { put(1, VILLAGER); put(2, TEXT, x = 9.1, y = 67.4); data(2, 23, "도구 상점") } == "도구 상점")
    c.check("옆 0.8칸은 아님", nameOf { put(1, VILLAGER); put(2, TEXT, x = 9.3, y = 66.0); data(2, 23, "옆집") } == "NPC")
    c.check("앞뒤로 0.8칸도, 비스듬히 0.85칸도 아님",
        listOf(8.5 to 7.3, 9.1 to 7.1).all { (x, z) -> nameOf { put(1, VILLAGER); put(2, TEXT, x = x, y = 66.0, z = z); data(2, 23, "옆집") } == "NPC" })
    c.check("위 3.6칸은 아님", nameOf { put(1, VILLAGER); put(2, TEXT, y = 67.6); data(2, 23, "간판") } == "NPC")
    c.check("발 아래(0.6칸)는 아님", nameOf { put(1, VILLAGER); put(2, TEXT, y = 63.4); data(2, 23, "바닥") } == "NPC")
    c.check("발밑 0.3칸은 됨", nameOf { put(1, VILLAGER); put(2, TEXT, y = 63.7); data(2, 23, "도구 상점") } == "도구 상점")
    c.check("여러 개면 맨 위의 것", nameOf {
        put(1, VILLAGER)
        put(2, TEXT, y = 66.2); data(2, 23, "우클릭하세요")
        put(3, TEXT, y = 66.5); data(3, 23, "잠수 상점")
        put(4, TEXT, y = 66.8); data(4, 23, "\uE001")
    } == "잠수 상점")
    c.check("글자를 위로 옮겨 그린 것도 그 높이로", nameOf {
        put(1, VILLAGER)
        put(2, TEXT, y = 66.2); data(2, 23, "아랫줄")
        put(3, TEXT, y = 65.0); data(3, 23, "윗줄"); data(3, 11, 2.0f)
    } == "윗줄")
    c.check("글자를 얼마나 옮겨 그리는지가 숫자가 아니면 그 값은 무시", nameOf { put(1, VILLAGER); put(2, TEXT, y = 66.0); data(2, 23, "잠수 상점"); data(2, 11, Float.NaN) } == "잠수 상점")
    c.check("얹힌 글자는 자리가 멀어도(서버가 자리를 안 알려 줌)", nameOf {
        put(1, VILLAGER); put(2, TEXT, x = 40.0, y = 90.0, z = 40.0); data(2, 23, "얹힌 이름"); ride(1, intArrayOf(7, 2))
    } == "얹힌 이름")
    c.check("남에게 얹힌 글자는 내 이름이 아님", npcs {
        put(1, VILLAGER); put(3, VILLAGER, x = 12.5); put(2, TEXT, x = 40.0, y = 90.0, z = 40.0); data(2, 23, "얹힌 이름"); ride(3, intArrayOf(2))
    }.seen().map { it.name } == listOf("NPC", "얹힌 이름"))
    c.check("얹힌 글자가 여럿이면 위로 더 옮겨 그린 것", nameOf {
        put(1, VILLAGER)
        put(2, TEXT); data(2, 23, "아랫줄"); data(2, 11, 0.2f)
        put(3, TEXT); data(3, 23, "윗줄"); data(3, 11, 0.5f)
        ride(1, intArrayOf(2, 3))
    } == "윗줄")
    c.check("탔던 것이 사라진 뒤 같은 번호가 다시 나타나도 얹힌 것이 아님", nameOf {
        put(1, VILLAGER); put(2, TEXT, x = 40.0, y = 90.0, z = 40.0); data(2, 23, "얹힌 이름"); ride(1, intArrayOf(2)); remove(1); put(1, VILLAGER)
    } == "NPC")
    c.check("다른 것에 누가 타고 내린 것은 상관없음", nameOf {
        put(1, VILLAGER); put(2, TEXT, x = 40.0, y = 90.0, z = 40.0); data(2, 23, "얹힌 이름"); ride(1, intArrayOf(2)); ride(77, intArrayOf(9)); ride(77, intArrayOf())
    } == "얹힌 이름")
    c.check("내려오면 제자리의 글자로", nameOf {
        put(1, VILLAGER); put(2, TEXT, x = 40.0, y = 90.0, z = 40.0); data(2, 23, "얹힌 이름"); ride(1, intArrayOf(2)); ride(1, intArrayOf())
    } == "NPC")
    // 이름표 플러그인은 사람에게 글자를 얹는다. 서버는 얹힌 것의 자리를 안 알려 줘서, 그 사람이 떠나도 적어 둔 자리는 처음 그대로다
    fun Npcs.steve() { put(50, PLAYER, x = 8.9, info = info(HUMAN, "Steve_1")) }
    fun Npcs.nameTag() { put(2, TEXT, x = 8.9, y = 66.0); data(2, 23, "Steve_1") }
    c.check("사람에게 얹힌 이름표는 그 자리에 선 NPC 의 이름이 아님", nameOf { put(1, VILLAGER); steve(); nameTag(); ride(50, intArrayOf(2), true) } == "NPC")
    c.check("옆에 사람이 나타나도 떠 있는 글자는 그대로 이름", nameOf { put(1, VILLAGER); nameTag(); steve() } == "Steve_1")
    c.check("그 사람이 나중에 나타나도", nameOf { put(1, VILLAGER); nameTag(); ride(50, intArrayOf(2)); steve() } == "NPC")
    c.check("그 사람이 사라진 뒤에도", nameOf { put(1, VILLAGER); steve(); nameTag(); ride(50, intArrayOf(2), true); remove(50) } == "NPC")
    c.check("사람에게서 내리면 제자리의 글자", nameOf { put(1, VILLAGER); steve(); nameTag(); ride(50, intArrayOf(2), true); ride(50, intArrayOf(), true) } == "Steve_1")
    c.check("사람에게서 다른 것으로 옮겨 얹혀도 제자리의 글자", nameOf { put(1, VILLAGER); steve(); nameTag(); ride(50, intArrayOf(2), true); ride(77, intArrayOf(2)) } == "Steve_1")
    c.check("사람이 아닌 것(안 보이는 슬라임 등)에 얹힌 글자는 제자리의 글자",
        nameOf { put(1, VILLAGER); put(2, TEXT, y = 66.0); data(2, 23, "잠수 상점"); ride(77, intArrayOf(2)) } == "잠수 상점")
    c.check("글자가 사라지면 다시 NPC", nameOf { put(1, VILLAGER); put(2, TEXT, y = 66.0); data(2, 23, "잠수 상점"); remove(2) } == "NPC")
    fun stand(flags: Int, y: Double, shown: Boolean = true) = nameOf {
        put(1, VILLAGER); put(2, STAND, y = y); data(2, 2, "거치대 이름"); data(2, 3, shown); data(2, 15, flags)
    }
    c.check("갑옷 거치대 이름표: 보통 크기는 발에서 2.475칸 위", stand(0, 65.0) == "거치대 이름" && stand(0, 65.1) == "NPC")
    c.check("갑옷 거치대 이름표: 작은 것은 1.4875칸 위", stand(1, 66.0) == "거치대 이름" && stand(1, 66.1) == "NPC")
    c.check("갑옷 거치대 이름표: marker 는 0.5칸 위", stand(16, 67.0) == "거치대 이름" && stand(16, 67.1) == "NPC")
    c.check("이름표가 늘 보이지 않는 갑옷 거치대는 안 봄", stand(0, 64.0, shown = false) == "NPC" && nameOf { put(1, VILLAGER); put(2, STAND); data(2, 2, "숨은 이름") } == "NPC")

    // 5. 겹친 것
    npcs { put(9, PLAYER, mannequin = true, info = info(HUMAN, "§a§b", "잠수 상점")); put(4, INTERACTION, x = 8.8) }.seen().let {
        c.check("마네킹 + interaction(0.3칸) = 점 하나", it.size == 1)
        c.check("번호는 작은 쪽, 이름은 있는 쪽", it.single().id == 4 && it.single().name == "잠수 상점" && it.single().parts.map { p -> p.id }.sorted() == listOf(4, 9))
    }
    c.check("0.6칸 떨어지면 둘", npcs { put(1, VILLAGER); put(2, VILLAGER, x = 9.1) }.seen().size == 2)
    c.check("비스듬히 0.64칸(옆 0.45·앞 0.45)도 둘", npcs { put(1, VILLAGER); put(2, VILLAGER, x = 8.95, z = 6.95) }.seen().size == 2)
    c.check("위아래 1.9칸은 하나, 2.1칸은 따로", npcs { put(1, VILLAGER); put(2, INTERACTION, y = 65.9) }.seen().size == 1 && npcs { put(1, VILLAGER); put(2, INTERACTION, y = 66.1) }.seen().size == 2)
    c.check("발밑에 깔아 둔 interaction(1칸 아래)은 함께", npcs { put(1, VILLAGER); put(2, INTERACTION, y = 63.0) }.seen().size == 1)
    c.check("이름표 없는 여우는 겹쳐도 안 셈", npcs { put(1, VILLAGER); put(2, FOX) }.seen().single().parts.size == 1)

    // 6. 크기
    fun size(type: Int, fill: Npcs.() -> Unit = {}) = npcs { put(1, type, mannequin = type == PLAYER); fill() }.seen().single().parts.single().let {
        "%.3f×%.3f".format(it.maxX - it.minX, it.maxY - it.minY)
    }
    c.check("사람 모양 0.6×1.8", size(PLAYER) == "0.600×1.800")
    c.check("주민 0.6×1.95", size(VILLAGER) == "0.600×1.950")
    c.check("새끼 주민은 반", size(VILLAGER) { data(1, 16, true) } == "0.300×0.975")
    c.check("크기 속성 2배", size(VILLAGER) { scale(1, 2.0) } == "1.200×3.900")
    c.check("엉터리 크기 속성은 범위 안으로", size(VILLAGER) { scale(1, 1e9) } == "9.600×31.200" && size(VILLAGER) { scale(1, Double.NaN) } == "0.600×1.950")
    c.check("웅크린 마네킹 1.5", size(PLAYER) { data(1, 6, 5) } == "0.600×1.500")
    c.check("엎드린(헤엄) 마네킹 0.6", size(PLAYER) { data(1, 6, 3) } == "0.600×0.600")
    c.check("누운(자는) 마네킹 0.2", size(PLAYER) { data(1, 6, 2) } == "0.200×0.200")
    c.check("interaction 은 알려 주기 전에는 1×1", size(INTERACTION) == "1.000×1.000")
    c.check("interaction 의 너비·높이", size(INTERACTION) { data(1, 8, 0.8f); data(1, 9, 2.0f) } == "0.800×2.000")
    c.check("크기가 0 인 interaction 은 누를 수 없으므로 안 봄", npcs { put(1, INTERACTION); data(1, 8, 0f) }.seen().isEmpty())
    c.check("엉터리 너비(NaN·음수)는 무시", size(INTERACTION) { data(1, 8, Float.NaN); data(1, 9, -3f) } == "1.000×1.000")
    c.check("체력(9번, 주민)을 높이로 읽지 않음", size(VILLAGER) { data(1, 8, 1); data(1, 9, 20f) } == "0.600×1.950")
    c.check("상자는 발 가운데에서 양쪽으로", npcs { put(1, GOLEM); data(1, 2, "골렘"); data(1, 3, true) }.seen().single().parts.single().let {
        abs(it.minX - 7.8) < 1e-9 && abs(it.maxX - 9.2) < 1e-9 && it.minY == 64.0 && abs(it.minZ - 5.8) < 1e-9 && abs(it.maxZ - 7.2) < 1e-9
    })

    // 7. 옮기기 · 지우기
    c.check("조금 옮기기", npcs { put(1, VILLAGER); move(1, 1.0, 0.5, -0.25) }.seen().single().let { it.x == 9.5 && it.y == 64.5 && it.z == 6.25 })
    c.check("자리로 옮기기", npcs { put(1, VILLAGER); place(1, 1.0, 65.0, 2.0) }.seen().single().let { it.x == 1.0 && it.y == 65.0 && it.z == 2.0 })
    c.check("지금 자리를 물음(상대 텔레포트용), 모르는 번호는 null",
        npcs { put(1, VILLAGER) }.run { at(1)?.toList() == listOf(8.5, 64.0, 6.5) && at(2) == null })
    c.check("글자도 옮김", nameOf { put(1, VILLAGER); put(2, TEXT, x = 20.0, y = 66.0); data(2, 23, "잠수 상점"); place(2, 8.5, 66.0, 6.5) } == "잠수 상점")
    c.check("글자도 조금씩 옮김", nameOf { put(1, VILLAGER); put(2, TEXT, x = 10.5, y = 66.0); data(2, 23, "잠수 상점"); move(2, -1.0, 0.0, 0.0); move(2, -1.0, 0.0, 0.0) } == "잠수 상점")
    c.check("지우기", npcs { put(1, VILLAGER); remove(1) }.run { seen().isEmpty() && !knows(1) })
    c.check("비우기(다른 월드)", npcs { put(1, VILLAGER); put(2, TEXT); clear() }.run { seen().isEmpty() && !knows(1) && !knows(2) })
    c.check("같은 번호로 다시 오면 정보가 새로", nameOf { put(1, VILLAGER); data(1, 2, "옛 이름"); put(1, VILLAGER) } == "NPC")
    c.check("NPC 였던 번호로 사람이 오면 NPC 가 아님", npcs { put(1, VILLAGER); put(1, PLAYER, info = info(HUMAN, "Steve")) }.seen().isEmpty())
    c.check("모르는 번호의 소식은 무시", npcs { data(5, 2, "x"); move(5, 1.0, 1.0, 1.0); place(5, 1.0, 1.0, 1.0); scale(5, 2.0); ride(5, intArrayOf(6)); remove(5) }.seen().isEmpty())
    c.check("칸 번호는 맞는데 값이 엉뚱하면 무시", nameOf { put(1, VILLAGER); data(1, 2, 7); data(1, 3, "예"); data(1, 6, "x"); data(1, 16, 1) } == "NPC")
    c.check("숫자가 아닌 자리는 안 옮김", npcs { put(1, VILLAGER); place(1, Double.NaN, 64.0, 6.5); move(1, Double.POSITIVE_INFINITY, 0.0, 0.0) }.seen().single().x == 8.5)

    // 8. 어디까지 보이는지
    c.check("위아래 5칸까지", npcs {
        put(1, VILLAGER, y = 69.0); put(2, VILLAGER, x = 12.5, y = 69.1); put(3, VILLAGER, x = 14.5, y = 59.0); put(4, VILLAGER, x = 16.5, y = 58.9)
    }.seen().map { it.id } == listOf(1, 3))
    c.check("가까운 것부터 100개", npcs { for (i in 1..150) put(i, VILLAGER, x = 8.5 + (151 - i), z = 8.5) }.seen().let { it.size == 100 && it.first().id == 150 && it.last().id == 51 })

    // 9. 한도
    Npcs().run {
        for (i in 1..501) put(i, VILLAGER, x = i * 2.0)
        c.check("종류마다 500개까지(501번째는 안 받음)", knows(500) && !knows(501))
        put(600, INTERACTION); put(601, PLAYER, uuid = CITIZENS)
        c.check("주민이 가득이어도 다른 종류는 받음", knows(600) && knows(601))
        remove(1); put(501, VILLAGER)
        c.check("하나 사라지면 다시 받음", knows(501))
        c.check("가득일 때 온 NPC 도 사람으로 세지 않음", run { for (i in 1000..1500) put(i, PLAYER, uuid = CITIZENS); !knows(1500) && put(1501, PLAYER, uuid = CITIZENS) })
    }
    Npcs().run {
        for (i in 1..501) put(i, TEXT)
        c.check("글자도 500개까지", knows(500) && !knows(501))
        put(600, STAND)
        c.check("글자가 가득이어도 갑옷 거치대는 받음", knows(600))
    }
    Npcs().run {
        // 한곳에 겹치지 않게 빽빽이: 사람·interaction·주민·여우 500개씩, 글자·거치대 500개씩
        var id = 1
        for (type in listOf(PLAYER, INTERACTION, VILLAGER, FOX)) repeat(500) { k ->
            put(id, type, x = (id % 50) * 0.6, z = (id / 50) * 0.6, uuid = CITIZENS)
            if (type == FOX) { data(id, 2, "여우$k"); data(id, 3, true) }
            id++
        }
        for (type in listOf(TEXT, STAND)) repeat(500) { k ->
            put(id, type, x = (k % 50) * 0.6, y = 66.0, z = (k / 50) * 0.6)
            data(id, if (type == TEXT) 23 else 2, "글$k"); data(id, 3, true)
            id++
        }
        repeat(20) { seen() }
        val t = System.nanoTime()
        repeat(20) { seen() }
        val ms = (System.nanoTime() - t) / 20 / 1e6
        c.check("가득 차도 한 번 보는 데 50ms 안 (%.1fms)".format(ms), ms < 50 && seen().size == 100)
    }
    // 8MB 짜리 패킷 하나로 네트워크 스레드(잠수 모두가 같이 씀)를 붙잡지 못하게
    Npcs().run {
        put(9000, VILLAGER)
        for (i in 1..500) { put(i, TEXT, x = 40.0); put(500 + i, STAND, x = 40.0) }
        data(1, 23, "얹힌 이름")
        val riders = IntArray(8_000_000) { 1_000_000 + it }.also { it[it.size - 1] = 1 }
        val ms = millis { ride(9000, riders) }
        c.check("얹힌 것이 800만 개라고 해도 0.5초 안, 맨 끝의 글자도 알아봄 (%.0fms)".format(ms), ms < 500 && seen().single().name == "얹힌 이름")
    }
    Npcs().run {
        for (i in 1..500) { put(i, PLAYER, uuid = UUID(0x2000L, i.toLong())); put(500 + i, INTERACTION); put(1000 + i, VILLAGER); put(1500 + i, FOX) }
        val steve = info(HUMAN, "Steve")
        val ms = millis { repeat(470_000) { named(steve) } }
        c.check("접속자 목록의 이름이 47만 줄 바뀌어도 0.5초 안 (%.0fms)".format(ms), ms < 500 && knows(500))
    }

    // 10. 네트워크 스레드가 옮기는 도중에 화면이 물음
    Npcs().run {
        for (i in 1..300) put(i, VILLAGER, x = i.toDouble())
        val moving = AtomicBoolean(true)
        val mover = thread { val r = java.util.Random(1); while (moving.get()) place(1 + r.nextInt(300), r.nextDouble() * 300, 64.0, r.nextDouble() * 300) }
        val broke = (1..500).mapNotNull { runCatching { seen() }.exceptionOrNull() }
        moving.set(false)
        mover.join()
        c.check("300개가 쉬지 않고 움직이는 동안 500번 물어도 오류 없음 (${broke.size}번 ${broke.firstOrNull()})", broke.isEmpty())
    }
}

/** 손이 닿는 NPC 고르기. 눈은 (8.5, 65.62, 8.5), yaw 180 = 북쪽(z 가 작아지는 쪽) */
private fun npcTargets(c: Checks) {
    val w = flatWorld()
    val eye = 64 + DoorTargeting.EYE
    fun scene(fill: Npcs.() -> Unit) { w.npcs.clear(); w.players.clear(); w.npcs.fill() }
    fun person(id: Int, x: Double, z: Double, y: Double = 64.0) { w.players[id] = World.Entity(id, HUMAN, x, y, z) }
    fun find(yaw: Float = 180f, pitch: Float = 0f, reach: Double = NpcTargeting.REACH, x: Double = 8.5, y: Double = eye, z: Double = 8.5) =
        NpcTargeting.find(w, x, y, z, reach, yaw, pitch)
    fun aim(id: Int, yaw: Float = 180f, reach: Double = NpcTargeting.REACH) = NpcTargeting.aim(w, id, 8.5, eye, 8.5, reach, yaw, 0f)
    fun along(id: Int, yaw: Float, pitch: Float) = NpcTargeting.along(w, id, 8.5, eye, 8.5, NpcTargeting.REACH, yaw, pitch)
    fun near(a: Double, b: Double, by: Double = 1e-3) = abs(a - b) <= by

    // 1. 겨누기
    scene { put(1, PLAYER, mannequin = true) }
    find().let {
        c.check("두 칸 앞의 마네킹: 앞면까지 1.7칸", it != null && it.npc.id == 1 && it.entity == 1 && near(it.distance, 1.7))
        c.check("눈높이로 똑바로 봄", it != null && near(abs(it.yaw.toDouble()), 180.0) && near(it.pitch.toDouble(), 0.0))
        c.check("누르는 점은 발에서 앞면·눈높이", it != null && near(it.dx, 0.0) && near(it.dy, 1.62) && near(it.dz, 0.3))
    }
    scene { put(1, FOX); data(1, 2, "여우"); data(1, 3, true) }
    find().let { c.check("키가 작으면 내려다봄, 누르는 점은 상자 안", it != null && it.pitch > 20 && it.dy in 0.0..0.7001 && abs(it.dx) <= 0.3001 && abs(it.dz) <= 0.3001) }
    scene { put(1, VILLAGER, x = 10.5, z = 8.5) }
    c.check("옆(동쪽)은 yaw -90", find(yaw = -90f)?.let { near(it.yaw.toDouble(), -90.0) && near(it.dx, -0.3) } == true)

    // 2. 리치
    scene { put(1, VILLAGER, z = 8.5 - 3.25) }
    c.check("상자까지 2.95칸은 닿음", find() != null)
    scene { put(1, VILLAGER, z = 8.5 - 3.35) }
    c.check("3.05칸은 안 닿음", find() == null)
    scene { put(1, VILLAGER, x = 8.5 + 2.35, z = 8.5 - 2.35) }
    c.check("비스듬히: 가운데는 멀어도 가까운 모서리가 닿으면 됨", find()?.let { it.distance <= 3.0 } == true)
    scene { put(1, INTERACTION, x = 18.5, z = 1.3); data(1, 8, 14.4f); data(1, 9, 3f) }
    c.check("아주 넓은 것: 가운데를 보면 겉면까지 3.45칸이라, 닿는 가까운 곳을 봄", find(yaw = -90f)?.let { it.distance <= 3.0 } == true)
    c.check("리치는 3칸", NpcTargeting.REACH == 3.0)
    scene { put(1, VILLAGER, z = 8.5 - 2.8) }
    c.check("서버가 줄인 리치 2.0", find(reach = 2.0) == null && find() != null)
    scene { put(1, INTERACTION, z = 8.3); data(1, 8, 2f); data(1, 9, 3f) }
    find(yaw = 37f, pitch = 12f).let { c.check("눈이 상자 안이면 거리 0, 고개 그대로", it != null && it.distance == 0.0 && it.yaw == 37f && it.pitch == 12f && near(it.dy, 1.62)) }
    scene { }
    c.check("아무도 없으면 없음", find() == null)

    // 3. 벽
    val stone = 1
    scene { put(1, VILLAGER) }
    w.setBlock(8, 64, 7, stone)
    c.check("한 칸 높이 계산대 너머는 됨", find() != null)
    w.setBlock(8, 65, 7, stone)
    c.check("두 칸 높이 벽 너머는 안 됨", find() == null && find(z = 9.3) == null)
    w.setBlock(8, 64, 7, 0)
    c.check("벽 밑 틈으로 발이 보이면 됨", find(z = 9.3)?.let { it.pitch > 20 && it.dy < 1 } == true)
    w.setBlock(8, 65, 7, 0)
    c.check("벽을 치우면 됨", find() != null)
    scene { put(1, VILLAGER, x = 7.95, z = 6.0) }
    w.setBlock(8, 64, 7, stone); w.setBlock(8, 65, 7, stone)
    c.check("기둥 옆으로 어깨만 보이면 그 어깨를 봄", find(x = 8.05)?.let { it.dx < -0.2 } == true)
    w.setBlock(7, 64, 7, stone); w.setBlock(7, 65, 7, stone)
    c.check("기둥이 둘이면 안 보임", find(x = 8.05) == null)
    for (bx in 7..8) for (by in 64..65) w.setBlock(bx, by, 7, 0)
    scene { put(1, VILLAGER, x = 8.5, z = -0.6) }
    c.check("청크를 안 받은 곳은 안 됨", NpcTargeting.find(w, 8.5, eye, 1.5, 3.0, 180f, 0f) == null)
    // 벽 속의 상자(벽에 붙인 단추 흉내): 겉면에 꼭 맞으면 누를 수 있다
    scene { put(1, INTERACTION, x = 8.5, y = 65.0, z = 6.5) }
    w.setBlock(8, 65, 6, stone)
    c.check("블록과 꼭 같은 크기의 interaction 은 됨", find() != null)
    w.setBlock(8, 65, 6, 0)

    // 4. 사람과 다른 것이 가림
    scene { put(1, VILLAGER) }
    person(50, 8.5, 7.6)
    c.check("사람이 앞을 막으면 안 됨 (사람을 누르지도 않음)", find() == null)
    person(50, 9.05, 7.6)
    find().let { c.check("옆으로 비켜서 틈이 보이면 그 틈으로", it != null && it.entity == 1) }
    person(50, 8.5, 5.5)
    c.check("뒤에 선 사람은 상관없음", find() != null)
    person(50, 8.5, 6.0)
    c.check("바로 뒤에 붙어 선(내 손도 닿는) 사람도 상관없음", find() != null)
    person(50, 8.6, 8.4)
    c.check("내 눈이 다른 사람 안이면 안 됨 (게임도 그 사람을 봄)", find() == null)
    scene { put(1, VILLAGER); put(2, FOX, z = 7.5) }
    c.check("이름 없는 여우가 앞에 있어도 머리가 보이면 됨", find()?.entity == 1)
    scene { put(1, FOX, z = 6.5); data(1, 2, "여우"); data(1, 3, true); put(2, GOLEM, z = 7.4) }
    c.check("이름 없는 골렘이 앞을 막으면 안 됨", find() == null)
    scene { put(1, VILLAGER); put(2, VILLAGER, z = 7.3) }
    c.check("NPC 둘이 앞뒤로 서면 앞의 것", find()?.entity == 2)
    c.check("뒤의 것을 콕 집어도 가렸으면 안 됨", aim(1) == null && aim(2) != null)

    // 5. 겹친 것
    scene { put(3, PLAYER, mannequin = true, info = info(HUMAN, "§a§b", "잠수 상점")); put(7, INTERACTION); data(7, 8, 0.8f); data(7, 9, 2f); data(7, 10, true) }
    find().let {
        c.check("마네킹을 감싼 interaction: 먼저 닿는 interaction 을 누름", it != null && it.entity == 7 && it.npc.id == 3 && it.npc.name == "잠수 상점" && near(it.distance, 1.6))
        c.check("누르는 점은 그 interaction 의 발에서", it != null && near(it.dz, 0.4))
        c.check("반응하는 interaction 이면 팔을 휘두름", it != null && it.swing)
    }
    c.check("묶음 가운데 어느 번호로 불러도 같은 NPC", aim(3)?.entity == 7 && aim(7)?.npc?.id == 3)
    c.check("모르는 번호는 없음", aim(99) == null)
    scene { put(3, PLAYER, mannequin = true); put(7, INTERACTION); data(7, 8, 0.3f); data(7, 9, 2f) }
    c.check("마네킹 속의 작은 interaction: 먼저 닿는 마네킹을 누름", find()?.let { it.entity == 3 && near(it.distance, 1.7) } == true)
    scene { put(3, INTERACTION); data(3, 8, 0.8f); data(3, 9, 0.5f); put(7, INTERACTION, y = 65.5); data(7, 8, 0.8f); data(7, 9, 0.5f) }
    for (by in 64..65) w.setBlock(8, by, 7, if (by == 64) stone else 0)
    w.setBlock(8, 64, 8, stone)
    c.check("아래 것이 가려도 겹쳐 세운 위의 것이 보이면 그것을 누름", aim(3)?.entity == 7)
    for (bz in 7..8) w.setBlock(8, 64, bz, 0)

    // 6. 팔
    fun swings(type: Int, fill: Npcs.() -> Unit = {}) = run { scene { put(1, type, mannequin = type == PLAYER); fill() }; find()?.swing }
    c.check("팔: 주민·떠돌이 상인은 휘두름", swings(VILLAGER) == true && swings(TRADER) == true)
    c.check("팔: 사람 모양·여우·반응 없는 interaction 은 안 휘두름",
        swings(PLAYER) == false && swings(FOX) { data(1, 2, "여우"); data(1, 3, true) } == false && swings(INTERACTION) == false)

    // 7. 바라보는 쪽 먼저
    scene { put(1, VILLAGER, z = 9.6); put(2, VILLAGER, z = 5.9) }
    c.check("뒤의 가까운 것보다 앞의 먼 것", find()?.entity == 2)
    c.check("돌아서면 바뀜", find(yaw = 0f)?.entity == 1)
    scene { put(1, VILLAGER, z = 9.9); put(2, VILLAGER, z = 10.9) }
    c.check("둘 다 뒤면 가까운 것", find()?.entity == 1)
    scene { put(1, VILLAGER, z = 6.9, x = 7.6); put(2, VILLAGER, z = 6.3, x = 9.4) }
    c.check("둘 다 앞이면 가까운 것", find()?.entity == 1)
    scene {
        put(99, VILLAGER, z = 7.7)
        for (i in 0 until 121) (5.5 + (i % 11) * 0.6 to 5.5 + (i / 11) * 0.6).let { (x, z) -> if (kotlin.math.hypot(x - 8.5, z - 8.5) in 1.4..3.2) put(i + 1, VILLAGER, x = x, z = z) }
    }
    c.check("수십 명에 둘러싸여도 코앞의 것 (손이 닿는 ${w.npcs.near(8.5, 64.0, 8.5).size}명)", find()?.entity == 99 && w.npcs.near(8.5, 64.0, 8.5).size > 50)
    scene { put(1, VILLAGER, x = 7.5, z = 6.5); put(2, VILLAGER, x = 9.5, z = 6.5) }
    c.check("거리가 같으면 덜 도는 쪽", find(yaw = 160f)?.entity == 1 && find(yaw = -160f)?.entity == 2)
    // 앞쪽의 끝: 정면에서 좌우 60도
    fun sideways(deg: Double) = run {
        val a = Math.toRadians(deg)
        scene { put(1, VILLAGER, x = 8.5 + 2.5 * sin(a), z = 8.5 - 2.5 * cos(a)); put(2, VILLAGER, z = 10.3) }
        find()?.entity
    }
    c.check("59도까지는 앞(뒤의 가까운 것보다 먼저), 61도부터는 아님", sideways(59.0) == 1 && sideways(61.0) == 2 && sideways(-59.0) == 1 && sideways(-61.0) == 2)

    // 8. 보낸 고개 그대로 닿는지 (누르기 바로 전의 확인)
    scene { put(1, VILLAGER) }
    val a = find()!!
    c.check("겨눈 고개 그대로 닿음", along(1, a.yaw, a.pitch)?.let { it.entity == 1 && near(it.distance, a.distance) } == true)
    w.npcs.move(1, 0.2, 0.0, 0.0)
    c.check("옆으로 0.2칸 가도 닿음 (누르는 점은 그만큼 옆)", along(1, a.yaw, a.pitch)?.let { near(it.dx, -0.2) } == true)
    w.npcs.move(1, 0.4, 0.0, 0.0)
    c.check("0.6칸이면 빗나감", along(1, a.yaw, a.pitch) == null && find() != null)
    scene { put(1, VILLAGER) }
    person(50, 8.5, 7.6)
    c.check("그사이 사람이 끼어들면 안 됨", along(1, a.yaw, a.pitch) == null)
    scene { put(1, VILLAGER, x = 12.5); put(2, VILLAGER) }
    c.check("그 고개에 다른 NPC 가 있으면 안 됨", along(1, a.yaw, a.pitch) == null)
    w.npcs.clear()
    c.check("사라졌으면 안 됨", along(1, a.yaw, a.pitch) == null)

    // 9. 문과 함께 고르기
    val ds = doorStates()
    fun door(z: Int) { w.setBlock(8, 64, z, ds.getValue("oak_lower_closed")); w.setBlock(8, 65, z, ds.getValue("oak_upper_closed")) }
    fun first(yaw: Float): String {
        val d = DoorTargeting.find(w, 8.5, eye, 8.5, DoorTargeting.SURVIVAL_REACH, yaw)
        val n = find(yaw)
        return if (n != null && (d == null || aimBefore(n, d, yaw))) "npc" else if (d != null) "door" else "-"
    }
    scene { put(1, VILLAGER, z = 10.0) }
    door(5)
    c.check("앞의 문 > 뒤의 가까운 NPC, 돌아서면 NPC", first(180f) == "door" && first(0f) == "npc")
    scene { put(1, VILLAGER, z = 6.9) }
    c.check("둘 다 앞이면 가까운 NPC", first(180f) == "npc")
    scene { }
    c.check("NPC 가 없으면 문", first(180f) == "door")
    w.setBlock(8, 64, 5, 0); w.setBlock(8, 65, 5, 0)

    // 10. 걸리는 시간
    scene { for (i in 1..500) put(i, VILLAGER, x = 6.5 + (i % 25) * 0.16, z = 6.5 + (i / 25) * 0.2) }
    for (i in 1..200) person(1000 + i, 6.5 + (i % 20) * 0.2, 6.5 + (i / 20) * 0.4)
    repeat(20) { find() }
    val t = System.nanoTime()
    repeat(20) { find() }
    val ms = (System.nanoTime() - t) / 20 / 1e6
    c.check("NPC 500개·사람 200명에 파묻혀도 한 번 고르는 데 20ms 안 (%.1fms)".format(ms), ms < 20)
    // 악의적인 서버: 한 자리에 종류마다 500개씩 겹치고, 안 보이는 사람이 내 눈을 덮어 어디를 겨눠도 막힘. 이름도 없어 먼 글자를 모두 훑는다
    scene {
        for (i in 1..500) { put(i, PLAYER, uuid = CITIZENS); put(500 + i, INTERACTION); put(1000 + i, VILLAGER); put(1500 + i, FOX) }
        for (i in 2001..2500) { put(i, TEXT, x = 40.0); data(i, 23, "먼 글자"); put(500 + i, STAND, x = 40.0); data(500 + i, 2, "먼 글자"); data(500 + i, 3, true) }
    }
    person(5000, 8.5, 8.5)
    find()
    val worst = millis { find() }
    c.check("한 자리에 2,000개를 겹치고 내 눈을 가려도 한 번 고르는 데 50ms 안 (%.0fms)".format(worst), worst < 50 && find() == null)
    w.players.clear()
    c.check("가린 사람이 비키면 누를 수 있음", find() != null)
}

/** 찾아보기용 기록(`-Djamsuham.npcDump=<폴더>`): 둘레에 있는 것을 종류대로 적되, 진짜 사람의 닉네임은 남기지 않는다 */
private fun npcRecords(c: Checks) {
    c.check("기록: 켜지 않으면 없음", Npcs().dump == null)
    val dir = File(TMP, "npcdump-${System.nanoTime()}")
    System.setProperty("jamsuham.npcDump", dir.path)
    val n = try { Npcs() } finally { System.clearProperty("jamsuham.npcDump") }
    val dump = n.dump ?: return c.check("기록: 켜짐", false)
    val people = ArrayList<World.Entity>()
    fun person(id: Int, x: Double, z: Double) { n.put(id, PLAYER, x = x, z = z, info = info(HUMAN, "Steve", "§6[길드] Steve")); people += World.Entity(id, HUMAN, x, 64.0, z) }
    fun files() = dir.listFiles().orEmpty().sortedBy { it.name }
    fun write(at: Long) = dump.write(at, 8.5, 64.0, 8.5, people)

    person(1, 9.5, 8.5)
    n.put(2, TEXT, x = 9.5, y = 66.0, z = 8.5); n.data(2, 23, "Steve 길드장")     // 사람 머리 위에 따로 뜬 글자
    n.put(3, TEXT, x = 0.0, y = 64.0, z = 0.0); n.data(3, 23, "Steve 얹힌 글자"); n.ride(1, intArrayOf(3))
    n.put(4, PLAYER, x = 6.5, uuid = CITIZENS, info = info(CITIZENS, "잡화점"))
    n.put(5, 143, x = 8.5, z = 11.5); n.data(5, 2, "수문장\n둘째 줄"); n.data(5, 3, true); n.data(5, 0, 32) // 좀비: NPC 로는 안 보는 것
    n.put(6, VILLAGER, x = 18.5); n.data(6, 2, "먼 주민")
    write(1_000)
    val text = files().singleOrNull()?.readText() ?: ""
    c.check("기록에 닉네임이 없음 — 이름도, 머리 위의 글자도, 얹힌 글자도 ($text)", "Steve" !in text && "길드" !in text && HUMAN.toString() !in text && text.lines().count { "(사람)" in it } == 1)
    c.check("기록: NPC 로 보지 않는 것도 번호·엔티티 정보까지 한 줄에", text.lines().any { "(143)" in it && "#5" in it && "0=32" in it && "2=수문장 둘째 줄" in it && "3=true" in it && "+3.0" in it })
    c.check("기록: 표시가 있는 사람 모양은 UUID 버전과 이름", text.lines().any { "player(147)" in it && "v2" in it && "잡화점" in it })
    c.check("기록: 6칸 밖은 안 적음", "먼 주민" !in text)
    write(7_000)
    person(7, 9.5, 9.5); people[0].x = 9.0
    write(13_000)
    c.check("기록: 같으면 다시 안 적음 (사람이 오가는 것은 상관없음)", files().size == 1)
    n.data(5, 2, "새 이름")
    write(14_000)
    c.check("기록: 5초에 한 번까지", files().size == 1)
    write(18_000)
    c.check("기록: 달라지면 새로 적음", files().size == 2 && "새 이름" in files()[1].readText())
    n.remove(5); n.clear()
    write(24_000)
    c.check("기록: 사라진 것·월드가 바뀐 것은 잊음", files().size == 2)
    dir.deleteRecursively()
}

/**
 * 실제 바닐라 서버의 NPC (`harness vanilla` 의 한 부분): 마네킹·interaction·주민·이름표가 늘 보이는 여우만 보이는지,
 * 누르면 서버가 받아들이는지, 시험 서버로는 확인할 수 없는 번호(거래 창·속성·칸)가 맞는지. 명령은 op 인 Tester 가 친다.
 */
fun vanillaNpcs(c: Checks, s: AfkSession, conn: McConnection, got: List<String>) {
    fun near() = conn.world.npcs.near(conn.currentX, conn.currentY, conn.currentZ)
    fun named(name: String) = near().firstOrNull { it.name == name }
    fun names() = near().map { it.name }.sorted()
    fun run(vararg cmds: String) = cmds.forEach { s.sendChat("/$it"); Thread.sleep(100) }
    fun press(name: String): NpcUse? {
        val r = java.util.concurrent.CompletableFuture<NpcUse>()
        s.useNpc(named(name)?.id ?: return null) { r.complete(it) }
        return try { r.get(3, java.util.concurrent.TimeUnit.SECONDS) } catch (_: Exception) { null }.also { Thread.sleep(300) }
    }
    fun count(text: String) = got.count { text in it }

    run("kill @e[type=!player]", "tp Tester 30.5 ~ 30.5 180 0")
    c.check("NPC: 빈 자리로", waitFor(5_000) { abs(conn.currentX - 30.5) < 0.01 && abs(conn.currentZ - 30.5) < 0.01 && conn.canWalk && near().isEmpty() })
    run(
        "summon mannequin 30.5 ~ 28.5 {CustomName:\"마네킹 상인\",CustomNameVisible:1b}",
        "summon interaction 32.5 ~ 30.5 {width:1f,height:2f,response:1b}",
        "summon villager 30.5 ~ 32.5 {NoAI:1b,VillagerData:{profession:farmer,level:1,type:plains},Passengers:[{id:text_display,text:\"대장장이\"}]}",
        "data merge entity @e[type=villager,limit=1] {Offers:{Recipes:[{buy:{id:dirt,count:1},sell:{id:stone,count:1},maxUses:99}]}}",
        "summon fox 28.5 ~ 30.5 {NoAI:1b,CustomName:\"여우 상인\",CustomNameVisible:1b}",
        "summon copper_golem 28.5 ~ 28.5 {NoAI:1b}",
        "summon zombie 32.5 ~ 32.5 {NoAI:1b,CustomName:\"좀비\",CustomNameVisible:1b}",
    )
    val want = listOf("NPC", "대장장이", "마네킹 상인", "여우 상인")
    waitFor(6_000) { names() == want }
    c.check("NPC: 마네킹·interaction·주민(얹힌 글자가 이름)·이름표가 늘 보이는 여우만 (${names()})", names() == want)

    run("attribute @e[type=mannequin,limit=1] scale base set 1.5")
    c.check("NPC: 크기 속성", waitFor(3_000) { named("마네킹 상인")?.parts?.single()?.let { abs(it.maxY - it.minY - 2.7) < 0.01 && abs(it.maxX - it.minX - 0.9) < 0.01 } == true })
    run("attribute Tester entity_interaction_range base set 1")
    c.check("NPC: 서버가 리치를 1칸으로 줄이면 고르지 않음", waitFor(3_000) { conn.npcTarget() == null })
    run("attribute Tester entity_interaction_range base set 3")
    c.check("NPC: 리치를 되돌리면 바라보는 쪽(북쪽)의 마네킹", waitFor(3_000) { conn.npcTarget()?.npc?.name == "마네킹 상인" })

    // 마지막으로 누른 사람이 말하게 한다
    val who = "execute as @e[type=interaction] on target run say 눌렀음"
    run(who)
    c.check("NPC: interaction 을 누름", press("NPC") == NpcUse.SENT && count("눌렀음") == 0)
    run(who)
    c.check("NPC: 서버가 interaction 을 누른 사람으로 나를 적음", waitFor(3_000) { got.any { "눌렀음" in it && "Tester" in it } })

    val closed = "거래 창은 아직"
    c.check("NPC: 주민을 누르면 거래 창은 닫고 알림", press("대장장이") == NpcUse.SENT && waitFor(3_000) { count(closed) == 1 })
    // 닫았다는 말이 서버에 안 갔으면 주민은 아직 거래 중이라 다음 누르기에 창을 안 연다
    c.check("NPC: 서버도 닫힌 것으로 알아 다시 누르면 또 엶", press("대장장이") == NpcUse.SENT && waitFor(3_000) { count(closed) == 2 })

    run("item replace entity Tester weapon.mainhand with name_tag[custom_name=\"새 이름\"]")
    c.check("NPC: 이름표를 들고 마네킹을 누르면 그 이름으로 바뀜", press("마네킹 상인") == NpcUse.SENT && waitFor(3_000) { named("새 이름") != null && named("마네킹 상인") == null })
    run("kill @e[type=!player]")
    c.check("NPC: 모두 사라짐", waitFor(5_000) { near().isEmpty() })
}

/** 받은 줄 가운데 누르기와 상관있는 것의 차례 */
private fun kinds(got: List<String>): List<String> = got.mapNotNull { Regex("\\b(LOOK|AT|USE|HIT|SWING|HELD|CLOSE|PLACE|ITEM)\\b").find(it)?.value }

private class Pressed(val done: List<NpcUse>, val got: List<String>) {
    fun says(want: NpcUse, vararg order: String) = done == listOf(want) && kinds(got) == order.toList()
    fun has(text: String) = got.any { text in it }
    override fun toString() = "$done ${got.filter { kinds(listOf(it)).isNotEmpty() }}"
}

/** 시험 서버 장면 `npc`(1.21.4)에 붙은 접속 하나. 처음 자리 (8.5, 64, 8.5), 북쪽(yaw 180)을 봄. 서버는 받은 것을 채팅으로 돌려준다 */
private class NpcScene(private val c: Checks, port: String) {
    val menus = CopyOnWriteArrayList<Menu?>()
    val l = object : Lines() { override fun onMenu(menu: Menu?) { menus += menu } }
    val s = moveSession(port, l)
    val conn: McConnection

    init {
        s.start()
        check("접속", waitFor(20_000) { l.has("READY") && s.liveConnection?.canWalk == true })
        conn = s.liveConnection ?: error("접속하지 못함")
        Thread.sleep(300)
    }

    fun check(what: String, pass: Boolean) = synchronized(c) { c.check(what, pass) }

    fun since(mark: Int) = l.got.toList().drop(mark)
    /** 명령마다 답을 기다린다 (그 명령이 보낸 것은 답보다 먼저 온다) */
    fun run(vararg cmds: String) = cmds.forEach { cmd ->
        val m = l.got.size
        s.sendChat(cmd)
        if (!waitFor(5_000) { since(m).any { cmd.substringBefore(' ').uppercase() in it } }) check("시험 서버가 답함: $cmd", false)
    }
    /** 모두 치우고 처음 자리로 */
    fun fresh(vararg cmds: String) { run("clear", "tp 8.5 64 8.5", *cmds); Thread.sleep(250) }
    fun all(): List<Npc> = conn.world.npcs.near(8.5, 64.0, 8.5)
    fun seen(id: Int): Npc? = all().firstOrNull { it.id == id }
    fun person(id: Int) = conn.world.players.containsKey(id)
    fun at(id: Int, x: Double, y: Double, z: Double) = waitFor(2_000) { seen(id)?.let { abs(it.x - x) < 0.002 && abs(it.y - y) < 0.002 && abs(it.z - z) < 0.002 } == true }

    /** 누르고 결과와 그동안 서버가 받은 것 */
    fun press(id: Int, wait: Long = 300): Pressed {
        val m = l.got.size
        val done = CopyOnWriteArrayList<NpcUse>()
        s.useNpc(id) { done += it }
        waitFor(3_000) { done.isNotEmpty() }
        Thread.sleep(wait)
        return Pressed(done.toList(), since(m))
    }

    /** 서버가 센 이동 패킷: 모두 몇 개, 어느 1초에든 가장 많았던 수 */
    fun stat(): Pair<Int, Int> {
        val m = l.got.size
        run("stat")
        val line = since(m).firstOrNull { "STAT" in it } ?: ""
        fun of(key: String, none: Int) = line.substringAfter("$key=", "").substringBefore(' ').toIntOrNull() ?: none
        return of("n", 0) to of("max", 99)
    }
}

/**
 * NPC 우클릭(`harness npc <포트>`, 시험 서버 장면 `npc` 1.21.4). 누른 것이 서버가 아는 눈과 고개에서 곧게 본 바로 그 엔티티인지도
 * 서버가 본다("ok" — 핵 방지 플러그인이 보는 것). 서로 상관없는 묶음을 저마다 제 접속으로 한꺼번에 돌린다 (장면은 접속마다 따로다).
 */
fun npcTest(port: String): Boolean {
    val c = Checks("npc")
    val parts: List<NpcScene.() -> Unit> = listOf({ seeing() }, { pressing() }, { refusing() }, { doorsToo() }, { moving() }, { midway() }, { busy() }, { racing() }, { walking() }, { trading() }, { crowded() }, { leaving() })
    parts.map { part ->
        thread { try { NpcScene(c, port).run { part(); s.stop() } } catch (t: Throwable) { synchronized(c) { c.check("멈춤: $t", false) } } }
    }.forEach { it.join() }
    Thread.sleep(300)
    return c.done()
}

/** 누구를 NPC 로 보는지: 접속자 목록의 사람은 아니고, 이름은 목록·이름표·가까운 글자에서. 움직이면 따라간다 */
private fun NpcScene.seeing() {
    fresh("put person 150 6.5 64 4.5 Steve_1", "put citizen 101 8.5 64 6.5 상점주인", "put fancy 102 10.5 64 6.5 여행 안내인", "put villager 103 6.5 64 6.5 대장장이",
        "put zombie 160 12.5 64 12.5 좀비", "put interaction 104 4.5 64 6.5", "put text_display 105 4.5 65.6 6.5", "meta 105 [[23,\"component\",\"우편함\"]]")
    Thread.sleep(300)
    check("접속자 목록의 사람은 사람", person(150) && seen(150) == null)
    check("목록에 없는 사람 모양은 NPC, 이름까지 (${seen(101)?.name}, ${seen(102)?.name})", seen(101)?.name == "상점주인" && seen(102)?.name == "여행 안내인" && !person(101) && !person(102))
    check("주민의 이름표 (${seen(103)?.name})", seen(103)?.name == "대장장이" && at(103, 6.5, 64.0, 6.5))
    check("누르는 자리는 위에 뜬 글자가 이름 (${seen(104)?.name})", seen(104)?.name == "우편함")
    check("모두 넷 — 좀비·사람은 없음 (${all().map { it.id }})", all().map { it.id }.sorted() == listOf(101, 102, 103, 104))

    run("sync 103 6.5 65 7.5"); check("위치 맞추기", at(103, 6.5, 65.0, 7.5))
    run("jump 103 6.5 64 7.5"); check("텔레포트", at(103, 6.5, 64.0, 7.5))
    run("hop 103 0.5 0 -1"); check("상대 텔레포트", at(103, 7.0, 64.0, 6.5))
    run("walk 103 0.1 0.05 5"); check("걸음", at(103, 7.5, 64.0, 6.75))
    run("jump 150 9.5 64 4.5"); check("사람도", waitFor(2_000) { conn.world.players[150]?.x == 9.5 })
    run("scale 103 0.5"); check("크기", waitFor(2_000) { seen(103)?.parts?.single()?.let { abs(it.maxY - it.minY - 0.975) < 1e-6 } == true })
    run("meta 104 [[8,\"float\",2],[9,\"float\",3]]"); check("누르는 자리의 너비·높이", waitFor(2_000) { seen(104)?.parts?.first()?.let { abs(it.maxX - it.minX - 2) < 1e-6 && abs(it.maxY - it.minY - 3) < 1e-6 } == true })
    run("put interaction 107 2.5 64 2.5", "put text_display 108 14.5 64 14.5", "meta 108 [[23,\"component\",\"얹힌 글자\"]]", "ride 107 108")
    check("얹힌 글자가 이름 (${seen(107)?.name})", waitFor(2_000) { seen(107)?.name == "얹힌 글자" })
    // 이름표 플러그인: 사람과 나에게 얹은 글자가 그 옆에 선 이름 없는 NPC 의 이름이 되면 안 된다
    run("put interaction 109 12.5 64 2.5", "put person 151 12.9 64 2.5 Steve_2", "put text_display 110 12.9 66 2.5", "meta 110 [[23,\"component\",\"Steve_2\"]]")
    check("얹히기 전에는 떠 있는 글자 (${seen(109)?.name})", waitFor(2_000) { seen(109)?.name == "Steve_2" })
    run("ride 151 110")
    check("사람에게 얹힌 이름표는 옆 NPC 의 이름이 아님", waitFor(2_000) { seen(109)?.name == "NPC" })
    run("ride 151")
    check("내리면 다시 떠 있는 글자", waitFor(2_000) { seen(109)?.name == "Steve_2" })
    run("ride me 110")
    check("나에게 얹힌 이름표도 아님", waitFor(2_000) { seen(109)?.name == "NPC" })
    run("gone 101", "gone 150"); check("사라짐", waitFor(2_000) { seen(101) == null && !person(150) })
}

/** 누르기: 고개를 돌리고 다음 틱에 우클릭 한 벌. 사람 모양은 팔을 안 휘두르고 주민은 휘두른다 (실제 게임) */
private fun NpcScene.pressing() {
    fresh("put villager 101 9.5 64 6.5 상점")
    check("누를 것 = 앞의 NPC (${conn.npcTarget()?.npc?.name})", conn.npcTarget()?.let { it.npc.id == 101 && it.npc.name == "상점" && it.entity == 101 } == true)
    val a = press(101)
    check("누르기: 고개 → 우클릭 한 벌 → 팔 ($a)", a.says(NpcUse.SENT, "LOOK", "AT", "USE", "SWING"))
    check("눈에서 고개 방향으로 곧게 본 그 자리를, 주 손으로, 고개를 보낸 바로 다음 틱에", a.has(" 0 false n=0 ok") && a.has("USE 101 0 false"))
    check("고개는 가까운 쪽으로 (180 → 206.6, 한 바퀴 돌아 -153.4 가 아님)", a.has("LOOK 206.6 0.0"))
    val again = press(101)
    check("다시 누르기: 이미 보고 있으면 고개는 그대로 ($again)", again.says(NpcUse.SENT, "AT", "USE", "SWING") && again.has(" ok"))
    fresh("put villager 101 8.5 64 6.5 상점")
    val ahead = press(101)
    check("정면에 있으면 (180 = -180) 고개는 그대로 ($ahead)", ahead.says(NpcUse.SENT, "AT", "USE", "SWING") && ahead.has(" ok"))
    fresh("put citizen 101 9.5 64 6.5 상점주인")
    val person = press(101)
    check("사람 모양은 팔을 안 휘두름 ($person)", person.says(NpcUse.SENT, "LOOK", "AT", "USE") && person.has(" ok"))
    fresh("put interaction 101 7.5 64 6.5", "put text_display 102 7.5 65.5 6.5", "meta 102 [[23,\"component\",\"상자\"]]", "meta 101 [[10,\"boolean\",true]]")
    val spot = press(101)
    check("반응하는 누르는 자리는 팔도 ($spot)", spot.says(NpcUse.SENT, "LOOK", "AT", "USE", "SWING") && spot.has(" ok"))
    // 웅크린 채: 눈이 낮아진 만큼 겨누고, 웅크렸다고 보낸다
    fresh("put citizen 101 9.5 64 6.5 상점주인")
    s.setSneak(true)
    Thread.sleep(300)
    val low = press(101)
    check("웅크린 채 누르기 ($low)", low.says(NpcUse.SENT, "LOOK", "AT", "USE") && low.has(" 0 true n=0 ok") && low.has("USE 101 0 true"))
}

/** 못 누르는 것: 없는 번호·진짜 사람·3칸 밖·벽 너머 → 아무것도 안 보냄 */
private fun NpcScene.refusing() {
    fresh("put person 150 8.5 64 6.5 Steve_1", "put villager 102 8.5 64 11.9 먼 상점")
    for ((what, id) in listOf("없는 번호" to 999, "진짜 사람" to 150, "3칸 밖" to 102)) press(id).let { check("$what → 누르지 않음 ($it)", it.says(NpcUse.NO_NPC)) }
    check("누를 것도 없음", conn.npcTarget() == null)
    fresh("put villager 101 8.5 64 5.9 상점")
    check("2.3칸은 닿음", conn.npcTarget()?.npc?.id == 101)
    run("reach 2")
    check("서버가 리치를 줄이면 그만큼만", waitFor(2_000) { conn.npcTarget() == null } && press(101).says(NpcUse.NO_NPC))
    run("reach 64", "jump 101 8.5 64 4.9")
    check("늘려도 3칸까지", conn.npcTarget() == null && press(101).says(NpcUse.NO_NPC))
    run("jump 101 8.5 64 5.9")
    check("돌려놓으면 다시 닿음", waitFor(2_000) { conn.npcTarget() != null })
    run("reach 2", "relogin", "put villager 101 8.5 64 5.9 상점")
    check("줄인 리치는 다시 로그인하면(프록시가 옮긴 새 서버) 3칸으로", waitFor(3_000) { conn.npcTarget() != null })
    fresh("put villager 101 8.5 64 5.9 상점")
    run("block " + (6..10).flatMap { x -> (64..66).map { y -> "$x $y 7 1" } }.joinToString(";"))
    check("벽 너머 → 누르지 않음", waitFor(2_000) { conn.npcTarget() == null } && press(101).says(NpcUse.NO_NPC))
}

/** 문과 번갈아: 바라보는 쪽의 것, 둘을 한꺼번에 누르지 않음 */
private fun NpcScene.doorsToo() {
    val ds = doorStates()
    fresh("put villager 101 8.5 64 10.5 상점", "block 8 64 5 ${ds.getValue("oak_lower_closed")};8 65 5 ${ds.getValue("oak_upper_closed")}")
    check("앞에 문, 뒤에 NPC → 문", waitFor(2_000) { conn.doorTarget() != null } && conn.npcTarget() == null)
    run("tp 8.5 64 8.5 0")
    check("돌아서면 NPC", waitFor(2_000) { conn.npcTarget()?.npc?.id == 101 })
    val behind = press(101)
    check("누르면 그 NPC 를 ($behind)", behind.says(NpcUse.SENT, "AT", "USE", "SWING") && behind.has(" ok"))
    val m1 = l.got.size
    val first = CopyOnWriteArrayList<NpcUse>()
    s.useNpc(101) { first += it }
    val doorMid = s.useDoor().result
    waitFor(3_000) { first.isNotEmpty() }
    check("NPC 를 누르는 중이면 문은 기다림 ($first, $doorMid)", first.toList() == listOf(NpcUse.SENT) && doorMid == DoorUse.BUSY)
    Thread.sleep(300)
    check("문에는 아무것도 안 감 (${kinds(since(m1))})", "PLACE" !in kinds(since(m1)))
    val m2 = l.got.size
    val doorFirst = s.useDoor().result
    val second = CopyOnWriteArrayList<NpcUse>()
    s.useNpc(101) { second += it }
    check("문을 누르는 중이면 NPC 는 기다림 ($doorFirst, $second)", doorFirst == DoorUse.SENT && second.toList() == listOf(NpcUse.BUSY))
    Thread.sleep(500)
    check("문만 눌림 (${kinds(since(m2))})", kinds(since(m2)).let { "PLACE" in it && "USE" !in it })
}

/** 움직이는 NPC: 초당 4.3칸으로 옆으로 걸어도 그때 그 자리를 누른다 (못 맞히면 세 번 겨눈 뒤 MOVED — 빈 곳을 누르지 않는다) */
private fun NpcScene.moving() {
    val runs = (1..4).map { k ->
        fresh("put villager 101 5.5 64 ${if (k % 2 == 0) 6.0 else 6.9} 상점", "walk 101 0.2158 0 40")
        waitFor(3_000) { (seen(101)?.x ?: 0.0) > 7.4 }
        press(101).also { waitFor(3_000) { l.got.lastOrNull { "WALK" in it }?.contains("WALKED") == true } }
    }
    check("걸어가는 NPC ($runs)", runs.all { (it.done == listOf(NpcUse.SENT) && it.has(" ok")) || it.done == listOf(NpcUse.MOVED) && "AT" !in kinds(it.got) } && runs.count { it.done == listOf(NpcUse.SENT) } >= 3)
    fresh("put villager 101 9 64 6.5 상점", "dodge 101")
    val dodged = press(101)
    check("고개를 돌릴 때마다 비키면 세 번까지만 ($dodged)", dodged.says(NpcUse.MOVED, "LOOK", "LOOK", "LOOK"))
    fresh("put villager 101 8.5 64 6.5 상점")
    check("그 뒤에도 누를 수 있음", press(101).done == listOf(NpcUse.SENT))
}

/** 누르는 사이(고개를 돌린 뒤, 누르기 전)에 일어나는 일: 누르지 않고 그만두고 한 번만 알린다 */
private fun NpcScene.midway(what: String, happens: String, want: NpcUse) {
    fresh("put villager 101 9.5 64 6.5 상점", "onlook $happens")
    val p = press(101, 500)
    check("누르는 사이 $what → $want, 우클릭은 안 감 ($p)", p.done == listOf(want) && kinds(p.got).let { "LOOK" in it && "AT" !in it && "USE" !in it })
}

private fun NpcScene.midway() {
    midway("사라짐", "gone 101", NpcUse.NO_NPC)
    midway("멀어짐", "jump 101 9.5 64 3.5", NpcUse.NO_NPC)
    midway("벽이 생김", "block " + (7..10).flatMap { x -> (64..66).map { y -> "$x $y 7 1" } }.joinToString(";"), NpcUse.NO_NPC)
    midway("메뉴가 열림", "menu", NpcUse.MENU_OPEN)
    s.closeMenu()
    midway("내가 옮겨짐", "tp 8.5 64 8.5", NpcUse.NO_NPC)
    midway("월드가 바뀜", "world b", NpcUse.NO_NPC)
    check("월드가 바뀌면 아무도 없음", all().isEmpty() && conn.npcTarget() == null)
    midway("다시 로그인", "relogin", NpcUse.NOT_READY)
    check("다시 로그인하면 아무도 없음", all().isEmpty())
}

/** 메뉴가 열려 있으면 안 누르고, 마구 눌러도 0.2초에 한 번 */
private fun NpcScene.busy() {
    fresh("put villager 101 8.5 64 6.5 상점", "menu")
    check("메뉴가 열려 있음", waitFor(2_000) { conn.hasOpenMenu } && press(101).says(NpcUse.MENU_OPEN))
    s.closeMenu()
    Thread.sleep(300)
    val m = l.got.size
    val many = CopyOnWriteArrayList<NpcUse>()
    var presses = 0
    val t = System.nanoTime()
    while (System.nanoTime() - t < 1_000_000_000L) { s.useNpc(101) { many += it }; presses++; Thread.sleep(10) }
    waitFor(3_000) { many.size == presses }
    Thread.sleep(300)
    val uses = kinds(since(m)).count { it == "USE" }
    check("1초 동안 $presses 번 눌러도 ${uses}번 — 나머지는 BUSY", many.size == presses && uses in 3..5 && many.count { it == NpcUse.SENT } == uses && many.count { it == NpcUse.BUSY } == presses - uses)
}

/** 여러 곳에서 마구 누르는 동안 다시 로그인이 이어져도 누를 때마다 답은 꼭 한 번 (한 번이라도 안 오면 화면의 버튼이 멈춘 채 남는다) */
private fun NpcScene.racing() {
    fresh("put villager 101 9.5 64 6.5 상점")
    val pressed = AtomicInteger()
    val answered = AtomicInteger()
    val over = AtomicBoolean()
    val hands = List(3) { thread { while (!over.get()) { pressed.incrementAndGet(); conn.useNpc(101) { answered.incrementAndGet() } } } }
    repeat(40) { s.sendChat("relogin"); s.sendChat("put villager 101 9.5 64 6.5 상점"); Thread.sleep(60) }
    over.set(true)
    hands.forEach { it.join() }
    val all = waitFor(3_000) { answered.get() == pressed.get() }
    check("다시 로그인 40번 동안 마구 눌러도 답은 꼭 한 번씩 (누름 $pressed, 답 $answered)", all)
    Thread.sleep(500)
    fresh("put villager 101 9.5 64 6.5 상점")
    check("그 뒤에도 누를 수 있음", press(101).done == listOf(NpcUse.SENT) && answered.get() == pressed.get())
}

private val THERE_AND_BACK = List(20) { TapeFrame(100, 0, 0) } + List(20) { TapeFrame(-100, 0, 0) }

/** 걷는 중에도 (입력 녹음 재생): 걸음은 그대로이고, 움직임 패킷이 더 나가지 않는다 */
private fun NpcScene.walking() {
    fun walk(tape: String, id: Int?): Pair<Double, Pressed?> {
        fresh("put villager 101 8.5 64 6.5 상점", "put villager 102 11 64 6.5 상점")
        conn.offerTape(tape, 0, THERE_AND_BACK, end = true)
        Thread.sleep(700)
        val p = id?.let { press(it) }
        waitFor(5_000) { conn.moveState?.run == null }
        Thread.sleep(600)
        return conn.currentX to p
    }
    val (plain, _) = walk("t1", null)
    val (x, pressed) = walk("t2", 102)
    check("걷는 중에 누름 ($pressed)", pressed?.done == listOf(NpcUse.SENT) && pressed.has(" ok"))
    val after = pressed?.got.orEmpty().dropWhile { "USE" !in it }.firstOrNull { "LOOK" in it }
    check("누른 틱의 이동 패킷까지는 NPC 를 보고, 그다음에 걷는 쪽 ($after)", after?.contains("LOOK 270.0 0.0 after=2") == true)
    check("걸음은 그대로 ($plain, $x)", abs(plain - x) < 1e-9)
    val (_, max) = stat()
    check("어느 1초에든 이동 패킷 21개 이하 ($max)", max <= 21)
}

/** 주민의 거래 창: 보여 드릴 수 없으니 바로 닫고 한 줄 알린다 */
private fun NpcScene.trading() {
    fresh("put villager 101 9.5 64 6.5 상점", "onuse trade")
    menus.clear()
    val trade = press(101, 600)
    check("거래 창은 바로 닫음 ($trade)", trade.says(NpcUse.SENT, "LOOK", "AT", "USE", "SWING", "CLOSE") && trade.has("CLOSE 9"))
    check("안내 한 줄, 메뉴로는 안 보임", trade.got.count { "거래 창은 아직 보여 드리지 못해 닫았습니다" in it } == 1 && menus.all { it == null } && !conn.hasOpenMenu && trade.got.none { "서버 메뉴" in it })
    check("바로 다시 누를 수 있음", press(101).done == listOf(NpcUse.SENT))
    run("menu")
    waitFor(2_000) { conn.hasOpenMenu }
    menus.clear()
    run("trade")
    check("다른 메뉴가 열려 있을 때 오면 그 메뉴도 닫힌 것으로", waitFor(2_000) { !conn.hasOpenMenu && menus.isNotEmpty() && menus.last() == null })
}

/** 주민 500명 옆에서 걸어도 초당 20틱 (그동안 화면이 누를 것과 목록을 계속 물음) */
private fun NpcScene.crowded() {
    fresh("crowd 500")
    check("모두 기억함", waitFor(5_000) { conn.world.npcs.near(8.5, 64.0, 8.5, 1000).size == 500 })
    run("tp 8.5 64 4.5")
    val broke = CopyOnWriteArrayList<Throwable>()
    val asking = thread(isDaemon = true) {
        try {
            while (true) { conn.npcTarget(); conn.world.npcs.near(conn.currentX, conn.currentY, conn.currentZ); Thread.sleep(50) }
        } catch (_: InterruptedException) {
        } catch (t: Throwable) {
            broke += t
        }
    }
    repeat(3) { k -> conn.offerTape("c$k", 0, THERE_AND_BACK, end = true); Thread.sleep(2_300) }
    asking.interrupt()
    val (n, max) = stat()
    check("500명 옆에서도 걸음이 그대로 (이동 패킷 $n, 1초에 $max)", n >= 117 && max <= 21)
    check("그동안 계속 물어도 오류 없음 $broke", broke.isEmpty())
    check("접속 유지", l.state == SessionState.ONLINE)
}

/** 누르는 사이 끊김: 내가 끊어도, 서버가 끊어도 한 번 알린다 */
private fun NpcScene.leaving() {
    fresh("put villager 101 9.5 64 6.5 상점", "onlook kick")
    val p = press(101, 500)
    check("누르는 사이 서버가 끊음 → NOT_READY, 우클릭은 안 감 ($p)", p.done == listOf(NpcUse.NOT_READY) && "AT" !in kinds(p.got))
    check("끊겨 있으면 안 누름", press(101, 0).done == listOf(NpcUse.NOT_READY))
    waitFor(20_000) { s.liveConnection !== conn && s.liveConnection?.canWalk == true }
    s.sendChat("put villager 101 9.5 64 6.5 상점")
    check("다시 들어가면 누를 수 있음", waitFor(3_000) { s.liveConnection?.npcTarget() != null })
    val last = CopyOnWriteArrayList<NpcUse>()
    s.useNpc(101) { last += it }
    s.stop()
    waitFor(3_000) { last.isNotEmpty() }
    Thread.sleep(500)
    check("누르는 사이 내가 끊음 ($last)", last.toList() == listOf(NpcUse.NOT_READY))
}

/**
 * 다른 버전의 서버(`harness npcvia <포트>`, 시험 서버 장면 `npc` 1.21.4 밖의 버전): 이름표가 보이는 주민이 이름과 자리대로 보이는지,
 * 우클릭이 ViaVersion 을 거쳐 한 번씩 가는지. 그 버전의 청크를 이 시험 서버가 못 만들어서 고르기 없이 `useEntityAt` 으로 바로 보낸다.
 */
fun npcViaTest(port: String): Boolean {
    val c = Checks("npcvia")
    val l = Lines()
    val s = moveSession(port, l)
    s.start()
    c.check("접속", waitFor(20_000) { l.has("READY") })
    val conn = s.liveConnection ?: return c.done()
    fun seen() = conn.world.npcs.near(10.5, 64.0, -3.5)
    waitFor(3_000) { seen().isNotEmpty() }
    c.check("주민의 이름과 자리 (${seen().map { "${it.id} ${it.name} ${it.x},${it.y},${it.z}" }})",
        seen().singleOrNull()?.let { it.id == 900 && it.name == "상점 주인" && it.x == 10.5 && it.y == 64.0 && it.z == -5.5 } == true)
    val m = l.got.size
    c.check("우클릭 보냄", conn.useEntityAt(900, 0.1f, 1.5f, 0.3f, swing = true))
    waitFor(3_000) { l.got.toList().drop(m).any { "SWING" in it } }
    Thread.sleep(300)
    val got = l.got.toList().drop(m).mapNotNull { Regex("\\b(AT|USE|RIGHT|HIT|SWING)\\b.*").find(it)?.value?.trim() }
    // 26.1 부터는 우클릭이 하나, 그 전에는 자리를 누른 것과 그냥 누른 것이 한 벌
    val want = if (got.any { it.startsWith("RIGHT") }) listOf("RIGHT 900 0.10 1.50 0.30 main_hand false") else listOf("AT 900 0.10 1.50 0.30", "USE 900")
    c.check("서버가 받은 것: 그 주민을 한 번 ($got)", got.dropLast(1) == want && got.lastOrNull()?.startsWith("SWING") == true)
    c.check("접속 유지", l.state == SessionState.ONLINE)
    s.stop(); Thread.sleep(500)
    return c.done()
}
