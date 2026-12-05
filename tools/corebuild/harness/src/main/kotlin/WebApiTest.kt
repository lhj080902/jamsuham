import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kr.jamsuham.cloud.AccountRec
import kr.jamsuham.cloud.CloudApp
import kr.jamsuham.cloud.Config
import kr.jamsuham.cloud.MemberRec
import kr.jamsuham.cloud.Migration
import kr.jamsuham.cloud.MsAuth
import kr.jamsuham.core.AuthException
import kr.jamsuham.core.cloud.CloudClient
import kr.jamsuham.core.cloud.CloudEntry
import kr.jamsuham.core.cloud.CloudException
import kr.jamsuham.core.cloud.CloudStream
import kr.jamsuham.core.cloud.Wire
import java.io.File
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID

// 웹 API 시험 — 클라우드 서버(CloudApp)를 이 프로그램 안에서 띄워 회원·로그인을 확인한다 (마인크래프트 서버 불필요).
// 실행: harness webapi

/** 브라우저처럼 요청한다: 받은 쿠키(Set-Cookie)를 모아 다음 요청에 싣고, 리디렉션은 따라가지 않는다 */
private class WebBrowser(private val base: String) {
    private val http: HttpClient = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build()
    val cookies = LinkedHashMap<String, String>()

    class Res(val status: Int, val json: JsonObject?)

    fun call(method: String, path: String, body: JsonObject? = null): Res {
        val b = HttpRequest.newBuilder(URI.create("$base/api/$path")).header("X-Jamsu", "1")
        if (cookies.isNotEmpty()) b.header("Cookie", cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
        if (body != null) b.header("Content-Type", "application/json; charset=utf-8")
        b.method(method, if (body != null) HttpRequest.BodyPublishers.ofString(body.toString()) else HttpRequest.BodyPublishers.noBody())
        val r = http.send(b.build(), HttpResponse.BodyHandlers.ofString())
        for (sc in r.headers().allValues("Set-Cookie")) {
            val pair = sc.substringBefore(';')
            val name = pair.substringBefore('=').trim()
            val value = pair.substringAfter('=', "").trim()
            if (value.isEmpty() || sc.contains("Max-Age=0")) cookies.remove(name) else cookies[name] = value
        }
        val json = try {
            JsonParser.parseString(r.body()) as? JsonObject
        } catch (_: Exception) {
            null
        }
        return Res(r.statusCode(), json)
    }
}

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

    /** 빈 포트·새 폴더로 클라우드 서버를 켠다 ([prepare] 는 켜기 전에 데이터 폴더를 꾸민다). (서버, 주소) */
    fun launch(name: String, premiumMode: String = "open", prepare: (File) -> Unit = {}): Pair<CloudApp, String> {
        val dir = File(root, name).also { it.mkdirs() }
        prepare(File(dir, "data"))
        val port = ServerSocket(0).use { it.localPort }
        File(dir, "cloud.properties").writeText("port=$port\npremiumMode=$premiumMode\nallowPrivateTargets=true\n")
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

    try {
        val (server, base) = launch("main")
        val data = server.config.dataDir
        val a = CloudClient(base)
        c.check("info: api 1", a.info().get("api").asInt == 1)

        a.loginDev("ApiUser", "시험폰")
        val me = a.me()
        val memberId = memberOf(me) ?: ""
        c.check("시험 로그인 → 회원", memberId.isNotEmpty() && me.getAsJsonObject("account").get("name").asString == "ApiUser" && me.getAsJsonArray("accounts").size() == 1)

        // 같은 닉네임으로 브라우저(쿠키)에서 한 번 더
        val web = WebBrowser(base)
        val login = web.call("POST", "login/dev", JsonObject().apply { addProperty("name", "ApiUser") })
        val me2 = web.call("GET", "me").json
        c.check("같은 닉네임 다시 로그인 → 같은 회원, 기기 2개", login.status == 200 && web.cookies.containsKey("jamsu_session") &&
            memberOf(me2) == memberId && me2?.getAsJsonArray("devices")?.size() == 2)

        val b = CloudClient(base)
        b.loginDev("ApiUserB", "B")
        val meB = b.me()
        c.check("다른 닉네임 → 다른 회원", memberOf(meB).let { it != null && it != memberId })

        val transfer = fail { a.loginTransfer(JsonObject(), "시험폰") }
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
        a.deleteAccount()
        c.check(
            "회원 탈퇴 → 401, 회원·계정·서버 파일 없음, 다른 회원은 그대로",
            before && codeOf { a.me() } == "login_required" && web.call("GET", "me").status == 401 &&
                !memberFile.exists() && !accountFile.exists() && !serversFile.exists() && codeOf { b.me() } == null,
        )
        stream.stop()

        // ---- 회원 한 명에 계정 여러 개: 연결·옮기기·해제·서버별 계정
        val user = CloudClient(base).also { it.loginDev("LinkUser", "폰") }
        val user2 = CloudClient(base).also { it.loginDev("LinkUser2", "폰") }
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
        val alt = CloudClient(base).also { it.loginDev("ApiAlt", "폰") }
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
        val (lapse, _) = launch("lapse", premiumMode = "allowlist")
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
    } finally {
        for (app in apps) app.stop()
    }
    return c.done()
}
