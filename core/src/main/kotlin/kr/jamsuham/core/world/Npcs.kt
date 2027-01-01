package kr.jamsuham.core.world

import kr.jamsuham.core.PlayerInfo
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.hypot

/**
 * NPC 를 알아보는 데 쓰는 1.21.4 엔티티 종류. 자료는 tools/gen-entities.js 가 만든 resources 의 entities-1.21.4.txt
 * (줄마다 "번호 이름 너비 높이 역할"). 없는 종류(몬스터·말 같은 탈것·액자·보트…)는 오는 대로 버린다.
 */
object EntityKinds {
    enum class Role {
        /** 사람 모양 */
        PLAYER,
        /** 보이지 않는 누르는 상자 */
        INTERACTION,
        /** 주민·떠돌이 상인 */
        TRADER,
        /** 그 밖의 온순한 생물 */
        ANIMAL,
        /** 떠 있는 글자 */
        TEXT,
        /** 갑옷 거치대 (이름표를 떠 있는 글자로 쓰는 서버가 많다) */
        STAND,
    }

    class Kind(val id: Int, val name: String, val width: Double, val height: Double, val role: Role)

    private val table: Map<Int, Kind> by lazy {
        try {
            EntityKinds::class.java.getResourceAsStream("/jamsuham/entities-1.21.4.txt")!!.bufferedReader().useLines { lines ->
                lines.filter { it.isNotBlank() }.map { line ->
                    val p = line.trim().split(' ')
                    Kind(p[0].toInt(), p[1], p[2].toDouble(), p[3].toDouble(), Role.valueOf(p[4].uppercase()))
                }.associateBy { it.id }
            }
        } catch (t: Throwable) {
            emptyMap()
        }
    }

    fun of(type: Int): Kind? = table[type]
}

/** NPC 를 이루는 엔티티 하나의 몸. [x]·[y]·[z] = 발, [swing] = 누르면 실제 게임에서 팔을 휘두르는 것 */
class NpcBox(
    val id: Int, val x: Double, val y: Double, val z: Double,
    val minX: Double, val minY: Double, val minZ: Double, val maxX: Double, val maxY: Double, val maxZ: Double,
    val swing: Boolean,
)

/** 화면의 NPC 하나. 겹쳐 세운 엔티티([parts])를 하나로 본다: [id] 는 그 가운데 가장 작은 번호이고 [x]·[y]·[z] 는 그것의 발 */
class Npc(val id: Int, val name: String, val x: Double, val y: Double, val z: Double, val parts: List<NpcBox>)

/**
 * 서버가 보여 주는 엔티티 가운데 NPC 로 보이는 것과 그 머리 위 글자를 기억한다 (설계 docs/superpowers/specs/2027-01-01-npc-interaction-design.md 6.1).
 *
 * NPC 로 보는 것: 마네킹 · 확실한 표시가 있는 사람 모양(Citizens = UUID 버전 2, FancyNpcs = 계정 이름이 색 코드) · interaction ·
 * 주민과 떠돌이 상인 · 이름표가 늘 보이는 온순한 생물. **표시가 없는 사람 모양은 진짜 사람이다** ([add] 가 false).
 *
 * 쓰는 것은 연결의 이벤트 루프뿐이고, 지도·버튼·서버의 다른 스레드가 읽는다 (잠깐 덜 갱신된 값을 보는 정도는 괜찮다).
 */
class Npcs {
    private class Body(val id: Int, val kind: EntityKinds.Kind, val uuid: UUID, @Volatile var x: Double, @Volatile var y: Double, @Volatile var z: Double) {
        /** 이름표. 게임처럼 [tagShown] 이면 멀리서도 늘 보인다 */
        @Volatile var tag: String? = null
        @Volatile var tagShown = false
        /** 접속자 목록의 이름, 없으면 계정 이름 (사람 모양만) */
        @Volatile var listed: String? = null
        @Volatile var pose = 0
        @Volatile var baby = false
        @Volatile var scale = 1.0
        /** interaction 이 서버에서 받은 크기 (안 보내면 1×1) */
        @Volatile var width = 1.0
        @Volatile var height = 1.0
        @Volatile var answers = false

        val role get() = kind.role

        /** 지도와 버튼에 나올 것인지 */
        val shown get() = when (role) {
            EntityKinds.Role.ANIMAL -> tagShown && tag != null
            EntityKinds.Role.INTERACTION -> width > 0 && height > 0
            else -> true
        }

        fun box(): NpcBox {
            var w = kind.width
            var h = kind.height
            when (role) {
                EntityKinds.Role.INTERACTION -> { w = width; h = height }
                EntityKinds.Role.PLAYER -> when (pose) {
                    GLIDING, SWIMMING, SPINNING -> h = 0.6
                    CROUCHING -> h = 1.5
                }
                else -> if (baby) { w /= 2; h /= 2 }
            }
            if (role != EntityKinds.Role.INTERACTION) {
                w *= scale; h *= scale
                if (pose == SLEEPING) { w = 0.2; h = 0.2 }
            }
            return NpcBox(id, x, y, z, x - w / 2, y, z - w / 2, x + w / 2, y + h, z + w / 2, role == EntityKinds.Role.TRADER || answers)
        }
    }

    private class Text(val id: Int, val kind: EntityKinds.Kind, @Volatile var x: Double, @Volatile var y: Double, @Volatile var z: Double) {
        @Volatile var text: String? = null
        /** 글자가 보이는 높이 (발에서) */
        @Volatile var above = if (kind.role == EntityKinds.Role.STAND) kind.height + TAG_GAP else 0.0
        /** 갑옷 거치대는 이름표가 늘 보일 때만 글자로 본다 */
        @Volatile var shown = kind.role == EntityKinds.Role.TEXT
        /** 얹혀 있는 엔티티의 번호. 서버는 얹힌 것의 자리를 알려 주지 않는다 */
        @Volatile var rides: Int? = null
    }

    private val bodies = ConcurrentHashMap<Int, Body>()
    private val texts = ConcurrentHashMap<Int, Text>()

    /**
     * 나타난 엔티티를 기억한다. [mannequin] = 변환기가 사람 모양으로 바꾼 마네킹, [info] = 접속자 목록의 그 사람(사람 모양만).
     * NPC 나 글자로 봤으면 true — **사람 모양인데 false 면 진짜 사람이다.**
     */
    fun add(id: Int, uuid: UUID, type: Int, x: Double, y: Double, z: Double, mannequin: Boolean, info: PlayerInfo?): Boolean {
        remove(id)
        val kind = EntityKinds.of(type) ?: return false
        if (kind.role == EntityKinds.Role.TEXT || kind.role == EntityKinds.Role.STAND) {
            if (texts.values.count { it.kind.role == kind.role } < MAX) texts[id] = Text(id, kind, x, y, z)
            return true
        }
        if (kind.role == EntityKinds.Role.PLAYER && !mannequin && uuid.version() != 2 && info?.name?.contains('§') != true) return false
        // 종류마다 센다: 둘레에 닭이 수백 마리 있어도 NPC 가 밀려나지 않게
        if (bodies.values.count { it.role == kind.role } < MAX) {
            bodies[id] = Body(id, kind, uuid, x, y, z).also { if (info != null) it.listed = listedName(info) }
        }
        return true
    }

    fun remove(id: Int) {
        texts.remove(id)
        if (bodies.remove(id) != null) for (t in texts.values) if (t.rides == id) t.rides = null
    }

    fun clear() {
        bodies.clear()
        texts.clear()
    }

    /** 기억하는 엔티티인지 (아니면 정보·속성 패킷을 읽을 필요가 없다) */
    fun knows(id: Int): Boolean = bodies.containsKey(id) || texts.containsKey(id)

    /** 지금 자리 x, y, z. 모르는 번호면 null */
    fun at(id: Int): DoubleArray? =
        bodies[id]?.let { doubleArrayOf(it.x, it.y, it.z) } ?: texts[id]?.let { doubleArrayOf(it.x, it.y, it.z) }

    fun move(id: Int, dx: Double, dy: Double, dz: Double) {
        val p = at(id) ?: return
        place(id, p[0] + dx, p[1] + dy, p[2] + dz)
    }

    fun place(id: Int, x: Double, y: Double, z: Double) {
        if (!x.isFinite() || !y.isFinite() || !z.isFinite()) return
        bodies[id]?.let { it.x = x; it.y = y; it.z = z }
        texts[id]?.let { it.x = x; it.y = y; it.z = z }
    }

    /** 엔티티 정보(0x5D) 한 칸. [value] = 글은 String?, 참·거짓은 Boolean, 작은 정수는 Int, 소수는 Float. 칸의 뜻은 1.21.4 */
    fun data(id: Int, index: Int, value: Any?) {
        bodies[id]?.let { b ->
            when (index) {
                // interaction 의 이름표는 게임이 그리지 않는다 (플러그인이 자기 번호를 적어 두는 자리)
                2 -> if (b.role != EntityKinds.Role.INTERACTION) b.tag = clean(value as? String)
                3 -> b.tagShown = value == true
                6 -> b.pose = value as? Int ?: 0
                8 -> if (b.role == EntityKinds.Role.INTERACTION) size(value)?.let { b.width = it }
                9 -> if (b.role == EntityKinds.Role.INTERACTION) size(value)?.let { b.height = it }
                10 -> if (b.role == EntityKinds.Role.INTERACTION) b.answers = value == true
                16 -> if (b.role == EntityKinds.Role.TRADER || b.role == EntityKinds.Role.ANIMAL) b.baby = value == true
            }
        }
        texts[id]?.let { t ->
            if (t.kind.role == EntityKinds.Role.TEXT) when (index) {
                11 -> (value as? Float)?.takeIf { it.isFinite() }?.let { t.above = it.toDouble() }
                23 -> t.text = clean(value as? String)
            } else when (index) {
                2 -> t.text = clean(value as? String)
                3 -> t.shown = value == true
                15 -> {
                    val flags = value as? Int ?: 0
                    t.above = TAG_GAP + if (flags and 0x10 != 0) 0.0 else if (flags and 0x01 != 0) t.kind.height / 2 else t.kind.height
                }
            }
        }
    }

    private fun size(value: Any?): Double? = (value as? Float)?.takeIf { it.isFinite() && it >= 0 }?.toDouble()?.coerceAtMost(64.0)

    /** 크기 속성 */
    fun scale(id: Int, value: Double) {
        if (value.isFinite()) bodies[id]?.scale = value.coerceIn(0.0625, 16.0)
    }

    /** [vehicle] 에 얹힌 것 전부 (빠진 것은 내린 것) */
    fun ride(vehicle: Int, riders: IntArray) {
        for (t in texts.values) if (t.id in riders) t.rides = vehicle else if (t.rides == vehicle) t.rides = null
    }

    /** 접속자 목록의 이름이 바뀜 (목록에서 빠지는 것은 상관없다 — NPC 는 나타난 뒤 목록에서 빼는 것이 보통이다) */
    fun named(info: PlayerInfo) {
        for (b in bodies.values) if (b.role == EntityKinds.Role.PLAYER && b.uuid == info.uuid) b.listed = listedName(info)
    }

    private fun listedName(info: PlayerInfo): String? = clean(info.displayName?.plain) ?: clean(info.name)

    /** 발 높이에서 위아래 5칸 안의 NPC, 가까운 것부터 [limit] 개 (지도에 보일 것) */
    fun near(x: Double, y: Double, z: Double, limit: Int = 100): List<Npc> =
        groups { abs(it.y - y) <= LEVELS }
            .sortedBy { hypot(it[0].x - x, it[0].z - z) }
            .take(limit)
            .map { npc(it) }

    /** 보일 몸들을 번호 순서로 보며 [NEAR] 안에 겹친 것끼리 묶는다 */
    private fun groups(keep: (Body) -> Boolean): List<List<Body>> {
        val out = ArrayList<MutableList<Body>>()
        for (b in bodies.values.filter { it.shown && keep(it) }.sortedBy { it.id }) {
            val g = out.firstOrNull { abs(it[0].x - b.x) <= NEAR && abs(it[0].z - b.z) <= NEAR && abs(it[0].y - b.y) <= STACK && hypot(it[0].x - b.x, it[0].z - b.z) <= NEAR }
            if (g != null) g.add(b) else out.add(arrayListOf(b))
        }
        return out
    }

    private fun npc(group: List<Body>): Npc {
        val name = group.firstNotNullOfOrNull { it.tag } ?: group.firstNotNullOfOrNull { it.listed } ?: textOver(group) ?: NAMELESS
        return Npc(group[0].id, name, group[0].x, group[0].y, group[0].z, group.map { it.box() })
    }

    /** 얹혀 있거나 머리 위에 뜬 글자 가운데 맨 위의 것 */
    private fun textOver(group: List<Body>): String? {
        var best: String? = null
        var top = Double.NEGATIVE_INFINITY
        for (t in texts.values) {
            val text = t.text
            if (text == null || !t.shown) continue
            val ridden = group.firstOrNull { it.id == t.rides }
            val height = when {
                ridden != null -> ridden.y + ridden.kind.height + t.above
                group.any { hypot(it.x - t.x, it.z - t.z) <= ASIDE && t.y + t.above - it.y in BELOW..ABOVE } -> t.y + t.above
                else -> continue
            }
            if (height > top) { top = height; best = text }
        }
        return best
    }

    companion object {
        /** 종류마다 기억하는 수의 한도 */
        private const val MAX = 500
        /** 지도에 보이는 위아래 칸수 (다른 플레이어와 같음) */
        private const val LEVELS = 5.0
        /** 이 안에 겹친 것은 하나로 본다 (옆 / 위아래) */
        private const val NEAR = 0.5
        private const val STACK = 2.0
        /** 머리 위 글자로 보는 자리 (옆 / 발에서 아래로 / 위로) */
        private const val ASIDE = 0.7
        private const val BELOW = -0.5
        private const val ABOVE = 3.5
        /** 이름표는 키보다 이만큼 위에 뜬다 */
        private const val TAG_GAP = 0.5
        private const val NAME = 24
        private const val NAMELESS = "NPC"

        // 엔티티의 자세 번호
        private const val GLIDING = 1
        private const val SLEEPING = 2
        private const val SWIMMING = 3
        private const val SPINNING = 4
        private const val CROUCHING = 5

        private val CODES = Regex("§.")
        /** 제어 문자·폭이 없는 글자·리소스팩의 그림 글자·비어 보이는 한글 채움 문자 */
        private val UNSEEN = Regex("[\\p{Cc}\\p{Cf}\\p{Co}\\u3164\\u115F\\u1160\\uFFA0]")
        private val SPACES = Regex("\\s+")
        /** 이름표를 숨긴 NPC 에 변환기·Citizens·FancyNpcs 가 붙이는 이름 */
        private val MADE_UP = Regex("Mannequin|CIT-[0-9a-f]{12}|<empty>")

        /** 지도와 버튼에 쓸 한 줄 이름: 글이 있는 첫 줄만, 24자까지. 쓸 만한 것이 없으면 null */
        fun clean(text: String?): String? {
            val line = text?.lineSequence()
                ?.map { it.replace(CODES, "").replace(UNSEEN, " ").replace(SPACES, " ").trim() }
                ?.firstOrNull { it.isNotEmpty() } ?: return null
            if (MADE_UP.matches(line)) return null
            return line.take(NAME).let { if (it.last().isHighSurrogate()) it.dropLast(1) else it }.trim()
        }
    }
}
