package kr.jamsuham.core.window

import kr.jamsuham.core.pack.PackFonts
import kr.jamsuham.core.pack.PackFonts.Glyph

/** 그림 칸 하나의 크기와, 오른쪽의 투명한 세로줄을 뺀 폭 (그림의 화소) */
class Cell(val w: Int, val h: Int, val trim: Int)

/** 네모 (칸). 왼쪽·위는 안, 오른쪽·아래는 밖 */
data class Box(val x0: Float, val y0: Float, val x1: Float, val y1: Float)

/**
 * 그릴 것 하나: 팩의 그림 칸([glyph]), 보통 글자([letter], 글자는 [cp]), 둘 다 없으면 칠한 네모(밑줄·취소선).
 * [x]·[y]·[w]·[h] = 그 자리(칸), [seen] = 그중 오른쪽의 투명한 줄을 뺀 폭. [shadow] = 그림자 색 0xAARRGGBB(0 = 없음). [step] = 그림자를 오른쪽 아래로, 굵을 때([bold]) 한 번 더 오른쪽으로 옮기는 거리.
 * [italic] = 기울임: 줄의 위([top])에서 v 칸 아래인 점을 오른쪽으로 1 − v/4 칸 옮긴다
 */
class Mark(
    val glyph: Glyph?, val letter: Letter?, val cp: Int, val x: Float, val y: Float, val w: Float, val h: Float, val seen: Float,
    val color: Int, val shadow: Int, val step: Float, val bold: Boolean, val italic: Boolean, val top: Float,
)

/** 누르거나 설명이 있는 네모. [press]·[hover] 는 [WindowStyle] 의 것 */
data class Hit(val x0: Float, val y0: Float, val x1: Float, val y1: Float, val press: Int, val hover: Int)

/**
 * 놓은 것. 왼쪽 위가 (0, 0) 이고 단위는 칸. [marks]·[hits] 는 게임이 그리는 차례(나중 것이 위), [box] = 보이는 범위.
 * [why] 그리지 못하는 까닭("glyph" 모르는 글자가 있음, "big" 너무 김), [pending] 아직 받지 못한 그림 — 둘 가운데 하나라도 있으면 그릴 것이 없다
 */
class Placed(
    val width: Int, val height: Int, val marks: List<Mark>, val hits: List<Hit>, val box: Box,
    val why: String? = null, val pending: List<Glyph> = emptyList(),
) {
    /** 그 자리를 누르면 되는 것: 겹쳤으면 나중 것, 누를 수 없는 것은 막지 않는다 (게임과 같음) */
    fun pressAt(x: Float, y: Float): Hit? = hits.lastOrNull { it.press >= 0 && it.has(x, y) }

    fun hoverAt(x: Float, y: Float): Hit? = hits.lastOrNull { it.hover >= 0 && it.has(x, y) }

    private fun Hit.has(x: Float, y: Float) = x >= x0 && x < x1 && y >= y0 && y < y1

    /** [hit] 과 누르는 것이 같고 서로 붙어 있는 네모들을 모은 범위 — 사람이 보는 단추 하나 */
    fun target(hit: Hit): Box {
        var b = Box(hit.x0, hit.y0, hit.x1, hit.y1)
        repeat(20) {
            var n = b
            for (h in hits) if (h.press == hit.press && h.x0 <= n.x1 + 1 && h.x1 >= n.x0 - 1 && h.y0 <= n.y1 + 1 && h.y1 >= n.y0 - 1) {
                n = Box(minOf(n.x0, h.x0), minOf(n.y0, h.y0), maxOf(n.x1, h.x1), maxOf(n.y1, h.y1))
            }
            if (n == b) return b
            b = n
        }
        return b
    }
}

/**
 * 서버 창의 글을 게임이 놓는 자리 그대로 (3.16.0 / 앱 2.14.0). 26.4 의 코드에서 확인한 규칙이고, 이대로 그린 그림을 사용자가 게임과 똑같다고 확인했다.
 * 그림 글자와 "앞뒤로 옮기는 빈칸"으로 창 전체를 그리는 서버가 있어서, 글자 하나의 폭이라도 틀리면 그 줄의 그림과 누르는 자리가 모두 밀린다 → 모르면 그리지 않는다.
 * 더하기는 게임처럼 float. 웹의 windowrules.js 와 같은 규칙이다 — 한쪽을 고치면 다른 쪽도 (`harness window <파일>` → window-test.mjs 가 견줌)
 */
object WindowLayout {
    private const val LINE = 9
    private const val PAD = 4
    private const val GAP = 10
    private const val MAX_WIDTH = 1024
    /** 이것보다 길면 그리지 않고(목록으로), 가운데에서 이 반보다 먼 것은 버린다 */
    private const val MAX_SIZE = 1024
    /** 그릴 넓이의 합 (칸). 큰 그림을 수없이 겹친 창에 화면이 멎지 않게 — 실제 창은 30만쯤 */
    private const val MAX_AREA = 40.0 * 1024 * 1024
    /** 팩에 없어도 바닐라에 있는 글꼴. 우리는 그 모양을 모른다 */
    private val VANILLA = setOf("minecraft:uniform", "minecraft:alt", "minecraft:illageralt")

    private class Unknown : RuntimeException(null, null, false, false)

    /** 글자 하나의 모양: [glyph] 이면 [cell] 크기를 [scale] 배로. [advance] = 굵지 않을 때 옮기는 폭 */
    private class Form(val glyph: Glyph?, val cell: Cell?, val scale: Float, val letter: Letter?, val advance: Float, val step: Float)
    private class Item(val cp: Int, val style: Int, val form: Form, val advance: Float)

    private class Place(private val styles: List<WindowStyle>, private val fonts: PackFonts.FontSet, private val measure: (Glyph) -> Cell?) {
        private val forms = HashMap<String, HashMap<Int, Form>>()
        val pending = LinkedHashMap<Glyph, Unit>()
        val marks = ArrayList<Mark>()
        val hits = ArrayList<Hit>()

        private fun form(font: String, cp: Int): Form = forms.getOrPut(font) { HashMap() }.getOrPut(cp) {
            fonts.advance(font, cp)?.let { return@getOrPut Form(null, null, 1f, null, it, 1f) }
            fonts.glyph(font, cp)?.let { g ->
                val cell = measure(g)
                if (cell == null) pending[g] = Unit
                val scale = g.height.toFloat() / (cell?.h ?: 1)
                return@getOrPut Form(g, cell, scale, null, (0.5 + ((cell?.trim ?: 0) * scale)).toInt() + 1f, 1f)
            }
            val letter = when {
                font in fonts.holes || "*" in fonts.holes -> null
                font == PackFonts.DEFAULT_FONT || font in fonts.plain -> WindowFont.letter(cp)
                font in VANILLA -> null
                else -> WindowFont.MISSING
            } ?: throw Unknown()
            Form(null, null, 1f, letter, letter.advance, letter.bold)
        }

        fun items(line: List<WindowPiece>): List<Item> {
            val out = ArrayList<Item>()
            for (p in line) {
                val s = styles[p.style]
                var i = 0
                while (i < p.text.length) {
                    val cp = p.text.codePointAt(i)
                    i += Character.charCount(cp)
                    val shown = if (cp in 0xD800..0xDFFF) 0xFFFD else cp
                    val f = form(s.font ?: PackFonts.DEFAULT_FONT, shown)
                    out += Item(shown, p.style, f, if (s.bold) f.advance + f.step else f.advance)
                }
            }
            return out
        }

        /** [max] 칸에 맞춰 접는다: 마지막 띄어쓰기에서(그 띄어쓰기는 버림), 없으면 넘친 글자 앞에서. [more] = 뒤에 줄이 더 있음 */
        fun fold(line: List<Item>, max: Float, more: Boolean): List<List<Item>> {
            val out = ArrayList<List<Item>>()
            var from = 0
            while (true) {
                var width = 0f
                var any = false
                var space = -1
                var cut = -1
                for (i in from until line.size) {
                    if (line[i].cp == ' '.code) space = i
                    width += line[i].advance
                    if (any && width > max) {
                        cut = if (space >= 0) space else i
                        break
                    }
                    if (line[i].advance != 0f) any = true
                }
                if (cut < 0) {
                    out += line.subList(from, line.size)
                    return out
                }
                out += line.subList(from, cut)
                from = if (line[cut].cp == ' '.code) cut + 1 else cut
                if (from == line.size && !more) return out
            }
        }

        /** 한 줄을 왼쪽 [left], 위 [top] 부터 */
        fun put(line: List<Item>, left: Int, top: Float) {
            var x = left.toFloat()
            val bars = ArrayList<Mark>()
            var start = x
            for ((n, i) in line.withIndex()) {
                val s = styles[i.style]
                val color = s.color ?: 0xFFFFFF
                val shadow = (s.shadow ?: ((0xFF shl 24) or (color shr 2 and 0x3F3F3F))).let { if (it ushr 24 == 0) 0 else it }
                val f = i.form
                val g = f.glyph
                val drop = if (shadow != 0) f.step else 0f
                var y = top
                var end = top + LINE // 누르는 곳의 아래 (빈칸)
                if (g != null) {
                    y = top + 7 - g.ascent
                    end = y + g.height + drop
                    if (g.height > 0 && f.cell!!.trim > 0) marks += Mark(g, null, i.cp, x, y, f.cell.w * f.scale, g.height.toFloat(), f.cell.trim * f.scale, color, shadow, f.step, s.bold, s.italic, top)
                } else if (f.letter != null && (f.letter.rows.isNotEmpty() || f.letter.device)) {
                    val l = f.letter
                    val w = if (l.device) 8f else l.w * l.sx
                    end = top + 8 + drop
                    marks += Mark(null, l, i.cp, x + l.dx, top, w, 8f, w, color, shadow, f.step, s.bold, s.italic, top)
                }
                if ((s.press >= 0 || s.hover >= 0) && i.advance > 0) hits += Hit(x, y, x + i.advance, end, s.press, s.hover)
                // 밑줄·취소선은 같은 모양이 이어지는 동안 하나로: 첫 글자의 1칸 왼쪽부터, 글자들 다음에 그린다
                if (n == 0 || line[n - 1].style != i.style) start = x
                x += i.advance
                if ((s.underline || s.strike) && (n == line.size - 1 || line[n + 1].style != i.style) && x > start) {
                    fun bar(y: Float) {
                        bars += Mark(null, null, 0, start - 1, y, x - start + 1, 1f, x - start + 1, color, shadow, f.step, false, false, top)
                    }
                    if (s.strike) bar(top + 3.5f)
                    if (s.underline) bar(top + 8)
                }
            }
            marks += bars
        }

        fun width(line: List<Item>): Int {
            var w = 0f
            for (i in line) w += i.advance
            return Math.ceil(w.toDouble()).toInt()
        }
    }

    private fun none(why: String?, pending: List<Glyph> = emptyList()) = Placed(0, 0, emptyList(), emptyList(), Box(0f, 0f, 0f, 0f), why, pending)

    /** 창의 본문. [measure] = 그림 칸을 재어 주는 것(아직 못 받았으면 null) */
    fun place(window: ServerWindow, fonts: PackFonts.FontSet, measure: (Glyph) -> Cell?): Placed {
        val p = Place(window.styles, fonts, measure)
        return try {
            val bodies = window.body.map { b ->
                val w = b.width.coerceIn(1, MAX_WIDTH)
                w to b.lines.flatMapIndexed { i, l -> p.fold(p.items(l), (w - 2 * PAD).toFloat(), i < b.lines.size - 1) }
            }
            if (p.pending.isNotEmpty()) return none(null, p.pending.keys.toList())
            val width = bodies.maxOfOrNull { it.first } ?: 0
            val height = bodies.sumOf { it.second.size * LINE + 2 * PAD } + GAP * (bodies.size - 1).coerceAtLeast(0)
            if (height > MAX_SIZE) return none("big")
            var y = 0
            for ((w, lines) in bodies) {
                lines.forEachIndexed { i, l -> p.put(l, (width - w) / 2 + w / 2 - p.width(l) / 2, (y + PAD + i * LINE).toFloat()) }
                y += lines.size * LINE + 2 * PAD + GAP
            }
            finish(p, width, height)
        } catch (_: Unknown) {
            none("glyph")
        }
    }

    /** 설명 상자의 글: 왼쪽에 맞추고 줄 간격 10(첫 줄 다음은 12), [max] 칸에서 접는다 */
    fun placeLines(lines: List<List<WindowPiece>>, styles: List<WindowStyle>, fonts: PackFonts.FontSet, max: Int, measure: (Glyph) -> Cell?): Placed {
        val p = Place(styles, fonts, measure)
        return try {
            val folded = lines.flatMapIndexed { i, l -> p.fold(p.items(l), max.toFloat(), i < lines.size - 1) }
            if (p.pending.isNotEmpty()) return none(null, p.pending.keys.toList())
            folded.forEachIndexed { i, l -> p.put(l, 0, (i * 10 + if (i > 0) 2 else 0).toFloat()) }
            finish(p, folded.fold(0) { w, l -> maxOf(w, p.width(l)) }, if (folded.size == 1) 8 else folded.size * 10)
        } catch (_: Unknown) {
            none("glyph")
        }
    }

    private fun finish(p: Place, width: Int, height: Int): Placed {
        val half = MAX_SIZE / 2f
        val near = Box(width / 2f - half, height / 2f - half, width / 2f + half, height / 2f + half)
        fun far(x0: Float, y0: Float, x1: Float, y1: Float) = x1 <= near.x0 || x0 >= near.x1 || y1 <= near.y0 || y0 >= near.y1
        val marks = p.marks.filterNot { far(it.x, it.y, it.x + it.w, it.y + it.h) }
        if (marks.sumOf { it.w.toDouble() * it.h } > MAX_AREA) return none("big")
        var box: Box? = null
        for (m in marks) {
            val x1 = m.x + m.seen
            val b = box
            box = if (b == null) Box(m.x, m.y, x1, m.y + m.h) else Box(minOf(b.x0, m.x), minOf(b.y0, m.y), maxOf(b.x1, x1), maxOf(b.y1, m.y + m.h))
        }
        val b = box ?: Box(0f, 0f, width.toFloat(), height.toFloat())
        return Placed(width, height, marks, p.hits.filterNot { far(it.x0, it.y0, it.x1, it.y1) }, Box(maxOf(b.x0, near.x0), maxOf(b.y0, near.y0), minOf(b.x1, near.x1), minOf(b.y1, near.y1)))
    }
}
