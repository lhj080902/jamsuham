import kr.jamsuham.core.AfkSession
import kr.jamsuham.core.CoreLog
import kr.jamsuham.core.Menu
import kr.jamsuham.core.SessionState
import kr.jamsuham.core.window.ServerWindow
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/** 창이 바뀐 차례와 메뉴가 바뀐 차례를 그대로 적어 두는 쪽 */
private class Watch : Lines() {
    val windows = CopyOnWriteArrayList<ServerWindow?>()
    val menus = CopyOnWriteArrayList<Menu?>()
    val links = CopyOnWriteArrayList<String>()
    val logs = CopyOnWriteArrayList<String>()
    val window get() = windows.lastOrNull()
    val menu get() = menus.lastOrNull()
    override fun onWindow(window: ServerWindow?) { windows += window }
    override fun onMenu(menu: Menu?) { menus += menu }
    override fun onDialogAction(action: String, value: String) { links += "$action $value" }
}

private fun ServerWindow.texts() = body.flatMap { it.lines }.map { l -> l.filter { p -> styles[p.style].font == null }.joinToString("") { it.text } }
/** 그 글이나 그림이 든 조각의 누르는 번호 */
private fun ServerWindow.pressOf(text: String) = body.flatMap { it.lines }.flatten().firstOrNull { text in it.text && styles[it.style].press >= 0 }?.let { styles[it.style].press } ?: -1
private fun ServerWindow.tip(press: Int) = styles.first { it.press == press && it.hover >= 0 }.let { s -> hovers[s.hover].map { l -> l.joinToString("") { it.text } } }

/**
 * 서버 창을 게임처럼 그릴 정보가 실제 접속에서 오고, 그림에서 누른 것이 눌리는지 (`harness windowline <포트>`).
 * 시험 서버 장면 `window` (tools/test-server/window.js, 1.21.8 또는 26.1.2)
 */
fun windowLineTest(port: String): Boolean {
    // 안 보는 창 닫기는 기다리는 시간이 길어서 다른 접속으로 함께 돌린다
    val unseen = CompletableFuture.supplyAsync { inSession(port, "windowunseen", ::unseenWindows) }
    return inSession(port, "windowline", ::windowLine) and unseen.get()
}

private fun inSession(port: String, name: String, test: (Checks, Watch, AfkSession) -> Unit): Boolean {
    val c = Checks(name)
    val l = Watch()
    val s = moveSession(port, l, CoreLog { _, message, error -> l.logs += message + generateSequence(error) { it.cause }.joinToString("") { " $it" } })
    try {
        test(c, l, s)
    } catch (e: Exception) { // 도중에 멈추면 접속이 남아 프로그램이 끝나지 않는다
        c.check("끝까지 함 — $e ${e.stackTrace.firstOrNull { "WindowLine" in it.toString() }}", false)
    }
    s.shutdown()
    return c.done()
}

private fun until(ms: Long = 6000, done: () -> Boolean): Boolean {
    val end = System.currentTimeMillis() + ms
    while (System.currentTimeMillis() < end) { if (done()) return true; Thread.sleep(20) }
    return done()
}

/** 안 보는 창 닫기: 사용자가 연 창(명령어)만, 닫았더니 또 열리면 여섯 번까지. 채팅으로 여는 것은 '서버가 스스로 띄운 창' */
private fun unseenWindows(c: Checks, l: Watch, s: AfkSession) {
    fun clicks(what: String) = l.got.count { it.startsWith("CLICK $what ") }
    fun on(title: String) = l.window?.texts()?.any { it.startsWith(title) } == true
    fun clear() { s.sendChat("clear"); check(until { l.window == null && l.menu == null }) { "창이 닫히지 않음" } }
    s.start()
    check(until(20_000) { l.has("READY") }) { "시험 서버에 접속하지 못했습니다" }
    s.closeUnseenWindow { true }
    s.sendChat("main")
    c.check("서버가 스스로 띄운 창", until { on("메인 메뉴") })
    s.closeUnseenWindow { true }
    Thread.sleep(1000)
    c.check("… 은 그대로 둠", on("메인 메뉴") && clicks("esc") == 0)
    clear()
    Thread.sleep(3100) // 닫힌 뒤 3초 안에 다시 열린 창은 앞의 창에 이어진 것으로 본다

    s.sendChat("/open shop")
    c.check("명령어로 연 상점", until { on("시험 상점") })
    s.closeUnseenWindow { true }
    c.check("닫으면 위 창이 열리고 (뒤로)", until { clicks("back") == 1 && on("메인 메뉴") })
    c.check("그것도 닫아서 하나도 안 남음", until { clicks("esc") == 1 && l.window == null && l.menu == null })
    Thread.sleep(3500)
    c.check("그 뒤로는 아무것도 누르지 않음", clicks("back") == 1 && clicks("esc") == 1 && l.window == null)

    s.sendChat("/open shop")
    check(until { on("시험 상점") }) { "상점이 열리지 않음" }
    var away = true
    s.closeUnseenWindow { away }
    check(until { on("메인 메뉴") }) { "위 창이 열리지 않음" }
    away = false
    Thread.sleep(3500)
    c.check("닫는 사이 다시 보기 시작하면 그만둠", on("메인 메뉴") && clicks("esc") == 1)
    s.closeUnseenWindow { away }
    Thread.sleep(500)
    c.check("보고 있으면 닫지 않음", on("메인 메뉴") && clicks("esc") == 1)
    clear()

    s.sendChat("/open stuck")
    check(until { on("닫을 수 없음") }) { "창이 열리지 않음" }
    val stuck = l.window
    s.closeUnseenWindow { true }
    Thread.sleep(700)
    c.check("ESC 로 닫을 수 없는 창은 그대로", l.window?.id == stuck?.id && clicks("esc") == 1)
    clear()

    s.sendChat("/open again")
    check(until { on("닫으면 또 열림") }) { "창이 열리지 않음" }
    s.closeUnseenWindow { true }
    c.check("닫아도 또 열리는 창은 여섯 번까지", until(20_000) { clicks("again") == 6 } && run { Thread.sleep(3500); clicks("again") == 6 && on("닫으면 또 열림") })
    clear()
    Thread.sleep(3100)
    s.sendChat("main")
    check(until { on("메인 메뉴") }) { "창이 열리지 않음" }
    s.closeUnseenWindow { true }
    Thread.sleep(700)
    c.check("내 창을 다 닫은 뒤 서버가 띄운 창은 그대로", on("메인 메뉴") && clicks("esc") == 1)
}

private fun windowLine(c: Checks, l: Watch, s: AfkSession) {
    fun press(w: ServerWindow, k: Int, rev: Int = w.rev): String {
        val got = CompletableFuture<String>()
        s.pressWindow(w.id, rev, k) { got.complete(it) }
        return got.get(5, TimeUnit.SECONDS)
    }
    /** 명령을 보내고 [done] 이 될 때까지. 그때의 창 */
    fun say(text: String, done: () -> Boolean): Boolean { s.sendChat(text); return until(done = done) }
    fun answers(what: String) = l.got.filter { it.startsWith("CLICK $what ") }

    c.check("접속 전에 누르면 closed", CompletableFuture<String>().let { f -> s.pressWindow(1, 1, 0) { r -> f.complete(r) }; f.get(5, TimeUnit.SECONDS) } == "closed")
    s.start()
    check(until(20_000) { l.has("READY") }) { "시험 서버에 접속하지 못했습니다" }
    c.check("창이 뜨기 전에는 아무것도 알리지 않음", l.windows.isEmpty())

    // ---- 창이 열림
    c.check("창이 열리면 그림 정보와 메뉴가 옴", say("main 0") { l.window != null && l.menu != null })
    val main = l.window!!
    c.check("본문 폭 256·14줄·닫기 단추·까닭 없음", main.body.single().let { it.width == 256 && it.lines.size == 14 } && main.exit != null && main.why == null && main.canClose)
    c.check("글은 글로, 그림은 글꼴 이름과 함께", main.texts()[1] == "메인 메뉴" && main.styles.any { it.font == "test:ui" } && main.body[0].lines[0].any { "\uE000" in it.text })
    val tiles = main.body[0].lines.flatten().filter { "\uE015" in it.text }.map { main.styles[it.style].press }
    c.check("타일 다섯이 저마다 다른 누르는 곳 ($tiles)", tiles.size == 5 && tiles.toSet().size == 5 && tiles.all { it >= 0 } && main.tip(tiles[0]) == listOf("상점"))
    c.check("메뉴(버튼 목록)는 예전 그대로 함께 (${l.menu!!.items.size})", l.menu!!.items.size >= 5)

    // ---- 누르기
    c.check("아무 일도 없는 단추: sent, 서버가 그 값을 받음", press(main, tiles[3]) == "sent" && until { answers("nothing").size == 1 } && answers("nothing").single().endsWith("새것"))
    c.check("눌러도 창은 그대로 (새 창 번호를 만들지 않음)", l.window === main)
    c.check("명령어 단추", press(main, tiles[4]) == "sent" && until { l.has("CMD /warp farm") })
    c.check("주소 단추는 화면에 맡김 (${l.links})", press(main, tiles[2]) == "sent" && until { l.links.size == 1 } && l.links.single() == "open_url https://example.com/shop")
    c.check("없는 번호는 아무것도 누르지 않음", press(main, 999) == "changed" && press(main, -1) == "changed")
    c.check("다른 창 번호는 changed", press(main.copy(id = main.id + 50), tiles[3]) == "changed")
    c.check("누르면 다른 창으로 (제목이 같아도 누르는 곳이 다르면 새 번호)", press(main, tiles[0]) == "sent" && until { "시험 상점" in l.window!!.texts()[1] } && l.window!!.let { it.id != main.id })
    c.check("앞 창의 단추는 눌리지 않음", press(main, tiles[3]) == "changed" && answers("nothing").size == 1)

    // ---- 0.45초마다 다시 보내는 창
    c.check("시계가 가면 rev 만 오르고 창 번호는 그대로", l.window!!.id.let { id -> until { l.window!!.rev >= 3 } && l.window!!.id == id })
    val moving = l.window!!
    c.check("다시 올 때마다 그림이 바뀌는 창도 앞 모습에서 누른 것이 눌림", until { l.window!!.rev >= moving.rev + 2 } && press(moving, moving.pressOf("\uE013")) == "sent" && until { answers("minus").size == 1 })
    say("freeze") { l.has("OK freeze") }
    Thread.sleep(700)
    val still = l.window!!
    val (wins, menus) = l.windows.size to l.menus.size
    Thread.sleep(2000)
    c.check("보이는 것이 같으면 서버가 다시 보내도 알리지 않음 (창 ${l.windows.size - wins}번, 메뉴 ${l.menus.size - menus}번)", l.windows.size == wins && l.menus.size == menus)
    c.check("그 사이 서버가 값을 바꿨어도 새 값으로 누름", press(still, still.pressOf("다이버")) == "sent" && until { answers("pick:다이버 인형").isNotEmpty() } && answers("pick:다이버 인형").single().endsWith("새것"))
    c.check("고르면 창이 바뀜 (rev)", until { l.window!!.rev > still.rev })
    val picked = l.window!!
    c.check("한 번 전 rev 로 눌러도 같은 것이면 눌림", press(still, still.pressOf("항공권")) == "sent" && until { answers("pick:항공권").isNotEmpty() } && until { l.window!!.rev > picked.rev })
    val now = l.window!!
    say("price 럭키박스 9999") { l.window!!.texts().any { "9999" in it } }
    c.check("그사이 값이 달라진 상품은 누르지 않고 changed", press(now, now.pressOf("럭키박스")) == "changed" && answers("pick:럭키박스").isEmpty())
    c.check("달라지지 않은 상품은 그대로 눌림", press(now, now.pressOf("다이버")) == "sent")
    val before = l.window!!
    say("drop 럭키박스") { l.window!!.pressOf("럭키박스") < 0 }
    c.check("없어진 상품은 changed (다른 것이 눌리지 않음)", press(before, before.pressOf("럭키박스")) == "changed" && answers("pick:럭키박스").isEmpty())
    Thread.sleep(3500)
    c.check("오래된 rev 는 changed", press(still, still.pressOf("항공권")) == "changed")

    // ---- 진짜 상자가 위에 열림 · 서버가 닫음 · 옮겨짐
    fun chest() = l.menu?.title?.plain == "진짜 상자"
    val shown = l.windows.size
    c.check("진짜 상자가 열리면 그림은 내려감", say("chest") { l.windows.drop(shown).any { it == null } })
    c.check("서버가 창을 다시 보내면 게임처럼 그 위에 다시 뜸", until { l.window != null && !chest() })
    say("stop") { l.has("OK stop") }
    Thread.sleep(500)
    c.check("창을 더 보내지 않으면 상자 그대로", say("chest") { chest() && l.window == null } && run { Thread.sleep(800); chest() && l.window == null })
    s.clickMenu(13)
    c.check("상자의 칸이 눌림", until { l.has("CHEST 13") })
    s.closeMenu()
    c.check("상자를 닫으면 상자가 닫힘 (뒤에 있던 창의 닫기가 눌리지 않음)", until { l.has("CLOSE 7") } && answers("back").isEmpty() && l.menu == null)
    c.check("닫은 상자와 똑같은 것(창 번호까지)을 다시 열면 또 보임", say("chest") { chest() })
    s.closeMenu()
    check(until { l.menu == null }) { "상자가 닫히지 않음" }
    c.check("다시 창을 열면 다시 옴", say("main 0") { l.window != null && l.menu != null })
    c.check("서버가 닫으면 둘 다 null", say("clear") { l.window == null && l.menu == null })
    for ((how, name) in listOf("hop" to "다른 월드로", "move" to "다른 서버로")) {
        say("main 0") { l.window != null }
        c.check("$name 옮겨지면 둘 다 null", say(how) { l.window == null && l.menu == null })
        c.check("$name 옮겨진 뒤에도 창이 뜸", say("main 0") { l.window != null && l.menu != null })
        say("clear") { l.window == null }
    }
    say("main 0") { l.window != null }
    c.check("옮겨 주는 단추를 눌러도 (창이 닫히고 월드가 바뀜)", press(l.window!!, l.window!!.body[0].lines.flatten().filter { "\uE015" in it.text }[1].let { p -> l.window!!.styles[p.style].press }) == "sent" && until { l.window == null && l.menu == null })

    // ---- 닫기
    say("main 0") { l.window != null }
    s.closeMenu()
    c.check("닫으면 둘 다 null, 서버에 닫기 단추의 값이 감", until { l.window == null && l.menu == null } && until { answers("esc").size == 1 })
    c.check("ESC 로 닫을 수 없는 창", say("stuck 0") { l.window?.canClose == false && l.menu != null })
    val stuck = l.window!!
    s.closeMenu()
    c.check("닫아도 다시 떠 있고 메뉴도 있음 (새 번호 ${stuck.id} → ${l.window?.id})", until { l.window != null && l.window !== stuck && l.menu != null } && run { Thread.sleep(500); l.window != null && l.menu != null })
    c.check("다시 뜬 창도 눌림", press(l.window!!, l.window!!.pressOf("닫을 수 없음")) == "sent" && until { answers("stuck").size == 1 })
    say("clear") { l.window == null }

    // ---- 답 기다리기·묻는 창·진짜 단추·입력칸·한도
    say("wait 0") { l.window != null && l.menu != null }
    c.check("답 기다리기: 그림은 내려가고 메뉴는 남음", press(l.window!!, l.window!!.pressOf("기다림")) == "sent" && until(1200) { l.window == null } && l.menu != null)
    c.check("답이 오면 새 창", until { l.window?.texts()?.getOrNull(1) == "메인 메뉴" })
    c.check("진짜 단추 셋·두 칸씩·설명", say("real 0") { l.window?.buttons?.size == 3 } && l.window!!.let { w -> w.columns == 2 && w.buttons.map { it.label.plain } == listOf("하나", "둘", "셋") && w.buttons[1].hover >= 0 && w.title.plain == "단추 창" })
    c.check("진짜 단추 누르기", l.window!!.let { press(it, it.buttons[1].press) } == "sent" && until { answers("real:b").size == 1 })
    c.check("묻는 창: 예를 누르면 닫힘", say("ask 0") { l.window?.title?.plain == "묻는 창" } && l.window!!.let { w -> press(w, w.buttons.first { it.label.plain == "예" }.press) } == "sent" && until { answers("yes").size == 1 && l.window == null && l.menu == null })
    c.check("입력칸이 있는 창: 까닭만", say("input 0") { l.window?.why == "input" && l.menu != null } && l.window!!.body.isEmpty())
    c.check("한도를 넘는 창: 까닭만", say("many 0") { l.window?.why == "big" && l.menu != null } && l.window!!.styles.isEmpty())

    c.check("깨진 창을 여는 단추: 누르지 못하고, 기록에 그 창의 글은 남기지 않음", say("broken 0") { l.window?.texts() == listOf("깨진 창 열기") } && press(l.window!!, 0) == "closed" && l.logs.any { "누르지 못했습니다" in it } && l.logs.none { "남으면 안 되는 글" in it })
    say("main") { l.window?.texts()?.getOrNull(1) == "메인 메뉴" }
    s.stop()
    c.check("멈추면 null", until { l.state == SessionState.STOPPED && l.window == null })
    c.check("멈춘 뒤에 누르면 closed", press(main, tiles[3]) == "closed")
}
