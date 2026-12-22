import kr.jamsuham.core.pack.GlyphRuns
import kr.jamsuham.core.pack.PackFonts
import kr.jamsuham.core.text.ChatClick
import kr.jamsuham.core.text.ChatSpan

/**
 * 겹쳐 그리는 그림 글자 묶음 (`harness glyphrun`, 앱 2.8.2): 엔진 [GlyphRuns] 가 웹 `glyphrules.js` 의 layoutRun·planRuns·composeRun 과
 * 같은 답을 내는지 — 웹 시험 `glyphs-test.mjs` 의 "겹쳐 그리기"·"합치기"·"한도" 장면과 같은 표·같은 기대값 (도스온라인 26.4 칭호 앞 그림).
 */
fun glyphRunTest(): Boolean {
    val c = Checks("glyphrun")
    val ui = "dose_atm:ui"
    // 웹 시험의 표 D: 그림 n 의 크기, 글꼴마다 (글자 → 그림 번호·높이·ascent), 빈칸
    val sizes = listOf(1 to 16, 2 to 16, 1 to 16, 2 to 16, 1 to 16, 2 to 16, 5 to 22, 40 to 8, 20 to 8, 16 to 16)
    fun g(img: Int, h: Int, asc: Int) = PackFonts.Glyph("i$img", 0, 0, 1, 1, h, asc)
    val set = PackFonts.FontSet(
        fonts = mapOf(
            ui to mapOf(
                0xE5D2 to g(0, 16, 6), 0xE5D3 to g(1, 16, 6), 0xE5E2 to g(2, 16, 6), 0xE5E3 to g(3, 16, 6),
                0xE5F2 to g(4, 16, 6), 0xE5F3 to g(5, 16, 6), 0xE700 to g(9, 8, 7),
            ),
            "other:x" to mapOf(0xE000 to g(6, 22, 20), 0xE5D2 to g(6, 22, 20)),
            "bg:x" to mapOf(0xE100 to g(7, 8, 7), 0xE104 to g(8, 8, 7)),
        ),
        images = emptyMap(),
        spaces = mapOf(
            ui to mapOf(0xE000 to 1f, 0xE010 to -1f, 0xE011 to -2f, 0xE012 to -4f, 0xE013 to -8f),
            "bg:x" to mapOf(0xE101 to -41f, 0xE102 to -10f),
        ),
    )
    fun imgOf(gl: PackFonts.Glyph) = gl.image.removePrefix("i").toInt()
    val cellOf = { gl: PackFonts.Glyph -> sizes[imgOf(gl)].let { (w, h) -> GlyphRuns.Cell(w, h) } }

    // 빈칸 글자를 다른 글꼴의 그림으로 바꾸지 않음 (엔진 glyphFor — 웹 glyphOf 와 같음)
    c.check("glyphFor: 글꼴이 빈칸으로 정한 글자는 다른 글꼴의 그림으로 바꾸지 않음", set.glyphFor(ui, 0xE000) == null && set.advance(ui, 0xE000) == 1f)
    c.check("glyphFor: 글꼴에 없는 개인 사용 영역 글자는 다른 글꼴에서", set.glyphFor("none:x", 0xE000)?.image == "i6")

    // 진단 글의 첫 37개 (#0 ~ #15) + 뒤의 보통 글자 — 웹 시험의 ICON
    fun G(color: Int, glyphs: String) = ChatSpan("", color = color, glyphs = glyphs, font = ui)
    val icon = listOf(
        G(0xD6497F, "\uE000\uE5D2\uE010"), G(0xF58FB5, "\uE5D2\uE010"), G(0xF58FB5, "\uE000\uE5D3\uE010"),
        G(0xD6497F, "\uE012\uE011\uE5E2\uE010"), G(0xFFFFFF, "\uE5E2\uE010"), G(0xF58FB5, "\uE5E3\uE010"), G(0xFFFFFF, "\uE5E2\uE010"), G(0xFFD9E0, "\uE5E3\uE010"), G(0xF07A7A, "\uE5E2\uE010"),
        G(0xD6497F, "\uE013\uE5F2\uE010"), G(0xFAC5C8, "\uE5F2\uE010"), G(0xF6F6F9, "\uE5F3\uE010"), G(0xFAC5C8, "\uE5F2\uE010"), G(0xFFFFFF, "\uE5F2\uE010"), G(0xB7B7BB, "\uE5F2\uE010"), G(0xF07A7A, "\uE5F2\uE010"),
        ChatSpan("고아원총무", color = 0xFFFFFF),
    )
    val plan = GlyphRuns.plan(icon, set, cellOf)
    val lay = plan.runs[GlyphRuns.key(0, 1, 1)] // 묶음은 첫 그림 글자 자리에 (첫 글자는 빈칸 +1)
    c.check("겹쳐 그리기: 그림 자리 (줄 0: 1·2·4, 줄 1: 0부터, 줄 2: 0부터)", lay?.parts?.map { it.x } == listOf(1.0, 2.0, 4.0, 0.0, 1.0, 2.0, 4.0, 5.0, 7.0, 0.0, 1.0, 2.0, 4.0, 5.0, 6.0, 7.0))
    c.check(
        "겹쳐 그리기: 위 = 7 − ascent 6, 펜 끝 8, 범위 0~8 · 1~17, 겹침",
        lay != null && listOf(lay.parts[0].top, lay.end, lay.left, lay.right, lay.top, lay.bottom) == listOf(1.0, 8.0, 0.0, 8.0, 1.0, 17.0) && lay.overlap,
    )
    c.check(
        "겹쳐 그리기: 그림 글자 조각 16개의 글자 37개를 모두 덮고 보통 글자는 그대로",
        plan.covered.size == 37 && GlyphRuns.key(16, 0, 0) !in plan.covered && plan.runs.keys == setOf(GlyphRuns.key(0, 1, 1)),
    )
    // 그림: 줄 R 에만 흰 점 (조각의 글자 색을 곱한 것은 pixelsOf 가 준다)
    val rowOf = listOf(0, 0, 1, 1, 2, 2)
    fun dots(p: GlyphRuns.Part) = IntArray(p.w * p.h) { i -> if (i / p.w == rowOf[imgOf(p.glyph)]) -1 else 0 }
    val comp = lay?.let { l -> GlyphRuns.compose(l, { p -> dots(p).let { px -> p.tint?.let { t -> GlyphRuns.tint(px, t) } ?: px } }) }
    fun at(o: GlyphRuns.Composite, x: Int, y: Int): Int? = o.argb[y * o.w + x].let { if (it ushr 24 == 0) null else it and 0xFFFFFF }
    c.check("합치기: 투명한 가장자리를 잘라 8×3, 범위 0~8 · 1~4", comp != null && listOf(comp.w, comp.h) == listOf(8, 3) && listOf(comp.left, comp.right, comp.top, comp.bottom) == listOf(0.0, 8.0, 1.0, 4.0))
    c.check("합치기: 줄 0 = 비움·D6497F·F58FB5·비움·F58FB5·F58FB5·비움·비움", comp != null && (0 until 8).map { at(comp, it, 0) } == listOf(null, 0xD6497F, 0xF58FB5, null, 0xF58FB5, 0xF58FB5, null, null))
    c.check("합치기: 줄 1 = 조각 색 그대로 (흰색 = 곱하지 않음)", comp != null && (0 until 8).map { at(comp, it, 1) } == listOf(0xD6497F, 0xFFFFFF, 0xF58FB5, 0xF58FB5, 0xFFFFFF, 0xFFD9E0, 0xFFD9E0, 0xF07A7A))
    c.check("합치기: 줄 2", comp != null && (0 until 8).map { at(comp, it, 2) } == listOf(0xD6497F, 0xFAC5C8, 0xF6F6F9, 0xF6F6F9, 0xFAC5C8, 0xFFFFFF, 0xB7B7BB, 0xF07A7A))

    // 겹치지 않는 묶음·배경 띠는 예전처럼 하나씩
    val plain = GlyphRuns.plan(listOf(ChatSpan("", glyphs = "\uE104\uE104", font = "bg:x"), ChatSpan("abc")), set, cellOf)
    c.check("겹치지 않는 그림 둘은 하나씩 (덮지 않음)", plain.covered.isEmpty() && plain.runs.isEmpty())
    val bar = GlyphRuns.plan(listOf(ChatSpan("", glyphs = "\uE104\uE102\uE104\uE101", font = "bg:x"), ChatSpan("abc")), set, cellOf)
    c.check("겹친 배경 띠 뒤로 한참 당기면(위에 글자를 씀) 합치지 않음", bar.covered.isEmpty() && bar.runs.isEmpty())
    fun item(font: String, cp: Int, bold: Boolean = false) = GlyphRuns.Item(0, font, cp, 1, null, bold)
    val barLay = GlyphRuns.layout(listOf(item("bg:x", 0xE104), item("bg:x", 0xE102), item("bg:x", 0xE104), item("bg:x", 0xE101)), set, cellOf)
    c.check("배경 띠 놓기: 0 과 11 에 그림, 펜 끝 -9", barLay.parts.map { it.x } == listOf(0.0, 11.0) && barLay.end == -9.0 && barLay.right == 31.0 && barLay.overlap)
    // 굵게: 그림마다 +1 옮기고 한 칸 옆에 한 번 더
    val boldLay = GlyphRuns.layout(listOf(item(ui, 0xE5D2, true), item(ui, 0xE010, true), item(ui, 0xE5D2, true)), set, cellOf)
    c.check("굵게: 가로 이동 +1 (그림 3, 빈칸 0)", boldLay.parts.map { it.x } == listOf(0.0, 3.0) && boldLay.end == 6.0)
    val boldComp = GlyphRuns.compose(boldLay, ::dots)
    c.check("굵게: 점마다 두 칸", boldComp != null && boldComp.w == 5 && (0 until 5).map { at(boldComp, it, 0) != null } == listOf(true, true, false, true, true))
    // 촘촘한 그림 (칸 16 을 높이 8 로 = 마인크래프트 한 칸에 화소 둘)
    val fine = GlyphRuns.layout(listOf(item(ui, 0xE700)), set, cellOf)
    val fineComp = GlyphRuns.compose(fine, { p -> IntArray(p.w * p.h) { i -> if (i == p.w * p.h - 1) 0xFFFF0000.toInt() else 0 } })
    c.check(
        "촘촘한 그림: 배율 0.5 → 한 칸에 화소 둘, 오른쪽 아래 점 하나",
        fineComp != null && fine.parts[0].scale == 0.5 && fineComp.w == 1 && fineComp.h == 1 && listOf(fineComp.left, fineComp.right, fineComp.top, fineComp.bottom) == listOf(7.5, 8.0, 7.5, 8.0),
    )
    // 나중 그림이 위에, 반투명은 섞임
    val dummy = g(0, 1, 7)
    val two = GlyphRuns.Layout(
        listOf(GlyphRuns.Part(dummy, 0, 0.0, 0.0, 1.0, 1, 1, null, false), GlyphRuns.Part(dummy, 1, 0.0, 0.0, 1.0, 1, 1, null, false)),
        2.0, 0.0, 1.0, 0.0, 1.0, true,
    )
    val mix = GlyphRuns.compose(two, { p -> intArrayOf(if (p.key == 0L) 0xFFFF0000.toInt() else 0x800000FF.toInt()) })
    c.check("합치기: 반투명 파랑이 빨강 위에 (투명도대로 섞음)", mix != null && mix.argb[0] == 0xFF7F0080.toInt())
    c.check("합치기: 그린 것이 없으면 null", GlyphRuns.compose(two, { null }) == null)

    // 한도 (악의적인 줄): 그림이 4,096개를 넘거나 칸 넓이 합계가 4×1024×1024 를 넘는 묶음은 합치지 않고 하나씩
    fun manyRun(n: Int) = GlyphRuns.plan(listOf(ChatSpan("", glyphs = "\uE5D3\uE011".repeat(n), font = ui)), set, cellOf).covered.size
    c.check("한도: 겹친 그림 4,096개까지는 합치고 4,097개면 하나씩", manyRun(4096) == 8192 && manyRun(4097) == 0)
    val big = PackFonts.FontSet(mapOf("big:x" to mapOf(0xE800 to PackFonts.Glyph("big", 0, 0, 1, 1, 256, 7))), emptyMap(), spaces = mapOf("big:x" to mapOf(0xE013 to -8f)))
    fun bigRun(n: Int) = GlyphRuns.plan(listOf(ChatSpan("", glyphs = ("\uE800" + "\uE013".repeat(32)).repeat(n - 1) + "\uE800", font = "big:x")), big) { GlyphRuns.Cell(256, 256) }.runs.size
    c.check("한도: 큰 그림을 겹친 묶음은 넓이 합계가 넘으면 하나씩 (2개는 합침, 100개는 하나씩)", bigRun(2) == 1 && bigRun(100) == 0)
    fun tinyRun(n: Int) = GlyphRuns.Layout(List(n) { GlyphRuns.Part(dummy, it.toLong(), 0.0, 0.0, 1.0 / 8, 64, 64, null, false) }, 8.0, 0.0, 8.0, 0.0, 8.0, true)
    val opaque = IntArray(64 * 64) { -1 }
    c.check("한도: 넓이 합계가 크면 칸당 화소를 줄여 합침 (10개는 8, 1,000개는 7)", GlyphRuns.compose(tinyRun(10), { opaque })?.w == 64 && GlyphRuns.compose(tinyRun(1000), { opaque })?.w == 56)

    // 화면 차례: 그림이 없는 줄·그림 글자가 하나뿐인 줄은 아무것도 덮지 않는다
    c.check("그림 글자가 하나뿐이면 덮지 않음", GlyphRuns.plan(listOf(ChatSpan("", glyphs = "\uE5D2", font = ui), ChatSpan("abc")), set, cellOf).covered.isEmpty())
    c.check("리소스팩이 없으면 빈 계획", GlyphRuns.plan(icon, null, cellOf).covered.isEmpty())

    // 검토(2026-12-23)에서 더한 것 — 웹 시험과 같은 장면
    // 누르는 동작·설명이 다른 조각은 묶음을 나눈다 (합친 그림은 첫 조각 자리에만 들어가 그 조각의 동작으로 눌린다 — [수락] [거절] 그림 버튼)
    val btn = "\uE5D3\uE011\uE5D2" // 2칸 그림 → -2 → 1칸 그림 (겹침)
    fun acts(spans: List<ChatSpan>) = GlyphRuns.plan(spans, set, cellOf).let { p -> p.covered.size to p.runs.keys.sorted() }
    val accept = ChatClick(ChatClick.Action.RUN_COMMAND, "/accept")
    c.check(
        "누르는 동작이 다른 조각은 따로 (그림 버튼 둘 — 사이의 1칸은 뒤 묶음 앞에)",
        acts(listOf(ChatSpan("", glyphs = btn, font = ui, click = accept), ChatSpan("", glyphs = "\uE000", font = ui), ChatSpan("", glyphs = btn, font = ui, click = ChatClick(ChatClick.Action.RUN_COMMAND, "/deny")))) ==
            (7 to listOf(GlyphRuns.key(0, 1, 0), GlyphRuns.key(2, 1, 0))),
    )
    c.check(
        "동작이 같으면(값이 같은 다른 객체여도) 한 묶음",
        acts(listOf(ChatSpan("", glyphs = btn, font = ui, click = accept), ChatSpan("", glyphs = btn, font = ui, click = ChatClick(ChatClick.Action.RUN_COMMAND, "/accept")))) == (6 to listOf(GlyphRuns.key(0, 1, 0))),
    )
    c.check(
        "설명이 다르면 따로",
        acts(listOf(ChatSpan("", glyphs = btn, font = ui, hover = "A"), ChatSpan("", glyphs = btn, font = ui, hover = "B"))) == (6 to listOf(GlyphRuns.key(0, 1, 0), GlyphRuns.key(1, 1, 0))),
    )
    // 동작이 다른 그림 글자 사이의 빈칸(뒤로 당기기 포함)은 버리지 않고 뒤 묶음의 앞에 — 펜이 게임처럼 이어지게 (3.9.3: 칭호 앞 그림과 [검사장] 사이가 64칸쯤 벌어진 신고 — 그 줄의 뒷부분은 못 봐서 그럴듯한 모양으로 다시 만든 장면).
    // 묶음 앞의 빈칸은 그 묶음에, 끝의 빈칸은 마지막 묶음에. 합친 그림은 첫 그림 글자의 조각에 — 웹 시험과 같은 표·기대값
    val gu = "gap:ui"
    val gapSet = PackFonts.FontSet(
        fonts = mapOf(gu to mapOf(0xE5D3 to PackFonts.Glyph("g0", 0, 0, 1, 1, 16, 6), 0xE5D2 to PackFonts.Glyph("g1", 0, 0, 1, 1, 16, 6))),
        images = emptyMap(),
        spaces = mapOf(gu to mapOf(0xE000 to 1f, 0xE002 to 4f, 0xE003 to 8f, 0xE006 to 64f, 0xE011 to -2f, 0xE013 to -8f, 0xE016 to -64f)),
    )
    val gapCell = { gl: PackFonts.Glyph -> if (gl.image == "g0") GlyphRuns.Cell(2, 16) else GlyphRuns.Cell(1, 16) }
    fun gplan(spans: List<ChatSpan>) = GlyphRuns.plan(spans, gapSet, gapCell)
    val tp = gplan(listOf(ChatSpan("", glyphs = btn, font = gu, hover = "칭호"), ChatSpan("", glyphs = "\uE013\uE003\uE002\uE016", font = gu), ChatSpan("", glyphs = "\uE006" + btn, font = gu, hover = "검사장")))
    val t1 = tp.runs[GlyphRuns.key(0, 1, 0)]
    val t2 = tp.runs[GlyphRuns.key(2, 1, 1)]
    c.check(
        "사이의 빈칸은 뒤 묶음 앞에: 둘째 그림이 게임처럼 펜 7 (첫 묶음 끝 3 + 둘째의 왼쪽 여백 4)",
        tp.runs.keys.sorted() == listOf(GlyphRuns.key(0, 1, 0), GlyphRuns.key(2, 1, 1)) && tp.covered.size == 11 && t1?.end == 3.0 && t2?.left == 4.0,
    )
    val lead = gplan(listOf(ChatSpan("x"), ChatSpan("", glyphs = "\uE000\uE000", font = gu), ChatSpan("", glyphs = btn, font = gu, click = accept)))
    c.check("앞의 빈칸은 동작이 달라도 그 묶음에 — 합친 그림은 첫 그림 글자의 조각(누르는 조각)에, 왼쪽 여백 2", lead.runs.keys == setOf(GlyphRuns.key(2, 1, 0)) && lead.runs[GlyphRuns.key(2, 1, 0)]?.left == 2.0)
    val tail = gplan(listOf(ChatSpan("", glyphs = btn, font = gu, hover = "A"), ChatSpan("", glyphs = "\uE002", font = gu), ChatSpan("이름")))
    c.check("끝의 빈칸은 동작이 달라도 마지막 묶음에 (펜 끝 3 + 4)", tail.runs[GlyphRuns.key(0, 1, 0)]?.end == 7.0)
    c.check(
        "끝의 뒤로 당기기도 마지막 묶음에 — 배경 띠 판단은 동작이 같을 때와 같다 (하나씩 그림)",
        GlyphRuns.plan(listOf(ChatSpan("", glyphs = "\uE104\uE102\uE104", font = "bg:x", hover = "x"), ChatSpan("", glyphs = "\uE101", font = "bg:x"), ChatSpan("abc")), set, cellOf).runs.isEmpty(),
    )
    // 앞 묶음과 동작이 같은 빈칸은 앞 묶음에 그대로 (3.9.2 와 같음): 배경 띠(조각 셋을 겹친 띠 → 뒤로 당김) 다음에 설명이 다른 그림이 와도 띠는 예전처럼 하나씩(배경이라 뺌)
    c.check(
        "앞 묶음과 동작이 같은 끝 빈칸은 앞 묶음에 — 배경 띠는 그대로 하나씩, 뒤의 다른 그림만 합침",
        GlyphRuns.plan(listOf(ChatSpan("", glyphs = "\uE104\uE102\uE104\uE101", font = "bg:x", hover = "x"), ChatSpan("", glyphs = "\uE104\uE102\uE104", font = "bg:x", hover = "y"), ChatSpan("abc")), set, cellOf).runs.keys ==
            setOf(GlyphRuns.key(1, 1, 0)),
    )
    // 숨기는 긴 꽉 찬 띠(도스온라인의 장착 칭호)는 묶음 안에서도 자리를 차지하지 않는다 (3.9.4: '법봉이' 칭호 102×17 h8 이 숨으면서 토끼 그림과 [검사장] 사이에
    // 그 폭만큼 빈칸이 남은 신고 — 사용자가 보낸 줄 데이터의 모양 그대로). 배경 띠(뒤로 당겨 그 위에 그림)는 예전처럼 펜을 옮긴다. 웹 시험과 같은 표·기대값
    val tu = "title:ui"
    val titleSet = PackFonts.FontSet(
        fonts = mapOf(
            tu to mapOf(
                0xE5D2 to PackFonts.Glyph("t0", 0, 0, 1, 1, 16, 6), 0xE700 to PackFonts.Glyph("t3", 0, 0, 1, 1, 8, 7),
                0xE800 to PackFonts.Glyph("t4", 0, 0, 1, 1, 8, 7), 0xE801 to PackFonts.Glyph("t5", 0, 0, 1, 1, 8, 7), 0xE802 to PackFonts.Glyph("t6", 0, 0, 1, 1, -60, 0),
                0xE803 to PackFonts.Glyph("t7", 0, 0, 1, 1, 8, 7), 0xE804 to PackFonts.Glyph("t8", 0, 0, 1, 1, 8, 7),
            ),
            PackFonts.DEFAULT_FONT to mapOf(0xE483 to PackFonts.Glyph("t1", 0, 0, 1, 1, 8, 7), 0xE145 to PackFonts.Glyph("t2", 0, 0, 1, 1, 8, 7)),
        ),
        images = emptyMap(),
        spaces = mapOf(
            tu to mapOf(
                0xE000 to 0f, 0xE002 to 4f, 0xE003 to 8f, 0xE011 to -2f, 0xE013 to -8f, 0xE014 to -41f, 0xE015 to -20f, 0xE016 to -5f, 0xE017 to -30f, 0xE018 to -31f,
                0xE019 to -61f, 0xE01A to -122f, 0xE01B to -70f, 0xE01C to -71f, 0xE01D to -9f, 0xE01E to 1f, 0xE01F to -1f, 0xE020 to -3f, 0xE021 to -26f,
            ),
        ),
    )
    // 앱처럼: 가로가 세로의 5배를 넘고 꽉 찬 그림 = 띠 (이 표의 그림은 모두 꽉 찼다고 침)
    val titleCell = { gl: PackFonts.Glyph ->
        val (w, h) = when (gl.image) {
            "t1" -> 102 to 17
            "t2" -> 59 to 17
            "t3" -> 60 to 8
            "t4" -> 8 to 8
            "t5" -> 5 to 8
            "t6" -> 1 to 1
            "t7" -> 4 to 8
            "t8" -> 28 to 8
            else -> 1 to 16
        }
        GlyphRuns.Cell(w, h, w > h * 5)
    }
    val info = ChatClick(ChatClick.Action.SUGGEST_COMMAND, "/정보 x")
    fun ts(t: String = "", g: String? = null, f: String? = null, color: Int? = null) = ChatSpan(t, color = color, click = info, hover = "전송: x", glyphs = g, font = f)
    val title = GlyphRuns.plan(
        listOf(ts(g = "\uE5D2\uE011\uE5D2", f = tu, color = 0x1B1F24), ts(g = "\uE013\uE003\uE002", f = tu), ts(g = "\uE483", color = 0xFFFFFF), ts(" "), ts(g = "\uE145", color = 0xFFFFFF), ts("김연수")),
        titleSet, titleCell,
    )
    val tl = title.runs[GlyphRuns.key(0, 1, 0)]
    c.check(
        "숨는 칭호는 묶음에서 자리도 차지하지 않음: 점 둘(0·0) 뒤 펜 6 에서 끝 (예전 55 — 칭호 폭 49 만큼 빈칸)",
        tl != null && tl.parts.map { it.x } == listOf(0.0, 0.0) && tl.right == 1.0 && tl.end == 6.0,
    )
    c.check("그 뒤의 [검사장] 배지는 따로 하나씩 (보통 글자 빈칸이 묶음을 끊음)", title.runs.keys == setOf(GlyphRuns.key(0, 1, 0)) && GlyphRuns.key(4, 1, 0) !in title.covered)
    val under = GlyphRuns.layout(
        listOf(0xE700, 0xE014, 0xE015, 0xE5D2, 0xE011, 0xE5D2).mapIndexed { i, cp -> GlyphRuns.Item(GlyphRuns.key(0, 1, i), tu, cp, 1, null, false) },
        titleSet, titleCell,
    )
    c.check("배경 띠(그 폭을 뒤로 당겨 위에 그림)는 펜을 옮긴다: 위의 점 둘이 띠 자리 0 에", under.parts.map { it.x } == listOf(0.0, 0.0) && under.left == 0.0 && under.end == 2.0)
    // 숨긴 띠의 자리는 아무것도 쓰지 않는 곳만 뺀다 (3.9.4 마지막 검토 두 번) — 웹 시험과 같은 표·기대값
    fun tl(vararg cps: Int) = GlyphRuns.layout(
        cps.mapIndexed { i, cp -> GlyphRuns.Item(GlyphRuns.key(0, 1, i), if (cp == 0xE483) PackFonts.DEFAULT_FONT else tu, cp, 1, null, false) },
        titleSet, titleCell,
    )
    fun xs(lay: GlyphRuns.Layout?) = lay?.parts?.map { it.x }
    fun ps(g: String, f: String? = tu, hover: String? = null) = ChatSpan("", hover = hover, glyphs = g, font = f)
    val back8 = GlyphRuns.plan(listOf(ps("\uE5D2\uE011\uE5D2\uE013\uE003\uE002"), ps("\uE483", null), ps("\uE013"), ChatSpan("abc")), titleSet, titleCell).runs[GlyphRuns.key(0, 1, 0)]
    c.check("칭호 뒤 −8: 칭호 시작(6)에 멈추고 한 장으로 (예전 규칙은 −2 로 당겨 배경으로 보고 점 그림이 깨짐)", xs(back8) == listOf(0.0, 0.0) && back8?.end == 6.0)
    val icon5 = tl(0xE800, 0xE483, 0xE016, 0xE801)
    c.check("그림 + 칭호 + −5 + 그림: 뒤 그림은 앞 그림 바로 뒤(9), 펜 끝 15", xs(icon5) == listOf(0.0, 9.0) && icon5.end == 15.0)
    c.check("여러 조각의 배경 띠 (띠 띠 −122): 둘 다 배경", xs(tl(0xE5D2, 0xE700, 0xE700, 0xE01A, 0xE5D2)) == listOf(0.0, 2.0))
    c.check("0 칸 글자를 지나서 뒤로 당겨도 배경", xs(tl(0xE5D2, 0xE700, 0xE000, 0xE014, 0xE015, 0xE5D2)) == listOf(0.0, 2.0))
    c.check("앞뒤로 섞인 이동(−8 +8 −61)도 배경", xs(tl(0xE5D2, 0xE700, 0xE013, 0xE003, 0xE019, 0xE5D2)) == listOf(0.0, 2.0))
    c.check("띠 가운데로 되돌아와 그린 점: 그 앞의 쓰지 않는 띠 자리는 뺀다 (−31·−30 둘 다 0)", xs(tl(0xE700, 0xE018, 0xE5D2)) == listOf(0.0) && xs(tl(0xE700, 0xE017, 0xE5D2)) == listOf(0.0))
    c.check("높이가 음수인 그림 글자로 뒤로 당겨도 같음 (점이 앞 그림 바로 뒤 2)", xs(tl(0xE5D2, 0xE700, 0xE802, 0xE5D2)) == listOf(0.0, 2.0))
    c.check("팩에 없는 글자는 건너뛰고 본다: 띠 위의 점 0·2·12", xs(tl(0xE5D2, 0xE700, 0xE999, 0xE014, 0xE015, 0xE5D2, 0xE003, 0xE5D2)) == listOf(0.0, 2.0, 12.0))
    val capped = tl(0xE5D2, 0xE700, 0xE5D2, 0xE014, 0xE015)
    c.check("띠 끝의 마개 그림 뒤로 되돌아와 줄이 이어지면 마개는 띠 끝 자리 그대로 (61), 펜 끝 2", xs(capped) == listOf(0.0, 61.0) && capped.end == 2.0)
    c.check("띠 위에 겹쳐 쓴 글의 띄어쓰기는 그대로 (점 0 · +4 · 점 6)", xs(tl(0xE700, 0xE019, 0xE5D2, 0xE002, 0xE5D2)) == listOf(0.0, 6.0))
    val stacked = tl(0xE5D2, 0xE700, 0xE019, 0xE700)
    c.check("겹쳐 놓은 띠 둘도 자리를 차지하지 않음: 펜 끝 2", xs(stacked) == listOf(0.0) && stacked.end == 2.0)
    val s1 = tl(0xE803, 0xE700, 0xE803, 0xE01C, *IntArray(10) { 0xE801 })
    c.check("S1 [마개 띠 마개 −71 글자 10]: 마개 0·66, 글자 0~54, 펜 끝 60", xs(s1) == listOf(0.0, 66.0) + (0 until 10).map { it * 6.0 } && s1.end == 60.0)
    val s2 = tl(0xE700, 0xE800, 0xE01B, 0xE801, 0xE801, 0xE801)
    c.check("S2 [띠 그림 −70 글자 3]: 그림 61, 글자 0·6·12", xs(s2) == listOf(61.0, 0.0, 6.0, 12.0) && s2.end == 18.0)
    c.check(
        "S3 띠 끝에 점으로 찍은 그림: 그림 모양 그대로 [1,2,0,1,2]",
        xs(tl(0xE700, 0xE01F, 0xE01E, 0xE5D2, 0xE01F, 0xE5D2, 0xE01F, 0xE020, 0xE5D2, 0xE01F, 0xE5D2, 0xE01F, 0xE5D2)) == listOf(1.0, 2.0, 0.0, 1.0, 2.0),
    )
    val s3b = GlyphRuns.plan(listOf(ps("\uE5D2\uE011\uE5D2\uE800\uE01D\uE700"), ChatSpan("abc")), titleSet, titleCell).runs[GlyphRuns.key(0, 1, 0)]
    c.check("그림 뒤에 놓인 띠: 한 장으로 [0,0,2], 펜 끝 11", xs(s3b) == listOf(0.0, 0.0, 2.0) && s3b?.end == 11.0)
    fun split(h2: String) = GlyphRuns.plan(listOf(ps("\uE5D2\uE011\uE5D2\uE700", hover = "a"), ps("\uE015\uE5D2\uE011\uE5D2", hover = h2), ChatSpan("abc")), titleSet, titleCell)
    val sameAct = split("a").runs[GlyphRuns.key(0, 1, 0)]
    c.check("설명이 같으면 한 장: 점 0·0·2·2, 펜 끝 4", xs(sameAct) == listOf(0.0, 0.0, 2.0, 2.0) && sameAct?.end == 4.0)
    val splitAct = split("b")
    val r1 = splitAct.runs[GlyphRuns.key(0, 1, 0)]
    val r2 = splitAct.runs[GlyphRuns.key(1, 1, 1)]
    c.check("설명이 달라 나뉘어도 같은 자리: 앞 묶음 끝 + 뒤 묶음의 점 = 2", r1 != null && r2 != null && r1.end + r2.parts[0].x == 2.0 && r1.end + r2.end == 4.0)
    val cross = GlyphRuns.plan(listOf(ps("\uE5D2\uE011\uE5D2\uE700", hover = "a"), ps("\uE014\uE015\uE5D2\uE011\uE5D2", hover = "b"), ChatSpan("abc")), titleSet, titleCell)
    c.check(
        "묶음을 건너는 뒤로 당기기: 앞 묶음 펜 끝 63, 뒤 묶음의 점은 −61",
        cross.runs[GlyphRuns.key(0, 1, 0)]?.end == 63.0 && xs(cross.runs[GlyphRuns.key(1, 1, 2)]) == listOf(-61.0, -61.0),
    )
    // [그림 · 숨긴 칭호 · 배지 −26] + 글(배지 위에 겹쳐 씀): 배경인지는 빼기 전 자리로 본다 — 뺀 자리로 보면 그린 폭만 줄어 배경으로 보이고 하나씩 그려져 그림이 깨진다 (3.9.4 마지막 검토)
    val badge = GlyphRuns.plan(listOf(ps("\uE5D2\uE011\uE5D2\uE002\uE700\uE804\uE021"), ChatSpan("Admin")), titleSet, titleCell).runs[GlyphRuns.key(0, 1, 0)]
    c.check("그림 · 숨긴 칭호 · 글을 겹쳐 쓰는 배지: 한 장으로 (점 0·0, 배지 6, 펜 끝 9)", xs(badge) == listOf(0.0, 0.0, 6.0) && badge?.end == 9.0)
    // 악의적인 줄: 띠와 그림을 번갈아 3만 쌍 (6만 자 — 채팅 한도) — 띠마다 앞의 뺀 자리를 모두 훑으면 몇 초 (검토에서 약 4초, 폰에서는 화면이 멈춤)
    val evil = "\uE700\uE801".repeat(30000)
    val t0 = System.nanoTime()
    val evilPlan = GlyphRuns.plan(listOf(ps(evil)), titleSet, titleCell)
    val evilMs = (System.nanoTime() - t0) / 1_000_000
    c.check("악의적인 줄: 띠와 그림 3만 쌍도 1초 안 (${evilMs}ms)", evilMs < 1000 && evilPlan.covered.size >= 0)
    // 원본 화소 합계가 1024×1024 를 넘는 묶음은 하나씩 (합칠 때 칸 화소를 모두 들고 있어야 한다)
    val srcSet = PackFonts.FontSet(
        mapOf("src:x" to mapOf(0xE900 to PackFonts.Glyph("s0", 0, 0, 1, 1, 8, 7), 0xE901 to PackFonts.Glyph("s1", 0, 0, 1, 1, 8, 7))),
        emptyMap(), spaces = mapOf("src:x" to mapOf(0xE013 to -8f)),
    )
    fun srcRun(g: String) = GlyphRuns.plan(listOf(ChatSpan("", glyphs = g, font = "src:x")), srcSet) { gl -> if (gl.image == "s0") GlyphRuns.Cell(1024, 600) else GlyphRuns.Cell(512, 600) }.runs.size
    c.check("한도: 원본 화소 합계가 1024×1024 를 넘는 묶음은 하나씩 (92만은 합침, 123만은 하나씩)", srcRun("\uE900\uE013\uE901") == 1 && srcRun("\uE900\uE013\uE900") == 0)
    // 그린 범위가 1024×1024 (마인크래프트 단위)를 넘는 묶음은 하나씩 (한 장에 담을 수 없다)
    val boxSet = PackFonts.FontSet(
        mapOf("box:x" to mapOf(0xE920 to PackFonts.Glyph("b", 0, 0, 1, 1, 8, 1007), 0xE921 to PackFonts.Glyph("b", 0, 0, 1, 1, 8, -993))),
        emptyMap(), spaces = mapOf("box:x" to mapOf(0xE930 to 1000f, 0xE931 to -1002f, 0xE932 to 100f, 0xE933 to -102f)),
    )
    fun boxRun(g: String) = GlyphRuns.plan(listOf(ChatSpan("", glyphs = g, font = "box:x")), boxSet) { GlyphRuns.Cell(1, 8) }.runs.size
    c.check(
        "한도: 그린 범위가 1024×1024 를 넘는 묶음은 하나씩 (103×2008 은 합침, 1003×2008 은 하나씩)",
        boxRun("\uE920\uE932\uE921\uE933\uE920\uE932") == 1 && boxRun("\uE920\uE930\uE921\uE931\uE920\uE930") == 0,
    )
    // 줄에 놓는 자리 (글자 크기 배수): 아래 끝은 기준선에서 위아래 2.5배까지 — ascent 가 엉뚱한 그림이 줄 높이를 수천 배로 늘리지 않게
    fun place(left: Double, right: Double, top: Double, bottom: Double, end: Double) =
        GlyphRuns.placement(left, right, top, bottom, end).let { p -> listOf(p.unit, p.left, p.right, p.drop, p.height).map { Math.round(it * 1e6) / 1e6 } }
    c.check("자리: 도스온라인 아이콘 (0~8 · 1~4, 펜 끝 8)", place(0.0, 8.0, 1.0, 4.0, 8.0) == listOf(0.11875, 0.0, 0.0, -0.475, 0.35625))
    c.check("자리: 뒤로 당긴 그림 (왼쪽 여백 음수), 펜 끝까지 오른쪽 여백", place(-2.0, 6.0, 0.0, 8.0, 10.0) == listOf(0.11875, -0.2375, 0.475, 0.0, 0.95))
    c.check("자리: 높은 그림은 2.5배로 줄임", place(0.0, 8.0, -32.0, 8.0, 8.0) == listOf(0.0625, 0.0, 0.0, 0.0, 2.5))
    c.check("자리: 아주 아래(ascent -10000)·아주 위는 2.5배에서 멈춤", place(0.0, 8.0, 10000.0, 10003.0, 8.0)[3] == 2.5 && place(0.0, 8.0, -10003.0, -10000.0, 8.0)[3] == -2.5)
    return c.done()
}
