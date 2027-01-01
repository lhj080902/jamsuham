package kr.jamsuham.cloud

import com.sun.net.httpserver.HttpExchange
import kr.jamsuham.core.cloud.bool
import kr.jamsuham.core.cloud.str

// 게임(마인크래프트 모드, 3.10.0)과 폰 앱(3.11.0)의 연결 경로: 웹에서(게임 것은 연결한 앱에서도, 3.11.2) 만든 코드를 한 번 적으면 그 기기의 토큰(kind "game"·"app")을 준다.
// 게임 토큰으로는 [gameMay], 앱 토큰으로는 [appMay] 에 적은 것만 된다 — 훔쳐 가도 계정·이용권에는 (게임이면 채팅·명령어에도) 손대지 못하게.

/** 게임을 켤 때마다(폰은 잠수를 켤 때마다) 새로 만드는 번호 */
private val RUN = Regex("[A-Za-z0-9_-]{8,40}")

internal fun runOf(raw: String?): String = raw?.takeIf { RUN.matches(it) } ?: throw ApiError(400, "bad_request", "실행 번호(run)가 올바르지 않습니다")

private val OPS_READ = setOf("summary", "deposits", "members")

/** 게임용 토큰으로 이 요청을 해도 되는지. 여기에 적지 않은 경로는 모두 안 된다. [ops] = 이 기기에서 운영 기능을 쓸 수 있는지 */
internal fun gameMay(method: String, seg: List<String>, query: Map<String, String>, ops: Boolean): Boolean {
    val get = method == "GET"
    val post = method == "POST"
    return when (seg[0]) {
        "events" -> get && seg.size == 1 && query["only"] == "control"
        "presence", "logout" -> post && seg.size == 1
        "servers" -> method == "PUT" && seg.size == 2 || post && seg.size == 3 && (seg[2] == "start" || seg[2] == "stop")
        "admin" -> ops && (
            get && seg.size == 2 && seg[1] in OPS_READ ||
                post && seg.size == 4 && (seg[1] == "deposits" && (seg[3] == "confirm" || seg[3] == "reject") || seg[1] == "members" && (seg[3] == "extend" || seg[3] == "set"))
            )
        else -> false
    }
}

/** 앱이 서버 하나에 할 수 있는 것 (servers/{id}/ 뒤, POST) */
private val APP_SERVER = setOf(
    "start", "leave", "stop", "chat", "suggest", "move", "map", "door", "npc", "waypoints", "waypoints/remove", "menu/click", "menu/open", "menu/close", "window/press", "death/clear",
    "inventory/use", "inventory/drop", "inventory/lock",
)

/** 앱용 토큰으로 이 요청을 해도 되는지 (3.11.0). 여기에 적지 않은 경로는 모두 안 된다: 계정·이용권·기기·운영은 웹에서만 */
internal fun appMay(method: String, seg: List<String>): Boolean {
    val get = method == "GET"
    val post = method == "POST"
    return when (seg[0]) {
        "events" -> get && seg.size == 1
        "presence", "logout", "settings" -> post && seg.size == 1
        // 게임에 적을 코드 (3.11.2). 게임이 할 수 있는 것은 앱도 다 할 수 있으므로, 앱이 만든 코드는 게임에만 쓸 수 있게 하고 ([LinkCodes.Code.app]), 그 앱을 웹에서 로그아웃시키면 그 게임도 함께 로그아웃된다
        "link" -> post && seg.size == 2 && seg[1] == "code"
        // 이 폰의 푸시 등록 (3.15.0)
        "push" -> seg.size == 1 && (post || method == "DELETE") || post && seg.size == 2 && seg[1] == "test"
        "blocks" -> (get || post) && seg.size == 1 || post && seg.size == 2 && seg[1] == "remove"
        // 건의·문의 (3.13.0): 보낸 사진을 다시 보는 것은 웹에서만
        "feedback" -> when (seg.size) {
            1 -> get || post
            2 -> method == "DELETE"
            3 -> post && seg[2] in setOf("pics", "messages", "seen")
            else -> false
        }
        "servers" -> when (seg.size) {
            2 -> method == "PUT" || method == "DELETE"
            3 -> post && seg[2] in APP_SERVER || get && seg[2] == "waypoints"
            4 -> post && "${seg[2]}/${seg[3]}" in APP_SERVER
            else -> false
        }
        else -> false
    }
}

/** 기기 목록에 보일 이름: "26.4.1 (Windows)". 로그인 없이 온 값이라 글자를 가려 받는다 */
private fun gameName(version: String?, os: String?): String {
    fun clean(s: String?) = s.orEmpty().filter { it.isLetterOrDigit() && it.code < 128 || it in " ._-" }.trim().take(20)
    val v = clean(version).ifEmpty { "마인크래프트" }
    val o = clean(os)
    return if (o.isEmpty()) v else "$v ($o)"
}

/** 웹에 로그인한 화면만 (약관 동의까지) */
private fun HttpApi.webOnly(ex: HttpExchange): Who =
    whoAgreed(ex).also { if (it.token.kind != "web") throw ApiError(403, "not_allowed", "웹에서만 할 수 있습니다") }

/** link/code (웹과 앱에서 만들기) · link/claim (게임·앱에서 쓰기, 로그인 없음) */
internal fun HttpApi.linkRoute(ex: HttpExchange, ip: String, b: String?, c: String?, method: String) {
    when {
        b == "code" && c == null && method == "POST" -> {
            val w = whoAgreed(ex)
            limit("linkcode:${w.member.id}", 10, 600, "연결 코드를 너무 많이 만들었습니다. 10분 뒤 다시 시도해 주세요")
            val (code, until) = linkCodes.create(w.member.id, w.token.uuid, w.token.hash.takeIf { w.token.kind != "web" })
            ok(ex, "code" to code, "expiresAt" to until)
        }

        b == "claim" && c == null && method == "POST" -> {
            // 틀린 것만 센다: 이미 찼으면 맞는 코드여도 받지 않는다
            val key = "linkfail:$ip"
            if (isBlocked(key, 10, 600)) throw ApiError(429, "rate_limited", "연결 코드를 너무 많이 틀렸습니다. 10분 뒤 다시 시도해 주세요")
            val o = body(ex)
            val kind = o.str("client")
            if (kind != "game" && kind != "app") throw ApiError(400, "bad_request", "연결할 프로그램이 올바르지 않습니다")
            val found = linkCodes.claim(o.str("code").orEmpty(), kind)
            // 코드를 만든 뒤 탈퇴했거나 약관이 바뀌었거나, 코드를 만든 폰을 로그아웃시켰으면 쓸 수 없다
            val member = found?.takeIf { it.app == null || store.tokenAlive(it.app) }?.let { store.member(it.memberId) }?.takeIf { it.termsVersion >= TERMS_VERSION }
            val acc = member?.let { m -> store.account(found.account)?.takeIf { it.memberId == m.id } ?: store.accountsOf(m.id).firstOrNull() }
            if (member == null || acc == null) {
                countFailure(key, 10, 600)
                throw ApiError(400, "bad_code", "코드가 맞지 않거나 시간이 지났습니다. ${if (kind == "game") "웹이나 폰 앱에서" else "웹에서"} 새로 만들어 주세요")
            }
            val token = issue(ex, member, acc, kind, if (kind == "game") gameName(o.str("version"), o.str("os")) else o.str("device"), found.app)
            // 바로 이 순간에 그 폰을 로그아웃시켰으면 이 게임도 (DataStore.revokeDevice 가 못 봤을 수 있다)
            if (found.app != null && !store.tokenAlive(found.app)) store.revokeToken(sha256Hex(token))
            Log.i("${if (kind == "game") "게임" else "앱"} 연결: ${member.name}")
            ok(ex, "token" to token, "member" to jsonOf("name" to member.name))
        }

        else -> throw ApiError(404, "not_found", "없는 주소입니다")
    }
}

/** 게임이 "이 서버에서 플레이 중"(또는 나왔다)을 알린다 */
internal fun HttpApi.gamePresence(ex: HttpExchange, w: Who) {
    limit("presence:${w.member.id}", 240, 60)
    val o = body(ex)
    val run = runOf(o.str("run"))
    val sid = o.str("playing")
    if (sid == null) {
        sessions.notPlaying(w.member.id, w.token, run)
        ok(ex, "took" to false, "leave" to false)
        return
    }
    val r = sessions.playing(w.member.id, w.token, run, sid) ?: throw ApiError(404, "not_found", "서버를 찾을 수 없습니다")
    ok(ex, "took" to r.took, "leave" to r.leave)
}

/** 폰이 "이 서버에서 잠수 중"(또는 들어가려 한다·쉬는 중·나왔다)을 알린다 (3.11.0). take 는 그 자리의 다른 쪽이 나올 때까지 이 요청을 붙잡는다 */
internal fun HttpApi.phonePresence(ex: HttpExchange, w: Who) {
    limit("presence:${w.member.id}", 240, 60)
    val o = body(ex)
    val run = runOf(o.str("run"))
    val sid = o.str("playing")
    val r = if (sid == null) {
        sessions.notPlaying(w.member.id, w.token, run)
        SeatReply(leave = false, rest = false)
    } else {
        val take = o.bool("take") == true
        if (take) limit("take:${w.member.id}", 20, 60)
        sessions.phone(w.member.id, w.token, run, sid, take, o.bool("rest") == true) ?: throw ApiError(404, "not_found", "서버를 찾을 수 없습니다")
    }
    ok(ex, "leave" to r.leave, "rest" to r.rest, "holder" to r.holder, "label" to r.label)
}

/** devices/{id}/ops: 그 게임 기기에서 운영 기능을 쓰게 할지. 웹에 로그인한 주인·관리자만 */
internal fun HttpApi.deviceOps(ex: HttpExchange, id: String) {
    val w = webOnly(ex)
    if (roles.of(w.member) == Role.NONE) throw ApiError(403, "forbidden", "운영자만 쓸 수 있습니다")
    val on = body(ex).bool("on") ?: throw ApiError(400, "bad_request", "켤지 끌지(on)가 없습니다")
    val t = store.setOps(w.member.id, id, on) ?: throw ApiError(404, "not_found", "기기를 찾을 수 없습니다")
    Log.i("[운영] ${w.member.name}: ${t.label} 에서 운영 ${if (on) "허용" else "끔"}")
    sessions.opsChanged(w.member.id)
    ok(ex)
}
