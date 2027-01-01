package kr.jamsuham.cloud

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kr.jamsuham.core.cloud.PushBox
import kr.jamsuham.core.cloud.PushNote
import kr.jamsuham.core.cloud.arr
import kr.jamsuham.core.cloud.long
import kr.jamsuham.core.cloud.obj
import kr.jamsuham.core.cloud.str
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.time.Duration
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * 폰 한 대의 푸시 등록 (3.15.0, 그 폰의 [TokenRec] 안에 — 로그아웃·내보내기·탈퇴하면 함께 지워진다).
 * [fid] = 구글이 그 폰의 앱에 준 번호, [key] = 내용을 잠그는 열쇠(폰이 만들어 우리에게만 알려 준 것), 나머지는 폰에서 켠 알림
 */
data class PushRec(val fid: String, val key: String, val whisper: Boolean, val death: Boolean)

/** 주인이 넣은 파일이 맞지 않는다 ([message] 를 화면에 그대로 보여 준다) */
class PushKeyException(message: String) : Exception(message)

/**
 * 클라우드 잠수에 온 귓말과 사망을 폰에 알린다 (3.15.0, 설계 `2027-01-02-whisper-notification-design.md` 5절).
 * 앱을 안 보는 동안 폰은 우리 서버와 연결돼 있지 않다 → 구글 푸시(FCM HTTP v1)로 보낸다. 내용은 폰의 열쇠로 잠가서([PushBox]) 구글은 읽지 못한다.
 *
 * 구글의 두 파일(앱 등록 값 google-services.json, 서버 열쇠 = 서비스 계정 JSON)은 주인이 운영 화면에서 넣는다 → [file] 에 암호화해 저장.
 * 없으면 아무 일도 하지 않는다. 보내기는 전용 스레드에서 하고, 안 되면 버린다 — 잠수에는 영향이 없다. 글·이름·번호는 기록에 남기지 않는다.
 */
class Push(private val file: File, private val vault: Vault, private val store: DataStore, private val clock: () -> Long = System::currentTimeMillis) {
    private class Keys(val project: String, val sender: String, val app: String, val apiKey: String, val email: String, val keyId: String?, val private: PrivateKey)

    @Volatile private var keys: Keys? = load()
    val on: Boolean get() = keys != null
    val project: String? get() = keys?.project

    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()
    private val worker = ScheduledThreadPoolExecutor(2) { r -> Thread(r, "jamsu-push").apply { isDaemon = true } }.apply { executeExistingDelayedTasksAfterShutdownPolicy = false }
    /** 회원의 귓말·사망마다 다음 것을 보내도 되는 때 (이어서 [BURST]개, 그 뒤 [STEP_MS] 에 하나). 귓말 도배가 사망 알림을 막지 않게 따로 센다 */
    private val next = ConcurrentHashMap<String, Long>()
    @Volatile private var loggedAt = 0L

    fun stop() {
        worker.shutdownNow()
    }

    // ------------------------------------------------------------ 구글의 두 파일

    private fun load(): Keys? = try {
        if (!file.exists()) null else JsonParser.parseString(vault.open(file.readText())).asJsonObject.let { parse(it.str("google").orEmpty(), it.str("service").orEmpty()) }
            .also { Log.i("[알림] 폰 알림 준비됨 (구글 프로젝트 ${it.project})") }
    } catch (e: Exception) {
        Log.w("[알림] push.json 을 읽지 못해 폰 알림을 쓰지 않습니다. 운영 → 판매 설정에서 두 파일을 다시 넣어 주세요", e)
        null
    }

    private fun parse(google: String, service: String): Keys {
        fun json(s: String): JsonObject? = try { JsonParser.parseString(s) as? JsonObject } catch (_: Exception) { null }
        val g = json(google)
        val info = g?.obj("project_info")
        val project = info?.str("project_id") ?: throw PushKeyException("앱 등록 파일(google-services.json)이 아닙니다")
        val client = g.arr("client").mapNotNull { it as? JsonObject }.firstOrNull { it.obj("client_info")?.obj("android_client_info")?.str("package_name") == APP_PACKAGE }
            ?: throw PushKeyException("google-services.json 에 $APP_PACKAGE 앱이 없습니다. Firebase 에서 안드로이드 앱을 이 이름으로 등록한 뒤 파일을 다시 받아 주세요")
        val s = json(service)?.takeIf { it.str("type") == "service_account" } ?: throw PushKeyException("서비스 계정 열쇠 파일(비공개 키)이 아닙니다")
        if (s.str("project_id") != project) throw PushKeyException("두 파일의 프로젝트가 서로 다릅니다 ($project / ${s.str("project_id")})")
        val private = try {
            val pem = s.str("private_key").orEmpty().replace(Regex("-----[A-Z ]+-----|\\s"), "")
            KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem)))
        } catch (_: Exception) {
            throw PushKeyException("서비스 계정 파일 안의 열쇠가 망가져 있습니다. 새로 만들어 받아 주세요")
        }
        return Keys(
            project, info.str("project_number").orEmpty(), client.obj("client_info")?.str("mobilesdk_app_id").orEmpty(),
            client.arr("api_key").firstNotNullOfOrNull { (it as? JsonObject)?.str("current_key") }.orEmpty(), s.str("client_email").orEmpty(), s.str("private_key_id"), private,
        )
    }

    /** 두 파일을 확인하고(구글에 한 번 물어본다) 저장한다. 맞지 않으면 [PushKeyException] — 쓰던 것은 그대로 */
    @Synchronized
    fun setKeys(google: String, service: String) {
        val k = parse(google, service)
        val access = try {
            token(k)
        } catch (e: IOException) {
            throw PushKeyException("구글이 이 열쇠를 받아 주지 않았습니다 (${e.message})")
        }
        // 보내지 않는 시늉으로: 없는 폰이라는 답(400·404)이 오면 푸시를 쓸 수 있는 것이다
        val r = try {
            post(k, access, jsonOf("validate_only" to true, "message" to jsonOf("fid" to "jamsucraft-check-00000", "data" to jsonOf("e" to "-"))))
        } catch (e: IOException) {
            throw PushKeyException("구글 푸시에 닿지 못했습니다 (${e.message})")
        }
        if (r.statusCode() !in setOf(200, 400, 404)) {
            throw PushKeyException("구글 푸시(Firebase Cloud Messaging API)를 쓸 수 없는 프로젝트입니다 (${r.statusCode()} ${errorName(r)}). Firebase 콘솔의 프로젝트 설정 → 클라우드 메시징에서 켜져 있는지 봐 주세요")
        }
        file.writeAtomic(vault.seal(jsonOf("google" to google, "service" to service).toString()))
        keys = k
        saved = Access(access, clock() + 50 * 60_000L)
        Log.i("[알림] 폰 알림 준비됨 (구글 프로젝트 ${k.project})")
    }

    @Synchronized
    fun clearKeys() {
        keys = null
        saved = null
        file.delete()
    }

    /** 앱이 구글에 등록할 때 쓰는 값 (비밀이 아니다). [mine] = 이 폰의 지금 등록 */
    fun helloJson(mine: PushRec?): JsonObject? {
        val k = keys ?: return null
        return jsonOf("project" to k.project, "sender" to k.sender, "app" to k.app, "key" to k.apiKey, "mine" to mine?.let { jsonOf("fid" to it.fid, "whisper" to it.whisper, "death" to it.death) })
    }

    // ------------------------------------------------------------ 보내기

    /**
     * [memberId] 회원의 폰들에 알린다. [inside] = 그 잠수에 들어와 있는 폰들(토큰 해시) — 있으면 그 폰에만, 없으면(웹·게임에서 켠 잠수) 모두.
     * 잠금 안(네트워크 스레드)에서 부르므로 줄만 세운다.
     */
    fun send(memberId: String, inside: Collection<String>, note: PushNote, wants: (PushRec) -> Boolean) {
        if (!on) return
        val to = store.tokensOf(memberId).filter { t -> t.push != null && (inside.isEmpty() || t.hash in inside) && wants(t.push) }
        if (to.isEmpty() || !allow("${note.kind} $memberId")) return
        for (t in to) if (worker.queue.size < MAX_QUEUE) queue(t.hash, t.push!!, note, 0)
    }

    private fun allow(what: String): Boolean {
        val now = clock()
        var ok = false
        next.compute(what) { _, t ->
            val from = maxOf(t ?: 0L, now)
            ok = from + STEP_MS - now <= BURST * STEP_MS
            if (ok) from + STEP_MS else t
        }
        return ok
    }

    private fun queue(hash: String, to: PushRec, note: PushNote, tries: Int) {
        try {
            worker.schedule({
                val why = attempt(hash, to, note)
                if (why == AGAIN && tries < RETRY_MS.size - 1) queue(hash, to, note, tries + 1)
            }, if (tries == 0) 0L else RETRY_MS[tries], TimeUnit.MILLISECONDS)
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // 서버가 꺼지는 중
        }
    }

    /** 한 번 보낸다. null = 갔음, [AGAIN] = 조금 뒤 다시, 그 밖은 까닭. 구글이 모르는 폰이면 등록을 지운다 */
    private fun attempt(hash: String, to: PushRec, note: PushNote): String? {
        val k = keys ?: return "push_off"
        // 줄을 선 사이에 로그아웃했거나 등록을 바꿨으면 보내지 않는다
        if (store.tokenOf(hash)?.push?.fid != to.fid) return "not_registered"
        val body = jsonOf("message" to jsonOf("fid" to to.fid, "android" to jsonOf("priority" to "HIGH", "ttl" to "86400s"), "data" to jsonOf("e" to PushBox.seal(note, to.key))))
        try {
            var r = post(k, access(k), body)
            if (r.statusCode() == 401) {
                saved = null
                r = post(k, access(k), body)
            }
            val name = if (r.statusCode() == 200) return null else errorName(r)
            if (r.statusCode() == 404 || name == "SENDER_ID_MISMATCH") {
                store.setPush(hash, null, only = to.fid)
                return "not_registered"
            }
            complain("${r.statusCode()} $name")
            return if (r.statusCode() == 429 || r.statusCode() >= 500) AGAIN else "push_failed"
        } catch (e: IOException) {
            complain("${e.javaClass.simpleName} ${e.message}")
            return AGAIN
        }
    }

    /** 이 폰에 시험 알림을 바로 보낸다. null = 구글이 받았음, 아니면 까닭 (push_off·not_registered·push_failed) */
    fun test(hash: String): String? {
        if (!on) return "push_off"
        val to = store.tokenOf(hash)?.push ?: return "not_registered"
        return attempt(hash, to, PushNote("test", null, "", atMs = clock())).let { if (it == AGAIN) "push_failed" else it }
    }

    /** 구글이 잠깐 안 될 때 줄마다 찍지 않게 10분에 한 번 */
    private fun complain(why: String) {
        val now = clock()
        if (now - loggedAt < 600_000) return
        loggedAt = now
        Log.w("[알림] 구글 푸시가 보내지지 않습니다: $why")
    }

    // ------------------------------------------------------------ 구글과 이야기하기

    private class Access(val token: String, val until: Long)
    @Volatile private var saved: Access? = null

    private fun access(k: Keys): String {
        saved?.let { if (clock() < it.until) return it.token }
        return token(k).also { saved = Access(it, clock() + 50 * 60_000L) }
    }

    /** 서비스 계정 열쇠로 접근 열쇠(한 시간짜리)를 받는다 */
    private fun token(k: Keys): String {
        val now = clock() / 1000
        val enc = Base64.getUrlEncoder().withoutPadding()
        fun part(o: JsonObject) = enc.encodeToString(o.toString().toByteArray())
        val head = part(jsonOf("alg" to "RS256", "typ" to "JWT", "kid" to k.keyId)) + "." +
            part(jsonOf("iss" to k.email, "scope" to "https://www.googleapis.com/auth/firebase.messaging", "aud" to TOKEN_URL, "iat" to now, "exp" to now + 3600))
        val sign = Signature.getInstance("SHA256withRSA").run { initSign(k.private); update(head.toByteArray()); enc.encodeToString(sign()) }
        val form = "grant_type=" + URLEncoder.encode("urn:ietf:params:oauth:grant-type:jwt-bearer", "UTF-8") + "&assertion=$head.$sign"
        val r = ask(HttpRequest.newBuilder(URI.create(FAKE?.let { "$it/token" } ?: TOKEN_URL)).header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(form)))
        val o = try { JsonParser.parseString(r.body()) as? JsonObject } catch (_: Exception) { null }
        return o?.str("access_token") ?: throw IOException("${r.statusCode()} ${o?.str("error") ?: ""}".trim())
    }

    private fun post(k: Keys, access: String, body: JsonObject): HttpResponse<String> =
        ask(HttpRequest.newBuilder(URI.create("${FAKE ?: FCM_URL}/v1/projects/${k.project}/messages:send")).header("Authorization", "Bearer $access").header("Content-Type", "application/json; charset=utf-8")
            .POST(HttpRequest.BodyPublishers.ofString(body.toString())))

    private fun ask(b: HttpRequest.Builder): HttpResponse<String> = try {
        http.send(b.timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString())
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        throw IOException("멈춤")
    }

    /** FCM 오류 이름 (UNREGISTERED 등), 없으면 상태 이름 */
    private fun errorName(r: HttpResponse<String>): String {
        val e = try { (JsonParser.parseString(r.body()) as? JsonObject)?.obj("error") } catch (_: Exception) { null } ?: return ""
        return e.arr("details").firstNotNullOfOrNull { (it as? JsonObject)?.str("errorCode") } ?: e.str("status").orEmpty()
    }

    companion object {
        const val APP_PACKAGE = "kr.jamsuham.app"
        private const val TOKEN_URL = "https://oauth2.googleapis.com/token"
        private const val FCM_URL = "https://fcm.googleapis.com"
        /** 시험에서 구글 대신 (`-Djamsu.googleUrl`) */
        private val FAKE: String? get() = System.getProperty("jamsu.googleUrl")
        private const val AGAIN = "again"
        private val RETRY_MS = longArrayOf(0, 1_000, 5_000)
        private const val MAX_QUEUE = 500
        private const val BURST = 20
        private const val STEP_MS = 3_000L
        private val FID = Regex("[A-Za-z0-9_:-]{10,300}")
        fun validFid(s: String) = FID.matches(s)
    }
}
