import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.Button
import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.Dialog
import kr.jamsuham.core.pack.PackFonts
import kr.jamsuham.core.text.ChatText
import kr.jamsuham.core.window.Cell
import kr.jamsuham.core.window.Placed
import kr.jamsuham.core.window.ServerWindow
import kr.jamsuham.core.window.WindowAim
import kr.jamsuham.core.window.WindowBody
import kr.jamsuham.core.window.WindowDesk
import kr.jamsuham.core.window.WindowFont
import kr.jamsuham.core.window.WindowLayout
import kr.jamsuham.core.window.WindowPiece
import kr.jamsuham.core.window.WindowReader
import kr.jamsuham.core.window.WindowReading
import kr.jamsuham.core.window.WindowStyle
import kr.jamsuham.core.window.WindowZoom

/** 서버 창을 게임처럼 그리기 (`harness window`): 글꼴 자료·창 읽기·누르기 판단·놓는 규칙 — 서버 없이. 설계 docs/superpowers/specs/2026-12-29-ingame-windows-design.md */
fun windowTest(): Boolean {
    val c = Checks("window")
    fontChecks(c)
    readChecks(c)
    deskChecks(c)
    layoutChecks(c)
    zoomChecks(c)
    aimChecks(c)
    windowWireChecks(c)
    windowFeedChecks(c)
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
    c.check("빈 글은 줄이 없고, 끝의 줄바꿈은 빈 줄 하나", WindowReader.read(dialogOf("""{"type":"minecraft:dialog_list","title":"창","dialogs":[],"body":[{"type":"minecraft:plain_message","contents":""},{"type":"minecraft:plain_message","contents":"a"}]}""")).window.body[0].lines.isEmpty() && WindowReader.read(talk("\"a\\n\"")).window.text() == listOf("a", "") && WindowReader.read(talk("\"\\n\\na\"")).window.text() == listOf("", "", "a"))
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
    val yn = WindowReader.read(dialogOf("""{"type":"minecraft:confirmation","title":"t","body":{"type":"minecraft:plain_message","contents":"할까요?"},"yes":{"label":"예"},"no":{"label":"아니요"}}""")).window
    c.check("예·아니요는 한 줄에 둘", yn.columns == 2 && yn.buttons.map { it.label.plain } == listOf("예", "아니요") && yn.exit == null)

    fun why(d: Dialog) = WindowReader.read(d).window.let { if (it.body.isEmpty() && it.styles.isEmpty() && it.hovers.isEmpty()) it.why else "내용이 남음" }
    c.check("입력칸이 있으면 그리지 않음", why(dialogOf("""{"type":"minecraft:notice","title":"t","body":{"type":"minecraft:plain_message","contents":"글"},"inputs":[{"type":"minecraft:text","key":"k","label":"이름"}]}""")) == "input")
    c.check("본문이 비었으면(단추만 있는 창) 그리지 않음 — 까만 빈 화면이 된다", why(dialogOf("""{"type":"minecraft:confirmation","title":"t","yes":{"label":"예"},"no":{"label":"아니요"}}""")) == "empty" &&
        why(talk("\"  \\n \"")) == "empty" && listOf("\"  \\n .\"", """[" ",{"text":"글","color":"red"}]""").all { WindowReader.read(talk(it)).window.why == null })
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
    c.check("한도: 깊이 48, 조각 20,000", why(talk(deep)) == "big" && WindowReader.read(many(19_000) { "{\"text\":\"${if (it == 0) "가" else ""}\"}" }).window.why == null && why(many(20_001) { "{\"text\":\"\"}" }) == "big" && why(many(50_000) { "{\"text\":\"가\"}" }) == "big")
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
    c.check("다른 창 번호는 바뀜", d.find(a.id + 1, 4, 0, 10_000_001).result == "changed" && d.find(a.id - 1, 4, 0, 10_000_001).result == "changed")
    d.close()
    c.check("닫은 뒤에는 닫힘", d.find(a.id, 4, 0, 10_000_002).result == "closed")
    val e = d.open(win(piece("x", "1|1")), 20_000_000)
    c.check("새 창은 새 번호, 예전 창의 누르기는 바뀜", e.id != a.id && e.rev == 1 && d.find(a.id, 4, 0, 20_000_001).result == "changed")
    c.check("서로 다른 곳의 창 번호도 겹치지 않음", WindowDesk().open(win("\"a\""), 0).id != e.id)

    val n = WindowDesk()
    val n1 = n.open(win(piece("\ue001", "3|slot|101"), piece("취소", "3|cancel")), 0)
    val n2 = n.refresh(win(piece("\ue001", "4|slot|102"), piece("취소", "4|cancel")), 450)
    c.check("이름 없는 단추의 값이 바뀌면 (보이는 것은 같아도) rev 가 오르고 누르지 않음", n2?.rev == 2 && n.find(n1.id, 1, 0, 500).result == "changed" && sent(n.find(n1.id, 2, 0, 500)) == "4|slot|102")
    val k = WindowDesk()
    val k1 = k.open(win(piece("\ue001", "1|buy"), piece("\ue001", "2|buy")), 0)
    val k2 = k.refresh(win(piece("\ue001", "2|buy"), piece("\ue001", "3|buy")), 450)
    c.check("창 안의 앞 번호가 서로 다르면 차례 번호가 아니라 상품 번호다", k2?.rev == 2 && k.find(k1.id, 1, 0, 500).result == "changed" && sent(k.find(k1.id, 1, 1, 500)) == "2|buy")
    fun after(a: WindowReading, b: WindowReading, k: Int) = WindowDesk().let { x -> val id = x.open(a, 0).id; x.refresh(b, 450); sent(x.find(id, 1, k, 500)) }
    c.check("앞 번호가 없거나 상품마다 다르면 적힌 글이 달라져도 같은 것은 누름", after(win("\"공지\"", piece("취소", "cancel")), win("\"다른 글\"", piece("취소", "cancel")), 0) == "cancel" &&
        after(win("\"빵 물약\"", piece("\ue001", "1|buy"), piece("\ue002", "2|buy")), win("\"물약 검\"", piece("\ue002", "2|buy"), piece("\ue003", "3|buy")), 1) == "2|buy")
    /** 앞 번호가 차례 번호인 것을 이미 본 연결 */
    fun counted() = WindowDesk().also { it.open(win(piece("x", "1|x")), 0); it.refresh(win(piece("x", "2|x")), 0) }
    val m = counted()
    val m1 = m.open(win(piece("\ue001", "1|a"), piece("\ue002", "1|b"), piece("\ue003", "1|c")), 0)
    m.refresh(win(piece("\ue001", "2|a"), piece("\ue003", "2|c")), 450)
    c.check("이름 없는 단추는 차례로 붙인 이름(버튼 3)이 밀려도 같은 것으로", sent(m.find(m1.id, 1, 2, 500)) == "2|c" && m.find(m1.id, 1, 1, 500).result == "changed")
    // 값이 자리 번호인 서버: 상품이 밀리면 같은 값이 다른 상품이 된다
    val s = counted()
    val s1 = s.open(win("\"럭키박스 \"", piece("\ue001", "5|slot1"), "\"다이아검 \"", piece("\ue002", "5|slot2")), 0)
    s.refresh(win("\"다이아검 \"", piece("\ue002", "6|slot1"), "\"빵 \"", piece("\ue003", "6|slot2")), 450)
    c.check("그림만 있는 단추의 값이 자리 번호면 그림이 같을 때만", s.find(s1.id, 1, 0, 500).result == "changed" && s.find(s1.id, 1, 1, 500).result == "changed" && sent(s.find(s1.id, 2, 0, 500)) == "6|slot1")
    fun drawn(font: String, seq: Int) = win(piece("\ue001", "$seq|slot1").replaceFirst("{", """{"font":"$font","""))
    val o = counted()
    val o1 = o.open(drawn("a:one", 5), 0)
    o.refresh(drawn("a:two", 6), 450)
    c.check("같은 글자여도 글꼴이 다르면 다른 그림", o.find(o1.id, 1, 0, 500).result == "changed")
    fun rows(seq: Int, vararg goods: String) = win(*goods.flatMapIndexed { i, g -> listOf("\"$g \"", piece("[구매]", "$seq|buy$i")) }.toTypedArray())
    val t = counted()
    val t1 = t.open(rows(5, "럭키박스 100P", "다이아검 200P"), 0)
    t.refresh(rows(6, "럭키박스 90P", "다이아검 200P"), 450)
    val t2 = sent(t.find(t1.id, 1, 1, 500))
    t.refresh(rows(7, "다이아검 200P", "빵 300P"), 900)
    c.check("이름이 같은 단추가 여럿이면 창의 나머지도 숫자 말고는 그대로일 때만", t2 == "6|buy1" && t.find(t1.id, 1, 0, 950).result == "changed" && t.find(t1.id, 2, 1, 950).result == "changed")
    fun kids(text: String) = WindowReader.read(dialogOf("""{"type":"minecraft:dialog_list","title":"t","body":{"type":"minecraft:plain_message","contents":"$text"},"dialogs":[${listOf("가", "나").joinToString(",") { """{"type":"minecraft:notice","title":"같은 제목","body":{"type":"minecraft:plain_message","contents":"$it"}}""" }}]}"""))
    val q = WindowDesk()
    val q1 = q.open(kids("글 1"), 0)
    val kids = kids("글 2")
    q.refresh(kids, 450)
    c.check("제목이 같은 자식 창이 둘이면 둘째는 둘째로", q.find(q1.id, 1, 1, 500).target.let { it != null && it === kids.targets[1] } && q.find(q1.id, 1, 0, 500).target === kids.targets[0])

    // 앞 번호가 상품 번호인 서버: 보이는 것은 그대로인데 번호만 바뀐 적이 있어야 차례 번호로 본다
    fun one(goods: String, no: Int) = win("\"$goods \"", piece("[구매]", "$no|buy"), piece("[취소]", "cancel"))
    val p = WindowDesk()
    val p1 = p.open(one("럭키박스", 5), 0)
    c.check("똑같은 창이 다시 온 것은 번호가 오르는지 모르는 것", p.refresh(one("럭키박스", 5), 100) == null)
    p.refresh(one("다이아검", 6), 450)
    val p2 = p.find(p1.id, 1, 0, 500).result to sent(p.find(p1.id, 2, 0, 500))
    p.refresh(one("다이아검", 7), 900)
    p.refresh(one("다이아검 9개", 8), 1_350)
    c.check("앞 번호가 차례 번호인지 아직 모르면 번호가 바뀐 것은 누르지 않음", p2 == "changed" to "6|buy")
    c.check("보이는 것은 그대로인데 번호만 바뀌는 것을 보면 그 뒤로는 차례 번호로", sent(p.find(p1.id, 2, 0, 1_400)) == "8|buy" && sent(p.find(p1.id, 1, 1, 1_400)) == "cancel")
    val z = WindowDesk()
    val z1 = z.open(win(piece("[구매]", "5|buy", "물약 1")), 0)
    z.refresh(win(piece("[구매]", "6|buy", "물약 2")), 450)
    z.refresh(win(piece("[구매]", "7|buy", "물약 2"), "\"다른 글\""), 900)
    c.check("이름이 숫자만 다른 상품으로 바뀐 것도 아직 모르는 것", z.find(z1.id, 2, 0, 950).result == "changed")
    // 수량을 이어서 올릴 때: 답으로 온 창은 번호와 함께 적힌 수와 값(설명)도 달라진다 (쉼표가 생기고 소수점이 없어지기도)
    fun count(n: Int, no: Int) = win("\"럭키박스 ${n}개 ${"%,d".format(n * 960)}P ${listOf("99.5", "100")[n - 1]}%\"", piece("\ue001", "$no|q+1", "1개 늘립니다"), piece("\ue002", "$no|buy", "${n * 960}P로 교환합니다"))
    val w = WindowDesk()
    val w1 = w.open(count(1, 1), 0)
    w.refresh(count(2, 2), 450)
    c.check("적힌 글이 수 말고는 그대로면 차례 번호인지 몰라도 누름 (수량 올리기를 이어서)", sent(w.find(w1.id, 1, 0, 500)) == "2|q+1")
    c.check("그래도 값이 바뀐 [교환]은 누르지 않음", w.find(w1.id, 1, 1, 500).result == "changed")
    // 실제 도스온라인: 창 맨 위의 움직이는 그림 글자가 다시 올 때마다 다음 장으로 바뀐다 (526조각 가운데 하나, 2027-01-02 받아 둔 창으로 확인)
    fun moving(frame: String, seq: Int) = win("\"상점 $frame\"", """{"text":"$frame","font":"a:ui"}""", piece("럭키박스", "$seq|s0"), piece("닫기", "$seq|close"))
    for ((what, frames) in listOf("기본 평면" to listOf("\ue4e9", "\ue4ea"), "15번 평면" to listOf("\udb80\udc01", "\udb80\udc02"))) {
        val x = WindowDesk()
        val x1 = x.open(moving(frames[0], 4), 0)
        x.refresh(moving(frames[1], 5), 450)
        c.check("움직이는 그림만 바뀌며 번호가 오르는 것도 차례 번호 ($what)", sent(x.find(x1.id, 1, 0, 500)) == "5|s0" && sent(x.find(x1.id, 1, 1, 500)) == "5|close")
    }

    // 제목이 같아도 다른 화면이면 새 창 (도스온라인은 제목이 모두 비어 있다)
    val v = counted()
    val v1 = v.open(win(piece("상점", "1|shop"), piece("순위", "1|rank"), piece("닫기", "1|close")), 0)
    v.refresh(win("\"새 글\"", piece("상점", "1|shop"), piece("순위", "1|rank"), piece("닫기", "1|close")), 100)
    val v2 = v.refresh(win(piece("럭키박스", "2|s0"), piece("다이아검", "2|s1"), piece("닫기", "2|close")), 450)
    c.check("누르는 곳이 절반도 안 남으면 다른 화면: 새 번호, 앞 화면의 누르기는 바뀜", v2 != null && v2.id != v1.id && v2.rev == 1 && v.find(v1.id, 1, 2, 500).result == "changed" && sent(v.find(v2.id, 1, 0, 500)) == "2|s0")
    val v3 = v.refresh(win(piece("럭키박스", "3|s0"), piece("다이아검", "3|s1"), piece("닫기", "3|close"), piece("하나 더", "3|q+1"), piece("교환", "3|buy")), 900)
    c.check("누르는 곳이 늘어난 것은 같은 화면, 첫 모습에서 누른 것도 그대로", v3 != null && v3.id == v2?.id && v3.rev == 2 && sent(v.find(v3.id, 1, 0, 950)) == "3|s0")
    val v4 = v.refresh(win("\"글만\""), 1_350)
    c.check("누르는 곳이 없는 글은 같은 화면", v4?.id == v2?.id && v4?.rev == 3)
    val g = WindowDesk()
    fun act(cmd: String) = WindowReader.read(dialogOf("""{"type":"minecraft:multi_action","title":"t","body":{"type":"minecraft:plain_message","contents":"글"},"actions":[{"label":"가기","action":{"type":"minecraft:run_command","command":"$cmd"}}],"exit_action":{"label":"닫기"}}"""))
    val g1 = g.open(act("/a"), 0)
    c.check("진짜 단추도 같은 규칙", g.find(g1.id, 1, 0, 1).let { it.result == "sent" && it.target?.widget is Button } && g.refresh(act("/a"), 1) == null && g.refresh(act("/b"), 2)?.rev == 2 && g.find(g1.id, 1, 0, 3).result == "changed" && g.find(g1.id, 1, 1, 3).result == "sent")
}

// ---- 놓는 규칙 (WindowLayout)

/** 시험용 팩: t:u = 그림 글자와 빈칸, t:p = 기본 글꼴로 이어짐, t:h = 다 못 읽음 */
private val PACK = PackFonts.FontSet(
    mapOf(
        "t:u" to mapOf(
            0xE000 to PackFonts.Glyph("a", 0, 0, 1, 1, 16, 12), // 16×32 그림에서 왼쪽 10줄만 칠해짐
            0xE001 to PackFonts.Glyph("b", 0, 0, 1, 1, 9, 7), // 30×9, 꽉 참
            0xE002 to PackFonts.Glyph("c", 0, 0, 1, 1, -130, 7), // 높이가 음수
            0xE003 to PackFonts.Glyph("d", 0, 0, 1, 1, 9, 7), // 모두 투명
            0xE004 to PackFonts.Glyph("none", 0, 0, 1, 1, 8, 7), // 아직 못 받은 그림
            0xE005 to PackFonts.Glyph("e", 0, 0, 1, 1, 9, 7), // 1,500칸짜리
            0xE006 to PackFonts.Glyph("c", 0, 0, 1, 1, 2000, 7), // 2,000×2,000칸
        ),
        "t:p" to mapOf(0xE000 to PackFonts.Glyph("a", 0, 0, 1, 1, 16, 12)),
        "minecraft:default" to mapOf(0xE000 to PackFonts.Glyph("a", 0, 0, 1, 1, 16, 12)),
    ),
    emptyMap(),
    spaces = mapOf("t:u" to mapOf(0xF801 to -1f, 0xF805 to -5f, 0xF850 to -50f, 0xF900 to 0.3f)),
    plain = setOf("t:p"), holes = setOf("t:h"),
)
private val CELLS = mapOf("a" to Cell(16, 32, 10), "b" to Cell(30, 9, 30), "c" to Cell(8, 8, 8), "d" to Cell(12, 9, 0), "e" to Cell(1500, 9, 1500))
private val U = WindowStyle(font = "t:u", shadow = 0)
/** 본문 하나짜리 창. 줄마다 (글, 모양) 조각들 */
private fun sheet(width: Int, vararg lines: List<Pair<String, WindowStyle>>) = sheets(listOf(width to lines.toList()))
private fun sheets(bodies: List<Pair<Int, List<List<Pair<String, WindowStyle>>>>>): ServerWindow {
    val styles = bodies.flatMap { it.second }.flatten().map { it.second }.distinct()
    return ServerWindow(1, 1, ChatText.of("t"), bodies.map { (w, l) -> WindowBody(w, l.map { ps -> ps.map { WindowPiece(it.first, styles.indexOf(it.second)) } }) }, styles, emptyList(), emptyList(), 1, null, true)
}
private fun place(w: ServerWindow, fonts: PackFonts.FontSet = PACK) = WindowLayout.place(w, fonts) { CELLS[it.image] }
private fun one(text: String, st: WindowStyle = WindowStyle(), width: Int = 200) = place(sheet(width, listOf(text to st)))
private fun Placed.xs() = marks.map { it.x }
/** 접힌 줄들의 글 (글자를 놓은 높이로 묶음) */
private fun Placed.rows() = marks.groupBy { it.y }.toSortedMap().values.map { r -> r.joinToString("") { String(Character.toChars(it.cp)) } }

/** 폰에서 그림을 놓고 키우는 계산. 웹과 같은지는 window-test.mjs 가 무작위 값 2천 개로 견준다 */
private fun zoomChecks(c: Checks) {
    val got = listOf(WindowZoom.fit(402, 217, 360.0, 600.0), WindowZoom.fit(402, 217, 740.0, 290.0), WindowZoom.fit(50, 20, 360.0, 600.0))
    c.check("폰: 폭에 꼭 맞게, 높이도 넘지 않게, 한 칸 3까지 ($got)", got == listOf(360 / 402.0, 290 / 217.0, 3.0))
    val scales = listOf(WindowZoom.drawScale(3.0, 402, 217), WindowZoom.drawScale(2.0, 402, 217), WindowZoom.drawScale(2.69, 402, 217), WindowZoom.drawScale(0.9, 402, 217), WindowZoom.drawScale(3.0, 1024, 1024), WindowZoom.drawScale(6.0, 1024, 100))
    c.check("그림판: 정수 배면 그 배수의 짝수, 아니면 작지 않은 짝수, 한 변 4,096까지 ($scales)", scales == listOf(6, 2, 4, 2, 3, 4))
    val room = WindowZoom.Size(360.0, 500.0)
    val pic = WindowZoom.Size(360.0, 195.0)
    val home = WindowZoom(1.0, 99.0, 99.0).inside(pic, room)
    c.check("들어가면 가운데 ($home)", home == WindowZoom(1.0, 0.0, 152.5))
    val big = home.to(2.5, 180.0, 250.0, pic, room, center = true)
    c.check("누른 자리를 가운데로 2.5배 ($big)", big.z == 2.5 && big.x + 180 * 2.5 == 180.0 && big.y + (250 - 152.5) * 2.5 == 250.0)
    c.check("구석을 키우면 끝에 맞춤", home.to(2.5, 5.0, 155.0, pic, room, center = true) == WindowZoom(2.5, 0.0, (500 - 195 * 2.5) / 2))
    val held = big.to(4.0, 100.0, 300.0, pic, room, center = false)
    c.check("손가락 아래의 점은 그대로 ($held)", Math.abs((100 - held.x) / held.z - (100 - big.x) / big.z) < 1e-9 && Math.abs((300 - held.y) / held.z - (300 - big.y) / big.z) < 1e-9)
    c.check("1배 아래·6배 위로는 안 됨", home.to(0.2, 9.0, 9.0, pic, room, false).z == 1.0 && home.to(50.0, 9.0, 9.0, pic, room, false).z == 6.0)
    c.check("작은 단추: 높이 28 아래이고 아직 덜 키웠을 때만", listOf(18f to 1.0, 36f to 1.0, 18f to 1.5, 18f to 2.5, 8f to 2.5).map { (h, z) -> WindowZoom.tooSmall(h, 0.9, z) } == listOf(true, false, true, false, false))
}

/** 무엇을 보고 눌렀나: 0.35초 전에 떠 있던 그림 */
private fun aimChecks(c: Checks) {
    val a = WindowAim<String>()
    c.check("아무것도 안 떴으면 없음", a.pick(1_000) == null)
    a.show("가", 1_000)
    c.check("막 뜬 그림은 0.35초 동안 눌리지 않음", a.pick(1_000) == null && a.pick(1_349) == null && a.pick(1_350) == "가" && a.pick(99_000) == "가")
    a.show("나", 5_000)
    c.check("막 바뀐 그림을 누르면 그 앞의 그림을 보고 누른 것", a.pick(5_060) == "가" && a.pick(5_349) == "가" && a.pick(5_350) == "나")
    for ((i, p) in listOf("다", "라", "마", "바").withIndex()) a.show(p, 5_100 + i * 100L) // 0.35초보다 자주 바뀐다
    c.check("자주 바뀌어도 0.35초 전의 것", listOf(5_400L, 5_449, 5_450, 5_550, 5_749, 5_750).map { a.pick(it) } == listOf("나", "나", "다", "라", "마", "바"))
    a.clear()
    c.check("비우면 다시 0.35초", a.pick(9_000) == null)
    a.show("바", 9_000)
    c.check("… 뒤부터", a.pick(9_349) == null && a.pick(9_350) == "바")
}

private fun layoutChecks(c: Checks) {
    val n = WindowStyle()
    // ---- 한 줄: 가운데 맞춤
    c.check("가운데: ABC 는 91·97·103, 위는 4", one("ABC").let { it.xs() == listOf(91f, 97f, 103f) && it.marks.all { m -> m.y == 4f } && it.width == 200 && it.height == 17 })
    c.check("가운데: 폭이 홀수면 글자도 창도 내림", one("i").xs() == listOf(99f) && one("Al").xs() == listOf(96f, 102f) && one("i", width = 201).xs() == listOf(99f))
    c.check("가운데: 소수 폭은 올린 뒤 나눔 (굵은 가 8.5 → 9 → 96)", one("가", n.copy(bold = true)).xs() == listOf(96f) && one("가가", n.copy(bold = true)).xs() == listOf(92f, 100.5f))
    c.check("줄 높이 9, 글 높이 9×줄 + 8", place(sheet(200, listOf("A" to n), emptyList(), listOf("A" to n))).let { it.marks.map { m -> m.y } == listOf(4f, 22f) && it.height == 35 })
    // ---- 그림 글자와 빈칸
    val pic = one("\uE000A", U)
    c.check("그림: 위 = 줄 위 + 7 − ascent, 크기 = 칸 × 높이/칸 높이, 이동 = 투명한 줄을 뺀 폭 + 1", pic.marks[0].let { it.y == -1f && it.w == 8f && it.h == 16f && it.glyph?.image == "a" } && pic.marks[1].x - pic.marks[0].x == 6f)
    c.check("그 글꼴에 없는 글자는 네모 (6칸)", pic.marks[1].letter === WindowFont.MISSING && pic.xs() == listOf(94f, 100f))
    c.check("뒤로 가는 빈칸", one("\uE000\uF805\uE000", U).xs().let { it[1] - it[0] == 1f })
    c.check("빈칸도 굵으면 +1", one("\uE000\uF805\uE000", U.copy(bold = true)).xs().let { it[1] - it[0] == 7f - 4f })
    c.check("소수 빈칸은 그대로 더함", one("\uE000\uF900\uE000", U).xs().let { Math.abs(it[1] - it[0] - 6.3f) < 1e-4 })
    c.check("높이가 음수인 그림은 옮기기만 (0.5 − 130 → −129 + 1)", one("\uE001\uE002\uE001", U).let { it.marks.size == 2 && it.xs()[1] - it.xs()[0] == 31f - 128f })
    c.check("모두 투명한 그림은 그리지 않고 1칸", one("\uE001\uE003\uE001", U).let { it.marks.size == 2 && it.xs()[1] - it.xs()[0] == 32f })
    c.check("기본 글꼴로 이어지는 글꼴의 없는 글자는 기본 글꼴로, 그림은 그림으로", one("A\uE000", n.copy(font = "t:p")).let { it.marks[0].letter === WindowFont.letter('A'.code) && it.marks[1].glyph != null && it.why == null })
    c.check("기본 글꼴의 그림 글자", one("A\uE000").marks[1].glyph?.image == "a")
    c.check("한자는 기기 글꼴로 그릴 자리 8×8", one("漢").marks.single().let { it.letter!!.device && it.w == 8f && it.h == 8f && it.cp == '漢'.code })
    val narrow = (0xA1..0x2FF).first { (WindowFont.letter(it)?.dx ?: 0f) > 0 }
    c.check("폭 안에서 가운데 놓는 글자 (U+${"%04X".format(narrow)})", one(narrow.toChar().toString(), n.copy(press = 0)).let { it.marks[0].x - it.hits[0].x0 == WindowFont.letter(narrow)!!.dx })
    // ---- 모양
    val bold = one("A가", n.copy(bold = true)).marks
    c.check("굵게: 그림 글자는 1칸, 한글은 반 칸 옆에 한 번 더", bold.all { it.bold } && bold[0].step == 1f && bold[1].step == 0.5f && bold[1].x - bold[0].x == 7f)
    c.check("그림자: 글자 색의 1/4 (내림), 정한 색, 진하기 0 이면 없음", one("A").marks[0].let { it.color == 0xFFFFFF && it.shadow == 0xFF3F3F3F.toInt() } &&
        one("A", n.copy(color = 0x0A141E)).marks[0].let { it.color == 0x0A141E && it.shadow == 0xFF020507.toInt() } && one("A", n.copy(shadow = 0x40FF0000)).marks[0].shadow == 0x40FF0000 && one("A", n.copy(shadow = 0x00FF0000)).marks[0].shadow == 0)
    c.check("기울임: 줄의 위에서 얼마나 내려왔는지를 함께", one("\uE000", U.copy(italic = true)).marks[0].let { it.italic && it.y - it.top == -5f } && !one("A").marks[0].italic)
    val under = place(sheet(200, listOf("A B" to n.copy(underline = true, color = 0xFF0000), "C" to n.copy(strike = true), "D" to n)))
    c.check("밑줄·취소선: 모양이 시작하는 곳에서 1칸 왼쪽부터 그 모양 끝까지, 글자들 다음에", under.marks.filter { it.glyph == null && it.letter == null }.map { listOf(it.x, it.y, it.w, it.h) } == listOf(listOf(under.xs()[0] - 1, 12f, 17f, 1f), listOf(under.xs()[0] + 15, 7.5f, 7f, 1f)) &&
        under.marks.drop(4).map { it.color } == listOf(0xFF0000, 0xFFFFFF) && under.marks.take(4).map { it.cp.toChar() } == listOf('A', 'B', 'C', 'D'))
    // ---- 접기 (폭 W − 8)
    c.check("접기: 마지막 띄어쓰기에서, 그 띄어쓰기는 버림", one("AAA BBB CCC", width = 47).rows() == listOf("AAA", "BBB", "CCC") && one("AAA BBB CCC", width = 48).rows() == listOf("AAABBB", "CCC"))
    c.check("접기: 띄어쓰기가 없으면 글자 앞에서", one("ABCDE", width = 20).rows() == listOf("AB", "CD", "E"))
    c.check("접기: 폭보다 넓은 글자는 그 줄에 혼자", one("\uE001\uE001", U, 20).let { it.marks.map { m -> m.y } == listOf(4f, 13f) })
    c.check("접기: 끝에서 넘친 띄어쓰기는 버리고 끝, 뒤에 줄이 더 있으면 빈 줄이 남음", one("AA ", width = 20).height == 17 && place(sheet(20, listOf("AA " to n), listOf("B" to n))).let { it.height == 35 && it.marks.last().y == 22f })
    c.check("접기: 폭이 0 인 글자만 있었으면 더 넣음", place(sheet(8, listOf("\u200cA" to n, "A" to n))).height == 26)
    c.check("빈 줄은 그대로 한 줄", place(sheet(200, emptyList(), listOf("A" to n))).let { it.marks.single().y == 13f })
    c.check("짝 없는 대리 글자는 U+FFFD", one("\uD800A").marks.map { it.cp } == listOf(0xFFFD, 'A'.code))
    // ---- 본문 여럿
    val two = place(sheets(listOf(100 to listOf(listOf("A" to n)), 200 to listOf(listOf("A" to n)))))
    c.check("본문 여럿: 위에서 아래로 10칸 띄워 가운데", two.width == 200 && two.height == 17 + 10 + 17 && two.marks.map { it.x to it.y } == listOf(97f to 4f, 97f to 31f))
    c.check("폭은 1~1024 안으로", one("A", width = 5000).width == 1024 && one("A", width = -3).width == 1)
    // ---- 누르는 곳
    val p0 = U.copy(press = 0); val p1 = U.copy(press = 1, hover = 2)
    val over = place(sheet(200, listOf("\uE001" to p0, "\uF850" to U, "\uF801" to U, "\uE001" to p1, "\uF850" to U, "\uE001" to U.copy(hover = 4))))
    val x0 = over.xs()
    c.check("누르는 네모 = 이동 폭 × 높이 (${over.hits})", over.hits.map { listOf(it.x0, it.y0, it.x1, it.y1) } == listOf(listOf(x0[0], 4f, x0[0] + 31, 13f), listOf(x0[1], 4f, x0[1] + 31, 13f), listOf(x0[2], 4f, x0[2] + 31, 13f)))
    c.check("겹친 곳은 나중 것, 설명만 있고 누를 수 없는 그림은 막지 않음", over.pressAt(x0[1] + 5, 5f)?.press == 1 && over.hoverAt(x0[1] + 5, 5f)?.hover == 4 && over.pressAt(x0[0] + 15, 5f)?.press == 0 && over.pressAt(x0[0] + 5, 5f)?.press == 1 && over.hoverAt(x0[0] + 5, 5f)?.hover == 2 && over.hoverAt(x0[0] + 15, 5f) == null)
    c.check("네모의 왼쪽·위는 안, 오른쪽·아래는 밖", over.pressAt(x0[1], 4f)?.press == 1 && over.pressAt(x0[0] + 31, 5f) == null && over.pressAt(x0[0] + 15, 13f) == null && over.pressAt(x0[0] + 15, 3.9f) == null)
    fun sizes(text: String, st: WindowStyle) = one(text, st).hits.map { it.x1 - it.x0 to it.y1 - it.y0 }
    c.check("보통 글자는 이동 폭 × 8, 빈칸은 9", sizes("A 가", n.copy(press = 3, shadow = 0)) == listOf(6f to 8f, 4f to 9f, 8f to 8f))
    c.check("그림자가 있으면 그만큼 더 아래까지 (빈칸은 그대로)", sizes("A 가", n.copy(press = 3)) == listOf(6f to 9f, 4f to 9f, 8f to 8.5f) && sizes("\uE001", p0.copy(shadow = null)) == listOf(31f to 10f))
    c.check("그림 높이만큼, 높이가 음수이거나 뒤로 가는 것은 없음", one("\uE000\uE002\uF805", p0).hits.single().let { it.y0 == -1f && it.y1 == 15f })
    val rows = place(sheet(200, listOf("\uE001" to p0), listOf("\uE001" to p0), listOf("A" to n), listOf("\uE001" to p0)))
    val pair = place(sheet(200, listOf("\uE001" to p0, "\uE001" to p1)))
    c.check("붙어 있어도 다른 단추는 따로", pair.target(pair.hits[0]).let { it.x1 - it.x0 == 31f })
    c.check("한 단추 = 같은 누름이 붙어 있는 덩이", rows.target(rows.hits[1]).let { it.y0 == 4f && it.y1 == 22f && it.x1 - it.x0 == 31f } && rows.target(rows.hits[2]).let { it.y0 == 31f && it.y1 == 40f })
    // ---- 보이는 범위
    c.check("보이는 범위: 그린 것들 (투명한 줄과 이동 폭은 빼고)", one("\uE000", U).box.let { listOf(it.x0, it.y0, it.x1, it.y1) } == listOf(97f, -1f, 102f, 15f) && over.box.let { it.x1 == x0[0] + 30 })
    c.check("아무것도 안 보이면 글 상자", one("").box.let { listOf(it.x0, it.y0, it.x1, it.y1) } == listOf(0f, 0f, 200f, 17f))
    val far = place(sheet(200, listOf("\uE001" to p0), listOf("\uE001" to p1, "\uF850".repeat(25) to U, "\uE001" to p1)))
    c.check("가운데에서 512칸 밖은 버림 (${far.marks.size}, ${far.box})", far.marks.size == 1 && far.hits.size == 1 && far.box.x1 - far.box.x0 == 30f)
    c.check("보이는 범위도 가운데에서 512칸까지", one("\uE005", U).box.let { listOf(it.x0, it.x1) } == listOf(-412f, 612f))
    // ---- 그릴 수 없는 것
    c.check("모르는 글자: 다 못 읽은 글꼴, 바닐라의 다른 글꼴, 우리에게 없는 글자", listOf(one("A", n.copy(font = "t:h")), one("A", n.copy(font = "minecraft:uniform")), one("A", n.copy(font = "minecraft:alt")), one("\uD808\uDC00")).all { it.why == "glyph" && it.marks.isEmpty() && it.hits.isEmpty() })
    c.check("한도에 걸린 팩은 표에 없는 글자를 모두 모름 (그림은 앎)", PackFonts.FontSet(PACK.fonts, emptyMap(), holes = setOf("*")).let { f -> place(sheet(200, listOf("A" to n)), f).why == "glyph" && place(sheet(200, listOf("\uE000" to n)), f).why == null })
    val wait = place(sheet(200, listOf("\uE000\uE004\uE004A" to U)))
    c.check("못 받은 그림이 있으면 그것들만 알리고 그리지 않음", wait.pending.map { it.image } == listOf("none") && wait.marks.isEmpty() && wait.hits.isEmpty() && wait.why == null)
    c.check("팩에 없는 글꼴은 모두 네모, 리소스팩이 없는 서버도 그림", one("AB", n.copy(font = "x:y")).let { it.why == null && it.marks.all { m -> m.letter === WindowFont.MISSING } } && place(sheet(200, listOf("가A" to n)), PackFonts.FontSet(emptyMap(), emptyMap())).marks.size == 2)
    c.check("접어서 1,024칸보다 길어지면 그리지 않음", one("A ".repeat(112), width = 12).let { it.why == null && it.height == 1016 } && one("A ".repeat(114), width = 12).why == "big")
    c.check("아주 큰 그림을 겹겹이 쌓은 창은 그리지 않음", one("\uE006".repeat(10), U).let { it.why == null && it.marks.size == 10 } && one("\uE006".repeat(11), U).why == "big")
    // ---- 설명 상자
    val styles = listOf(n, n.copy(bold = true))
    val tip = WindowLayout.placeLines(listOf(listOf(WindowPiece("AB", 0)), listOf(WindowPiece("AA AA", 0), WindowPiece("가", 1))), styles, PACK, 30) { CELLS[it.image] }
    c.check("설명 상자: 왼쪽에 맞추고 줄 간격 10, 첫 줄 다음은 12 (${tip.width}×${tip.height})", tip.marks.map { it.x to it.y } == listOf(0f to 0f, 6f to 0f, 0f to 12f, 6f to 12f, 0f to 22f, 6f to 22f, 12f to 22f) && tip.width == 21 && tip.height == 30)
    c.check("설명에도 못 받은 그림이 있으면 알리기만", WindowLayout.placeLines(listOf(listOf(WindowPiece("A\uE004", 0))), listOf(U), PACK, 200) { CELLS[it.image] }.let { it.pending.size == 1 && it.marks.isEmpty() })
    c.check("한 줄이면 높이 8", WindowLayout.placeLines(listOf(listOf(WindowPiece("A", 0))), styles, PACK, 200) { null }.let { it.width == 6 && it.height == 8 })
    c.check("설명의 글이 왼쪽으로만 가도 폭은 0 부터", WindowLayout.placeLines(listOf(listOf(WindowPiece("\uF850", 0))), listOf(U), PACK, 200) { null }.width == 0)
    // ---- 오래 걸리지 않음
    val t0 = System.nanoTime()
    val huge = place(sheet(1024, *Array(110) { List(16) { k -> "가나다 라마바 \uE000" to n.copy(press = k, underline = k % 2 == 0) } }))
    huge.target(huge.hits.last())
    val ms = (System.nanoTime() - t0) / 1_000_000
    c.check("글자 1만 6천 개도 1초 안 (${ms}ms, 그릴 것 ${huge.marks.size})", ms < 1_000)
}
