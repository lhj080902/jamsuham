package kr.jamsuham.core.world

/**
 * 1.21.4 문 블록 상태 → 문 정보. 자료는 tools/gen-doors.js 가 만든 resources 의 doors-1.21.4.txt
 * (줄마다 "첫 상태 번호 이름 hand|iron"). 문 하나의 상태 64개는
 * facing(4) × half(upper, lower) × hinge(left, right) × open(true, false) × powered(true, false) 순서다 (참이 먼저).
 */
object Doors {
    /** [byHand] 손으로 열리는 문(나무·구리). 철문은 false — 서버(잠금 플러그인 등)가 열어 줄 때만 열린다 */
    class Info(val byHand: Boolean, val open: Boolean, val upper: Boolean)

    private class Kind(val first: Int, val byHand: Boolean)

    private val table: Array<Kind> by lazy {
        try {
            Doors::class.java.getResourceAsStream("/jamsuham/doors-1.21.4.txt")!!.bufferedReader().useLines { lines ->
                lines.filter { it.isNotBlank() }.map { line ->
                    val p = line.trim().split(' ')
                    Kind(p[0].toInt(), p[2] == "hand")
                }.toList().toTypedArray()
            }
        } catch (t: Throwable) {
            emptyArray()
        }
    }

    /** 문이면 정보, 아니면(공기·청크 없음 포함) null */
    fun of(state: Int): Info? {
        if (state <= 0) return null
        for (k in table) {
            val i = state - k.first
            if (i in 0 until STATES) {
                // i = facing×16 + half×8 + hinge×4 + open×2 + powered — half 0 = 윗칸, open 0 = 열림
                return Info(k.byHand, open = (i shr 1) and 1 == 0, upper = (i shr 3) and 1 == 0)
            }
        }
        return null
    }

    /** 아는 문 종류 수 (1.21.4 = 21) */
    val kinds: Int get() = table.size

    val loaded: Boolean get() = table.isNotEmpty()

    private const val STATES = 64
}
