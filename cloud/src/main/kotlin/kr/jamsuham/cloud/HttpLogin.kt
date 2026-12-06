package kr.jamsuham.cloud

import com.sun.net.httpserver.HttpExchange
import java.net.URLDecoder
import java.net.URLEncoder

// 돌아오는 방식의 마이크로소프트 로그인 경로 (설계 6.2): GET login/start → 마이크로소프트 → GET login/callback.
// 브라우저가 주소를 옮겨 오는 요청이라 실패도 JSON 이 아니라 첫 화면으로 보내는 짧은 안내 페이지로 답하고,
// 결과는 주소의 # 뒤에 적는다 (화면이 읽어 알린다. # 뒤는 프록시 기록에 남지 않는다).

/** 로그인을 시작한 브라우저를 알아보는 쿠키 (state 기록과 짝). 마이크로소프트에서 돌아오는 이동은 다른 사이트에서 시작돼 Strict 쿠키가 실리지 않으므로 Lax */
private const val OAUTH_COOKIE = "jamsu_oauth"

/** 안내 페이지가 # 뒤에 적는 오류 코드의 모양 */
private val ERROR_CODE = Regex("[a-z_]+")

/** GET login/start?mode=signin|link → 마이크로소프트 로그인 주소로 302 */
internal fun HttpApi.loginStart(ex: HttpExchange, ip: String) {
    val error = try {
        limit("loginStart:$ip", 20, 600)
        if (!redirect.enabled) throw LoginException("not_configured", "이 서버에는 마이크로소프트 로그인이 설정되어 있지 않습니다")
        val mode = queryOf(ex)["mode"]
        if (mode != "signin" && mode != "link") throw LoginException("bad_request", "mode 는 signin 또는 link 입니다")
        // 계정 추가는 로그인한 회원만 (마이크로소프트로 보내기 전에 확인한다)
        val w = if (mode == "link") who(ex) else null
        val s = redirect.start(mode, w?.member?.id, w?.token?.hash, ip)
        ex.responseHeaders.add("Set-Cookie", oauthCookie(ex, s.nonce, 600))
        ex.responseHeaders.set("Location", s.url)
        ex.responseHeaders.set("Cache-Control", "no-store")
        ex.sendResponseHeaders(302, -1)
        return
    } catch (e: LoginException) {
        e.code
    } catch (e: ApiError) {
        e.code
    }
    sendLoginPage(ex, errorTarget(error))
}

/** GET login/callback?code&state (또는 error) → 로그인·계정 추가를 마치고 첫 화면으로 */
internal fun HttpApi.loginCallback(ex: HttpExchange, ip: String) {
    // 이 브라우저의 state 쿠키는 결과와 상관없이 지운다 (기록은 한 번만 쓰인다)
    ex.responseHeaders.add("Set-Cookie", oauthCookie(ex, "", 0))
    val target = try {
        limit("loginCallback:$ip", 30, 600)
        val q = queryOf(ex)
        val done = redirect.finish(q["state"], q["code"], q["error"], cookie(ex, OAUTH_COOKIE))
        if (done.mode == "link") {
            linkAccount(done)
        } else {
            logIn(ex, done.profile, done.sealed, done.dev, "web", null)
            "/"
        }
    } catch (e: LoginException) {
        errorTarget(e.code)
    } catch (e: ApiError) {
        errorTarget(e.code)
    }
    sendLoginPage(ex, target)
}

/**
 * 계정 추가의 마무리: 시작한 기기가 아직 로그인해 있고 기록의 회원 것일 때만 붙인다 (그 사이 로그아웃·기기 정리·탈퇴했으면 login_required).
 * 돌아온 요청에는 Strict 세션 쿠키가 실리지 않아서 회원은 state 기록으로 안다.
 */
private fun HttpApi.linkAccount(done: RedirectLogin.Done): String {
    val member = done.memberId?.let { store.member(it) }
    // 그 회원의 살아 있는 기기 가운데 시작한 기기가 있는지 (= 토큰이 살아 있고 그 토큰의 회원이 기록의 회원)
    if (member == null || store.tokensOf(member.id).none { it.hash == done.tokenHash }) {
        throw LoginException("login_required", "로그인이 풀렸습니다. 다시 로그인한 뒤 계정을 추가해 주세요")
    }
    return when (val r = members.link(member, done.profile, done.sealed, done.dev)) {
        is LinkResult.Linked -> "/#linked=" + URLEncoder.encode(r.account.name, Charsets.UTF_8) + if (r.movedFrom != null) "&moved=1" else ""
        LinkResult.TooMany -> errorTarget("limit_accounts")
    }
}

/** state 쿠키 ([maxAge] 0 = 지우기) */
private fun HttpApi.oauthCookie(ex: HttpExchange, value: String, maxAge: Int): String =
    "$OAUTH_COOKIE=$value; Max-Age=$maxAge; Path=/api/login; HttpOnly; SameSite=Lax" + if (isHttps(ex)) "; Secure" else ""

/** 오류 코드를 # 뒤에 적은 첫 화면 주소 (영문 소문자와 _ 가 아닌 코드는 ms_error 로) */
private fun errorTarget(code: String): String = "/#login_error=" + (code.takeIf { ERROR_CODE.matches(it) } ?: "ms_error")

/**
 * 첫 화면으로 보내는 짧은 페이지 (200 + meta refresh). 다른 사이트에서 시작된 이동(마이크로소프트 → 콜백)의 끝에서 302 로 보내면
 * 방금 받은 Strict 세션 쿠키가 첫 화면 요청에 실리지 않아 로그아웃된 것처럼 보인다 (설계 6.2). CSP 는 meta refresh 를 막지 않는다
 */
private fun sendLoginPage(ex: HttpExchange, target: String) {
    val url = escapeHtml(target)
    val bytes = ("<!DOCTYPE html><html lang=\"ko\"><meta charset=\"utf-8\"><meta http-equiv=\"refresh\" content=\"0;url=$url\">" +
        "<title>잠수크래프트</title><p>잠시만 기다려 주세요… <a href=\"$url\">계속</a></p></html>").toByteArray(Charsets.UTF_8)
    ex.responseHeaders.set("Content-Type", "text/html; charset=utf-8")
    ex.responseHeaders.set("Cache-Control", "no-store")
    ex.sendResponseHeaders(200, bytes.size.toLong())
    ex.responseBody.use { it.write(bytes) }
}

private fun escapeHtml(s: String): String =
    s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")

/** 주소의 매개변수 (같은 이름이 여럿이면 처음 것, 잘못 인코딩된 것은 건너뛴다) */
internal fun queryOf(ex: HttpExchange): Map<String, String> {
    val out = HashMap<String, String>()
    for (part in (ex.requestURI.rawQuery ?: "").split('&')) {
        val i = part.indexOf('=')
        if (i <= 0) continue
        try {
            out.putIfAbsent(URLDecoder.decode(part.substring(0, i), Charsets.UTF_8), URLDecoder.decode(part.substring(i + 1), Charsets.UTF_8))
        } catch (_: IllegalArgumentException) {
        }
    }
    return out
}
