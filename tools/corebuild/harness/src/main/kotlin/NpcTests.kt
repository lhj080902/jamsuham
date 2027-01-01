import kr.jamsuham.core.PlayerInfo
import kr.jamsuham.core.text.ChatText
import kr.jamsuham.core.world.EntityKinds
import kr.jamsuham.core.world.Npc
import kr.jamsuham.core.world.Npcs
import java.util.UUID
import kotlin.math.abs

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

private fun info(uuid: UUID, name: String, shown: String? = null) = PlayerInfo(uuid, name, shown?.let { ChatText.fromLegacy(it) }, 0, 0, null, 0)

/** 내 자리 (8.5, 64, 8.5) 에서 보이는 NPC */
private fun Npcs.seen(): List<Npc> = near(8.5, 64.0, 8.5)

/** 두 칸 앞에 선 것 하나 */
private fun Npcs.put(id: Int, type: Int, x: Double = 8.5, y: Double = 64.0, z: Double = 6.5, uuid: UUID = HUMAN, mannequin: Boolean = false, info: PlayerInfo? = null) =
    add(id, uuid, type, x, y, z, mannequin, info)

/** NPC 기억하기·이름·겹친 것·한도(`harness npcs`) — 서버 없이 */
fun npcsTest(): Boolean {
    val c = Checks("npcs")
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
    c.check("여러 줄이면 글이 있는 첫 줄", nameOf { put(1, VILLAGER); data(1, 2, "\n  \n§e잠수  상점\n우클릭하세요") } == "잠수 상점")
    c.check("24자까지", nameOf { put(1, VILLAGER); data(1, 2, "가".repeat(40)) } == "가".repeat(24))
    c.check("잘린 이모지 반쪽이 안 남음", nameOf { put(1, VILLAGER); data(1, 2, "가".repeat(23) + "\uD83D\uDE00") } == "가".repeat(23))
    c.check("제어 문자·그림 글자를 뺌", nameOf { put(1, VILLAGER); data(1, 2, "\uE000상\u0007점\u200B") } == "상 점")
    c.check("interaction 의 이름표는 게임에 안 보이므로 쓰지 않음", nameOf { put(1, INTERACTION); data(1, 2, "shop_1"); data(1, 3, true) } == "NPC")
    c.check("목록 이름이 나중에 옴(FancyNpcs)", Npcs().run {
        put(1, PLAYER, info = info(HUMAN, "§a§b§c§d"))
        val before = seen().single().name
        named(info(HUMAN, "§a§b§c§d", "강화 상인"))
        before == "NPC" && seen().single().name == "강화 상인"
    })
    c.check("남의 목록 이름은 상관없음", nameOf { put(1, PLAYER, uuid = CITIZENS, info = info(CITIZENS, "Shop")); named(info(HUMAN, "Steve", "스티브")) } == "Shop")
    c.check("이름표를 지우면 다시 계정 이름", nameOf { put(1, PLAYER, uuid = CITIZENS, info = info(CITIZENS, "Shop")); data(1, 2, "잠깐"); data(1, 2, null) } == "Shop")

    // 4. 머리 위 글자
    c.check("바로 위의 글자(옆 0.6·위 3.4)", nameOf { put(1, VILLAGER); put(2, TEXT, x = 9.1, y = 67.4); data(2, 23, "도구 상점") } == "도구 상점")
    c.check("옆 0.8칸은 아님", nameOf { put(1, VILLAGER); put(2, TEXT, x = 9.3, y = 66.0); data(2, 23, "옆집") } == "NPC")
    c.check("위 3.6칸은 아님", nameOf { put(1, VILLAGER); put(2, TEXT, y = 67.6); data(2, 23, "간판") } == "NPC")
    c.check("발 아래(0.6칸)는 아님", nameOf { put(1, VILLAGER); put(2, TEXT, y = 63.4); data(2, 23, "바닥") } == "NPC")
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
    c.check("얹힌 글자는 자리가 멀어도(서버가 자리를 안 알려 줌)", nameOf {
        put(1, VILLAGER); put(2, TEXT, x = 40.0, y = 90.0, z = 40.0); data(2, 23, "얹힌 이름"); ride(1, intArrayOf(7, 2))
    } == "얹힌 이름")
    c.check("내려오면 제자리의 글자로", nameOf {
        put(1, VILLAGER); put(2, TEXT, x = 40.0, y = 90.0, z = 40.0); data(2, 23, "얹힌 이름"); ride(1, intArrayOf(2)); ride(1, intArrayOf())
    } == "NPC")
    c.check("글자가 사라지면 다시 NPC", nameOf { put(1, VILLAGER); put(2, TEXT, y = 66.0); data(2, 23, "잠수 상점"); remove(2) } == "NPC")
    fun stand(flags: Int, y: Double, shown: Boolean = true) = nameOf {
        put(1, VILLAGER); put(2, STAND, y = y); data(2, 2, "거치대 이름"); data(2, 3, shown); data(2, 15, flags)
    }
    c.check("갑옷 거치대 이름표: 보통 크기는 발에서 2.475칸 위", stand(0, 65.0) == "거치대 이름" && stand(0, 65.1) == "NPC")
    c.check("갑옷 거치대 이름표: 작은 것은 1.4875칸 위", stand(1, 66.0) == "거치대 이름" && stand(1, 66.1) == "NPC")
    c.check("갑옷 거치대 이름표: marker 는 0.5칸 위", stand(16, 67.0) == "거치대 이름" && stand(16, 67.1) == "NPC")
    c.check("이름표가 늘 보이지 않는 갑옷 거치대는 안 봄", stand(0, 64.0, shown = false) == "NPC")

    // 5. 겹친 것
    npcs { put(9, PLAYER, mannequin = true, info = info(HUMAN, "§a§b", "잠수 상점")); put(4, INTERACTION, x = 8.8) }.seen().let {
        c.check("마네킹 + interaction(0.3칸) = 점 하나", it.size == 1)
        c.check("번호는 작은 쪽, 이름은 있는 쪽", it.single().id == 4 && it.single().name == "잠수 상점" && it.single().parts.map { p -> p.id }.sorted() == listOf(4, 9))
    }
    c.check("0.6칸 떨어지면 둘", npcs { put(1, VILLAGER); put(2, VILLAGER, x = 9.1) }.seen().size == 2)
    c.check("위층(4칸 위)은 따로", npcs { put(1, VILLAGER); put(2, VILLAGER, y = 68.0) }.seen().size == 2)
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
    return c.done()
}
