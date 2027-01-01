import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import kr.jamsuham.cloud.WindowFeed
import kr.jamsuham.core.cloud.Wire
import kr.jamsuham.core.text.ChatText
import kr.jamsuham.core.window.ServerWindow
import kr.jamsuham.core.window.WindowBody
import kr.jamsuham.core.window.WindowButton
import kr.jamsuham.core.window.WindowPiece
import kr.jamsuham.core.window.WindowStyle

// 서버 창을 게임처럼 (3.16.0): 창이 접속용 서버 → 본 서버 → 화면으로 가는 모양과, 바뀐 줄만 가끔 보내는 것. harness window 의 일부

/** 시험에 쓰는 창: 본문 둘(3줄 + 2줄), 모양 셋, 설명 하나, 진짜 단추 하나와 나가기 */
fun sampleWindow(id: Int = 5, rev: Int = 1, time: String = "3초"): ServerWindow {
    fun line(text: String, style: Int = 0) = listOf(WindowPiece(text, style))
    return ServerWindow(
        id, rev, ChatText.of("시험 창", 0x00FF00),
        listOf(
            WindowBody(256, listOf(line("\uE000", 1), emptyList(), line("남은 시간 ") + line(time, 2))),
            WindowBody(200, listOf(line("위"), line("아래"))),
        ),
        listOf(
            WindowStyle(), WindowStyle(font = "test:ui", shadow = 0, press = 0, hover = 0),
            WindowStyle(color = 0xFF8800, bold = true, italic = true, underline = true, strike = true, shadow = 0x80112233.toInt(), press = 1),
        ),
        listOf(listOf(line("설명 첫 줄"), line("둘째 줄", 2))),
        listOf(WindowButton(ChatText.of("확인"), 150, 2, 0)), 3, WindowButton(ChatText.of("나가기"), 200, 3, -1), false,
    )
}

private fun again(e: JsonElement): JsonObject = JsonParser.parseString(e.toString()).asJsonObject

/** 셋째 줄(0부터 세어 2)의 글만 [time] 으로 바뀐 다음 모습 */
private fun ServerWindow.next(time: String): ServerWindow = sampleWindow(id, rev + 1, time)

fun windowWireChecks(c: Checks) {
    val w = sampleWindow()
    c.check("창: 오가도 그대로", Wire.parseWindow(again(Wire.window(w))) == w)
    val why = w.copy(body = emptyList(), styles = emptyList(), hovers = emptyList(), buttons = emptyList(), exit = null, canClose = true, why = "input")
    c.check("창: 그릴 수 없는 까닭도, 창이 없으면 null", Wire.parseWindow(again(Wire.window(why))) == why && Wire.window(null).isJsonNull && Wire.parseWindow(Wire.window(null)) == null)
    c.check("창: 모르는 열쇠는 무시", Wire.parseWindow(again(Wire.window(w)).also { it.addProperty("new", 1); it.getAsJsonArray("styles")[1].asJsonObject.addProperty("z", "?") }) == w)

    val n = w.next("2초")
    val patch = Wire.windowPatch(w, n)
    c.check("바뀐 줄만: 본문을 이어서 센 번호, 앞 모습의 차례 $patch", patch == JsonParser.parseString("""{"id":5,"rev":2,"from":1,"lines":{"2":[["남은 시간 ",0],["2초",2]]}}"""))
    c.check("받은 쪽에서 이어 붙이면 같은 창", patch != null && Wire.patchWindow(w, again(patch)) == n)
    val down = w.copy(rev = 2, body = listOf(w.body[0], w.body[1].copy(lines = listOf(w.body[1].lines[0], emptyList()))))
    c.check("둘째 본문의 줄", Wire.windowPatch(w, down)!!.let { it.getAsJsonObject("lines").keySet() == setOf("4") && Wire.patchWindow(w, again(it)) == down })
    c.check("누르는 값만 바뀌면 빈 조각", Wire.windowPatch(w, w.copy(rev = 2))!!.let { it.getAsJsonObject("lines").size() == 0 && Wire.patchWindow(w, again(it)) == w.copy(rev = 2) })
    val whole = mapOf(
        "앞이 없음" to (null to w), "다른 창" to (w to w.copy(id = 6)), "모양" to (w to w.copy(styles = w.styles + WindowStyle(bold = true))),
        "설명" to (w to w.copy(hovers = emptyList())), "단추" to (w to w.copy(buttons = emptyList())), "나가기" to (w to w.copy(exit = null)),
        "제목" to (w to w.copy(title = ChatText.of("다른 제목"))), "닫기" to (w to w.copy(canClose = true)), "까닭" to (w to why), "칸 수" to (w to w.copy(columns = 1)),
        "본문 수" to (w to w.copy(body = w.body.take(1))), "폭" to (w to w.copy(body = listOf(w.body[0].copy(width = 255), w.body[1]))),
        "줄 수" to (w to w.copy(body = listOf(w.body[0], w.body[1].copy(lines = w.body[1].lines + listOf(emptyList()))))),
    ).filterValues { (a, b) -> Wire.windowPatch(a, b.copy(rev = 2)) != null }.keys
    c.check("줄 말고 다른 것이 바뀌면 통째로 $whole", whole.isEmpty())

    fun bad(edit: (JsonObject) -> Unit) = Wire.patchWindow(w, again(patch!!).also(edit)) == null
    c.check("이어지지 않는 조각은 버림: 다른 창, 앞의 차례가 다름, 없는 줄, 없는 모양",
        bad { it.addProperty("id", 6) } && bad { it.addProperty("from", 2) } && bad { it.remove("rev") } && bad { it.getAsJsonObject("lines").add("5", JsonArray()) } &&
            bad { it.getAsJsonObject("lines").add("-1", JsonArray()) } && bad { it.getAsJsonObject("lines").add("2", JsonParser.parseString("""[["글",3]]""")) } &&
            bad { it.getAsJsonObject("lines").add("2", JsonParser.parseString("""[["글"]]""")) } && bad { it.remove("lines") } && Wire.patchWindow(null, again(patch!!)) == null)
    fun broken(edit: (JsonObject) -> Unit) = Wire.parseWindow(again(Wire.window(w)).also(edit)) == null
    c.check("없는 모양·설명 번호가 든 창은 받지 않음 (그리다 죽지 않게)",
        broken { it.getAsJsonArray("styles").remove(2) } && broken { it.getAsJsonArray("styles")[2].asJsonObject.addProperty("h", 1) } &&
            broken { it.getAsJsonArray("buttons")[0].asJsonObject.addProperty("h", 1) } && broken { it.getAsJsonObject("exit").addProperty("h", 1) } && broken { it.remove("id") } && broken { it.addProperty("body", "?") } &&
            broken { it.getAsJsonArray("styles").set(0, JsonPrimitive(3)) } && Wire.parseWindow(JsonPrimitive("창")) == null && Wire.parseWindow(null) == null)
    c.check("조각인지 통째인지 알아서 읽기", Wire.readWindow(w, again(patch!!)) == n && Wire.readWindow(w, again(Wire.window(down))) == down && Wire.readWindow(w, Wire.window(null)) == null && Wire.readWindow(w, null) == null)
}

fun windowFeedChecks(c: Checks) {
    val feed = WindowFeed()
    var seen: ServerWindow? = null // 받는 쪽
    var news = 0
    fun got(e: JsonElement?): JsonElement? { if (e != null) { news++; seen = Wire.readWindow(seen, JsonParser.parseString(e.toString())) }; return e }
    fun offer(w: ServerWindow?, at: Long) = got(feed.offer(w, at))
    fun tick(at: Long) = got(feed.next(at))

    c.check("처음부터 창이 없으면 알릴 것도 없음", offer(null, 0) == null && !feed.waiting)
    var w = sampleWindow()
    c.check("새 창은 바로, 통째로", offer(w, 1000).let { it is JsonObject && it.has("styles") } && seen == w && feed.sent == w && !feed.waiting)
    val w2 = w.next("2초")
    val w3 = w2.next("1초")
    c.check("0.25초 안에 또 바뀌면 기다림 (새로 붙은 화면에는 마지막으로 보낸 것을)", offer(w2, 1100) == null && offer(w3, 1200) == null && tick(1249) == null && feed.waiting && feed.sent == w && seen == w)
    c.check("때가 되면 마지막 모습만, 보낸 것에서 이어지게", tick(1250).let { it is JsonObject && it.has("from") && it.get("rev").asInt == 3 } && seen == w3 && feed.sent == w3 && !feed.waiting && tick(9000) == null)
    w = w3.next("0초")
    c.check("한참 뒤의 것은 바로", offer(w, 9000) != null && seen == w)
    c.check("닫히면 바로 (기다리던 것은 버림)", offer(w.next("?"), 9010) == null && offer(null, 9020).let { it != null && it.isJsonNull } && seen == null && feed.sent == null && !feed.waiting && tick(9999) == null)
    val other = sampleWindow(id = 6)
    c.check("닫자마자 연 다른 창도 0.25초 안이면 기다림", offer(w, 20_000) != null && offer(null, 20_010) != null && offer(other, 20_020) == null && tick(20_249) == null && tick(20_250) != null && seen == other)

    // 1초에 20번씩 3초, 화면 시계는 0.25초마다
    news = 0
    w = sampleWindow(id = 7)
    var late = 0L
    for (t in 30_000L..33_000L step 10) {
        if (t % 50 == 0L) { w = w.next("$t"); offer(w, t) }
        if (t % 250 == 30L) tick(t)
        if (seen?.let { it.id == 7 && w.rev - it.rev > 10 } == true) late++
    }
    tick(33_280)
    c.check("1초에 20번 바뀌어도 소식은 4번까지, 마지막 모습은 꼭 옴 (3초에 ${news}번)", news in 7..13 && seen == w && late == 0L)

    val fat = sampleWindow(id = 8).let { it.copy(styles = it.styles + List(1000) { i -> WindowStyle(font = "test:" + "가".repeat(300) + i) }) }
    val told = offer(fat, 50_000)
    c.check("너무 큰 창은 까닭만 (${told.toString().length}자)", told.toString().length < 1000 && seen?.why == "big" && seen!!.body.isEmpty() && seen!!.id == 8 && feed.sent == seen && !feed.waiting && tick(60_000) == null)
    offer(fat.copy(rev = 2, body = sampleWindow(time = "2초").body), 65_000)
    c.check("너무 큰 창의 줄만 바뀌어도 까닭만", seen?.let { it.why == "big" && it.rev == 2 && it.body.isEmpty() } == true)
    c.check("큰 창이 작아지면 다시 통째로", sampleWindow(id = 8, rev = 3).let { offer(it, 70_000) != null && seen == it })
}
