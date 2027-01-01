import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpServer
import kr.jamsuham.cloud.jsonOf
import kr.jamsuham.core.DeathInfo
import kr.jamsuham.core.LogLine
import kr.jamsuham.core.cloud.CloudClient
import kr.jamsuham.core.cloud.CloudException
import kr.jamsuham.core.cloud.PushBox
import kr.jamsuham.core.cloud.PushDesk
import kr.jamsuham.core.cloud.PushNote
import kr.jamsuham.core.cloud.PushServer
import kr.jamsuham.core.text.ChatText
import java.io.File
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * 폰 알림(구글 푸시) (`harness push`, 앱 2.13.0 · 클라우드 3.15.0 — 설계 2027-01-02-whisper-notification-design.md 5절):
 * 내용을 잠그고 푸는 것, 그리고 진짜 클라우드 서버가 누구에게 무엇을 보내는지 (구글은 시험 안의 가짜 서버).
 */
fun pushTest(): Boolean {
    val c = Checks("push")
    sealing(c)
    desk(c)
    System.setProperty("jamsu.devLogin", "true")
    val google = FakeGoogle()
    System.setProperty("jamsu.googleUrl", google.url)
    val rig = LinkRig(File(TMP, "push").also { it.deleteRecursively(); it.mkdirs() })
    try {
        rig.pushScenario(c, google)
    } finally {
        rig.apps.forEach { try { it.stop() } catch (_: Exception) { } }
        google.stop()
        System.clearProperty("jamsu.googleUrl")
    }
    return c.done()
}

private fun sealing(c: Checks) {
    val key = PushBox.newKey()
    val note = PushNote("whisper", "srv1", "도스온라인", from = "Steve", text = "안녕하세요 \uD83D\uDE00", atMs = 1_767_000_000_000)
    val sealed = PushBox.seal(note, key)
    c.check("잠갔다가 풀면 그대로", PushBox.open(sealed, key) == note)
    val death = PushNote("death", "srv1", "도스온라인", death = DeathInfo(5, "좀비", "공격당함", null, "Steve was slain"), atMs = 5)
    c.check("사망도", PushBox.open(PushBox.seal(death, key), key) == death)
    c.check("내용이 그대로 보이지 않음 · 보낼 때마다 다름", listOf("Steve", "안녕", "whisper").none { it in sealed } && PushBox.seal(note, key) != sealed)
    c.check("다른 열쇠·망가진 글·빈 글·틀린 열쇠 → null", listOf(
        PushBox.open(sealed, PushBox.newKey()), PushBox.open(sealed.dropLast(4) + "AAAA", key), PushBox.open("", key), PushBox.open("????", key), PushBox.open(sealed, "짧음"), PushBox.open(sealed, ""),
    ).all { it == null })
    c.check("열쇠의 모양: 32바이트, 만들 때마다 다름", PushBox.validKey(key) && PushBox.newKey() != key && !PushBox.validKey("AAAA") && !PushBox.validKey("") && !PushBox.validKey(key + "A"))
    // FCM 은 data 를 모두 합쳐 4,096바이트까지 받는다. 이름과 글은 마인크래프트 서버가 정한다
    val huge = PushNote("death", "x".repeat(40), "가".repeat(5000), from = "가".repeat(5000), text = "가".repeat(5000), death = DeathInfo(5, "가".repeat(5000), "가".repeat(5000), "가".repeat(5000), "가".repeat(5000)), atMs = 5)
    val big = PushBox.seal(huge, key)
    val longest = note.copy(from = "가".repeat(22) + "(SixteenLetters_1)")
    c.check("긴 별명(닉네임)도 잘리지 않음", PushBox.open(PushBox.seal(longest, key), key)?.from == longest.from)
    c.check("가장 긴 것도 한도 안 (${big.length})", big.length < 3900 && PushBox.open(big, key)?.server?.startsWith("가가") == true)
}

/** 앱이 언제 구글에 등록하고, 서버에 알리고, 지우는지 */
private fun desk(c: Checks) {
    fun server(json: String) = PushServer.parse(JsonParser.parseString(json) as? JsonObject)
    val fresh = server("""{"project":"p1","sender":"12","app":"1:12:android:a","key":"AIza"}""")
    fun mine(fid: String, whisper: Boolean, death: Boolean) = server("""{"project":"p1","sender":"12","app":"1:12:android:a","key":"AIza","mine":{"fid":"$fid","whisper":$whisper,"death":$death}}""")
    c.check("서버의 값 읽기", fresh?.let { it.project == "p1" && it.sender == "12" && it.app == "1:12:android:a" && it.key == "AIza" && it.mine == null } == true && mine("f1", true, false)?.mine == PushServer.Mine("f1", true, false))
    c.check("없거나 모자란 값이면 아직 켜지 않은 서버", listOf("null", "{}", """{"project":"p1","app":"a","sender":"1"}""", """{"project":"","app":"a","sender":"1","key":"k"}""").all { server(it) == null })
    val table = listOf(
        Triple("서버가 아직 켜지 않음 → 아무것도", PushDesk.next(null, "f1", true, true, true), PushDesk.Do.NOTHING),
        Triple("처음 → 구글에 등록", PushDesk.next(fresh, null, true, true, true), PushDesk.Do.REGISTER),
        Triple("번호가 있는데 서버가 모름 → 알림", PushDesk.next(fresh, "f1", true, true, false), PushDesk.Do.UPLOAD),
        Triple("서버가 아는 것과 같음 → 아무것도", PushDesk.next(mine("f1", true, false), "f1", true, true, false), PushDesk.Do.NOTHING),
        Triple("번호가 바뀜 → 알림", PushDesk.next(mine("f0", true, true), "f1", true, true, true), PushDesk.Do.UPLOAD),
        Triple("귓말 스위치만 바뀜 → 알림", PushDesk.next(mine("f1", true, true), "f1", true, false, true), PushDesk.Do.UPLOAD),
        Triple("사망 스위치만 바뀜 → 알림", PushDesk.next(mine("f1", true, true), "f1", true, true, false), PushDesk.Do.UPLOAD),
        Triple("둘 다 끔 → 지움", PushDesk.next(mine("f1", true, true), "f1", true, false, false), PushDesk.Do.FORGET),
        Triple("둘 다 끔, 서버도 모름 → 아무것도 (구글에 등록하지 않음)", PushDesk.next(fresh, null, true, false, false), PushDesk.Do.NOTHING),
        Triple("앱을 켜고 처음 → 서버가 아는 것과 같아도 구글에 한 번 (구글이 등록을 지웠을 수 있다)", PushDesk.next(mine("f1", true, false), "f1", false, true, false), PushDesk.Do.REGISTER),
        Triple("… 둘 다 꺼 두었으면 안 함", PushDesk.next(fresh, "f1", false, false, false), PushDesk.Do.NOTHING),
        Triple("… 서버가 아직 켜지 않았으면 안 함", PushDesk.next(null, "f1", false, true, true), PushDesk.Do.NOTHING),
        Triple("서버는 아는데 이 폰이 번호를 잃음 → 다시 등록", PushDesk.next(mine("f1", true, true), null, true, true, true), PushDesk.Do.REGISTER),
    )
    for ((name, got, want) in table) c.check(name + if (got == want) "" else " ($got)", got == want)
}

/** 구글 흉내: 열쇠(JWT)를 받아 접근 열쇠를 주고, 보내 달라는 것을 적어 둔다 */
internal class FakeGoogle {
    class Sent(val project: String, val auth: String?, val body: JsonObject) {
        val message: JsonObject get() = body.getAsJsonObject("message")
        val fid: String get() = message.get("fid").asString
        fun note(key: String): PushNote? = PushBox.open(message.getAsJsonObject("data").get("e").asString, key)
    }

    val pair: KeyPair = KeyPairGenerator.getInstance("RSA").also { it.initialize(2048) }.generateKeyPair()
    val sent = CopyOnWriteArrayList<Sent>()
    val claims = CopyOnWriteArrayList<JsonObject>()
    /** 다음 보내기들이 받을 답 (상태, 오류 이름). 비었으면 성공 */
    val answers = ConcurrentLinkedQueue<Pair<Int, String>>()
    /** 이 fid 는 늘 이렇게 거절 */
    @Volatile var gone: String? = null
    @Volatile var refuseKey = false
    @Volatile var apiOff = false
    @Volatile var tokens = 0
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    val url = "http://127.0.0.1:${server.address.port}"

    init {
        server.executor = Executors.newFixedThreadPool(4) { r -> Thread(r, "fake-google").apply { isDaemon = true } }
        server.createContext("/") { ex ->
            val text = String(ex.requestBody.readAllBytes(), Charsets.UTF_8)
            val path = ex.requestURI.path
            val (status, answer) = try {
                if (path == "/token") token(text) else send(path, ex.requestHeaders.getFirst("Authorization"), text)
            } catch (t: Throwable) {
                500 to jsonOf("error" to "가짜 서버 오류: $t")
            }
            val b = answer.toString().toByteArray()
            ex.sendResponseHeaders(status, b.size.toLong())
            ex.responseBody.use { it.write(b) }
        }
        server.start()
    }

    fun stop() = server.stop(0)

    private fun token(form: String): Pair<Int, JsonObject> {
        val q = form.split('&').associate { p -> p.substringBefore('=') to URLDecoder.decode(p.substringAfter('='), "UTF-8") }
        val (h, p, s) = q.getValue("assertion").split('.')
        val dec = Base64.getUrlDecoder()
        val good = Signature.getInstance("SHA256withRSA").run { initVerify(pair.public); update("$h.$p".toByteArray()); verify(dec.decode(s)) }
        if (refuseKey || !good || q["grant_type"] != "urn:ietf:params:oauth:grant-type:jwt-bearer") return 400 to jsonOf("error" to "invalid_grant", "error_description" to "Invalid JWT Signature.")
        claims += JsonParser.parseString(String(dec.decode(p))).asJsonObject
        return 200 to jsonOf("access_token" to "at-${++tokens}", "expires_in" to 3599, "token_type" to "Bearer")
    }

    private fun send(path: String, auth: String?, text: String): Pair<Int, JsonObject> {
        fun no(status: Int, name: String, code: String? = null) = status to jsonOf("error" to jsonOf("code" to status, "message" to "가짜: $name", "status" to name,
            "details" to code?.let { JsonParser.parseString("""[{"@type":"type.googleapis.com/google.firebase.fcm.v1.FcmError","errorCode":"$it"}]""") }))
        val o = JsonParser.parseString(text).asJsonObject
        if (apiOff) return no(403, "PERMISSION_DENIED")
        // 열쇠를 넣을 때의 확인은 보내지 않는 시늉 (없는 fid 라 "없다"가 정답)
        if (o.get("validate_only")?.asBoolean == true) return no(404, "NOT_FOUND", "UNREGISTERED")
        val s = Sent(Regex("/v1/projects/([^/]+)/messages:send").matchEntire(path)!!.groupValues[1], auth, o)
        sent += s
        if (s.fid == gone) return no(404, "NOT_FOUND", "UNREGISTERED")
        val a = answers.poll() ?: return 200 to jsonOf("name" to "projects/x/messages/1")
        return no(a.first, a.second, a.second.takeIf { a.first == 403 || a.first == 404 })
    }

    fun service(project: String = "jamsu-test", pem: String = Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(pair.private.encoded)): String = jsonOf(
        "type" to "service_account", "project_id" to project, "private_key_id" to "kid1", "private_key" to "-----BEGIN PRIVATE KEY-----\n$pem\n-----END PRIVATE KEY-----\n",
        "client_email" to "firebase-adminsdk@$project.iam.gserviceaccount.com", "token_uri" to "https://oauth2.googleapis.com/token",
    ).toString()

    fun app(project: String = "jamsu-test", pkg: String = "kr.jamsuham.app"): String = """{"project_info":{"project_number":"123456789012","project_id":"$project"},
        "client":[{"client_info":{"mobilesdk_app_id":"1:123456789012:android:aaaa","android_client_info":{"package_name":"com.example.other"}},"api_key":[{"current_key":"AIzaOther"}]},
        {"client_info":{"mobilesdk_app_id":"1:123456789012:android:bbbb","android_client_info":{"package_name":"$pkg"}},"api_key":[{"current_key":"AIzaTestKey"}]}]}"""
}

private fun LinkRig.pushScenario(c: Checks, google: FakeGoogle) {
    val (app, base, runner) = launch("push", extra = "admins=${offlineId("Boss")}\n")
    val boss = user(base, "Boss")
    val web = user(base, "Diver")
    fun phone(br: WebBrowser, name: String) = FakePhone(br.base, token(br, jsonOf("client" to "app", "device" to name)))
    val a = phone(web, "Phone A")
    val b = phone(web, "Phone B")
    val game = game(web)
    fun hello(p: FakeDevice): JsonObject = p.let { it.listen(all = true); it.last("hello")!!.also { _ -> p.hang() } }
    fun keys(google1: String, service: String, br: WebBrowser = boss) = br.call("PUT", "admin/push", jsonOf("google" to google1, "service" to service))

    // ------------------------------------------------------------ 주인이 구글의 두 파일을 넣는다
    c.check("열쇠가 없으면: 앱에 아무것도 알리지 않음, 주인에게는 아직", !hello(a).has("push") && flag(boss.call("GET", "admin/push"), "set") == false)
    val staff = user(base, "Helper")
    boss.call("POST", "admin/staff", jsonOf("member" to staff.call("GET", "me").json!!.getAsJsonObject("member").get("id").asString))
    c.check("관리자·회원은 못 봄 (${staff.call("GET", "admin/push").status}, ${web.call("GET", "admin/push").status})",
        errorOf(staff.call("GET", "admin/push")) == "owner_only" && web.call("PUT", "admin/push", jsonOf("google" to google.app(), "service" to google.service())).status == 403)
    fun why(google1: String, service: String) = keys(google1, service).let { if (it.status == 400) it.json!!.get("message").asString else "${it.status}" }
    c.check("틀린 파일마다 까닭", "google-services.json" in why("{}", google.service()) && "google-services.json" in why("글", google.service()) &&
        "kr.jamsuham.app" in why(google.app(pkg = "com.example.a"), google.service()) && "서비스 계정" in why(google.app(), "{}") && "서비스 계정" in why(google.app(), google.app()) &&
        "서로 다릅니다" in why(google.app("other"), google.service()) && "열쇠" in why(google.app(), google.service(pem = "AAAA")))
    google.refuseKey = true
    c.check("구글이 열쇠를 받아 주지 않으면 저장하지 않음 (${why(google.app(), google.service())})", "구글" in why(google.app(), google.service()) && flag(boss.call("GET", "admin/push"), "set") == false)
    google.refuseKey = false
    google.apiOff = true
    c.check("푸시 기능이 꺼진 프로젝트도 (${why(google.app(), google.service())})", "구글" in why(google.app(), google.service()) && flag(boss.call("GET", "admin/push"), "set") == false)
    google.apiOff = false
    val saved = keys(google.app(), google.service())
    val file = File(app.config.dataDir, "push.json")
    c.check("맞는 두 파일이면 바로 켜짐", flag(saved, "set") == true && saved.json!!.get("project").asString == "jamsu-test" && google.sent.isEmpty())
    c.check("저장한 파일에 열쇠가 그대로 보이지 않음", file.isFile && listOf("PRIVATE", "gserviceaccount", "AIza").none { it in file.readText() })
    c.check("구글에 낸 열쇠: 보낸 이·쓰임·한 시간", google.claims.last().let { it.get("iss").asString.startsWith("firebase-adminsdk@") && it.get("scope").asString == "https://www.googleapis.com/auth/firebase.messaging" &&
        it.get("aud").asString == "https://oauth2.googleapis.com/token" && it.get("exp").asLong - it.get("iat").asLong == 3600L })

    fun page(name: String) = java.net.URL("$base/$name").readText()
    c.check("방침과 탈퇴 안내에 적혀 있음", listOf("privacy-ko.html", "privacy-en.html").all { page(it).split("Firebase Cloud Messaging").size >= 3 } && "알림 번호" in page("delete-account.html"))

    // ------------------------------------------------------------ 폰의 등록
    val push = hello(a).getAsJsonObject("push")
    c.check("앱에 구글의 값(비밀 아님)과 내 등록(아직 없음)을 알림 ($push)", push.get("project").asString == "jamsu-test" && push.get("app").asString == "1:123456789012:android:bbbb" &&
        push.get("key").asString == "AIzaTestKey" && push.get("sender").asString == "123456789012" && !push.has("mine"))
    val webHello = WebBrowser(base).let { _ -> FakePhone(base, web.cookies.values.first()).also { it.listen(all = true) } }
    c.check("웹 화면에는 알리지 않음", webHello.last("hello")?.has("push") == false)
    webHello.hang()
    val keyA = PushBox.newKey(); val keyB = PushBox.newKey()
    fun reg(p: FakeDevice, fid: String, key: String, whisper: Boolean = true, death: Boolean = true) = p.call("POST", "push", jsonOf("fid" to fid, "key" to key, "whisper" to whisper, "death" to death))
    c.check("모양이 틀린 등록은 받지 않음", listOf(reg(a, "", keyA), reg(a, "빈 칸 있음", keyA), reg(a, "f".repeat(400), keyA), reg(a, "fidA_0123456789", "짧음"), a.call("POST", "push", jsonOf("fid" to "fidA_0123456789"))).all { it.status == 400 })
    c.check("게임과 웹은 등록할 수 없음", errorOf(reg(game, "fidG_0123456789", keyA)) == "not_allowed" && web.call("POST", "push", jsonOf("fid" to "fidW_0123456789", "key" to keyA, "whisper" to true, "death" to true)).status == 403)
    val fidA = "fidA_0123456789"; val fidB = "fidB_0123456789"
    c.check("등록", reg(a, fidA, keyA).status == 200 && reg(b, fidB, keyB).status == 200)
    c.check("다음 연결에서 내 등록을 알려 줌 (열쇠는 빼고)", hello(a).getAsJsonObject("push").getAsJsonObject("mine").let { it.get("fid").asString == fidA && it.get("whisper").asBoolean && it.get("death").asBoolean && !it.has("key") })

    // ------------------------------------------------------------ 귓말
    put(web, "s1", "a.example.org", offlineId("Diver"))
    fun run() = runner.runs.last()
    fun chat(text: String) = run().events.onLine(LogLine(System.currentTimeMillis(), LogLine.Kind.CHAT, ChatText.of(text)))
    fun got(n: Int, ms: Long = 2000): List<FakeGoogle.Sent> { waitFor(ms) { google.sent.size >= n }; Thread.sleep(150); return google.sent.toList() }
    fun clear() { google.sent.clear() }
    start(web, "s1"); run().online()
    chat("[Steve -> 나] 비밀글자 안녕")
    got(2).let { s ->
        c.check("웹에서 켠 잠수(들어온 폰 없음): 등록한 폰 모두 (${s.map { it.fid }})", s.map { it.fid }.toSet() == setOf(fidA, fidB) && s.size == 2)
        val n = s.first { it.fid == fidA }.note(keyA)
        c.check("폰의 열쇠로만 풀림: 보낸 사람·글·서버 ($n)", n?.kind == "whisper" && n.from == "Steve" && n.text == "비밀글자 안녕" && n.sid == "s1" && n.server == "이름 s1" && s.first { it.fid == fidA }.note(keyB) == null)
        val m = s.first().message
        c.check("급함·하루·내용은 잠근 것 하나뿐 (${m.getAsJsonObject("android")})", m.getAsJsonObject("android").let { it.get("priority").asString == "HIGH" && it.get("ttl").asString == "86400s" } && m.getAsJsonObject("data").keySet() == setOf("e") && !m.has("notification") &&
            s.first().project == "jamsu-test" && s.first().auth == "Bearer at-${google.tokens}")
    }
    clear()
    val before = google.tokens
    chat("Steve » 나 밥먹음"); chat("[나 -> Steve] 응"); chat("<Steve> 안녕"); run().events.onLine(LogLine(1, LogLine.Kind.SYSTEM, ChatText.of("[Steve -> 나] 안내 줄")))
    c.check("여느 채팅·내가 보낸 것·안내 줄은 아님", got(1, 400).isEmpty())
    web.call("POST", "blocks", jsonOf("name" to "Pest"))
    chat("[Pest -> 나] 광고"); chat("[●] [ 별명(Pest) -> me ] : 광고"); chat("<귓속말> Pest → 나: 광고"); chat("<귓속말> 별명(Pest) → 나: 광고") // 맨 뒤의 것은 채팅에서 쓴 사람을 못 알아보는 모양 (ChatAuthor)
    c.check("차단한 사람의 것도 아님", got(1, 400).isEmpty())
    chat("[Steve -> 나] 또")
    c.check("접근 열쇠는 한 번 받아 계속 씀", got(2).size == 2 && google.tokens == before)
    clear()
    reg(b, fidB, keyB, whisper = false)
    chat("[Steve -> 나] 하나만")
    c.check("귓말을 끈 폰에는 안 감", got(2, 500).map { it.fid } == listOf(fidA))
    clear()
    run().events.onDeath(DeathInfo(7, "좀비", null, null, null))
    got(2).let { s -> c.check("사망은 사망을 켠 폰에 (${s.map { it.fid }})", s.map { it.fid }.toSet() == setOf(fidA, fidB) && s.first { it.fid == fidB }.note(keyB).let { it?.kind == "death" && it.death?.killer == "좀비" }) }
    clear()
    reg(b, fidB, keyB)
    // 폰이 들어와 있으면 그 폰만 (나간 폰은 울리지 않는다)
    a.call("POST", "servers/s1/start")
    chat("[Steve -> 나] 들어온 폰만")
    c.check("들어와 있는 폰이 있으면 그 폰만", got(2, 500).map { it.fid } == listOf(fidA))
    clear()
    b.call("POST", "servers/s1/start"); a.call("POST", "servers/s1/leave")
    chat("[Steve -> 나] 나간 폰은")
    c.check("나가기를 누른 폰에는 안 감", got(2, 500).map { it.fid } == listOf(fidB))
    clear()

    // ------------------------------------------------------------ 구글의 거절
    google.answers += 503 to "UNAVAILABLE"
    chat("[Steve -> 나] 다시")
    c.check("503 이면 조금 뒤 다시 (${google.sent.size})", got(2, 4000).let { it.size == 2 && it.map { s -> s.note(keyB)?.text } == listOf("다시", "다시") })
    clear()
    google.answers += 401 to "UNAUTHENTICATED"
    val t1 = google.tokens
    chat("[Steve -> 나] 열쇠")
    c.check("401 이면 접근 열쇠를 새로 받아 다시", got(2, 4000).size == 2 && google.tokens == t1 + 1)
    clear()
    google.gone = fidB
    chat("[Steve -> 나] 없음"); got(1)
    clear()
    chat("[Steve -> 나] 없음 2")
    c.check("404(앱을 지운 폰)면 등록을 지우고 더 보내지 않음", got(1, 500).isEmpty() && !hello(b).getAsJsonObject("push").has("mine"))
    google.gone = null
    reg(b, fidB, keyB)

    // ------------------------------------------------------------ 도배
    val noisy = user(base, "Noisy")
    val loud = phone(noisy, "Loud"); val quiet = phone(noisy, "Quiet")
    reg(loud, "fidL_0123456789", PushBox.newKey()); reg(quiet, "fidQ_0123456789", PushBox.newKey())
    put(noisy, "n1", "c.example.org", offlineId("Noisy"))
    start(noisy, "n1"); run().online()
    clear()
    repeat(60) { chat("[Steve -> 나] 도배 $it") }
    got(60, 1200).let { s -> c.check("이어서 60번 오면 폰마다 스무 번까지만 (${s.size})", s.size in 40..42 && s.count { it.fid == "fidL_0123456789" } in 20..21) }
    clear()
    run().events.onDeath(DeathInfo(8, "좀비", null, null, null))
    c.check("귓말 도배 중에도 사망 알림은 감", got(2).let { s -> s.size == 2 && s.all { it.message.toString().isNotEmpty() } })
    c.check("남의 도배가 다른 회원의 알림을 막지 않음", runner.runs.first { it.req.uuid == offlineId("Diver") && it.stops == 0 }.let { r ->
        clear(); r.events.onLine(LogLine(1, LogLine.Kind.CHAT, ChatText.of("[Steve -> 나] 나는 조용히"))); got(1).isNotEmpty() })
    clear()

    // ------------------------------------------------------------ 시험 알림·끄기·로그아웃
    val other = user(base, "Other")
    val d = phone(other, "Phone D"); val keyD = PushBox.newKey(); val fidD = "fidD_0123456789"
    c.check("등록하기 전에는 시험 알림을 못 보냄 (${errorOf(d.call("POST", "push/test"))})", errorOf(d.call("POST", "push/test")) == "not_registered")
    reg(d, fidD, keyD, whisper = false, death = false)
    c.check("시험 알림은 부른 폰에만, 스위치와 상관없이", d.call("POST", "push/test").status == 200 && got(1).let { s -> s.map { it.fid } == listOf(fidD) && s[0].note(keyD)?.kind == "test" })
    clear()
    google.answers += 403 to "SENDER_ID_MISMATCH"
    c.check("시험이 안 되면 까닭을 답함 (${d.call("POST", "push/test").let { "${it.status} ${errorOf(it)}" }})", !hello(d).getAsJsonObject("push").has("mine"))
    reg(d, fidD, keyD)
    clear()
    // 같은 폰(fid)이 다른 회원으로 다시 연결하면 앞의 등록은 지워진다
    val e = phone(other, "Phone D again")
    reg(e, fidD, keyD)
    c.check("한 폰은 한 곳에만 등록", !hello(d).getAsJsonObject("push").has("mine") && hello(e).getAsJsonObject("push").has("mine"))
    c.check("끄면 지워짐", e.call("DELETE", "push").status == 200 && !hello(e).getAsJsonObject("push").has("mine"))
    Thread.sleep(200)
    web.call("POST", "servers/s1/stop"); start(web, "s1"); run().online()
    val third = user(base, "Third")
    put(third, "t1", "b.example.org", offlineId("Third"))
    val p1 = phone(third, "P1"); val p2 = phone(third, "P2"); val p3 = phone(third, "P3")
    val ks = List(3) { PushBox.newKey() }; val fs = listOf("fid1_0123456789", "fid2_0123456789", "fid3_0123456789")
    listOf(p1, p2, p3).forEachIndexed { i, p -> reg(p, fs[i], ks[i]) }
    start(third, "t1"); run().online()
    p1.call("POST", "logout")
    third.call("POST", "devices/" + devices(third).first { "P2" in it.get("label").asString }.get("id").asString + "/revoke")
    clear()
    chat("[Steve -> 나] 남은 폰")
    c.check("로그아웃한 폰·내보낸 폰에는 안 감", got(2, 500).map { it.fid } == listOf(fs[2]))

    // ------------------------------------------------------------ 앱이 쓰는 통신 그대로
    val p4 = phone(third, "P4"); val cc = CloudClient(base, p4.token); val k4 = PushBox.newKey()
    fun told() = PushServer.parse(hello(p4).getAsJsonObject("push"))
    c.check("앱의 통신: 등록 → 서버가 아는 값 → 시험 → 지움", PushDesk.next(told(), "fid4_0123456789", true, true, false) == PushDesk.Do.UPLOAD && cc.push("fid4_0123456789", k4, true, false).let { true } &&
        PushDesk.next(told(), "fid4_0123456789", true, true, false) == PushDesk.Do.NOTHING && google.sent.clear().let { true } && cc.pushTest().let { true } && got(1).single().note(k4)?.kind == "test" &&
        PushDesk.next(told(), "fid4_0123456789", true, false, false) == PushDesk.Do.FORGET && cc.pushOff().let { true } && told()?.mine == null)
    c.check("앱의 통신: 시험이 안 되면 까닭", try { cc.pushTest(); false } catch (e: CloudException) { e.code == "not_registered" })

    // ------------------------------------------------------------ 다시 켜도, 빼면
    clear()
    val cfg = app.config
    app.stop()
    val again = kr.jamsuham.cloud.CloudApp(cfg).also { it.scheduler.add(FakeRunner("x")); it.start() }
    apps += again
    c.check("다시 켜도 열쇠와 등록이 그대로", hello(p3).getAsJsonObject("push").let { it.get("project").asString == "jamsu-test" && it.getAsJsonObject("mine").get("fid").asString == fs[2] })
    c.check("빼면 앱에 더 알리지 않음", boss.call("DELETE", "admin/push").status == 200 && !hello(p3).has("push") && !file.exists() && errorOf(p3.call("POST", "push/test")) == "push_off")
}
