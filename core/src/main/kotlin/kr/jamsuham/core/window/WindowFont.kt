package kr.jamsuham.core.window

import com.google.gson.JsonParser
import java.io.DataInputStream
import java.util.zip.GZIPInputStream

/**
 * 서버 창에 그리는 보통 글자 하나 (그림 글자 말고). 한 줄의 위에서부터 여덟 칸을 차지한다.
 * [rows] = 줄마다의 비트(왼쪽 끝이 [w]-1 번째 비트), 비어 있으면 그릴 것이 없다. [sx]·[sy] = 점 하나의 크기(칸), [dx] = 왼쪽에서 띄울 만큼.
 * [bold] = 굵을 때 옆으로 한 번 더 그리는 거리이자 이동 폭에 더하는 것. [device] = 모양을 갖고 있지 않아 기기의 글꼴로 그릴 글자(한자)
 */
class Letter(val rows: IntArray, val w: Int, val sx: Float, val sy: Float, val dx: Float, val advance: Float, val bold: Float, val device: Boolean = false)

/**
 * 게임의 기본 글꼴과 같은 폭의 글자 (3.16.0 / 앱 2.14.0). 마인크래프트의 글꼴 그림은 넣을 수 없어서 폭만 재어 두었고(`windowfont.json`),
 * 모양은 직접 찍은 영문·숫자·기호와 GNU Unifont(SIL OFL 1.1, `unifont.bin.gz` — 게임도 한글 등은 이것을 쓴다). 만드는 법 tools/window-font/make.py.
 * 웹의 windowrules.js 와 같은 자료·같은 규칙이다.
 */
object WindowFont {
    /** 게임의 기본 글꼴에도 없는 글자: 5×8 테두리 */
    val MISSING = Letter(intArrayOf(31, 17, 17, 17, 17, 17, 17, 31), 5, 1f, 1f, 0f, 6f, 1f)

    private val table = javaClass.getResourceAsStream("/jamsuham/windowfont.json")!!.reader(Charsets.UTF_8).use { JsonParser.parseReader(it).asJsonObject }
    private val spaces = table.getAsJsonObject("space").entrySet().associate { it.key.codePointAt(0) to it.value.asFloat }
    /** 게임의 글꼴 그림에 든 글자 → 이동 폭 */
    private val widths = HashMap<Int, Int>().apply {
        for ((a, s) in table.getAsJsonObject("widths").entrySet()) s.asString.codePoints().forEach { put(it, a.toInt()) }
    }
    private val pixel = table.getAsJsonObject("pixel").entrySet().associate { (k, v) -> k.codePointAt(0) to v.asJsonArray.map { it.asInt }.toIntArray() }
    /** Unifont 글자의 폭을 정해 둔 범위: 첫 글자, 끝 글자, 왼쪽 점, 오른쪽 점 */
    private val ranges = table.getAsJsonArray("ranges").map { r -> r.asJsonArray.map { it.asInt }.toIntArray() }

    /** Unifont 의 묶음 (첫 글자, 개수, 폭, 자료의 자리) */
    private class Block(val from: Int, val count: Int, val w: Int, val at: Int)
    private val data: ByteArray
    private val blocks = ArrayList<Block>()

    init {
        data = DataInputStream(GZIPInputStream(javaClass.getResourceAsStream("/jamsuham/unifont.bin.gz")!!)).use { it.readBytes() }
        fun u(i: Int) = data[i].toInt() and 0xFF
        var i = 4 // "JWF1"
        while (i < data.size) {
            val b = Block(u(i) or (u(i + 1) shl 8) or (u(i + 2) shl 16), u(i + 4) or (u(i + 5) shl 8), u(i + 6), i + 7)
            blocks += b
            i = b.at + b.count * b.w * 2
        }
    }

    private val made = java.util.concurrent.ConcurrentHashMap<Int, Letter>()

    /** [cp] 글자. 게임에 없는 글자면 [MISSING], 게임에는 있을 수도 있는데 우리에게 없는 글자면 null (폭을 모른다) */
    fun letter(cp: Int): Letter? = made[cp] ?: make(cp)?.also { made[cp] = it }

    private fun make(cp: Int): Letter? {
        spaces[cp]?.let { return Letter(IntArray(0), 0, 1f, 1f, 0f, it, 1f) }
        val fixed = widths[cp]
        pixel[cp]?.let { return Letter(it, fixed!! - 1, 1f, 1f, 0f, fixed.toFloat(), 1f) }
        val bits = unifont(cp)
        if (fixed != null) {
            // 게임의 글꼴 그림에 있는 글자: Unifont 의 모양을 그 폭 안에 (좁으면 가운데, 넓으면 눌러서)
            val (rows, w) = bits?.let { trim(it.first, it.second, null) } ?: (IntArray(0) to 0)
            val room = fixed - 1f
            return if (w * 0.5f <= room) Letter(rows, w, 0.5f, 0.5f, Math.floor((room - w * 0.5).toDouble()).toFloat() / 2, fixed.toFloat(), 1f)
            else Letter(rows, w, room / w, 0.5f, 0f, fixed.toFloat(), 1f)
        }
        if (isHan(cp)) return Letter(IntArray(0), 0, 0.5f, 0.5f, 0f, 9f, 0.5f, device = true)
        if (bits == null) return if (cp < 0x10000) MISSING else null
        val (rows, w) = trim(bits.first, bits.second, ranges.firstOrNull { cp >= it[0] && cp <= it[1] })
        return Letter(rows, w, 0.5f, 0.5f, 0f, (w / 2 + 1).toFloat(), 0.5f)
    }

    private fun isHan(cp: Int) = cp in 0x3400..0x4DBF || cp in 0x4E00..0x9FFF || cp in 0xF900..0xFAFF

    private fun unifont(cp: Int): Pair<IntArray, Int>? {
        var lo = 0
        var hi = blocks.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val b = blocks[mid]
            when {
                cp < b.from -> hi = mid - 1
                cp >= b.from + b.count -> lo = mid + 1
                else -> {
                    val n = b.w / 8
                    val at = b.at + (cp - b.from) * n * 16
                    return IntArray(16) { y -> var v = 0; for (k in 0 until n) v = (v shl 8) or (data[at + y * n + k].toInt() and 0xFF); v } to b.w
                }
            }
        }
        return null
    }

    /** 칠한 점이 있는 세로줄만 남긴다 ([range] 가 정해 둔 범위면 그대로). 칠한 점이 없으면 원래 폭 */
    private fun trim(rows: IntArray, w: Int, range: IntArray?): Pair<IntArray, Int> {
        val all = rows.fold(0) { a, r -> a or r }
        val left = range?.get(2) ?: if (all == 0) 0 else w - (32 - Integer.numberOfLeadingZeros(all))
        val right = range?.get(3) ?: if (all == 0) w - 1 else w - 1 - Integer.numberOfTrailingZeros(all)
        val nw = right - left + 1
        // 폭 8 글자가 16점 범위에 들면 오른쪽이 모자란다 → 왼쪽에 맞춰 넓힌다
        return IntArray(rows.size) { y -> val v = rows[y].toLong() shl 16; ((v shr (16 + w - 1 - right)) and ((1L shl nw) - 1)).toInt() } to nw
    }
}
