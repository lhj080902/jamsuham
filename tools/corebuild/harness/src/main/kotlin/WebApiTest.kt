import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpServer
import kr.jamsuham.cloud.AccountRec
import kr.jamsuham.cloud.CloudApp
import kr.jamsuham.cloud.Config
import kr.jamsuham.cloud.LicenseKeys
import kr.jamsuham.cloud.MemberRec
import kr.jamsuham.cloud.Migration
import kr.jamsuham.cloud.MsAuth
import kr.jamsuham.cloud.PlanRec
import kr.jamsuham.cloud.RateLimiter
import kr.jamsuham.cloud.SiteRec
import kr.jamsuham.cloud.Subscriber
import kr.jamsuham.cloud.TERMS_VERSION
import kr.jamsuham.cloud.WebSettings
import kr.jamsuham.cloud.daysLeft
import kr.jamsuham.cloud.jsonOf
import kr.jamsuham.cloud.routeForLog
import kr.jamsuham.core.AuthException
import kr.jamsuham.core.cloud.CloudClient
import kr.jamsuham.core.cloud.CloudEntry
import kr.jamsuham.core.cloud.CloudException
import kr.jamsuham.core.cloud.CloudStream
import kr.jamsuham.core.cloud.MapGrid
import kr.jamsuham.core.cloud.MapView
import kr.jamsuham.core.cloud.Wire
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

// 웹 API 시험 — 클라우드 서버(CloudApp)를 이 프로그램 안에서 띄워 회원·로그인을 확인한다 (마인크래프트 서버 불필요).
// 실행: harness webapi

/** 브라우저처럼 요청한다: 받은 쿠키(Set-Cookie)를 모아 다음 요청에 싣고, 리디렉션은 따라가지 않는다 */
internal class WebBrowser(val base: String) {
    private val http: HttpClient = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build()
    val cookies = LinkedHashMap<String, String>()
    /** 있으면 모든 요청에 X-Forwarded-For 로 싣는다 (127.0.0.1 에서 온 요청은 이 헤더를 믿는다 → 횟수 제한을 브라우저마다·묶음마다 따로) */
    var ip: String? = null

    class Res(val status: Int, val json: JsonObject?)

    /** 주소창으로 연 것처럼 받은 응답: 상태·본문·Location·Set-Cookie 줄들 */
    class Page(val status: Int, val body: String, val location: String?, val setCookies: List<String>) {
        /** 이 응답이 준 [name] 쿠키 줄 (없으면 null) */
        fun cookie(name: String): String? = setCookies.firstOrNull { it.startsWith("$name=") }
    }

    fun call(method: String, path: String, body: JsonObject? = null): Res {
        val b = HttpRequest.newBuilder(URI.create("$base/api/$path")).header("X-Jamsu", "1")
        ip?.let { b.header("X-Forwarded-For", it) }
        withCookies(b)
        if (body != null) b.header("Content-Type", "application/json; charset=utf-8")
        b.method(method, if (body != null) HttpRequest.BodyPublishers.ofString(body.toString()) else HttpRequest.BodyPublishers.noBody())
        val r = http.send(b.build(), HttpResponse.BodyHandlers.ofString())
        remember(r)
        val json = try {
            JsonParser.parseString(r.body()) as? JsonObject
        } catch (_: Exception) {
            null
        }
        return Res(r.statusCode(), json)
    }

    /** [call] 과 같되 Accept-Encoding: gzip 을 싣고, 받은 본문을 풀지 않은 채 (상태, Content-Encoding, 바이트) 로 돌려준다 */
    fun callGzip(method: String, path: String, body: JsonObject? = null): Triple<Int, String?, ByteArray> {
        val b = HttpRequest.newBuilder(URI.create("$base/api/$path")).header("X-Jamsu", "1").header("Accept-Encoding", "gzip")
        ip?.let { b.header("X-Forwarded-For", it) }
        withCookies(b)
        if (body != null) b.header("Content-Type", "application/json; charset=utf-8")
        b.method(method, if (body != null) HttpRequest.BodyPublishers.ofString(body.toString()) else HttpRequest.BodyPublishers.noBody())
        val r = http.send(b.build(), HttpResponse.BodyHandlers.ofByteArray())
        remember(r)
        return Triple(r.statusCode(), r.headers().firstValue("Content-Encoding").orElse(null), r.body())
    }

    /** [call] 과 같되 본문을 JSON 으로 풀지 않고 (상태, Content-Type, 바이트) 로 돌려준다 */
    fun raw(method: String, path: String): Triple<Int, String?, ByteArray> {
        val b = HttpRequest.newBuilder(URI.create("$base/api/$path")).header("X-Jamsu", "1")
        ip?.let { b.header("X-Forwarded-For", it) }
        withCookies(b)
        b.method(method, HttpRequest.BodyPublishers.noBody())
        val r = http.send(b.build(), HttpResponse.BodyHandlers.ofByteArray())
        remember(r)
        return Triple(r.statusCode(), r.headers().firstValue("Content-Type").orElse(null), r.body())
    }

    /** 몸통과 답이 글이 아닌 요청 (사진) */
    fun exchange(method: String, path: String, body: ByteArray? = null, headers: Map<String, String> = emptyMap()): HttpResponse<ByteArray> {
        val b = HttpRequest.newBuilder(URI.create("$base/api/$path")).header("X-Jamsu", "1")
        ip?.let { b.header("X-Forwarded-For", it) }
        withCookies(b)
        for ((k, v) in headers) b.header(k, v)
        b.method(method, if (body != null) HttpRequest.BodyPublishers.ofByteArray(body) else HttpRequest.BodyPublishers.noBody())
        return http.send(b.build(), HttpResponse.BodyHandlers.ofByteArray())
    }

    /** 이 브라우저의 쿠키를 Cookie 머리 줄 모양으로 */
    fun cookieHeader(): String = cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }

    /** 주소창으로 여는 것처럼 GET 한다 (X-Jamsu 없음). [ip] = X-Forwarded-For (127.0.0.1 에서 온 요청은 이 헤더를 믿는다 → 횟수 제한을 묶음마다 따로) */
    fun page(path: String, ip: String): Page {
        val b = HttpRequest.newBuilder(URI.create(base + path)).header("X-Forwarded-For", ip)
        withCookies(b)
        val r = http.send(b.GET().build(), HttpResponse.BodyHandlers.ofString())
        remember(r)
        return Page(r.statusCode(), r.body(), r.headers().firstValue("Location").orElse(null), r.headers().allValues("Set-Cookie"))
    }

    private fun withCookies(b: HttpRequest.Builder) {
        if (cookies.isNotEmpty()) b.header("Cookie", cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
    }

    private fun remember(r: HttpResponse<*>) {
        for (sc in r.headers().allValues("Set-Cookie")) {
            val pair = sc.substringBefore(';')
            val name = pair.substringBefore('=').trim()
            val value = pair.substringAfter('=', "").trim()
            if (value.isEmpty() || sc.contains("Max-Age=0")) cookies.remove(name) else cookies[name] = value
        }
    }
}

/** a=1&b=2 → 맵 (주소의 매개변수·폼 본문) */
private fun formOf(s: String): Map<String, String> = s.split('&').filter { it.contains('=') }.associate { kv ->
    URLDecoder.decode(kv.substringBefore('='), Charsets.UTF_8) to URLDecoder.decode(kv.substringAfter('='), Charsets.UTF_8)
}

/** PKCE S256: base64url(SHA-256(verifier)), 패딩 없음 */
private fun s256(verifier: String): String =
    Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

/** v2 의 데이터 폴더 모양: 시험(닉네임) 계정 하나 + 그 계정 uuid 로 된 서버 목록 */
private fun writeV2(data: File, uuid: String, name: String) {
    File(data, "accounts").mkdirs()
    File(data, "servers").mkdirs()
    val acc = JsonObject().apply {
        addProperty("uuid", uuid)
        addProperty("name", name)
        addProperty("createdAt", 1000L)
        addProperty("lastLoginAt", 1005L)
        addProperty("dev", true)
    }
    File(data, "accounts/$uuid.json").writeText(acc.toString())
    val entries = JsonArray()
    for (id in listOf("h1", "h2")) entries.add(Wire.entry(CloudEntry(id = id, name = "옛 서버 $id", address = "$id.example.org")))
    File(data, "servers/$uuid.json").writeText(JsonObject().apply { add("entries", entries); add("running", JsonArray()) }.toString())
}

fun webApiTest(): Boolean {
    System.setProperty("jamsu.devLogin", "true")
    val c = Checks("webapi")
    val root = File(TMP, "webapi").also { it.deleteRecursively(); it.mkdirs() }
    val apps = ArrayList<CloudApp>()
    var fakeMs: HttpServer? = null

    /**
     * 빈 포트·새 폴더로 클라우드 서버를 켠다 ([extra] = 설정 파일에 더 적을 줄 (포트를 받음), [prepare] 는 켜기 전에 데이터 폴더를 꾸민다). (서버, 주소)
     */
    fun launch(name: String, premiumMode: String = "open", extra: (port: Int) -> String = { "" }, prepare: (File) -> Unit = {}): Pair<CloudApp, String> {
        val dir = File(root, name).also { it.mkdirs() }
        prepare(File(dir, "data"))
        val port = ServerSocket(0).use { it.localPort }
        File(dir, "cloud.properties").writeText("port=$port\npremiumMode=$premiumMode\nallowPrivateTargets=true\n" + extra(port))
        val app = CloudApp(Config(File(dir, "cloud.properties")))
        app.start()
        apps += app
        return app to "http://127.0.0.1:$port"
    }
    fun fail(block: () -> Unit): CloudException? = try {
        block()
        null
    } catch (e: CloudException) {
        e
    }
    fun codeOf(block: () -> Unit): String? = fail(block)?.code
    fun offline(name: String) = UUID.nameUUIDFromBytes("OfflinePlayer:$name".toByteArray(Charsets.UTF_8)).toString()
    fun memberOf(o: JsonObject?): String? = o?.getAsJsonObject("member")?.get("id")?.asString
    /** 브라우저로 로그인한 회원이 약관에 동의한다 (만 19세 이상). 약관 관문 앞의 시험들이 뜻을 바꾸지 않고 돌게 */
    fun agree(br: WebBrowser) = br.call("POST", "terms", JsonObject().apply { addProperty("version", br.call("GET", "info").json?.get("termsVersion")?.asInt ?: 0); addProperty("age", "adult") })
    fun devLogin(br: WebBrowser, name: String) = br.call("POST", "login/dev", JsonObject().apply { addProperty("name", name) })
    fun errorOf(r: WebBrowser.Res): String? = r.json?.get("error")?.asString
    fun ageOf(r: WebBrowser.Res): String? = r.json?.getAsJsonObject("member")?.get("ageGroup")?.asString

    try {
        val (server, base) = launch("main")
        val data = server.config.dataDir
        val a = CloudClient(base)
        c.check("info: api 1", a.info().get("api").asInt == 1)

        a.loginDev("ApiUser", "시험폰")
        acceptTerms(a)
        val me = a.me()
        val memberId = memberOf(me) ?: ""
        c.check("시험 로그인 → 회원", memberId.isNotEmpty() && me.getAsJsonObject("account").get("name").asString == "ApiUser" && me.getAsJsonArray("accounts").size() == 1)

        // 같은 닉네임으로 브라우저(쿠키)에서 한 번 더
        val web = WebBrowser(base)
        val login = web.call("POST", "login/dev", JsonObject().apply { addProperty("name", "ApiUser") })
        agree(web)
        val me2 = web.call("GET", "me").json
        c.check("같은 닉네임 다시 로그인 → 같은 회원, 기기 2개", login.status == 200 && web.cookies.containsKey("jamsu_session") &&
            memberOf(me2) == memberId && me2?.getAsJsonArray("devices")?.size() == 2)

        val b = CloudClient(base)
        b.loginDev("ApiUserB", "B")
        acceptTerms(b)
        val meB = b.me()
        c.check("다른 닉네임 → 다른 회원", memberOf(meB).let { it != null && it != memberId })

        val transfer = fail { a.request("POST", "login/transfer", JsonObject()) }
        println("        → ${transfer?.status} ${transfer?.code} ${transfer?.message}")
        c.check("login/transfer → 410 use_web", transfer?.status == 410 && transfer.code == "use_web")

        val seen = NodeSeen()
        val stream = CloudStream(a, { seen.lastSeq.takeIf { it > 0 } }, seen)
        stream.start()
        waitFor(5000) { seen.events.any { it.first == "hello" } }
        val hello = seen.events.firstOrNull { it.first == "hello" }?.second
        c.check("hello 에 account·member·accounts", hello != null && hello.has("account") && hello.has("member") && hello.getAsJsonArray("accounts")?.size() == 1)

        val uuidApiUser = offline("ApiUser")
        a.putEntry(CloudEntry(id = "h1", name = "웹 API 시험", address = "mc.example.org"))
        waitFor(3000) { seen.events.any { it.first == "entry" } }
        val entryEvent = seen.events.firstOrNull { it.first == "entry" }?.second
        c.check("서버 올리기 → 세션 묶음에 account", entryEvent?.getAsJsonObject("session")?.get("account")?.asString == uuidApiUser)

        val memberFile = File(data, "members/$memberId.json")
        val accountFile = File(data, "accounts/$uuidApiUser.json")
        val serversFile = File(data, "servers/$memberId.json")
        val before = memberFile.exists() && accountFile.exists() && serversFile.exists()
        a.request("DELETE", "account")
        c.check(
            "회원 탈퇴 → 401, 회원·계정·서버 파일 없음, 다른 회원은 그대로",
            before && codeOf { a.me() } == "login_required" && web.call("GET", "me").status == 401 &&
                !memberFile.exists() && !accountFile.exists() && !serversFile.exists() && codeOf { b.me() } == null,
        )
        stream.stop()

        // ---- 약관 동의: 동의하기 전에는 info·site·login/*·me·terms·logout·DELETE account 말고는 403 terms_required
        val br1 = WebBrowser(base)
        devLogin(br1, "TermsOne")
        val meT = br1.call("GET", "me").json
        c.check("동의 전: me 는 되고 termsRequired", meT?.getAsJsonObject("member")?.get("termsRequired")?.asBoolean == true && meT.get("termsVersion")?.asInt == 2)
        val gated = listOf(
            br1.call("PUT", "servers/t1", Wire.entry(CloudEntry(id = "t1", name = "약관 시험", address = "mc.example.org"))),
            br1.call("POST", "devices/abcdef123456/revoke", JsonObject()),
            br1.call("POST", "presence", JsonObject()),
            br1.call("GET", "events"),
        )
        println("        → ${gated.map { "${it.status} ${errorOf(it)}" }}")
        c.check("동의 전: 서버 올리기·기기·presence·실시간 연결 403 terms_required", gated.all { it.status == 403 && errorOf(it) == "terms_required" })
        val brOut = WebBrowser(base).also { devLogin(it, "TermsOut") }
        val logoutOk = brOut.call("POST", "logout", JsonObject()).status == 200
        val brLeave = WebBrowser(base).also { devLogin(it, "TermsLeave") }
        val leaveId = memberOf(brLeave.call("GET", "me").json) ?: ""
        val leaveOk = brLeave.call("DELETE", "account").status == 200
        c.check("동의 전에도 로그아웃·탈퇴는 됨", logoutOk && leaveOk && server.store.member(leaveId) == null)
        val outdated = br1.call("POST", "terms", JsonObject().apply { addProperty("version", 1); addProperty("age", "adult") }) // 1판 (3.3.0 에서 2판)
        val badAge = br1.call("POST", "terms", JsonObject().apply { addProperty("version", 2); addProperty("age", "teen") })
        c.check("옛 버전(1판) → 409 terms_outdated, 모르는 나이 → 400 bad_request", errorOf(outdated) == "terms_outdated" && outdated.status == 409 && errorOf(badAge) == "bad_request" && badAge.status == 400)
        val agreed = br1.call("POST", "terms", JsonObject().apply { addProperty("version", 2); addProperty("age", "adult") })
        val putAfter = br1.call("PUT", "servers/t1", Wire.entry(CloudEntry(id = "t1", name = "약관 시험", address = "mc.example.org")))
        val meAfter = br1.call("GET", "me")
        c.check(
            "만 19세 이상 동의 → 관문 풀림, ageGroup adult",
            agreed.status == 200 && putAfter.status == 200 && ageOf(meAfter) == "adult" && meAfter.json?.getAsJsonObject("member")?.get("termsRequired")?.asBoolean == false &&
                server.store.member(memberOf(meAfter.json) ?: "")?.let { it.termsVersion == 2 && it.termsAt != null && it.ageAt != null } == true,
        )
        // 약관 버전 2 (3.3.0 개인정보처리방침 2판 — 채팅 기록·차단·신고): 1판에 동의한 회원은 다음 접속 때 다시 동의한다
        val info2 = br1.call("GET", "info").json?.get("termsVersion")?.asInt
        val agreedId = memberOf(meAfter.json) ?: ""
        server.store.updateMember(agreedId) { it.copy(termsVersion = 1) }
        val v1Required = br1.call("GET", "me").json?.getAsJsonObject("member")?.get("termsRequired")?.asBoolean
        val putOld = br1.call("PUT", "servers/t1", Wire.entry(CloudEntry(id = "t1", name = "약관 시험", address = "mc.example.org")))
        val reagreed = br1.call("POST", "terms", JsonObject().apply { addProperty("version", 2); addProperty("age", "adult") })
        println("        → info ${info2}, 1판 회원 termsRequired ${v1Required}, 서버 올리기 ${putOld.status} ${errorOf(putOld)}, 다시 동의 ${reagreed.status}")
        c.check("약관 버전 2: info 2, 1판에 동의한 회원은 다시 동의해야 함 (그 전에는 403 terms_required)",
            info2 == 2 && v1Required == true && putOld.status == 403 && errorOf(putOld) == "terms_required" && reagreed.status == 200 &&
                server.store.member(agreedId)?.termsVersion == 2)
        // 조작 (3.1.0): 접속하지 않은 서버
        val doorOff = br1.call("POST", "servers/t1/door")
        val useOff = br1.call("POST", "servers/t1/inventory/use", JsonObject().apply { addProperty("slot", 9); addProperty("item", "minecraft:dirt") })
        val dropNoSlot = br1.call("POST", "servers/t1/inventory/drop", JsonObject().apply { addProperty("item", "minecraft:dirt") })
        val lockOff = br1.call("POST", "servers/t1/inventory/lock", JsonObject().apply { addProperty("slot", 9); addProperty("item", "minecraft:dirt"); addProperty("on", true) })
        val doorNone = br1.call("POST", "servers/nope/door")
        c.check(
            "조작: 접속 안 한 서버의 문 = NOT_ONLINE, 사용 = 409 not_online, 칸 없음 = 400, 잠금(아이템 없음) = 409 changed, 없는 서버 = 404",
            doorOff.status == 200 && doorOff.json?.get("result")?.asString == "NOT_ONLINE" && useOff.status == 409 && errorOf(useOff) == "not_online" &&
                dropNoSlot.status == 400 && lockOff.status == 409 && errorOf(lockOff) == "changed" && doorNone.status == 404,
        )
        val brTwo = WebBrowser(base)
        devLogin(brTwo, "TermsOne")
        c.check("같은 회원의 다른 기기는 다시 묻지 않음", brTwo.call("GET", "me").json?.getAsJsonObject("member")?.get("termsRequired")?.asBoolean == false && brTwo.call("GET", "presence").status == 200)
        val br2 = WebBrowser(base).also { devLogin(it, "TermsMinor") }
        br2.call("POST", "terms", JsonObject().apply { addProperty("version", TERMS_VERSION); addProperty("age", "minor_consent") })
        c.check("보호자 동의 → minor_consent", ageOf(br2.call("GET", "me")) == "minor_consent")
        // 3.11.2 부터 웹은 나이를 고르게 하지 않는다: 단추 하나가 "만 14세 이상 (미성년자면 보호자 동의)" 까지 확인한다
        val brOver = WebBrowser(base).also { devLogin(it, "TermsOver") }
        val over = brOver.call("POST", "terms", JsonObject().apply { addProperty("version", TERMS_VERSION); addProperty("age", "over14") })
        c.check("나이를 고르지 않고 동의 → over14, 관문 풀림", over.status == 200 && ageOf(brOver.call("GET", "me")) == "over14" && brOver.call("GET", "presence").status == 200)
        val br3 = WebBrowser(base).also { devLogin(it, "TermsKid") }
        val kidId = memberOf(br3.call("GET", "me").json) ?: ""
        val kidFile = File(data, "members/$kidId.json")
        val kidAccount = File(data, "accounts/${offline("TermsKid")}.json")
        val kidBefore = kidFile.exists() && kidAccount.exists()
        val under = br3.call("POST", "terms", JsonObject().apply { addProperty("version", TERMS_VERSION); addProperty("age", "under14") })
        c.check(
            "만 14세 미만 → 회원·계정·기기 지움, 쿠키 지움, 401",
            kidBefore && under.json?.get("deleted")?.asBoolean == true && !br3.cookies.containsKey("jamsu_session") && !kidFile.exists() && !kidAccount.exists() &&
                server.store.tokensOf(kidId).isEmpty() && br3.call("GET", "me").status == 401,
        )
        val siteRes = WebBrowser(base).call("GET", "site")
        val plan0 = siteRes.json?.getAsJsonArray("plans")?.firstOrNull()?.let { com.google.gson.Gson().fromJson(it, PlanRec::class.java) }
        c.check("site: 로그인 없이, 기본 요금제, 계좌 안내 없음", siteRes.status == 200 && plan0 == PlanRec("m30", "월 이용권", 30, 0, 2) && siteRes.json?.has("bank") == false && siteRes.json?.has("business") == true && siteRes.json?.has("notice") == true)
        val pageHttp = HttpClient.newHttpClient()
        val pages = listOf("terms-ko.html", "terms-en.html", "privacy-ko.html", "privacy-en.html").map {
            val r = pageHttp.send(HttpRequest.newBuilder(URI.create("$base/$it")).GET().build(), HttpResponse.BodyHandlers.ofString())
            Triple(r.statusCode(), r.headers().firstValue("Content-Type").orElse(""), r.body())
        }
        c.check("약관·방침 페이지 4개 200 text/html", pages.all { it.first == 200 && it.second.startsWith("text/html") && it.third.contains("data-biz") })
        leavePage(c, base)
        leaveForMember(c)
        npcPress(c)
        windowPress(c)

        // ---- 채팅 (3.3.0): 차단 목록·채팅 기록·보낸 채팅의 sensitive. 접속은 가짜 실행기로 (이 서버는 내장 실행기를 끈다)
        val (chatApp, chatBase) = launch("chat33", extra = { "localWorker=false\n" })
        val chatRunner = FakeRunner("wc")
        chatApp.scheduler.add(chatRunner)
        val cb = WebBrowser(chatBase).also { devLogin(it, "ChatUser"); agree(it) }
        fun blockNames(r: WebBrowser.Res) = r.json?.getAsJsonArray("blocks")?.map { it.asJsonObject.get("name").asString }
        fun named(n: String) = JsonObject().apply { addProperty("name", n) }
        val bl0 = cb.call("GET", "blocks")
        val bl1 = cb.call("POST", "blocks", named("Steve"))
        val bl2 = cb.call("POST", "blocks", named("steve"))
        val bl3 = cb.call("POST", "blocks", named(""))
        val bl4 = cb.call("POST", "blocks/remove", named("STEVE"))
        val bl5 = cb.call("POST", "blocks/remove", named("Nobody"))
        println("        → 차단 ${listOf(bl0, bl1, bl2, bl3, bl4, bl5).map { "${it.status} ${blockNames(it) ?: errorOf(it)}" }}")
        c.check(
            "차단 목록: 넣기 → 대소문자 무시로 하나만 → 빈 이름 400 bad_name → 빼기(대소문자 무시) → 없는 이름 빼기도 200",
            bl0.status == 200 && blockNames(bl0) == emptyList<String>() && blockNames(bl1) == listOf("Steve") && blockNames(bl2) == listOf("Steve") &&
                bl3.status == 400 && errorOf(bl3) == "bad_name" && bl4.status == 200 && blockNames(bl4) == emptyList<String>() &&
                bl5.status == 200 && blockNames(bl5) == emptyList<String>(),
        )
        cb.call("PUT", "servers/c1", Wire.entry(CloudEntry(id = "c1", name = "채팅 시험", address = "mc.example.org")))
        val cl0 = cb.call("GET", "servers/c1/chatlogs")
        val clOn = cb.call("POST", "servers/c1/chatlogs", JsonObject().apply { addProperty("on", true) })
        cb.call("POST", "servers/c1/start", JsonObject())
        waitFor(3000) { chatRunner.runs.isNotEmpty() }
        chatRunner.runs.lastOrNull()?.online()
        val sentHi = cb.call("POST", "servers/c1/chat", JsonObject().apply { addProperty("text", "hello") })
        val sentPw = cb.call("POST", "servers/c1/chat", JsonObject().apply { addProperty("text", "/login a b") })
        val today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul")).toString()
        val cl1 = cb.call("GET", "servers/c1/chatlogs")
        val dayLog = cb.raw("GET", "servers/c1/chatlogs/$today")
        val dayText = dayLog.third.toString(Charsets.UTF_8)
        val noDay = cb.call("GET", "servers/c1/chatlogs/2026-13-99")
        val badDay = cb.call("GET", "servers/c1/chatlogs/..%2Fx")
        // 검토 I3 (3.3.0): 하루치는 글 그대로(text/plain) 흘려 보내고(10MB 를 JSON 으로 한 번 더 만들지 않음), 같은 회원은 한 번에 하나만 받는다
        val memberLogs = File(root, "chat33/data/chatlogs").listFiles()?.singleOrNull { it.isDirectory }
        val dayFile = memberLogs?.let { File(it, "c1/$today.txt") }
        dayFile?.appendText(("a".repeat(99_999) + "\n").repeat(80))
        val bigLen = dayFile?.length() ?: 0L
        val logPort = URI(chatBase).port
        val stalled = java.net.Socket()
        stalled.receiveBufferSize = 4096
        stalled.connect(java.net.InetSocketAddress("127.0.0.1", logPort))
        stalled.getOutputStream().apply {
            write("GET /api/servers/c1/chatlogs/$today HTTP/1.1\r\nHost: 127.0.0.1:$logPort\r\nX-Jamsu: 1\r\nCookie: ${cb.cookieHeader()}\r\n\r\n".toByteArray())
            flush()
        }
        Thread.sleep(800) // 서버가 보내다가 막힐 때까지 (이 소켓은 읽지 않는다)
        val busyLog = cb.raw("GET", "servers/c1/chatlogs/$today")
        stalled.close()
        Thread.sleep(500)
        var freeLog = cb.raw("GET", "servers/c1/chatlogs/$today")
        if (freeLog.first != 200) { Thread.sleep(1500); freeLog = cb.raw("GET", "servers/c1/chatlogs/$today") }
        val busyErr = try { JsonParser.parseString(busyLog.third.toString(Charsets.UTF_8)).asJsonObject.get("error")?.asString } catch (e: Exception) { null }
        println("        → 큰 기록 ${bigLen}바이트: 받는 중에 또 ${busyLog.first} $busyErr (${busyLog.third.size}바이트), 끊은 뒤 ${freeLog.first} ${freeLog.second} ${freeLog.third.size}바이트")
        c.check("채팅 기록: 같은 회원이 받는 중이면 두 번째는 429 busy, 끊으면 다시 받음 (파일 그대로)",
            bigLen > 8_000_000 && busyLog.first == 429 && busyErr == "busy" && freeLog.first == 200 && freeLog.third.size.toLong() == bigLen)

        val clDel = cb.call("DELETE", "servers/c1/chatlogs")
        val cl2 = cb.call("GET", "servers/c1/chatlogs")
        val noServer = cb.call("GET", "servers/nope/chatlogs")
        fun dates(r: WebBrowser.Res) = r.json?.getAsJsonArray("days")?.map { it.asJsonObject.get("date").asString }
        println("        → 채팅 기록 ${cl0.json} / ${cl1.json} / ${noDay.status} ${badDay.status} / ${cl2.json} / ${noServer.status}")
        c.check(
            "채팅 기록: 처음엔 꺼짐 → 켜기 → 보낸 채팅이 오늘 기록에 → 없는 날짜 404·잘못된 날짜 400 → 지우기 → 없는 서버 404",
            cl0.json?.get("on")?.asBoolean == false && dates(cl0) == emptyList<String>() && clOn.json?.get("on")?.asBoolean == true &&
                cl1.json?.get("on")?.asBoolean == true && dates(cl1) == listOf(today) &&
                dayLog.first == 200 && dayLog.second?.startsWith("text/plain; charset=utf-8") == true && !dayText.contains("hello") &&
                dayText.contains("] * 나: /login ****") &&
                noDay.status == 404 && errorOf(noDay) == "not_found" && badDay.status == 400 && errorOf(badDay) == "bad_request" &&
                clDel.status == 200 && dates(cl2) == emptyList<String>() && cl2.json?.get("on")?.asBoolean == true && noServer.status == 404,
        )
        c.check("보낸 채팅의 답: 비밀번호 명령어면 sensitive", sentHi.status == 200 && sentHi.json?.get("sensitive")?.asBoolean == false && sentPw.json?.get("sensitive")?.asBoolean == true)
        c.check("요청 기록의 경로: 날짜·이름은 가림", routeForLog("/api/servers/x/chatlogs/2026-12-08") == "/api/servers/{…}/chatlogs/{…}" && routeForLog("/api/blocks/remove") == "/api/blocks/remove")

        // ---- 지도 (3.4.0): 없는 서버 404, 접속 전 view=null, 접속 중이면 실행기의 답(반경·key 를 넘김), gzip
        val mapRun = chatRunner.runs.lastOrNull()
        mapRun?.mapAnswer = MapView("wk", 10.5, 64.0, -3.5, 0f, "minecraft:overworld", emptyList(), null, null,
            MapGrid(-30, -44, 81, 64, "minecraft:overworld", ByteArray(81 * 81 * 4) { (it % 7).toByte() }))
        fun mapBody(r: Int, k: String? = null) = JsonObject().apply { addProperty("r", r); k?.let { addProperty("k", it) } }
        cb.call("PUT", "servers/c2", Wire.entry(CloudEntry(id = "c2", name = "지도 시험", address = "mc.example.org")))
        val mapNone = cb.call("POST", "servers/nope/map", mapBody(40))
        val mapOff = cb.call("POST", "servers/c2/map", mapBody(40))
        val mapOn = cb.call("POST", "servers/c1/map", mapBody(40, "old"))
        println("        → 지도 ${mapNone.status} ${mapOff.status} ${mapOff.json} / ${mapOn.status} key=${mapOn.json?.getAsJsonObject("view")?.get("key")} / 물은 것 ${mapRun?.mapAsks}")
        c.check("지도: 없는 서버 404, 접속 전 view=null, 접속 중이면 실행기의 답 (반경·key 를 넘김)",
            mapNone.status == 404 && errorOf(mapNone) == "not_found" && mapOff.status == 200 && mapOff.json?.get("view")?.isJsonNull == true &&
                mapOn.status == 200 && mapOn.json?.getAsJsonObject("view")?.get("key")?.asString == "wk" && mapRun?.mapAsks?.firstOrNull() == Triple(40, "old", null))

        // ---- 입력 녹음 (3.7.0): 몸에 run 이 있으면 녹음, 틀리면 400 이고 잠수는 그대로. 이동·지도는 IP 마다의 600번 한도와 따로 센다
        mapRun?.pos = Wire.Pos(10.5, 64.0, -3.5, "minecraft:overworld")
        fun post(path: String, json: String) = cb.call("POST", path, JsonParser.parseString(json).asJsonObject)
        val acceptedBad = BAD_TAPES.filter { "\"run\"" in it }.filter { b -> post("servers/c1/move", b).let { it.status != 400 || errorOf(it) != "bad_request" } }
        val badDoor = post("servers/c1/door", """{"run":"a b","tick":7}""")
        c.check("망가진 녹음·문 차례는 400 이고 잠수는 그대로 $acceptedBad", acceptedBad.isEmpty() && mapRun?.pieces?.isEmpty() == true &&
            badDoor.status == 400 && errorOf(badDoor) == "bad_request" && mapRun.doorSpots.isEmpty())
        val goodTape = post("servers/c1/move", """{"run":"w-1","from":0,"f":[[2,100,0,0],[1,0,0,0]],"end":false}""")
        val offTape = post("servers/c2/move", """{"run":"w-1","from":0,"f":[[2,100,0,0]]}""")
        val turnDoor = post("servers/c1/door", """{"run":"w-1","tick":3}""")
        c.check("녹음은 실행기로, 접속 중이 아니면 409, 문에는 차례를", goodTape.status == 200 && mapRun?.pieces?.singleOrNull()?.frames?.size == 3 &&
            offTape.status == 409 && errorOf(offTape) == "not_sent" && turnDoor.status == 200 && mapRun.doorSpots.singleOrNull()?.tick == 3)
        c.check("예전 이동 요청도 그대로 됨", post("servers/c1/move", """{"east":1,"south":0}""").status == 200 && mapRun?.pieces?.size == 1)
        val many = (1..700).map { post("servers/c1/move", """{"run":"w-1","from":3,"f":[]}""").status }
        val infoAfter = cb.call("GET", "info")
        c.check("이동은 IP 마다 분당 600번 한도와 따로 (${many.groupingBy { it }.eachCount()}, 다른 요청 ${infoAfter.status})", many.all { it == 200 } && infoAfter.status == 200)
        val flat = flatWorld()
        val near = kr.jamsuham.core.world.NearShapes.of(flat, 8.5, 64.0, 8.5)!!
        mapRun?.mapAnswer = MapView("wk", 8.5, 64.0, 8.5, 0f, "w", emptyList(), null, null, null, 77,
            kr.jamsuham.core.world.MoveState(null, 0, 0, 8.5, 64.0, 8.5, 0.0, 0.0, 0.0, true, false, 0f), near.key, near)
        val moveMap = post("servers/c1/map", """{"r":40,"k":"wk","nk":"old"}""").json?.getAsJsonObject("view")
        c.check("지도: 지형 열쇠를 넘기고, 답에 시계·내 상태·발 둘레 지형", mapRun?.mapAsks?.last() == Triple(40, "wk", "old") && moveMap?.get("t")?.asLong == 77L &&
            moveMap.getAsJsonObject("me")?.get("nk")?.asString == near.key && moveMap.getAsJsonObject("near")?.get("k")?.asString == near.key)
        mapRun?.mapAnswer = MapView("wk", 10.5, 64.0, -3.5, 0f, "minecraft:overworld", emptyList(), null, null,
            MapGrid(-30, -44, 81, 64, "minecraft:overworld", ByteArray(81 * 81 * 4) { (it % 7).toByte() }))

        val (gzStatus, gzEnc, gzBytes) = cb.callGzip("POST", "servers/c1/map", mapBody(40))
        val gzView = try {
            val text = java.util.zip.GZIPInputStream(gzBytes.inputStream()).readBytes().toString(Charsets.UTF_8)
            JsonParser.parseString(text).asJsonObject.getAsJsonObject("view")?.let { MapView.parse(it) }
        } catch (e: Exception) {
            null
        }
        println("        → gzip ${gzStatus} ${gzEnc} ${gzBytes.size}바이트 (풀면 격자 ${gzView?.grid?.size})")
        c.check("지도: Accept-Encoding: gzip 이면 gzip 으로 보냄", gzStatus == 200 && gzEnc == "gzip" && gzView?.grid?.size == 81 &&
            gzView.grid?.cells?.contentEquals(mapRun?.mapAnswer?.grid?.cells) == true)

        // ---- 웨이포인트 (3.4.0): 회원·서버별 저장, REST·SSE·스냅샷, 서버를 지우면 함께
        val cbId = cb.call("GET", "me").json?.getAsJsonObject("member")?.get("id")?.asString.orEmpty()
        val cbMember = chatApp.store.member(cbId)!!
        val wpSub = Subscriber("wp-test")
        chatApp.sessions.attach(cbMember, wpSub, null)
        fun wpEvents(): List<JsonObject> = generateSequence { wpSub.queue.poll() }.filter { it.type == "waypoints" }
            .map { JsonParser.parseString(it.data).asJsonObject }.toList()
        fun wp(name: Any?, x: Any? = 10, y: Any? = 64, z: Any? = -3, color: Any? = 0xFF8800, world: Any? = "minecraft:overworld", id: String? = null) = JsonObject().apply {
            fun put(k: String, v: Any?) {
                when (v) {
                    is Number -> addProperty(k, v)
                    is String -> addProperty(k, v)
                }
            }
            put("name", name); put("x", x); put("y", y); put("z", z); put("color", color); put("world", world); id?.let { addProperty("id", it) }
        }
        fun wpList(r: WebBrowser.Res) = r.json?.getAsJsonArray("waypoints")?.map { it.asJsonObject }
        fun wpNames(r: WebBrowser.Res) = wpList(r)?.map { it.get("name").asString }
        wpEvents()
        val wpEmpty = cb.call("GET", "servers/c1/waypoints")
        val wpMade = cb.call("POST", "servers/c1/waypoints", wp("집"))
        val made = wpList(wpMade)?.singleOrNull()
        val madeId = made?.get("id")?.asString
        val evMade = wpEvents()
        val wpEdited = cb.call("POST", "servers/c1/waypoints", wp("광산", color = 0x00AAFF, id = madeId))
        val edited = wpList(wpEdited)?.singleOrNull()
        val evEdited = wpEvents()
        val wpRemoved = cb.call("POST", "servers/c1/waypoints/remove", JsonObject().apply { addProperty("id", madeId) })
        val evRemoved = wpEvents()
        println("        → 웨이포인트 ${wpEmpty.json} / 만듦 $made / 고침 $edited / 지움 ${wpRemoved.json} / 소식 ${evMade.size} ${evEdited.size} ${evRemoved.size}")
        c.check("웨이포인트: 만들기·고치기·지우기와 SSE",
            wpEmpty.status == 200 && wpList(wpEmpty)?.isEmpty() == true && wpMade.status == 200 && madeId?.length == 12 &&
                made.get("name")?.asString == "집" && made.get("world")?.asString == "minecraft:overworld" && made.get("x")?.asInt == 10 &&
                made.get("y")?.asInt == 64 && made.get("z")?.asInt == -3 && made.get("color")?.asInt == 0xFF8800 &&
                evMade.singleOrNull()?.let { it.get("sid")?.asString == "c1" && it.getAsJsonArray("waypoints")?.size() == 1 } == true &&
                wpEdited.status == 200 && edited?.get("id")?.asString == madeId && edited.get("name")?.asString == "광산" && edited.get("color")?.asInt == 0x00AAFF &&
                evEdited.size == 1 && wpRemoved.status == 200 && wpList(wpRemoved)?.isEmpty() == true &&
                evRemoved.singleOrNull()?.getAsJsonArray("waypoints")?.size() == 0)

        cb.call("POST", "servers/c1/waypoints", wp("하나", x = 1, z = 1))
        cb.call("POST", "servers/c1/waypoints", wp("둘", x = 2, z = 2, world = ""))
        val helloSub = Subscriber("wp-hello")
        chatApp.sessions.attach(cbMember, helloSub, null)
        val wpHello = helloSub.queue.firstOrNull { it.type == "hello" }?.let { JsonParser.parseString(it.data).asJsonObject }
            ?.getAsJsonArray("sessions")?.map { it.asJsonObject }?.firstOrNull { it.getAsJsonObject("entry")?.get("id")?.asString == "c1" }
            ?.getAsJsonArray("waypoints")?.map { it.asJsonObject.get("name").asString }
        val wpDisk = kr.jamsuham.cloud.DataStore(File(root, "chat33/data")).servers(cbId).waypoints["c1"]?.map { it.name to it.world }
        println("        → 스냅샷 $wpHello, 파일 $wpDisk")
        c.check("웨이포인트: 스냅샷(hello)과 파일에 남음", wpHello == listOf("하나", "둘") && wpDisk == listOf("하나" to "minecraft:overworld", "둘" to ""))

        val badName = listOf(wp("   "), wp("")).map { cb.call("POST", "servers/c1/waypoints", it) }
        val long = cb.call("POST", "servers/c1/waypoints", wp("가".repeat(31)))
        val edge = cb.call("POST", "servers/c1/waypoints", wp("끝", x = 30_000_000, y = -2048, z = -30_000_000, color = 0xFFFFFF, world = null))
        val badReq = listOf(wp("x", x = 30_000_001), wp("z", z = -30_000_001), wp("y", y = 2049), wp("색", color = 0x1000000), wp("색2", color = -1),
            wp("글자", x = "abc"), wp("소수", x = 1.5), wp("색없음", color = null), wp("y없음", y = null)).map { cb.call("POST", "servers/c1/waypoints", it) }
        println("        → 이름 ${badName.map { "${it.status} ${errorOf(it)}" }} / 31자 ${wpNames(long)?.lastOrNull()?.length} / 끝 ${edge.status} / 범위·숫자 ${badReq.map { "${it.status} ${errorOf(it)}" }}")
        c.check("웨이포인트: 빈 이름 bad_name, 31자는 30자로, 빈 월드·월드 없음은 받음, 좌표 범위 밖·숫자 아님 bad_request",
            badName.all { it.status == 400 && errorOf(it) == "bad_name" } && long.status == 200 && wpNames(long)?.lastOrNull() == "가".repeat(30) &&
                edge.status == 200 && wpList(edge)?.lastOrNull()?.let { it.get("x").asInt == 30_000_000 && it.get("y").asInt == -2048 && it.get("world").asString == "" } == true &&
                badReq.all { it.status == 400 && errorOf(it) == "bad_request" })

        for (i in 1..99) chatApp.sessions.putWaypoint(cbId, "c2", null, "N$i", "", i, 64, i, 0)
        val wp100 = cb.call("POST", "servers/c2/waypoints", wp("백"))
        val wp101 = cb.call("POST", "servers/c2/waypoints", wp("백하나"))
        println("        → 100번째 ${wp100.status} ${wpList(wp100)?.size}개, 101번째 ${wp101.status} ${errorOf(wp101)}")
        c.check("웨이포인트: 101번째는 409 limit", wp100.status == 200 && wpList(wp100)?.size == 100 && wp101.status == 409 && errorOf(wp101) == "limit")

        val noWp = cb.call("POST", "servers/c1/waypoints", wp("없음", id = "nope12345678"))
        val noSrv = listOf(cb.call("GET", "servers/nope/waypoints"), cb.call("POST", "servers/nope/waypoints", wp("없음")),
            cb.call("POST", "servers/nope/waypoints/remove", JsonObject().apply { addProperty("id", "x") }))
        val removeMissing = cb.call("POST", "servers/c1/waypoints/remove", JsonObject().apply { addProperty("id", "nope12345678") })
        c.check("웨이포인트: 없는 id 고치기 404, 없는 서버 404, 없는 id 지우기는 목록 그대로",
            noWp.status == 404 && errorOf(noWp) == "not_found" && noSrv.all { it.status == 404 && errorOf(it) == "not_found" } &&
                removeMissing.status == 200 && wpList(removeMissing)?.size == 4)

        val delC2 = cb.call("DELETE", "servers/c2")
        cb.call("PUT", "servers/c2", Wire.entry(CloudEntry(id = "c2", name = "다시", address = "mc.example.org")))
        val c2Again = cb.call("GET", "servers/c2/waypoints")
        val c2Disk = kr.jamsuham.cloud.DataStore(File(root, "chat33/data")).servers(cbId).waypoints["c2"]
        println("        → c2 지움 ${delC2.status}, 다시 만든 c2 ${wpList(c2Again)?.size}개, 파일 ${c2Disk?.size}")
        c.check("웨이포인트: 서버를 지우면 함께 지움", delC2.status == 200 && c2Again.status == 200 && wpList(c2Again)?.isEmpty() == true && c2Disk == null &&
            chatApp.store.servers(cbId).let { sf -> synchronized(sf) { sf.waypoints["c2"] } } == null)

        // ---- 회원 한 명에 계정 여러 개: 연결·옮기기·해제·서버별 계정
        val user = CloudClient(base).also { it.loginDev("LinkUser", "폰"); acceptTerms(it) }
        val user2 = CloudClient(base).also { it.loginDev("LinkUser2", "폰"); acceptTerms(it) }
        val user2Id = memberOf(user2.me())
        fun link(cl: CloudClient, name: String): JsonObject =
            cl.request("POST", "login/dev", JsonObject().apply { addProperty("name", name); addProperty("mode", "link") })
        fun uuids(cl: CloudClient): List<String> = cl.me().getAsJsonArray("accounts").map { it.asJsonObject.get("uuid").asString }
        val uuidAlt = offline("ApiAlt")
        val linked = link(user, "ApiAlt")
        c.check("계정 연결 → 2개", linked.get("moved")?.asBoolean == false && uuids(user).size == 2)
        link(user, "ApiAlt")
        c.check("같은 계정 다시 연결 → 그대로 2개", uuids(user).size == 2)
        for (n in listOf("ApiAlt3", "ApiAlt4", "ApiAlt5")) link(user, n)
        val sixth = fail { link(user, "ApiAlt6") }
        println("        → ${sixth?.status} ${sixth?.code} ${sixth?.message}")
        c.check("6번째 계정 → 409 limit_accounts", uuids(user).size == 5 && sixth?.status == 409 && sixth.code == "limit_accounts")

        val seenU = NodeSeen()
        val streamU = CloudStream(user, { null }, seenU)
        streamU.start()
        waitFor(5000) { seenU.events.any { it.first == "hello" } }
        fun lastEntry(id: String): JsonObject? = seenU.events
            .lastOrNull { it.first == "entry" && it.second.getAsJsonObject("session")?.getAsJsonObject("entry")?.get("id")?.asString == id }
            ?.second?.getAsJsonObject("session")
        val h1 = CloudEntry(id = "h1", name = "계정 고르기", address = "mc.example.org")
        fun put(account: String): JsonObject = user.request("PUT", "servers/h1", Wire.entry(h1).apply { addProperty("account", account) })
        user.putEntry(h1)
        val bad = fail { put(offline("LinkUser2")) }
        println("        → ${bad?.status} ${bad?.code} ${bad?.message}")
        c.check("PUT 에 남의 계정 → 400 bad_account", bad?.status == 400 && bad.code == "bad_account")
        put(uuidAlt)
        waitFor(3000) { lastEntry("h1")?.get("account")?.takeIf { it.isJsonPrimitive }?.asString == uuidAlt }
        c.check("서버별 계정 고르기 → 세션 묶음의 account", lastEntry("h1")?.get("account")?.takeIf { it.isJsonPrimitive }?.asString == uuidAlt)

        val moved = link(user2, "ApiAlt")
        c.check("다른 회원이 연결 → 옮겨짐", moved.get("moved")?.asBoolean == true && uuidAlt !in uuids(user) && uuidAlt in uuids(user2))
        waitFor(3000) { lastEntry("h1")?.get("account")?.isJsonNull == true }
        c.check("옮겨진 계정을 쓰던 서버 → account null", lastEntry("h1")?.get("account")?.isJsonNull == true)
        val alt = CloudClient(base).also { it.loginDev("ApiAlt", "폰"); acceptTerms(it) }
        c.check("옮겨진 계정으로 로그인 → 새 주인 회원", user2Id != null && memberOf(alt.me()) == user2Id)

        val uuid3 = offline("ApiAlt3")
        put(uuid3)
        waitFor(3000) { lastEntry("h1")?.get("account")?.takeIf { it.isJsonPrimitive }?.asString == uuid3 }
        val unlinked = codeOf { user.request("DELETE", "accounts/$uuid3") }
        c.check("연결 해제 → 200, 계정 파일 없음", unlinked == null && !File(data, "accounts/$uuid3.json").exists() && uuid3 !in uuids(user))
        waitFor(3000) { lastEntry("h1")?.get("account")?.isJsonNull == true }
        c.check("해제한 계정을 쓰던 서버 → account null", lastEntry("h1")?.get("account")?.isJsonNull == true)
        c.check("남의 계정 해제 → 404 not_found", codeOf { user.request("DELETE", "accounts/$uuidAlt") } == "not_found" && File(data, "accounts/$uuidAlt.json").exists())
        val last = fail { b.request("DELETE", "accounts/${offline("ApiUserB")}") }
        println("        → ${last?.status} ${last?.code} ${last?.message}")
        c.check("마지막 계정 해제 → 409 last_account", last?.status == 409 && last.code == "last_account")
        streamU.stop()

        // v2 데이터 폴더로 켜면 옮긴 뒤 그 회원으로 로그인된다
        val uuidA = offline("Alpha")
        val (_, baseOld) = launch("v2") { d -> writeV2(d, uuidA, "Alpha") }
        val old = CloudClient(baseOld)
        old.loginDev("Alpha", "시험폰")
        acceptTerms(old)
        val meOld = old.me()
        val seenOld = NodeSeen()
        val streamOld = CloudStream(old, { null }, seenOld)
        streamOld.start()
        waitFor(5000) { seenOld.events.any { it.first == "hello" } }
        val sessionsOld = seenOld.events.firstOrNull { it.first == "hello" }?.second?.getAsJsonArray("sessions")
        c.check(
            "v2 데이터로 켜기 → 옮겨진 회원으로 로그인, 서버 목록 그대로",
            meOld.getAsJsonObject("member").get("name").asString == "Alpha" && memberOf(meOld) == Migration.memberIdFor(uuidA) &&
                sessionsOld?.size() == 2 && sessionsOld[0].asJsonObject.get("account")?.asString == uuidA,
        )
        streamOld.stop()

        // 이용 기간 정리(7일)와 로그인 정보 확인: 부품을 직접 부른다. premium.txt 가 없으니 아무도 이용할 수 없다
        val (lapse, lapseBase) = launch("lapse", premiumMode = "allowlist")
        val ls = lapse.store
        val now = System.currentTimeMillis()
        val day = 24 * 3600_000L
        /** 이용 기간이 끝난 지 8일 된 회원 + 로그인 정보가 저장된 정품 계정 하나 */
        fun lapsedMember(id: String, name: String): Pair<MemberRec, String> {
            val m = MemberRec(id = id, createdAt = now - 30 * day, lastLoginAt = now - 20 * day, name = name, lapsedAt = now - 8 * day)
            ls.saveMember(m)
            val uuid = offline(name)
            ls.saveAccount(AccountRec(uuid = uuid, name = name, createdAt = now - 30 * day, lastLoginAt = now - 20 * day, auth = "v1:x", dev = false, memberId = id))
            return m to uuid
        }
        val (back, uuidBack) = lapsedMember("lapseBack01", "Returner")
        lapse.members.signin(MsAuth.Profile(uuidBack, "Returner"), "v1:y", dev = false)
        lapse.sessions.putEntry(back.id, CloudEntry(id = "r1", name = "돌아와서 넣은 서버", address = "mc.example.org"), null)
        val (gone, uuidGone) = lapsedMember("lapseGone01", "Leaver")
        lapse.sessions.putEntry(gone.id, CloudEntry(id = "g1", name = "남아 있던 서버", address = "mc.example.org"), null)
        lapse.sessions.sweepLicenses(now)
        c.check(
            "다시 로그인한 회원: 7일 정리가 새 로그인 정보·새 서버를 지우지 않고 시계를 새로 시작",
            ls.account(uuidBack)?.auth == "v1:y" && ls.servers(back.id).entries.containsKey("r1") && ls.member(back.id)?.lapsedAt == now,
        )
        c.check(
            "다시 로그인하지 않은 회원: 7일 정리가 로그인 정보·서버 목록을 지우고 회원·계정은 남김",
            ls.account(uuidGone)?.auth == null && ls.account(uuidGone) != null && ls.servers(gone.id).entries.isEmpty() && ls.member(gone.id) != null,
        )
        // 계정 연결도 다시 로그인한 것과 같다 (돌아오는 방식의 로그인은 계정 연결로 온다): 7일 시계를 지운다
        val (linker, _) = lapsedMember("lapseLink01", "Linker")
        lapse.members.link(linker, MsAuth.Profile(offline("LinkerAlt"), "LinkerAlt"), "v1:z", dev = false)
        c.check(
            "이용 기간이 끝난 회원이 계정 연결 → 7일 시계(lapsedAt) 지움",
            ls.member(linker.id)?.lapsedAt == null && (ls.member(linker.id)?.lastLoginAt ?: 0) >= now && ls.account(offline("LinkerAlt"))?.auth == "v1:z",
        )
        ls.deleteMember(gone.id)
        c.check(
            "지운 회원은 updateMember 가 다시 쓰지 않음",
            ls.updateMember(gone.id) { it.copy(lapsedAt = now) } == null && ls.member(gone.id) == null && !File(lapse.config.dataDir, "members/${gone.id}.json").exists(),
        )
        // 이용권이 없거나 정지된 회원의 시작 거절 (402 no_license, 정지면 사유), me 의 limits.sessions 는 이용권의 동시 수
        val brKey = WebBrowser(lapseBase).also { devLogin(it, "NoKey"); agree(it) }
        val keyId = memberOf(brKey.call("GET", "me").json) ?: ""
        lapse.sessions.putEntry(keyId, CloudEntry(id = "k1", name = "이용권 시험", address = "mc.example.org"), null)
        val noKey = brKey.call("POST", "servers/k1/start")
        lapse.license.setSuspended(keyId, true, "규칙 위반", "admin:test", "admin:sus-web1")
        val suspendedStart = brKey.call("POST", "servers/k1/start")
        c.check(
            "이용권 없음 → 시작 402 no_license, 정지 → 사유를 붙여 402",
            noKey.status == 402 && errorOf(noKey) == "no_license" && noKey.json?.get("message")?.asString == "이용권이 필요합니다. 계정 창에서 이용권을 확인해 주세요" &&
                suspendedStart.status == 402 && errorOf(suspendedStart) == "no_license" && suspendedStart.json?.get("message")?.asString == "이용이 정지됐습니다: 규칙 위반",
        )
        lapse.license.setSuspended(keyId, false, null, "admin:test", "admin:sus-web2")
        lapse.license.credit(keyId, 30, false, 1, "admin_extend", "admin:ext-web1", "admin:test")
        val meKey = brKey.call("GET", "me").json
        c.check(
            "me: limits.sessions·account.premium 은 이용권대로 (동시 1)",
            meKey?.getAsJsonObject("limits")?.get("sessions")?.asInt == 1 && meKey.getAsJsonObject("account")?.get("premium")?.asBoolean == true,
        )

        // credentials 의 거절 (네트워크 없이 — 마이크로소프트에 묻기 전에 끝난다)
        val la = lapse.auth
        fun refusal(block: () -> Unit): String? = try {
            block()
            null
        } catch (e: AuthException) {
            e.message ?: ""
        }
        val owner = MemberRec(id = "credOwner01", createdAt = now, lastLoginAt = now, name = "Owner").also { ls.saveMember(it) }
        val uuidReal = offline("RealAcc")
        val uuidDev = offline("DevAcc")
        val uuidNoAuth = offline("NoAuth")
        ls.saveAccount(AccountRec(uuid = uuidReal, name = "RealAcc", createdAt = now, lastLoginAt = now, auth = "v1:x", dev = false, memberId = owner.id))
        ls.saveAccount(AccountRec(uuid = uuidDev, name = "DevAcc", createdAt = now, lastLoginAt = now, auth = null, dev = true, memberId = owner.id))
        ls.saveAccount(AccountRec(uuid = uuidNoAuth, name = "NoAuth", createdAt = now, lastLoginAt = now, auth = null, dev = false, memberId = owner.id))
        val notMine = "이 회원에 연결돼 있지 않습니다"
        val relogin = "계정에 다시 로그인해 주세요"
        c.check(
            "credentials: 다른 회원의 계정이면 거절 (시험 계정도)",
            refusal { la.credentials(uuidReal, "someoneElse", false) }?.contains(notMine) == true &&
                refusal { la.credentials(uuidDev, "someoneElse", false) }?.contains(notMine) == true &&
                la.credentials(uuidDev, owner.id, false).name == "DevAcc",
        )
        c.check("credentials: 로그인 정보가 없는 계정은 거절", refusal { la.credentials(uuidNoAuth, owner.id, false) }?.contains(relogin) == true)

        /** 계정 잠금을 쥔 채 [call] 을 다른 스레드에서 부르고, 기다리는 사이 [change] 한 뒤 놓는다. 거절 문구 (거절이 아니면 null) */
        fun whileLocked(uuid: String, change: () -> Unit, call: () -> Unit): String? {
            var out: String? = "끝나지 않음"
            val t = Thread { out = refusal(call) }
            la.withAccountLock(uuid) {
                t.start()
                Thread.sleep(300)
                change()
            }
            t.join(5000)
            return out
        }
        val movedAway = whileLocked(uuidDev, { ls.saveAccount(ls.account(uuidDev)!!.copy(memberId = "someoneElse")) }) { la.credentials(uuidDev, owner.id, false) }
        val wiped = whileLocked(uuidReal, { ls.saveAccount(ls.account(uuidReal)!!.copy(auth = null)) }) { la.credentials(uuidReal, owner.id, false) }
        println("        → 넘어간 계정: $movedAway / 지워진 로그인 정보: $wiped")
        c.check(
            "credentials: 잠금을 기다리는 사이 다른 회원에게 넘어가거나 로그인 정보가 지워진 계정은 거절",
            movedAway?.contains(notMine) == true && wiped?.contains(relogin) == true,
        )

        // ---- 돌아오는 방식의 마이크로소프트 로그인 (인증 코드 + PKCE, 공개 클라이언트).
        // 가짜 마이크로소프트 토큰 서버를 띄우고, publicUrl·client ID 를 둔 서버를 시험 모드의 가짜 주소로 켠다 (속성은 켜기 전에).
        // 묶음마다 X-Forwarded-For 로 다른 IP 를 보내 횟수 제한이 섞이지 않게 한다
        val cid = "11111111-2222-3333-4444-555555555555"
        val forms = CopyOnWriteArrayList<Map<String, String>>()
        val ms = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).also { fakeMs = it }
        ms.createContext("/token") { ex ->
            val f = formOf(String(ex.requestBody.readAllBytes(), Charsets.UTF_8))
            forms += f
            // code-<닉네임> → 시험 모드의 토큰 "dev:<닉네임>", code-bad → 토큰 서버 오류
            val code = f["code"].orEmpty()
            val good = code.startsWith("code-") && code != "code-bad"
            val bytes = (if (good) "{\"access_token\":\"dev:${code.removePrefix("code-")}\",\"refresh_token\":\"r1\",\"expires_in\":3600}" else "{\"error\":\"invalid_grant\"}").toByteArray()
            ex.responseHeaders.set("Content-Type", "application/json")
            ex.sendResponseHeaders(if (good) 200 else 400, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        ms.start()
        val fakeAuthorize = "http://127.0.0.1:${ms.address.port}/authorize"
        System.setProperty("jamsu.msAuthorizeUrl", fakeAuthorize)
        System.setProperty("jamsu.msTokenUrl", "http://127.0.0.1:${ms.address.port}/token")
        val (app2, publicUrl) = launch("redirect", extra = { port -> "publicUrl=http://127.0.0.1:$port\nmsClientId=$cid\n" })
        fun enc(v: String): String = URLEncoder.encode(v, Charsets.UTF_8)
        /** [br] 에서 로그인을 시작한다 → (응답, 마이크로소프트로 보내는 주소의 매개변수) */
        fun start(br: WebBrowser, ip: String, mode: String = "signin"): Pair<WebBrowser.Page, Map<String, String>> {
            val r = br.page("/api/login/start?mode=$mode", ip)
            return r to formOf(r.location?.substringAfter('?', "").orEmpty())
        }
        fun callback(br: WebBrowser, ip: String, query: String): WebBrowser.Page = br.page("/api/login/callback?$query", ip)

        val probe = WebBrowser(publicUrl)
        c.check("loginMode redirect, 기기 코드 404", probe.call("GET", "info").json?.get("loginMode")?.asString == "redirect" && probe.call("POST", "login/device", JsonObject()).status == 404)

        // 로그인 (signin)
        val ipS = "10.5.0.1"
        val br = WebBrowser(publicUrl)
        val (started, q) = start(br, ipS)
        println("        → start ${started.status} ${started.location?.substringBefore('?')}")
        c.check(
            "start → 302 + 매개변수",
            started.status == 302 && started.location.orEmpty().startsWith(fakeAuthorize) && q["client_id"] == cid && q["response_type"] == "code" &&
                q["response_mode"] == "query" && q["redirect_uri"] == "$publicUrl/api/login/callback" && q["scope"] == "XboxLive.signin offline_access" &&
                q["code_challenge_method"] == "S256" && q["prompt"] == "select_account" && q["state"].orEmpty().length >= 22 && q["code_challenge"]?.length == 43,
        )
        val oauth = started.cookie("jamsu_oauth").orEmpty()
        c.check("state 쿠키: HttpOnly·Lax·/api/login·600초", oauth.contains("HttpOnly") && oauth.contains("SameSite=Lax") && oauth.contains("Path=/api/login") && oauth.contains("Max-Age=600"))
        val nonce = br.cookies["jamsu_oauth"].orEmpty()
        val okQuery = "code=code-ApiUser&state=${enc(q["state"].orEmpty())}"
        val noCookie = callback(WebBrowser(publicUrl), ipS, okQuery)
        c.check("쿠키 없이 콜백 → state 오류, 로그인 안 됨", noCookie.body.contains("login_error=state") && noCookie.cookie("jamsu_session") == null)
        // 다른 브라우저: 자기 로그인을 시작해서 받은 (진짜) 쿠키로 남의 콜백 주소를 연다
        val other = WebBrowser(publicUrl).also { start(it, ipS) }
        val wrong = callback(other, ipS, okQuery)
        val right = callback(br, ipS, okQuery)
        val session = right.cookie("jamsu_session").orEmpty()
        println("        → callback ${right.status} ${right.body.substringAfter("url=", "").substringBefore('"')} / 다른 쿠키 ${wrong.body.substringAfter("url=", "").substringBefore('"')}")
        c.check("다른 쿠키로 콜백 → state 오류, 진짜 로그인은 그대로 끝낼 수 있음", wrong.body.contains("login_error=state") && wrong.cookie("jamsu_session") == null && session.isNotEmpty())
        c.check("콜백 → 세션 쿠키(Strict) + 첫 화면으로", right.status == 200 && right.body.contains("url=/\"") && session.contains("SameSite=Strict"))
        val f = forms.lastOrNull { it["code"] == "code-ApiUser" }.orEmpty()
        c.check(
            "토큰 요청: grant·code·redirect_uri·client_id, 비밀값 없음",
            f["grant_type"] == "authorization_code" && f["code"] == "code-ApiUser" && f["redirect_uri"] == "$publicUrl/api/login/callback" && f["client_id"] == cid && "client_secret" !in f,
        )
        val verifier = f["code_verifier"]
        c.check("토큰 요청: PKCE S256 이 맞음", verifier != null && s256(verifier) == q["code_challenge"])
        c.check("세션 쿠키로 me → 그 회원", br.call("GET", "me").json?.getAsJsonObject("member")?.get("name")?.asString == "ApiUser")
        // 콜백이 지운 쿠키를 다시 실어 보내도 기록은 한 번만 쓴다
        br.cookies["jamsu_oauth"] = nonce
        c.check("같은 콜백 다시 → state 오류", callback(br, ipS, okQuery).body.contains("login_error=state"))
        val late = WebBrowser(publicUrl)
        val stateLate = start(late, ipS).second["state"].orEmpty()
        app2.redirect.ageForTest(stateLate, 601_000)
        val expired = callback(late, ipS, "code=code-ApiUser&state=${enc(stateLate)}")
        c.check("만료된 state → state 오류", expired.body.contains("login_error=state") && expired.cookie("jamsu_session") == null)
        val cancel = WebBrowser(publicUrl)
        val stateCancel = start(cancel, ipS).second["state"].orEmpty()
        val denied = callback(cancel, ipS, "error=access_denied&error_description=cancelled&state=${enc(stateCancel)}")
        c.check("취소(access_denied) → access_denied", denied.body.contains("login_error=access_denied"))
        val broken = WebBrowser(publicUrl)
        val stateBad = start(broken, ipS).second["state"].orEmpty()
        c.check("토큰 서버 오류 → ms_error", callback(broken, ipS, "code=code-bad&state=${enc(stateBad)}").body.contains("login_error=ms_error"))

        // 계정 추가 (link): br 은 위에서 로그인한 ApiUser
        val ipL = "10.5.0.2"
        fun linkVia(b: WebBrowser, name: String): WebBrowser.Page {
            val state = start(b, ipL, "link").second["state"].orEmpty()
            return callback(b, ipL, "code=code-$name&state=${enc(state)}")
        }
        fun accountCount(b: WebBrowser): Int? = b.call("GET", "me").json?.getAsJsonArray("accounts")?.size()
        val linkedPage = linkVia(br, "ApiAlt")
        c.check("link → 계정 추가, #linked", linkedPage.body.contains("#linked=ApiAlt") && accountCount(br) == 2)
        val noLogin = WebBrowser(publicUrl).page("/api/login/start?mode=link", ipL)
        c.check("link 를 로그인 없이 → login_required (MS 로 안 보냄)", noLogin.status == 200 && noLogin.body.contains("login_error=login_required") && noLogin.location == null)
        val leaver = WebBrowser(publicUrl)
        leaver.call("POST", "login/dev", JsonObject().apply { addProperty("name", "LinkLeaver") })
        val stateLeave = start(leaver, ipL, "link").second["state"].orEmpty()
        leaver.call("POST", "logout", JsonObject())
        val afterLogout = callback(leaver, ipL, "code=code-ApiAlt2&state=${enc(stateLeave)}")
        c.check("link 중 그 기기 로그아웃 → login_required", afterLogout.body.contains("login_error=login_required") && app2.store.account(offline("ApiAlt2")) == null)
        for (n in listOf("ApiAlt3", "ApiAlt4", "ApiAlt5")) linkVia(br, n)
        val sixthPage = linkVia(br, "ApiAlt6")
        c.check("link 6번째 → limit_accounts", sixthPage.body.contains("login_error=limit_accounts") && accountCount(br) == 5)
        c.check("me 의 limits.accounts = 회원당 계정 수 (화면의 limit_accounts 문구용)", br.call("GET", "me").json?.getAsJsonObject("limits")?.get("accounts")?.asInt == 5)

        // 시작 횟수: 대기 중인 로그인은 IP 당 10개, 시작 요청은 IP 당 10분에 20번
        val ipR = "10.5.0.3"
        val flood = WebBrowser(publicUrl)
        val tries = (1..21).map { flood.page("/api/login/start?mode=signin", ipR) }
        c.check("대기 중인 로그인 IP 당 10개 → 11번째는 busy", tries[9].status == 302 && tries[10].body.contains("login_error=busy"))
        c.check("start 21번째 → rate_limited", tries[19].body.contains("login_error=busy") && tries[20].body.contains("login_error=rate_limited"))

        // publicUrl 이 없는 서버 (client ID 는 있음): 기기 코드 로그인
        val (_, baseDevice) = launch("device", extra = { "msClientId=$cid\n" })
        val device = WebBrowser(baseDevice)
        val infoDevice = device.call("GET", "info").json
        val nc = device.page("/api/login/start?mode=signin", "10.5.0.4")
        c.check("publicUrl 없음 → loginMode device, start 는 not_configured", infoDevice?.get("loginMode")?.asString == "device" && nc.body.contains("login_error=not_configured"))

        var cfgN = 0
        /** 그 값만 적은 cloud.properties 로 Config */
        fun cfg(v: String): Config = Config(File(root, "cfg${cfgN++}/cloud.properties").also { it.parentFile.mkdirs(); it.writeText("publicUrl=$v\n") })
        c.check(
            "publicUrl: 경로·http 바깥 주소는 안 받음, 끝의 / 는 뗌",
            cfg("https://example.com/jamsu").publicUrl == "" && cfg("http://example.com").publicUrl == "" &&
                cfg("https://jamsu.example.com/").publicUrl == "https://jamsu.example.com" && cfg("http://localhost:18800").publicUrl == "http://localhost:18800",
        )

        // ---- 이용권·입금·운영자 API (셋째 서버: 무료 명단 방식, 운영자 = ApiAdmin). admins= 는 하이픈 없는 대문자로 적어 같은 모양으로 맞추는지도 본다.
        // 틀린 키 횟수 항목만 같은 IP 를 쓰고 나머지는 브라우저마다 다른 IP 로 보낸다
        val D = 86_400_000L
        val adminUuid = "a4ed9fc0-9d50-3c57-ba16-6475efd7cda7"
        c.check("시험 운영자 uuid = ApiAdmin 의 오프라인 uuid", offline("ApiAdmin") == adminUuid)
        val cfgAdmins = Config(File(root, "cfgAdmins/cloud.properties").also { it.parentFile.mkdirs(); it.writeText("admins=A4ED9FC0-9D50-3C57-BA16-6475EFD7CDA7, 11112222333344445555666677778888\n") })
        c.check(
            "admins=: 하이픈·대소문자 상관없이 같은 모양으로 비교",
            cfgAdmins.isAdmin(listOf(adminUuid)) && cfgAdmins.isAdmin(listOf("11112222-3333-4444-5555-666677778888")) && !cfgAdmins.isAdmin(listOf(offline("ApiUser"))),
        )
        val (sales, salesBase) = launch("sales", premiumMode = "allowlist", extra = { "admins=${adminUuid.replace("-", "").uppercase()}\nmaxSessionsPerMember=2\n" })
        var ipN = 0
        fun member(name: String, ip: String = "10.8.0.${++ipN}"): WebBrowser = WebBrowser(salesBase).also { it.ip = ip; devLogin(it, name); agree(it) }
        fun obj(vararg p: Pair<String, Any?>): JsonObject = JsonObject().also { o ->
            for ((k, v) in p) when (v) {
                null -> o.add(k, com.google.gson.JsonNull.INSTANCE)
                is Number -> o.addProperty(k, v)
                is Boolean -> o.addProperty(k, v)
                is String -> o.addProperty(k, v)
                is com.google.gson.JsonElement -> o.add(k, v)
                else -> error("지원하지 않는 값")
            }
        }
        fun errOf(r: WebBrowser.Res) = errorOf(r)
        fun msgOf(r: WebBrowser.Res) = r.json?.get("message")?.asString.orEmpty()
        fun licenseOf(br: WebBrowser): JsonObject = br.call("GET", "license").json ?: JsonObject()
        fun allowanceOf(br: WebBrowser): JsonObject = licenseOf(br).getAsJsonObject("allowance")
        fun untilOf(br: WebBrowser): Long? = allowanceOf(br).get("until")?.takeIf { !it.isJsonNull }?.asLong
        fun makeKeys(adm: WebBrowser, vararg p: Pair<String, Any?>): List<JsonObject> =
            adm.call("POST", "admin/keys", obj(*p)).json?.getAsJsonArray("keys")?.map { it.asJsonObject } ?: emptyList()

        val admin = member("ApiAdmin")
        val buyer = member("ApiUser")
        val userId = memberOf(buyer.call("GET", "me").json) ?: ""
        val summaryDenied = buyer.call("GET", "admin/summary")
        c.check("운영자가 아니면 admin API 403", summaryDenied.status == 403 && errOf(summaryDenied) == "forbidden" && msgOf(summaryDenied) == "운영자만 쓸 수 있습니다")
        val adminRoutes = listOf(
            "GET" to "admin/keys", "POST" to "admin/keys", "POST" to "admin/keys/JAMSU-0000-0000-0000/revoke", "GET" to "admin/members",
            "GET" to "admin/members/$userId/ledger", "POST" to "admin/members/$userId/extend", "POST" to "admin/members/$userId/set",
            "POST" to "admin/members/$userId/suspend", "POST" to "admin/members/$userId/unsuspend", "GET" to "admin/deposits",
            "POST" to "admin/deposits/D1/confirm", "POST" to "admin/deposits/D1/reject", "GET" to "admin/site", "PUT" to "admin/site",
        )
        c.check("운영자 API 14개 경로 모두 비운영자 403", adminRoutes.all { (m, p) -> buyer.call(m, p, if (m == "GET") null else JsonObject()).status == 403 })
        val meAdmin = admin.call("GET", "me").json
        val meUser = buyer.call("GET", "me").json
        c.check(
            "me 에 member.admin 과 license",
            meAdmin?.getAsJsonObject("member")?.get("admin")?.asBoolean == true && meUser?.getAsJsonObject("member")?.get("admin")?.asBoolean == false &&
                meUser.getAsJsonObject("license")?.get("active")?.asBoolean == false && meUser.getAsJsonObject("license").get("source")?.asString == "none",
        )
        val s = admin.call("GET", "admin/summary").json!!
        c.check("운영자 요약", s.get("members").asInt == 2 && s.get("activeMembers").asInt == 0 && s.get("pendingDeposits").asInt == 0)

        // 키 만들기
        val ks = makeKeys(admin, "plan" to "m30", "count" to 2, "memo" to "시험")
        c.check("키 만들기 (요금제 m30 ×2)", ks.size == 2 && ks.all { it.get("days").asInt == 30 && it.get("sessions").asInt == 2 && LicenseKeys.normalize(it.get("key").asString) == it.get("key").asString })
        val foreverKey = makeKeys(admin, "forever" to true, "sessions" to 3, "count" to 1)
        val dayKey = makeKeys(admin, "days" to 5, "count" to 1)
        c.check(
            "plan 없이: 무기한(동시 3)·일수만(동시 수는 설정값 2)",
            foreverKey.size == 1 && foreverKey[0].get("forever").asBoolean && foreverKey[0].get("sessions").asInt == 3 &&
                dayKey.size == 1 && dayKey[0].get("days").asInt == 5 && dayKey[0].get("sessions").asInt == 2 && dayKey[0].get("forever").asBoolean == false,
        )
        val badKeyBodies = listOf(
            obj("plan" to "nope"), obj("count" to 1), obj("days" to 0), obj("days" to -3), obj("days" to 3651), obj("days" to 5, "sessions" to 0),
            obj("days" to 5, "sessions" to 11), obj("days" to 5, "count" to 0), obj("days" to 5, "count" to 51), obj("days" to 5, "memo" to "가".repeat(101)),
            obj("days" to "많이"), obj("forever" to false),
        )
        c.check("키 만들기 입력 검증: 없는 요금제·일수 없음·범위 밖·메모 길이 → 400", badKeyBodies.all { admin.call("POST", "admin/keys", it).status == 400 })
        val keyList = admin.call("GET", "admin/keys").json?.getAsJsonArray("keys")?.map { it.asJsonObject }.orEmpty()
        c.check("키 목록에 만든 키 (최근 것 먼저, usedByName 자리)", keyList.size >= 4 && keyList.any { it.get("key").asString == ks[0].get("key").asString } && keyList[0].get("key").asString == dayKey[0].get("key").asString)

        // 이용권 없으면 시작 402, 키 넣으면 license 소식 + 30일·동시 2
        val cl = CloudClient(salesBase).also { it.loginDev("ApiUser", "시험폰") }
        val seenL = NodeSeen()
        val streamL = CloudStream(cl, { null }, seenL).also { it.start() }
        waitFor(5000) { seenL.events.any { it.first == "hello" } }
        buyer.call("PUT", "servers/s1", Wire.entry(CloudEntry(id = "s1", name = "이용권 시험", address = "mc.example.org")))
        val startNoLicense = buyer.call("POST", "servers/s1/start")
        c.check("이용권 없으면 시작 402 no_license", startNoLicense.status == 402 && errOf(startNoLicense) == "no_license")
        val t0 = System.currentTimeMillis()
        val goodKey = ks[1].get("key").asString
        val firstKey = ks[0].get("key").asString
        // 키는 사람이 적는 모양(소문자·빈칸)으로도 받는다
        val redeemed = buyer.call("POST", "license/redeem", obj("key" to firstKey.lowercase().replace("-", " ")))
        val al = redeemed.json?.getAsJsonObject("allowance")
        val seenLicense = waitFor(3000) { seenL.events.any { it.first == "license" && it.second.get("active")?.asBoolean == true } }
        c.check(
            "키 넣기 → 30일·동시 2, license 이벤트",
            redeemed.status == 200 && al?.get("active")?.asBoolean == true && al.get("source")?.asString == "license" && al.get("sessions")?.asInt == 2 &&
                abs((al.get("until")?.asLong ?: 0) - (t0 + 30 * D)) < 60_000 && seenLicense,
        )
        streamL.stop()
        c.check("GET license: 요금제·계좌 안내·공지·입금 목록·대기", licenseOf(buyer).let { it.has("plans") && it.has("bank") && it.has("notice") && it.getAsJsonArray("deposits").size() == 0 && it.get("pending").isJsonNull })

        // 키 오류 (각각 다른 회원·다른 IP: 틀린 횟수가 섞이지 않게)
        val buyer4 = member("ApiUser4")
        val revokedKey = makeKeys(admin, "days" to 3, "count" to 1)[0].get("key").asString
        val revokeOk = admin.call("POST", "admin/keys/$revokedKey/revoke")
        val usedRevoke = admin.call("POST", "admin/keys/$firstKey/revoke")
        c.check(
            "취소한 키 409 key_revoked, 쓴 키 취소 409 key_used, 없는 키 취소 404",
            revokeOk.status == 200 && errOf(buyer4.call("POST", "license/redeem", obj("key" to revokedKey))) == "key_revoked" &&
                usedRevoke.status == 409 && errOf(usedRevoke) == "key_used" && admin.call("POST", "admin/keys/JAMSU-0000-0000-0000/revoke").status == 404,
        )
        val reuse = buyer4.call("POST", "license/redeem", obj("key" to firstKey))
        val junk = buyer4.call("POST", "license/redeem", obj("key" to "아무거나"))
        val none = buyer4.call("POST", "license/redeem", JsonObject())
        c.check(
            "쓴 키 409 key_used + 메시지, 엉터리 키·키 없음 400 key_invalid",
            reuse.status == 409 && errOf(reuse) == "key_used" && msgOf(reuse) == "이미 사용한 키입니다" &&
                junk.status == 400 && errOf(junk) == "key_invalid" && msgOf(junk) == "올바른 키가 아닙니다" && none.status == 400 && errOf(none) == "key_invalid",
        )

        // 틀린 키 횟수: 회원당 10번, IP 당 20번 (실패할 때만 센다)
        val shared = "10.9.9.9"
        val buyer2 = member("ApiUser2", shared)
        val buyer3 = member("ApiUser3", shared)
        buyer.ip = shared
        fun wrong(br: WebBrowser) = br.call("POST", "license/redeem", obj("key" to "JAMSU-0000-0000-0000"))
        val tenWrong = (1..10).all { wrong(buyer).status == 400 }
        val eleventh = buyer.call("POST", "license/redeem", obj("key" to goodKey))
        println("        → 11번째 ${eleventh.status} ${msgOf(eleventh)}")
        c.check("틀린 키 10번 → 11번째는 맞는 키여도 429", tenWrong && eleventh.status == 429 && msgOf(eleventh) == "키를 너무 많이 틀렸습니다. 10분 뒤 다시 시도해 주세요")
        val tenMore = (1..10).all { wrong(buyer2).status == 400 }
        c.check("IP 당 20번 → 셋째 회원도 429 (맞는 키여도)", tenMore && wrong(buyer3).status == 429 && buyer3.call("POST", "license/redeem", obj("key" to dayKey[0].get("key").asString)).status == 429)
        c.check("키 넣기가 429 일 때는 키를 쓰지 않음", admin.call("GET", "admin/keys").json?.getAsJsonArray("keys")?.map { it.asJsonObject }.orEmpty().first { it.get("key").asString == goodKey }.get("usedBy") == null)
        buyer.ip = "10.8.1.1"

        // 입금 요청
        val plan = sales.site.plan("m30")!!
        val dep1 = buyer.call("POST", "license/deposit", obj("plan" to "m30", "depositor" to "홍길동"))
        val d = dep1.json?.getAsJsonObject("deposit")
        val pendingList = admin.call("GET", "admin/deposits?status=pending").json?.getAsJsonArray("deposits")
        c.check(
            "입금 요청 → 대기 목록에 요금제 그대로",
            dep1.status == 200 && d?.get("id")?.asString == "D1" && d.get("days").asInt == 30 && d.get("sessions").asInt == 2 && d.get("amount").asInt == plan.price &&
                d.get("status").asString == "pending" && !d.has("decidedBy") && pendingList?.size() == 1 && pendingList[0].asJsonObject.get("memberName").asString == "ApiUser",
        )
        val again = buyer.call("POST", "license/deposit", obj("plan" to "m30", "depositor" to "홍길동"))
        val cancelled = buyer.call("DELETE", "license/deposit")
        c.check(
            "대기 중 다시 요청 → 409 deposit_pending, 취소 → 없음, 또 취소 → 404",
            again.status == 409 && errOf(again) == "deposit_pending" && msgOf(again) == "확인을 기다리는 입금 요청이 이미 있습니다" &&
                cancelled.status == 200 && licenseOf(buyer).get("pending").isJsonNull && buyer.call("DELETE", "license/deposit").status == 404,
        )
        val badDeposits = listOf(
            obj("plan" to "m30", "depositor" to ""), obj("plan" to "m30", "depositor" to " \u0007 "), obj("plan" to "m30", "depositor" to "가".repeat(21)),
            obj("plan" to "nope", "depositor" to "홍길동"), obj("depositor" to "홍길동"),
        )
        c.check("입금 요청 입력 검증 (입금자 1~20자·없는 요금제) → 400", badDeposits.all { buyer.call("POST", "license/deposit", it).status == 400 })
        val dep2 = buyer.call("POST", "license/deposit", obj("plan" to "m30", "depositor" to "홍\u0007길동")).json?.getAsJsonObject("deposit")
        c.check("입금자 이름의 제어 문자는 뺌, 번호는 D2", dep2?.get("id")?.asString == "D2" && dep2.get("depositor").asString == "홍길동")
        val untilBefore = untilOf(buyer) ?: 0L
        val confirm = admin.call("POST", "admin/deposits/D2/confirm")
        val untilAfter = untilOf(buyer) ?: 0L
        val ledgerU = admin.call("GET", "admin/members/$userId/ledger").json?.getAsJsonArray("entries")?.map { it.asJsonObject }.orEmpty()
        c.check(
            "입금 확인 → 기간 +30일, 기록 dep:D2, 답에 실제로 끝나는 때",
            confirm.status == 200 && untilAfter == untilBefore + 30 * D && ledgerU.any { it.get("ref").asString == "dep:D2" && it.get("kind").asString == "deposit" } &&
                confirm.json?.getAsJsonObject("deposit")?.get("status")?.asString == "confirmed" && confirm.json?.get("until")?.asLong == untilAfter,
        )
        val confirmAgain = admin.call("POST", "admin/deposits/D2/confirm")
        c.check("이미 처리한 입금 다시 확인 → 409, 기간 그대로, 없는 번호 404", confirmAgain.status == 409 && untilOf(buyer) == untilAfter && admin.call("POST", "admin/deposits/D99/confirm").status == 404)
        buyer.call("POST", "license/deposit", obj("plan" to "m30", "depositor" to "김거절"))
        val noReason = admin.call("POST", "admin/deposits/D3/reject", obj("reason" to " "))
        val rejected = admin.call("POST", "admin/deposits/D3/reject", obj("reason" to "입금 확인 안 됨"))
        val mine = licenseOf(buyer).getAsJsonArray("deposits").map { it.asJsonObject }
        c.check(
            "거절 → 사용자 목록에 거절과 사유 (처리한 운영자는 안 보임)",
            noReason.status == 400 && rejected.status == 200 && mine.any { it.get("status").asString == "rejected" && it.get("reason").asString == "입금 확인 안 됨" } &&
                mine.none { it.has("decidedBy") } && admin.call("POST", "admin/deposits/D3/reject", obj("reason" to "또")).status == 409,
        )
        c.check(
            "대기 목록 비었고 전체 목록에 3개 (D2 확인·D3 거절·D1 취소), 요약 대기 0",
            admin.call("GET", "admin/deposits").json?.getAsJsonArray("deposits")?.size() == 0 && admin.call("GET", "admin/deposits?status=all").json?.getAsJsonArray("deposits")?.size() == 3 &&
                admin.call("GET", "admin/summary").json?.get("pendingDeposits")?.asInt == 0,
        )

        // 운영자의 연장·지정·정지
        val u0 = untilOf(buyer) ?: 0L
        val extRef = "ext-test-0001"
        val noRef = admin.call("POST", "admin/members/$userId/extend", obj("days" to 7))
        val shortRef = admin.call("POST", "admin/members/$userId/extend", obj("days" to 7, "ref" to "short"))
        val badDays = admin.call("POST", "admin/members/$userId/extend", obj("days" to 0, "ref" to "ext-test-0002"))
        val extend = admin.call("POST", "admin/members/$userId/extend", obj("days" to 7, "ref" to extRef, "note" to "보상"))
        val u7 = untilOf(buyer) ?: 0L
        val extendAgain = admin.call("POST", "admin/members/$userId/extend", obj("days" to 7, "ref" to extRef))
        c.check(
            "연장 7일 → +7일, 같은 ref 다시 → duplicate, 그대로 (ref 없음·모양 틀림·일수 0 은 400)",
            noRef.status == 400 && shortRef.status == 400 && badDays.status == 400 && extend.status == 200 && u7 == u0 + 7 * D &&
                extendAgain.json?.get("duplicate")?.asBoolean == true && untilOf(buyer) == u7,
        )
        val setNull = admin.call("POST", "admin/members/$userId/set", obj("until" to null, "forever" to false, "sessions" to 2, "ref" to "set-test-0001"))
        c.check("기간 지정 null → 못 씀", setNull.status == 200 && !allowanceOf(buyer).get("active").asBoolean)
        val setForever = admin.call("POST", "admin/members/$userId/set", obj("forever" to true, "sessions" to 3, "ref" to "set-test-0002")).json?.getAsJsonObject("allowance")
        c.check("기간 지정 무기한 → forever true, until null, 동시 3", setForever?.get("forever")?.asBoolean == true && setForever.get("until")?.isJsonNull == true && setForever.get("sessions")?.asInt == 3)
        val foreverRow = admin.call("GET", "admin/members/$userId/ledger").json?.getAsJsonArray("entries")?.map { it.asJsonObject }.orEmpty().firstOrNull { it.get("ref").asString == "admin:set-test-0002" }
        c.check(
            "기록 JSON: 무기한은 untilAfter null + foreverAfter true (자바스크립트가 못 다루는 큰 수를 안 보냄), 그 전 값은 foreverBefore false",
            foreverRow != null && (foreverRow.get("untilAfter")?.isJsonNull ?: true) && foreverRow.get("foreverAfter").asBoolean && !foreverRow.get("foreverBefore").asBoolean &&
                !foreverRow.toString().contains("9223372036854775807"),
        )
        val target = System.currentTimeMillis() + 5 * D
        admin.call("POST", "admin/members/$userId/set", obj("until" to target, "sessions" to 2, "ref" to "set-test-0003"))
        c.check(
            "기간 지정 시각 → 그 시각까지, 범위 밖 sessions 11 은 400",
            untilOf(buyer) == target && admin.call("POST", "admin/members/$userId/set", obj("until" to target, "sessions" to 11, "ref" to "set-test-0004")).status == 400,
        )
        val setNoUntil = admin.call("POST", "admin/members/$userId/set", obj("sessions" to 2, "ref" to "set-test-0005"))
        val setNoSessions = admin.call("POST", "admin/members/$userId/set", obj("until" to target, "ref" to "set-test-0006"))
        c.check(
            "기간 지정에 until(forever 아닐 때)·sessions 가 없으면 400, 기간 그대로 (until null 은 '이용권 없음'으로 앞에서 확인)",
            setNoUntil.status == 400 && setNoSessions.status == 400 && untilOf(buyer) == target && allowanceOf(buyer).get("active").asBoolean,
        )
        val suspend = admin.call("POST", "admin/members/$userId/suspend", obj("reason" to "시험 정지", "ref" to "sus-test-0001"))
        val startSuspended = buyer.call("POST", "servers/s1/start")
        c.check(
            "정지 → 시작 402 (사유), 같은 ref 다시 → duplicate",
            suspend.status == 200 && startSuspended.status == 402 && msgOf(startSuspended).contains("시험 정지") &&
                admin.call("POST", "admin/members/$userId/suspend", obj("reason" to "시험 정지", "ref" to "sus-test-0001")).json?.get("duplicate")?.asBoolean == true,
        )
        admin.call("POST", "admin/members/$userId/unsuspend", obj("ref" to "uns-test-0001"))
        val afterUnsuspend = allowanceOf(buyer)
        c.check("정지 풀기 → 다시 씀", afterUnsuspend.get("active").asBoolean && afterUnsuspend.get("source").asString == "license")

        // 판매 설정
        fun putSite(days: Int = 30, id: String = "m30", price: Int = 9900, plans: Int = 1, bank: String = "국민 000-00-000"): WebBrowser.Res {
            val arr = JsonArray()
            for (i in 0 until plans) arr.add(obj("id" to if (i == 0) id else "p$i", "name" to "월 이용권 $i", "days" to days, "price" to price, "sessions" to 2))
            return admin.call("PUT", "admin/site", obj("plans" to arr, "bank" to bank, "notice" to "점검 안내", "business" to obj("name" to "잠수상점", "owner" to "대표")))
        }
        val saved = putSite()
        val pub = WebBrowser(salesBase).also { it.ip = "10.8.2.1" }.call("GET", "site").json
        val lic = licenseOf(buyer)
        c.check(
            "판매 설정 저장 → site 에 가격·사업자, 계좌는 license 에만",
            saved.status == 200 && pub?.getAsJsonArray("plans")?.get(0)?.asJsonObject?.get("price")?.asInt == 9900 &&
                pub.getAsJsonObject("business").get("name").asString == "잠수상점" && !pub.has("bank") && lic.get("bank").asString == "국민 000-00-000" &&
                admin.call("GET", "admin/site").json?.get("bank")?.asString == "국민 000-00-000",
        )
        val badSites = listOf(
            putSite(days = 0), putSite(days = 3651), putSite(price = -1), putSite(price = 10_000_001), putSite(id = "BAD"), putSite(id = "a".repeat(21)),
            putSite(plans = 11), putSite(bank = "가".repeat(501)),
            admin.call("PUT", "admin/site", obj("plans" to JsonArray())),
            admin.call("PUT", "admin/site", obj("plans" to JsonArray().also { a2 -> repeat(2) { a2.add(obj("id" to "same", "name" to "겹침", "days" to 30, "price" to 0, "sessions" to 2)) } })),
            admin.call("PUT", "admin/site", obj("plans" to JsonArray().also { a2 -> a2.add(obj("id" to "m30", "name" to "가".repeat(31), "days" to 30, "price" to 0, "sessions" to 2)) })),
            admin.call("PUT", "admin/site", obj("plans" to JsonArray().also { a2 -> a2.add(obj("id" to "m30", "name" to "x", "days" to 30, "price" to 0, "sessions" to 0)) })),
            admin.call("PUT", "admin/site", obj("plans" to JsonArray().also { a2 -> a2.add(obj("id" to "m30", "name" to "x", "days" to "서른", "price" to 0, "sessions" to 2)) })),
        )
        c.check("판매 설정 잘못된 값 → 400 (일수 0·가격·id·개수·길이·겹침), 저장 안 됨", badSites.all { it.status == 400 } && sales.site.get().plans.size == 1 && sales.site.get().plans[0].days == 30)
        val saveRefused = try {
            sales.site.save(SiteRec(listOf(PlanRec("m30", "x", 0, 0, 2))))
            false
        } catch (_: IllegalArgumentException) {
            true
        }
        c.check("Site.save 자체도 잘못된 값은 거절 (저장 안 됨)", saveRefused && sales.site.get().plans[0].days == 30)

        // 회원 찾기
        val found = admin.call("GET", "admin/members?q=ApiUser").json?.getAsJsonArray("members")?.map { it.asJsonObject }.orEmpty()
        val me0 = found.firstOrNull { it.get("name").asString == "ApiUser" }
        val byUuid = admin.call("GET", "admin/members?q=${offline("ApiUser2").replace("-", "").take(12)}").json?.getAsJsonArray("members")?.map { it.asJsonObject }.orEmpty()
        c.check(
            "회원 찾기 q=ApiUser (이름·계정·uuid 일부), 칸 모양",
            me0 != null && found.size >= 4 && me0.getAsJsonArray("accounts").size() == 1 && me0.has("until") && me0.get("active").asBoolean &&
                me0.get("suspended").asBoolean == false && me0.get("forever").asBoolean == false && me0.get("sessions").asInt == 2 && byUuid.any { it.get("name").asString == "ApiUser2" },
        )

        // 키 취소는 키 넣기와 같은 잠금 안에서 (한 키가 "취소하고 쓴" 키가 되지 않게)
        val raceKey = makeKeys(admin, "days" to 1)[0].get("key").asString
        var revoked = false
        val revoker = Thread { revoked = sales.license.revoke(raceKey, System.currentTimeMillis()) }
        var doneWhileLocked = true
        synchronized(sales.license) {
            revoker.start()
            Thread.sleep(400)
            doneWhileLocked = !revoker.isAlive
        }
        revoker.join(5000)
        c.check("키 취소는 License 잠금을 기다림 (잠금을 쥔 동안은 끝나지 않고, 놓으면 취소됨)", !doneWhileLocked && revoked && sales.keys.find(raceKey)?.revokedAt != null)

        // 탈퇴한 회원의 입금: 대기로 남기고 409 member_gone, 거절은 됨
        val goner = member("ApiGoner")
        goner.call("POST", "license/deposit", obj("plan" to "m30", "depositor" to "탈퇴자"))
        val gonerDep = sales.deposits.pendingOf(memberOf(goner.call("GET", "me").json) ?: "")?.id ?: "?"
        goner.call("DELETE", "account")
        val goneConfirm = admin.call("POST", "admin/deposits/$gonerDep/confirm")
        c.check(
            "탈퇴한 회원의 입금 확인 → 409 member_gone, 대기 그대로, 거절은 됨",
            goneConfirm.status == 409 && errOf(goneConfirm) == "member_gone" && msgOf(goneConfirm) == "탈퇴한 회원의 입금입니다. 거절로 처리하고 환불해 주세요" &&
                sales.deposits.find(gonerDep)?.status == "pending" && admin.call("POST", "admin/deposits/$gonerDep/reject", obj("reason" to "탈퇴")).status == 200,
        )
        // 기록에는 있는데 입금 파일에는 대기인 입금(입금 파일에 적기 전에 꺼짐)을 확인하면 기간을 다시 늘리지 않고 확인됨으로만 적는다
        val dupUser = member("ApiDup")
        val dupId = memberOf(dupUser.call("GET", "me").json) ?: ""
        val dupDep = dupUser.call("POST", "license/deposit", obj("plan" to "m30", "depositor" to "이중")).json?.getAsJsonObject("deposit")?.get("id")?.asString ?: "?"
        sales.license.credit(dupId, 30, false, 2, "deposit", "dep:$dupDep", "admin:test")
        val dupUntil = untilOf(dupUser)
        val dupConfirm = admin.call("POST", "admin/deposits/$dupDep/confirm")
        c.check(
            "기록에 이미 있는 입금 확인 → 확인됨으로 적고 기간·기록은 그대로 (한 번만)",
            dupConfirm.status == 200 && sales.deposits.find(dupDep)?.status == "confirmed" && untilOf(dupUser) == dupUntil && sales.ledger.entries().count { it.ref == "dep:$dupDep" } == 1,
        )

        // 입금 확인 뒤 꺼짐 (Review Focus 3): 기록 파일에 쓴 직후 꺼지면 다시 켰을 때 확인됨, 기간은 한 번만
        val depCrash = buyer.call("POST", "license/deposit", obj("plan" to "m30", "depositor" to "꺼짐")).json?.getAsJsonObject("deposit")?.get("id")?.asString ?: "?"
        val untilPre = sales.store.member(userId)?.licenseUntil ?: 0L
        sales.license.crashAfterLedgerForTest = true
        val crashed = admin.call("POST", "admin/deposits/$depCrash/confirm")
        val pendingAfterCrash = sales.deposits.find(depCrash)?.status
        sales.stop()
        apps.remove(sales)
        val app3 = CloudApp(Config(File(root, "sales/cloud.properties")))
        app3.start()
        apps += app3
        val rec = app3.deposits.find(depCrash)

        // ---- 입금 번호: 입금 파일이 사라지거나 읽을 수 없어도 기록 파일(dep:D<n>)에 있는 번호와 겹치지 않는다
        fun relaunch(name: String): CloudApp = CloudApp(Config(File(root, "$name/cloud.properties"))).also { it.start(); apps += it }
        fun login(base: String, name: String, ip: String): WebBrowser = WebBrowser(base).also { it.ip = ip; devLogin(it, name); agree(it) }
        fun depNumber(id: String): Long = id.removePrefix("D").toLong()
        val (appN0, baseN) = launch("depnum", premiumMode = "allowlist", extra = { "admins=$adminUuid\n" })
        var appN = appN0
        val nAdmin0 = login(baseN, "ApiAdmin", "10.7.0.1")
        val nBuyer0 = login(baseN, "NumBuyer", "10.7.0.2")
        val nId = memberOf(nBuyer0.call("GET", "me").json) ?: ""
        repeat(3) {
            nBuyer0.call("POST", "license/deposit", obj("plan" to "m30", "depositor" to "번호"))
            nAdmin0.call("POST", "admin/deposits/D${it + 1}/confirm")
        }
        c.check("입금 번호 시험 준비: 기록 파일에 dep:D1..D3", (1..3).all { appN.ledger.has("dep:D$it") })
        val numResults = ArrayList<Boolean>()
        for ((n, damage) in listOf("지움" to { f: File -> f.delete() }, "읽을 수 없는 내용" to { f: File -> f.writeText("{ 깨진 파일") })) {
            val dataDirN = appN.config.dataDir
            appN.stop()
            apps.remove(appN)
            damage(File(dataDirN, "deposits.json"))
            appN = relaunch("depnum")
            val maxLedger = appN.ledger.entries().filter { it.ref.startsWith("dep:D") }.maxOf { depNumber(it.ref.removePrefix("dep:")) }
            val nAdmin = login(baseN, "ApiAdmin", "10.7.0.1")
            val nBuyer = login(baseN, "NumBuyer", "10.7.0.2")
            val untilPre = appN.store.member(nId)?.licenseUntil ?: 0L
            val id = nBuyer.call("POST", "license/deposit", obj("plan" to "m30", "depositor" to "번호")).json?.getAsJsonObject("deposit")?.get("id")?.asString ?: "D0"
            val conf = nAdmin.call("POST", "admin/deposits/$id/confirm")
            val untilPost = appN.store.member(nId)?.licenseUntil ?: 0L
            println("        → 입금 파일 $n: 새 번호 $id (기록의 가장 큰 번호 D$maxLedger), 확인 ${conf.status}, 기간 +${(untilPost - untilPre) / D}일")
            numResults += depNumber(id) > maxLedger && conf.status == 200 && untilPost == untilPre + 30 * D
        }
        c.check("입금 파일을 지운 뒤: 새 번호가 기록의 번호보다 크고, 확인하면 30일이 더해짐", numResults[0])
        c.check("입금 파일이 읽을 수 없는 내용인 뒤: 새 번호가 기록의 번호보다 크고, 확인하면 30일이 더해짐", numResults[1])

        // 다른 회원의 입금과 번호가 겹치는 입금은 확인하지 않는다 (기록에 있다고 이미 처리한 것으로 보면 낸 사람의 기간이 안 늘어난다)
        val (appC0, baseC) = launch("depconf", premiumMode = "allowlist", extra = { "admins=$adminUuid\n" })
        var appC = appC0
        val cAdmin = login(baseC, "ApiAdmin", "10.7.1.1")
        val cX = login(baseC, "ConfX", "10.7.1.2")
        val cY = login(baseC, "ConfY", "10.7.1.3")
        val xId = memberOf(cX.call("GET", "me").json) ?: ""
        val yId = memberOf(cY.call("GET", "me").json) ?: ""
        appC.license.credit(yId, 30, false, 2, "deposit", "dep:D1", "admin:test")
        val xDep = cX.call("POST", "license/deposit", obj("plan" to "m30", "depositor" to "겹침")).json?.getAsJsonObject("deposit")?.get("id")?.asString
        val conflict = cAdmin.call("POST", "admin/deposits/D1/confirm")
        c.check(
            "다른 회원의 dep: 기록과 번호가 겹치는 입금 → 409 deposit_conflict, 기간 안 늘고 대기 그대로",
            xDep == "D1" && conflict.status == 409 && errOf(conflict) == "deposit_conflict" &&
                msgOf(conflict) == "이 입금 번호는 기록 파일에 다른 입금으로 이미 있습니다. 운영자 로그를 확인해 주세요" &&
                appC.store.member(xId)?.licenseUntil == null && appC.deposits.find("D1")?.status == "pending",
        )
        appC.stop()
        apps.remove(appC)
        appC = relaunch("depconf")
        val yDep = login(baseC, "ConfY", "10.7.1.3").call("POST", "license/deposit", obj("plan" to "m30", "depositor" to "다음")).json?.getAsJsonObject("deposit")?.get("id")?.asString ?: "D0"
        c.check(
            "다시 켜도 겹치는 입금을 확인으로 맞추지 않음 (대기·기간 그대로), 다음 번호는 더 큼",
            appC.deposits.find("D1")?.status == "pending" && appC.store.member(xId)?.licenseUntil == null && depNumber(yDep) > 1,
        )

        // 입금 요청은 회원당 1시간에 10번까지 (요청→취소를 되풀이해 입금 파일을 키우지 못하게)
        val rate = login(baseN, "RateBuyer", "10.7.2.1")
        val firstTen = (1..10).all { rate.call("POST", "license/deposit", obj("plan" to "m30", "depositor" to "횟수")).status == 200 && rate.call("DELETE", "license/deposit").status == 200 }
        val eleventhDeposit = rate.call("POST", "license/deposit", obj("plan" to "m30", "depositor" to "횟수"))
        c.check("입금 요청 10번(사이에 취소) 뒤 11번째는 429", firstTen && eleventhDeposit.status == 429 && errOf(eleventhDeposit) == "rate_limited")
        val untilNow = app3.store.member(userId)?.licenseUntil
        println("        → 꺼짐 응답 ${crashed.status}, 꺼지기 전 상태 $pendingAfterCrash, 다시 켠 뒤 ${rec?.status} / 기간 +${((untilNow ?: 0) - untilPre) / D}일")
        c.check(
            "입금 확인 뒤 꺼짐 → 다시 켜면 확인됨, 기간 한 번만",
            crashed.status == 500 && pendingAfterCrash == "pending" && rec?.status == "confirmed" && untilNow == untilPre + 30 * D &&
                app3.ledger.entries().count { it.ref == "dep:$depCrash" } == 1 && app3.ledger.has("dep:$depCrash"),
        )

        // ================= 최종 검토 고침 (입금 거절·취소, 디스크 오류 500, 키 다시 넣기, 데이터 폴더 잠금) =================
        // 서버 기록에 남기는 경로 모양: 경로 이름만 남기고 값(키·서버 번호·입금 번호·UUID)은 {…} 로, 정적 파일은 묶어서
        val routeCases = listOf(
            "/api/admin/keys/JAMSU-ABCD-EFGH-JKMN/revoke" to "/api/admin/keys/{…}/revoke",
            "/api/servers/srv-1/menu/click" to "/api/servers/{…}/menu/click",
            "/api/servers/srv-1/inventory/drop" to "/api/servers/{…}/inventory/drop",
            "/api/servers/srv-1/door" to "/api/servers/{…}/door",
            "/api/servers/srv-1/map" to "/api/servers/{…}/map",
            "/api/servers/srv-1/move" to "/api/servers/{…}/move",
            "/api/servers/srv-1/waypoints" to "/api/servers/{…}/waypoints",
            "/api/servers/srv-1/waypoints/remove" to "/api/servers/{…}/waypoints/remove",
            "/api/admin/deposits/D12/reject" to "/api/admin/deposits/{…}/reject",
            "/api/accounts/2e29bd9a-905d-35db-b7b8-31712a2aa81e" to "/api/accounts/{…}",
            "/api/login/callback" to "/api/login/callback",
            "/app.js" to "(정적 파일)",
        )
        val routeWrong = routeCases.filter { (path, want) -> routeForLog(path) != want }.map { (path, _) -> "$path → ${routeForLog(path)}" }
        if (routeWrong.isNotEmpty()) println("        → 경로 모양이 다름: $routeWrong")
        c.check("서버 기록의 경로 모양: 키·번호는 {…}, 경로 이름은 그대로, 정적 파일은 묶음", routeWrong.isEmpty())

        // 요청 횟수 제한: 창마다 적힌 길이대로 (정리가 창이 끝나기 전에 지우지 않는다). 표는 Http.kt·HttpLicense.kt·HttpLogin.kt 의 값 그대로
        var fakeNow = 1_000_000_000_000L
        val lim = RateLimiter { fakeNow }
        // (키 앞부분, 최대, 창(초), 틀렸을 때만 세는 제한(isBlocked/countFailure)인지)
        val limits = listOf(
            listOf("ip:", 600, 60, false), listOf("login:", 8, 600, false), listOf("poll:", 120, 60, false), listOf("move:", 1200, 60, false), listOf("ipmove:", 3000, 60, false),
            listOf("suggest:", 120, 60, false), listOf("door:", 60, 60, false), listOf("inv:", 300, 60, false), listOf("map:", 300, 60, false), listOf("chatday:", 20, 60, false), listOf("wp:", 120, 60, false), listOf("deposit:", 10, 3600, false), listOf("loginStart:", 20, 600, false), listOf("loginCallback:", 30, 600, false),
            listOf("redeemfail:m:", 10, 600, true), listOf("redeemfail:ip:", 20, 600, true),
        )
        val limitWrong = ArrayList<String>()
        for (row in limits) {
            val key = "${row[0]}x"
            val max = row[1] as Int
            val win = row[2] as Int
            val t0 = fakeNow
            val ok = if (row[3] as Boolean) {
                repeat(max - 1) { lim.allow(key, max, win) }
                val notYet = !lim.blocked(key, max, win)
                lim.allow(key, max, win)
                val blockedNow = lim.blocked(key, max, win)
                fakeNow = t0 + (win - 1) * 1000L
                lim.allow("sweep:${row[0]}", 1, 1) // 정리를 부른다
                val stillBlocked = lim.blocked(key, max, win)
                fakeNow = t0 + (win + 1) * 1000L
                lim.allow("sweep2:${row[0]}", 1, 1)
                val freed = !lim.blocked(key, max, win)
                notYet && blockedNow && stillBlocked && freed
            } else {
                val firstMax = (1..max).all { lim.allow(key, max, win) }
                val over = !lim.allow(key, max, win)
                fakeNow = t0 + (win - 1) * 1000L
                val stillOver = !lim.allow(key, max, win) // 이 호출이 정리도 부른다 (1분이 지났으면)
                fakeNow = t0 + (win + 1) * 1000L
                val freed = lim.allow(key, max, win)
                firstMax && over && stillOver && freed
            }
            if (!ok) limitWrong += "${row[0]} $max/${win}s"
            fakeNow += 2 * 3600_000L
        }
        if (limitWrong.isNotEmpty()) println("        → 창 길이대로 동작하지 않는 제한: $limitWrong")
        c.check("요청 횟수 제한 표 전체: 최대만큼 받고 넘으면 거절, 창이 끝나기 1초 전에도 거절(정리 뒤), 끝나면 다시 받음", limitWrong.isEmpty())
        val lim2 = RateLimiter { fakeNow }
        repeat(10) { lim2.allow("deposit:m", 10, 3600) }
        fakeNow += 16 * 60_000L
        lim2.allow("ip:other", 600, 60) // 15분 넘은 항목을 지우던 정리
        val hourHolds = !lim2.allow("deposit:m", 10, 3600)
        c.check("1시간 창(입금 요청 10번)은 15분마다 하던 정리 뒤에도 남음 (16분 뒤 11번째도 거절)", hourHolds)

        val (fx, fxBase) = launch("fix", premiumMode = "allowlist", extra = { "admins=$adminUuid\n" })
        val fData = fx.config.dataDir
        val fAdmin = login(fxBase, "ApiAdmin", "10.6.0.1")
        val fUser = login(fxBase, "FixUser", "10.6.0.2")
        /** 응답을 받지 못하고 연결이 끊기면 null */
        fun tryCall(block: () -> WebBrowser.Res): WebBrowser.Res? = try {
            block()
        } catch (_: java.io.IOException) {
            null
        }
        fun shown(r: WebBrowser.Res?) = if (r == null) "응답 없이 연결 끊김" else "${r.status} ${errOf(r)} ${msgOf(r)}"

        // 확인하다 기록 파일에 쓴 뒤 오류가 난 입금(기간은 이미 반영됨)은 거절·취소하지 않는다 — 켤 때처럼 확인됨으로 맞추고 409
        fun crashConfirm(): String {
            val id = fUser.call("POST", "license/deposit", obj("plan" to "m30", "depositor" to "오류")).json?.getAsJsonObject("deposit")?.get("id")?.asString ?: "?"
            fx.license.crashAfterLedgerForTest = true
            val r = tryCall { fAdmin.call("POST", "admin/deposits/$id/confirm") }
            fx.license.crashAfterLedgerForTest = false
            println("        → $id 확인하다 기록 뒤 오류: ${shown(r)}")
            return id
        }
        val depR = crashConfirm()
        val rejCredited = fAdmin.call("POST", "admin/deposits/$depR/reject", obj("reason" to "입금 확인 안 됨"))
        println("        → $depR 거절: ${shown(rejCredited)} / 상태 ${fx.deposits.find(depR)?.status}")
        c.check(
            "확인하다 기록 뒤 오류가 난 입금을 거절 → 409 already_credited, 확인됨으로 맞춤 (기록 한 줄)",
            rejCredited.status == 409 && errOf(rejCredited) == "already_credited" && fx.deposits.find(depR)?.status == "confirmed" &&
                fx.ledger.entries().count { it.ref == "dep:$depR" } == 1,
        )
        val depC = crashConfirm()
        val cancelCredited = fUser.call("DELETE", "license/deposit")
        println("        → $depC 회원이 취소: ${shown(cancelCredited)} / 상태 ${fx.deposits.find(depC)?.status}")
        c.check(
            "확인하다 기록 뒤 오류가 난 입금을 회원이 취소 → 409 already_credited, 확인됨으로 맞춤",
            cancelCredited.status == 409 && errOf(cancelCredited) == "already_credited" && fx.deposits.find(depC)?.status == "confirmed",
        )
        // 다른 회원의 기록과 번호가 겹치는 입금(depconf 의 D1)은 거절·취소도 하지 않는다 (대기 그대로)
        val conflictReject = login(baseC, "ApiAdmin", "10.7.1.1").call("POST", "admin/deposits/D1/reject", obj("reason" to "겹침"))
        val conflictCancel = login(baseC, "ConfX", "10.7.1.2").call("DELETE", "license/deposit")
        println("        → 겹치는 D1 거절: ${shown(conflictReject)} / 취소: ${shown(conflictCancel)} / 상태 ${appC.deposits.find("D1")?.status}")
        c.check(
            "다른 회원의 기록과 번호가 겹치는 입금 → 거절·취소 모두 409 deposit_conflict, 대기 그대로",
            conflictReject.status == 409 && errOf(conflictReject) == "deposit_conflict" && conflictCancel.status == 409 && errOf(conflictCancel) == "deposit_conflict" &&
                appC.deposits.find("D1")?.status == "pending",
        )

        // 응답 전에 난 디스크 오류는 500 + 오류 JSON (예전에는 아무 기록 없이 연결만 끊겼다). 임시 파일 자리에 폴더를 두어 저장이 실패하게 한다
        val depTmp = File(fData, "deposits.json.tmp").also { it.mkdirs() }
        val diskDeposit = tryCall { fUser.call("POST", "license/deposit", obj("plan" to "m30", "depositor" to "디스크")) }
        depTmp.delete()
        println("        → 입금 파일 저장 실패: ${shown(diskDeposit)}")
        c.check("입금 파일 저장 실패 → 500 server_error (연결을 그냥 끊지 않음)", diskDeposit?.status == 500 && diskDeposit.json?.get("error")?.asString == "server_error")
        // 키가 든 주소(admin/keys/<키>/revoke)에서 난 오류: 서버 기록에는 경로 모양만 남는다 (이 실행의 출력에 키가 없어야 한다 — 키는 아래 파일에만)
        val secretKey = fAdmin.call("POST", "admin/keys", obj("days" to 3, "count" to 1)).json?.getAsJsonArray("keys")?.get(0)?.asJsonObject?.get("key")?.asString ?: "?"
        File(root, "fix-secret-key.txt").writeText(secretKey)
        val keysTmp = File(fData, "keys.json.tmp").also { it.mkdirs() }
        val diskRevoke = tryCall { fAdmin.call("POST", "admin/keys/$secretKey/revoke") }
        keysTmp.delete()
        println("        → 키 파일 저장 실패 (키 취소): ${shown(diskRevoke)}")
        c.check("키 파일 저장 실패 (키 취소) → 500 server_error", diskRevoke?.status == 500 && diskRevoke.json?.get("error")?.asString == "server_error")

        // 키를 넣다 기록 뒤 오류(회원 파일 저장 실패)가 났으면, 같은 회원이 다시 넣을 때 성공으로 답하고 틀린 키로 세지 않는다
        val rUser = login(fxBase, "FixRedeem", "10.6.1.1")
        val rId = memberOf(rUser.call("GET", "me").json) ?: ""
        val rKey = fAdmin.call("POST", "admin/keys", obj("days" to 30, "count" to 1)).json?.getAsJsonArray("keys")?.get(0)?.asJsonObject?.get("key")?.asString ?: "?"
        val nineWrong = (1..9).all { rUser.call("POST", "license/redeem", obj("key" to "JAMSU-0000-0000-0000")).status == 400 }
        val memberTmp = File(fData, "members/$rId.json.tmp").also { it.mkdirs() }
        val rT0 = System.currentTimeMillis()
        val rBroken = tryCall { rUser.call("POST", "license/redeem", obj("key" to rKey)) }
        memberTmp.delete()
        val rRetry = rUser.call("POST", "license/redeem", obj("key" to rKey))
        val rAllow = rRetry.json?.getAsJsonObject("allowance")
        val rNextWrong = rUser.call("POST", "license/redeem", obj("key" to "JAMSU-0000-0000-0000"))
        println("        → 틀린 키 9번=$nineWrong, 회원 파일 저장 실패: ${shown(rBroken)}, 다시 넣기: ${shown(rRetry)}, 그다음 틀린 키: ${shown(rNextWrong)}")
        c.check(
            "키 넣기가 기록 뒤 오류 → 같은 회원이 다시 넣으면 200 (기간 30일 한 번, 기록 한 줄), 틀린 키로 세지 않음 (다음 틀린 키는 400)",
            nineWrong && rBroken?.status == 500 && rRetry.status == 200 && rAllow?.get("active")?.asBoolean == true &&
                abs((rAllow.get("until")?.asLong ?: 0) - (rT0 + 30 * D)) < 60_000 && fx.ledger.entries().count { it.ref == "key:$rKey" } == 1 &&
                rNextWrong.status == 400 && errOf(rNextWrong) == "key_invalid",
        )

        // 같은 데이터 폴더로 두 번째 서버를 켜면 데이터를 읽거나 고치기 전에 멈춘다 (data/.lock)
        val lockMsg = "다른 jamsu-cloud 가 이 데이터 폴더를 쓰고 있습니다 (${fData.absolutePath}). 그쪽을 먼저 끈 뒤 다시 켜 주세요"
        var secondMsg: String? = null
        val second = try {
            CloudApp(Config(File(root, "fix/cloud.properties")))
        } catch (e: Exception) {
            secondMsg = e.message
            null
        }
        second?.stop()
        println("        → 같은 JVM 에서 또 만들기: ${if (second == null) "거절 — $secondMsg" else "만들어짐"}")
        c.check("같은 데이터 폴더로 CloudApp 을 또 만들면 거절 (잠금 메시지)", second == null && secondMsg == lockMsg)
        // 같은 JVM 의 두 번째 시도는 잠금 파일을 열지도 않아야 한다: 리눅스에서는 그 파일의 채널을 하나라도 닫으면 이 JVM 이 건
        // 잠금이 모두 풀려 켜져 있는 fx 의 잠금이 사라진다 (윈도우에서는 안 보이므로 연 채널 수로 본다). 같은 폴더를 다르게 적어도(../fix/data) 같다
        val aliasProps = File(root, "fix-alias/cloud.properties").also {
            it.parentFile.mkdirs()
            it.writeText(File(root, "fix/cloud.properties").readText() + "dataDir=../fix/data\n")
        }
        val opened0 = CloudApp.lockChannelsOpenedForTest.get()
        val refused = listOf(File(root, "fix/cloud.properties"), aliasProps).map { props ->
            val cfg = Config(props)
            val msg = try {
                CloudApp(cfg).stop()
                null
            } catch (e: Exception) {
                e.message
            }
            msg == "다른 jamsu-cloud 가 이 데이터 폴더를 쓰고 있습니다 (${cfg.dataDir.absolutePath}). 그쪽을 먼저 끈 뒤 다시 켜 주세요"
        }
        val openedSame = CloudApp.lockChannelsOpenedForTest.get() - opened0
        println("        → 같은 JVM 의 두 번째 시도 (같은 표기, ../fix/data): 잠금 메시지로 거절 $refused, 잠금 파일을 연 채널 ${openedSame}개")
        c.check(
            "같은 JVM 에서 같은 데이터 폴더(다른 표기 포함)로 또 만들면 잠금 파일을 열지 않고 거절 (잠금 메시지, 연 채널 0개)",
            refused.all { it } && openedSame == 0,
        )
        val secondLog = File(root, "fix-second-process.log")
        val proc = ProcessBuilder(
            File(System.getProperty("java.home"), "bin/java").path, "-cp", System.getProperty("java.class.path"),
            "kr.jamsuham.cloud.MainKt", File(root, "fix/cloud.properties").absolutePath,
        ).redirectErrorStream(true).redirectOutput(secondLog).start()
        val finished = proc.waitFor(60, java.util.concurrent.TimeUnit.SECONDS)
        if (!finished) proc.destroyForcibly().waitFor(10, java.util.concurrent.TimeUnit.SECONDS)
        val outBytes = secondLog.readBytes()
        // 자식 프로그램의 출력은 UTF-8 (콘솔이 아니면). 혹시 콘솔 글자 형식(윈도우 CP949)으로 찍혔으면 그것으로 읽는다
        val outText = String(outBytes, Charsets.UTF_8).let { if (it.contains("클라우드 서버")) it else String(outBytes, java.nio.charset.Charset.forName("MS949")) }
        println("        → 다른 프로그램으로 켜기: 끝남=$finished, 종료 코드 ${if (finished) proc.exitValue() else "-"}, 마지막 줄: ${outText.lines().lastOrNull { it.isNotBlank() }}")
        c.check(
            "같은 데이터 폴더로 서버 프로그램을 또 켜면 잠금 메시지를 남기고 1 로 끝남 (포트 오류보다 먼저)",
            finished && proc.exitValue() == 1 && outText.contains(lockMsg) && !outText.contains("포트"),
        )

        // ---- 화면 설정 (3.6.0): 회원별로 서버에 저장 — 바꾼 키만 합치고, 같은 회원의 다른 기기에 settings 소식
        val (appS, baseS) = launch("settings")
        fun settingsOf(o: JsonObject?): JsonObject? = o?.getAsJsonObject("member")?.getAsJsonObject("settings")
        fun js(s: String): JsonObject = JsonParser.parseString(s).asJsonObject
        val sp = CloudClient(baseS).also { it.loginDev("SetUser", "폰"); acceptTerms(it) }
        val sp2 = CloudClient(baseS).also { it.loginDev("SetUser", "컴퓨터") }  // 같은 회원의 두 번째 기기 (약관은 회원 단위)
        val so = CloudClient(baseS).also { it.loginDev("SetOther", "O"); acceptTerms(it) }
        val seenS = NodeSeen()
        val streamS = CloudStream(sp2, { null }, seenS).also { it.start() }
        waitFor(5000) { seenS.events.any { it.first == "hello" } }
        val helloSettings = seenS.events.firstOrNull { it.first == "hello" }?.second?.let { settingsOf(it) }
        c.check("설정: 처음엔 빈 객체 (me·hello)", settingsOf(sp.me()) == JsonObject() && helloSettings == JsonObject())
        fun post(cl: CloudClient, body: String): JsonObject? = try {
            cl.request("POST", "settings", js(body))
        } catch (e: CloudException) {
            println("        → ${e.status} ${e.code} ${e.message}")
            null
        }
        val r1 = post(sp, """{"theme":"pixel"}""")
        val r2 = post(sp, """{"chatSize":20,"timestamps":false}""")
        val want2 = js("""{"theme":"pixel","chatSize":20,"timestamps":false}""")
        println("        → ${r1?.get("settings")} · ${r2?.get("settings")}")
        c.check("설정: 바꾼 키만 덮어 합침", r1?.getAsJsonObject("settings") == js("""{"theme":"pixel"}""") && r2?.getAsJsonObject("settings") == want2 && settingsOf(sp.me()) == want2)
        c.check("설정: 같은 회원의 다른 기기에 settings 소식",
            waitFor(3000) { seenS.events.any { it.first == "settings" && it.second.getAsJsonObject("settings")?.get("chatSize")?.asInt == 20 } })
        // 패치노트 (3.8.0): 마지막으로 본 버전도 회원마다 → 한 기기에서 본 팝업이 다른 기기에서 또 뜨지 않게
        post(sp, """{"seenNotes":"3.8.0"}""")
        c.check("설정: 본 패치노트 버전을 저장하고 다른 기기에도 알림", settingsOf(sp2.me())?.get("seenNotes")?.asString == "3.8.0" &&
            waitFor(3000) { seenS.events.any { it.first == "settings" && it.second.getAsJsonObject("settings")?.get("seenNotes")?.asString == "3.8.0" } })
        // 화면 움직임 끄기 (3.9.0)
        post(sp, """{"motion":false}""")
        c.check("설정: 화면 움직임", settingsOf(sp.me())?.get("motion")?.asBoolean == false && fail { sp.request("POST", "settings", js("""{"motion":"no"}""")) }?.status == 400)
        // 두 기기가 동시에 서로 다른 키를 바꿈 → 둘 다 남는다 (회원 잠금 안에서 합침)
        val both = listOf(sp to """{"lang":"en"}""", sp2 to """{"night":"dark"}""").map { (cl, body) -> Thread { fail { cl.request("POST", "settings", js(body)) } } }
        both.forEach { it.start() }
        both.forEach { it.join(10_000) }
        val afterBoth = settingsOf(sp.me())
        println("        → 동시에 바꾼 뒤 $afterBoth")
        c.check("설정: 동시에 바꾼 서로 다른 키가 모두 남음", afterBoth?.get("lang")?.asString == "en" && afterBoth.get("night")?.asString == "dark" && afterBoth.get("theme")?.asString == "pixel")
        val bads = listOf("""{"color":"red"}""", """{"theme":"neon"}""", """{"chatSize":9}""", """{"chatSize":25}""", """{"chatSize":14.5}""",
            """{"chatSize":"14"}""", """{"timestamps":"yes"}""", """{"theme":"clean","x":1}""",
            """{"seenNotes":380}""", """{"seenNotes":"3.8"}""", """{"seenNotes":"3.8.0 "}""", """{"seenNotes":"1234567.0.0"}""")
        val badErrs = bads.map { b -> fail { sp.request("POST", "settings", js(b)) } }
        println("        → 틀린 값: ${badErrs.map { "${it?.status} ${it?.code} ${it?.message}" }}")
        c.check("설정: 틀리면 400, 저장 안 됨", badErrs.all { it?.status == 400 && it.code == "bad_request" } && badErrs[0]?.message?.contains("color") == true &&
            settingsOf(sp.me())?.get("theme")?.asString == "pixel")
        c.check("설정: 다른 회원에게는 안 보임", settingsOf(so.me()) == JsonObject())
        val notAgreed = CloudClient(baseS).also { it.loginDev("SetNew", "N") }
        // 로그인 없는 쪽은 브라우저로 (HttpURLConnection 은 본문을 보낸 POST 의 401 답 본문을 읽지 못한다)
        val anon = WebBrowser(baseS).call("POST", "settings", js("""{"theme":"clean"}"""))
        val notAgreedErr = fail { notAgreed.request("POST", "settings", js("""{"theme":"clean"}""")) }
        println("        → 로그인 없음 ${anon.status} ${errorOf(anon)} · 약관 전 ${notAgreedErr?.status} ${notAgreedErr?.code}")
        c.check("설정: 로그인 없으면 401, 약관 전이면 403", anon.status == 401 && errorOf(anon) == "login_required" &&
            notAgreedErr?.status == 403 && notAgreedErr.code == "terms_required")
        val beforeRestart = settingsOf(sp.me())
        streamS.stop()
        appS.stop()
        apps.remove(appS)
        relaunch("settings")
        c.check("설정: 다시 켜도 그대로", beforeRestart?.get("lang")?.asString == "en" && settingsOf(sp.me()) == beforeRestart)
        c.check("설정: 디스크의 틀린 값은 읽을 때 뺌",
            WebSettings.clean(js("""{"theme":"neon","chatSize":99,"x":1,"lang":"en","timestamps":true}""")) == js("""{"lang":"en","timestamps":true}"""))

        // ---- 주인·관리자 (3.9.0): 주인 = admins= 에 적힌 계정이 연결된 회원, 관리자 = 주인이 화면에서 추가한 회원
        run {
            val (st, stBase) = launch("staff", premiumMode = "allowlist", extra = { "admins=$adminUuid\n" })
            var stIp = 0
            var stRef = 0
            fun ref() = "staff-ref-${++stRef}"
            fun person(name: String): WebBrowser = WebBrowser(stBase).also { it.ip = "10.7.0.${++stIp}"; devLogin(it, name); agree(it) }
            fun idOf(br: WebBrowser) = memberOf(br.call("GET", "me").json) ?: ""
            /** (admin, owner) — me 의 값 */
            fun rights(br: WebBrowser) = br.call("GET", "me").json?.getAsJsonObject("member").let { (it?.get("admin")?.asBoolean == true) to (it?.get("owner")?.asBoolean == true) }
            /** "200" 또는 "403 forbidden" */
            fun code(r: WebBrowser.Res) = if (r.status == 200) "200" else "${r.status} ${errorOf(r)}"
            fun add(br: WebBrowser, id: String) = br.call("POST", "admin/staff", obj("member" to id))
            val owner = person("ApiAdmin")
            val staff = person("ApiStaff")
            val paused = person("ApiPaused") // 정지된 관리자
            val plain = person("ApiPlain")
            val target = person("ApiTarget") // 손댈 보통 회원
            val (ownerId, staffId, pausedId) = listOf(owner, staff, paused).map { idOf(it) }
            val targetId = idOf(target)
            val seenStaff = NodeSeen()
            val staffPhone = CloudClient(stBase).also { it.loginDev("ApiStaff", "시험폰") }
            val streamStaff = CloudStream(staffPhone, { null }, seenStaff).also { it.start() }
            waitFor(5000) { seenStaff.events.any { it.first == "hello" } }
            /** 지금까지 온 role 소식을 (admin, owner) 로 */
            fun roleEvents() = seenStaff.events.filter { it.first == "role" }.map { (it.second.get("admin")?.asBoolean == true) to (it.second.get("owner")?.asBoolean == true) }
            val before0 = rights(staff)
            val added = add(owner, staffId)
            add(owner, pausedId)
            c.check("관리자: 추가하면 me 의 admin 만 true, 주인은 둘 다 true", code(added) == "200" && before0 == (false to false) && rights(staff) == (true to false) && rights(owner) == (true to true))
            val sawAdd = waitFor(3000) { roleEvents().lastOrNull() == (true to false) }
            val helloRights = NodeSeen().let { s2 ->
                val st2 = CloudStream(staffPhone, { null }, s2).also { it.start() }
                waitFor(5000) { s2.events.any { it.first == "hello" } }
                st2.stop()
                s2.events.firstOrNull { it.first == "hello" }?.second?.getAsJsonObject("member")
            }
            c.check("관리자: 열려 있는 화면에 role 소식, 새로 붙은 화면은 첫 소식에", sawAdd && helloRights?.get("admin")?.asBoolean == true && helloRights.get("owner")?.asBoolean == false)
            owner.call("POST", "admin/members/$pausedId/suspend", obj("reason" to "시험", "ref" to ref()))

            // 할 수 있는 일 표: (이름, 방법, 경로, 본문) → 주인·관리자·보통 회원·정지된 관리자가 받는 답
            val no = "403 forbidden"
            class Row(val name: String, val method: String, val path: () -> String, val body: () -> JsonObject?, val owner: String, val staff: String)
            fun row(name: String, method: String, path: String, owner: String = "200", staff: String = "200", body: () -> JsonObject? = { if (method == "GET") null else JsonObject() }) =
                Row(name, method, { path }, body, owner, staff)
            val goodSite = { obj("plans" to JsonArray().also { a2 -> a2.add(obj("id" to "m30", "name" to "월 이용권", "days" to 30, "price" to 9900, "sessions" to 2)) }, "bank" to "국민", "notice" to "", "business" to JsonObject()) }
            /** 새 입금 요청을 하나 만들어 그 번호를 (있던 것은 거둔다) */
            fun deposit(br: WebBrowser): String { br.call("DELETE", "license/deposit"); return br.call("POST", "license/deposit", obj("plan" to "m30", "depositor" to "시험")).json?.getAsJsonObject("deposit")?.get("id")?.asString ?: "?" }
            /** [who] 의 이용권에 손대는 일 여섯 가지 */
            fun touching(label: String, who: WebBrowser, id: String, staff: String) = listOf(
                row("$label 늘리기", "POST", "admin/members/$id/extend", staff = staff) { obj("days" to 1, "ref" to ref()) },
                row("$label 정하기", "POST", "admin/members/$id/set", staff = staff) { obj("forever" to true, "sessions" to 2, "ref" to ref()) },
                row("$label 정지", "POST", "admin/members/$id/suspend", staff = staff) { obj("reason" to "", "ref" to ref()) },
                row("$label 풀기", "POST", "admin/members/$id/unsuspend", staff = staff) { obj("ref" to ref()) },
                Row("$label 입금 확인", "POST", { "admin/deposits/${deposit(who)}/confirm" }, { JsonObject() }, "200", staff),
                Row("$label 입금 거절", "POST", { "admin/deposits/${deposit(who)}/reject" }, { obj("reason" to "시험") }, "200", staff),
            )
            val ownerOnly = "403 owner_only"
            val kept = "403 staff_target"
            val table = listOf(
                row("요약", "GET", "admin/summary"), row("키 목록", "GET", "admin/keys"), row("회원 목록", "GET", "admin/members"), row("입금 목록", "GET", "admin/deposits"),
                row("기록", "GET", "admin/members/$targetId/ledger"), row("판매 설정 보기", "GET", "admin/site"),
                row("키 만들기", "POST", "admin/keys") { obj("days" to 1) },
                Row("키 취소", "POST", { "admin/keys/${st.keys.create(1, null, 1, false, 1, null, "system", 0)[0].key}/revoke" }, { JsonObject() }, "200", "200"),
                row("판매 설정 바꾸기", "PUT", "admin/site", staff = ownerOnly) { goodSite() },
                row("관리자 목록", "GET", "admin/staff", staff = ownerOnly),
                row("관리자 추가", "POST", "admin/staff", owner = "409 already_staff", staff = ownerOnly) { obj("member" to staffId) },
                row("관리자 빼기", "DELETE", "admin/staff/$targetId", owner = "404 not_found", staff = ownerOnly),
            ) + touching("보통 회원", target, targetId, "200") + touching("주인", owner, ownerId, kept) + touching("자기", staff, staffId, kept)
            val wrong = ArrayList<String>()
            for (r in table) {
                // 주인을 맨 나중에 — 주인이 관리자를 정지하면 그 관리자의 답이 달라진다
                for ((who, br, want) in listOf(Triple("관리자", staff, r.staff), Triple("보통", plain, no), Triple("정지된 관리자", paused, no), Triple("주인", owner, r.owner))) {
                    val got = code(br.call(r.method, r.path(), r.body()))
                    if (got != want) wrong += "${r.name} · $who: $got (바라던 것 $want)"
                }
                // 표가 남긴 것을 되돌린다 (자기·주인을 정지하는 줄이 다음 줄의 권한을 바꾸지 않게)
                for (id in listOf(ownerId, staffId, targetId)) st.license.setSuspended(id, false, null, "system", "admin:${ref()}")
            }
            println("        → 표 ${table.size}줄 × 4, 다른 것 ${wrong.size}: ${wrong.take(6)}")
            c.check("관리자: 할 수 있는 일 표 (주인·관리자·보통·정지된 관리자)", table.size == 30 && wrong.isEmpty())
            val heldPaused = listOf("extend" to obj("days" to 1, "ref" to ref()), "unsuspend" to obj("ref" to ref())).map { (what, b) -> code(staff.call("POST", "admin/members/$pausedId/$what", b)) }
            c.check("관리자: 정지된 관리자도 다른 관리자가 못 풂 (주인만)", heldPaused.all { it == kept } && code(owner.call("POST", "admin/members/$pausedId/unsuspend", obj("ref" to ref()))) == "200" && rights(paused) == (true to false))

            // 목록: 주인 먼저, 그다음 추가한 차례
            val listed = owner.call("GET", "admin/staff").json?.getAsJsonArray("staff")?.map { it.asJsonObject }.orEmpty()
            println("        → ${listed.map { "${it.get("name")} ${it.get("role")} ${it.get("byName")}" }}")
            c.check(
                "관리자 목록: 주인 → 추가한 차례, 누가 언제",
                listed.map { it.get("name").asString } == listOf("ApiAdmin", "ApiStaff", "ApiPaused") && listed.map { it.get("role").asString } == listOf("owner", "staff", "staff") &&
                    listed[0].get("since").let { it == null || it.isJsonNull } && listed[1].get("byName")?.asString == "ApiAdmin" &&
                    abs((listed[1].get("since")?.asLong ?: 0) - System.currentTimeMillis()) < 120_000 && listed[1].getAsJsonArray("accounts").size() == 1 && !listed[2].get("suspended").asBoolean,
            )
            // 추가할 수 없는 회원
            owner.call("POST", "admin/members/$targetId/suspend", obj("reason" to "", "ref" to ref()))
            val refusals = listOf(staffId, ownerId, targetId, "nobody").map { code(add(owner, it)) } + code(owner.call("POST", "admin/staff", JsonObject()))
            owner.call("POST", "admin/members/$targetId/unsuspend", obj("ref" to ref()))
            println("        → $refusals")
            c.check("관리자: 추가할 수 없는 회원 (이미·주인·정지·없는 회원·안 적음)", refusals == listOf("409 already_staff", "409 already_staff", "409 suspended", "404 not_found", "404 not_found"))

            // 정지·풀기도 열려 있는 화면에 바로, 정지된 동안은 403
            val n0 = roleEvents().size
            owner.call("POST", "admin/members/$staffId/suspend", obj("reason" to "", "ref" to ref()))
            val pausedNow = waitFor(3000) { roleEvents().size > n0 && roleEvents().lastOrNull() == (false to false) } && code(staff.call("GET", "admin/summary")) == no
            owner.call("POST", "admin/members/$staffId/unsuspend", obj("ref" to ref()))
            c.check("관리자: 정지되면 바로 멈추고 풀면 다시 (role 소식)", pausedNow && waitFor(3000) { roleEvents().lastOrNull() == (true to false) } && code(staff.call("GET", "admin/summary")) == "200")
            // 이용권은 따로다: 관리자라고 잠수가 되지 않는다
            val free = person("ApiFree")
            val freeId = idOf(free)
            add(owner, freeId)
            free.call("PUT", "servers/f1", Wire.entry(CloudEntry(id = "f1", name = "공짜", address = "mc.example.org")))
            c.check("관리자: 이용권이 없으면 잠수는 안 됨", rights(free) == (true to false) && code(free.call("POST", "servers/f1/start")) == "402 no_license")
            // 탈퇴하면 없어진다 — 다시 가입한 사람은 새 회원
            free.call("DELETE", "account")
            val freeAgain = person("ApiFree")
            c.check("관리자: 탈퇴했다가 다시 가입하면 아님, 목록에서도 빠짐", rights(freeAgain) == (false to false) && owner.call("GET", "admin/staff").json?.getAsJsonArray("staff")?.size() == 3)
            // 파일에 남는다
            val onDisk = kr.jamsuham.cloud.DataStore(st.config.dataDir).member(staffId)
            c.check("관리자: 서버를 다시 켜도 그대로 (회원 파일)", onDisk?.staffSince != null && onDisk.staffBy == "admin:$adminUuid")

            // 빼기: 다음 요청부터 바로
            val n1 = roleEvents().size
            val removed = owner.call("DELETE", "admin/staff/$staffId")
            val right403 = code(staff.call("GET", "admin/summary"))
            c.check("관리자: 빼면 바로 다음 요청부터 403, 열린 화면에 소식", code(removed) == "200" && right403 == no && rights(staff) == (false to false) &&
                waitFor(3000) { roleEvents().size > n1 && roleEvents().lastOrNull() == (false to false) } && code(owner.call("DELETE", "admin/staff/$staffId")) == "404 not_found")

            // 계정이 옮겨 가면 권한도: 관리자의 하나뿐인 계정을 다른 회원이 가져가면 멈추고, 주인의 계정을 가져가면 그 회원이 주인이다
            add(owner, staffId)
            waitFor(3000) { roleEvents().lastOrNull() == (true to false) }
            val mover = person("ApiMover")
            val moverId = idOf(mover)
            val seenMover = NodeSeen()
            val streamMover = CloudStream(CloudClient(stBase).also { it.loginDev("ApiMover", "폰") }, { null }, seenMover).also { it.start() }
            waitFor(5000) { seenMover.events.any { it.first == "hello" } }
            mover.call("POST", "login/dev", obj("name" to "ApiStaff", "mode" to "link"))
            val staffEmpty = waitFor(3000) { roleEvents().lastOrNull() == (false to false) } && code(staff.call("GET", "admin/summary")) == no && rights(mover) == (false to false)
            mover.call("POST", "login/dev", obj("name" to "ApiAdmin", "mode" to "link"))
            val becameOwner = waitFor(3000) { seenMover.events.any { it.first == "role" && it.second.get("owner")?.asBoolean == true } } && rights(mover) == (true to true) && rights(owner) == (false to false)
            val notStaffTarget = code(add(mover, staffId)) // 계정이 하나도 없는 회원
            mover.call("DELETE", "accounts/$adminUuid")
            val lost = waitFor(3000) { seenMover.events.lastOrNull { it.first == "role" }?.second?.get("admin")?.asBoolean == false } && rights(mover) == (false to false)
            println("        → 빈 관리자 $staffEmpty · 새 주인 $becameOwner · $notStaffTarget · 해제 뒤 $lost (${moverId.take(6)})")
            c.check("관리자·주인: 계정이 옮겨 가거나 해제되면 권한도 바로 따라감 (양쪽에 role 소식)", staffEmpty && becameOwner && notStaffTarget == "409 already_staff" && lost)
            val nobody = person("ApiEmpty").let { br -> val id = idOf(br); mover.call("POST", "login/dev", obj("name" to "ApiEmpty", "mode" to "link")); id }
            mover.call("POST", "login/dev", obj("name" to "ApiAdmin", "mode" to "link")) // 해제한 주인 계정을 다시 연결
            c.check("관리자: 연결된 계정이 없는 회원은 추가 못 함", code(add(mover, nobody)) == "409 no_account")
            c.check("요청 기록의 경로: 관리자 빼기의 회원 번호는 가림", routeForLog("/api/admin/staff/$staffId") == "/api/admin/staff/{…}")
            streamStaff.stop()
            streamMover.stop()
        }

        // ---- 운영 화면의 자료 (3.9.0): 남은 날·거르기·지금 사용 중·처리한 사람·입금 소식
        run {
            fun kst(text: String) = java.time.LocalDateTime.parse(text).atZone(java.time.ZoneId.of("Asia/Seoul")).toInstant().toEpochMilli()
            val noon = kst("2026-12-13T12:00:00")
            val left = listOf("2026-12-13T23:59:59", "2026-12-14T00:00:00", "2026-12-14T00:00:01", "2027-01-12T11:00:00", "2026-12-13T12:00:01").map { daysLeft(kst(it), noon) }
            val lateNight = daysLeft(kst("2026-12-14T09:00:00"), kst("2026-12-13T23:59:00")) to daysLeft(kst("2026-12-14T09:00:00"), kst("2026-12-14T00:01:00"))
            println("        → 남은 날 $left · 자정 앞뒤 $lateNight")
            c.check("남은 날: 한국 날짜로 센다 (오늘 밤 12시까지 = 0, 자정을 넘기면 하루 줄어듦)", left == listOf(0, 0, 1, 30, 0) && lateNight == (1 to 0))

            val (ops, opsBase) = launch("ops", premiumMode = "allowlist", extra = { "admins=$adminUuid\n" }, prepare = { it.mkdirs(); File(it, "premium.txt").writeText("OpFree\n") })
            var opIp = 0
            var opRef = 0
            fun ref() = "ops-ref-${++opRef}"
            fun person(name: String): WebBrowser = WebBrowser(opsBase).also { it.ip = "10.6.0.${++opIp}"; devLogin(it, name); agree(it) }
            fun idOf(br: WebBrowser) = memberOf(br.call("GET", "me").json) ?: ""
            val owner = person("ApiAdmin")
            val ownerId = idOf(owner)
            val names = listOf("OpForever", "OpFree", "OpSoon3", "OpSoon1", "OpLong", "OpPaused", "OpNone")
            val people = names.associateWith { person(it) }
            val ids = people.mapValues { idOf(it.value) }
            val now = System.currentTimeMillis()
            fun give(name: String, until: Long?) = ops.license.setLicense(ids.getValue(name), until, 2, "admin:$adminUuid", "admin:${ref()}")
            give("OpForever", MemberRec.FOREVER)
            give("OpSoon3", now + 3 * D)
            give("OpSoon1", now + D)
            give("OpLong", now + 40 * D)
            give("OpPaused", now + 5 * D)
            ops.license.setSuspended(ids.getValue("OpPaused"), true, "시험", "admin:$adminUuid", "admin:${ref()}")

            fun list(query: String) = owner.call("GET", "admin/members$query")
            fun rowsOf(r: WebBrowser.Res) = r.json?.getAsJsonArray("members")?.map { it.asJsonObject }.orEmpty()
            fun namesOf(filter: String) = rowsOf(list("?filter=$filter")).map { it.get("name").asString }
            val byFilter = listOf("active", "soon", "suspended", "none").associateWith { namesOf(it) }
            println("        → $byFilter")
            c.check(
                "회원 거르기: 이용권 있음·곧 끝남(끝나는 순)·정지·이용권 없음",
                byFilter["active"]?.toSet() == setOf("OpForever", "OpFree", "OpSoon3", "OpSoon1", "OpLong") && byFilter["soon"] == listOf("OpSoon1", "OpSoon3") &&
                    byFilter["suspended"] == listOf("OpPaused") && byFilter["none"]?.toSet() == setOf("ApiAdmin", "OpNone"),
            )
            val all = rowsOf(list("")).associateBy { it.get("name").asString }
            fun intOf(name: String, key: String) = all[name]?.get(key)?.takeIf { !it.isJsonNull }?.asInt
            c.check(
                "회원 줄: 남은 날·이용권 종류·권한",
                intOf("OpSoon3", "daysLeft") == 3 && intOf("OpLong", "daysLeft") == 40 && intOf("OpForever", "daysLeft") == null && intOf("OpFree", "daysLeft") == null &&
                    intOf("OpPaused", "daysLeft") == null && intOf("OpNone", "daysLeft") == null &&
                    listOf("OpForever", "OpFree", "OpPaused", "OpNone").map { all[it]?.get("source")?.asString } == listOf("license", "free", "suspended", "none") &&
                    all["ApiAdmin"]?.get("role")?.asString == "owner" && all["OpLong"]?.has("role") == false,
            )
            val filterAndWord = rowsOf(list("?filter=soon&q=soon3")).map { it.get("name").asString }
            c.check("거르기와 찾기를 같이, 모르는 거르기는 400, 안 적으면 예전처럼 모두", filterAndWord == listOf("OpSoon3") && list("?filter=vip").status == 400 && all.size == 8 && list("").json?.get("total")?.asInt == 8)

            // 지금 사용 중: 사이트만(OpForever) · 잠수만(OpLong) · 둘 다(OpSoon3). 보는 주인은 실시간 연결이 없어 빠진다
            fun phone(name: String): Pair<CloudStream, NodeSeen> {
                val seenP = NodeSeen()
                val s1 = CloudStream(CloudClient(opsBase).also { it.loginDev(name, "폰") }, { null }, seenP).also { it.start() }
                waitFor(5000) { seenP.events.any { it.first == "hello" } }
                return s1 to seenP
            }
            c.check("지금 사용 중: 아무도 없으면 0명", list("?filter=using").json.let { it?.get("total")?.asInt == 0 && it.get("sessions").asInt == 0 })
            val (siteOnly, _) = phone("OpForever")
            val (both, _) = phone("OpSoon3")
            fun play(name: String, id: String, title: String, address: String) {
                val br = people.getValue(name)
                br.call("PUT", "servers/$id", Wire.entry(CloudEntry(id = id, name = title, address = address)))
                val r = br.call("POST", "servers/$id/start")
                if (r.status != 200) println("        → 시작 ${r.status} ${errorOf(r)}")
            }
            // 아무도 듣지 않는 포트: 접속하는 중 ↔ 다시 시도하려고 기다림을 오간다 = 켜 둔 잠수
            play("OpLong", "o1", "바다마을", "127.0.0.1:1")
            play("OpLong", "o2", "", "127.0.0.1:2")
            play("OpSoon3", "o3", "산호섬", "127.0.0.1:3")
            val usingRes = list("?filter=using").json
            val using = usingRes?.getAsJsonArray("members")?.map { it.asJsonObject }.orEmpty()
            val nowLong = using.firstOrNull { it.get("name").asString == "OpLong" }?.getAsJsonObject("now")
            val nowSite = using.firstOrNull { it.get("name").asString == "OpForever" }?.getAsJsonObject("now")
            val nowBoth = using.firstOrNull { it.get("name").asString == "OpSoon3" }?.getAsJsonObject("now")
            println("        → ${using.map { it.get("name").asString }} 모두 ${usingRes?.get("total")}명·잠수 ${usingRes?.get("sessions")}개 · $nowLong")
            c.check(
                "지금 사용 중: 사이트만·잠수만·둘 다 (잠수를 켜 둔 사람 먼저)",
                using.size == 3 && using.last().get("name").asString == "OpForever" && usingRes?.get("total")?.asInt == 3 && usingRes.get("sessions").asInt == 3 &&
                    nowLong?.get("screens")?.asInt == 0 && nowLong.getAsJsonArray("servers").size() == 2 && nowSite?.get("screens")?.asInt == 1 && nowSite.getAsJsonArray("servers").size() == 0 &&
                    nowBoth?.get("screens")?.asInt == 1 && nowBoth.getAsJsonArray("servers").size() == 1,
            )
            val first = nowLong?.getAsJsonArray("servers")?.map { it.asJsonObject }?.firstOrNull { it.get("address").asString == "127.0.0.1:1" }
            c.check(
                "지금 사용 중의 잠수: 이름·주소·계정·상태만 (상태 글·채팅·좌표 없음)",
                first?.get("name")?.asString == "바다마을" && first.get("account")?.asString == "OpLong" && first.get("state")?.asString in setOf("PREPARING", "CONNECTING", "WAITING_RECONNECT") &&
                    first.keySet().all { it in setOf("name", "address", "account", "state", "since") },
            )
            c.check("다른 거르기·찾기의 줄에도 지금 쓰는 것, 안 쓰는 사람은 없음", rowsOf(list("?q=OpLong"))[0].getAsJsonObject("now")?.getAsJsonArray("servers")?.size() == 2 && !rowsOf(list("?q=OpNone"))[0].has("now"))
            val sum = owner.call("GET", "admin/summary").json
            val totals = listOf("usingMembers" to "using", "activeMembers" to "active", "soonMembers" to "soon", "suspendedMembers" to "suspended")
                .map { (key, f) -> sum?.get(key)?.asInt to list("?filter=$f").json?.get("total")?.asInt }
            println("        → 요약 ${totals} 잠수 ${sum?.get("usingSessions")}")
            c.check("요약의 수 = 그 거르기에 나오는 사람 수", totals.all { it.first != null && it.first == it.second } && sum?.get("usingSessions")?.asInt == 3 && sum.get("members").asInt == 8)
            people.getValue("OpLong").let { it.call("POST", "servers/o1/stop"); it.call("POST", "servers/o2/stop") }
            siteOnly.stop()
            // 닫힌 창은 서버가 다음에 보낼 때 안다 (조용하면 15초마다) — 소식을 만들어 빨리 알게
            val gone = waitFor(40_000) {
                people.getValue("OpForever").call("POST", "settings", obj("chatSize" to 12 + opRef % 5)); opRef++
                namesOf("using") == listOf("OpSoon3")
            }
            c.check("지금 사용 중: 끊거나 창을 닫으면 빠짐", gone)
            people.getValue("OpSoon3").call("POST", "servers/o3/stop")
            both.stop()

            // 처리한 사람: 관리자가 만든 키·확인한 입금·기록
            owner.call("POST", "admin/staff", obj("member" to ids.getValue("OpLong")))
            val helper = people.getValue("OpLong")
            val helperKey = helper.call("POST", "admin/keys", obj("days" to 5)).json?.getAsJsonArray("keys")?.get(0)?.asJsonObject?.get("key")?.asString ?: ""
            val ownerKeys = owner.call("POST", "admin/keys", obj("days" to 7, "count" to 2)).json?.getAsJsonArray("keys")?.map { it.asJsonObject.get("key").asString }.orEmpty()
            owner.call("POST", "admin/keys/${ownerKeys[1]}/revoke", JsonObject())
            people.getValue("OpNone").call("POST", "license/redeem", obj("key" to ownerKeys[0]))
            fun keyRows(br: WebBrowser, q: String) = br.call("GET", "admin/keys$q").json?.getAsJsonArray("keys")?.map { it.asJsonObject }.orEmpty()
            val unused = keyRows(owner, "?unused=1")
            c.check("키: 안 쓴 것만(쓴 키·취소한 키 빠짐), 안 적으면 모두", unused.map { it.get("key").asString } == listOf(helperKey) && keyRows(owner, "").size == 3)
            c.check("키: 만든 사람 이름과 내가 만들었는지", unused[0].get("createdByName")?.asString == "OpLong" && unused[0].get("mine")?.asBoolean == false && keyRows(helper, "?unused=1")[0].get("mine")?.asBoolean == true)

            val (ownerPhone, ownerSeen) = phone("ApiAdmin")
            val (helperPhone, helperSeen) = phone("OpLong")
            val (plainPhone, plainSeen) = phone("OpNone")
            ops.store.updateMember(ids.getValue("OpPaused")) { it.copy(staffSince = now, staffBy = "admin:$adminUuid") } // 정지된 관리자
            val (pausedPhone, pausedSeen) = phone("OpPaused")
            fun deps(s: NodeSeen) = s.events.filter { it.first == "deposit" }.map { (_, d) -> d.getAsJsonObject("deposit").let { "${it.get("id").asString} ${it.get("status").asString}" } + " ${d.get("pending").asInt}" }
            val none = people.getValue("OpNone")
            fun ask(who: String) = none.call("POST", "license/deposit", obj("plan" to "m30", "depositor" to who))
            ask("첫째")
            val waiting = owner.call("GET", "admin/deposits").json?.getAsJsonArray("deposits")?.get(0)?.asJsonObject
            val current = waiting?.getAsJsonObject("current")
            c.check("입금 줄: 그 회원의 지금 기간", current?.get("until")?.asLong == ops.store.member(ids.getValue("OpNone"))?.licenseUntil && current?.get("sessions")?.asInt == 2 && current.get("forever").asBoolean == false && current.get("suspended").asBoolean == false && !current.has("role"))
            none.call("DELETE", "license/deposit")
            ask("둘째")
            helper.call("POST", "admin/deposits/D2/confirm", JsonObject())
            ask("셋째")
            owner.call("POST", "admin/deposits/D3/reject", obj("reason" to "시험"))
            val wantDeps = listOf("D1 pending 1", "D1 cancelled 0", "D2 pending 1", "D2 confirmed 0", "D3 pending 1", "D3 rejected 0")
            val sawDeps = waitFor(3000) { deps(ownerSeen).size >= 6 && deps(helperSeen).size >= 6 }
            Thread.sleep(300)
            println("        → ${deps(ownerSeen)} · 보통 ${deps(plainSeen).size} · 정지된 관리자 ${deps(pausedSeen).size}")
            c.check("입금 소식: 요청·취소·확인·거절마다 주인과 관리자에게", sawDeps && deps(ownerSeen) == wantDeps && deps(helperSeen) == wantDeps)
            c.check("입금 소식: 보통 회원·정지된 관리자에게는 안 감, 새 요청에는 입금자와 금액", deps(plainSeen).isEmpty() && deps(pausedSeen).isEmpty() &&
                ownerSeen.events.first { it.first == "deposit" }.second.getAsJsonObject("deposit").let { it.get("depositor").asString == "첫째" && it.has("amount") })
            val done = owner.call("GET", "admin/deposits?status=all").json?.getAsJsonArray("deposits")?.map { it.asJsonObject }.orEmpty().associateBy { it.get("id").asString }
            c.check("처리한 입금: 처리한 사람 이름, 지금 기간은 대기 중일 때만", done["D2"]?.get("decidedByName")?.asString == "OpLong" && done["D3"]?.get("decidedByName")?.asString == "ApiAdmin" && done.values.none { it.has("current") })
            val entries = owner.call("GET", "admin/members/${ids.getValue("OpNone")}/ledger").json?.getAsJsonArray("entries")?.map { it.asJsonObject }.orEmpty()
            println("        → 기록 ${entries.map { "${it.get("kind").asString} ${it.get("byName")}" }}")
            c.check("기록: 처리한 사람 이름 (관리자의 입금 확인, 회원이 넣은 키)", entries.any { it.get("kind").asString == "deposit" && it.get("byName")?.asString == "OpLong" } && entries.any { it.get("kind").asString == "key" && it.get("byName")?.asString == "OpNone" })
            c.check("예전 화면이 쓰던 칸은 그대로 (요약·회원·키·입금)", sum?.has("pendingDeposits") == true && all["OpLong"]?.let { r -> listOf("accounts", "until", "forever", "sessions", "suspended", "active").all { r.has(it) } } == true && done["D2"]?.has("decidedBy") == true && ownerId.isNotEmpty())
            listOf(ownerPhone, helperPhone, plainPhone, pausedPhone).forEach { it.stop() }
        }

        // ------------------------------------------------------------ 허락받은 서버에만 (3.11.1). 실행기가 없어서 들어갈 수 있는 서버는 "자리 없음"(409), 막은 서버는 400
        run {
            val conf = File(root, "targets.properties")
            fun rule(lines: String) = conf.writeText(lines).let { Config(conf) }
            val plain = rule("port=1\n")
            c.check("설정에 안 적으면 도스온라인만 (아래 이름·포트·대문자·끝의 점도)", listOf("dose.kr", "DOSE.KR:25565", " play.dose.kr:1780 ", "dose.kr.").all(plain::allows) &&
                listOf("mc.example.org", "notdose.kr", "dose.kr.example.org", "example.org:dose.kr", "1.2.3.4", "[::1]:25565", "kr", "").none(plain::allows))
            c.check("빈 값도 도스온라인만, * 는 모두, 여럿은 쉼표로", !rule("allowedTargets=\n").allows("mc.example.org") && rule("allowedTargets=*\n").allows("mc.example.org") &&
                rule("allowedTargets=a.example, B.example:25570\n").let { it.allows("a.example") && it.allows("x.b.example") && !it.allows("dose.kr") })
            c.check("시험용(allowPrivateTargets)은 안 적으면 모두, 적으면 그대로", rule("allowPrivateTargets=true\n").allows("127.0.0.1:25565") &&
                !rule("allowPrivateTargets=true\nallowedTargets=a.example\n").allows("127.0.0.1:25565"))

            val (_, onlyBase) = launch("targets", extra = { "localWorker=false\nallowedTargets=ok.example\n" })
            val br = WebBrowser(onlyBase)
            devLogin(br, "OnlyUser")
            agree(br)
            fun start(id: String, address: String): Pair<Int, String> {
                val saved = br.call("PUT", "servers/$id", JsonObject().apply { addProperty("name", id); addProperty("address", address) }).status
                val r = br.call("POST", "servers/$id/start", JsonObject())
                return (if (saved == 200) r.status else -saved) to (r.json?.get("message")?.asString ?: "")
            }
            val other = start("t1", "mc.example.org")
            println("        → ${other.first} ${other.second}")
            c.check("다른 서버: 목록에는 넣을 수 있고(앱과 함께 쓰므로) 시작은 까닭과 함께 거절", other.first == 400 && other.second.contains("ok.example") && other.second.contains("앱"))
            c.check("허락받은 서버와 그 아래 이름은 통과", start("t2", "ok.example").first == 409 && start("t3", "play.OK.example:25570").first == 409)
            c.check("비슷한 이름으로는 안 됨", start("t4", "notok.example").first == 400 && start("t5", "ok.example.evil.example").first == 400)
            c.check("로그인하기 전에도 어느 서버에서 되는지 보임 (모두 되면 없음)",
                WebBrowser(onlyBase).call("GET", "site").json?.getAsJsonArray("servers")?.map { it.asString } == listOf("ok.example") && WebBrowser(base).call("GET", "site").json?.has("servers") == false)
        }
    } finally {
        for (app in apps) app.stop()
        fakeMs?.stop(0)
        System.clearProperty("jamsu.msAuthorizeUrl")
        System.clearProperty("jamsu.msTokenUrl")
    }
    return c.done()
}

/** ([webApiTest] 는 이미 자바 메서드 한도(64KB)에 가깝다) */
/** 로그인할 수 없는 회원이 메일로 탈퇴를 요청했을 때 주인이 운영 화면에서 대신 지운다 (3.11.2) */
private fun leaveForMember(c: Checks) {
    val rig = LinkRig(File(TMP, "webapi-leave").also { it.deleteRecursively(); it.mkdirs() })
    try {
        with(rig) {
            val (app, base, _) = launch("leave", "admins=${offlineId("Owner")}\n")
            val owner = user(base, "Owner")
            val staff = user(base, "Staff")
            val gone = user(base, "Gone")
            val (ownerId, staffId, goneId) = listOf(owner, staff, gone).map { it.call("GET", "me").json!!.getAsJsonObject("member").get("id").asString }
            owner.call("POST", "admin/staff", jsonOf("member" to staffId))
            put(gone, "g1", "play.example.org")
            val phone = FakePhone(base, token(gone, jsonOf("client" to "app"))).also { it.listen() }
            fun leave(br: WebBrowser, id: String, name: String?) = br.call("POST", "admin/members/$id/leave", jsonOf("name" to name)).let { if (it.status == 200) "200" else "${it.status} ${errorOf(it)}" }
            val refused = listOf(leave(staff, goneId, "Gone"), leave(gone, goneId, "Gone"), leave(owner, goneId, "Gome"), leave(owner, goneId, null), leave(owner, ownerId, "Owner"), leave(owner, staffId, "Staff"), leave(owner, "nobody", "Gone"))
            c.check(
                "대신 탈퇴시키기: 주인만, 닉네임이 맞아야, 주인·관리자는 안 됨 $refused",
                refused == listOf("403 owner_only", "403 forbidden", "400 bad_name", "400 bad_name", "409 staff_target", "409 staff_target", "404 not_found") && gone.call("GET", "me").status == 200 && phone.open,
            )
            val done = leave(owner, goneId, "Gone")
            c.check(
                "대신 탈퇴시키면 본인이 탈퇴한 것과 같게 지워짐 (로그인·기기·계정·서버 목록)",
                done == "200" && gone.call("GET", "me").status == 401 && waitFor(3000) { !phone.open } && phone.call("GET", "blocks").status == 401 && app.store.member(goneId) == null &&
                    app.store.account(offlineId("Gone")) == null && !File(TMP, "webapi-leave/leave/data/servers/$goneId.json").exists() && owner.call("GET", "me").status == 200,
            )
        }
    } finally {
        rig.apps.forEach { try { it.stop() } catch (_: Exception) { } }
    }
}

/** NPC 누르기 주소 (3.14.0): 번호와 누른 차례를 실행기에, 답은 엔진의 결과 이름 그대로 */
private fun npcPress(c: Checks) {
    val rig = LinkRig(File(TMP, "webapi-npc").also { it.deleteRecursively(); it.mkdirs() })
    try {
        with(rig) {
            val (_, base, runner) = launch("npc")
            val web = user(base, "Steve")
            put(web, "s1", "play.example.org")
            val phone = FakePhone(base, token(web, jsonOf("client" to "app")))
            val game = game(web)
            fun body(json: String) = JsonParser.parseString(json).asJsonObject
            fun said(r: WebBrowser.Res) = if (r.status == 200) r.json?.get("result")?.asString else "${r.status} ${errorOf(r)}"
            fun press(json: String, sid: String = "s1") = said(web.call("POST", "servers/$sid/npc", body(json)))
            val off = press("""{"id":7}""")
            start(web, "s1")
            val run = runner.runs.last().also { it.online() }
            run.npcReply = "MOVED"
            val good = listOf(press("""{"id":7,"run":"w-1","tick":3}"""), press("""{"id":-12}"""), said(phone.call("POST", "servers/s1/npc", body("""{"id":8}"""))))
            c.check(
                "NPC 누르기: 접속 중이 아니면 NOT_ONLINE, 번호(음수도)와 누른 차례를 실행기에 넘기고 답을 그대로 — 웹·앱 $off $good",
                off == "NOT_ONLINE" && good == listOf("MOVED", "MOVED", "MOVED") &&
                    run.npcPresses.map { Triple(it.first, it.second?.run, it.second?.tick) } == listOf(Triple(7, "w-1", 3), Triple(-12, null, null), Triple(8, null, null)),
            )
            val bad = listOf("{}", """{"id":null}""", """{"id":"7"}""", """{"id":1.5}""", """{"id":3000000000}""", """{"id":true}""", """{"id":7,"run":"a b","tick":3}""", """{"id":7,"run":"w-1"}""")
            val passed = bad.filter { press(it) != "400 bad_request" }
            val nope = press("""{"id":7}""", "nope")
            val fromGame = said(game.call("POST", "servers/s1/npc", body("""{"id":7}""")))
            c.check(
                "NPC 누르기: 번호·차례가 이상하면 400, 없는 서버는 404, 게임은 403 — 모두 누르지 않음 $passed $nope $fromGame",
                passed.isEmpty() && nope == "404 not_found" && fromGame == "403 not_allowed" && run.npcPresses.size == 3,
            )
            val other = user(base, "Alex")
            put(other, "s1", "play.example.org")
            val often = (1..61).map { other.call("POST", "servers/s1/npc", body("""{"id":7}""")).status }
            c.check("NPC 누르기: 1분에 60번까지, 회원마다 따로 (${often.groupingBy { it }.eachCount()})", often == List(60) { 200 } + 429 && press("""{"id":7}""") == "MOVED")
            c.check("요청 기록의 경로: npc", routeForLog("/api/servers/srv-1/npc") == "/api/servers/{…}/npc")
        }
    } finally {
        rig.apps.forEach { try { it.stop() } catch (_: Exception) { } }
    }
}

/** 서버 창의 그림에서 누르기 주소 (3.16.0) */
private fun windowPress(c: Checks) {
    val rig = LinkRig(File(TMP, "webapi-window").also { it.deleteRecursively(); it.mkdirs() })
    try {
        with(rig) {
            val (_, base, runner) = launch("window")
            val web = user(base, "Steve")
            put(web, "s1", "play.example.org")
            val phone = FakePhone(base, token(web, jsonOf("client" to "app")))
            val game = game(web)
            fun body(json: String) = JsonParser.parseString(json).asJsonObject
            fun said(r: WebBrowser.Res) = if (r.status == 200) r.json?.get("result")?.asString else "${r.status} ${errorOf(r)}"
            fun press(json: String, sid: String = "s1") = said(web.call("POST", "servers/$sid/window/press", body(json)))
            val off = press("""{"id":5,"rev":3,"k":1}""")
            start(web, "s1")
            val run = runner.runs.last().also { it.online() }
            run.windowReply = "changed"
            val good = listOf(press("""{"id":5,"rev":3,"k":1}"""), said(phone.call("POST", "servers/s1/window/press", body("""{"id":5,"rev":4,"k":0}"""))))
            c.check("창 누르기: 접속 중이 아니면 closed, 창·차례·번호를 실행기에 넘기고 답을 그대로 — 웹·앱 $off $good", off == "closed" && good == listOf("changed", "changed") &&
                run.windowPresses == listOf(Triple(5, 3, 1), Triple(5, 4, 0)))
            val bad = listOf("{}", """{"id":5,"rev":3}""", """{"id":5,"k":1}""", """{"rev":3,"k":1}""", """{"id":"5","rev":3,"k":1}""", """{"id":5,"rev":3.5,"k":1}""", """{"id":5,"rev":3,"k":3000000000}""", """{"id":5,"rev":3,"k":null}""")
            val passed = bad.filter { press(it) != "400 bad_request" }
            val nope = press("""{"id":5,"rev":3,"k":1}""", "nope")
            val fromGame = said(game.call("POST", "servers/s1/window/press", body("""{"id":5,"rev":3,"k":1}""")))
            c.check("창 누르기: 번호가 이상하면 400, 없는 서버는 404, 게임은 403 — 모두 누르지 않음 $passed $nope $fromGame",
                passed.isEmpty() && nope == "404 not_found" && fromGame == "403 not_allowed" && run.windowPresses.size == 2)
            val other = user(base, "Alex")
            put(other, "s1", "play.example.org")
            val often = (1..121).map { other.call("POST", "servers/s1/window/press", body("""{"id":5,"rev":3,"k":1}""")).status }
            c.check("창 누르기: 1분에 120번까지, 회원마다 따로 (${often.groupingBy { it }.eachCount()})", often == List(120) { 200 } + 429 && press("""{"id":5,"rev":3,"k":1}""") == "changed")
            c.check("요청 기록의 경로: 창 누르기", routeForLog("/api/servers/srv-1/window/press") == "/api/servers/{…}/window/press")
        }
    } finally {
        rig.apps.forEach { try { it.stop() } catch (_: Exception) { } }
    }
}

private fun leavePage(c: Checks, base: String) {
    // Play 의 계정 삭제 주소이고 앱에서도 여는 쪽: 앱에서 결제로 이어지지 않게 사이트의 다른 화면으로 가는 링크가 없어야 한다
    val leave = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("$base/delete-account.html")).GET().build(), HttpResponse.BodyHandlers.ofString())
    val leaveLinks = Regex("""<a\s[^>]*href="([^"]*)"""").findAll(leave.body()).map { it.groupValues[1] }.toList()
    c.check(
        "회원 탈퇴 안내: 로그인 없이, 한국어·영어, 지우는 법·지워지는 것·남는 것, 사이트로 가는 링크 없음 ($leaveLinks)",
        leave.statusCode() == 200 && listOf("잠수크래프트", "[회원 탈퇴]", "지워지는 것", "건의·문의", "Feedback", "남는 것", "5년", "이용 기간을 바꾼 기록", "서버 기록(로그)", "Jamsucraft", "[Delete membership]", "What is deleted", "What is kept", "5 years", "Access period history", "Server logs", "everything the app stored", "jamsucraft@naver.com").all { it in leave.body() } &&
            leaveLinks == listOf("#en") && !leave.body().contains("legal.js"),
    )
}
