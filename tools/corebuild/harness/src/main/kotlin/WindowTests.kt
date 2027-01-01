import kr.jamsuham.core.window.WindowFont

/** 서버 창을 게임처럼 그리기 (`harness window`): 글꼴 자료·창 읽기·누르기 판단·놓는 규칙 — 서버 없이. 설계 docs/superpowers/specs/2026-12-29-ingame-windows-design.md */
fun windowTest(): Boolean {
    val c = Checks("window")
    fontChecks(c)
    return c.done()
}

private fun fontChecks(c: Checks) {
    fun adv(s: String) = WindowFont.letter(s.codePointAt(0))?.advance
    fun shape(s: String) = WindowFont.letter(s.codePointAt(0))!!.let { l -> l.rows.map { r -> (l.w - 1 downTo 0).joinToString("") { if (r shr it and 1 == 1) "#" else "." } } }

    val wide = mapOf("A" to 6f, "i" to 2f, "l" to 3f, "t" to 4f, "f" to 5f, "@" to 7f, " " to 4f, "\u200c" to 0f, "!" to 2f, "가" to 8f, "힣" to 8f, "ㄱ" to 9f, "あ" to 9f, "漢" to 9f, "豈" to 9f, "Ａ" to 9f, "é" to 6f, "Ж" to 8f)
    val got = wide.mapValues { adv(it.key) }
    c.check("글자의 이동 폭이 게임과 같음 (다른 것: ${got.filter { wide[it.key] != it.value }})", got == wide)
    c.check("굵게: 게임 글꼴 그림의 글자는 1칸, Unifont 글자는 반 칸", WindowFont.letter('A'.code)!!.bold == 1f && WindowFont.letter('가'.code)!!.bold == 0.5f)
    val ascii = (33..126).map { WindowFont.letter(it)!! }
    c.check("직접 찍은 94자: 그림 폭 = 이동 폭 - 1, 여덟 줄, 빈 것 없음", ascii.all { it.w == it.advance.toInt() - 1 && it.rows.size == 8 && it.rows.any { r -> r != 0 } && it.sx == 1f && it.sy == 1f })
    c.check("직접 찍은 94자가 모두 다르게 생김", (33..126).map { shape(it.toChar().toString()) }.toSet().size == 94)
    c.check("T 의 모양", shape("T") == listOf("#####", "..#..", "..#..", "..#..", "..#..", "..#..", "..#..", "....."))
    val ga = WindowFont.letter('가'.code)!!
    c.check("한글은 Unifont 모양 (반 칸 크기, 16줄)", ga.sx == 0.5f && ga.sy == 0.5f && ga.rows.size == 16 && ga.rows.count { it != 0 } > 8)
    val e = WindowFont.letter('é'.code)!!
    c.check("게임 그림에 있지만 찍지 않은 글자는 Unifont 모양을 그 폭 안에 (${e.dx} + ${e.w}×${e.sx} ≤ ${e.advance - 1})", e.rows.isNotEmpty() && e.dx >= 0 && e.dx + e.w * e.sx <= e.advance - 1 + 0.001f)
    c.check("한자는 모양 없이 폭만 (기기 글꼴로 그린다)", WindowFont.letter('漢'.code)!!.let { it.device && it.rows.isEmpty() } && !ga.device)
    c.check("그림 문자도 앎: 게임 그림에 있는 불 ${adv("\uD83D\uDD25")}, Unifont 의 웃는 얼굴 ${adv("\uD83D\uDE00")}", adv("\uD83D\uDD25") == 7f && adv("\uD83D\uDE00") == 8f)
    c.check("게임에도 없는 글자는 네모 (6칸)", WindowFont.letter(0xE123) === WindowFont.MISSING && WindowFont.letter(0xFFFE) === WindowFont.MISSING && WindowFont.MISSING.advance == 6f)
    c.check("우리가 모르는 글자는 모른다고 함", WindowFont.letter(0x12000) == null && WindowFont.letter(0x20000) == null)
    c.check("대리 글자 반쪽·음수는 네모", WindowFont.letter(0xD800) === WindowFont.MISSING && WindowFont.letter(-1) === WindowFont.MISSING)
}
