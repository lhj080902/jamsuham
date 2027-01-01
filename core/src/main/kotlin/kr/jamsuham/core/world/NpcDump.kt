package kr.jamsuham.core.world

import java.io.File
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * 찾아보기용: `-Djamsuham.npcDump=<폴더>` 면 내 둘레 6칸의 엔티티를 5초마다 `npc-<때>.txt` 로 남긴다 — 어떤 서버의 NPC 가 무엇으로 되어 있는지 볼 때.
 * 한 줄에 하나: 종류(번호) #엔티티 번호, UUID 버전, 거리와 내 발에서 동·위·남, 마네킹·목록의 이름, 엔티티 정보 `{칸=값}`
 * (1.21.4 의 칸: 0 상태, 2 이름표, 3 늘 보임, 8·9·10 interaction 의 너비·높이·반응, 15 갑옷 거치대, 23 떠 있는 글자).
 *
 * **진짜 사람은 `(사람)` 으로만 적는다** — 이름과 UUID 는 여기까지 오지도 않는다([Npcs.add]). 사람에게 얹혔거나 머리 위에 뜬 글자도 닉네임일 수 있어 뺀다.
 * 연결의 이벤트 루프에서만 쓴다.
 */
class NpcDump(private val dir: File) {
    private class Seen(val what: String, var x: Double, var y: Double, var z: Double) {
        val data = TreeMap<Int, Any>()
        var rides: Int? = null
    }

    private val seen = TreeMap<Int, Seen>()
    private var last = ""
    private var next = Long.MIN_VALUE
    private var files = 0

    internal fun add(id: Int, what: String, x: Double, y: Double, z: Double) {
        if (seen.size < 2000) seen[id] = Seen(what, x, y, z)
    }

    internal fun remove(id: Int) { seen.remove(id) }
    internal fun clear() = seen.clear()
    internal fun at(id: Int): DoubleArray? = seen[id]?.let { doubleArrayOf(it.x, it.y, it.z) }
    internal fun place(id: Int, x: Double, y: Double, z: Double) { seen[id]?.let { it.x = x; it.y = y; it.z = z } }
    internal fun data(id: Int, index: Int, value: Any?) {
        if (value is String || value is Boolean || value is Int || value is Float) seen[id]?.data?.put(index, if (value is String) line(value) else value)
    }
    internal fun ride(vehicle: Int, riders: IntArray) { for (r in riders) seen[r]?.rides = vehicle }

    /** 내 발 (x, y, z) 둘레를 적는다. [now] = ms. 5초에 한 번까지, 사람 말고는 지난번과 같으면 안 적고, 200개까지 */
    fun write(now: Long, x: Double, y: Double, z: Double, people: Collection<World.Entity>) {
        if (now < next || files >= 200) return
        next = now + 5_000
        fun far(px: Double, py: Double, pz: Double) = sqrt((px - x) * (px - x) + (py - y) * (py - y) + (pz - z) * (pz - z))
        fun spot(px: Double, py: Double, pz: Double) = "%.1f칸 (%+.2f %+.2f %+.2f)".format(far(px, py, pz), px - x, py - y, pz - z)
        val things = seen.entries.filter { (_, e) -> far(e.x, e.y, e.z) <= NEAR }.map { (id, e) ->
            val ofPerson = people.any { it.id == e.rides || (hypot(it.x - e.x, it.z - e.z) < 1.0 && abs(e.y - it.y) < 4.0) }
            Triple("${e.what} #$id", spot(e.x, e.y, e.z), if (ofPerson) e.data.filterValues { it !is String } else e.data)
        }
        val same = things.joinToString("\n") { "${it.first} ${it.third}" }
        if (same == last) return
        last = same
        if (things.isEmpty()) return
        val lines = things.map { "${it.first} ${it.second} ${it.third}" } +
            people.filter { far(it.x, it.y, it.z) <= NEAR }.map { "(사람) ${spot(it.x, it.y, it.z)}" }
        try {
            dir.mkdirs()
            File(dir, "npc-${System.currentTimeMillis()}-${files++}.txt").writeText(lines.joinToString("\n", postfix = "\n"))
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val NEAR = 6.0

        /** 켜 두었으면 새로 하나 */
        internal fun wanted(): NpcDump? = System.getProperty("jamsuham.npcDump")?.takeIf { it.isNotBlank() }?.let { NpcDump(File(it)) }

        internal fun line(text: String): String = text.map { if (it.isISOControl()) ' ' else it }.joinToString("").take(100)
    }
}
