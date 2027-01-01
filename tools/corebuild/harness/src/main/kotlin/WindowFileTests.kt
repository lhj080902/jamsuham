import com.google.gson.stream.JsonWriter
import java.io.File
import kotlin.random.Random
import kr.jamsuham.core.cloud.Wire
import kr.jamsuham.core.pack.PackFonts
import kr.jamsuham.core.text.ChatText
import kr.jamsuham.core.window.Box
import kr.jamsuham.core.window.Cell
import kr.jamsuham.core.window.Letter
import kr.jamsuham.core.window.Placed
import kr.jamsuham.core.window.ServerWindow
import kr.jamsuham.core.window.WindowAim
import kr.jamsuham.core.window.WindowBody
import kr.jamsuham.core.window.WindowButton
import kr.jamsuham.core.window.WindowFont
import kr.jamsuham.core.window.WindowLayout
import kr.jamsuham.core.window.WindowPiece
import kr.jamsuham.core.window.WindowStyle
import kr.jamsuham.core.window.WindowZoom

// 서버 창을 놓는 규칙은 두 벌이다: core 의 WindowLayout·WindowFont·Wire 와 웹 windowrules.js. `harness window <파일>` 이 무작위 창의 입력과 이쪽의 답을 적고
// tools/test-server/cloud/window-test.mjs 가 웹 쪽의 답과 견준다. 한 줄에 하나: 첫 줄 = 글자 표와 크기·키우기(WindowZoom), 그다음 = 창

private val FONTS = listOf("minecraft:default", "t:u", "t:v", "t:plain", "t:hole", "minecraft:uniform", "t:none")
private const val MAX_IMAGE = 12

/** 무작위 팩: 글꼴 셋에 그림 글자와 빈칸. 그림마다 칸 수가 다르고, 칸마다 오른쪽의 투명한 줄 수도 다르다 */
private fun randomPack(r: Random): Pair<PackFonts.FontSet, Map<String, Cell>> {
    val cells = HashMap<String, Cell>()
    val sizes = List(MAX_IMAGE) { listOf(r.nextInt(1, 4), r.nextInt(1, 4), r.nextInt(1, 40), r.nextInt(1, 40)) } // 열·행 수, 칸의 폭·높이
    for ((i, s) in sizes.withIndex()) for (c in 0 until s[0]) for (w in 0 until s[1]) {
        if (i > 0) cells["$i|$c|$w"] = Cell(s[2], s[3], if (r.nextInt(8) == 0) 0 else r.nextInt(1, s[2] + 1)) // 0번 그림은 아직 못 받은 것
    }
    fun glyphs(from: Int) = (0 until 40).associate { n ->
        val i = if (r.nextInt(60) == 0) 0 else r.nextInt(1, MAX_IMAGE)
        from + n to PackFonts.Glyph("$i", r.nextInt(sizes[i][0]), r.nextInt(sizes[i][1]), sizes[i][0], sizes[i][1], if (r.nextInt(12) == 0) -r.nextInt(200) else r.nextInt(1, 60), r.nextInt(-10, 40))
    }
    fun spaces(from: Int) = (0 until 24).associate { n -> from + n to if (r.nextInt(3) == 0) r.nextInt(-400, 400) / 10f else r.nextInt(-60, 60).toFloat() }
    return PackFonts.FontSet(
        mapOf("t:u" to glyphs(0xE000), "t:v" to glyphs(0xE000), "minecraft:default" to glyphs(0xE000), "t:plain" to glyphs(0xE000)), emptyMap(),
        spaces = mapOf("t:u" to spaces(0xF800), "minecraft:default" to spaces(0xF800)), plain = setOf("t:plain"), holes = setOf("t:hole"),
    ) to cells
}

/** fonts.json 과 같은 모양 (Packs 가 적는 것) */
private fun JsonWriter.pack(set: PackFonts.FontSet, cells: Map<String, Cell>) {
    beginObject()
    name("images").beginArray()
    for (i in 0 until MAX_IMAGE) {
        val c = cells["$i|0|0"] ?: Cell(8, 8, 8)
        val (cols, rows) = set.fonts.values.flatMap { it.values }.firstOrNull { it.image == "$i" }?.let { it.cols to it.rows } ?: (1 to 1)
        beginArray().value(c.w * cols).value(c.h * rows).endArray()
    }
    endArray()
    name("fonts").beginObject()
    for ((f, m) in set.fonts) {
        name(f).beginArray()
        for ((cp, g) in m) { beginArray(); for (v in listOf(cp, g.image.toInt(), g.col, g.row, g.cols, g.rows, g.height, g.ascent)) value(v); endArray() }
        endArray()
    }
    endObject()
    name("spaces").beginObject()
    for ((f, m) in set.spaces) { name(f).beginArray(); for ((cp, a) in m) beginArray().value(cp).value(a).endArray(); endArray() }
    endObject()
    name("plain").beginArray().also { set.plain.forEach { value(it) } }.endArray()
    name("holes").beginArray().also { set.holes.forEach { value(it) } }.endArray()
    endObject()
}

/** 어느 것이나 고루 나오게: 그림 글자·빈칸이 반쯤, 나머지는 여러 글의 글자 */
private fun randomText(r: Random): String = buildString {
    repeat(r.nextInt(0, 14)) {
        when (r.nextInt(16)) {
            in 0..4 -> append((0xE000 + r.nextInt(42)).toChar())
            in 5..6 -> append((0xF800 + r.nextInt(25)).toChar())
            in 7..8 -> append(' ')
            in 9..10 -> append((0x21 + r.nextInt(94)).toChar())
            in 11..12 -> append((0xAC00 + r.nextInt(11172)).toChar())
            13 -> append((0xA0 + r.nextInt(0x500)).toChar())
            14 -> if (r.nextInt(6) == 0) appendCodePoint(0x10000 + r.nextInt(0x20000)) else append((0x4E00 + r.nextInt(2000)).toChar())
            else -> append((0x2000 + r.nextInt(0x1000)).toChar())
        }
    }
}

private fun randomStyle(r: Random, hovers: Int): WindowStyle {
    fun often(n: Int) = r.nextInt(n) == 0
    return WindowStyle(
        font = when (r.nextInt(40)) { in 0..9 -> null; in 10..22 -> "t:u"; in 23..28 -> "t:v"; in 29..35 -> "t:plain"; 36 -> FONTS[r.nextInt(4, FONTS.size)]; else -> "t:none" },
        color = if (often(2)) null else r.nextInt(0x1000000), bold = often(4), italic = often(8), underline = often(8), strike = often(10),
        shadow = when (r.nextInt(4)) { 0 -> 0; 1 -> r.nextInt(); else -> null },
        press = if (often(3)) r.nextInt(6) else -1, hover = if (hovers > 0 && often(4)) r.nextInt(hovers) else -1,
    )
}

private fun randomWindow(r: Random, id: Int): ServerWindow {
    val hovers = r.nextInt(3)
    val styles = List(r.nextInt(1, 8)) { randomStyle(r, hovers) }
    fun line() = List(r.nextInt(0, 6)) { WindowPiece(randomText(r), r.nextInt(styles.size)) }
    fun button() = WindowButton(ChatText.of("단추${r.nextInt(100)}"), r.nextInt(1, 400), r.nextInt(10), if (hovers > 0) r.nextInt(-1, hovers) else -1)
    return ServerWindow(
        id, 1, ChatText.of("창 $id"), List(r.nextInt(1, 4)) { WindowBody(if (r.nextInt(10) == 0) r.nextInt(-5, 1500) else r.nextInt(20, 420), List(r.nextInt(0, 7)) { line() }) },
        styles, List(hovers) { List(r.nextInt(1, 4)) { line() } }, List(r.nextInt(3)) { button() }, r.nextInt(1, 4), if (r.nextBoolean()) button() else null, r.nextBoolean(),
    )
}

private fun JsonWriter.numbers(vararg v: Number) = also { beginArray(); v.forEach { value(if (it is Float) it.toDouble() else it) }; endArray() }
private fun JsonWriter.box(b: Box) = numbers(b.x0, b.y0, b.x1, b.y1)
private fun Letter.hash() = rows.fold(7) { h, v -> h * 31 + v }

private fun JsonWriter.letter(l: Letter?) {
    if (l == null) nullValue() else numbers(l.w, l.sx, l.sy, l.dx, l.advance, l.bold, if (l.device) 1 else 0, l.rows.size, l.hash())
}

private fun JsonWriter.placed(p: Placed) {
    beginObject()
    name("size").numbers(p.width, p.height)
    name("why").value(p.why)
    name("pending").value(p.pending.map { it.image }.distinct().sorted().joinToString(","))
    name("box").box(p.box)
    name("marks").beginArray()
    for (m in p.marks) {
        beginArray()
        value(m.glyph?.let { "${it.image}|${it.col}|${it.row}" } ?: m.letter?.let { "L${it.hash()}" } ?: "")
        for (v in listOf<Number>(m.cp, m.x, m.y, m.w, m.h, m.seen, m.color, m.shadow, m.step, if (m.bold) 1 else 0, if (m.italic) 1 else 0, m.top)) value(if (v is Float) v.toDouble() else v)
        endArray()
    }
    endArray()
    name("hits").beginArray()
    for (h in p.hits) numbers(h.x0, h.y0, h.x1, h.y1, h.press, h.hover)
    endArray()
    endObject()
}

/** 다음 모습: 줄 몇 개가 바뀜, 가끔 모양·설명까지 (그러면 통째로 간다) */
private fun nextOf(r: Random, w: ServerWindow): ServerWindow {
    val body = w.body.map { b -> b.copy(lines = b.lines.map { l -> if (r.nextInt(4) == 0) listOf(WindowPiece(randomText(r), r.nextInt(w.styles.size))) else l }) }
    return w.copy(rev = w.rev + 1, body = body, styles = if (r.nextInt(5) == 0) w.styles + WindowStyle(bold = true) else w.styles)
}

/** 크기·키우기 하나: 넣은 값 열셋과 답 여덟 */
private fun JsonWriter.zoom(r: Random) {
    fun d(from: Double, to: Double) = r.nextDouble(from, to)
    val w = r.nextInt(1, 1025)
    val h = r.nextInt(1, 1025)
    val room = WindowZoom.Size(d(50.0, 1400.0), d(50.0, 1400.0))
    val scale = if (r.nextInt(3) == 0) r.nextInt(0, 12).toDouble() else d(0.1, 14.0)
    val fit = WindowZoom.fit(w, h, room.w, room.h)
    val pic = WindowZoom.Size(w * fit, h * fit)
    val from = WindowZoom(d(1.0, 6.0), d(-3000.0, 900.0), d(-3000.0, 900.0))
    val (want, px, py) = Triple(d(0.2, 9.0), d(0.0, room.w), d(0.0, room.h))
    val center = r.nextBoolean()
    val high = r.nextInt(1, 90) / 2f
    val inside = from.inside(pic, room)
    val next = inside.to(want, px, py, pic, room, center)
    numbers(
        w, h, room.w, room.h, scale, from.z, from.x, from.y, want, px, py, if (center) 1 else 0, high,
        fit, WindowZoom.drawScale(scale, w, h), inside.x, inside.y, next.z, next.x, next.y, if (WindowZoom.tooSmall(high, fit, from.z)) 1 else 0,
    )
}

/** 그림이 뜨고 비워지는 차례 하나: [때, 무엇(0 뜸·1 비움·2 물어봄), 답(-1 = 없음)] 들을 이어서. 뜬 그림의 이름은 차례 번호 */
private fun JsonWriter.aim(r: Random) {
    val a = WindowAim<Int>()
    var now = r.nextLong(0, 100_000)
    beginArray()
    repeat(60) { i ->
        now += listOf(0, 1, 60, 250, 349, 350, 450, 2_000).random(r)
        val what = listOf(0, 0, 0, 2, 2, 2, 2, 1).random(r)
        when (what) {
            0 -> a.show(i, now)
            1 -> a.clear()
        }
        value(now).value(what).value(if (what == 2) a.pick(now) ?: -1 else -1)
    }
    endArray()
}

fun windowFile(path: String): Boolean {
    val r = Random(20270102)
    var drawn = 0
    val cases = 10_000
    File(path).bufferedWriter().use { out ->
        fun line(write: JsonWriter.() -> Unit) { JsonWriter(out).apply { serializeNulls = false; write(); flush() }; out.write("\n") }
        line {
            beginObject().name("letters").beginArray()
            for (cp in 0..0xFFFF) letter(WindowFont.letter(cp))
            endArray().name("more").beginArray()
            for (cp in 0x10000..0x1FFFF step 7) letter(WindowFont.letter(cp))
            endArray().name("zooms").beginArray()
            repeat(2000) { zoom(Random(it)) }
            endArray().name("aims").beginArray()
            repeat(500) { aim(Random(it)) }
            endArray().endObject()
        }
        var pack = randomPack(r)
        repeat(cases) { n ->
            val fresh = n % 200 == 0
            if (fresh) pack = randomPack(r)
            val (set, cells) = pack
            val measure = { g: PackFonts.Glyph -> cells["${g.image}|${g.col}|${g.row}"] }
            val w = randomWindow(r, n)
            val p = WindowLayout.place(w, set, measure)
            if (p.why == null && p.pending.isEmpty()) drawn++
            val max = r.nextInt(20, 330)
            line {
                beginObject()
                if (fresh) {
                    name("pack").pack(set, cells)
                    name("cells").beginObject().also { for ((k, c) in cells) name(k).numbers(c.w, c.h, c.trim) }.endObject()
                }
                name("w").jsonValue(Wire.window(w).toString())
                name("out").placed(p)
                name("targets").beginArray().also { for (h in p.hits.take(6)) box(p.target(h)) }.endArray()
                name("points").beginArray()
                repeat(if (p.hits.isEmpty()) 0 else 8) {
                    val h = p.hits[r.nextInt(p.hits.size)]
                    val x = if (r.nextInt(3) == 0) h.x1 else h.x0 + r.nextInt(0, 12) / 2f
                    val y = if (r.nextInt(3) == 0) h.y1 else h.y0 + r.nextInt(0, 12) / 2f
                    numbers(x, y, p.hits.indexOfFirst { it === p.pressAt(x, y) }, p.hits.indexOfFirst { it === p.hoverAt(x, y) })
                }
                endArray()
                name("max").value(max)
                name("tips").beginArray().also { for (h in w.hovers) placed(WindowLayout.placeLines(h, w.styles, set, max, measure)) }.endArray()
                val next = nextOf(r, w)
                name("news").jsonValue((Wire.windowPatch(w, next) ?: Wire.window(next)).toString())
                name("next").jsonValue(Wire.window(next).toString())
                endObject()
            }
        }
    }
    println("  창 $cases 개 (그릴 수 있는 것 $drawn) → $path (${File(path).length() / 1024}KB)")
    return drawn > cases / 3
}
