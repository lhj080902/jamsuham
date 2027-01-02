import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpServer
import kr.jamsuham.cloud.CloudApp
import kr.jamsuham.cloud.jsonOf
import kr.jamsuham.core.Lang
import kr.jamsuham.core.cloud.CloudClient
import kr.jamsuham.core.cloud.CloudEntry
import kr.jamsuham.core.cloud.CloudException
import kr.jamsuham.core.cloud.CloudStream
import kr.jamsuham.core.cloud.ListSync
import kr.jamsuham.core.cloud.MapNpc
import kr.jamsuham.core.cloud.MapView
import kr.jamsuham.core.cloud.PhoneIn
import kr.jamsuham.core.cloud.PhoneSeat
import kr.jamsuham.core.cloud.PhonesIn
import kr.jamsuham.core.cloud.SeatAnswer
import kr.jamsuham.core.cloud.SeatDesk
import kr.jamsuham.core.cloud.SeatDo
import kr.jamsuham.core.cloud.TapePiece
import kr.jamsuham.core.cloud.TapeSpot
import kr.jamsuham.core.cloud.Wire
import kr.jamsuham.core.cloud.arr
import kr.jamsuham.core.cloud.obj
import kr.jamsuham.core.cloud.str
import kr.jamsuham.core.world.TapeFrame
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.concurrent.thread

// 폰 앱이 웹과 이어지는 부분 (앱 2.9.0)의 엔진 쪽: 목록 맞추기(ListSync), 폰 잠수의 자리(PhoneSeat·SeatDesk), 앱이 쓰는 요청(CloudClient).
// 앞의 둘은 서버 없이, 나머지는 한 프로그램 안에서 띄운 클라우드 서버에 붙여 본다.   실행: harness phonelink

private fun listSync(c: Checks) {
    val steve = "u-steve"
    val alex = "u-alex"
    fun p(id: String, web: String?, address: String, account: String? = steve, dirty: Boolean = false, undecided: Boolean = false) = ListSync.Phone(id, web, address, account, dirty, undecided)
    fun w(id: String, address: String, account: String? = steve) = ListSync.Web(id, address, account)

    val first = ListSync.first(
        listOf(p("a", null, "Play.Example.org:25565"), p("b", null, "play.example.org"), p("c", null, "play.example.org", alex), p("d", null, "other.org"), p("e", null, "x.org", null), p("f", "w9", "y.org")),
        listOf(w("w1", "play.example.org"), w("w2", "other.org", alex), w("w3", "x.org", null), w("w9", "y.org"), w("w4", "new.org")),
    )
    c.check("처음 연결: 같은 계정·주소는 묶고(하나는 한 줄에만), 계정이 다르면 묶지 않음", first.pairs == mapOf("a" to "w1", "e" to "w3"))
    c.check("처음 연결: 폰에만 있는 줄", first.only == listOf("b", "c", "d"))

    val phone = listOf(p("a", "w1", "a.org"), p("b", "w2", "b.org", dirty = true), p("c", "w3", "c.org"), p("d", null, "d.org"), p("e", "w5", "e.org", dirty = true))
    val plan = ListSync.plan(phone, listOf(w("w1", "a.org"), w("w2", "b.org"), w("w4", "new.org"), w("w6", "gone.org")), deleted = setOf("w6", "w7"))
    c.check("그 뒤: 웹에만 있는 것은 더하고, 폰에서 지운 것은 되살리지 않고 웹에서 지움", plan.add == listOf("w4") && plan.delete == listOf("w6"))
    c.check("그 뒤: 폰에서 고친 것은 올리고(웹에 없어도), 나머지는 웹의 설정으로", plan.upload == listOf("b", "e") && plan.update == listOf("a"))
    c.check("그 뒤: 웹에서 없어진 것은 폰에만 남김, 폰 전용은 건드리지 않음", plan.gone == listOf("c"))
    val wiped = ListSync.plan(phone, emptyList())
    c.check("웹 목록이 비어 와도 지우는 것은 없음 (모두 폰에 남음)", wiped.gone == listOf("a", "c") && wiped.add.isEmpty() && wiped.update.isEmpty() && wiped.delete.isEmpty())
    val unsure = listOf(p("a", "w1", "a.org", undecided = true), p("b", "w2", "b.org", dirty = true, undecided = true), p("c", "w3", "c.org", undecided = true))
    val held = ListSync.plan(unsure, listOf(w("w1", "a.org"), w("w2", "b.org")))
    c.check("어느 쪽 설정을 쓸지 고르기 전에는 폰도 웹도 고치지 않고, 두 줄로 만들지도 않음", held.update.isEmpty() && held.upload.isEmpty() && held.add.isEmpty() && held.gone == listOf("c"))

    val mine = CloudEntry("shot-1", "바다마을", "Play.Example.org:25565", joinCommands = listOf("/login 1234", "/잠수"), autoClickRules = listOf("메뉴 > 적용"))
    val same = mine.copy(id = "w1", address = "play.example.org")
    fun diff(f: CloudEntry.() -> CloudEntry) = ListSync.differences(mine, same.f())
    c.check("설정 견주기: id 와 주소를 적은 모양은 보지 않음", diff { this }.isEmpty())
    c.check("설정 견주기: 다른 것의 이름", diff { copy(name = "") } == listOf("이름") && diff { copy(fixedVersion = "1.20.1") } == listOf("버전") && diff { copy(joinCommands = emptyList()) } == listOf("자동 명령어") &&
        diff { copy(joinIntervalSec = 5) } == listOf("자동 명령어") && diff { copy(autoClickRules = emptyList()) } == listOf("메뉴 자동 클릭") && diff { copy(reconnectOnKick = false) } == listOf("재접속") && diff { copy(walkOnJoin = false, name = "x") } == listOf("이름", "들어가면 걷기"))

    c.check("계정: 웹에서 바꾸면 따라가되, 폰이 다른 계정을 쓰고 있었으면 그대로", ListSync.account(steve, steve, alex) == alex && ListSync.account("u-zoe", steve, alex) == "u-zoe" && ListSync.account(steve, null, alex) == steve)
    c.check("계정: 웹에서 빠져도 폰의 것은 그대로, 폰이 비어 있으면 웹의 것", ListSync.account(steve, steve, null) == steve && ListSync.account(null, steve, steve) == steve && ListSync.account(null, null, null) == null)

    val now = mine.copy(name = "웹에서 고침", joinCommands = listOf("/afk"), autoReconnect = false)
    c.check("고치던 화면의 저장: 손댄 칸만 바뀌고 그 사이 웹에서 고친 것은 남음", ListSync.rebase(mine, mine.copy(joinDelaySec = 9, joinCommands = listOf("/new")), now) == now.copy(joinDelaySec = 9, joinCommands = listOf("/new")))
    c.check("고치던 화면의 저장: 손댄 것이 없으면 지금 것 그대로", ListSync.rebase(mine, mine, now) == now)
    c.check("같은 자리: 함께 쓰고 계정이 같을 때만", ListSync.sameSeat(true, steve, steve) && !ListSync.sameSeat(true, steve, alex) && !ListSync.sameSeat(false, steve, steve) && !ListSync.sameSeat(true, null, null))
}

/** 할 일을 짧은 글로: enter, back, leave, rest, ask cloud, report, report take, report rest, release */
private fun say(todo: List<SeatDo>): String = todo.joinToString(", ") {
    when (it) {
        is SeatDo.Enter -> if (it.back) "back" else "enter"
        is SeatDo.Leave -> if (it.message.isEmpty()) "cancel" else "leave"
        is SeatDo.Rest -> "rest"
        is SeatDo.Ask -> "ask ${it.holder}"
        is SeatDo.Report -> "report" + (if (it.take) " take" else "") + (if (it.rest) " rest" else "")
        SeatDo.Release -> "release"
    }
}

private fun seatRules(c: Checks) {
    val ok = SeatAnswer()
    fun held(by: String?) = SeatAnswer(leave = true, holder = by, label = "앱 · Tab")
    val rest = SeatAnswer(rest = true)
    val gone = SeatAnswer(gone = true)
    /** 자리 하나를 차례대로: 답은 늘 마지막 물음에 */
    class Run(auto: Boolean = false, noAsk: Boolean = false) {
        val seat = PhoneSeat(auto, noAsk)
        var now = 0L
        var n = 0
        val log = ArrayList<String>()
        fun put(todo: List<SeatDo>): Run {
            (todo.lastOrNull { it is SeatDo.Report } as SeatDo.Report?)?.let { n = it.n }
            log += say(todo)
            return this
        }
        fun start() = put(seat.start(now))
        fun reply(a: SeatAnswer?) = put(seat.answer(n, a, now))
        fun at(ms: Long): Run { now = ms; return put(seat.tick(now)) }
        fun said() = log.joinToString(" | ").also { log.clear() }
    }
    fun inside(auto: Boolean = false) = Run(auto).start().reply(ok).also { it.said() }
    fun resting() = inside().also { it.put(it.seat.told("game", 0)); it.said() }

    c.check("빈 자리 → 들어감", Run().start().reply(ok).said() == "report | enter")
    c.check("클라우드·다른 폰·게임이 있으면 물어봄", listOf("cloud", "app", "game").all { Run().start().reply(held(it)).said() == "report | ask $it" })
    c.check("이어받기 → 내보내고 들어감", Run().start().reply(held("cloud")).let { it.put(it.seat.choose(true, 0)).reply(ok).said() } == "report | ask cloud | report take | enter")
    c.check("그만두기 → 끝", Run().start().reply(held("cloud")).let { it.put(it.seat.choose(false, 0)).said() + it.seat.done } == "report | ask cloud | cancel, releasetrue")
    c.check("묻지 않기면 바로 이어받되 게임은 물어봄", Run(noAsk = true).start().reply(held("cloud")).reply(ok).said() == "report | report take | enter" && Run(noAsk = true).start().reply(held("game")).said() == "report | ask game")
    c.check("닿지 않으면 그냥 들어가고, 다음에 닿을 때 이어받음 (한 번만)", Run().start().reply(null).at(59_999).at(60_000).reply(ok).at(120_000).said() == "report | enter |  | report take |  | report")
    c.check("저절로 잇는 것은 묻지도 내보내지도 않음", Run(auto = true).start().reply(held("cloud")).said() == "report | leave, release" && Run(auto = true).start().reply(null).at(60_000).said() == "report | enter | report")
    c.check("저절로 잇는데 게임 중이면 쉬며 기다림", Run(auto = true).start().reply(held("game")).reply(rest).reply(ok).said() == "report | rest, report rest |  | back")
    c.check("웹 목록에 없는 서버면 예전처럼 폰 잠수만", Run().start().reply(gone).let { it.seat.done && it.at(60_000).said() == "report | enter | " })

    c.check("1분마다 다시 알림", inside().at(59_999).at(60_000).reply(ok).at(119_999).at(120_000).said() == " | report |  |  | report")
    c.check("다른 쪽이 이어받음·껐음·게임이 끝나고 안 켬 → 나감", listOf("start", "stop", "end").all { by -> inside().let { it.put(it.seat.told(by, 0)).said() == "leave, release" && it.seat.done } })
    c.check("게임이 들어옴 → 쉼 → 끝남 → 돌아감", inside().let { it.put(it.seat.told("game", 0)).put(it.seat.resume(0)).said() } == "rest, report rest | back, report")
    c.check("소식을 놓쳤어도 다음 알림의 답으로 (나가라·쉬라·돌아가라)", inside().at(60_000).reply(held("cloud")).said() == "report | leave, release" && inside().at(60_000).reply(rest).reply(ok).said() == "report | rest, report rest | back")
    c.check("늦게 온 앞 물음의 답은 버림", inside().let { it.at(60_000); val old = it.n; it.put(it.seat.told("game", 60_000)); it.said(); say(it.seat.answer(old, ok, 60_000)) == "" && it.seat.resting })
    c.check("쉬는 동안 닿지 않으면 계속 쉼, 다른 쪽이 켜면 끝", resting().let { it.reply(null).at(60_000).reply(held("cloud")).said() == " | report rest | leave, release" })
    c.check("쉬는 동안 또 게임 소식 → 그대로", resting().let { say(it.seat.told("game", 0)) == "" && it.seat.resting })
    c.check("쉬는 동안 [끊기] → 끝", resting().let { say(it.seat.stop()) == "release" && it.seat.done && say(it.seat.resume(0)) == "" })
    c.check("소식 연결이 다시 붙으면 바로 다시 물음", inside().let { say(it.seat.again(5)) == "report" } && resting().let { say(it.seat.again(5)) == "report rest" })

    fun kicked() = inside().let { it.put(it.seat.kicked(1000)).at(3999).at(4000).at(4001); it }
    c.check("튕기면 3초 뒤 물어보고, 게임이면 쉬고, 아니면 끝", kicked().reply(held("game")).said() == "rest |  | report |  | rest, report rest" && kicked().reply(rest).reply(ok).said() == "rest |  | report |  | rest, report rest | back" &&
        kicked().reply(ok).said() == "rest |  | report |  | leave, release" && kicked().reply(null).said().endsWith("leave, release"))
    c.check("그냥 들어갔던 것이 튕기면 이어받지 않음", Run().start().reply(null).let { it.put(it.seat.kicked(0)).at(3000).said() } == "report | enter | rest | report")
    c.check("연결이 풀림: 잠수 중이면 그대로, 쉬는 중이면 끝, 묻는 중이면 그냥 시작", inside().let { say(it.seat.unlinked()) == "" && it.seat.done } && resting().let { say(it.seat.unlinked()) == "leave" } && Run().start().let { say(it.seat.unlinked()) == "enter" })
    c.check("사람이 고르는 중에 연결이 풀리면 시작하지 않음", Run().start().reply(held("cloud")).let { say(it.seat.unlinked()) == "leave" && it.seat.done })
}

/** 앱처럼 시키는 대로 하고 적어 두는 폰 */
private class DeskPhone(base: String, token: String, name: String) : SeatDesk.Host {
    private val main = Executors.newSingleThreadExecutor { r -> Thread(r, "phone-$name").apply { isDaemon = true } }
    val seen = CopyOnWriteArrayList<String>()
    val client = CloudClient(base, token)
    val desk = SeatDesk(client, CloudClient(base, token), ::newRun, { f -> main.execute { f() } }, this)
    override fun enter(key: String, back: Boolean) { seen += (if (back) "back " else "enter ") + key }
    override fun leave(key: String, message: String) { seen += "leave $key" }
    override fun rest(key: String, message: String) { seen += "rest $key" }
    override fun ask(key: String, holder: String, label: String) { seen += "ask $key $holder" }
    override fun unlinked() { seen += "unlinked" }
    fun <T> on(f: (SeatDesk) -> T): T = main.submit<T> { f(desk) }.get()
    fun open(key: String, sid: String = key, auto: Boolean = false, noAsk: Boolean = false) = on { it.open(key, sid, auto, noAsk) }
    fun await(what: String, ms: Long = 4000) = waitFor(ms) { seen.lastOrNull() == what }
}

private fun LinkRig.deskScenario(c: Checks) {
    val (app, base, runner) = launch("desk")
    val web = user(base, "Steve")
    put(web, "s1", "play.example.org")
    put(web, "s2", "two.example.org")
    val code = web.call("POST", "link/code").json!!.get("code").asString
    val linking = CloudClient(base)
    val name = linking.claim(code, "Galaxy S24")
    c.check("코드로 연결", name == "Steve" && linking.token != null && try { CloudClient(base).claim(code, "x"); false } catch (e: CloudException) { e.code == "bad_code" })
    val p = DeskPhone(base, linking.token!!, "a")
    val game = game(web).also { it.listen() }

    p.open("k1", "s1")
    c.check("들어감 → 웹에 폰 표시", p.await("enter k1") && holderOf(web, "s1") == "app" && p.on { it.holds("k1") })
    // 모드 1.0.0 의 차례 그대로
    waitFor(2000) { game.on("s1") == true }
    game.call("POST", "servers/s1/stop", jsonOf("take" to true, "run" to game.run))
    c.check("게임이 들어오려 하면 쉬고, 게임은 꺼진 것으로 봄", p.await("rest k1") && waitFor(2000) { game.on("s1") == false } && p.on { it.resting("k1") })
    game.playing("s1")
    game.playing(null)
    c.check("게임이 끝나면 돌아감, 클라우드는 안 켜짐", game.call("POST", "servers/s1/start", JsonObject()).status == 200 && p.await("back k1") && runner.runs.isEmpty() && waitFor(2000) { game.on("s1") == true })
    val before = System.currentTimeMillis()
    c.check("웹에서 이어받으면 나가고, 웹은 기다리지 않음", start(web, "s1", "take" to true).status == 200 && System.currentTimeMillis() - before < 1200 && p.await("leave k1") && !p.on { it.holds("k1") } && holderOf(web, "s1") == "cloud")
    runner.runs.last().online()
    p.open("k1", "s1")
    c.check("클라우드가 있으면 물어보고, 이어받으면 클라우드가 꺼짐", p.await("ask k1 cloud") && p.on { it.choose("k1", true) }.let { p.await("enter k1") } && runner.runs.last().stops == 1 && holderOf(web, "s1") == "app")
    p.open("k2", "s2")
    c.check("두 서버를 함께", p.await("enter k2") && holders(web).size == 2)
    p.on { it.close("k1") }
    c.check("[끊기] → 그 서버만 표시가 사라짐", waitFor(2000) { holderOf(web, "s1") == null } && holderOf(web, "s2") == "app")
    game.playing("s2")
    c.check("알리지 않고 들어온 게임에 튕겨도 쉼", p.await("rest k2") && p.on { it.kicked("k2") })
    game.playing(null)
    game.call("POST", "servers/s2/start", JsonObject())
    p.await("back k2")
    c.check("모드 없는 게임에 튕기면 확인한 뒤 끝", p.on { it.kicked("k2") } && p.await("rest k2") && tickUntil(p) { p.seen.last() == "leave k2" } && waitFor(2000) { holders(web).isEmpty() })

    // 우리 서버가 꺼져 있을 때
    app.stop()
    val t0 = System.currentTimeMillis()
    p.open("k1", "s1")
    c.check("우리 서버가 꺼져 있어도 폰 잠수는 시작 (${System.currentTimeMillis() - t0}ms)", p.await("enter k1", 6000))
    val again = CloudApp(app.config).also { it.scheduler.add(FakeRunner("x")); it.start(); apps += it }
    c.check("다시 켜지면 저절로 자리를 알림", waitFor(12_000) { holderOf(web, "s1") == "app" })
    p.seen.clear()
    web.call("POST", "devices/${devices(web).first { it.get("kind").asString == "app" }.get("id").asString}/revoke")
    c.check("웹에서 로그아웃시키면 잠수는 그대로 두고 연결만 풀림", waitFor(8000) { p.seen.toList() == listOf("unlinked") } && again.sessions.presenceOf(again.store.allMembers().single().id).isEmpty)
}

private fun tickUntil(p: DeskPhone, cond: () -> Boolean): Boolean = waitFor(6000) { p.on { it.tick() }; cond() }

/** 클라우드 잠수에 들어와 있는 폰들을 읽고 글로 쓰는 것 */
private fun phonesRules(c: Checks) {
    val both = listOf(PhoneIn("a1", "앱 · Galaxy S24"), PhoneIn("b2", "앱 · Galaxy Tab"))
    c.check("들어와 있는지: 목록에 있으면. 예전 서버(목록이나 내 번호가 없음)면 언제나", PhonesIn.joined(both, "a1") && !PhonesIn.joined(both, "c3") && !PhonesIn.joined(emptyList(), "a1") &&
        PhonesIn.joined(null, "a1") && PhonesIn.joined(both, null))
    c.check("다른 폰의 이름", PhonesIn.others(both, "a1") == listOf("Galaxy Tab") && PhonesIn.others(both, "c3") == listOf("Galaxy S24", "Galaxy Tab") && PhonesIn.others(null, "a1").isEmpty() && PhonesIn.others(both, null).isEmpty())
    c.check("안 들어간 잠수의 글", PhonesIn.onText(emptyList()) == "클라우드에서 잠수 중" && PhonesIn.onText(listOf("Galaxy S24")) == "Galaxy S24에서 잠수 중" &&
        PhonesIn.onText(listOf("Galaxy S24", "Pixel", "Tab")) == "Galaxy S24 외 2대에서 잠수 중")
    c.check("함께 들어와 있을 때의 글", PhonesIn.withText(listOf("Galaxy Tab")) == "Galaxy Tab도 들어와 있음" && PhonesIn.withText(listOf("Galaxy Tab", "Pixel")) == "Galaxy Tab 외 1대도 들어와 있음" &&
        PhonesIn.leaveText(listOf("Galaxy Tab")) == "Galaxy Tab도 들어와 있어서, 이 폰이 나가도 잠수는 계속됩니다.")
    Lang.english = true
    val english = listOf(PhonesIn.onText(emptyList()), PhonesIn.onText(listOf("Pixel", "Tab")), PhonesIn.withText(listOf("Tab")), PhonesIn.leaveText(listOf("Tab", "Pixel")))
    Lang.english = false
    c.check("영어로도", english == listOf("AFK in the cloud", "AFK on Pixel and 1 more", "Tab is in too", "Tab and 1 more are in too, so AFK keeps going after this phone leaves."))
    fun read(json: String) = PhonesIn.parse(JsonParser.parseString(json).asJsonObject)?.map { it.id + "/" + it.label }
    c.check("받은 목록 읽기", read("""{"phones":[{"id":"a1","label":"앱 · Galaxy S24"},{"label":"x"},3]}""") == listOf("a1/앱 · Galaxy S24") && read("""{"phones":[]}""") == emptyList<String>() && read("{}") == null)
}

private fun code(f: () -> Unit): String? = try { f(); null } catch (e: CloudException) { e.code }

/** 나가기(leave)를 모르는 예전 서버: 앱에 정해 두지 않은 경로는 not_allowed */
private fun olderServer(c: Checks) {
    val asked = CopyOnWriteArrayList<String>()
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/") { x ->
        val path = x.requestURI.path.removePrefix("/api/servers/")
        asked += path
        val (status, body) = when {
            path.startsWith("gone/") -> 404 to """{"error":"not_found"}"""
            path.endsWith("/stop") -> 200 to """{"ok":true}"""
            else -> 403 to """{"error":"not_allowed"}"""
        }
        x.sendResponseHeaders(status, body.length.toLong())
        x.responseBody.use { it.write(body.toByteArray()) }
    }
    server.start()
    try {
        val app = CloudClient("http://127.0.0.1:${server.address.port}")
        c.check("나가기를 모르는 예전 서버면 예전처럼 끔", code { app.leave("s1") } == null && asked == listOf("s1/leave", "s1/stop"))
        c.check("다른 까닭으로 못 나가면 끄지 않음", code { app.leave("gone") } == "not_found" && asked.last() == "gone/leave")
    } finally {
        server.stop(0)
    }
}

/** 앱이 쓰는 요청이 서버의 모양과 맞는지 (가짜 실행기) */
private fun LinkRig.clientScenario(c: Checks) {
    val (_, base, runner) = launch("client")
    val web = user(base, "Steve")
    web.call("POST", "login/dev", jsonOf("name" to "Alex", "mode" to "link"))
    val app = CloudClient(base, token(web, jsonOf("client" to "app", "device" to "Pixel")))
    val e = CloudEntry(id = "s1", name = "폰에서", address = "play.example.org", joinCommands = listOf("/잠수"))
    app.putEntry(e, offlineId("Alex"))
    val (gameCode, until) = app.linkCode()
    c.check("게임 연결 코드 만들기 → 그 코드로 게임이 이어짐", gameCode.matches(Regex("[A-Z0-9]{4}-[A-Z0-9]{4}")) && until - System.currentTimeMillis() in 280_000..300_000 && claim(base, gameCode).status == 200)
    val hellos = CopyOnWriteArrayList<JsonObject>()
    val phones = CopyOnWriteArrayList<JsonObject>()
    val stream = CloudStream(CloudClient(base, app.token), { null }, object : CloudStream.Listener {
        override fun onEvent(type: String, data: JsonObject, id: Long?) { if (type == "hello") hellos += data else if (type == "phones") phones += data }
    }).also { it.start() }
    waitFor(3000) { hellos.isNotEmpty() }
    val snap = hellos.first().arr("sessions").single().asJsonObject
    c.check("서버 넣기(계정까지) → 전체 소식에 그대로", Wire.parseEntry(snap.obj("entry")!!) == e && snap.str("account") == offlineId("Alex") && hellos.first().obj("license") != null)
    c.check("없는 계정 → bad_account, 계정을 빼면 그대로 둠", code { app.putEntry(e, "00000000-0000-0000-0000-000000000000") } == "bad_account" && code { app.putEntry(e.copy(name = "고침")) } == null)
    app.start("s1")
    val run = runner.runs.last().also { it.online() }
    run.mapAnswer = MapView("k7", 1.5, 64.0, -2.5, 90f, "minecraft:overworld", emptyList(), 3, 4, null, t = 5, npcs = listOf(MapNpc(7, "상점 주인", 3.0, -1.5)), npc = 7)
    run.pos = Wire.Pos(1.5, 64.0, -2.5, "minecraft:overworld")
    val view = app.map("s1", 20, null, null)
    c.check("지도", view?.key == "k7" && view.x == 1.5 && view.doorX == 3 && view.npcs.single().let { it.id == 7 && it.name == "상점 주인" && it.z == -1.5 } && view.npc == 7 && run.mapAsks.last().first == 20)
    app.steer("s1", TapePiece("abc-1", 0, List(3) { TapeFrame(100, 0, 1) }, false))
    c.check("걷기", run.pieces.single().let { it.run == "abc-1" && it.frames.size == 3 && it.frames[0].east == 100 && it.frames[0].bits == 1 })
    val door = app.door("s1", TapeSpot("abc-1", 3))
    c.check("문 (누른 차례와 결과)", door.result == "SENT" && run.doorSpots.last()?.tick == 3)
    run.npcReply = "MOVED"
    c.check("NPC (번호·누른 차례와 결과)", app.npc("s1", -7, TapeSpot("abc-1", 4)) == "MOVED" && app.npc("s1", 7, null) == "MOVED" && run.npcPresses.map { it.first to it.second?.tick } == listOf(-7 to 4, 7 to null))
    run.windowReply = "changed"
    c.check("서버 창 누르기 (창·차례·번호와 결과)", app.pressWindow("s1", 5, 3, 1) == "changed" && run.windowPresses == listOf(Triple(5, 3, 1)))
    c.check("아이템: 화면과 다르면 거절", listOf({ app.useItem("s1", 36, "minecraft:dirt") }, { app.dropItem("s1", 36, "minecraft:dirt", false) }, { app.lockItem("s1", 36, "minecraft:dirt", true) }).all { code(it) == "changed" })
    c.check("서버 메뉴가 없는 서버", code { app.openServerMenu("s1") } == "no_server_menu")
    val made = app.putWaypoint("s1", CloudClient.Spot(null, "집", "minecraft:overworld", 1, 64, -3, 0xFF8800))
    val edited = app.putWaypoint("s1", made.single().copy(name = "집 2"))
    c.check("웨이포인트 넣기·고치기·지우기", made.single().let { it.id != null && it.name == "집" && it.z == -3 && it.color == 0xFF8800 } && edited.single().name == "집 2" && app.removeWaypoint("s1", made.single().id!!).isEmpty())
    app.block("Villain", null)
    app.setting("takeNoAsk", true)
    c.check("차단과 '묻지 않기'", web.call("GET", "blocks").json.toString().contains("Villain") && web.call("GET", "me").json!!.getAsJsonObject("member").getAsJsonObject("settings").get("takeNoAsk").asBoolean)
    app.unblock("villain")

    val tab = CloudClient(base, token(web, jsonOf("client" to "app", "device" to "Tab")))
    val me = hellos.first().str("device")
    /** 앞의 앱이 들은 마지막 소식으로 (들어와 있는지, 다른 폰들) */
    fun inside() = phones.lastOrNull()?.takeIf { it.str("sid") == "s1" }?.let { PhonesIn.parse(it) }?.let { PhonesIn.joined(it, me) to PhonesIn.others(it, me) }
    val alone = me != null && waitFor(2000) { inside() == true to emptyList<String>() }
    tab.start("s1")
    val both = waitFor(2000) { inside() == true to listOf("Tab") }
    app.leave("s1")
    val left = waitFor(2000) { inside() == false to listOf("Tab") } && run.stops == 0
    tab.leave("s1")
    c.check("폰마다 나가기: 다른 폰이 있으면 그대로, 마지막 폰이면 꺼짐", alone && both && left && run.stops == 1)
    app.start("s1")
    val next = runner.runs.last()
    app.stop("s1")
    c.check("끊기·지우기", next !== run && next.stops == 1 && code { app.deleteEntry("s1") } == null && code { app.start("s1") } == "not_found")
    stream.stop()
}

/** 소식 연결만 받는 서버. 붙을 때마다 그때를 [at] 에 적고, 몇 번째인지와 함께 [answer] 에 맡긴다 */
private class NewsStub(private val answer: (Int, Socket) -> Unit) {
    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val at = CopyOnWriteArrayList<Long>()

    init {
        thread(isDaemon = true) {
            try {
                while (true) {
                    val s = server.accept()
                    at += System.currentTimeMillis()
                    val n = at.size
                    thread(isDaemon = true) { try { s.getInputStream().read(ByteArray(4096)); answer(n, s) } catch (_: IOException) { } }
                }
            } catch (_: IOException) { }
        }
    }

    /** 앱이 쓰는 소식 연결을 붙인다 */
    val stream = CloudStream(CloudClient("http://127.0.0.1:${server.localPort}"), { null }, object : CloudStream.Listener {
        override fun onEvent(type: String, data: JsonObject, id: Long?) {}
    }).also { it.start() }

    fun gaps(): List<Long> = at.zipWithNext { a, b -> b - a }
    fun close() { stream.stop(); server.close() }
}

private fun say(s: Socket, text: String) = s.getOutputStream().run { write(text.toByteArray()); flush() }
private const val NEWS = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\nretry: 3000\n\n"

/** 소식이 끊기거나 조용해진 뒤 얼마 만에 다시 붙는지 (앱 2.14.1). 40초쯤 걸려 다른 것과 함께 돌리고, 돌려준 것을 부르면 기다렸다가 판정한다 */
private fun relink(c: Checks): () -> Unit {
    // 한 번 붙었다가 끊기고, 그 뒤로는 서버가 바쁘다고 한다
    val busy = NewsStub { n, s -> say(s, if (n == 1) NEWS else "HTTP/1.1 503 Busy\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"); s.close() }
    // 1.5초 뒤의 신호가 마지막이고 말없이 죽는다
    val dead = NewsStub { _, s -> say(s, NEWS); Thread.sleep(1_500); say(s, ": ping\n\n") }
    val from = System.currentTimeMillis()
    val stale = ArrayList<Boolean>()
    val watch = thread { for (ms in listOf(5_000, 24_000)) { Thread.sleep(maxOf(0, from + ms - System.currentTimeMillis())); stale += dead.stream.stale } }
    return {
        waitFor(40_000) { busy.gaps().size >= 5 && dead.gaps().isNotEmpty() }
        val waits = busy.gaps()
        c.check("끊기면 2·4·8·10·10초 뒤에 다시 붙음 $waits", waits.size >= 5 && waits.zip(listOf(2_000, 4_000, 8_000, 10_000, 10_000)).all { (ms, want) -> ms in want - 200L..want + 1_500L })
        c.check("말없이 죽은 연결은 신호 두 번(30초)을 거르면 새로 붙음 ${dead.gaps()}", dead.gaps().firstOrNull()?.let { it in 33_000L..36_000L } == true)
        watch.join()
        c.check("앱을 다시 열 때 믿을 수 있는 연결인지: 방금 들었으면 그대로, 20초 넘게 조용하면 새로 $stale", stale == listOf(false, true))
        busy.close()
        dead.close()
    }
}

fun phoneLinkTest(): Boolean {
    System.setProperty("jamsu.devLogin", "true")
    System.setProperty("jamsu.takeWaitMs", "1500")
    System.setProperty("jamsu.restStartMs", "3000")
    val c = Checks("phonelink")
    val rig = LinkRig(File(TMP, "phonelink").also { it.deleteRecursively(); it.mkdirs() })
    val relinked = relink(c)
    try {
        listSync(c)
        seatRules(c)
        phonesRules(c)
        olderServer(c)
        with(rig) { clientScenario(c) }
        with(rig) { deskScenario(c) }
        relinked()
    } finally {
        rig.apps.forEach { try { it.stop() } catch (_: Exception) { } }
    }
    return c.done()
}
