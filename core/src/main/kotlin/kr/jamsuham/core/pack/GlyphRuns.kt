package kr.jamsuham.core.pack

import kr.jamsuham.core.text.ChatSpan
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.truncate

/**
 * 겹쳐 그리는 그림 글자 묶음 (앱 2.8.2 — 웹 3.9.2 `web/glyphrules.js` 의 layoutRun·planRuns·composeRun 과 같은 규칙. 고치면 둘 다 고칠 것).
 *
 * 마인크래프트처럼 펜을 옮기며 그림 글자·빈칸 글자가 이어진 곳을 놓아 보고, 그림끼리 겹치는 묶음은 한 장으로 합쳐 그린다:
 * 점을 하나씩 찍고 뒤로 당겨 줄을 바꿔 가며 그리는 픽셀 그림(도스온라인 26.4 칭호 앞 그림)은 하나씩 늘어놓으면 막대처럼 깨진다.
 * 끝이 그린 범위보다 한참 왼쪽인 묶음(배경 띠 — 그 위에 글자를 쓴다)·겹치지 않는 묶음·한도를 넘는 묶음은 예전처럼 하나씩 그린다.
 *
 * 단위는 마인크래프트 화소(보통 글자 높이 8), y 는 아래로 갈수록 크고 보통 글자는 0~8 (8 이 글자 기준선 — 화면에 그릴 때도 그렇게 맞춘다).
 */
object GlyphRuns {
    /** 바닐라 글자의 기준선: 그림 위 = 7 − ascent (ascent 7 · 높이 8 인 보통 글자가 0~8) */
    const val BASELINE = 7.0
    /** 이만큼보다 더 겹쳐야 겹친 것으로 본다 — 가로 이동을 반올림해서 생기는 반 칸 이하의 겹침은 무시 */
    const val OVERLAP = 0.5
    /** 한 장으로 합치는 묶음의 한도 (악의적인 줄): 그림 수, 칸 넓이 합계([work]). 넘으면 하나씩 그린다 */
    const val MAX_PARTS = 4096
    const val MAX_WORK = 4.0 * 1024 * 1024
    /** 원본 화소 합계 한도 (합칠 때 칸 화소를 모두 들고 있어야 한다)와 한 장에 담는 범위의 한도 (마인크래프트 단위의 넓이 — 한 칸에 화소 하나로도 넘으면 담을 수 없다) */
    const val MAX_SOURCE = 1024 * 1024
    const val MAX_AREA = 1024 * 1024

    /** 줄 안 글자의 자리: 조각 번호 · 부분(0 = text, 1 = glyphs) · 그 부분 안의 UTF-16 위치 */
    fun key(span: Int, part: Int, offset: Int): Long = (span.toLong() shl 32) or (part.toLong() shl 31) or offset.toLong()

    /** 글자 하나. [tint] 곱할 글자 색 (흰색·없음 = null), [act] 조각의 누르는 동작·설명 (없으면 null — 다르면 묶음을 나눈다) */
    class Item(val key: Long, val font: String?, val cp: Int, val part: Int, val tint: Int?, val bold: Boolean, val act: Any? = null)

    /** 그림 글자의 칸: [w] 오른쪽 투명 열을 잘라 낸 폭, [h] 칸 높이, [solid] 긴 꽉 찬 띠 (그리지 않는다 — 그 자리 가운데 아무것도 쓰지 않는 곳은 줄에서 뺌, [cuts]) */
    class Cell(val w: Int, val h: Int, val solid: Boolean = false)

    /** 놓은 그림 하나: [x]·[top] 자리, [scale] = 글자 높이 / 칸 높이, [w]·[h] 원본 화소 크기 */
    class Part(val glyph: PackFonts.Glyph, val key: Long, val x: Double, val top: Double, val scale: Double, val w: Int, val h: Int, val tint: Int?, val bold: Boolean)

    /**
     * [end] 마지막 펜 자리, [left]~[right]·[top]~[bottom] 그린 범위, [overlap] 앞에 그린 것과 반 칸 넘게 겹침,
     * [mcLeft]~[mcRight]·[mcEnd] 숨긴 띠의 자리를 빼기 전(마인크래프트 자리)의 그린 범위·끝 — 배경 띠 판단은 이것으로 ([plan])
     */
    class Layout(
        val parts: List<Part>, val end: Double,
        val left: Double, val right: Double, val top: Double, val bottom: Double, val overlap: Boolean,
        val mcLeft: Double = left, val mcRight: Double = right, val mcEnd: Double = end,
    )

    /** [covered] 합쳐 그리는 묶음들의 글자 자리, [runs] 묶음의 첫 그림 글자 자리 → 놓은 결과 */
    class Plan(val covered: Set<Long>, val runs: Map<Long, Layout>) {
        companion object {
            val EMPTY = Plan(emptySet(), emptyMap())
        }
    }

    /** 합친 그림: [argb] 가로 [w] × 세로 [h] (투명한 가장자리를 잘라 냄), [left]~[right]·[top]~[bottom] 그 범위 (마인크래프트 단위) */
    class Composite(val w: Int, val h: Int, val argb: IntArray, val left: Double, val right: Double, val top: Double, val bottom: Double)

    /** 조각들의 글자를 차례대로 (조각마다 글자 부분 다음 그림 글자 부분 — 화면에 넣는 차례와 같음) */
    fun sequence(spans: List<ChatSpan>): List<Item> {
        val seq = ArrayList<Item>()
        spans.forEachIndexed { si, sp ->
            val tint = sp.color?.takeIf { it != 0xFFFFFF }
            val act = if (sp.click == null && sp.hover == null) null else sp.click to sp.hover
            for ((part, s) in listOf(0 to sp.text, 1 to (sp.glyphs ?: ""))) {
                var i = 0
                while (i < s.length) {
                    val cp = s.codePointAt(i)
                    seq += Item(key(si, part, i), sp.font, cp, part, tint, sp.bold, act)
                    i += Character.charCount(cp)
                }
            }
        }
        return seq
    }

    /** 글자 부분은 그 글꼴이 그림으로 바꾼 글자만, 그림 글자 부분은 [PackFonts.FontSet.glyphFor] (화면에 그리는 것과 같음) */
    private fun glyphOf(set: PackFonts.FontSet, it: Item): PackFonts.Glyph? =
        if (it.part == 0) set.glyph(it.font, it.cp) else set.glyphFor(it.font, it.cp)

    /**
     * 묶음을 마인크래프트처럼 놓는다: 펜 x 는 0 에서 시작, 빈칸은 그 가로 이동만큼 옮기고,
     * 그림 글자는 x 에 그린 뒤 (int)(0.5 + 자른 폭 × 배율) + 1 만큼 옮긴다 (굵게는 +1 — 그림도 한 칸 옆에 한 번 더). 높이가 0 이하인 그림은 그리지 않고 같은 셈으로 옮긴다.
     * 그림의 위 = 7 − ascent, 아래 = 위 + 높이. 칸이 없는(투명·못 읽음 — [cellOf] 가 null) 그림은 폭 0 으로 옮긴다. 팩에 없는 글자는 그리지도 옮기지도 않는다.
     * 긴 꽉 찬 띠는 그리지 않고, 그 자리 가운데 아무것도 쓰지 않는 곳은 줄에서 뺀다 ([cuts] — 3.9.4: 도스온라인의 장착 칭호 배지도 이 띠에 걸려 숨는데, 칭호 앞 그림 바로 뒤에 오면
     * 그 폭만큼 빈칸이 남았다). [place] = 뺀 자리와 이 묶음이 시작하는 자리 — [plan] 은 묶음으로 나누기 전의 이어진 곳 전체로 정해 넘긴다 (묶음을 나눠도 자리가 같게). 주지 않으면 이 묶음만 보고 정함.
     * 웹 glyphrules.js 의 layoutRun 과 같음
     */
    fun layout(
        items: List<Item>,
        set: PackFonts.FontSet,
        cellOf: (PackFonts.Glyph) -> Cell?,
        place: Place = Place(cuts(items, set, cellOf).shift, 0.0),
    ): Layout {
        val shift = place.shift
        val base = shift?.at(place.origin) ?: 0.0
        // 묶음 안의 펜 자리 → 그리는 자리
        fun pos(v: Double): Double = if (shift == null) v else shift.at(place.origin + v) - base
        var pen = 0.0 // 마인크래프트의 펜 자리
        var reach = Double.NEGATIVE_INFINITY
        var overlap = false
        val parts = ArrayList<Part>()
        var left = Double.POSITIVE_INFINITY
        var right = Double.NEGATIVE_INFINITY
        var top = Double.POSITIVE_INFINITY
        var bottom = Double.NEGATIVE_INFINITY
        var mcLeft = Double.POSITIVE_INFINITY // 그린 범위의 마인크래프트 자리 (빼기 전)
        var mcRight = Double.NEGATIVE_INFINITY
        for (it in items) {
            val bold = if (it.bold) 1 else 0
            val g = glyphOf(set, it)
            if (g == null) {
                set.advance(it.font, it.cp)?.let { a -> pen += a + bold }
                continue
            }
            val c = cellOf(g)
            val w = c?.w ?: 0
            val scale = g.height.toDouble() / max(1, c?.h ?: 1)
            val adv = truncate(0.5 + w * scale) + 1 + bold
            if (c != null && !c.solid && g.height > 0 && w > 0) {
                val x = pos(pen)
                val r = x + w * scale + bold
                if (x < reach - OVERLAP) overlap = true
                reach = max(reach, r)
                val t = BASELINE - g.ascent
                parts += Part(g, it.key, x, t, scale, w, c.h, it.tint, bold == 1)
                left = min(left, x)
                right = max(right, r)
                top = min(top, t)
                bottom = max(bottom, t + g.height)
                mcLeft = min(mcLeft, pen)
                mcRight = max(mcRight, pen + w * scale + bold)
            }
            pen += adv
        }
        return Layout(parts, pos(pen), left, right, top, bottom, overlap, mcLeft, mcRight, pen)
    }

    /** [layout] 에 넘기는 자리: [shift] 뺀 자리 ([cuts], 없으면 null), [origin] 이 묶음이 시작하는 마인크래프트 자리 */
    class Place(val shift: Shift?, val origin: Double)

    /** 뺄 범위들([cut] — 차례대로, 겹치지 않음): 자리를 그 앞에서 뺀 만큼 왼쪽으로 (범위 안이면 그 시작으로) */
    class Shift internal constructor(private val cut: List<DoubleArray>) {
        private val before = DoubleArray(cut.size)
        private val total: Double

        init {
            var t = 0.0
            for ((i, r) in cut.withIndex()) {
                before[i] = t
                t += r[1] - r[0]
            }
            total = t
        }

        fun at(v: Double): Double {
            var lo = 0
            var hi = cut.size // 끝이 v 보다 뒤인 첫 범위
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (cut[mid][1] > v) hi = mid else lo = mid + 1
            }
            if (lo == cut.size) return v - total
            return v - before[lo] - (if (cut[lo][0] < v) v - cut[lo][0] else 0.0)
        }
    }

    /** [cuts] 의 결과: [shift] 뺀 자리 (뺄 곳이 없으면 null), [pens] 글자마다 그 앞의 펜 자리 */
    class Cuts(val shift: Shift?, val pens: DoubleArray)

    /**
     * 숨기는 긴 꽉 찬 띠의 자리 가운데 줄에서 뺄 곳 (3.9.4, 웹 glyphrules.js 의 hiddenCuts 와 같음): [items](이어진 글자들)를 마인크래프트처럼 놓았을 때 띠가 차지하는 범위에서
     * 다른 것이 쓰는 곳 — 그린 그림·앞으로 옮기는 빈칸(띄어쓰기)이 지나가는 곳, 이어진 곳의 시작(0) 앞(앞의 글이 쓴다), 끝 펜 뒤(뒤의 글이 쓴다) — 을 뺀 나머지.
     * 그 위에 겹쳐 쓴 배경 띠는 그대로 두고, 아무것도 쓰지 않는 칭호 배지는 통째로 빠져 뒤의 것이 그만큼 왼쪽으로 온다 (뒤로 당겨 그 자리로 돌아온 그림도 같이 — 그림끼리의 자리는 그대로)
     */
    fun cuts(items: List<Item>, set: PackFonts.FontSet, cellOf: (PackFonts.Glyph) -> Cell?): Cuts {
        var pen = 0.0
        val pens = DoubleArray(items.size)
        val bars = ArrayList<DoubleArray>()
        val used = ArrayList<DoubleArray>()
        for ((k, it) in items.withIndex()) {
            pens[k] = pen
            val bold = if (it.bold) 1 else 0
            val g = glyphOf(set, it)
            var bar = false
            val adv = if (g == null) {
                val a = set.advance(it.font, it.cp) ?: continue
                (a + bold).toDouble()
            } else {
                val c = cellOf(g)
                val w = c?.w ?: 0
                bar = c != null && c.solid && g.height > 0 && w > 0
                truncate(0.5 + w * (g.height.toDouble() / max(1, c?.h ?: 1))) + 1 + bold
            }
            if (bar) bars += doubleArrayOf(pen, pen + adv) else if (adv > 0) used += doubleArrayOf(pen, pen + adv)
            pen += adv
        }
        if (bars.isEmpty()) return Cuts(null, pens)
        used += doubleArrayOf(Double.NEGATIVE_INFINITY, 0.0)
        used += doubleArrayOf(pen, Double.POSITIVE_INFINITY)
        val cut = subtract(merge(bars), merge(used))
        return Cuts(if (cut.isEmpty()) null else Shift(cut), pens)
    }

    /** 범위들 [a, b) 를 시작 순서로 놓고 겹치거나 맞닿은 것을 합친다 */
    private fun merge(list: MutableList<DoubleArray>): List<DoubleArray> {
        list.sortBy { it[0] }
        val out = ArrayList<DoubleArray>()
        for (r in list) {
            val last = out.lastOrNull()
            if (last != null && r[0] <= last[1]) {
                if (r[1] > last[1]) last[1] = r[1]
            } else {
                out += doubleArrayOf(r[0], r[1])
            }
        }
        return out
    }

    /** 차례로 놓인 범위들 [from] 에서 [minus] 가 덮는 곳을 뺀다 (둘 다 [merge] 결과) */
    private fun subtract(from: List<DoubleArray>, minus: List<DoubleArray>): List<DoubleArray> {
        val out = ArrayList<DoubleArray>()
        var j = 0
        for (r in from) {
            val b = r[1]
            while (j < minus.size && minus[j][1] <= r[0]) j++
            var s = r[0]
            var k = j
            while (s < b) {
                if (k >= minus.size || minus[k][0] >= b) {
                    out += doubleArrayOf(s, b)
                    break
                }
                if (minus[k][0] > s) out += doubleArrayOf(s, minus[k][0])
                s = max(s, minus[k][1])
                k++
            }
        }
        return out
    }

    /** 합칠 때의 일의 양 (마인크래프트 단위의 칸 넓이 합계 — 합칠 때는 × k²) */
    fun work(lay: Layout): Double = lay.parts.sumOf { p -> (ceil(p.w * p.scale) + 1) * (ceil(p.h * p.scale) + 1) * (if (p.bold) 2 else 1) }

    /** 원본 화소 합계 */
    fun source(lay: Layout): Long = lay.parts.sumOf { it.w.toLong() * it.h }

    /** 한 칸에 화소 하나로 담을 때의 넓이 ([compose] 의 k = 1) */
    private fun area(lay: Layout): Double = ceil(lay.right - lay.left - 1e-6) * ceil(lay.bottom - lay.top - 1e-6)

    /**
     * 한 줄에서 한 장으로 합쳐 그릴 묶음 (그림 글자·빈칸 글자가 둘 넘게 이어지고, 겹치고, 배경 띠가 아니고, 한도 안인 것).
     * 누르는 동작·설명이 다른 그림 글자 사이에서는 묶음을 나눈다 — 합친 그림은 묶음의 첫 그림 글자 자리([Plan.runs] 의 열쇠)에 들어가 그 조각의 동작으로 눌린다 (그림 버튼 [수락] [거절]).
     * 빈칸 글자는 나누지 않는다: 사이의 빈칸(뒤로 당기기 포함)은 뒤 묶음의 앞에, 끝의 빈칸은 마지막 묶음에 붙여 펜이 게임처럼 이어지게 한다
     * (3.9.2 는 동작이 다른 빈칸만 모인 곳을 그리지 않아 그 이동을 잃었다)
     */
    fun plan(spans: List<ChatSpan>, set: PackFonts.FontSet?, cellOf: (PackFonts.Glyph) -> Cell?): Plan {
        if (set == null) return Plan.EMPTY
        val covered = HashSet<Long>()
        val runs = HashMap<Long, Layout>()
        val seq = sequence(spans)
        fun joins(it: Item) = it.part == 1 || set.glyph(it.font, it.cp) != null
        fun add(run: List<Item>, first: Item, place: Place) {
            if (run.size < 2) return
            val lay = layout(run, set, cellOf, place)
            // 배경 띠(끝이 그린 범위보다 한참 왼쪽 — 뒤의 글이 그 위에 겹쳐 씀)인지는 숨긴 띠의 자리를 빼기 전의 자리로 본다: 빼고 나면 그린 폭만 줄어서
            // [그림 · 숨긴 칭호 · 글을 겹쳐 쓰는 배지] 가 배경으로 보여 하나씩 그려지고 그림이 다시 깨진다 (3.9.4 마지막 검토)
            if (!lay.overlap || lay.mcRight - lay.mcEnd > max(2.0, (lay.mcRight - lay.mcLeft) * 0.5) ||
                lay.parts.size > MAX_PARTS || work(lay) > MAX_WORK || source(lay) > MAX_SOURCE || area(lay) > MAX_AREA) return
            for (it in run) covered += it.key
            runs[first.key] = lay
        }
        var i = 0
        while (i < seq.size) {
            if (!joins(seq[i])) { i++; continue }
            // 이어진 곳 [i, end) 을 그림 글자의 동작이 바뀌는 곳에서 나눈다. 빈칸 글자로는 나누지 않는다 (3.9.3): 앞 묶음과 동작이 같은 빈칸은 앞 묶음에(3.9.2 와 같음),
            // 그 뒤의 빈칸은 뒤 묶음의 앞에, 줄의 그림 글자가 끝난 뒤의 빈칸은 마지막 묶음에
            var end = i
            while (end < seq.size && joins(seq[end])) end++
            val cuts = cuts(seq.subList(i, end), set, cellOf) // 숨기는 띠의 자리는 이어진 곳 전체로 정한다 — 묶음을 나눠도 자리가 같게
            fun place(from: Int) = Place(cuts.shift, cuts.pens[from - i])
            var start = i
            var first: Item? = null
            var last = -1 // 지금 묶음의 끝 (그림 글자 + 바로 뒤의 같은 동작 빈칸)
            var tied = true // 마지막 그림 글자 뒤로 같은 동작의 빈칸만 왔는지
            for (k in i until end) {
                if (glyphOf(set, seq[k]) == null) {
                    if (first != null && tied && seq[k].act == first.act) last = k else tied = false
                    continue
                }
                val f = first
                if (f != null && seq[k].act != f.act) {
                    add(seq.subList(start, last + 1), f, place(start))
                    start = last + 1
                    first = null
                }
                if (first == null) first = seq[k]
                last = k
                tied = true
            }
            first?.let { add(seq.subList(start, end), it, place(start)) }
            i = end
        }
        return if (covered.isEmpty()) Plan.EMPTY else Plan(covered, runs)
    }

    /** 0~255 로 자르고 반올림 (짝수 쪽 — 웹의 Uint8ClampedArray 와 같음) */
    private fun u8(v: Double): Int = if (v <= 0.0) 0 else if (v >= 255.0) 255 else Math.rint(v).toInt()

    /**
     * [lay] 의 그림들을 한 장에 합친다: 화소는 가까운 것 하나(픽셀 그림 그대로), 나중 그림이 위에 (투명도대로 섞음 — 바닐라와 같음).
     * [pixelsOf](part) = 그 그림의 물들인 화소 (자른 폭 w × 칸 높이 h, 곱하기 전 ARGB) 또는 null(빼고 그림).
     * k = 마인크래프트 한 칸에 넣는 화소 수: 가장 촘촘한 그림의 화소가 뭉개지지 않게 1~8, 합친 그림이 [maxPixels] 를, 일([work] × k²)이 [MAX_WORK] 를 넘지 않게.
     * 그린 것이 없으면 null
     */
    fun compose(lay: Layout, pixelsOf: (Part) -> IntArray?, maxPixels: Int = 1024 * 1024): Composite? {
        if (lay.parts.isEmpty()) return null
        var k = 1
        for (p in lay.parts) k = max(k, ceil(1 / p.scale - 1e-6).toInt())
        k = min(8, k)
        fun cells(a: Double, b: Double, k: Int) = max(0, ceil((b - a) * k - 1e-6).toInt())
        val work = work(lay)
        while (k > 1 && (cells(lay.left, lay.right, k).toLong() * cells(lay.top, lay.bottom, k) > maxPixels || work * k * k > MAX_WORK)) k--
        val wAll = cells(lay.left, lay.right, k)
        val hAll = cells(lay.top, lay.bottom, k)
        if (wAll == 0 || hAll == 0 || wAll.toLong() * hAll > maxPixels) return null
        val out = IntArray(wAll * hAll)
        for (p in lay.parts) {
            val src = pixelsOf(p) ?: continue
            if (src.size < p.w * p.h) continue
            for (shift in if (p.bold) intArrayOf(0, 1) else intArrayOf(0)) {
                val x0 = Math.round((p.x + shift - lay.left) * k).toInt()
                val x1 = Math.round((p.x + shift + p.w * p.scale - lay.left) * k).toInt()
                val y0 = Math.round((p.top - lay.top) * k).toInt()
                val y1 = Math.round((p.top + p.h * p.scale - lay.top) * k).toInt()
                if (x1 <= x0 || y1 <= y0) continue
                for (y in max(0, y0) until min(hAll, y1)) {
                    val sy = min(p.h - 1, ((y - y0 + 0.5) * p.h / (y1 - y0)).toInt())
                    for (x in max(0, x0) until min(wAll, x1)) {
                        val sx = min(p.w - 1, ((x - x0 + 0.5) * p.w / (x1 - x0)).toInt())
                        val s = src[sy * p.w + sx]
                        val sa = s ushr 24
                        if (sa == 0) continue
                        val d = y * wAll + x
                        val dc = out[d]
                        val da = dc ushr 24
                        if (sa == 255 || da == 0) {
                            out[d] = s
                            continue
                        }
                        val a = sa / 255.0
                        val b = da / 255.0 * (1 - a)
                        val o = a + b
                        fun ch(shiftBits: Int) = u8((((s shr shiftBits) and 0xFF) * a + ((dc shr shiftBits) and 0xFF) * b) / o)
                        out[d] = (u8(o * 255) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
                    }
                }
            }
        }
        // 투명한 가장자리를 잘라 낸다 (칸 높이 16 에 점 한 줄뿐인 그림도 많다 — 줄 높이를 괜히 키우지 않게)
        var cx0 = wAll
        var cy0 = hAll
        var cx1 = -1
        var cy1 = -1
        for (y in 0 until hAll) for (x in 0 until wAll) {
            if (out[y * wAll + x] ushr 24 == 0) continue
            if (x < cx0) cx0 = x
            if (x > cx1) cx1 = x
            if (y < cy0) cy0 = y
            if (y > cy1) cy1 = y
        }
        if (cx1 < 0) return null
        val w = cx1 - cx0 + 1
        val h = cy1 - cy0 + 1
        val argb = IntArray(w * h)
        for (y in 0 until h) System.arraycopy(out, (cy0 + y) * wAll + cx0, argb, y * w, w)
        return Composite(w, h, argb, lay.left + cx0.toDouble() / k, lay.left + (cx1 + 1).toDouble() / k, lay.top + cy0.toDouble() / k, lay.top + (cy1 + 1).toDouble() / k)
    }

    /** 마인크래프트 한 칸의 높이 (글자 크기 배수): 보통 글자 높이 8 = 글자 크기의 0.95 (하나씩 그리는 그림 글자와 같음) */
    const val UNIT = 0.95 / 8
    /** 합친 그림의 높이·위아래 자리의 한도 (글자 크기 배수 — 하나씩 그리는 그림 글자의 높이 한도와 같음) */
    const val MAX_EM = 2.5

    /**
     * 합친 그림을 줄에 놓는 자리 (글자 크기 배수): [unit] 마인크래프트 한 칸, [height] 그림 높이(2.5배까지 — 넘으면 한 칸을 줄임),
     * [left] 왼쪽 여백(그린 범위의 시작 — 뒤로 당긴 그림이면 음수), [right] 오른쪽 여백(펜 끝 − 그린 범위의 끝 — 차지하는 폭은 펜 끝까지),
     * [drop] 그림 아래 끝이 글자 기준선보다 아래로 내려간 만큼 (y 8 = 기준선). 위아래 2.5배까지 — ascent 가 엉뚱한 그림이 줄 높이를 수천 배로 늘리지 않게.
     * 웹 `glyphrules.js` 의 runPlacement 와 같음
     */
    class Placement(val unit: Double, val height: Double, val left: Double, val right: Double, val drop: Double)

    fun placement(left: Double, right: Double, top: Double, bottom: Double, end: Double): Placement {
        val unit = min(UNIT, MAX_EM / (bottom - top))
        val drop = ((bottom - 8) * unit).coerceIn(-MAX_EM, MAX_EM)
        return Placement(unit, (bottom - top) * unit, left * unit, (end - right) * unit, drop)
    }

    /** 글자 색을 곱한 화소 (바닐라처럼 채널마다 곱하고 버림, 투명도는 그대로) — 웹의 tintRgba 와 같음 */
    fun tint(argb: IntArray, color: Int): IntArray {
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        return IntArray(argb.size) { i ->
            val c = argb[i]
            (c and 0xFF000000.toInt()) or ((((c shr 16) and 0xFF) * r / 255) shl 16) or ((((c shr 8) and 0xFF) * g / 255) shl 8) or ((c and 0xFF) * b / 255)
        }
    }
}
