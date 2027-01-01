import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.Button
import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.Dialog
import kr.jamsuham.core.window.ServerWindow
import kr.jamsuham.core.window.WindowDesk
import kr.jamsuham.core.window.WindowFont
import kr.jamsuham.core.window.WindowReader

/** 서버 창을 게임처럼 그리기 (`harness window`): 글꼴 자료·창 읽기·누르기 판단·놓는 규칙 — 서버 없이. 설계 docs/superpowers/specs/2026-12-29-ingame-windows-design.md */
fun windowTest(): Boolean {
    val c = Checks("window")
    fontChecks(c)
    readChecks(c)
    deskChecks(c)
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

/** 본문 하나짜리 다이얼로그 */
private fun talk(contents: String, more: String = "", width: Int = 300) = dialogOf(
    """{"type":"minecraft:dialog_list","title":"창","dialogs":[]$more,"body":{"type":"minecraft:plain_message","width":$width,"contents":$contents}}""",
)
private fun ServerWindow.text(body: Int = 0) = this.body[body].lines.map { l -> l.joinToString("") { it.text } }
private fun ServerWindow.styleOf(text: String) = body.flatMap { it.lines }.flatten().first { text in it.text }.let { styles[it.style] }
private fun ServerWindow.hover(text: String) = hovers[styleOf(text).hover].map { l -> l.joinToString("") { it.text } }

private fun readChecks(c: Checks) {
    val r = WindowReader.read(talk("""["가",{"text":"나","color":"gold","bold":true,"extra":["다",{"text":"라","bold":false,"color":"#12AB34","font":"test:ui","italic":true,"underlined":true,"strikethrough":true}]},"\n",{"":"마"}]"""))
    val w = r.window
    c.check("제목·폭·줄 (${w.text()})", w.title.plain == "창" && w.body.single().width == 300 && w.text() == listOf("가나다라", "마") && w.why == null)
    c.check("물려받기: 자식은 부모의 색·굵게, 자기 것이 이김", w.styleOf("나").let { it.color == 0xFFAA00 && it.bold } && w.body[0].lines[0].map { it.text } == listOf("가", "나다", "라") &&
        w.styleOf("라").let { it.color == 0x12AB34 && !it.bold && it.italic && it.underline && it.strike && it.font == "test:ui" })
    c.check("목록은 첫 조각이 부모 (첫 조각이 그냥 글이면 물려줄 것이 없음)", w.styleOf("마").let { it.color == null && !it.bold && it.font == null })
    val list = WindowReader.read(talk("""[{"text":"a","color":"red","extra":["b"]},"c",["d",{"text":"e","color":"blue"},"f"]]""")).window
    c.check("목록: [a, b, c] 는 b·c 가 a 의 모양을 물려받음", list.body[0].lines[0].map { it.text to list.styles[it.style].color } == listOf("abcd" to 0xFF5555, "e" to 0x5555FF, "f" to 0xFF5555))
    c.check("첫 조각이 목록이어도 그 첫 조각이 나머지의 부모", WindowReader.read(talk("""[[{"text":"a","color":"red"},"b"],"c"]""")).window.let { it.text() == listOf("abc") && it.styles.single().color == 0xFF5555 })
    c.check("같은 모양은 표에 한 번 (${list.styles.size})", list.styles.size == 2)

    val legacy = WindowReader.read(talk("""{"text":"가§c§l나§a다§r라§k마§x바§","bold":true,"color":"gold"}""")).window
    c.check("§ 코드: 색은 꾸밈을 풀고 §r 은 그 조각의 모양으로, 모르는 코드와 끝의 § 는 지움 (${legacy.text()})", legacy.text() == listOf("가나다라마바") &&
        legacy.styleOf("나").let { it.color == 0xFF5555 && it.bold } && legacy.styleOf("다").let { it.color == 0x55FF55 && !it.bold } && legacy.styleOf("라").let { it.color == 0xFFAA00 && it.bold })
    c.check("빈 글은 줄이 없고, 끝의 줄바꿈은 빈 줄 하나", WindowReader.read(talk("\"\"")).window.body[0].lines.isEmpty() && WindowReader.read(talk("\"a\\n\"")).window.text() == listOf("a", "") && WindowReader.read(talk("\"\\n\\na\"")).window.text() == listOf("", "", "a"))
    val shadow = WindowReader.read(talk("""["",{"text":"가","shadow_color":0},{"text":"나","shadow_color":[0.9999,0.5,0.0001,0.5]},"다",{"text":"라","font":"minecraft:default"},{"text":"마","font":"uniform"}]""")).window
    c.check("그림자 색: 정수, 네 실수(빨강·초록·파랑·진하기)", shadow.styleOf("가").shadow == 0 && shadow.styleOf("나").shadow == 0x7FFE7F00 && shadow.styleOf("다").shadow == null)
    c.check("글꼴 이름: 기본은 null, minecraft: 를 붙임", shadow.styleOf("라").font == null && shadow.styleOf("마").font == "minecraft:uniform")
    c.check("번역 글: 표에 있으면 그 글, 없으면 fallback, 그것도 없으면 이름", WindowReader.read(talk("""[{"translate":"chat.type.text","with":["a",{"text":"b","color":"red"}]},"\n",{"translate":"no.such","fallback":"대신 %s %%","with":["x"]},"\n",{"translate":"no.such"}]""")).window.let {
        it.text() == listOf("<a> b", "대신 x %", "no.such") && it.styleOf("b").color == 0xFF5555 })

    val p = WindowReader.read(talk("""["",
        {"text":"\ue001","font":"test:ui","click_event":{"action":"custom","id":"t:x","payload":{"a":"1|buy:7"}},"hover_event":{"action":"show_text","value":["첫 줄\n",{"text":"둘째","color":"red","click_event":{"action":"custom","id":"t:x","payload":{"a":"1|buy:7"}},"hover_event":{"action":"show_text","value":"속"}}]}},
        {"text":"\ue002","click_event":{"action":"custom","id":"t:x","payload":{"a":"1|buy:7"}}},
        {"text":"쪽","click_event":{"action":"change_page","page":2}},
        {"text":"옛","clickEvent":{"action":"run_command","command":"/a"},"hoverEvent":{"action":"show_text","contents":"옛 설명"}},
        {"text":"칸","click_event":{"action":"custom","id":"t:x","payload":{"a":"1|buy:8"}},"hover_event":{"action":"show_item","id":"minecraft:paper","components":{"minecraft:custom_name":{"text":"럭키박스","color":"gold"},"minecraft:lore":["설명",{"text":"희게","color":"white","italic":false}]}}},
        {"text":"돌","hover_event":{"action":"show_item","id":"minecraft:stone"}}]"""))
    val pw = p.window
    c.check("누르는 번호: 같은 동작은 한 번, 뜻 없는 동작은 없음, 예전 이름도", pw.styleOf("\ue001").press == 0 && pw.styleOf("\ue002").press == 0 && pw.styleOf("쪽").press == -1 && pw.styleOf("옛").press == 1 && pw.styleOf("칸").press == 2 && p.targets.take(3).size == 3)
    c.check("설명: 글은 줄과 색 그대로", pw.hover("\ue001") == listOf("첫 줄", "둘째") && pw.hovers[pw.styleOf("\ue001").hover][1].single().let { pw.styles[it.style].color } == 0xFF5555 && pw.styleOf("\ue002").hover == -1 && pw.hover("옛") == listOf("옛 설명"))
    c.check("설명: 아이템은 이름과 설명 줄 (게임처럼 이름은 기울임, 설명은 보라 기울임이 처음 값)", pw.hover("칸") == listOf("럭키박스", "설명", "희게") && pw.hovers[pw.styleOf("칸").hover].map { l -> pw.styles[l.single().style] }.let {
        it[0].color == 0xFFAA00 && it[0].italic && it[1].color == 0xAA00AA && it[1].italic && it[2].color == 0xFFFFFF && !it[2].italic } && pw.hover("돌") == listOf("돌"))
    c.check("설명 안의 누르기는 없음", pw.hovers.flatten().flatten().all { pw.styles[it.style].let { s -> s.press == -1 && s.hover == -1 } })

    val item = WindowReader.read(dialogOf("""{"type":"minecraft:notice","title":"t","body":[{"type":"minecraft:item","item":{"id":"minecraft:diamond","components":{"minecraft:item_name":"보석"}},"description":{"contents":"반짝임","width":120}},{"type":"minecraft:item","item":{"id":"minecraft:stone"}},{"type":"minecraft:plain_message","contents":"끝"}]}""")).window
    c.check("아이템 본문은 이름과 설명 글 (${item.body.map { b -> b.width to b.lines.map { l -> l.joinToString("") { it.text } } }})", item.text(0) == listOf("보석", "반짝임") && item.body[0].width == 120 && item.text(1) == listOf("돌") && item.body[1].width == 200 && item.text(2) == listOf("끝"))
    c.check("알림 창의 단추는 닫기 자리에", item.exit != null && item.buttons.isEmpty())

    val multi = WindowReader.read(dialogOf("""{"type":"minecraft:multi_action","title":"t","columns":3,"can_close_with_escape":false,"body":{"type":"minecraft:plain_message","contents":{"text":"눌러","click_event":{"action":"custom","id":"t:b"}}},
        "actions":[{"label":{"text":"하나","color":"red"},"width":100,"tooltip":"도움말","action":{"type":"minecraft:run_command","command":"/a"}},{"label":"둘","action":{"type":"minecraft:custom","id":"t:c"}}],"exit_action":{"label":"닫기","width":80}}"""))
    val mw = multi.window
    c.check("진짜 단추: 이름·폭·줄 수·설명, 번호는 본문 다음부터", mw.columns == 3 && mw.buttons.map { Triple(it.label.plain, it.width, it.press) } == listOf(Triple("하나", 100, 1), Triple("둘", 150, 2)) && mw.buttons[0].label.spans[0].color == 0xFF5555 &&
        mw.hovers[mw.buttons[0].hover].single().single().text == "도움말" && mw.buttons[1].hover == -1)
    c.check("닫기 단추와 닫을 수 있는지", mw.exit?.let { it.label.plain == "닫기" && it.width == 80 && it.press == 3 } == true && !mw.canClose && w.canClose && multi.targets.size == 4 && multi.targets[1].widget is Button && multi.targets[0].widget == null)
    val yn = WindowReader.read(dialogOf("""{"type":"minecraft:confirmation","title":"t","yes":{"label":"예"},"no":{"label":"아니요"}}""")).window
    c.check("예·아니요는 한 줄에 둘", yn.columns == 2 && yn.buttons.map { it.label.plain } == listOf("예", "아니요") && yn.exit == null)

    fun why(d: Dialog) = WindowReader.read(d).window.let { if (it.body.isEmpty() && it.styles.isEmpty() && it.hovers.isEmpty()) it.why else "내용이 남음" }
    c.check("입력칸이 있으면 그리지 않음", why(dialogOf("""{"type":"minecraft:notice","title":"t","body":{"type":"minecraft:plain_message","contents":"글"},"inputs":[{"type":"minecraft:text","key":"k","label":"이름"}]}""")) == "input")
    val many = { n: Int, one: (Int) -> String -> talk((0 until n).joinToString(",", "[\"\",", "]", transform = one)) }
    c.check("한도: 줄 200", WindowReader.read(talk("\"" + "a\\n".repeat(199) + "\"")).window.why == null && why(talk("\"" + "a\\n".repeat(200) + "\"")) == "big")
    c.check("한도: 글자 20,000", WindowReader.read(talk("\"" + "a".repeat(20_000) + "\"")).window.why == null && why(talk("\"" + "a".repeat(20_001) + "\"")) == "big")
    c.check("한도: 누름 200", WindowReader.read(many(200) { """{"text":"b","click_event":{"action":"custom","id":"t:x","payload":{"n":$it}}}""" }).let { it.window.why == null && it.targets.size == 200 } &&
        why(many(201) { """{"text":"b","click_event":{"action":"custom","id":"t:x","payload":{"n":$it}}}""" }) == "big")
    c.check("한도: 모양 2,000", WindowReader.read(many(1_999) { """{"text":"b","color":"#${"%06x".format(it)}"}""" }).window.why == null && why(many(2_001) { """{"text":"b","color":"#${"%06x".format(it)}"}""" }) == "big")
    c.check("한도: 설명은 200개·하나에 2,000자까지만 (나머지는 설명 없이)", WindowReader.read(many(205) { """{"text":"b","hover_event":{"action":"show_text","value":"${if (it == 0) "가".repeat(3_000) else "$it"}"}}""" }).window.let {
        it.why == null && it.hovers.size == 200 && it.hovers[0].single().single().text.length == 2_000 })
    var deep = "\"끝\""
    repeat(100) { deep = """{"text":"a","extra":[$deep]}""" }
    val t0 = System.nanoTime()
    c.check("한도: 깊이 48, 조각 20,000", why(talk(deep)) == "big" && WindowReader.read(many(19_000) { "{\"text\":\"\"}" }).window.why == null && why(many(20_001) { "{\"text\":\"\"}" }) == "big" && why(many(50_000) { "{\"text\":\"가\"}" }) == "big")
    val huge = many(15_000) { """{"text":"b","click_event":{"action":"custom","id":"t:x","payload":{"n":"${"z".repeat(50)}"}},"hover_event":{"action":"show_text","value":"${"설".repeat(50)}"}}""" }
    val hw = WindowReader.read(huge).window
    var bomb = """{"translate":"no.such","fallback":"%1\u0024s%1\u0024s%1\u0024s%1\u0024s%1\u0024s%1\u0024s%1\u0024s%1\u0024s","with":["a"]}"""
    repeat(9) { bomb = """{"translate":"no.such","fallback":"%1\u0024s%1\u0024s%1\u0024s%1\u0024s%1\u0024s%1\u0024s%1\u0024s%1\u0024s","with":[$bomb]}""" }
    val bw = why(talk(bomb))
    val ms = (System.nanoTime() - t0) / 1_000_000
    c.check("악의적인 창도 1초 안 (${ms}ms, $bw)", ms < 1_000 && hw.why == null && hw.body[0].lines[0].size == 1 && bw == "big")
}

private fun deskChecks(c: Checks) {
    fun piece(text: String, payload: String, hover: String? = null) = """{"text":"$text","click_event":{"action":"custom","id":"t:x","payload":{"a":"$payload"}}${hover?.let { ""","hover_event":{"action":"show_text","value":"$it"}""" } ?: ""}}"""
    fun win(vararg p: String) = WindowReader.read(talk(p.joinToString(",", "[\"\",", "]")))
    fun sent(f: WindowDesk.Found) = ((f.target?.spec?.tag?.get("action") as? com.viaversion.nbt.tag.CompoundTag)?.get("payload") as? com.viaversion.nbt.tag.CompoundTag)?.getString("a")

    val d = WindowDesk()
    c.check("열기 전에는 닫힘", d.find(1, 1, 0, 0).result == "closed")
    val a = d.open(win(piece("상품", "5|buy:1", "첫째"), piece("취소", "5|cancel")), 0)
    c.check("처음 rev 는 1", a.rev == 1 && a.id > 0)
    c.check("번호만 오르면 달라진 것이 없음", d.refresh(win(piece("상품", "6|buy:1", "첫째"), piece("취소", "6|cancel")), 450) == null)
    c.check("누르면 가장 새 번호로 나감", d.find(a.id, 1, 0, 500).let { it.result == "sent" && sent(it) == "6|buy:1" } && sent(d.find(a.id, 1, 1, 500)) == "6|cancel")
    c.check("없는 번호는 바뀐 것으로", d.find(a.id, 1, 2, 500).result == "changed" && d.find(a.id, 1, -1, 500).result == "changed" && d.find(a.id, 7, 0, 500).result == "changed")
    val b = d.refresh(win(piece("새것", "7|buy:9", "새로"), piece("상품", "7|buy:1", "첫째"), piece("취소", "7|cancel")), 900)
    c.check("상품이 밀리면 rev 가 오르고, 예전 화면에서 누른 것은 같은 상품", b?.rev == 2 && b.id == a.id && sent(d.find(a.id, 1, 0, 1_000)) == "7|buy:1" && sent(d.find(a.id, 1, 1, 1_000)) == "7|cancel" && sent(d.find(a.id, 2, 0, 1_000)) == "7|buy:9")
    d.refresh(win(piece("새것", "8|buy:9", "새로"), piece("취소", "8|cancel")), 1_350)
    c.check("그 상품이 없으면 누르지 않음", d.find(a.id, 1, 0, 1_400).result == "changed" && d.find(a.id, 2, 1, 1_400).result == "changed" && sent(d.find(a.id, 1, 1, 1_400)) == "8|cancel")
    c.check("지난 화면은 바뀐 뒤 3초까지", sent(d.find(a.id, 2, 2, 4_350)) == "8|cancel" && d.find(a.id, 2, 2, 4_351).result == "changed" && sent(d.find(a.id, 3, 1, 9_999_999)) == "8|cancel")
    val price = d.refresh(win(piece("새것", "9|buy:9", "새로 200P"), piece("취소", "9|cancel")), 10_000_000)
    c.check("설명(값)이 바뀌면 같은 상품이어도 누르지 않음", price?.rev == 4 && d.find(a.id, 3, 0, 10_000_001).result == "changed")
    c.check("다른 창 번호는 닫힘", d.find(a.id + 1, 4, 0, 10_000_001).result == "closed" && d.find(a.id - 1, 4, 0, 10_000_001).result == "closed")
    d.close()
    c.check("닫은 뒤에는 닫힘", d.find(a.id, 4, 0, 10_000_002).result == "closed")
    val e = d.open(win(piece("x", "1|1")), 20_000_000)
    c.check("새 창은 새 번호, 예전 창의 누르기는 닫힘", e.id != a.id && e.rev == 1 && d.find(a.id, 4, 0, 20_000_001).result == "closed")
    c.check("서로 다른 곳의 창 번호도 겹치지 않음", WindowDesk().open(win("\"a\""), 0).id != e.id)

    val n = WindowDesk()
    val n1 = n.open(win(piece("\ue001", "3|slot|101")), 0)
    val n2 = n.refresh(win(piece("\ue001", "4|slot|102")), 450)
    c.check("이름 없는 단추의 값이 바뀌면 (보이는 것은 같아도) rev 가 오르고 누르지 않음", n2?.rev == 2 && n.find(n1.id, 1, 0, 500).result == "changed" && sent(n.find(n1.id, 2, 0, 500)) == "4|slot|102")
    val k = WindowDesk()
    val k1 = k.open(win(piece("\ue001", "1|buy"), piece("\ue001", "2|buy")), 0)
    val k2 = k.refresh(win(piece("\ue001", "2|buy"), piece("\ue001", "3|buy")), 450)
    c.check("창 안의 앞 번호가 서로 다르면 차례 번호가 아니라 상품 번호다", k2?.rev == 2 && k.find(k1.id, 1, 0, 500).result == "changed" && sent(k.find(k1.id, 1, 1, 500)) == "2|buy")
    val m = WindowDesk()
    val m1 = m.open(win(piece("\ue001", "1|a"), piece("\ue002", "1|b"), piece("\ue003", "1|c")), 0)
    m.refresh(win(piece("\ue001", "2|a"), piece("\ue003", "2|c")), 450)
    c.check("이름 없는 단추는 차례로 붙인 이름(버튼 3)이 밀려도 같은 것으로", sent(m.find(m1.id, 1, 2, 500)) == "2|c" && m.find(m1.id, 1, 1, 500).result == "changed")
    val g = WindowDesk()
    fun act(cmd: String) = WindowReader.read(dialogOf("""{"type":"minecraft:multi_action","title":"t","actions":[{"label":"가기","action":{"type":"minecraft:run_command","command":"$cmd"}}],"exit_action":{"label":"닫기"}}"""))
    val g1 = g.open(act("/a"), 0)
    c.check("진짜 단추도 같은 규칙", g.find(g1.id, 1, 0, 1).let { it.result == "sent" && it.target?.widget is Button } && g.refresh(act("/a"), 1) == null && g.refresh(act("/b"), 2)?.rev == 2 && g.find(g1.id, 1, 0, 3).result == "changed" && g.find(g1.id, 1, 1, 3).result == "sent")
}
