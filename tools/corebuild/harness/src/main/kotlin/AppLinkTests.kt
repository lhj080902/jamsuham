import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import kr.jamsuham.cloud.CloudApp
import kr.jamsuham.cloud.Playing
import kr.jamsuham.cloud.Rest
import kr.jamsuham.cloud.jsonOf
import kr.jamsuham.core.cloud.NpcRef
import java.io.File
import java.util.concurrent.CompletableFuture

// 앱 연결 시험 (3.11.0): 폰 앱이 코드로 연결하고, 폰 잠수가 클라우드·게임과 자리를 주고받는다. 띄우는 것은 게임 연결 시험(GameLinkTests.kt)과 같다.
// 실행: harness applink

/** 폰 앱. 가벼운 소식 연결은 하나고 잠수마다 번호가 따로 있다. [polite] = takeover 를 받으면 앱처럼 나가거나(쉬거나) 한다 */
internal class FakePhone(base: String, token: String) : FakeDevice(base, token) {
    @Volatile var polite = true

    /** [sid] 서버의 자리 ([sid] = null 이면 나왔다). [afk] = 그 잠수의 번호 */
    fun seat(sid: String?, afk: String, take: Boolean = false, rest: Boolean = false): WebBrowser.Res =
        call("POST", "presence", jsonOf("run" to afk, "take" to true.takeIf { take }, "rest" to true.takeIf { rest }).also {
            it.add("playing", sid?.let { s -> JsonPrimitive(s) } ?: JsonNull.INSTANCE)
        })

    override fun heard(type: String, o: JsonObject) {
        if (type != "takeover" || !polite) return
        val afk = o.get("run").asString
        if (o.get("by").asString == "game") seat(o.get("sid").asString, afk, rest = true) else seat(null, afk)
    }

    /** 마지막 takeover 의 까닭과 번호 */
    fun told(): String? = last("takeover")?.let { it.get("by").asString + " " + it.get("run").asString }
}

/** 답을 "들어가도 됨"(in) / "쉬기"(rest) / "나가기"(leave + 누가 있는지) 로 */
private fun answer(r: WebBrowser.Res): String = when {
    r.status != 200 -> "${r.status} ${errorOf(r)}"
    flag(r, "leave") == true -> "leave " + (r.json!!.get("holder")?.asString ?: "-")
    flag(r, "rest") == true -> "rest"
    else -> "in"
}

/** 쉬는 폰이 무엇을 기다리는지 (시각을 넣어 준다. 기준 시간은 아래 시험 설정: 나간 뒤 1.5초, 꺼진 뒤 2.5초) */
private fun restUnit(c: Checks) {
    val game = Playing("pc", "g1", "게임", "s1", "u1", "a.example.org", 0, 0)
    fun rest() = Rest("pc", "g1", 0)
    c.check("쉬기: 게임이 자리에 있으면 언제까지나", rest().let { r -> (0..100).all { r.next(it * 60_000L, game, online = false) == Rest.Next.WAIT } })
    c.check("쉬기: 들어가는 중(켜져 있음)이면 기다리되 10분까지", rest().let { r ->
        (0..599).all { r.next(it * 1000L, null, online = true) == Rest.Next.WAIT } && (600..604).any { r.next(it * 1000L, null, online = true) == Rest.Next.RESUME }
    })
    c.check("쉬기: 게임이 꺼지면 잠깐 뒤 다시", rest().let { r -> r.next(1000, null, true) == Rest.Next.WAIT && r.next(3400, null, false) == Rest.Next.WAIT && r.next(3500, null, false) == Rest.Next.RESUME })
    c.check("쉬기: 소식이 끊겨 표시만 사라진 게임도 켜져 있으면 기다림", rest().let { r -> r.next(300_000, game, true) == Rest.Next.WAIT && r.next(301_000, null, true) == Rest.Next.WAIT && r.next(303_500, null, false) == Rest.Next.RESUME })
    c.check("쉬기: 스스로 나갔는데 다시 켜 달라고 하지 않으면 끝", rest().let { r -> r.left(1000); r.next(2499, null, true) == Rest.Next.WAIT && r.next(2500, null, true) == Rest.Next.END })
    c.check("쉬기: 나갔다가 곧 다시 들어오면 계속", rest().let { r -> r.left(1000); r.next(2000, game, true) == Rest.Next.WAIT && r.next(9000, game, true) == Rest.Next.WAIT })
}

fun appLinkTest(): Boolean {
    System.setProperty("jamsu.devLogin", "true")
    System.setProperty("jamsu.takeWaitMs", "1500")
    System.setProperty("jamsu.restStartMs", "1500")
    System.setProperty("jamsu.restGoneMs", "2500")
    val c = Checks("applink")
    val rig = LinkRig(File(TMP, "applink").also { it.deleteRecursively(); it.mkdirs() })
    try {
        restUnit(c)
        with(rig) { linkScenario(c) }
        with(rig) { npcScenario(c) }
        with(rig) { signOutScenario(c) }
        with(rig) { seatScenario(c) }
        with(rig) { gameScenario(c) }
        with(rig) { modScenario(c) }
        with(rig) { restartScenario(c) }
        with(rig) { phonesScenario(c) }
        with(rig) { phonesRestartScenario(c) }
    } finally {
        rig.apps.forEach { try { it.stop() } catch (_: Exception) { } }
    }
    return c.done()
}

private fun LinkRig.phone(br: WebBrowser, name: String = "Galaxy S24") = FakePhone(br.base, token(br, jsonOf("client" to "app", "device" to name)))

/** 연결과, 앱 토큰으로 할 수 있는 것 */
private fun LinkRig.linkScenario(c: Checks) {
    val (app, base, _) = launch("link", "admins=${offlineId("Steve")}\n")
    val web = user(base, "Steve")
    put(web, "s1", "play.example.org", more = jsonOf().also { it.add("joinCommands", JsonParser.parseString("[\"/login secret123\"]")) })
    val code = web.call("POST", "link/code").json!!.get("code").asString
    val claimed = claim(base, code, who = jsonOf("client" to "app", "device" to "Galaxy S24"))
    val phone = FakePhone(base, claimed.json?.get("token")?.asString.orEmpty())
    c.check("코드로 연결 → 토큰과 회원 이름", claimed.status == 200 && claimed.json!!.getAsJsonObject("member").get("name").asString == "Steve")
    c.check("기기 목록: 앱 · Galaxy S24", devices(web).any { it.get("kind").asString == "app" && it.get("label").asString == "앱 · Galaxy S24" })

    val id = devices(web).first { it.get("kind").asString == "app" }.get("id").asString
    val denied = listOf(
        "GET" to "me", "DELETE" to "account", "DELETE" to "accounts/${offlineId("Steve")}", "POST" to "terms", "POST" to "login/dev",
        "GET" to "license", "POST" to "license/redeem", "POST" to "license/deposit", "DELETE" to "license/deposit", "GET" to "presence",
        "POST" to "devices/$id/revoke", "POST" to "devices/$id/ops",
        "GET" to "servers/s1/chatlogs", "POST" to "servers/s1/chatlogs", "DELETE" to "servers/s1/chatlogs", "GET" to "servers/s1/chatlogs/2026-12-24",
        "GET" to "servers/s1", "GET" to "servers/s1/map", "POST" to "servers/s1/waypoints/other", "POST" to "servers/s1/menu", "POST" to "servers/s1/inventory/all",
        "GET" to "pack/${"0".repeat(40)}/fonts", "GET" to "admin/summary", "GET" to "admin/deposits", "GET" to "admin/members", "POST" to "admin/members/x/extend",
        "GET" to "admin/keys", "POST" to "admin/keys", "GET" to "admin/site", "PUT" to "admin/site", "GET" to "admin/staff", "POST" to "admin/staff",
        "GET" to "feedback/F1/pics/1", "GET" to "feedback/F1", "GET" to "admin/feedback", "POST" to "admin/feedback/F1", "DELETE" to "admin/feedback/F1/pics",
    )
    val leaks = denied.filter { (m, p) -> phone.call(m, p, if (m == "GET") null else JsonObject().also { if (p == "login/dev") it.addProperty("mode", "link") }).let { it.status != 403 || errorOf(it) != "not_allowed" } }
    c.check("app 토큰: 적어 두지 않은 경로 ${denied.size}개는 모두 403 not_allowed (주인의 앱이어도) $leaks", leaks.isEmpty())
    val allowed = listOf("GET" to "blocks", "POST" to "blocks", "POST" to "blocks/remove", "GET" to "servers/s1/waypoints", "GET" to "feedback", "POST" to "feedback",
        "POST" to "feedback/F1/pics", "POST" to "feedback/F1/messages", "POST" to "feedback/F1/seen", "DELETE" to "feedback/F1") +
        listOf("start", "leave", "stop", "chat", "suggest", "move", "map", "door", "npc", "waypoints", "waypoints/remove", "menu/click", "menu/open", "menu/close", "window/press", "death/clear",
            "inventory/use", "inventory/drop", "inventory/lock").map { "POST" to "servers/s1/$it" }
    val blocked = allowed.filter { (m, p) -> phone.call(m, p, if (m == "GET") null else JsonObject()).status.let { it == 403 || it == 401 || it >= 500 } }
    c.check("쓰는 경로 ${allowed.size}개는 열려 있음 $blocked", blocked.isEmpty())
    web.call("POST", "servers/s1/stop")
    c.check("서버 넣기·고치기·지우기와 '묻지 않기'", phone.call("PUT", "servers/p1", jsonOf("name" to "폰에서", "address" to "p.example.org", "account" to offlineId("Steve")).also { it.add("joinCommands", JsonParser.parseString("[\"/잠수\"]")) }).status == 200 &&
        phone.call("PUT", "servers/s1", jsonOf("name" to "고침", "address" to "play.example.org").also { it.add("joinCommands", JsonParser.parseString("[\"/login secret123\"]")) }).status == 200 &&
        phone.call("DELETE", "servers/p1").status == 200 && phone.call("POST", "settings", jsonOf("takeNoAsk" to true)).json?.getAsJsonObject("settings")?.get("takeNoAsk")?.asBoolean == true)
    c.check("웹 토큰은 자리를 알리지 않는다", errorOf(web.call("POST", "presence", jsonOf("run" to newRun(), "playing" to "s1"))) == "not_allowed")

    val full = FakeDevice(base, phone.token)
    // 앱에서 만드는 코드 (3.11.2): 게임만 이을 수 있다 — 게임이 할 수 있는 것은 모두 앱도 할 수 있어서, 훔친 앱 토큰으로 더 얻는 것이 없다
    fun made() = phone.call("POST", "link/code").json?.get("code")?.asString.orEmpty()
    val forGame = made()
    val asApp = claim(base, forGame, who = jsonOf("client" to "app", "device" to "남의 폰"))
    c.check("앱이 만든 코드로는 다른 폰을 연결하지 못함", forGame.length == 9 && asApp.status == 400 && errorOf(asApp) == "bad_code" && devices(web).none { it.get("label").asString.contains("남의 폰") })
    val ears = FakeDevice(base, phone.token).also { it.listen(all = true) }
    val joined = claim(base, forGame)
    c.check("같은 코드로 게임은 연결됨, 앱에 소식이 감 (코드 창을 닫게)", joined.status == 200 && joined.json!!.getAsJsonObject("member").get("name").asString == "Steve" &&
        waitFor(2000) { ears.last("newDevice")?.let { it.get("kind").asString == "game" && it.get("label").asString == "게임 · 26.4.1 (Windows)" } == true })
    c.check("그 게임으로 목록이 보이고, 코드는 한 번만", FakeGame(base, joined.json!!.get("token").asString).let { g -> g.listen() == 200 && g.on("s1") == false } && errorOf(claim(base, forGame)) == "bad_code")
    val onWeb = web.call("POST", "link/code").json!!.get("code").asString
    val older = made()
    val newer = made()
    c.check("새 코드를 만들면 같은 곳에서 만든 앞의 것만 무효 (웹의 것과 앱의 것은 서로 지우지 않음)", errorOf(claim(base, older)) == "bad_code" && claim(base, onWeb).status == 200 && claim(base, newer).status == 200)
    ears.hang()
    c.check("전체 소식: 이용 기간·서버(자동 명령어까지)·설정", full.listen(all = true) == 200 && full.last("hello")!!.let { h ->
        h.getAsJsonObject("license").get("active").asBoolean && h.getAsJsonObject("member").getAsJsonObject("settings").get("takeNoAsk").asBoolean &&
            h.getAsJsonArray("sessions").single().asJsonObject.getAsJsonObject("entry").toString().contains("secret123")
    })
    phone.listen()
    c.check("가벼운 소식에는 자동 명령어가 없다", phone.last("hello")!!.let { it.has("servers") && !it.toString().contains("secret123") })
    app.site.save(app.site.get().copy(plans = listOf(kr.jamsuham.cloud.PlanRec("p30", "30일", 30, 3000, 2)), bank = "시험은행"))
    val desk = web.watch()
    user(base, "Buyer").call("POST", "license/deposit", jsonOf("plan" to "p30", "depositor" to "입금자이름"))
    c.check("주인의 앱에는 입금 소식(이름·금액)이 가지 않음, 웹에는 감", waitFor(2000) { desk.any { it.contains("입금자이름") } } && full.seen.none { it.second.toString().contains("입금자이름") } && full.count("deposit") == 0)
    phone.seat("s1", "afk-0000001")
    c.check("앱에서 연결 끊기 → 표시와 소식이 끊김", holderOf(web, "s1") == "app" && phone.call("POST", "logout").status == 200 && waitFor(3000) { holderOf(web, "s1") == null && !phone.open && !full.open })
    c.check("이름 없이 연결하면 앱 · 휴대폰", token(web, jsonOf("client" to "app")).isNotEmpty() && devices(web).any { it.get("label").asString == "앱 · 휴대폰" })
}

/** 누를 NPC (3.14.0): 바뀌면 소식으로, 그 뒤에 붙은 화면은 처음 소식에서 안다 */
private fun LinkRig.npcScenario(c: Checks) {
    val (_, base, runner) = launch("npc")
    val web = user(base, "Steve")
    put(web, "s1", "play.example.org")
    val phone = phone(web)
    fun screen() = FakeDevice(base, phone.token).also { it.listen(all = true) }
    fun FakeDevice.atFirst() = last("hello")!!.getAsJsonArray("sessions").single().asJsonObject.get("npc")
    start(web, "s1")
    val run = runner.runs.last().also { it.online() }
    val early = screen()
    val want = NpcRef(7, "상점 주인").json()
    run.npc = NpcRef(7, "상점 주인")
    val heard = waitFor(3000) { early.last("npc")?.let { it.get("sid").asString == "s1" && it.get("npc") == want } == true }
    c.check("누를 NPC 소식 (번호와 이름), 나중에 붙은 화면은 처음 소식에서 앎", early.atFirst() == null && heard && screen().atFirst() == want)
    web.call("POST", "servers/s1/stop")
    c.check("끊으면 누를 것이 없음", waitFor(3000) { early.last("npc")?.get("npc")?.isJsonNull == true } && screen().atFirst() == null)
}

/** 잃어버린 폰을 웹에서 로그아웃시키면 그 폰에서 만든 코드로 이은 게임도 끊긴다 (3.11.2) */
private fun LinkRig.signOutScenario(c: Checks) {
    val (_, base, _) = launch("signout")
    val web = user(base, "Steve")
    put(web, "s1", "play.example.org")
    val lost = phone(web, "Lost")
    val mine = phone(web, "Mine")
    fun codeOf(phone: FakePhone) = phone.call("POST", "link/code").json!!.get("code").asString
    fun gameOf(phone: FakePhone) = FakeGame(base, claim(base, codeOf(phone)).json!!.get("token").asString).also { it.listen() }
    val theirs = gameOf(lost)
    val myGame = gameOf(mine)
    val webGame = game(web).also { it.listen() }
    theirs.playing("s1")
    val pending = codeOf(lost)
    val seenBefore = holderOf(web, "s1")
    val out = web.call("POST", "devices/${devices(web).first { it.get("label").asString == "앱 · Lost" }.get("id").asString}/revoke")
    c.check("폰을 로그아웃시키면 그 폰에서 이은 게임도 함께 (소식·표시·토큰)", seenBefore == "game" && out.status == 200 && out.json!!.getAsJsonArray("games")?.size() == 1 &&
        waitFor(3000) { !theirs.open && holderOf(web, "s1") == null } && theirs.playing("s1").status == 401 && lost.call("GET", "blocks").status == 401)
    c.check("다른 폰과 웹에서 이은 게임은 그대로", myGame.open && webGame.open && myGame.playing(null).status == 200 && webGame.playing(null).status == 200)
    c.check("로그아웃시킨 폰이 만들어 둔 코드도 못 씀", errorOf(claim(base, pending)) == "bad_code")
    c.check("폰에서 스스로 연결을 끊은 것이면 게임은 남음", mine.call("POST", "logout").status == 200 && myGame.playing(null).status == 200 && myGame.open)
}

/** 폰 ↔ 클라우드 ↔ 다른 폰 */
private fun LinkRig.seatScenario(c: Checks) {
    val (_, base, runner) = launch("seat")
    val web = user(base, "Steve")
    web.call("POST", "login/dev", jsonOf("name" to "Alex", "mode" to "link"))
    put(web, "s1", "play.example.org", offlineId("Steve"))
    put(web, "s1b", "PLAY.example.org:25565", offlineId("Steve"))
    put(web, "s1c", "play.example.org", offlineId("Alex"))
    val phone = phone(web).also { it.listen() }
    val game = game(web).also { it.listen() }

    c.check("없는 서버 → 404, 이상한 번호 → 400", phone.seat("nope", newRun()).status == 404 && phone.seat("s1", "a b").status == 400)
    val a1 = newRun()
    c.check("빈 자리 → 들어가도 됨", answer(phone.seat("s1", a1)) == "in" && answer(phone.seat("s1", a1)) == "in")
    c.check("웹의 표시: 폰, 기기 이름, 서버", holdersOf(web, "s1").single().let { it.get("holder").asString == "app" && it.get("label").asString == "앱 · Galaxy S24" && !it.has("rest") && it.get("account").asString == offlineId("Steve") })
    c.check("게임이 보기에는 잠수 중 (같은 주소의 다른 항목도, 다른 계정은 아님)", waitFor(2000) { game.on("s1") == true && game.on("s1b") == true && game.on("s1c") == false } &&
        game.seen.last { it.first == "status" && it.second.get("sid").asString == "s1" }.second.getAsJsonObject("status").let { it.get("state").asString == "ONLINE" && it.get("message").asString == "폰에서 잠수 중" && it.has("onlineSinceMs") })
    val asked = start(web, "s1")
    c.check("웹에서 그냥 켜면 409 in_use app canTake", asked.status == 409 && asked.json!!.let { it.get("holder").asString == "app" && it.get("canTake").asBoolean && !it.get("canForce").asBoolean && it.get("label").asString == "앱 · Galaxy S24" })
    c.check("같은 주소·같은 계정의 다른 항목도 막고, 다른 계정이면 켜짐", errorOf(start(web, "s1b")) == "in_use" && start(web, "s1c").status == 200)
    web.call("POST", "servers/s1c/stop")

    var t0 = System.currentTimeMillis()
    val taken = start(web, "s1", "take" to true)
    c.check("웹에서 이어받기 → 폰에 takeover start, 나오면 바로 켬 (${System.currentTimeMillis() - t0}ms)", taken.status == 200 && phone.told() == "start $a1" && System.currentTimeMillis() - t0 < 1200 && holderOf(web, "s1") == "cloud")
    c.check("그 번호로 또 알리면 나가라 (클라우드)", answer(phone.seat("s1", a1)) == "leave cloud" && holdersOf(web, "s1").size == 1)

    // 클라우드가 있는 자리
    val run1 = runner.runs.last().also { it.online() }
    val a2 = newRun()
    val seen = web.watch()
    c.check("클라우드가 있으면 묻게 함, 클라우드는 그대로", answer(phone.seat("s1", a2)) == "leave cloud" && run1.stops == 0 && holderOf(web, "s1") == "cloud")
    c.check("폰이 이어받기 → 클라우드가 꺼진 뒤 답, 채팅에 안내", answer(phone.seat("s1", a2, take = true)) == "in" && run1.stops == 1 && holdersOf(web, "s1").single().get("holder").asString == "app" &&
        waitFor(2000) { seen.any { it.contains("폰에서 이어받아 잠수를 끊었습니다") } } && waitFor(2000) { game.on("s1") == true })

    // 답이 없는 폰, 소식 연결이 없는 폰
    phone.polite = false
    t0 = System.currentTimeMillis()
    c.check("답이 없는 폰 → 정한 시간만 기다리고 켬", start(web, "s1", "take" to true).status == 200 && System.currentTimeMillis() - t0 in 1300..3500)
    c.check("그 폰의 다음 알림에 나가라고 답함", answer(phone.seat("s1", a2)) == "leave cloud")
    runner.runs.last().let { it.online(); it.delivers = false }
    t0 = System.currentTimeMillis()
    c.check("끊기지 않는 클라우드도 정한 시간만 기다림", answer(phone.seat("s1", a2, take = true)) == "in" && System.currentTimeMillis() - t0 in 1300..3500)
    runner.runs.last().let { it.delivers = true; it.stop() }
    phone.polite = true
    val deaf = phone(web, "Tab")
    deaf.seat("s1c", newRun())
    t0 = System.currentTimeMillis()
    c.check("소식 연결이 없는 폰은 기다리지 않음", start(web, "s1c", "take" to true).status == 200 && System.currentTimeMillis() - t0 < 1000)
    web.call("POST", "servers/s1c/stop")

    // 다른 폰
    deaf.listen()
    val b1 = newRun()
    val other = deaf.seat("s1", b1)
    c.check("다른 폰이 있으면 그 이름과 함께 묻게 함", answer(other) == "leave app" && other.json!!.get("label").asString == "앱 · Galaxy S24")
    c.check("다른 폰이 이어받기 → 앞의 폰은 나감", answer(deaf.seat("s1", b1, take = true)) == "in" && phone.told() == "start $a2" && holdersOf(web, "s1").single().get("label").asString == "앱 · Tab")

    // 이어받기를 기다리는 사이 (답이 없는 폰이라 1.5초 기다린다)
    fun <T> meanwhile(ask: () -> T, then: () -> Unit): T = CompletableFuture.supplyAsync(ask).also { Thread.sleep(400); then() }.get()
    deaf.polite = false
    val cut = meanwhile({ start(web, "s1", "take" to true) }) { game.call("POST", "servers/s1/stop", JsonObject()) }
    c.check("폰이 나오기를 기다리는 사이 끊기를 누르면 켜지 않음", cut.status == 400 && holders(web).isEmpty())
    deaf.seat("s1", newRun(), take = true)
    val beaten = meanwhile({ start(web, "s1", "take" to true) }) { game.playing("s1") }
    c.check("기다리는 사이 게임이 들어오면 게임이 이김", errorOf(beaten) == "in_use" && beaten.json!!.get("holder").asString == "game" && holdersOf(web, "s1").any { it.get("holder").asString == "game" } && game.count("takeover") == 0)
    game.playing(null)
    holdersOf(web, "s1").forEach { _ -> web.call("POST", "servers/s1/stop") }
    start(web, "s1")
    runner.runs.last().let { it.online(); it.delivers = false }
    val late = meanwhile({ phone.seat("s1", newRun(), take = true) }) { game.playing("s1") }
    // 끊으라는 말이 닿지 않는 실행기라 클라우드 표시는 아직 남아 있다
    c.check("폰이 이어받는 사이 게임이 들어와도 같음", answer(late) == "leave game" && holdersOf(web, "s1").map { it.get("holder").asString }.let { "game" in it && "app" !in it })
    game.playing(null)
    runner.runs.last().let { it.delivers = true; it.stop() }
    waitFor(2000) { holders(web).isEmpty() }
    start(web, "s1")
    runner.runs.last().let { it.online(); it.delivers = false }
    c.check("폰이 이어받는 사이 끊기를 누르면 들어가지 않음", answer(meanwhile({ phone.seat("s1", newRun(), take = true) }) { web.call("POST", "servers/s1/stop") }) == "leave -")
    runner.runs.last().let { it.delivers = true; it.stop() }
    waitFor(2000) { holders(web).isEmpty() }
    deaf.polite = true
    deaf.seat("s1", b1)

    // 앱이 다시 켜져 새 번호로
    val b2 = newRun()
    c.check("같은 폰이 새 번호로 → 앞의 것을 대신함", answer(deaf.seat("s1", b2)) == "in" && holdersOf(web, "s1").size == 1)

    // 끄기
    c.check("웹에서 끄면 폰에 takeover stop, 표시가 사라짐", web.call("POST", "servers/s1/stop").status == 200 && waitFor(2000) { deaf.told() == "stop $b2" } && holderOf(web, "s1") == null && waitFor(2000) { game.on("s1") == false })
    val b3 = newRun()
    deaf.polite = false
    deaf.seat("s1", b3)
    c.check("게임 화면의 끄기도 같음, 못 들은 폰의 다음 알림에는 나가라 (있는 쪽 없음)", game.call("POST", "servers/s1/stop", JsonObject()).status == 200 && waitFor(2000) { deaf.told() == "stop $b3" } &&
        holderOf(web, "s1") == null && answer(deaf.seat("s1", b3)) == "leave -" && holderOf(web, "s1") == null)
    deaf.polite = true
    val b4 = newRun()
    c.check("새로 켜면 들어감", answer(deaf.seat("s1", b4)) == "in" && answer(deaf.seat(null, b4)) == "in")
    val b5 = newRun()
    deaf.seat("s1", b5)
    put(web, "s1", "moved.example.org")
    c.check("폰이 들어가 있는 동안 주소를 고쳐도 웹에서 보이고 묻고 꺼짐", game.on("s1") == true && start(web, "s1").json?.get("holder")?.asString == "app" &&
        web.call("POST", "servers/s1/stop").status == 200 && waitFor(2000) { deaf.told() == "stop $b5" } && holders(web).isEmpty())
    put(web, "s1", "play.example.org")

    // 나가기, 기기 정리, 서버 지우기
    val a3 = newRun()
    phone.seat("s1", a3)
    c.check("나왔다고 알림 → 표시가 사라짐", answer(phone.seat(null, a3)) == "in" && holderOf(web, "s1") == null)
    phone.seat("s1c", a3)
    phone.seat("s1", newRun())
    c.check("서버를 지우면 그 서버의 표시만 사라지고 다음 알림은 404", web.call("DELETE", "servers/s1c").status == 200 && phone.seat("s1c", a3).status == 404 && holders(web).size == 1)
    web.call("POST", "devices/${devices(web).first { it.get("label").asString == "앱 · Galaxy S24" }.get("id").asString}/revoke")
    c.check("웹에서 기기를 로그아웃시키면 표시와 소식이 끊김", waitFor(3000) { holders(web).isEmpty() && !phone.open } && phone.count("bye") == 1 && phone.seat("s1", a3).status == 401)

    // 이용 기간이 없는 회원
    val (freeApp, freeBase, _) = launch("free", premiumMode = "list")
    val free = user(freeBase, "Poor")
    put(free, "s1", "play.example.org")
    val freePhone = phone(free)
    c.check("이용 기간이 없어도 폰 자리는 됨, 클라우드는 402", start(free, "s1").status == 402 && answer(freePhone.seat("s1", newRun())) == "in" && start(free, "s1", "take" to true).status == 402 && holderOf(free, "s1") == "app")
    val now = System.currentTimeMillis()
    val day = 86_400_000L
    val device = freeApp.store.allTokens().single { it.kind == "app" }
    fun list() = freeApp.store.servers(device.memberId!!).entries.size
    freeApp.sessions.sweepLicenses(now)
    device.lastSeenAt = now + 5 * day
    freeApp.sessions.sweepLicenses(now + 8 * day)
    c.check("이용 기간이 없어도 폰이나 게임을 쓰는 동안은 서버 목록을 남김", list() == 1)
    freeApp.sessions.sweepLicenses(now + 13 * day)
    c.check("7일 동안 쓰지 않으면 지움", list() == 0)
}

/** 폰 ↔ 게임: 게임이 들어오면 폰은 쉬고, 끝나면 돌아온다 */
private fun LinkRig.gameScenario(c: Checks) {
    val (_, base, runner) = launch("game")
    val web = user(base, "Steve")
    put(web, "s1", "play.example.org")
    val phone = phone(web).also { it.listen() }
    val game = game(web).also { it.listen() }
    fun takeSeat() = game.call("POST", "servers/s1/stop", jsonOf("take" to true, "run" to game.run))
    fun restore() = game.call("POST", "servers/s1/start", jsonOf("restore" to true))
    fun resting() = holdersOf(web, "s1").firstOrNull { it.get("holder").asString == "app" }?.get("rest")?.asBoolean

    // 모드 1.0.0 의 차례 그대로: 끄기(take) → on 이 꺼지면 들어감 → 플레이 중 → 나옴 → 다시 켜기
    val a = newRun()
    phone.polite = false
    phone.seat("s1", a)
    waitFor(2000) { game.on("s1") == true }
    takeSeat()
    c.check("들어가려는 게임 → 폰에 takeover game, 답하기 전에는 아직 켜져 있음", waitFor(2000) { phone.told() == "game $a" } && game.on("s1") == true)
    c.check("못 들은 폰의 알림에도 쉬라고 답함", answer(phone.seat("s1", a)) == "rest" && game.on("s1") == true)
    c.check("폰이 쉰다고 하면 꺼진 것으로 보임, 웹에는 쉬는 중", answer(phone.seat("s1", a, rest = true)) == "rest" && waitFor(2000) { game.on("s1") == false } && resting() == true)
    phone.polite = true
    val p = game.playing("s1")
    c.check("플레이 중 → took (폰을 비켜 세웠다)", flag(p, "took") == true && flag(p, "leave") == false && holdersOf(web, "s1").map { it.get("holder").asString }.toSet() == setOf("app", "game"))
    Thread.sleep(3500)
    c.check("플레이하는 동안 계속 쉼", resting() == true && phone.count("resume") == 0 && flag(game.playing("s1"), "took") == true)
    c.check("게임 중에 켜면 게임이 있다고", start(web, "s1").json!!.get("holder").asString == "game")
    game.playing(null)
    val launches = runner.runs.size
    c.check("나온 뒤 다시 켜기 → 폰이 돌아오고 클라우드는 켜지 않음", restore().status == 200 && waitFor(2000) { phone.last("resume")?.get("run")?.asString == a } && runner.runs.size == launches &&
        waitFor(2000) { game.on("s1") == true } && resting() == null)
    c.check("쉬고 있다던 폰의 알림에 들어가도 된다고", answer(phone.seat("s1", a, rest = true)) == "in" && answer(phone.seat("s1", a)) == "in")

    // 알리지 않고 바로 들어온 게임 (목록이 늦었거나 폰의 소식이 늦음)
    c.check("바로 들어온 게임도 폰을 쉬게 하고 took", flag(game.playing("s1"), "took") == true && waitFor(2000) { resting() == true })
    phone.polite = false
    game.playing(null)
    c.check("나갔는데 다시 켜 달라고 하지 않으면 폰도 끝", waitFor(4000) { phone.told() == "end $a" } && holders(web).isEmpty() && answer(phone.seat("s1", a, rest = true)) == "leave -")
    phone.polite = true

    // 들어가는 중인 게임, 꺼진 게임
    val b = newRun()
    phone.seat("s1", b)
    takeSeat()
    waitFor(2000) { resting() == true }
    Thread.sleep(3500)
    c.check("들어가는 중(소식 연결이 살아 있음)이면 돌아오지 않음", resting() == true && phone.count("resume") == 1)
    c.check("들어가지 못해 다시 켜기 → 폰이 돌아옴", restore().status == 200 && waitFor(2000) { phone.last("resume")?.get("run")?.asString == b })
    phone.seat("s1", b)
    takeSeat()
    waitFor(2000) { resting() == true }
    game.hang()
    // 서버는 끊긴 소식 연결을 다음에 보낼 때(보통 15초마다 오는 ping) 안다 → 보낼 것을 만들어 준다
    repeat(3) { put(web, "s2", "other$it.example.org"); Thread.sleep(200) }
    val closed = System.currentTimeMillis()
    c.check("게임이 꺼지면 잠깐 뒤 폰이 돌아옴", resting() == true && waitFor(8000) { phone.count("resume") == 3 } && System.currentTimeMillis() - closed > 1000)
    waitFor(3000) { !game.open }
    game.listen()

    // 게임이 있는 자리에 폰이 들어가려 할 때
    game.playing("s1")
    waitFor(2000) { resting() == true }
    phone.seat(null, b)
    val d = newRun()
    val ask = phone.seat("s1", d)
    c.check("게임이 있으면 묻게 함", answer(ask) == "leave game" && ask.json!!.get("label").asString == "게임 · 26.4.1 (Windows)")
    c.check("끝나면 들어가겠다고 하면 쉬며 기다림", answer(phone.seat("s1", d, rest = true)) == "rest" && resting() == true && flag(game.playing("s1"), "took") == true)
    game.playing(null)
    c.check("그 게임이 나가고 다시 켜면 들어감", restore().status == 200 && waitFor(2000) { phone.last("resume")?.get("run")?.asString == d })
    game.playing("s1")
    waitFor(2000) { resting() == true }
    c.check("쉬던 폰이 지금 들어가기(이어받기) → 게임이 나옴", answer(phone.seat("s1", d, take = true)) == "in" && game.count("takeover") == 1 && holdersOf(web, "s1").single().get("holder").asString == "app")
    game.polite = false
    game.playing("s1")
    waitFor(2000) { resting() == true }
    c.check("답이 없는 게임이면 다음 알림에 나가라고", answer(phone.seat("s1", d, take = true)) == "in" && flag(game.playing("s1"), "leave") == true)
    game.polite = true
    game.playing(null)

    // 쉬는 동안 웹에서
    game.playing("s1")
    waitFor(2000) { resting() == true }
    c.check("웹에서 이어받으면 게임도 쉬던 폰도 끝", start(web, "s1", "take" to true).status == 200 && waitFor(2000) { phone.told() == "start $d" } && holdersOf(web, "s1").single().get("holder").asString == "cloud")
    web.call("POST", "servers/s1/stop")
    val e = newRun()
    phone.seat("s1", e)
    game.playing("s1")
    waitFor(2000) { resting() == true }
    web.call("POST", "servers/s1/stop")
    c.check("웹에서 끄면 쉬던 폰만 끝, 게임은 그대로", waitFor(2000) { phone.told() == "stop $e" } && holdersOf(web, "s1").single().get("holder").asString == "game")
    game.playing(null)
    c.check("쉬는 폰을 웹에서 껐으면 게임이 나와도 저절로 켜지 않음", errorOf(restore()) == "turned_off" && holders(web).isEmpty())
    c.check("게임 화면에서 직접 켜는 것은 됨", game.call("POST", "servers/s1/start", JsonObject()).status == 200 && holderOf(web, "s1") == "cloud")
    runner.runs.last().online()
    c.check("게임이 끊은 클라우드 잠수는 되돌림", flag(game.playing("s1"), "took") == true && game.playing(null).status == 200 && restore().status == 200 && holderOf(web, "s1") == "cloud")
    runner.runs.last().online()
    web.call("POST", "servers/s1/stop")
    takeSeat()
    game.playing("s1")
    game.playing(null)
    c.check("끊기를 누르자마자 들어간 게임이 나와도 켜지 않음", errorOf(restore()) == "turned_off")
    val f = newRun()
    phone.seat("s1", f)
    game.playing("s1")
    waitFor(2000) { resting() == true }
    phone.seat(null, f)
    game.playing(null)
    c.check("쉬는 폰을 폰에서 꺼도 같음", errorOf(restore()) == "turned_off" && holders(web).isEmpty())

    // 쉬는 폰이 있는 자리에 다른 폰
    val tab = phone(web, "Tab").also { it.listen() }
    val g = newRun()
    phone.seat("s1", g)
    game.playing("s1")
    waitFor(2000) { resting() == true }
    game.playing(null)
    val t = newRun()
    c.check("게임이 나온 자리에 다른 폰이 들어가면 쉬던 폰은 끝, 되돌리기는 들어간 폰의 것", answer(tab.seat("s1", t)) == "in" && waitFor(2000) { phone.told() == "start $g" } &&
        restore().status == 200 && holdersOf(web, "s1").single().get("label").asString == "앱 · Tab" && phone.last("resume")?.get("run")?.asString != g)
}

/** 모드는 나온 뒤 그 서버에 켜진 잠수나 다른 게임·폰의 표시가 보이면 되돌리지 않는다 (Play.turnBackOn) → 그 게임을 기다리는 폰, 튕긴 앞 게임이 그렇게 보이면 안 된다 */
private fun LinkRig.modScenario(c: Checks) {
    val (_, base, runner) = launch("mod")
    val web = user(base, "Steve")
    put(web, "s1", "play.example.org")
    val phone = phone(web).also { it.listen() }
    val game = game(web).also { it.listen() }
    /** 그 게임이 마지막으로 받은 표시 */
    fun shown(g: FakeGame) = g.seen.last { it.second.has("presence") }.second.getAsJsonArray("presence").map { it.asJsonObject.get("holder").asString }
    fun again() = FakeGame(base, game.token).also { it.listen() }

    val a = newRun()
    phone.seat("s1", a)
    c.check("게임이 받는 표시: 잠수 중인 폰", waitFor(2000) { shown(game) == listOf("app") })
    game.call("POST", "servers/s1/stop", jsonOf("take" to true, "run" to game.run))
    game.playing("s1")
    waitFor(2000) { holders(web).size == 2 }
    c.check("게임을 기다리는 폰은 게임의 소식에 없음 (새로 붙어도), 웹에는 있음", waitFor(2000) { shown(game) == listOf("game") } && shown(again()) == listOf("game") && holders(web).size == 2)
    game.playing(null)
    c.check("나오면 아무도 없는 것으로 보임", waitFor(2000) { shown(game).isEmpty() } && game.on("s1") == false)
    game.call("POST", "servers/s1/start", JsonObject())
    waitFor(2000) { phone.count("resume") == 1 }

    // 인터넷이 끊겨 답이 없는 폰
    phone.polite = false
    phone.hang()
    game.call("POST", "servers/s1/stop", jsonOf("take" to true, "run" to game.run))
    game.playing("s1")
    c.check("답이 없는 폰도 게임이 들어왔으면 나온 것", waitFor(2000) { game.on("s1") == false } && holdersOf(web, "s1").any { it.has("rest") })
    c.check("늦은 알림에는 쉬라고 답하고, 게임에는 그대로 꺼진 것", answer(phone.seat("s1", a)) == "rest" && game.on("s1") == false)
    game.playing(null)
    val launches = runner.runs.size
    c.check("나온 뒤 다시 켜기 → 폰의 다음 알림에 들어가도 된다고", game.call("POST", "servers/s1/start", JsonObject()).status == 200 && answer(phone.seat("s1", a)) == "in" && runner.runs.size == launches)
    phone.seat(null, a)

    // 플레이하다 튕겨서 게임을 다시 켬 (새 번호)
    start(web, "s1")
    runner.runs.last().online()
    c.check("플레이 중 → 클라우드 잠수를 끊음", flag(game.playing("s1"), "took") == true)
    game.hang()
    repeat(3) { put(web, "s2", "other$it.example.org"); Thread.sleep(200) } // 서버가 끊긴 연결을 알아채게
    val next = again()
    c.check("다시 켠 게임이 앞의 것을 대신하고, 끊은 잠수도 이어서 앎", flag(next.playing("s1"), "took") == true && holdersOf(web, "s1").size == 1)
    val quick = again()
    c.check("앞 게임의 소식 연결이 아직 끊기지 않았어도 같음", next.open && flag(quick.playing("s1"), "took") == true && holdersOf(web, "s1").size == 1)
    next.playing(null)
    c.check("늦게 온 앞 게임의 나왔다는 말은 새 게임과 상관없음", holderOf(web, "s1") == "game" && flag(quick.playing("s1"), "took") == true)
    quick.playing(null)
    c.check("나오면 되돌림", waitFor(2000) { shown(quick).isEmpty() } && quick.call("POST", "servers/s1/start", jsonOf("restore" to true)).status == 200 && holderOf(web, "s1") == "cloud")
}

/** 우리 서버를 다시 켰을 때 */
private fun LinkRig.restartScenario(c: Checks) {
    val (app, base, _) = launch("boot")
    val web = user(base, "Steve")
    put(web, "s1", "play.example.org")
    val phone = phone(web).also { it.listen() }
    val game = game(web).also { it.listen() }
    val a = newRun()
    phone.seat("s1", a)
    game.playing("s1")
    waitFor(2000) { holdersOf(web, "s1").any { it.has("rest") } }
    app.stop()
    val again = CloudApp(app.config).also { it.scheduler.add(FakeRunner("x")); it.start(); apps += it }
    val phone2 = FakePhone(base, phone.token).also { it.listen() }
    val game2 = FakeGame(base, game.token, game.run)
    c.check("다시 켠 뒤 쉬는 중이라고 하면 모르는 번호라도 기다리게 함", answer(phone2.seat("s1", a, rest = true)) == "rest")
    Thread.sleep(1000)
    game2.listen()
    game2.playing("s1")
    Thread.sleep(3500)
    c.check("게임이 다시 알려 오면 계속 쉼", phone2.count("resume") == 0 && holdersOf(web, "s1").size == 2)
    phone2.seat(null, a)
    game2.playing(null)
    val b = newRun()
    phone2.seat("s1", b, rest = true)
    c.check("게임이 나타나지 않으면 들어감", waitFor(6000) { phone2.last("resume")?.get("run")?.asString == b } && again.sessions.presenceOf(again.store.allMembers().single().id).size() == 1)
}

/** 그 화면이 들은 것으로 본 [sid] 잠수: 들어와 있는 폰들의 이름(모르면 null)과 상태 */
private fun shown(ears: FakeDevice, sid: String): Pair<List<String>?, String?> {
    var phones: List<String>? = null
    var state: String? = null
    fun read(o: JsonObject) {
        o.getAsJsonArray("phones")?.let { list -> phones = list.map { it.asJsonObject.get("label").asString.removePrefix("앱 · ") } }
        o.getAsJsonObject("status")?.let { state = it.get("state").asString }
    }
    for ((type, o) in ears.seen) when (type) {
        "hello" -> o.getAsJsonArray("sessions").map { it.asJsonObject }.firstOrNull { it.getAsJsonObject("entry").get("id").asString == sid }?.let { read(it) }
        "entry" -> o.getAsJsonObject("session").let { if (it.getAsJsonObject("entry").get("id").asString == sid) read(it) }
        "phones", "status" -> if (o.get("sid").asString == sid) read(o)
    }
    return phones to state
}

/** 클라우드 잠수 하나에 폰마다 따로 들어가고 나가기 (3.12.0) */
private fun LinkRig.phonesScenario(c: Checks) {
    val (_, base, runner) = launch("phones")
    val web = user(base, "Steve")
    put(web, "s1", "play.example.org")
    val a = phone(web, "Phone A").also { it.listen() }
    val b = phone(web, "Phone B").also { it.listen() }
    // 들어가지 않는 셋째 폰의 화면으로 듣는다
    val old = phone(web, "Old")
    val ears = FakeDevice(base, old.token).also { it.listen(all = true) }
    val game = game(web).also { it.listen() }
    fun FakePhone.go(vararg how: Pair<String, Any?>) = call("POST", "servers/s1/start", jsonOf(*how))
    fun FakePhone.out() = call("POST", "servers/s1/leave").status
    fun sees(state: String, vararg phones: String) = waitFor(3000) { shown(ears, "s1") == phones.toList() to state }
    fun stopOnWeb() = web.call("POST", "servers/s1/stop").status == 200 && waitFor(3000) { shown(ears, "s1").second == "STOPPED" }
    /** 켜진(접속한) 잠수 */
    fun run() = runner.runs.last().also { it.online() }

    // 들어가고 나가기
    val from = ears.seen.size
    c.check("A폰이 켜면 A폰만 들어와 있음", a.go().status == 200 && run().stops == 0 && sees("ONLINE", "Phone A"))
    val news = ears.seen.drop(from)
    c.check("누가 들어와 있는지를 상태보다 먼저 알림", news.indexOfFirst { it.first == "phones" } in 0 until news.indexOfFirst { it.first == "status" })
    val fresh = FakeDevice(base, b.token).also { it.listen(all = true) }
    c.check("새로 붙은 화면도 앎, 자기가 어느 기기인지도", shown(fresh, "s1") == listOf("Phone A") to "ONLINE" &&
        fresh.last("hello")!!.get("device")?.asString == devices(web).first { it.get("label").asString == "앱 · Phone B" }.get("id").asString)
    fresh.hang()
    val first = runner.runs.last()
    c.check("들어와 있지 않은 폰의 나가기는 아무 일도 없음", b.out() == 200 && first.stops == 0 && sees("ONLINE", "Phone A"))
    c.check("들어가기는 다시 접속하지 않고 더하기만", b.go().status == 200 && b.go().status == 200 && runner.runs.size == 1 && sees("ONLINE", "Phone A", "Phone B"))
    c.check("A폰이 나가도 잠수는 그대로", a.out() == 200 && first.stops == 0 && sees("ONLINE", "Phone B"))
    c.check("마지막 폰이 나가면 꺼짐", b.out() == 200 && first.stops == 1 && waitFor(3000) { shown(ears, "s1").second == "STOPPED" } && holderOf(web, "s1") == null)

    // 한꺼번에 끄기
    a.go()
    run()
    b.go()
    c.check("웹에서 끊고 다시 켜면 켠 폰만", stopOnWeb() && a.go().status == 200 && run().stops == 0 && sees("ONLINE", "Phone A"))
    b.go()
    c.check("폰의 잠수 끄기도 같음", a.call("POST", "servers/s1/stop").status == 200 && waitFor(3000) { shown(ears, "s1").second == "STOPPED" } && b.go().status == 200 && run().stops == 0 && sees("ONLINE", "Phone B"))
    a.go()
    c.check("들어온 적 없는 폰의 끊기(예전 앱)는 모두 끔", old.call("POST", "servers/s1/stop").status == 200 && runner.runs.last().stops == 1 && waitFor(3000) { shown(ears, "s1").second == "STOPPED" })

    // 폰이 아닌 쪽에서 켜기
    c.check("웹에서 켜면 아무 폰도 들어와 있지 않음", start(web, "s1").status == 200 && run().stops == 0 && sees("ONLINE"))
    c.check("그 잠수에 들어간 폰이 나가면 꺼짐", b.go().status == 200 && sees("ONLINE", "Phone B") && b.out() == 200 && runner.runs.last().stops == 1)
    a.go()
    run()
    stopOnWeb()
    c.check("게임 화면에서 켜도 아무 폰도 들어와 있지 않음", game.call("POST", "servers/s1/start", JsonObject()).status == 200 && run().stops == 0 && sees("ONLINE"))
    stopOnWeb()

    // 게임이 이어받았다가 되돌리기
    fun played() = game.call("POST", "servers/s1/stop", jsonOf("take" to true, "run" to game.run)).status == 200 && flag(game.playing("s1"), "took") == true
    a.go()
    run()
    b.go()
    val gameIn = played()
    val refused = old.go()
    game.playing(null)
    c.check("게임이 끊은 잠수를 되돌리면 들어와 있던 폰 그대로 (그 사이 거절된 폰은 아님)", gameIn && errorOf(refused) == "in_use" && game.call("POST", "servers/s1/start", jsonOf("restore" to true)).status == 200 &&
        run().stops == 0 && sees("ONLINE", "Phone A", "Phone B"))
    c.check("게임 화면의 '게임 나가고 잠수' 도 같음", played() && game.call("POST", "servers/s1/start", jsonOf("take" to true)).status == 200 && run().stops == 0 && sees("ONLINE", "Phone A", "Phone B"))
    stopOnWeb()
    b.seat("s1", newRun())
    game.playing("s1")
    waitFor(2000) { holdersOf(web, "s1").any { it.has("rest") } }
    c.check("폰의 직접 잠수를 이어받은 게임이 클라우드를 켜면, 예전에 들어와 있던 폰은 아님", game.call("POST", "servers/s1/start", jsonOf("take" to true)).status == 200 && run().stops == 0 && sees("ONLINE"))
    stopOnWeb()

    // 때가 겹칠 때
    game.polite = false
    game.playing("s1")
    val waiting = CompletableFuture.supplyAsync { a.go("take" to true) }.also { Thread.sleep(400) }
    val left = a.out()
    c.check("게임이 나오기를 기다리는 시작은 나가기로 취소됨", left == 200 && waiting.get().status == 400 && holdersOf(web, "s1").none { it.get("holder").asString == "cloud" })
    val before = runner.runs.size
    val both = listOf(a, b).map { p -> CompletableFuture.supplyAsync { p.go("take" to true) } }.also { Thread.sleep(400) }
    game.playing(null)
    c.check("게임이 나오기를 함께 기다린 두 폰은 둘 다 들어와 있음", both.all { it.get().status == 200 } && runner.runs.size == before + 1 && run().stops == 0 &&
        waitFor(3000) { shown(ears, "s1").let { (phones, state) -> phones?.sorted() == listOf("Phone A", "Phone B") && state == "ONLINE" } })
    stopOnWeb()
    game.polite = true
    a.go()
    val slow = run().also { it.delivers = false }
    val again = a.out() == 200 && slow.stops == 1 && b.go().status == 200 && old.go().status == 200
    val launches = runner.runs.size
    slow.delivers = true
    slow.stop()
    c.check("끄는 중에 다른 폰들이 들어가면 다 꺼진 뒤 다시 켜지고 그 폰들만", again && waitFor(4000) { runner.runs.size == launches + 1 } && run().stops == 0 && sees("ONLINE", "Phone B", "Old"))
    stopOnWeb()
    c.check("두 폰이 동시에 나가도 꺼짐 (20번)", (1..20).all {
        a.go()
        val run = run()
        b.go()
        listOf(a, b).map { p -> CompletableFuture.supplyAsync { p.out() } }.all { it.get() == 200 } && run.stops == 1 && waitFor(3000) { shown(ears, "s1").second == "STOPPED" }
    })
    a.go()
    run()
    val direct = answer(b.seat("s1", newRun(), take = true))
    val told = b.count("takeover")
    c.check("늦은 나가기는 다른 폰의 직접 잠수를 끊지 않음", direct == "in" && a.out() == 200 && b.count("takeover") == told && holdersOf(web, "s1").singleOrNull()?.get("label")?.asString == "앱 · Phone B")
    web.call("POST", "servers/s1/stop")

    // 연결이 끊긴 폰
    val lost = phone(web, "Lost")
    val gone = phone(web, "Gone")
    lost.go()
    val kept = run()
    gone.go()
    sees("ONLINE", "Lost", "Gone")
    web.call("POST", "devices/${devices(web).first { it.get("label").asString == "앱 · Lost" }.get("id").asString}/revoke")
    c.check("웹에서 폰을 로그아웃시키면 그 폰만 빠짐", kept.stops == 0 && sees("ONLINE", "Gone"))
    c.check("마지막 폰이 웹 연결을 끊어도 잠수는 그대로", gone.call("POST", "logout").status == 200 && sees("ONLINE") && kept.stops == 0)

    c.check("나가기는 폰만, 없는 서버는 404", listOf(web.call("POST", "servers/s1/leave"), game.call("POST", "servers/s1/leave")).all { it.status == 403 && errorOf(it) == "not_allowed" } &&
        a.call("POST", "servers/nope/leave").status == 404)
    c.check("가벼운 소식에는 들어와 있는 폰이 없음", (a.seen + b.seen + game.seen).none { "phones" in it.second.toString() })
    a.go()
    c.check("서버를 지우고 같은 이름으로 다시 넣으면 아무도 없음", sees("ONLINE", "Phone A") && web.call("DELETE", "servers/s1").status == 200 && put(web, "s1", "play.example.org").status == 200 && sees("IDLE"))
}

/** 우리 서버를 다시 켜도 들어와 있던 폰 그대로 */
private fun LinkRig.phonesRestartScenario(c: Checks) {
    val (app, base, runner) = launch("phonesboot")
    val web = user(base, "Steve")
    put(web, "s1", "play.example.org")
    val phones = listOf(phone(web, "Phone A"), phone(web, "Phone B"))
    for (p in phones) p.call("POST", "servers/s1/start", JsonObject())
    runner.runs.last().online()
    app.stop()
    val next = FakeRunner("x")
    CloudApp(app.config).also { it.scheduler.add(next); it.start(); apps += it }
    val ears = FakeDevice(base, phones[0].token).also { it.listen(all = true) }
    c.check("우리 서버를 다시 켜도 들어와 있던 폰 그대로 이어짐", waitFor(6000) { next.runs.size == 1 } && run { next.runs.last().online(); waitFor(3000) { shown(ears, "s1") == listOf("Phone A", "Phone B") to "ONLINE" } })
}
