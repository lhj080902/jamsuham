package kr.jamsuham.core.world

import kr.jamsuham.core.PlayerInfo
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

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
) {
    /** 그 점에서 상자까지 (안이면 0) */
    internal fun distance(px: Double, py: Double, pz: Double): Double {
        val dx = px.coerceIn(minX, maxX) - px
        val dy = py.coerceIn(minY, maxY) - py
        val dz = pz.coerceIn(minZ, maxZ) - pz
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    internal fun contains(px: Double, py: Double, pz: Double): Boolean =
        px >= minX && px < maxX && py >= minY && py < maxY && pz >= minZ && pz < maxZ

    /** 그 점에서 (dx, dy, dz) 쪽으로 곧게 가면 상자에 처음 닿는 거리 (안이면 0). 안 닿으면 -1 */
    internal fun hit(px: Double, py: Double, pz: Double, dx: Double, dy: Double, dz: Double): Double {
        var near = 0.0
        var far = Double.POSITIVE_INFINITY
        for (k in 0..2) {
            val o = when (k) { 0 -> px; 1 -> py; else -> pz }
            val d = when (k) { 0 -> dx; 1 -> dy; else -> dz }
            val lo = when (k) { 0 -> minX; 1 -> minY; else -> minZ }
            val hi = when (k) { 0 -> maxX; 1 -> maxY; else -> maxZ }
            if (abs(d) < 1e-12) {
                if (o < lo || o > hi) return -1.0
            } else {
                val a = (lo - o) / d
                val b = (hi - o) / d
                near = maxOf(near, minOf(a, b))
                far = minOf(far, maxOf(a, b))
                if (near > far) return -1.0
            }
        }
        return near
    }
}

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
    /** 찾아보기용 기록 (켜 두지 않으면 null) */
    val dump: NpcDump? = NpcDump.wanted()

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

        /** 화면에 쓸 이름표. interaction 은 늘 보이게 한 것만 — 아니면 플러그인이 자기 번호를 적어 두는 자리다 */
        val label get() = if (role == EntityKinds.Role.INTERACTION && !tagShown) null else tag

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
        /** 사람에게 얹힌 이름표 (이름표 플러그인). 사람을 따라다니므로 [x]·[y]·[z] 는 이미 떠난 자리일 수 있다 */
        @Volatile var worn = false
    }

    private val bodies = ConcurrentHashMap<Int, Body>()
    /** 접속자 목록의 이름이 바뀐 몸을 찾으려고 (이벤트 루프에서만) */
    private val byUuid = HashMap<UUID, Body>()
    private val texts = ConcurrentHashMap<Int, Text>()

    /**
     * 나타난 엔티티를 기억한다. [mannequin] = 변환기가 사람 모양으로 바꾼 마네킹, [info] = 접속자 목록의 그 사람(사람 모양만).
     * NPC 나 글자로 봤으면 true — **사람 모양인데 false 면 진짜 사람이다.**
     */
    fun add(id: Int, uuid: UUID, type: Int, x: Double, y: Double, z: Double, mannequin: Boolean, info: PlayerInfo?): Boolean {
        remove(id)
        val kind = EntityKinds.of(type)
        if (kind?.role == EntityKinds.Role.PLAYER && !mannequin && uuid.version() != 2 && info?.name?.contains('§') != true) {
            for (t in texts.values) if (t.rides == id) t.worn = true
            return false
        }
        dump?.add(id, listOfNotNull("${kind?.name ?: "?"}($type) v${uuid.version()}", if (mannequin) "마네킹" else null, info?.let { "목록=" + NpcDump.line("${it.name} ${it.displayName?.plain}") }).joinToString(" "), x, y, z)
        if (kind == null) return false
        if (kind.role == EntityKinds.Role.TEXT || kind.role == EntityKinds.Role.STAND) {
            if (texts.values.count { it.kind.role == kind.role } < MAX) texts[id] = Text(id, kind, x, y, z)
            return true
        }
        // 종류마다 센다: 둘레에 닭이 수백 마리 있어도 NPC 가 밀려나지 않게
        if (bodies.values.count { it.role == kind.role } < MAX) {
            val body = Body(id, kind, uuid, x, y, z)
            if (info != null) body.listed = listedName(info)
            byUuid[uuid] = body
            bodies[id] = body
        }
        return true
    }

    fun remove(id: Int) {
        dump?.remove(id)
        texts.remove(id)
        val body = bodies.remove(id) ?: return
        byUuid.remove(body.uuid, body)
        for (t in texts.values) if (t.rides == id) t.rides = null
    }

    fun clear() {
        dump?.clear()
        bodies.clear()
        byUuid.clear()
        texts.clear()
    }

    /** 기억하는 엔티티인지 (아니면 정보·속성 패킷을 읽을 필요가 없다) */
    fun knows(id: Int): Boolean = bodies.containsKey(id) || texts.containsKey(id) || dump?.at(id) != null

    /** 지금 자리 x, y, z. 모르는 번호면 null */
    fun at(id: Int): DoubleArray? =
        bodies[id]?.let { doubleArrayOf(it.x, it.y, it.z) } ?: texts[id]?.let { doubleArrayOf(it.x, it.y, it.z) } ?: dump?.at(id)

    fun move(id: Int, dx: Double, dy: Double, dz: Double) {
        val p = at(id) ?: return
        place(id, p[0] + dx, p[1] + dy, p[2] + dz)
    }

    fun place(id: Int, x: Double, y: Double, z: Double) {
        if (!x.isFinite() || !y.isFinite() || !z.isFinite()) return
        bodies[id]?.let { it.x = x; it.y = y; it.z = z }
        texts[id]?.let { it.x = x; it.y = y; it.z = z }
        dump?.place(id, x, y, z)
    }

    /** 엔티티 정보(0x5D) 한 칸. [value] = 글은 String?, 참·거짓은 Boolean, 작은 정수는 Int, 소수는 Float. 칸의 뜻은 1.21.4 */
    fun data(id: Int, index: Int, value: Any?) {
        dump?.data(id, index, value)
        bodies[id]?.let { b ->
            when (index) {
                2 -> b.tag = clean(value as? String)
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

    private fun size(value: Any?): Double? = (value as? Float)?.takeIf { it.isFinite() && it >= 0 }?.toDouble()

    /** 크기 속성 */
    fun scale(id: Int, value: Double) {
        if (value.isFinite()) bodies[id]?.scale = value.coerceIn(0.0625, 16.0)
    }

    /** [vehicle] 에 얹힌 것 전부 (빠진 것은 내린 것). [person] = 그것이 사람 (나도) */
    fun ride(vehicle: Int, riders: IntArray, person: Boolean = false) {
        dump?.ride(vehicle, riders)
        val on = riders.filterTo(HashSet()) { texts.containsKey(it) }
        for (t in texts.values) {
            val here = t.id in on
            if (!here && t.rides != vehicle) continue
            t.worn = here && person
            t.rides = if (here) vehicle else null
        }
    }

    /** 접속자 목록의 이름이 바뀜 (목록에서 빠지는 것은 상관없다 — NPC 는 나타난 뒤 목록에서 빼는 것이 보통이다) */
    fun named(info: PlayerInfo) {
        byUuid[info.uuid]?.listed = listedName(info)
    }

    private fun listedName(info: PlayerInfo): String? = clean(info.displayName?.plain) ?: clean(info.name)

    /** 발 높이에서 위아래 5칸 안의 NPC, 가까운 것부터 [limit] 개 (지도에 보일 것) */
    fun near(x: Double, y: Double, z: Double, limit: Int = 100): List<Npc> =
        // 거리는 한 번만 잰다: 정렬하는 도중에 자리가 바뀌면 자바의 정렬이 오류를 낸다
        groups { abs(it.y - y) <= LEVELS }
            .map { it to hypot(it[0].x - x, it[0].z - z) }
            .sortedBy { it.second }
            .take(limit)
            .map { npc(it.first) }

    /** 상자가 그 점에서 [reach] 안에 있는 NPC, 가까운 것부터 (누를 것을 고를 때) */
    internal fun around(x: Double, y: Double, z: Double, reach: Double): List<Npc> =
        // 겹친 것의 번호가 지도와 같게, 조금 넓게 묶은 뒤 고른다
        groups { abs(it.x - x) <= WIDE && abs(it.y - y) <= WIDE && abs(it.z - z) <= WIDE }
            .map { it to it.minOf { b -> b.box().distance(x, y, z) } }
            .filter { it.second <= reach }
            .sortedBy { it.second }
            .take(CROWD)
            .map { npc(it.first) }

    /** 몸 전부 (이름이 없어 화면에 안 나오는 생물도 — 앞을 가리므로) */
    internal fun boxes(): List<NpcBox> = bodies.values.map { it.box() }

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
        val name = group.firstNotNullOfOrNull { it.label } ?: group.firstNotNullOfOrNull { it.listed } ?: textOver(group) ?: NAMELESS
        return Npc(group[0].id, name, group[0].x, group[0].y, group[0].z, group.map { it.box() })
    }

    /** 얹혀 있거나 머리 위에 뜬 글자 가운데 맨 위의 것 */
    private fun textOver(group: List<Body>): String? {
        var best: String? = null
        var top = Double.NEGATIVE_INFINITY
        for (t in texts.values) {
            val text = t.text
            if (text == null || !t.shown || t.worn) continue
            val ridden = t.rides?.let { on -> group.firstOrNull { it.id == on } }
            val height = when {
                ridden != null -> ridden.y + ridden.kind.height + t.above
                group.any { abs(it.x - t.x) <= ASIDE && hypot(it.x - t.x, it.z - t.z) <= ASIDE && t.y + t.above - it.y in BELOW..ABOVE } -> t.y + t.above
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
        /** 누를 것을 고를 때 묶는 범위와 살펴보는 수 */
        private const val WIDE = 12.0
        private const val CROWD = 32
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

/**
 * 손이 닿는 NPC 를 누르는 방법. [entity] = 실제로 누르는 엔티티(겹쳐 세운 것 가운데 시선이 먼저 닿는 것),
 * [dx]·[dy]·[dz] = 그 발에서 누르는 점까지, [yaw]·[pitch] = 고개, [distance] = 눈에서 누르는 점까지, [swing] = 팔을 휘두르는 것인지
 */
class NpcAim(
    val npc: Npc, val entity: Int,
    val dx: Double, val dy: Double, val dz: Double,
    override val yaw: Float, val pitch: Float, override val distance: Double,
    val swing: Boolean,
) : Aim

/**
 * 손이 닿는 NPC 고르기 (설계 6.2) — 실제 게임처럼 **눈에서 시선이 가장 먼저 닿는 것**만 누를 수 있다.
 * 벽(충돌 상자)과 다른 사람·생물에 가린 것, 리치 밖의 것은 고르지 않는다. 몸의 한 점이 가렸으면 다른 점(머리·발·양옆)을 겨눠 본다.
 */
object NpcTargeting {
    /** 서바이벌의 엔티티 리치 (entity_interaction_range 기본값). 크리에이티브(5)여도 이것을 넘지 않는다 */
    const val REACH = 3.0

    /** 상자 겉면에서 안쪽으로 들어가 겨누는 거리 */
    private const val INSET = 0.05

    /** 한 번 고르며 맞춰 보는 상자 수의 한도 (보통은 많아야 수만). 한 자리에 수천 개를 겹쳐 세운 서버에서 화면이 멈추지 않게 */
    private const val WORK = 300_000

    /** 바라보는 쪽([yaw])을 먼저 쳐서 누를 NPC ([aimBefore]). 없으면 null */
    fun find(world: World, ex: Double, ey: Double, ez: Double, reach: Double, yaw: Float, pitch: Float): NpcAim? {
        val eye = Eye(world, ex, ey, ez, reach)
        var best: NpcAim? = null
        for (npc in eye.npcs) {
            val a = eye.aim(npc, yaw, pitch) ?: continue
            if (best == null || aimBefore(a, best, yaw)) best = a
        }
        return best
    }

    /** 번호가 [id] 인 NPC(겹쳐 세운 것 가운데 하나의 번호여도 됨)를 누르는 방법. 손이 안 닿거나 가렸으면 null */
    fun aim(world: World, id: Int, ex: Double, ey: Double, ez: Double, reach: Double, yaw: Float, pitch: Float): NpcAim? =
        Eye(world, ex, ey, ez, reach).run { npc(id)?.let { aim(it, yaw, pitch) } }

    /** 고개를 [yaw]·[pitch] 로 둔 채 NPC [id] 가 눌리는지 (고개를 돌린 뒤 움직였을 수 있다). 아니면 null */
    fun along(world: World, id: Int, ex: Double, ey: Double, ez: Double, reach: Double, yaw: Float, pitch: Float): NpcAim? =
        Eye(world, ex, ey, ez, reach).run { npc(id)?.let { inside(it, yaw, pitch) ?: look(it, yaw, pitch) } }

    /** 눈 한 자리에서 본 둘레 */
    private class Eye(val world: World, val x: Double, val y: Double, val z: Double, val reach: Double) {
        val npcs = world.npcs.around(x, y, z, reach)
        /** 시선을 막을 수 있는 몸 전부, 가까운 것부터: NPC·생물과 다른 사람(0.6×1.8) */
        private val bodies = (world.npcs.boxes() +
            world.players.values.map { NpcBox(it.id, it.x, it.y, it.z, it.x - 0.3, it.y, it.z - 0.3, it.x + 0.3, it.y + 1.8, it.z + 0.3, false) })
            .map { it to it.distance(x, y, z) }.filter { it.second <= reach }.sortedBy { it.second }.map { it.first }

        private var work = 0

        fun npc(id: Int) = npcs.firstOrNull { n -> n.parts.any { it.id == id } }

        /** 눈이 그 몸 안이면 어디를 보든 눌린다 */
        fun inside(npc: Npc, yaw: Float, pitch: Float): NpcAim? =
            npc.parts.firstOrNull { it.contains(x, y, z) }?.let { NpcAim(npc, it.id, x - it.x, y - it.y, z - it.z, yaw, pitch, 0.0, it.swing) }

        fun aim(npc: Npc, yaw: Float, pitch: Float): NpcAim? {
            inside(npc, yaw, pitch)?.let { return it }
            for (b in npc.parts) {
                fun mid(o: Double, lo: Double, hi: Double) = if (hi - lo <= 2 * INSET) (lo + hi) / 2 else o.coerceIn(lo + INSET, hi - INSET)
                val cx = (b.minX + b.maxX) / 2
                val cz = (b.minZ + b.maxZ) / 2
                // 시선에 직각인 쪽으로 몸의 왼쪽·오른쪽 끝
                val away = hypot(cx - x, cz - z).coerceAtLeast(1e-6)
                val half = ((b.maxX - b.minX) / 2 - INSET).coerceAtLeast(0.0)
                val sx = -(cz - z) / away * half
                val sz = (cx - x) / away * half
                val level = mid(y, b.minY, b.maxY)
                val tall = b.maxY - b.minY
                val heights = doubleArrayOf(level, b.maxY - tall * 0.1, b.minY + tall * 0.1)
                look(npc, cx, level, cz)?.let { return it }
                look(npc, mid(x, b.minX, b.maxX), level, mid(z, b.minZ, b.maxZ))?.let { return it }
                for (side in intArrayOf(0, -1, 1)) for (h in heights) look(npc, cx + sx * side, h, cz + sz * side)?.let { return it }
            }
            return null
        }

        /** 그 점을 보면 [npc] 가 눌리는지 */
        private fun look(npc: Npc, tx: Double, ty: Double, tz: Double): NpcAim? {
            val dx = tx - x; val dy = ty - y; val dz = tz - z
            return look(npc, Math.toDegrees(atan2(-dx, dz)).toFloat(), Math.toDegrees(-atan2(dy, hypot(dx, dz))).toFloat())
        }

        /** 그 고개로 보면 [npc] 가 눌리는지: 시선이 가장 먼저 닿는 몸이 그것이고 벽이 없어야 한다 */
        fun look(npc: Npc, yaw: Float, pitch: Float): NpcAim? {
            work += npc.parts.size + bodies.size
            if (work > WORK) return null
            val turn = Math.toRadians(yaw.toDouble()); val tilt = Math.toRadians(pitch.toDouble())
            val dx = -sin(turn) * cos(tilt); val dy = -sin(tilt); val dz = cos(turn) * cos(tilt)
            var hit: NpcBox? = null
            var at = reach
            for (b in npc.parts) {
                val t = b.hit(x, y, z, dx, dy, dz)
                if (t in 0.0..at) { at = t; hit = b }
            }
            if (hit == null) return null
            for (o in bodies) {
                val t = o.hit(x, y, z, dx, dy, dz)
                if (t >= 0 && t < at) return null
            }
            val px = x + dx * at; val py = y + dy * at; val pz = z + dz * at
            if (!DoorTargeting.clear(world, x, y, z, px, py, pz)) return null
            return NpcAim(npc, hit.id, px - hit.x, py - hit.y, pz - hit.z, yaw, pitch, at, hit.swing)
        }
    }
}

/** NPC 누르기의 결과 ([McConnection.useNpc][kr.jamsuham.core.net.McConnection.useNpc]). MOVED = 세 번 겨눠도 그때마다 움직여서 누르지 않음 */
enum class NpcUse { SENT, NOT_READY, MENU_OPEN, NO_NPC, BUSY, MOVED }
