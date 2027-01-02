package kr.jamsuham.cloud

import com.google.gson.JsonArray
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kr.jamsuham.core.cloud.Wire
import kr.jamsuham.core.cloud.arr
import kr.jamsuham.core.cloud.bool
import kr.jamsuham.core.cloud.int
import kr.jamsuham.core.cloud.npcId
import kr.jamsuham.core.cloud.windowPress
import kr.jamsuham.core.cloud.str
import kr.jamsuham.core.cloud.tapePiece
import kr.jamsuham.core.cloud.tapeSpot
import kr.jamsuham.core.text.CommandPrivacy
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** 요청을 이 응답으로 끝낸다 */
class ApiError(val status: Int, val code: String, message: String, val extra: JsonObject? = null) : Exception(message)

/**
 * 로그인한 요청: 기기(토큰)와 그 회원. [account] = 그 기기가 로그인할 때 쓴 계정이 아직 이 회원 것이면 그것, 아니면 회원의 첫 계정
 */
data class Who(val token: TokenRec, val member: MemberRec, val account: AccountRec?, val viaCookie: Boolean)

/**
 * 웹 화면(정적 파일)과 API, 실시간 이벤트(SSE)를 내보내는 HTTP 서버.
 * 인증: 웹은 쿠키(자바스크립트가 읽을 수 없음), 앱은 Authorization: Bearer 토큰.
 */
class HttpApi(app: CloudApp) {
    // 경로 묶음마다 파일을 나눈다 (HttpLogin.kt …): 그 파일들의 확장 함수가 아래 부품·도우미를 쓴다
    internal val config = app.config
    internal val store = app.store
    internal val auth = app.auth
    internal val sessions = app.sessions
    internal val roles = app.sessions.roles
    internal val members = app.members
    internal val redirect = app.redirect
    internal val site = app.site
    internal val license = app.license
    internal val deposits = app.deposits
    internal val feedback = app.feedback
    internal val push = app.push
    private val packs = app.packs
    internal val linkCodes = LinkCodes()
    private lateinit var server: HttpServer
    private val limiter = RateLimiter()
    /** 열려 있는 실시간 연결들 (연결 → 그 연결을 강제로 닫는 방법) */
    private val streams = ConcurrentHashMap<Subscriber, HttpExchange>()
    private val sweeper = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "http-sweeper").apply { isDaemon = true } }

    fun start() {
        // 응답이 조금씩 나가는 실시간 연결이 바로바로 전달되게
        System.setProperty("sun.net.httpserver.nodelay", "true")
        // 요청을 아주 천천히 보내며 연결을 붙잡는 공격을 줄인다 (응답 시간 제한은 실시간 연결 때문에 두지 않는다)
        if (System.getProperty("sun.net.httpserver.maxReqTime") == null) System.setProperty("sun.net.httpserver.maxReqTime", "30")
        server = HttpServer.create(InetSocketAddress(config.bind, config.port), 200)
        // 실시간 연결 하나가 스레드 하나를 쓴다
        server.executor = ThreadPoolExecutor(8, 600, 60, TimeUnit.SECONDS, SynchronousQueue()) { r ->
            Thread(r, "http").apply { isDaemon = true }
        }
        server.createContext("/") { ex -> handle(ex) }
        server.start()
        // 끊기로 했는데 3초가 지나도 안 끝난 실시간 연결은 소켓을 닫아 버린다.
        // (받는 쪽이 읽지 않으면 내보내는 스레드가 쓰기에서 멈춰 있어서, 닫아 주지 않으면 스레드가 계속 묶여 있다)
        sweeper.scheduleWithFixedDelay({
            try {
                val now = System.currentTimeMillis()
                for ((sub, ex) in streams) {
                    if (sub.closed && now - sub.closedAt > 3000) {
                        streams.remove(sub)
                        try {
                            ex.close()
                        } catch (_: Throwable) {
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }, 2, 2, TimeUnit.SECONDS)
    }

    fun stop() {
        sweeper.shutdownNow()
        try {
            server.stop(0)
        } catch (_: Throwable) {
        }
    }

    // ------------------------------------------------------------ 공통

    private fun handle(ex: HttpExchange) {
        try {
            val path = ex.requestURI.path ?: "/"
            ex.responseHeaders.apply {
                set("X-Content-Type-Options", "nosniff")
                set("X-Frame-Options", "DENY")
                set("Referrer-Policy", "no-referrer")
                set("Content-Security-Policy", "default-src 'self'; img-src 'self' data: https://textures.minecraft.net; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'")
            }
            if (path.startsWith("/api/")) api(ex, segments(ex)) else static(ex, path)
        } catch (e: ApiError) {
            val o = jsonOf("error" to e.code, "message" to e.message)
            e.extra?.entrySet()?.forEach { (k, v) -> o.add(k, v) }
            send(ex, e.status, o)
        } catch (e: IOException) {
            // 응답을 보내기 전이면 우리 쪽 오류 (디스크에 못 씀 등) → 500 으로 알린다. 보낸 뒤라면 상대가 연결을 끊은 것
            if (ex.responseCode == -1) serverError(ex, e)
        } catch (t: Throwable) {
            serverError(ex, t)
        } finally {
            ex.close()
        }
    }

    /**
     * 처리하다 난 오류: 서버 기록에 남기고 500 으로 답한다 (보내지 못하면 그냥 닫는다).
     * 기록에는 요청 방식과 경로 모양만 — 주소에 키가 든 경로가 있고 (admin/keys/<키>/revoke), 오류 글에는 요청 내용이 들어갈 수 있다.
     */
    private fun serverError(ex: HttpExchange, t: Throwable) {
        Log.w("요청 처리 오류 ${ex.requestMethod} ${routeForLog(ex.requestURI.path ?: "/")} (${errorForLog(t)})")
        try {
            send(ex, 500, jsonOf("error" to "server_error", "message" to "서버 오류가 났습니다"))
        } catch (_: Throwable) {
        }
    }

    /** 오류 종류와 그것이 난 우리 코드의 자리. 글은 입출력 오류(파일 경로 등)일 때만 붙인다 */
    private fun errorForLog(t: Throwable): String {
        val at = t.stackTrace.firstOrNull { it.className.startsWith("kr.jamsuham.") }?.let { " ${it.fileName}:${it.lineNumber}" } ?: ""
        val msg = if (t is IOException && t.message != null) ": ${t.message}" else ""
        return t.javaClass.simpleName + msg + at
    }

    internal fun send(ex: HttpExchange, status: Int, body: JsonObject) {
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
        ex.responseHeaders.set("Content-Type", "application/json; charset=utf-8")
        ex.responseHeaders.set("Cache-Control", "no-store")
        ex.sendResponseHeaders(status, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    internal fun ok(ex: HttpExchange, vararg pairs: Pair<String, Any?>) = send(ex, 200, jsonOf("ok" to true, *pairs))

    /** 하루치 채팅 기록을 받고 있는 회원 — 한 번에 하나씩 (느리게 읽는 받기 하나가 일꾼 스레드 하나를 붙잡는다) */
    private val logDownloads = ConcurrentHashMap.newKeySet<String>()

    /** 서버 전체에서 동시에 보내는 하루치 채팅 기록 수 */
    private val logDownloadSlots = Semaphore(MAX_LOG_DOWNLOADS)

    /**
     * 하루치 채팅 기록을 글 그대로(text/plain) 흘려 보낸다 — 10MB 를 문자열·JSON 으로 다시 만들지 않는다 (3.3.0 검토 I3).
     * 길이는 잠금 안에서 정하고([ChatLogs.openDay]) 파일은 잠금 밖에서 그만큼만 읽는다 (그사이 덧붙은 줄은 다음에)
     */
    private fun sendDayLog(ex: HttpExchange, memberId: String, id: String, date: String) {
        if (!logDownloads.add(memberId)) throw ApiError(429, "busy", "다른 채팅 기록을 받는 중입니다. 끝난 뒤 다시 해 주세요")
        try {
            if (!logDownloadSlots.tryAcquire()) throw ApiError(429, "busy", "채팅 기록을 받는 사람이 많습니다. 잠시 뒤 다시 해 주세요")
            try {
                val (file, length) = sessions.chatLogs.openDay(memberId, id, date) ?: throw ApiError(404, "not_found", "그날의 채팅 기록이 없습니다")
                ex.responseHeaders.set("Content-Type", "text/plain; charset=utf-8")
                ex.responseHeaders.set("Cache-Control", "no-store")
                ex.sendResponseHeaders(200, if (length == 0L) -1 else length)
                ex.responseBody.use { out ->
                    file.inputStream().use { input ->
                        val buf = ByteArray(64 * 1024)
                        var left = length
                        while (left > 0) {
                            val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                            if (n < 0) break
                            out.write(buf, 0, n)
                            left -= n
                        }
                    }
                }
            } finally {
                logDownloadSlots.release()
            }
        } finally {
            logDownloads.remove(memberId)
        }
    }

    /** 200 + [body]. 요청이 gzip 을 받는다고 하면(Accept-Encoding) 줄여서 보낸다 — 지도 격자처럼 큰 응답용 */
    private fun sendGzip(ex: HttpExchange, body: JsonObject) {
        val accepts = ex.requestHeaders["Accept-Encoding"].orEmpty().any { h -> h.split(',').any { it.substringBefore(';').trim().equals("gzip", ignoreCase = true) } }
        if (!accepts) return send(ex, 200, body)
        val raw = body.toString().toByteArray(Charsets.UTF_8)
        val bytes = java.io.ByteArrayOutputStream(raw.size / 4 + 64).also { out -> java.util.zip.GZIPOutputStream(out).use { it.write(raw) } }.toByteArray()
        ex.responseHeaders.set("Content-Type", "application/json; charset=utf-8")
        ex.responseHeaders.set("Cache-Control", "no-store")
        ex.responseHeaders.set("Content-Encoding", "gzip")
        ex.responseHeaders.set("Vary", "Accept-Encoding")
        ex.sendResponseHeaders(200, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    /** 요청 본문(JSON 객체). 64KB 넘으면 거절 ([max] 로 바꿀 수 있음) */
    internal fun body(ex: HttpExchange, max: Int = 65_536): JsonObject {
        val bytes = ex.requestBody.readNBytes(max + 1)
        if (bytes.size > max) throw ApiError(413, "too_large", "요청이 너무 큽니다")
        if (bytes.isEmpty()) return JsonObject()
        return try {
            JsonParser.parseString(String(bytes, Charsets.UTF_8)).asJsonObject
        } catch (_: Exception) {
            throw ApiError(400, "bad_json", "요청 형식이 올바르지 않습니다")
        }
    }

    /**
     * 요청한 쪽을 묶는 이름 (요청 횟수 제한용). 앞에 프록시가 있으면 설정한 헤더 하나에서만 읽는다.
     * IP 모양이 아닌 값은 버리고(접속자가 아무 글자나 넣어 보낼 수 있다), IPv6 는 앞 64비트로 묶는다
     * (IPv6 사용자는 주소를 수없이 바꿀 수 있어서 주소 하나하나로 세면 제한이 소용없다).
     */
    internal fun clientIp(ex: HttpExchange): String {
        val remote = ex.remoteAddress.address
        if (config.trustProxy && remote != null && (remote.isLoopbackAddress || remote.isSiteLocalAddress)) {
            val raw = when (config.clientIpHeader.lowercase()) {
                "cf-connecting-ip" -> ex.requestHeaders.getFirst("CF-Connecting-IP")
                // 프록시는 자기가 본 주소를 맨 뒤에 붙인다. 앞쪽은 접속자가 적어 보낸 것일 수 있다
                "x-forwarded-for" -> ex.requestHeaders["X-Forwarded-For"]?.lastOrNull()?.split(',')?.lastOrNull()
                else -> null
            }?.trim()
            if (raw != null) bucket(raw)?.let { return it }
        }
        return remote?.let { bucket(it.hostAddress) } ?: "?"
    }

    private val IPV4 = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")
    private val IPV6 = Regex("^[0-9A-Fa-f:.]{2,45}$")

    private fun bucket(ip: String): String? {
        val v = ip.substringBefore('%')
        if (IPV4.matches(v)) return v
        if (!v.contains(':') || !IPV6.matches(v)) return null
        return try {
            // 글자 그대로의 IP 는 DNS 를 묻지 않고 바로 해석된다
            val b = java.net.InetAddress.getByName(v).address
            if (b.size == 4) b.joinToString(".") { (it.toInt() and 0xFF).toString() }
            else b.take(8).joinToString("") { "%02x".format(it) } + "::/64"
        } catch (_: Exception) {
            null
        }
    }

    internal fun isHttps(ex: HttpExchange): Boolean =
        config.trustProxy && ex.requestHeaders.getFirst("X-Forwarded-Proto")?.equals("https", ignoreCase = true) == true

    internal fun cookie(ex: HttpExchange, name: String): String? {
        for (h in ex.requestHeaders["Cookie"] ?: emptyList()) {
            for (part in h.split(';')) {
                val i = part.indexOf('=')
                if (i > 0 && part.substring(0, i).trim() == name) return part.substring(i + 1).trim()
            }
        }
        return null
    }

    internal fun setCookie(ex: HttpExchange, token: String?) {
        val secure = if (isHttps(ex)) "; Secure" else ""
        val v = if (token != null) "$COOKIE=$token; Max-Age=${90 * 86400}" else "$COOKIE=; Max-Age=0"
        ex.responseHeaders.add("Set-Cookie", "$v; Path=/; HttpOnly; SameSite=Strict$secure")
    }

    /** 주소의 /api/ 뒤를 / 로 나눈 것 */
    private fun segments(ex: HttpExchange): List<String> = (ex.requestURI.path ?: "/").removePrefix("/api/").trim('/').split('/')

    /** 로그인한 요청인지 확인한다. 아니면 401. 게임(모드)·앱의 토큰이면 적어 둔 경로만([gameMay]·[appMay]), 아니면 403 */
    internal fun who(ex: HttpExchange): Who {
        val bearer = ex.requestHeaders.getFirst("Authorization")?.takeIf { it.startsWith("Bearer ") }?.substring(7)?.trim()
        val raw = bearer ?: cookie(ex, COOKIE) ?: throw ApiError(401, "login_required", "로그인이 필요합니다")
        val token = store.findToken(raw) ?: throw ApiError(401, "login_required", "로그인이 만료됐습니다. 다시 로그인해 주세요")
        val member = token.memberId?.let { store.member(it) } ?: throw ApiError(401, "login_required", "회원을 찾을 수 없습니다. 다시 로그인해 주세요")
        val acc = store.account(token.uuid)
        // 시험용(닉네임) 계정으로 로그인한 기기는 시험 모드로 켰을 때만 쓸 수 있다
        if (acc?.dev == true && !config.devLogin) throw ApiError(401, "login_required", "쓸 수 없는 계정입니다")
        if (token.kind == "game" && !gameMay(ex.requestMethod, segments(ex), queryOf(ex), sessions.opsOf(token.hash, member))) {
            throw ApiError(403, "not_allowed", "게임에서는 쓸 수 없는 기능입니다")
        }
        if (token.kind == "app" && !appMay(ex.requestMethod, segments(ex))) throw ApiError(403, "not_allowed", "앱에서는 쓸 수 없는 기능입니다. 웹에서 해 주세요")
        return Who(token, member, acc?.takeIf { it.memberId == member.id } ?: store.accountsOf(member.id).firstOrNull(), viaCookie = bearer == null)
    }

    /**
     * 쿠키로 로그인한 브라우저의 "바꾸는 요청"은 우리 웹 화면이 보낸 것만 받는다 (다른 사이트가 몰래 보내는 요청 차단).
     * 다른 사이트는 이 헤더를 붙일 수 없다.
     */
    private fun guardWrite(ex: HttpExchange) {
        if (ex.requestMethod == "GET" || ex.requestMethod == "HEAD") return
        val hasBearer = ex.requestHeaders.getFirst("Authorization")?.startsWith("Bearer ") == true
        if (!hasBearer && ex.requestHeaders.getFirst("X-Jamsu") == null) throw ApiError(403, "forbidden", "허용되지 않은 요청입니다")
    }

    internal fun limit(key: String, max: Int, windowSec: Int, message: String = "요청이 너무 많습니다. 잠시 뒤 다시 시도해 주세요") {
        if (!limiter.allow(key, max, windowSec)) throw ApiError(429, "rate_limited", message)
    }

    /** 이 제한 키가 이미 찼는지 (세지 않음) */
    internal fun isBlocked(key: String, max: Int, windowSec: Int): Boolean = limiter.blocked(key, max, windowSec)

    /** 이 제한 키를 한 번 센다 (틀렸을 때) */
    internal fun countFailure(key: String, max: Int, windowSec: Int) {
        limiter.allow(key, max, windowSec)
    }

    private fun deviceLabel(ex: HttpExchange, kind: String, given: String?): String {
        val name = given?.replace(Regex("[\\p{Cntrl}]"), "")?.trim()?.take(40)
        if (kind == "app") return "앱 · " + (name?.ifEmpty { null } ?: "휴대폰")
        if (kind == "game") return "게임 · " + (name?.ifEmpty { null } ?: "마인크래프트")
        val ua = ex.requestHeaders.getFirst("User-Agent") ?: ""
        val browser = when {
            ua.contains("Edg/") -> "Edge"
            ua.contains("Whale/") -> "Whale"
            ua.contains("SamsungBrowser/") -> "삼성 인터넷"
            ua.contains("Firefox/") -> "Firefox"
            ua.contains("Chrome/") -> "Chrome"
            ua.contains("Safari/") -> "Safari"
            else -> "브라우저"
        }
        return "웹 · $browser"
    }

    // ------------------------------------------------------------ API

    private fun api(ex: HttpExchange, seg: List<String>) {
        val method = ex.requestMethod
        val ip = clientIp(ex)
        guardWrite(ex)
        val a = seg.getOrNull(0) ?: ""
        val b = seg.getOrNull(1)
        val c = seg.getOrNull(2)
        // 이동·지도는 걷는 동안 계속 오므로 따로 센다 (한 집에서 여럿이 걸어도 다른 요청이 막히지 않게, 3.7.0)
        if (a == "servers" && (c == "move" || c == "map") && method == "POST") limit("ipmove:$ip", 3000, 60) else limit("ip:$ip", 600, 60)
        when {
            // 누구나: 이 서버가 무엇인지 (앱이 주소를 확인할 때 씀)
            a == "info" && method == "GET" -> send(ex, 200, jsonOf(
                "name" to "jamsucraft-cloud", "api" to Wire.API, "version" to CLOUD_VERSION,
                "msLogin" to (auth.msaConfig != null), "dev" to config.devLogin.takeIf { it },
                "premiumMode" to config.premiumMode, "termsVersion" to TERMS_VERSION,
                // 웹의 로그인 버튼: redirect = 돌아오는 방식(publicUrl), device = 기기 코드(publicUrl 없음), none = 마이크로소프트 로그인 없음
                "loginMode" to when {
                    redirect.enabled -> "redirect"
                    config.publicUrl.isEmpty() && auth.msaConfig != null -> "device"
                    else -> "none"
                },
            ))

            // 누구나: 요금제·사업자 정보·공지 (계좌 안내는 뺀 것), servers = 잠수할 수 있는 서버 (모두 되면 없음, 3.11.1)
            a == "site" && b == null && method == "GET" -> send(ex, 200, site.publicJson().also { o ->
                config.allowedTargets?.let { list -> o.add("servers", JsonArray().also { list.forEach(it::add) }) }
            })

            // ---- 게임(모드)·앱 연결 (HttpLink.kt): 웹에서 코드 만들기, 게임·앱에서 쓰기
            a == "link" -> linkRoute(ex, ip, b, c, method)

            // ---- 로그인 (웹: 돌아오는 방식, HttpLogin.kt). 브라우저가 주소를 옮겨 오는 요청이라 GET, 답은 JSON 이 아니라 페이지
            a == "login" && b == "start" && c == null && method == "GET" -> loginStart(ex, ip)
            a == "login" && b == "callback" && c == null && method == "GET" -> loginCallback(ex, ip)
            // 기기 코드 로그인은 publicUrl 이 없을 때(집 안 시험)만 연다
            a == "login" && b == "device" && config.publicUrl.isNotEmpty() -> throw ApiError(404, "not_found", "없는 주소입니다")

            // ---- 로그인 (웹: 기기 코드)
            a == "login" && b == "device" && c == null && method == "POST" -> {
                limit("login:$ip", 8, 600, "로그인 시도가 너무 많습니다. 10분 뒤 다시 시도해 주세요")
                // 이 로그인을 시작한 브라우저만 결과를 받아 갈 수 있게, 그 브라우저에만 쿠키로 값을 하나 준다
                val nonce = randomToken()
                val d = try {
                    auth.startDevice(nonce, ip)
                } catch (e: LoginException) {
                    throw ApiError(if (e.code == "busy") 429 else 503, e.code, e.message ?: "")
                }
                val secure = if (isHttps(ex)) "; Secure" else ""
                ex.responseHeaders.add("Set-Cookie", "$LOGIN_COOKIE=$nonce; Max-Age=1200; Path=/api/login; HttpOnly; SameSite=Strict$secure")
                send(ex, 200, jsonOf(
                    "id" to d.id, "userCode" to d.code.userCode, "url" to d.code.verificationUri,
                    "directUrl" to d.code.directVerificationUri,
                    "expiresInSec" to ((d.code.expireTimeMs - System.currentTimeMillis()) / 1000).coerceAtLeast(0),
                ))
            }
            // 결과 확인. 주소가 아니라 본문으로 id 를 받고(주소는 프록시 기록에 남는다), 로그인 쿠키를 주므로 POST + 우리 화면의 요청만 받는다
            a == "login" && b == "device" && c == "poll" && method == "POST" -> {
                limit("poll:$ip", 120, 60)
                val id = body(ex).str("id") ?: throw ApiError(400, "bad_request", "로그인 요청 번호가 없습니다")
                val d = auth.device(id, cookie(ex, LOGIN_COOKIE))
                    ?: throw ApiError(404, "not_found", "로그인 요청을 찾을 수 없습니다. 처음부터 다시 해 주세요")
                when (d.state) {
                    "pending" -> send(ex, 200, jsonOf("state" to "pending"))
                    "error" -> {
                        auth.forgetDevice(id)
                        send(ex, 200, jsonOf("state" to "error", "error" to d.error?.code, "message" to d.error?.message))
                    }
                    else -> {
                        val (manager, profile) = d.result ?: throw ApiError(500, "server_error", "로그인 결과가 없습니다")
                        synchronized(d) {
                            if (d.claimed) throw ApiError(404, "not_found", "이미 처리된 로그인입니다")
                            d.claimed = true
                        }
                        auth.forgetDevice(id)
                        ex.responseHeaders.add("Set-Cookie", "$LOGIN_COOKIE=; Max-Age=0; Path=/api/login; HttpOnly; SameSite=Strict")
                        finishLogin(ex, profile, auth.seal(manager), dev = false)
                    }
                }
            }
            // ---- 앱이 가진 로그인 정보를 넘겨받던 길: v3 에서는 받지 않는다 (넘어온 로그인 정보는 읽지도 않는다)
            a == "login" && b == "transfer" && method == "POST" ->
                throw ApiError(410, "use_web", "웹에서 로그인해 주세요. 클라우드 잠수는 이제 웹(브라우저)에서 씁니다")
            // ---- 시험 전용 로그인. mode=link 면 로그인한 회원에 시험 계정을 연결한다 (토큰을 새로 주거나 회원을 만들지 않는다)
            a == "login" && b == "dev" && method == "POST" -> {
                if (!config.devLogin) throw ApiError(404, "not_found", "없는 주소입니다")
                val o = body(ex)
                val linkTo = if (o.str("mode") == "link") who(ex) else null
                val profile = try {
                    auth.devProfile(o.str("name") ?: "")
                } catch (e: IllegalArgumentException) {
                    throw ApiError(400, "bad_request", e.message ?: "")
                }
                if (linkTo != null) {
                    val r = try {
                        members.link(linkTo.member, profile, null, dev = true)
                    } catch (e: LoginException) {
                        throw ApiError(401, e.code, e.message ?: "")
                    }
                    when (r) {
                        is LinkResult.Linked -> ok(ex, "account" to sessions.accountJson(r.account, linkTo.member), "moved" to (r.movedFrom != null))
                        LinkResult.TooMany -> throw ApiError(409, "limit_accounts", "마인크래프트 계정은 회원 한 명에 ${config.maxAccountsPerMember}개까지 연결할 수 있습니다")
                    }
                } else {
                    // client=app 이면 토큰 원문도 준다 (쿠키 없이 요청하는 시험 프로그램용. 권한은 웹과 같다)
                    finishLogin(ex, profile, null, dev = true, showToken = o.str("client") == "app")
                }
            }

            a == "logout" && method == "POST" -> {
                val w = who(ex)
                sessions.closeSubs(w.member.id, w.token.hash)
                store.revokeToken(w.token.hash)
                setCookie(ex, null)
                ok(ex)
            }
            // 약관 동의 (동의 전에도 부를 수 있는 경로). 만 14세 미만을 고르면 회원을 지우므로 세션 쿠키도 지운다
            a == "terms" && b == null && method == "POST" -> {
                val w = who(ex)
                val o = body(ex)
                val version = o.int("version") ?: throw ApiError(400, "bad_request", "약관 버전이 없습니다")
                val age = o.str("age")?.takeIf { it in AGES }
                    ?: throw ApiError(400, "bad_request", "나이를 골라 주세요")
                when (members.agree(w.member, version, age)) {
                    Agree.Saved -> ok(ex)
                    Agree.Outdated -> throw ApiError(409, "terms_outdated", "이용 약관이 바뀌었습니다. 화면을 새로 고쳐 주세요")
                    Agree.Deleted -> {
                        setCookie(ex, null)
                        ok(ex, "deleted" to true)
                    }
                }
            }
            // 회원 탈퇴: 잠수를 끊고 서버에 저장된 이 회원의 모든 정보(계정의 로그인 정보·서버 목록·기기)를 지운다
            a == "account" && b == null && method == "DELETE" -> {
                val w = who(ex)
                members.leave(w.member)
                setCookie(ex, null)
                ok(ex)
            }
            // 마인크래프트 계정 하나의 연결 해제: 그 계정의 잠수를 끊고 로그인 정보를 지운다 (마지막 계정은 회원 탈퇴로)
            a == "accounts" && b != null && c == null && method == "DELETE" -> {
                val w = whoAgreed(ex)
                when (members.unlink(w.member, b)) {
                    UnlinkResult.Done -> ok(ex)
                    UnlinkResult.NotFound -> throw ApiError(404, "not_found", "계정을 찾을 수 없습니다")
                    UnlinkResult.LastAccount -> throw ApiError(409, "last_account", "마지막 계정은 연결을 해제할 수 없습니다. 회원 탈퇴를 이용해 주세요")
                }
            }
            a == "me" && method == "GET" -> {
                val w = who(ex)
                val devices = JsonArray()
                for (t in store.tokensOf(w.member.id).sortedByDescending { it.lastSeenAt }) {
                    devices.add(jsonOf("id" to t.hash.take(12), "label" to t.label, "kind" to t.kind, "lastSeenAt" to t.lastSeenAt, "current" to (t.hash == w.token.hash), "ops" to t.ops))
                }
                ok(ex, "member" to sessions.memberJson(w.member),
                    "license" to allowanceJson(license.allowance(w.member)),
                    "account" to (w.account?.let { sessions.accountJson(it, w.member) } ?: JsonNull.INSTANCE),
                    "accounts" to sessions.accountsJson(w.member.id), "devices" to devices,
                    "limits" to jsonOf("sessions" to sessions.sessionLimit(w.member.id), "servers" to config.maxServersPerMember, "accounts" to config.maxAccountsPerMember),
                    "termsVersion" to TERMS_VERSION)
            }

            // 다른 기기 하나를 로그아웃시킨다 (본인이 한 로그인이 아닌 기기가 보일 때)
            a == "devices" && b != null && c == "revoke" && method == "POST" -> {
                val w = whoAgreed(ex)
                val out = store.revokeDevice(w.member.id, b) ?: throw ApiError(404, "not_found", "기기를 찾을 수 없습니다")
                for (h in out) sessions.closeSubs(w.member.id, h)
                // 함께 로그아웃된 게임들의 기기 id (그 폰에서 만든 코드로 이은 것)
                ok(ex, "games" to JsonArray().also { arr -> out.drop(1).forEach { arr.add(it.take(12)) } })
            }

            // 게임 기기 하나에서 운영 기능을 쓰게 할지 (HttpLink.kt)
            a == "devices" && b != null && c == "ops" && method == "POST" -> deviceOps(ex, b)

            // 약관에 동의하지 않았으면 스트림을 열기 전에 403
            a == "events" && method == "GET" -> events(ex, whoAgreed(ex))

            // ---- 게임·폰이 어느 서버에 들어가 있는지 알림 (1분마다, HttpLink.kt)
            a == "presence" && method == "POST" -> {
                val w = whoAgreed(ex)
                when (w.token.kind) {
                    "game" -> gamePresence(ex, w)
                    "app" -> phonePresence(ex, w)
                    else -> throw ApiError(403, "not_allowed", "게임이나 앱에서만 쓰는 기능입니다")
                }
            }
            a == "presence" && method == "GET" -> {
                val w = whoAgreed(ex)
                ok(ex, "presence" to sessions.presenceOf(w.member.id))
            }

            // ---- 이용권·입금 (HttpLicense.kt), 건의·문의 (HttpFeedback.kt), 운영자 (HttpAdmin.kt)
            a == "license" -> licenseRoute(ex, ip, b, c, method)
            a == "feedback" -> feedbackRoute(ex, seg.drop(1), method)
            a == "push" -> pushRoute(ex, seg.drop(1), method)
            a == "admin" -> adminRoute(ex, seg.drop(1), method)

            // ---- 차단 목록 (3.3.0, 회원 단위 — 모든 서버·모든 화면에 같이)
            a == "blocks" && b == null && method == "GET" -> {
                val w = whoAgreed(ex)
                ok(ex, "blocks" to sessions.blocksJson(w.member.id))
            }
            a == "blocks" && (b == null || b == "remove") && method == "POST" -> {
                val w = whoAgreed(ex)
                limit("blocks:${w.member.id}", 60, 60)
                val o = body(ex)
                val name = o.str("name") ?: ""
                if (b == null) {
                    when (sessions.addBlock(w.member.id, name, o.str("uuid"))) {
                        "bad_name" -> throw ApiError(400, "bad_name", "닉네임이 올바르지 않습니다 (1~${MAX_BLOCK_NAME}자)")
                        "limit" -> throw ApiError(409, "limit", "차단은 ${MAX_BLOCKS}명까지 할 수 있습니다")
                    }
                } else {
                    sessions.removeBlock(w.member.id, name)
                }
                ok(ex, "blocks" to sessions.blocksJson(w.member.id))
            }

            // ---- 화면 설정 (3.6.0, 회원 단위 — 바꾼 키만 보내면 합친다)
            a == "settings" && b == null && method == "POST" -> {
                val w = whoAgreed(ex)
                limit("settings:${w.member.id}", 60, 60)
                val o = body(ex)
                val saved = try {
                    sessions.saveSettings(w.member.id, o)
                } catch (e: IllegalArgumentException) {
                    throw ApiError(400, "bad_request", e.message ?: "")
                }
                ok(ex, "settings" to saved)
            }

            a == "servers" && b != null -> server(ex, whoAgreed(ex), b, c, seg.getOrNull(3), method)

            // ---- 리소스팩 그림 글자 (3.5.0): 표·그림. <img> 가 쿠키만 싣고 오므로 GET 이고, 그 팩을 받은 서버의 회원에게만
            a == "pack" && b != null && method == "GET" -> pack(ex, whoAgreed(ex), b, c, seg.getOrNull(3), seg.size)

            else -> throw ApiError(404, "not_found", "없는 주소입니다")
        }
    }

    /** 파일(그림 글자·문의 사진)을 보내고 있는 수, 회원마다 [MAX_FILES_MEMBER]까지 (아주 느리게 읽는 받기 하나가 일꾼 스레드 하나를 붙잡는다 — 3.5.0 마지막 검토) */
    private val sending = ConcurrentHashMap<String, AtomicInteger>()

    /** 서버 전체에서 동시에 보내는 파일 수 */
    private val sendingSlots = Semaphore(MAX_FILES)

    /**
     * `pack/{id}/fonts` · `pack/{id}/img/{n}`. 주소에 ?g=<적은 시각> 이 붙으므로 오래 캐시한다 (다시 받으면 시각이 바뀐다).
     * 파일은 디스크에서 흘려 보내고, 표의 gzip 은 저장할 때 줄여 둔 fonts.json.gz 를 그대로 보낸다 (받을 때마다 통째로 읽거나 줄이지 않는다)
     */
    private fun pack(ex: HttpExchange, w: Who, id: String, what: String?, n: String?, parts: Int) {
        val allowed = PACK_ID.matches(id) && sessions.packAllowed(w.member.id, id)
        val accepts = ex.requestHeaders["Accept-Encoding"].orEmpty().any { h -> h.split(',').any { it.substringBefore(';').trim().equals("gzip", ignoreCase = true) } }
        val gz = if (allowed && what == "fonts" && parts == 3 && accepts) packs.fontsGz(id) else null
        val file = gz ?: when {
            !allowed -> null
            what == "fonts" && parts == 3 -> packs.fonts(id)
            what == "img" && parts == 4 && n != null && PACK_IMAGE.matches(n) -> packs.image(id, n.toInt())
            else -> null
        } ?: throw ApiError(404, "not_found", "그림 글자를 찾을 수 없습니다")
        sendFile(ex, w.member.id, file, if (what == "img") "image/png" else "application/json; charset=utf-8") {
            set("Cache-Control", "private, max-age=31536000, immutable")
            if (what != "img") set("Vary", "Accept-Encoding")
            if (gz != null) set("Content-Encoding", "gzip")
        }
    }

    /** 파일 하나를 디스크에서 흘려 보낸다 ([memberId] = 받는 회원). [head] = 보낼 것이 정해진 뒤에 더할 머리 줄 */
    internal fun sendFile(ex: HttpExchange, memberId: String, file: File, type: String, head: com.sun.net.httpserver.Headers.() -> Unit = {}) {
        val mine = sending.computeIfAbsent(memberId) { AtomicInteger() }
        if (mine.incrementAndGet() > MAX_FILES_MEMBER) {
            mine.decrementAndGet()
            throw ApiError(429, "busy", "한꺼번에 너무 많이 받고 있습니다. 잠시 뒤 다시 해 주세요")
        }
        try {
            if (!sendingSlots.tryAcquire()) throw ApiError(429, "busy", "지금은 받는 사람이 많습니다. 잠시 뒤 다시 해 주세요")
            try {
                val input = try {
                    java.io.FileInputStream(file)
                } catch (e: IOException) {
                    // 정리가 방금 지운 경우
                    throw ApiError(404, "not_found", "파일을 찾을 수 없습니다")
                }
                input.use {
                    val length = it.channel.size()
                    ex.responseHeaders.set("Content-Type", type)
                    ex.responseHeaders.head()
                    ex.sendResponseHeaders(200, if (length == 0L) -1 else length)
                    ex.responseBody.use { out ->
                        val buf = ByteArray(64 * 1024)
                        var left = length
                        while (left > 0) {
                            val got = it.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                            if (got < 0) break
                            out.write(buf, 0, got)
                            left -= got
                        }
                    }
                }
            } finally {
                sendingSlots.release()
            }
        } finally {
            mine.decrementAndGet()
        }
    }

    /** 기기 코드·시험 로그인의 마무리: [logIn] 한 뒤 JSON 으로 답한다. 토큰 원문은 싣지 않는다 (웹은 쿠키로 받았다) — [showToken] 은 시험 로그인에서만 */
    private fun finishLogin(ex: HttpExchange, profile: MsAuth.Profile, sealed: String?, dev: Boolean, showToken: Boolean = false) {
        val (member, acc, token) = logIn(ex, profile, sealed, dev)
        send(ex, 200, jsonOf("state" to "done", "token" to token.takeIf { showToken }, "account" to sessions.accountJson(acc, member)))
    }

    /** 웹 로그인: 회원에 붙이고(없으면 새 회원) 이 브라우저에 토큰을 쿠키로 준다. 이용 기간이 없어도 로그인은 된다. (회원, 계정, 토큰 원문) */
    internal fun logIn(ex: HttpExchange, profile: MsAuth.Profile, sealed: String?, dev: Boolean): Triple<MemberRec, AccountRec, String> {
        val member = members.signin(profile, sealed, dev)
        // 로그인하자마자 같은 회원이 탈퇴한 경우에만 없다
        val acc = store.account(profile.uuid) ?: throw ApiError(401, "login_required", "다시 로그인해 주세요")
        return Triple(member, acc, issue(ex, member, acc, "web", null))
    }

    /** 이 기기에 토큰을 준다. 웹은 토큰을 쿠키로만 준다 (화면의 자바스크립트가 읽을 수 없어 훔치기 어렵다). 토큰 원문 */
    internal fun issue(ex: HttpExchange, member: MemberRec, acc: AccountRec, kind: String, device: String?, by: String? = null): String {
        val label = deviceLabel(ex, kind, device)
        // 이미 로그인해 있는 화면들에 알린다 (본인이 한 로그인이 아니면 알아채고 그 기기를 로그아웃시킬 수 있게)
        sessions.notify(member.id, "newDevice", jsonOf("label" to label, "kind" to kind))
        val (token, evicted) = store.issueToken(member.id, acc.uuid, kind, label, by)
        for (h in evicted) sessions.closeSubs(member.id, h)
        if (kind == "web") setCookie(ex, token)
        return token
    }

    private fun server(ex: HttpExchange, w: Who, id: String, action: String?, sub: String?, method: String) {
        val memberId = w.member.id
        if (!Wire.ID_REGEX.matches(id)) throw ApiError(400, "bad_request", "서버 id 가 올바르지 않습니다")
        when {
            action == null && method == "PUT" -> {
                // 게임에서는 새 서버를 이름·주소·계정만으로 넣는다 — 자동 명령어를 받으면 토큰을 훔친 사람이 /pay 같은 것을 시킬 수 있다
                val game = w.token.kind == "game"
                val o = body(ex).let { if (game) jsonOf("name" to it.str("name"), "address" to it.str("address"), "account" to it.str("account")) else it }
                o.addProperty("id", id)
                val entry = Wire.parseEntry(o) ?: throw ApiError(400, "bad_request", "서버 설정이 올바르지 않습니다")
                if (entry.address.isBlank()) throw ApiError(400, "bad_request", "서버 주소를 입력해 주세요")
                // 이 서버에서 쓸 마인크래프트 계정 (없으면 있던 값, 새 서버면 회원의 첫 계정)
                when (val r = sessions.putEntry(memberId, entry, o.str("account"), onlyNew = game)) {
                    PutResult.Ok -> {
                        // 리소스팩 그림 글자 (3.5.0): 본문에 있을 때만 바꾼다. 게임에서 넣은 서버는 회원의 "새 서버 기본값" 으로 (웹의 서버 추가 창과 같게)
                        val glyphs = if (game) WebSettings.clean(w.member.settings).bool("newPackGlyphs") else o.bool("packGlyphs")
                        glyphs?.let { sessions.setPackGlyphs(memberId, id, it) }
                        ok(ex)
                    }
                    PutResult.Exists -> throw ApiError(403, "not_allowed", "게임에서는 저장된 서버를 고칠 수 없습니다. 웹에서 고쳐 주세요")
                    is PutResult.Limit -> throw ApiError(409, "limit", r.message)
                    PutResult.Busy -> throw ApiError(409, "busy", "잠수 중에는 계정을 바꿀 수 없습니다. 먼저 끊어 주세요")
                    PutResult.BadAccount -> throw ApiError(400, "bad_account", "이 회원에 연결된 계정이 아닙니다")
                }
            }
            action == null && method == "DELETE" -> {
                if (!sessions.deleteEntry(memberId, id)) throw ApiError(404, "not_found", "서버를 찾을 수 없습니다")
                ok(ex)
            }
            action == "start" && method == "POST" -> {
                val o = body(ex)
                if (w.token.kind == "game") {
                    // 게임이 끝나 잠수를 다시 켜려는데 그 자리를 비켜 준 폰이 기다리고 있으면 폰이 이어 간다 (3.11.0)
                    if (sessions.phoneBack(memberId, id)) return ok(ex)
                    // restore = 사람이 누른 것이 아니라 게임에서 나와 저절로 되돌리는 것
                    if (o.bool("restore") == true && sessions.turnedOff(memberId, id)) throw ApiError(409, "turned_off", "그 사이 잠수를 꺼서 다시 켜지 않았습니다")
                }
                val take = o.bool("take") == true
                // 이어받기는 게임·폰이 나올 때까지 이 요청을 붙잡는다
                if (take) limit("take:$memberId", 20, 60)
                when (val r = sessions.start(w.member, id, o.bool("force") == true, take = take, by = w.token, restore = o.bool("restore") == true)) {
                    is StartResult.Ok -> ok(ex)
                    is StartResult.NotFound -> throw ApiError(404, "not_found", "서버를 찾을 수 없습니다")
                    is StartResult.NotLicensed -> throw ApiError(
                        402, "no_license",
                        when {
                            r.reason == null -> "이용권이 필요합니다. 계정 창에서 이용권을 확인해 주세요"
                            r.reason.isBlank() -> "이용이 정지됐습니다"
                            else -> "이용이 정지됐습니다: ${r.reason}"
                        },
                    )
                    is StartResult.Limit -> throw ApiError(409, "limit", r.message)
                    is StartResult.Bad -> throw ApiError(400, "bad_request", r.message)
                    is StartResult.InUse -> throw ApiError(
                        409, "in_use",
                        when (r.kind) {
                            "other" -> "${r.label}에서 이 서버에 접속 중일 수 있습니다. 지금 시작하면 그쪽 접속이 끊깁니다"
                            "game" -> "지금 게임에서 이 서버에 접속해 있습니다 (${r.label})"
                            "app" -> "지금 폰에서 이 서버에 잠수 중입니다 (${r.label})"
                            else -> "이미 ${r.label}에서 실행 중입니다. 그쪽 연결을 해제하고 다시 시도해 주세요"
                        },
                        jsonOf("holder" to r.kind, "label" to r.label, "canForce" to r.canForce, "canTake" to r.canTake),
                    )
                }
            }
            action == "stop" && method == "POST" -> {
                // take = 그 게임(run)이 이 서버에 들어가려고 끊는 것
                val o = body(ex)
                val takeBy = if (o.bool("take") == true) runOf(o.str("run")) else null
                if (!sessions.stop(memberId, id, w.token.hash, takeBy)) throw ApiError(404, "not_found", "서버를 찾을 수 없습니다")
                ok(ex)
            }
            // 폰 하나만 나간다 (3.12.0): 다른 폰이 들어와 있으면 잠수는 계속되고, 마지막 폰이면 꺼진다
            action == "leave" && method == "POST" -> {
                if (w.token.kind != "app") throw ApiError(403, "not_allowed", "폰 앱에서만 할 수 있습니다")
                if (!sessions.leave(memberId, id, w.token.hash)) throw ApiError(404, "not_found", "서버를 찾을 수 없습니다")
                ok(ex)
            }
            action == "chat" && method == "POST" -> {
                val text = body(ex).str("text") ?: ""
                sessions.chat(memberId, id, text)?.let { throw ApiError(409, "not_sent", it) }
                // 비밀번호가 든 명령어였는지 — 화면이 입력 기록(↑)에 남기지 않게
                ok(ex, "sensitive" to CommandPrivacy.isSensitive(cleanChat(text)))
            }
            // 채팅 기록 (3.3.0): 켜기·끄기, 날짜 목록, 하루치 보기, 모두 지우기
            action == "chatlogs" -> {
                limit("chatlogs:$memberId", 120, 60)
                val on = sessions.chatLogOn(memberId, id) ?: throw ApiError(404, "not_found", "서버를 찾을 수 없습니다")
                when {
                    sub == null && method == "GET" -> {
                        val days = JsonArray()
                        for (d in sessions.chatLogs.days(memberId, id)) days.add(jsonOf("date" to d.date, "bytes" to d.bytes))
                        ok(ex, "on" to on, "days" to days)
                    }
                    sub == null && method == "POST" -> {
                        val want = body(ex).bool("on") ?: throw ApiError(400, "bad_request", "켤지 끌지(on)가 없습니다")
                        sessions.setChatLog(memberId, id, want)
                        ok(ex, "on" to want)
                    }
                    sub == null && method == "DELETE" -> {
                        sessions.chatLogs.deleteServer(memberId, id)
                        ok(ex)
                    }
                    sub != null && method == "GET" -> {
                        if (!ChatLogs.DATE_REGEX.matches(sub)) throw ApiError(400, "bad_request", "날짜가 올바르지 않습니다")
                        limit("chatday:$memberId", 20, 60)
                        sendDayLog(ex, memberId, id, sub)
                    }
                    else -> throw ApiError(404, "not_found", "없는 주소입니다")
                }
            }
            action == "move" && method == "POST" -> {
                // 누르고 있는 동안 계속 다시 보내므로 넉넉하게 (1초에 20번까지)
                limit("move:$memberId", 1200, 60)
                val o = body(ex)
                fun f(k: String) = o.get(k)?.let { if (it.isJsonPrimitive && it.asJsonPrimitive.isNumber) it.asFloat else null } ?: 0f
                // run 이 있으면 입력 녹음 (3.7.0), 없으면 새로고침하지 않은 예전 화면
                val err = if (o.has("run")) sessions.steer(memberId, id, tapePiece(o) ?: throw ApiError(400, "bad_request", "이동 입력이 올바르지 않습니다"))
                else sessions.move(memberId, id, f("east"), f("south"), o.bool("jump") == true, o.bool("sneak") == true)
                err?.let { throw ApiError(409, "not_sent", it) }
                ok(ex)
            }
            action == "menu" && sub == "click" && method == "POST" -> {
                val slot = body(ex).int("slot") ?: throw ApiError(400, "bad_request", "칸 번호가 없습니다")
                if (!sessions.menuClick(memberId, id, slot)) throw ApiError(409, "not_sent", "지금은 누를 수 없습니다 (메뉴가 닫혔거나 접속 중이 아님)")
                ok(ex)
            }
            action == "menu" && sub == "open" && method == "POST" -> {
                limit("servermenu:$memberId", 60, 60)
                sessions.openServerMenu(memberId, id)?.let { code ->
                    if (code == "not_found") throw ApiError(404, "not_found", controlMessage(code))
                    throw ApiError(409, code, controlMessage(code))
                }
                ok(ex)
            }
            action == "menu" && sub == "close" && method == "POST" -> {
                sessions.menuClose(memberId, id)
                ok(ex)
            }
            action == "window" && sub == "press" && method == "POST" -> {
                limit("window:$memberId", 120, 60)
                val w = windowPress(body(ex)) ?: throw ApiError(400, "bad_request", "누른 번호가 올바르지 않습니다")
                val r = sessions.pressWindow(memberId, id, w.id, w.rev, w.k)
                if (r == "not_found") throw ApiError(404, "not_found", controlMessage("not_found"))
                ok(ex, "result" to r)
            }
            action == "death" && sub == "clear" && method == "POST" -> {
                sessions.clearDeath(memberId, id)
                ok(ex)
            }
            action == "door" && method == "POST" -> {
                limit("door:$memberId", 60, 60)
                val o = body(ex)
                val after = if (o.has("run")) tapeSpot(o) ?: throw ApiError(400, "bad_request", "누른 차례가 올바르지 않습니다") else null
                val r = sessions.door(memberId, id, after)
                if (r.result == "NOT_FOUND") throw ApiError(404, "not_found", controlMessage("not_found"))
                ok(ex, "result" to r.result, "check" to r.check, "iron" to r.iron)
            }
            action == "npc" && method == "POST" -> {
                limit("npc:$memberId", 60, 60)
                val o = body(ex)
                val npc = npcId(o) ?: throw ApiError(400, "bad_request", "NPC 번호가 올바르지 않습니다")
                val after = if (o.has("run")) tapeSpot(o) ?: throw ApiError(400, "bad_request", "누른 차례가 올바르지 않습니다") else null
                val r = sessions.npc(memberId, id, npc, after)
                if (r == "NOT_FOUND") throw ApiError(404, "not_found", controlMessage("not_found"))
                ok(ex, "result" to r)
            }
            action == "inventory" && method == "POST" && (sub == "use" || sub == "drop" || sub == "lock") -> {
                limit("inv:$memberId", 300, 60)
                val o = body(ex)
                val slot = o.int("slot") ?: throw ApiError(400, "bad_request", "칸 번호가 없습니다")
                val item = o.str("item")?.take(128) ?: throw ApiError(400, "bad_request", "아이템이 없습니다")
                val err = when (sub) {
                    "use" -> sessions.useItem(memberId, id, slot, item)
                    "drop" -> sessions.dropItem(memberId, id, slot, item, o.bool("all") == true)
                    else -> sessions.setLock(memberId, id, slot, item, o.bool("on") == true)
                }
                err?.let { throw ApiError(if (it == "not_found") 404 else 409, it, controlMessage(it)) }
                ok(ex)
            }
            // 웨이포인트 (3.4.0): 목록·만들기/고치기·지우기
            action == "waypoints" -> {
                limit("wp:$memberId", 120, 60)
                val notFound = ApiError(404, "not_found", "서버를 찾을 수 없습니다")
                when {
                    sub == null && method == "GET" -> ok(ex, "waypoints" to (sessions.waypoints(memberId, id) ?: throw notFound))
                    sub == null && method == "POST" -> {
                        val o = body(ex)
                        // 좌표·색은 정수만 (화면은 블록 좌표를 보낸다)
                        fun int(k: String): Int = o.get(k)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble
                            ?.takeIf { it == Math.floor(it) && Math.abs(it) <= Int.MAX_VALUE }?.toInt()
                            ?: throw ApiError(400, "bad_request", "좌표·색이 올바르지 않습니다")
                        val name = o.get("name")?.takeIf { it.isJsonPrimitive }?.asString ?: throw ApiError(400, "bad_name", "이름을 적어 주세요")
                        val world = o.get("world")?.takeIf { it.isJsonPrimitive }?.asString ?: ""
                        val wpId = o.get("id")?.takeIf { it.isJsonPrimitive }?.asString
                        if (wpId != null && !isWaypointId(wpId)) throw ApiError(404, "not_found", "웨이포인트를 찾을 수 없습니다")
                        when (sessions.putWaypoint(memberId, id, wpId, name, world, int("x"), int("y"), int("z"), int("color"))) {
                            null -> ok(ex, "waypoints" to (sessions.waypoints(memberId, id) ?: throw notFound))
                            "bad_name" -> throw ApiError(400, "bad_name", "이름을 적어 주세요")
                            "bad_request" -> throw ApiError(400, "bad_request", "좌표·색이 올바르지 않습니다")
                            "limit" -> throw ApiError(409, "limit", "웨이포인트는 서버마다 ${MAX_WAYPOINTS_PER_SERVER}개까지입니다")
                            else -> throw if (wpId != null && sessions.waypoints(memberId, id) != null) ApiError(404, "not_found", "웨이포인트를 찾을 수 없습니다") else notFound
                        }
                    }
                    sub == "remove" && method == "POST" -> {
                        val wpId = body(ex).get("id")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                        if (!sessions.removeWaypoint(memberId, id, wpId)) throw notFound
                        ok(ex, "waypoints" to (sessions.waypoints(memberId, id) ?: throw notFound))
                    }
                    else -> throw ApiError(404, "not_found", "없는 주소입니다")
                }
            }
            action == "map" && method == "POST" -> {
                limit("map:$memberId", 300, 60)
                val o = body(ex)
                when (val r = sessions.map(memberId, id, o.int("r") ?: TopView.MIN_RADIUS, o.str("k"), o.str("nk"))) {
                    MapReply.NotFound -> throw ApiError(404, "not_found", controlMessage("not_found"))
                    MapReply.NoView -> sendGzip(ex, jsonOf("ok" to true, "view" to JsonNull.INSTANCE))
                    MapReply.NoAnswer -> sendGzip(ex, jsonOf("ok" to true, "error" to "no_answer"))
                    is MapReply.View -> sendGzip(ex, jsonOf("ok" to true, "view" to r.view.json()))
                }
            }
            action == "suggest" && method == "POST" -> {
                limit("suggest:$memberId", 120, 60)
                val text = body(ex).str("text") ?: ""
                val s = sessions.suggest(memberId, id, text)
                val matches = JsonArray()
                s?.matches?.take(50)?.forEach { matches.add(it) }
                ok(ex, "start" to (s?.start ?: 0), "length" to (s?.length ?: 0), "matches" to matches)
            }
            else -> throw ApiError(404, "not_found", "없는 주소입니다")
        }
    }

    // ------------------------------------------------------------ 실시간 이벤트 (SSE)

    /** only=control 이면 게임(3.10.0)·폰 잠수(3.11.0)의 가벼운 소식: 켜고 끄는 데 필요한 것만, 채팅·위치 없이 */
    private fun events(ex: HttpExchange, w: Who) {
        val query = ex.requestURI.rawQuery ?: ""
        val params = queryOf(ex)
        val run = if (params["only"] == "control") runOf(params["run"]) else null
        // 끊겼다 다시 붙는 브라우저는 마지막으로 받은 줄 순번을 Last-Event-ID 로 알려 준다
        val since = ex.requestHeaders.getFirst("Last-Event-ID")?.toLongOrNull()
            ?: Regex("(?:^|&)since=(\\d+)").find(query)?.groupValues?.get(1)?.toLongOrNull()
        ex.responseHeaders.apply {
            set("Content-Type", "text/event-stream; charset=utf-8")
            set("Cache-Control", "no-cache, no-transform")
            set("X-Accel-Buffering", "no")
        }
        // 실시간 연결 하나가 스레드 하나를 쓰므로 전체 수에 한도를 둔다 (API 요청이 쓸 스레드를 남겨 둔다)
        if (streams.size >= MAX_STREAMS) throw ApiError(503, "busy", "지금 연결이 너무 많습니다. 잠시 뒤 다시 시도해 주세요")
        val sub = Subscriber(w.token.hash, w.account?.uuid, run)
        // 가벼운 소식은 답을 보내기 전에 붙인다 (자리가 없으면 429 로 거절하려고)
        if (run != null && !sessions.attachControl(w.member, sub) { deposits.list("pending", Int.MAX_VALUE).size }) {
            throw ApiError(429, "too_many", "연결된 게임·폰이 너무 많습니다. 쓰지 않는 것을 끄고 다시 해 주세요")
        }
        streams[sub] = ex
        // 브라우저(EventSource)는 주석을 화면 코드에 알려 주지 않는다 → 말없이 죽은 연결을 화면이 알아채게 이름 있는 소식으로 보낸다 (3.16.1)
        val ping = (if (w.token.kind == "web") "event: ping\ndata: {}\n\n" else ": ping\n\n").toByteArray()
        try {
            ex.sendResponseHeaders(200, 0)
            val out = ex.responseBody
            out.write("retry: 3000\n\n".toByteArray())
            out.flush()
            if (run == null) sessions.attach(w.member, sub, since)
            while (!sub.closed) {
                val e = sub.queue.poll(15, TimeUnit.SECONDS)
                if (e == null) {
                    // 조용할 때도 연결이 살아 있는지 양쪽이 알 수 있게
                    out.write(ping)
                    out.flush()
                    // 그 사이 로그아웃·기기 정리·회원 탈퇴했으면 끊는다
                    if (!store.tokenAlive(w.token.hash) || store.member(w.member.id) == null) break
                    continue
                }
                if (e === Subscriber.WAKE) continue
                sub.taken(e)
                val sb = StringBuilder(e.data.length + 48)
                if (e.id != null) sb.append("id: ").append(e.id).append('\n')
                sb.append("event: ").append(e.type).append('\n')
                sb.append("data: ").append(e.data).append("\n\n")
                out.write(sb.toString().toByteArray(Charsets.UTF_8))
                // 밀린 것이 없을 때만 내보낸다 (줄이 몰릴 때 한 번에)
                if (sub.queue.isEmpty()) out.flush()
            }
            // 남은 마지막 이벤트(bye)까지 보내고 끝낸다
            while (true) {
                val e = sub.queue.poll() ?: break
                if (e === Subscriber.WAKE || e.type != "bye") continue
                out.write("event: ${e.type}\ndata: ${e.data}\n\n".toByteArray(Charsets.UTF_8))
            }
            out.flush()
        } catch (_: InterruptedException) {
        } finally {
            sub.close()
            streams.remove(sub)
            sessions.detach(w.member.id, sub)
        }
    }

    // ------------------------------------------------------------ 웹 화면 파일

    private val staticCache = ConcurrentHashMap<String, ByteArray>()

    private fun static(ex: HttpExchange, path: String) {
        if (ex.requestMethod != "GET" && ex.requestMethod != "HEAD") throw ApiError(405, "method", "허용되지 않는 요청입니다")
        val name = when (path) {
            "/", "/index.html" -> "index.html"
            else -> path.removePrefix("/")
        }
        val type = TYPES[name.substringAfterLast('.', "")]
        if (type == null || !name.matches(Regex("[A-Za-z0-9_.-]+"))) throw ApiError(404, "not_found", "없는 주소입니다")
        val font = FONT_FILES[name]
        val bytes = staticCache[name] ?: (javaClass.getResourceAsStream(font ?: "/web/$name")?.use { it.readBytes() }
            ?: throw ApiError(404, "not_found", "없는 주소입니다")).also { if (!config.devLogin) staticCache[name] = it }
        ex.responseHeaders.set("Content-Type", type)
        ex.responseHeaders.set("Cache-Control", if (font == null) "no-cache" else "public, max-age=604800") // 글꼴은 바뀌면 주소의 ?v= 가 바뀐다
        if (font?.endsWith(".gz") == true) ex.responseHeaders.set("Content-Encoding", "gzip")
        if (ex.requestMethod == "HEAD") {
            ex.sendResponseHeaders(200, -1)
        } else {
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
    }

    companion object {
        const val COOKIE = "jamsu_session"
        /** 기기 코드 로그인을 시작한 브라우저를 알아보는 쿠키 */
        const val LOGIN_COOKIE = "jamsu_login"
        /** 동시에 열어 둘 수 있는 실시간 연결 수 (스레드 풀 600 중 API 요청 몫을 남긴다) */
        private const val MAX_STREAMS = 450
        /** 서버 전체에서 동시에 보내는 하루치 채팅 기록 수 (회원마다는 하나) */
        private const val MAX_LOG_DOWNLOADS = 8
        /** 회원마다·서버 전체에서 동시에 보내는 그림 글자 파일 수 (웹은 한 화면에서 그림을 넷까지 같이 받는다) */
        private const val MAX_FILES_MEMBER = 8
        private const val MAX_FILES = 64
        private val TYPES = mapOf(
            "html" to "text/html; charset=utf-8",
            "js" to "text/javascript; charset=utf-8",
            "css" to "text/css; charset=utf-8",
            "png" to "image/png",
            "webp" to "image/webp",
            "svg" to "image/svg+xml",
            "ico" to "image/x-icon",
            "webmanifest" to "application/manifest+json",
            "json" to "application/json; charset=utf-8",
            "bin" to "application/octet-stream",
            "txt" to "text/plain; charset=utf-8",
        )
        /** 서버 창의 글꼴 (앱과 함께 쓰는 core 의 자료 — WindowFont): 주소의 이름 → 자료 */
        private val FONT_FILES = mapOf(
            "windowfont.json" to "/jamsuham/windowfont.json",
            "unifont.bin" to "/jamsuham/unifont.bin.gz",
            "unifont-license.txt" to "/jamsuham/unifont-license.txt",
        )
    }
}

/**
 * 로그인한 요청 + 지금 약관에 동의한 회원인지 확인한다. 동의하지 않았으면 403 terms_required.
 * info·site·login 아래 경로들·me·terms·logout·DELETE account 말고는 모든 경로가 이것을 쓴다.
 */
internal fun HttpApi.whoAgreed(ex: HttpExchange): Who {
    val w = who(ex)
    if (w.member.termsVersion < TERMS_VERSION) throw ApiError(403, "terms_required", "이용 약관에 먼저 동의해 주세요")
    return w
}

/**
 * 서버 기록에 남길 경로 모양: 경로 이름만 그대로 두고 나머지(키·서버 번호·입금 번호·UUID …)는 {…} 로 바꾼다. 정적 파일은 묶어서.
 * 예: /api/admin/keys/JAMSU-…/revoke → /api/admin/keys/{…}/revoke
 */
fun routeForLog(path: String): String {
    if (!path.startsWith("/api/")) return "(정적 파일)"
    return "/api/" + path.removePrefix("/api/").trim('/').split('/').joinToString("/") { if (it.isEmpty() || it in ROUTE_WORDS) it else "{…}" }
}

/** 리소스팩 그림 글자 주소의 팩 id·그림 번호 (3.5.0) */
private val PACK_ID = Regex("^[0-9a-f]{40}$")
private val PACK_IMAGE = Regex("^[0-9]{1,5}$")

/** API 경로에 쓰는 이름들 (여기에 없는 조각은 값으로 보고 가린다) */
private val ROUTE_WORDS = setOf(
    "account", "accounts", "admin", "blocks", "callback", "chat", "chatlogs", "clear", "click", "close", "confirm", "death", "deposit", "deposits",
    "dev", "device", "devices", "door", "drop", "events", "extend", "info", "keys", "ledger", "license", "login", "logout", "map", "me", "members",
    "waypoints", "pack", "fonts", "img", "npc", "window", "press",
    "inventory", "lock", "menu", "move", "open", "poll", "presence", "redeem", "reject", "revoke", "servers", "set", "site", "start", "stop", "suggest",
    "remove", "settings", "staff", "summary", "suspend", "terms", "transfer", "unsuspend", "use",
    "link", "code", "claim", "ops", "leave", "feedback", "pics", "messages", "seen", "push", "test",
)

/** 아주 단순한 요청 횟수 제한 (키마다 일정 시간 동안 몇 번까지) */
class RateLimiter(private val clock: () -> Long = System::currentTimeMillis) {
    /** [lengthMs] = 이 창의 길이 (정리할 때 창마다 자기 길이로 본다) */
    private class Window(val lengthMs: Long, var start: Long, var count: Int)

    private val map = ConcurrentHashMap<String, Window>()
    @Volatile private var lastSweep = 0L

    /** 세지 않고 보기: 이 창에서 이미 [max] 번 셌으면 true (틀렸을 때만 [allow] 로 세는 제한용) */
    fun blocked(key: String, max: Int, windowSec: Int): Boolean {
        val w = map["$key/$windowSec"] ?: return false
        synchronized(w) {
            return clock() - w.start <= windowSec * 1000L && w.count >= max
        }
    }

    fun allow(key: String, max: Int, windowSec: Int): Boolean {
        val now = clock()
        if (now - lastSweep > 60_000 || map.size > 50_000) {
            lastSweep = now
            // 창이 끝난 것만 지운다 (창 길이는 제한마다 다르다 — 1시간 창을 15분 만에 지우면 그 제한은 15분짜리가 된다)
            map.entries.removeIf { now - it.value.start > it.value.lengthMs }
            // 그래도 너무 크면(수없이 많은 주소에서 두드리는 경우) 비운다 — 표 자체가 메모리를 다 쓰는 것보다 낫다
            if (map.size > 50_000) map.clear()
        }
        val k = "$key/$windowSec"
        val w = map.getOrPut(k) { Window(windowSec * 1000L, now, 0) }
        synchronized(w) {
            if (now - w.start > windowSec * 1000L) {
                w.start = now
                w.count = 0
            }
            w.count++
            return w.count <= max
        }
    }
}
