package kr.jamsuham.cloud

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kr.jamsuham.core.cloud.long
import kr.jamsuham.core.cloud.str
import kr.jamsuham.core.report.ErrorReport
import net.raphimc.minecraftauth.java.JavaAuthManager
import net.raphimc.minecraftauth.msa.model.MsaToken
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.time.Duration
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/**
 * 돌아오는 방식의 마이크로소프트 로그인: 인증 코드 + PKCE(S256) + state, 비밀값 없는 공개 클라이언트 (설계 6.2).
 * [start] 가 state 기록(PKCE 값·모드·계정 추가면 시작한 회원과 기기)을 남기고 마이크로소프트 로그인 주소를 돌려준다 →
 * 마이크로소프트가 [callbackUrl] 로 돌려보내면 [finish] 가 기록을 한 번만 꺼내 코드를 토큰으로 바꾸고 마인크래프트 프로필을 확인한다.
 * 기록은 메모리에만 둔다 (서버를 다시 켜면 진행 중이던 로그인은 처음부터). 코드·토큰·PKCE 값·state·nonce 는 기록(로그)에 남기지 않는다.
 */
class RedirectLogin(
    private val config: Config,
    private val auth: MsAuth,
    private val ttlMs: Long = java.lang.Long.getLong("jamsu.loginStateTtlMs", 600_000L),
) {
    private val msa = auth.msaConfig

    /** publicUrl 이 쓸 수 있는 값이고 client ID 가 있음 */
    val enabled: Boolean = config.publicUrl.isNotEmpty() && msa != null

    /** 마이크로소프트가 돌려보낼 주소 (Azure 앱에 이 글자 그대로 등록한 것) */
    val callbackUrl: String = config.publicUrl + "/api/login/callback"

    // 시험 모드(-Djamsu.devLogin=true)에서만 가짜 마이크로소프트 주소로 바꿀 수 있다
    private val authorizeUrl = devOverride("jamsu.msAuthorizeUrl") ?: AUTHORIZE_URL
    private val tokenUrl = devOverride("jamsu.msTokenUrl") ?: TOKEN_URL

    private fun devOverride(key: String): String? = System.getProperty(key)?.takeIf { config.devLogin && it.isNotBlank() }

    class Started(val url: String, val nonce: String)

    class Done(val mode: String, val memberId: String?, val tokenHash: String?, val profile: MsAuth.Profile, val sealed: String?, val dev: Boolean)

    /** 진행 중인 로그인 하나. [nonceHash] = 시작한 브라우저에만 쿠키로 준 값의 SHA-256, [ip] = 시작한 쪽 (대기 수 제한용) */
    private class Pending(
        val nonceHash: ByteArray,
        val verifier: String,
        val mode: String,
        val memberId: String?,
        val tokenHash: String?,
        val ip: String,
        @Volatile var createdAt: Long,
    )

    /** state → 진행 중인 로그인 */
    private val pending = ConcurrentHashMap<String, Pending>()

    private val http: HttpClient = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(20)).build()

    /**
     * 로그인을 시작한다. [mode] = signin | link, link 면 [memberId]·[tokenHash] = 시작한 회원과 기기
     * (마이크로소프트에서 돌아올 때는 Strict 세션 쿠키가 실리지 않으므로 여기 적어 둔다).
     * 브라우저는 [Started.url] 로 보내고 [Started.nonce] 는 그 브라우저에만 쿠키로 준다.
     */
    @Throws(LoginException::class)
    fun start(mode: String, memberId: String?, tokenHash: String?, ip: String): Started {
        val cfg = msa ?: throw LoginException("not_configured", NOT_CONFIGURED)
        sweep()
        val state = randomToken()
        val nonce = randomToken()
        val verifier = randomToken()
        // 세기와 넣기를 한 번에 (동시에 여러 번 시작해도 한도를 넘지 않게)
        synchronized(pending) {
            if (pending.size >= MAX_PENDING || pending.values.count { it.ip == ip } >= MAX_PENDING_PER_IP) {
                throw LoginException("busy", "로그인 요청이 너무 많습니다. 잠시 뒤 다시 시도해 주세요")
            }
            pending[state] = Pending(sha256(nonce), verifier, mode, memberId, tokenHash, ip, System.currentTimeMillis())
        }
        val url = authorizeUrl + "?" + form(
            "client_id" to cfg.clientId,
            "response_type" to "code",
            "redirect_uri" to callbackUrl,
            "response_mode" to "query",
            "scope" to cfg.scope,
            "state" to state,
            "code_challenge" to b64url(sha256(verifier)),
            "code_challenge_method" to "S256",
            "prompt" to "select_account",
        )
        return Started(url, nonce)
    }

    /**
     * 마이크로소프트에서 돌아왔을 때 ([nonce] = 브라우저의 쿠키 값). 기록은 한 번만 꺼낸다 (같은 주소를 다시 열면 state 오류).
     * 쿠키가 없거나 다른 브라우저의 것이면 기록을 지우지 않는다 — 진짜 브라우저의 로그인은 그대로 끝낼 수 있게.
     */
    @Throws(LoginException::class)
    fun finish(state: String?, code: String?, error: String?, nonce: String?): Done {
        val rec = state?.let { pending[it] } ?: throw stateError()
        if (System.currentTimeMillis() - rec.createdAt > ttlMs) {
            pending.remove(state, rec)
            throw stateError()
        }
        if (nonce == null || !MessageDigest.isEqual(sha256(nonce), rec.nonceHash)) throw stateError()
        if (!pending.remove(state, rec)) throw stateError()
        if (error == "access_denied") throw LoginException("access_denied", "로그인을 취소했습니다")
        if (error != null || code.isNullOrEmpty()) throw LoginException("ms_error", MS_ERROR)
        val cfg = msa ?: throw LoginException("not_configured", NOT_CONFIGURED)
        val t = exchange(cfg.clientId, cfg.scope, code, rec.verifier)
        if (config.devLogin && t.access.startsWith("dev:")) {
            val profile = try {
                auth.devProfile(t.access.removePrefix("dev:"))
            } catch (_: IllegalArgumentException) {
                throw LoginException("ms_error", MS_ERROR)
            }
            return Done(rec.mode, rec.memberId, rec.tokenHash, profile, null, dev = true)
        }
        val began = System.nanoTime()
        val (checked, profile) = try {
            auth.finish(
                JavaAuthManager.create(auth.http()).msaApplicationConfig(cfg.withRedirectUri(callbackUrl))
                    .login(MsaToken(System.currentTimeMillis() + t.expiresIn * 1000, t.access, t.refresh)),
            )
        } catch (e: LoginException) {
            // 여기까지 왔으면 코드 → 토큰은 된 것이다 (공개 클라이언트로 받아 줌). 오류 코드와 걸린 시간, 원인 (토큰 같은 값은 가림)
            Log.w("마이크로소프트 로그인 실패 (마인크래프트 단계, ${since(began)}): ${e.code}" + (e.cause?.let { " — " + causeOf(it) } ?: ""))
            throw e
        } catch (e: Exception) {
            // 라이브러리의 다른 오류 (기기 코드 로그인의 같은 단계도 모두 실패로 본다)
            Log.w("마이크로소프트 로그인 실패 (마인크래프트 단계, ${since(began)}): ms_error — ${causeOf(e)}")
            throw LoginException("ms_error", MS_ERROR)
        }
        return Done(rec.mode, rec.memberId, rec.tokenHash, profile, auth.seal(checked), dev = false)
    }

    /** 만료된 기록을 치운다 (로그인을 시작할 때마다) */
    fun sweep() {
        val now = System.currentTimeMillis()
        pending.entries.removeIf { now - it.value.createdAt > ttlMs }
    }

    /** 시험 전용: 기록을 [byMs] 만큼 오래된 것으로 만든다 (하네스는 다른 모듈이라 internal 을 부를 수 없어 공개) */
    fun ageForTest(state: String, byMs: Long) {
        pending[state]?.let { it.createdAt -= byMs }
    }

    private class Tokens(val access: String, val refresh: String, val expiresIn: Long)

    /**
     * 코드를 토큰으로 바꾼다: 폼 POST 하나 (20초). 라이브러리의 코드 요청은 code_verifier 를 보내지 않아서 직접 보낸다. 비밀값은 없다.
     * 실패하면 ms_error — 기록에는 HTTP 상태와 오류 코드만 (Azure 의 AADSTS 번호로 원인을 안다. 7000218 = 비밀값을 요구함)
     */
    private fun exchange(clientId: String, scope: String, code: String, verifier: String): Tokens {
        val req = HttpRequest.newBuilder(URI.create(tokenUrl))
            .timeout(Duration.ofSeconds(20))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .header("Accept", "application/json")
            .POST(
                HttpRequest.BodyPublishers.ofString(
                    form(
                        "client_id" to clientId,
                        "grant_type" to "authorization_code",
                        "code" to code,
                        "redirect_uri" to callbackUrl,
                        "code_verifier" to verifier,
                        "scope" to scope,
                    ),
                ),
            )
            .build()
        val began = System.nanoTime()
        val res = try {
            http.send(req, HttpResponse.BodyHandlers.ofString())
        } catch (e: IOException) {
            Log.w("마이크로소프트 로그인 실패 (토큰 요청, ${since(began)}): 연결하지 못함 (${e.javaClass.simpleName})")
            throw LoginException("ms_error", MS_ERROR)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw LoginException("ms_error", MS_ERROR)
        }
        val o = try {
            JsonParser.parseString(res.body()) as? JsonObject
        } catch (_: Exception) {
            null
        }
        val access = o?.str("access_token")?.takeIf { it.isNotBlank() }
        val refresh = o?.str("refresh_token")?.takeIf { it.isNotBlank() }
        val expiresIn = o?.long("expires_in")
        if (res.statusCode() != 200 || access == null || refresh == null || expiresIn == null) {
            val aadsts = o?.str("error_description")?.let { AADSTS.find(it)?.value }
            Log.w("마이크로소프트 로그인 실패 (토큰 요청, ${since(began)}): HTTP ${res.statusCode()} ${o?.str("error").orEmpty()} ${aadsts.orEmpty()}".trimEnd())
            throw LoginException("ms_error", MS_ERROR)
        }
        return Tokens(access, refresh, expiresIn)
    }

    private fun stateError() = LoginException("state", "로그인 시간이 지났거나 다른 브라우저에서 시작한 로그인입니다. 처음부터 다시 해 주세요")

    companion object {
        const val AUTHORIZE_URL = "https://login.microsoftonline.com/consumers/oauth2/v2.0/authorize"
        const val TOKEN_URL = "https://login.microsoftonline.com/consumers/oauth2/v2.0/token"
        /** 대기 중인 로그인: 전체, 시작한 쪽(IP) 하나 */
        private const val MAX_PENDING = 2000
        private const val MAX_PENDING_PER_IP = 10
        private const val MS_ERROR = "마이크로소프트 로그인에 실패했습니다. 잠시 뒤 다시 시도해 주세요"
        private const val NOT_CONFIGURED = "이 서버에는 마이크로소프트 로그인이 설정되어 있지 않습니다"
        private val AADSTS = Regex("AADSTS\\d+")

        /** 걸린 시간 (기록용, 예: 1.2초) */
        private fun since(began: Long): String = String.format(java.util.Locale.ROOT, "%.1f초", (System.nanoTime() - began) / 1e9)

        /** 기록에 남길 원인: 예외 사슬의 종류·메시지 4겹까지 한 줄로, 600자 (토큰처럼 보이는 값·메일 주소는 가림 — ErrorReport.scrub) */
        private fun causeOf(t: Throwable): String = ErrorReport.scrub(
            generateSequence(t) { it.cause }.take(4).joinToString(" ← ") { "${it.javaClass.simpleName}: ${it.message.orEmpty()}" }
                .replace(Regex("\\s+"), " "),
        ).take(600)

        private fun sha256(s: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))

        private fun b64url(b: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(b)

        /** 주소 매개변수·폼 본문 (application/x-www-form-urlencoded) */
        private fun form(vararg pairs: Pair<String, String>): String =
            pairs.joinToString("&") { (k, v) -> k + "=" + URLEncoder.encode(v, Charsets.UTF_8) }
    }
}
