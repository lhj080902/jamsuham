import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import kr.jamsuham.cloud.CloudApp
import kr.jamsuham.cloud.Config
import kr.jamsuham.cloud.Games
import kr.jamsuham.cloud.LinkCodes
import kr.jamsuham.cloud.jsonOf
import kr.jamsuham.cloud.randomId
import kr.jamsuham.core.LogLine
import kr.jamsuham.core.SessionState
import kr.jamsuham.core.SessionStatus
import kr.jamsuham.core.text.ChatText
import java.io.File
import java.io.InputStream
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

// 게임(마인크래프트 모드) 연결 시험 (3.10.0): 클라우드 서버를 이 프로그램 안에서 띄우고, 웹(쿠키)과 가짜 게임(Bearer)으로 요청한다.
// 마인크래프트 서버는 필요 없다 (잠수는 가짜 실행기 FakeRunner 가 받는다). 실행: harness gamelink

internal fun newRun() = "run-" + randomId().filter { it.isLetterOrDigit() }

/** 코드로 연결한 게임·폰처럼 요청하고 가벼운 소식을 모은다 */
internal open class FakeDevice(private val base: String, val token: String, val run: String = newRun()) {
    private val http: HttpClient = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).followRedirects(HttpClient.Redirect.NEVER).build()
    val seen = CopyOnWriteArrayList<Pair<String, JsonObject>>()
    @Volatile var open = false
    @Volatile private var stream: InputStream? = null

    private fun request(path: String) = HttpRequest.newBuilder(URI.create("$base/api/$path")).header("Authorization", "Bearer $token").header("X-Jamsu", "1")

    fun call(method: String, path: String, body: JsonObject? = null): WebBrowser.Res {
        val b = request(path).method(method, if (body != null) HttpRequest.BodyPublishers.ofString(body.toString()) else HttpRequest.BodyPublishers.noBody())
        val r = http.send(b.build(), HttpResponse.BodyHandlers.ofString())
        return WebBrowser.Res(r.statusCode(), try { JsonParser.parseString(r.body()) as? JsonObject } catch (_: Exception) { null })
    }

    /** 소식을 받을 때마다 (받은 스레드에서) */
    protected open fun heard(type: String, o: JsonObject) {}

    /** 소식 연결을 연다 ([all] = 화면이 쓰는 전체 소식). HTTP 상태 (200 이면 hello 까지 받은 뒤) */
    fun listen(all: Boolean = false): Int {
        val r = http.send(request(if (all) "events" else "events?only=control&run=$run").build(), HttpResponse.BodyHandlers.ofInputStream())
        if (r.statusCode() != 200) {
            r.body().close()
            return r.statusCode()
        }
        stream = r.body()
        open = true
        val hellos = count("hello")
        thread(isDaemon = true) {
            try {
                val lines = r.body().bufferedReader()
                var type = ""
                while (true) {
                    val l = lines.readLine() ?: break
                    if (l.startsWith("event: ")) type = l.substring(7)
                    if (l.startsWith("data: ")) {
                        val o = JsonParser.parseString(l.substring(6)).asJsonObject
                        seen += type to o
                        heard(type, o)
                    }
                }
            } catch (_: Exception) {
            } finally {
                open = false
            }
        }
        waitFor(5000) { count("hello") > hellos }
        return 200
    }

    fun hang() { stream?.close() }
    fun count(type: String) = seen.count { it.first == type }
    fun last(type: String): JsonObject? = seen.lastOrNull { it.first == type }?.second
    /** [sid] 서버의 마지막 on (hello 와 그 뒤의 status·entry 가운데 마지막 것) */
    fun on(sid: String): Boolean? {
        var on: Boolean? = null
        for ((type, o) in seen) when (type) {
            "hello" -> on = o.getAsJsonArray("servers").map { it.asJsonObject }.firstOrNull { it.get("id").asString == sid }?.get("on")?.asBoolean
            "status" -> if (o.get("sid").asString == sid) on = o.get("on").asBoolean
            "entry" -> o.getAsJsonObject("server").let { if (it.get("id").asString == sid) on = it.get("on").asBoolean }
        }
        return on
    }
}

/** 모드. [polite] = takeover 를 받으면 바로 나갔다고 알린다 */
internal class FakeGame(base: String, token: String, run: String = newRun()) : FakeDevice(base, token, run) {
    @Volatile var polite = true

    /** "이 서버에서 플레이 중" ([sid] = null 이면 나왔다) */
    fun playing(sid: String?): WebBrowser.Res =
        call("POST", "presence", jsonOf("run" to run).also { it.add("playing", sid?.let { s -> JsonPrimitive(s) } ?: JsonNull.INSTANCE) })

    override fun heard(type: String, o: JsonObject) {
        if (type == "takeover" && polite) playing(null)
    }
}

/** 한 프로그램 안에서 띄운 클라우드 서버와, 거기에 붙는 웹·게임·폰 (게임 연결 시험과 앱 연결 시험이 같이 쓴다) */
internal class LinkRig(private val root: File) {
    val apps = ArrayList<CloudApp>()
    private var ipSeq = 1

    fun launch(name: String, extra: String = "", capacity: Int = 100, premiumMode: String = "open"): Triple<CloudApp, String, FakeRunner> {
        val dir = File(root, name).also { it.mkdirs() }
        val port = ServerSocket(0).use { it.localPort }
        File(dir, "cloud.properties").writeText("port=$port\npremiumMode=$premiumMode\nlocalWorker=false\nallowPrivateTargets=true\nmaxSessionsPerMember=3\nmaxAccountsPerTarget=2\n$extra")
        val app = CloudApp(Config(File(dir, "cloud.properties")))
        val runner = FakeRunner("x", capacity)
        app.scheduler.add(runner)
        app.start()
        apps += app
        return Triple(app, "http://127.0.0.1:$port", runner)
    }
    fun browser(base: String) = WebBrowser(base).also { it.ip = "10.1.0.${ipSeq++}" }
    fun login(br: WebBrowser, name: String) = br.call("POST", "login/dev", jsonOf("name" to name))
    fun agree(br: WebBrowser) = br.call("POST", "terms", jsonOf("version" to br.call("GET", "info").json!!.get("termsVersion").asInt, "age" to "adult"))
    fun user(base: String, name: String) = browser(base).also { login(it, name); agree(it) }
    fun put(br: WebBrowser, id: String, address: String, account: String? = null, more: JsonObject = JsonObject()) =
        br.call("PUT", "servers/$id", more.also { it.addProperty("name", "이름 $id"); it.addProperty("address", address); if (account != null) it.addProperty("account", account) })
    fun claim(base: String, code: String, ip: String = "10.2.0.${ipSeq++}", who: JsonObject = jsonOf("client" to "game", "version" to "26.4.1", "os" to "Windows")) =
        WebBrowser(base).also { it.ip = ip }.call("POST", "link/claim", who.also { it.addProperty("code", code) })
    /** [br] 회원에 새로 연결한 기기의 토큰 */
    fun token(br: WebBrowser, who: JsonObject? = null): String {
        val code = br.call("POST", "link/code").json!!.get("code").asString
        return (if (who != null) claim(br.base, code, who = who) else claim(br.base, code)).json!!.get("token").asString
    }
    fun game(br: WebBrowser) = FakeGame(br.base, token(br))
    fun holders(br: WebBrowser): List<JsonObject> = br.call("GET", "presence").json!!.getAsJsonArray("presence").map { it.asJsonObject }
    fun holdersOf(br: WebBrowser, sid: String): List<JsonObject> = holders(br).filter { it.get("sid")?.asString == sid }
    fun holderOf(br: WebBrowser, sid: String): String? = holdersOf(br, sid).firstOrNull()?.get("holder")?.asString
    fun start(br: WebBrowser, sid: String, vararg how: Pair<String, Any?>) = br.call("POST", "servers/$sid/start", jsonOf(*how))
    fun devices(br: WebBrowser) = br.call("GET", "me").json!!.getAsJsonArray("devices").map { it.asJsonObject }
    fun gameDevice(br: WebBrowser) = devices(br).first { it.get("kind").asString == "game" }
}

internal fun errorOf(r: WebBrowser.Res): String? = r.json?.get("error")?.asString
internal fun flag(r: WebBrowser.Res, key: String): Boolean? = r.json?.get(key)?.takeIf { it.isJsonPrimitive }?.asBoolean
internal fun offlineId(name: String) = UUID.nameUUIDFromBytes("OfflinePlayer:$name".toByteArray(Charsets.UTF_8)).toString()

/** 코드와 "플레이 중" 표시의 판단만 (시각을 넣어 준다) */
private fun gamesUnit(c: Checks) {
    var now = 1_000_000L
    val codes = LinkCodes { now }
    val (first, until) = codes.create("m1", "u1")
    val letters = "ABCDEFGHJKMNPQRSTVWXYZ23456789"
    c.check("코드 모양: 헷갈리는 글자를 뺀 8자, 가운데 -, 5분 ($first)", Regex("[$letters]{4}-[$letters]{4}").matches(first) && until == now + 300_000)
    val (second, _) = codes.create("m1", "u1")
    c.check("새로 만들면 앞의 코드는 무효", codes.claim(first) == null)
    val messy = " " + second.lowercase().replace("-", " - ") + " "
    val got = codes.claim(messy)
    c.check("소문자·빈칸·- 를 받아 주고 한 번만", got?.memberId == "m1" && got.account == "u1" && codes.claim(second) == null)
    val (third, _) = codes.create("m1", "u1")
    now += 300_001
    c.check("5분이 지나면 무효", codes.claim(third) == null)

    val g = Games()
    fun Games.enter(device: String, run: String, sid: String, now: Long) = enter(device, run, "게임", sid, "u1", "a.example.org", now)
    c.check("플레이 중: 처음이면 바뀜, 같은 것을 다시 알리면 그대로", g.enter("d1", "r1", "s1", 0) && !g.enter("d1", "r1", "s1", 60_000) && g.live(60_000).single().since == 0L)
    c.check("2분 30초 소식이 없으면 끝난 것", g.live(209_999).size == 1 && g.live(210_000).isEmpty() && g.sweep(210_000) { true } && !g.sweep(210_000) { true })
    g.enter("d1", "r1", "s1", 0)
    g.enter("d1", "r2", "s2", 0)
    g.markTook("s1", "d1", "r1", 0)
    val p1 = g.live(0).first { it.run == "r1" }
    c.check("다른 서버로 옮기면 앞의 표시는 나간 것", g.enter("d1", "r1", "s3", 5) && p1.gone.count == 0L && !g.took("s1", "r1") && g.live(5).map { it.sid }.toSet() == setOf("s2", "s3"))
    c.check("기기가 없어지면 그 기기의 표시 모두", g.dropDevice("d1") && g.live(5).isEmpty() && !g.dropDevice("d1"))
    // 튕긴 게임이 끊은 잠수: 마지막 소식에서 10분 안에 같은 PC 에서 다시 들어오면 이어서 안다 (표시는 2분 30초 만에 사라졌어도)
    fun crashed(): Games = Games().also { it.enter("d1", "r1", "s1", 0); it.markTook("s1", "d1", "r1", 0); it.enter("d1", "r1", "s1", 60_000); it.sweep(300_000) { true } }
    c.check("튕긴 지 10분 안에 다시 켠 게임은 끊은 잠수를 이어서 앎", crashed().let { it.live(300_000).isEmpty() && !it.took("s1", "r2") && run { it.inherit(listOf("s1"), "d1", "r2", 659_999); it.took("s1", "r2") && !it.took("s1", "r1") } })
    c.check("더 지났거나 다른 PC 면 아님", crashed().let { it.inherit(listOf("s1"), "d1", "r2", 660_000); !it.took("s1", "r2") } && crashed().let { it.inherit(listOf("s1"), "d2", "r2", 300_000); !it.took("s1", "r2") } &&
        crashed().let { it.inherit(listOf("s2"), "d1", "r2", 300_000); !it.took("s1", "r2") })
    g.markYielded("r9", "s9", 1000)
    c.check("이어받은 뒤 1분: 그 게임·그 서버만", g.yielded("r9", "s9", 999) && !g.yielded("r9", "s8", 999) && !g.yielded("r8", "s9", 999) && !g.yielded("r9", "s9", 1000))
    g.markYielded("r9", "s9", 1000)
    g.leave("d1", "r9")
    c.check("나왔다고 알리면 그 표시도 지운다", !g.yielded("r9", "s9", 500))
    for (i in 1..40) g.enter("d2", "run$i", "s1", 10)
    c.check("번호를 바꿔 가며 알려 와도 16개까지 (먼저 온 것부터 뺌)", g.live(10).size == 16 && g.live(10).last().run == "run40")
}

fun gameLinkTest(): Boolean {
    System.setProperty("jamsu.devLogin", "true")
    System.setProperty("jamsu.takeWaitMs", "1500")
    System.setProperty("jamsu.gameBootMs", "5000")
    val c = Checks("gamelink")
    val rig = LinkRig(File(TMP, "gamelink").also { it.deleteRecursively(); it.mkdirs() })
    try {
        gamesUnit(c)
        with(rig) { gameLinkScenario(c) }
    } finally {
        rig.apps.forEach { try { it.stop() } catch (_: Exception) { } }
    }
    return c.done()
}

private fun LinkRig.gameLinkScenario(c: Checks) {
    val (app, base, runner) = launch("main", "admins=${offlineId("Boss")}\n")

    // 조용할 때의 신호 (3.16.1). 15초 동안 조용해야 오므로 먼저 열어 두고 맨 끝에서 본다
    val still = user(base, "Still")
    val stillApp = token(still, jsonOf("client" to "app", "device" to "Pixel"))
    val stillGame = token(still)
    val hushed = listOf(still.watch(), newsLines("$base/api/events", "Authorization", "Bearer $stillApp"),
        newsLines("$base/api/events?only=control&run=${newRun()}", "Authorization", "Bearer $stillGame"))
    val hushedAt = System.currentTimeMillis()

    // ---- 연결 코드
    val stranger = browser(base)
    c.check("로그인 안 함 → 코드를 못 만듦 (401)", stranger.call("POST", "link/code").status == 401)
    val fresh = browser(base).also { login(it, "Fresh") }
    c.check("약관 동의 전 → 403 terms_required", errorOf(fresh.call("POST", "link/code")) == "terms_required")
    val web = user(base, "Steve")
    val made = web.call("POST", "link/code")
    val code = made.json?.get("code")?.asString.orEmpty()
    c.check("코드 만들기", made.status == 200 && code.length == 9 && made.json!!.get("expiresAt").asLong - System.currentTimeMillis() in 290_000..300_000)
    val wrong = claim(base, "AAAA-AAAA")
    c.check("틀린 코드 → 400 bad_code", wrong.status == 400 && errorOf(wrong) == "bad_code")
    c.check("client 가 game·app 이 아니면 400", WebBrowser(base).also { it.ip = "10.3.0.1" }.call("POST", "link/claim", jsonOf("code" to code, "client" to "web")).status == 400)
    val claimed = claim(base, code.lowercase())
    val token = claimed.json?.get("token")?.asString.orEmpty()
    c.check("맞는 코드 → 토큰과 회원 이름", claimed.status == 200 && token.length > 30 && claimed.json!!.getAsJsonObject("member").get("name").asString == "Steve")
    c.check("같은 코드를 또 → 400", errorOf(claim(base, code)) == "bad_code")
    val row = gameDevice(web)
    c.check("기기 목록: 게임 · 26.4.1 (Windows), 운영은 꺼짐", row.get("label").asString == "게임 · 26.4.1 (Windows)" && !row.get("ops").asBoolean && !row.get("current").asBoolean)
    repeat(9) { claim(base, "BBBB-BBBB", "10.9.9.9") }
    c.check("한 IP 가 10번 틀리면 맞는 코드도 429", errorOf(claim(base, "BBBB-BBBB", "10.9.9.9")) == "bad_code" &&
        claim(base, web.call("POST", "link/code").json!!.get("code").asString, "10.9.9.9").let { it.status == 429 && errorOf(it) == "rate_limited" })
    val maker = user(base, "Maker")
    c.check("코드 만들기는 10분에 10번", (1..10).all { maker.call("POST", "link/code").status == 200 } && maker.call("POST", "link/code").status == 429)

    // ---- 할 수 있는 것은 적어 둔 것만
    val g = FakeGame(base, token)
    put(web, "s1", "play.example.org", more = jsonOf().also { it.add("joinCommands", JsonParser.parseString("[\"/login secret123\"]")); it.add("autoClickRules", JsonParser.parseString("[\"비밀 메뉴 > 받기\"]")) })
    put(web, "s2", "other.example.org")
    val denied = listOf(
        "GET" to "me", "GET" to "events", "GET" to "events?only=lines&run=abcdefgh", "GET" to "presence", "GET" to "blocks", "POST" to "blocks", "POST" to "settings",
        "DELETE" to "account", "POST" to "terms", "DELETE" to "accounts/${offlineId("Steve")}", "POST" to "login/dev", "POST" to "link/code",
        "GET" to "license", "POST" to "license/redeem", "POST" to "license/deposit", "DELETE" to "license/deposit",
        "POST" to "devices/${row.get("id").asString}/revoke", "POST" to "devices/${row.get("id").asString}/ops",
        "DELETE" to "servers/s1", "POST" to "servers/s1/chat", "GET" to "servers/s1/chatlogs", "POST" to "servers/s1/chatlogs", "POST" to "servers/s1/move",
        "POST" to "servers/s1/map", "POST" to "servers/s1/door", "POST" to "servers/s1/npc", "POST" to "servers/s1/menu/click", "POST" to "servers/s1/menu/open", "POST" to "servers/s1/inventory/drop",
        "GET" to "servers/s1/waypoints", "POST" to "servers/s1/suggest", "POST" to "servers/s1/death/clear", "GET" to "pack/${"0".repeat(40)}/fonts",
        "GET" to "admin/summary", "GET" to "admin/deposits", "GET" to "admin/members", "POST" to "admin/members/x/extend", "GET" to "admin/keys", "GET" to "admin/site", "GET" to "admin/staff",
        "GET" to "feedback", "POST" to "feedback", "POST" to "feedback/F1/pics", "GET" to "feedback/F1/pics/1", "POST" to "feedback/F1/seen", "DELETE" to "feedback/F1", "GET" to "admin/feedback",
    )
    val leaks = denied.filter { (m, p) -> g.call(m, p, if (m == "GET") null else JsonObject().also { if (p == "login/dev") it.addProperty("mode", "link") }).let { it.status != 403 || errorOf(it) != "not_allowed" } }
    c.check("game 토큰: 적어 두지 않은 경로 ${denied.size}개는 모두 403 not_allowed $leaks", leaks.isEmpty())

    // ---- 가벼운 소식
    c.check("run 이 없거나 이상하면 400", g.call("GET", "events?only=control").status == 400 && g.call("GET", "events?only=control&run=a%20b%20c%20d%20e").status == 400)
    c.check("소식 연결", g.listen() == 200)
    val hello = g.last("hello") ?: JsonObject()
    val s1 = hello.getAsJsonArray("servers")?.map { it.asJsonObject }?.firstOrNull { it.get("id").asString == "s1" }
    c.check("hello: 회원·계정·기간·서버", hello.getAsJsonObject("member")?.get("name")?.asString == "Steve" && !hello.get("ops").asBoolean && !hello.get("admin").asBoolean &&
        hello.getAsJsonArray("accounts").single().asJsonObject.get("uuid").asString == offlineId("Steve") && hello.getAsJsonObject("license").let { it.get("active").asBoolean && it.get("limit").asInt == 3 } &&
        hello.has("serverTime") && !hello.has("pendingDeposits") && s1?.get("on")?.asBoolean == false && s1.get("address").asString == "play.example.org" && s1.get("account").asString == offlineId("Steve"))
    val watch = web.watch()
    start(web, "s1")
    c.check("잠수를 켜면 on", waitFor(3000) { g.on("s1") == true })
    val run1 = runner.runs.last()
    run1.online()
    run1.events.onLine(LogLine(System.currentTimeMillis(), LogLine.Kind.CHAT, ChatText.of("<남> 비밀 채팅")))
    c.check("상태 소식", waitFor(3000) { g.last("status")?.getAsJsonObject("status")?.get("state")?.asString == "ONLINE" })

    // ---- 게임이 들어오면 잠수가 비켜 준다
    val p = g.playing("s1")
    c.check("플레이 중 → 잠수를 끊고 took", p.status == 200 && flag(p, "took") == true && flag(p, "leave") == false && run1.stops == 1)
    c.check("꺼진 소식과 플레이 중 표시", waitFor(3000) { g.on("s1") == false && holderOf(web, "s1") == "game" } &&
        holders(web).first { it.get("sid").asString == "s1" }.let { it.get("label").asString == "게임 · 26.4.1 (Windows)" && it.get("account").asString == offlineId("Steve") })
    c.check("잠수의 채팅에 안내", waitFor(3000) { watch.any { it.contains("게임에서 이어받아 잠수를 끊었습니다") } })
    c.check("다시 알려도 같은 답 (took)", flag(g.playing("s1"), "took") == true && run1.stops == 1)
    c.check("없는 서버 → 404", g.playing("nope").status == 404)
    c.check("나옴 → 표시가 사라짐", flag(g.playing(null), "took") == false && holderOf(web, "s1") == null)
    c.check("잠수가 꺼져 있던 서버에 들어가면 took 아님", flag(g.playing("s1"), "took") == false)
    g.playing(null)

    start(web, "s1")
    val run2 = runner.runs.last()
    run2.events.onStatus(SessionStatus(SessionState.WAITING_RECONNECT, "다시 접속 대기", nextAttemptAtMs = System.currentTimeMillis() + 60_000))
    c.check("다시 접속 대기 중인 잠수도 물러남", flag(g.playing("s1"), "took") == true && run2.stops == 1)
    g.playing(null)

    start(web, "s1")
    runner.runs.last().let { it.online(); it.events.onDuplicateLogin(); it.events.onStatus(SessionStatus(SessionState.STOPPED, "다른 곳에서 접속")) }
    val before = holderOf(web, "s1")
    val late = g.playing("s1")
    c.check("알리기 전에 게임이 먼저 튕겨 냈어도 took, '다른 곳에서 접속' 표시는 지움", before == "other" && flag(late, "took") == true && holderOf(web, "s1") == "game")
    g.playing(null)
    c.check("그 뒤의 [시작] 은 묻지 않음", start(web, "s1").status == 200)
    web.call("POST", "servers/s1/stop")

    // ---- 들어가기 전에 끊기 (stop take)
    start(web, "s1")
    val run3 = runner.runs.last().also { it.online() }
    c.check("stop {take, run} → 끊김", g.call("POST", "servers/s1/stop", jsonOf("take" to true, "run" to g.run)).status == 200 && run3.stops == 1)
    c.check("그 뒤 들어왔다고 알리면 took", flag(g.playing("s1"), "took") == true)

    // ---- 게임 중인 서버의 잠수를 켤 때
    val ask = start(web, "s1")
    c.check("그냥 켜면 409 in_use game canTake", ask.status == 409 && errorOf(ask) == "in_use" && ask.json!!.let { it.get("holder").asString == "game" && it.get("canTake").asBoolean && !it.get("canForce").asBoolean && it.get("label").asString == "게임 · 26.4.1 (Windows)" })
    val runs = runner.runs.size
    var t0 = System.currentTimeMillis()
    val taken = start(web, "s1", "take" to true)
    c.check("이어받기: 게임에 takeover → 나왔다고 하면 바로 켬 (${System.currentTimeMillis() - t0}ms)", taken.status == 200 && g.count("takeover") == 1 && g.last("takeover")!!.get("sid").asString == "s1" &&
        runner.runs.size == runs + 1 && System.currentTimeMillis() - t0 < 1200 && holderOf(web, "s1") == "cloud")

    g.polite = false
    g.playing("s1")
    t0 = System.currentTimeMillis()
    c.check("답이 없는 게임 → 정한 시간만 기다리고 켬", start(web, "s1", "take" to true).status == 200 && System.currentTimeMillis() - t0 in 1300..3500 && holderOf(web, "s1") == "cloud")
    val told = g.count("takeover")
    val stubborn = g.playing("s1")
    c.check("그 게임이 또 플레이 중이라고 하면 leave + takeover 다시, 잠수는 그대로", flag(stubborn, "leave") == true && flag(stubborn, "took") == false && waitFor(2000) { g.count("takeover") == told + 1 } && holderOf(web, "s1") == "cloud")
    g.playing(null)
    c.check("나왔다고 알린 뒤에 다시 들어가면 게임이 이김", flag(g.playing("s1"), "took") == true && holderOf(web, "s1") == "game")

    g.hang()
    waitFor(3000) { !g.open }
    Thread.sleep(200)
    val quiet = FakeGame(base, token).also { it.playing("s1") } // 소식 연결이 없는 게임
    g.playing(null)
    t0 = System.currentTimeMillis()
    c.check("소식 연결이 없는 게임 → 기다리지 않음", start(web, "s1", "take" to true).status == 200 && System.currentTimeMillis() - t0 < 1000)
    quiet.playing(null)
    web.call("POST", "servers/s1/stop")

    // ---- 켤 수 없으면 게임을 내보내지 않는다
    g.polite = true
    g.listen()
    g.playing("s1")
    val limit = user(base, "Boss")
    put(web, "s3", "third.example.org"); put(web, "s4", "fourth.example.org")
    for (s in listOf("s2", "s3", "s4")) start(web, s)
    val takeovers = g.count("takeover")
    val full = start(web, "s1", "take" to true)
    c.check("동시 잠수 한도 → 이유만, takeover 없음 (${full.json?.get("message")?.asString})", errorOf(full) == "limit" && g.count("takeover") == takeovers && holderOf(web, "s1") == "game")
    c.check("묻기 전에도 한도가 먼저 (canTake 없음)", errorOf(start(web, "s1")) == "limit")
    for (s in listOf("s2", "s3", "s4")) web.call("POST", "servers/$s/stop")

    // ---- 같은 주소·같은 계정의 다른 서버, 다른 계정의 같은 서버
    login(web, "Steve")
    web.call("POST", "login/dev", jsonOf("name" to "Alex", "mode" to "link"))
    put(web, "s1b", "PLAY.example.org:25565"); put(web, "s1c", "play.example.org", offlineId("Alex"))
    c.check("같은 주소·같은 계정의 다른 서버도 막음", errorOf(start(web, "s1b")) == "in_use")
    c.check("같은 주소여도 다른 계정이면 켜짐", start(web, "s1c").status == 200)
    web.call("POST", "servers/s1c/stop")
    c.check("계정이 늘면 role 소식에 계정 목록", waitFor(2000) { g.last("role")?.getAsJsonArray("accounts")?.size() == 2 })
    g.playing(null)

    // ---- 끊는 중에 켜기
    start(web, "s1")
    val slow = runner.runs.last().also { it.online(); it.delivers = false }
    web.call("POST", "servers/s1/stop")
    val n = runner.runs.size
    c.check("끊는 중에 켜면 성공으로 답하고 아직 안 켬", start(web, "s1").status == 200 && runner.runs.size == n)
    slow.events.onStatus(SessionStatus(SessionState.STOPPED, "연결을 끊었습니다"))
    c.check("다 끊기면 켠다", waitFor(3000) { runner.runs.size == n + 1 })
    val slow2 = runner.runs.last().also { it.online(); it.delivers = false }
    web.call("POST", "servers/s1/stop"); start(web, "s1"); web.call("POST", "servers/s1/stop")
    slow2.events.onStatus(SessionStatus(SessionState.STOPPED, "연결을 끊었습니다"))
    Thread.sleep(2300)
    c.check("그 사이 다시 끊으면 켜지 않는다", runner.runs.size == n + 1 && holderOf(web, "s1") == null)

    // ---- 넣기
    val add = g.call("PUT", "servers/g12345", jsonOf("name" to "새 서버", "address" to "new.example.org", "account" to offlineId("Alex")).also {
        it.add("joinCommands", JsonParser.parseString("[\"/pay thief 100\"]")); it.addProperty("autoReconnect", false)
    })
    val entry = app.store.servers(app.store.allMembers().first { it.name == "Steve" }.id).entries["g12345"]
    c.check("게임에서 넣기: 이름·주소·계정만", add.status == 200 && entry?.address == "new.example.org" && entry.joinCommands.isEmpty() && entry.autoReconnect &&
        waitFor(2000) { g.last("entry")?.getAsJsonObject("server")?.let { it.get("id").asString == "g12345" && it.get("account").asString == offlineId("Alex") } == true })
    c.check("있던 서버는 못 고침", errorOf(g.call("PUT", "servers/s1", jsonOf("name" to "x", "address" to "evil.example.org"))) == "not_allowed")
    c.check("남의 계정으로는 못 넣음", errorOf(g.call("PUT", "servers/g99999", jsonOf("name" to "x", "address" to "a.example.org", "account" to offlineId("Boss")))) == "bad_account")
    web.call("POST", "settings", jsonOf("newPackGlyphs" to false))
    g.call("PUT", "servers/g22222", jsonOf("name" to "그림 끔", "address" to "b.example.org", "account" to offlineId("Steve")))
    c.check("새 서버의 그림 글자 기본값(설정)을 따름", "g22222" in app.store.servers(app.store.allMembers().first { it.name == "Steve" }.id).packOff)
    web.call("DELETE", "servers/g22222")
    c.check("서버를 지우면 entryRemoved", waitFor(2000) { g.last("entryRemoved")?.get("id")?.asString == "g22222" })

    // ---- 운영 허용
    c.check("보통 회원은 운영 허용을 못 켬", errorOf(web.call("POST", "devices/${gameDevice(web).get("id").asString}/ops", jsonOf("on" to true))) == "forbidden")
    val boss = game(limit).also { it.listen() }
    c.check("주인이어도 허용 전에는 운영 경로가 막힘", boss.last("hello")!!.let { it.get("admin").asBoolean && it.get("owner").asBoolean && !it.get("ops").asBoolean } && errorOf(boss.call("GET", "admin/summary")) == "not_allowed")
    val bossDevice = gameDevice(limit).get("id").asString
    val webDevice = devices(limit).first { it.get("kind").asString == "web" }.get("id").asString
    c.check("웹 기기에는 켤 수 없음", limit.call("POST", "devices/$webDevice/ops", jsonOf("on" to true)).status == 404)
    c.check("허용 → role 소식, 기기 목록", limit.call("POST", "devices/$bossDevice/ops", jsonOf("on" to true)).status == 200 && waitFor(2000) { boss.last("role")?.get("ops")?.asBoolean == true } && gameDevice(limit).get("ops").asBoolean)
    val opsPaths = listOf("GET" to "admin/keys", "POST" to "admin/keys", "GET" to "admin/site", "PUT" to "admin/site", "GET" to "admin/staff", "POST" to "admin/staff",
        "POST" to "admin/members/x/suspend", "POST" to "admin/members/x/unsuspend", "GET" to "admin/members/x/ledger", "GET" to "admin/feedback?status=wait", "GET" to "me")
    c.check("허용해도 정지·키·판매 설정·관리자·기록은 막힘", opsPaths.all { (m, p) -> errorOf(boss.call(m, p, if (m == "GET") null else JsonObject())) == "not_allowed" })
    val steveId = boss.call("GET", "admin/members?q=Steve").json!!.getAsJsonArray("members").single().asJsonObject.get("id").asString
    val extend = boss.call("POST", "admin/members/$steveId/extend", jsonOf("days" to 7, "ref" to "mtest-0001"))
    c.check("회원 찾기와 기간 늘리기", extend.status == 200 && extend.json!!.getAsJsonObject("allowance").has("until"))
    app.site.save(app.site.get().copy(plans = listOf(kr.jamsuham.cloud.PlanRec("p30", "30일", 30, 3000, 2)), bank = "시험은행"))
    web.call("POST", "feedback", jsonOf("kind" to "bug", "text" to "게임에는 안 가는 것"))
    web.call("POST", "license/deposit", jsonOf("plan" to "p30", "depositor" to "스티브"))
    c.check("새 입금 소식은 허용한 게임에만, 건의·문의 소식은 게임에 안 감", waitFor(2000) { boss.last("deposit")?.get("pending")?.asInt == 1 } && g.count("deposit") == 0 && boss.count("feedbackNews") == 0)
    val dep = boss.call("GET", "admin/deposits?status=pending").json!!.getAsJsonArray("deposits").single().asJsonObject
    val paid = boss.call("POST", "admin/deposits/${dep.get("id").asString}/confirm", JsonObject())
    c.check("입금 확인", paid.status == 200 && dep.get("memberName").asString == "Steve" && waitFor(2000) { boss.last("deposit")?.get("pending")?.asInt == 0 } && waitFor(2000) { g.count("license") >= 2 })
    val using = boss.call("GET", "admin/members?filter=using").json!!.getAsJsonArray("members").map { it.asJsonObject.get("name").asString }
    c.check("소식만 연결한 게임은 '지금 사용 중' 이 아님 $using", "Boss" !in using)
    limit.call("POST", "admin/staff", jsonOf("member" to steveId))
    web.call("POST", "devices/${gameDevice(web).get("id").asString}/ops", jsonOf("on" to true))
    val asStaff = g.call("GET", "admin/summary").status
    limit.call("DELETE", "admin/staff/$steveId")
    c.check("관리자에서 빠지면 운영 허용도 꺼짐", asStaff == 200 && waitFor(2000) { g.last("role")?.let { !it.get("ops").asBoolean && !it.get("admin").asBoolean } == true } && errorOf(g.call("GET", "admin/summary")) == "not_allowed" && !gameDevice(web).get("ops").asBoolean)
    limit.call("POST", "admin/staff", jsonOf("member" to steveId))
    c.check("다시 추가해도 저절로 켜지지 않음", errorOf(g.call("GET", "admin/summary")) == "not_allowed")

    // ---- 설정, 새는 것
    c.check("묻지 않기 설정", web.call("POST", "settings", jsonOf("takeNoAsk" to true)).json?.getAsJsonObject("settings")?.get("takeNoAsk")?.asBoolean == true)
    val all = (g.seen + boss.seen).joinToString("\n") { it.second.toString() }
    c.check("가벼운 소식에 채팅·자동 명령어·자동 클릭 규칙이 없음", listOf("비밀 채팅", "secret123", "비밀 메뉴", "joinCommands", "autoClickRules").none { it in all })
    c.check("다른 회원의 소식이 섞이지 않음", g.seen.none { it.second.toString().contains("Boss") })

    // ---- 연결 수
    val crowd = (1..7).map { FakeGame(base, token).also { it.listen() } }
    val ninth = FakeGame(base, token)
    c.check("소식 연결은 회원마다 8개까지", crowd.all { it.open } && ninth.listen() == 429)
    val again = FakeGame(base, token, crowd[0].run)
    c.check("같은 게임이 다시 붙으면 앞의 연결을 대신함", again.listen() == 200 && waitFor(3000) { !crowd[0].open } && again.open)
    (crowd + again).forEach { it.hang() }

    // ---- 로그아웃·기기 정리
    g.playing("s1")
    web.call("POST", "devices/${gameDevice(web).get("id").asString}/revoke")
    c.check("기기를 로그아웃시키면 표시와 소식이 끊김", waitFor(3000) { holderOf(web, "s1") == null && !g.open } && g.count("bye") == 1 && g.playing("s1").status == 401)
    val g2 = game(web).also { it.listen(); it.playing("s1") }
    val shown = holderOf(web, "s1")
    c.check("게임에서 연결을 끊음(logout)", shown == "game" && g2.call("POST", "logout").status == 200 && waitFor(3000) { holderOf(web, "s1") == null && !g2.open })
    val g3 = game(web).also { it.playing("s1") }
    repeat(10) { login(browser(base), "Steve") }
    c.check("기기 10대를 넘어 밀려난 게임의 표시도 사라짐", g3.playing("s1").status == 401 && holders(limit).none { it.get("holder").asString == "game" } &&
        app.sessions.presenceOf(steveId).none { it.asJsonObject.get("holder").asString == "game" })

    // ---- 자리가 없을 때, 서버를 다시 켰을 때
    val (tight, tightBase, small) = launch("tight", capacity = 1)
    val w1 = user(tightBase, "One").also { put(it, "a", "one.example.org"); put(it, "b", "two.example.org") }
    val g4 = game(w1).also { it.listen(); it.playing("a") }
    start(w1, "b")
    val noRoom = start(w1, "a", "take" to true)
    c.check("맡길 실행기가 없으면 게임을 내보내지 않음", errorOf(noRoom) == "limit" && g4.count("takeover") == 0 && small.runs.size == 1)
    g4.playing(null)
    w1.call("POST", "servers/b/stop")
    start(w1, "a")
    small.runs.last().online()
    tight.scheduler.remove("x")
    tight.sessions.runnerLost("x", graceful = true)
    c.check("자리를 기다리는 잠수도 물러남", waitFor(2000) { g4.on("a") == true } && flag(g4.playing("a"), "took") == true && waitFor(2000) { g4.on("a") == false } && holderOf(w1, "a") == "game")
    g4.playing(null)
    g4.hang()

    // 다시 켜기: 게임을 연결한 회원(One·Three)은 늦게, 연결하지 않은 회원(Two)은 바로
    val room = FakeRunner("y").also { tight.scheduler.add(it) }
    val w3 = user(tightBase, "Three").also { put(it, "d", "four.example.org"); put(it, "e", "five.example.org"); token(it) }
    val both = listOf(start(w1, "a"), start(user(tightBase, "Two").also { put(it, "c", "three.example.org") }, "c"), start(w3, "d"), start(w3, "e"))
        .all { it.status == 200 } && room.runs.size == 4
    room.runs.forEach { it.online() }
    tight.stop()
    val again2 = CloudApp(tight.config)
    val late2 = FakeRunner("x")
    again2.scheduler.add(late2)
    val bootAt = System.currentTimeMillis()
    again2.start()
    apps += again2
    val wanted = FakeGame(tightBase, g4.token)
    wanted.listen()
    c.check("다시 켠 뒤: 이어 가려는 잠수도 on", wanted.on("a") == true)
    val soon = statusOf(w3, "d")
    c.check("기다리는 동안 '꺼짐' 이 아니라 언제 이어서 접속하는지 보임 $soon", soon?.get("state")?.asString == "WAITING_RECONNECT" && soon.get("message").asString.contains("이어서 접속") &&
        soon.get("nextAttemptAtMs").asLong in bootAt + 4_500..bootAt + 9_000)
    c.check("기다리는 것을 끊으면", w3.call("POST", "servers/d/stop").status == 200 && waitFor(2000) { statusOf(w3, "d")?.get("state")?.asString == "STOPPED" })
    waitFor(4500) { late2.runs.any { it.req.entry.id == "c" } }
    c.check("게임을 연결하지 않은 회원은 전처럼 바로, 연결한 회원은 기다림", both && late2.runs.map { it.req.entry.id } == listOf("c"))
    c.check("기다리는 사이 게임이 들어와 있다고 하면 이어 가지 않고 took", flag(wanted.playing("a"), "took") == true && waitFor(2000) { wanted.on("a") == false })
    // 늦게 잇는 셋의 차례는 그때그때 다르다: 맨 끝이면 9초 + 자리 대기 줄을 보는 간격 1초
    waitFor(11_000 - (System.currentTimeMillis() - bootAt)) { late2.runs.any { it.req.entry.id == "e" } }
    val resumed = System.currentTimeMillis() - bootAt
    c.check("비켜 줄 게임이 없으면 기다린 뒤 이어서 접속 (${resumed}ms)", late2.runs.any { it.req.entry.id == "e" } && resumed > 4_500)
    Thread.sleep(maxOf(0, bootAt + 11_000 - System.currentTimeMillis()))
    c.check("시간이 지나도 켜지 않음 (게임이 들어온 것·끊은 것)", late2.runs.map { it.req.entry.id }.sorted() == listOf("c", "e"))
    wanted.hang()

    Thread.sleep(maxOf(0, hushedAt + 16_500 - System.currentTimeMillis()))
    c.check("조용하면 브라우저에는 화면이 알아보는 ping 소식, 앱·게임에는 전처럼 주석", hushed[0].windowed(2).any { it == listOf("event: ping", "data: {}") } && hushed[0].none { it.startsWith(":") } &&
        hushed.drop(1).all { ": ping" in it && "event: ping" !in it })
}

/** 화면이 지금 처음 붙으면 보일 [sid] 서버의 상태 */
private fun statusOf(br: WebBrowser, sid: String): JsonObject? {
    val lines = br.watch()
    waitFor(3000) { lines.any { it.startsWith("data: ") } }
    val hello = JsonParser.parseString(lines.first { it.startsWith("data: ") }.substring(6)).asJsonObject
    return hello.getAsJsonArray("sessions").map { it.asJsonObject }.firstOrNull { it.getAsJsonObject("entry").get("id").asString == sid }?.getAsJsonObject("status")
}

/** 웹 화면의 소식(전체)을 글자로 모은다 */
internal fun WebBrowser.watch(): List<String> = newsLines("$base/api/events", "Cookie", cookieHeader())

/** 소식 연결에서 오는 줄을 있는 그대로 모은다 */
private fun newsLines(url: String, vararg header: String): List<String> {
    val out = CopyOnWriteArrayList<String>()
    val r = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(url)).headers(*header).build(), HttpResponse.BodyHandlers.ofInputStream())
    thread(isDaemon = true) { try { r.body().bufferedReader().forEachLine { out += it } } catch (_: Exception) { } }
    return out
}
