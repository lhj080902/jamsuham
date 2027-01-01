package kr.jamsuham.cloud

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.sun.net.httpserver.HttpExchange
import kr.jamsuham.core.cloud.str
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore

// 건의·문의 (3.13.0). 회원: feedback…, 규칙과 저장은 [Feedback].
// 약관에 동의한 회원이면 이용권이 없어도 보낼 수 있고, 정지된 회원은 보기만 한다. 글과 사진은 서버 기록에 남기지 않는다.

/** 이용권·입금 이야기 — 앱에는 목록·소식·주소 어디로도 보이지 않는다 */
internal const val FEEDBACK_PAY = "pay"

private val KIND_NAMES = mapOf("idea" to "건의", "bug" to "버그", "ask" to "문의", FEEDBACK_PAY to "이용권·입금")

/** 사진을 보내고 있는 회원: 한 사람이 한 장씩, 모두 4명까지 (느리게 보내는 것이 일꾼 스레드를 붙잡는다) */
private val uploading = ConcurrentHashMap.newKeySet<String>()
private val uploads = Semaphore(4)

/** 보낸 사람이 보는 모양. 처리한 사람의 이름은 싣지 않는다 */
private fun itemJson(f: FeedbackRec): JsonObject = jsonOf(
    "id" to f.id, "kind" to f.kind, "about" to f.about, "createdAt" to f.createdAt, "status" to f.status, "unread" to f.unread,
    "pics" to JsonArray().also { arr -> f.pics.forEach { arr.add(it) } },
    "messages" to JsonArray().also { arr -> f.messages.forEach { arr.add(jsonOf("staff" to (it.by != FeedbackRec.MEMBER), "at" to it.at, "text" to it.text)) } },
)

internal fun HttpApi.feedbackRoute(ex: HttpExchange, seg: List<String>, method: String) {
    val w = whoAgreed(ex)
    val m = w.member
    val app = w.token.kind == "app"
    val (id, what, n) = List(3) { seg.getOrNull(it) }
    /** 이 화면에서 볼 수 있는 내 것. 남의 것도, 앱에서 부른 이용권·입금도 없는 것이다 */
    fun mine(): FeedbackRec = feedback.find(id.orEmpty())?.takeIf { it.member == m.id && (!app || it.kind != FEEDBACK_PAY) } ?: throw ApiError(404, "not_found", "없는 건의·문의입니다")
    fun canWrite() {
        if (m.suspended) throw ApiError(403, "suspended", "이용이 정지된 동안에는 보낼 수 없습니다")
    }
    when {
        id == null && method == "GET" -> {
            val all = feedback.of(m.id).filter { !app || it.kind != FEEDBACK_PAY }
            ok(ex, "items" to JsonArray().also { arr -> all.take(50).forEach { arr.add(itemJson(it)) } }, "unread" to all.count { it.unread })
        }

        id == null && method == "POST" -> {
            canWrite()
            val o = body(ex)
            val f = feedback.create(m.id, o.str("kind").orEmpty().takeIf { !app || it != FEEDBACK_PAY }.orEmpty(), o.str("text").orEmpty(), o.str("about").orEmpty())
            // 보내는 사이에 탈퇴했으면 지운다 (탈퇴는 회원을 지운 뒤에 그 회원의 글을 지우므로, 여기서 회원이 아직 있으면 뒤에 지워진다)
            if (store.member(m.id) == null) {
                feedback.dropMember(m.id)
                throw ApiError(401, "login_required", "회원을 찾을 수 없습니다. 다시 로그인해 주세요")
            }
            Log.i("[문의] ${f.id} 접수 — ${m.name} (${KIND_NAMES[f.kind]})")
            sessions.feedbackChanged(f)
            ok(ex, "item" to itemJson(f))
        }

        what == null && id != null && method == "DELETE" -> {
            canWrite()
            val f = feedback.delete(mine().id)
            sessions.feedbackChanged(f)
            ok(ex)
        }

        what == "messages" && n == null && method == "POST" -> {
            canWrite()
            val f = feedback.add(mine().id, body(ex).str("text").orEmpty())
            sessions.feedbackChanged(f)
            ok(ex, "item" to itemJson(f))
        }

        what == "seen" && n == null && method == "POST" -> {
            val f = mine()
            if (f.unread) sessions.feedbackChanged(feedback.seen(f.id))
            ok(ex)
        }

        what == "pics" && n == null && method == "POST" -> {
            canWrite()
            val f = mine()
            if (!uploading.add(m.id)) throw ApiError(429, "busy", "사진을 올리는 중입니다. 끝난 뒤 다시 해 주세요")
            val done = try {
                if (!uploads.tryAcquire()) throw ApiError(429, "busy", "사진을 올리는 사람이 많습니다. 잠시 뒤 다시 해 주세요")
                try {
                    limit("feedbackpic:${m.id}", 30, 600)
                    // 거절할 것도 끝까지 받은 뒤에 거절한다 (받다 말고 답하면 연결이 끊겨 까닭이 보낸 쪽에 닿지 않는다)
                    feedback.addPic(f.id, ex.requestBody.readNBytes(Feedback.PIC_MAX + 1))
                } finally {
                    uploads.release()
                }
            } finally {
                uploading.remove(m.id)
            }
            sessions.feedbackChanged(done)
            ok(ex, "item" to itemJson(done))
        }

        what == "pics" && n != null && seg.size == 3 && method == "GET" -> sendFeedbackPic(ex, m.id, mine().id, n)

        else -> throw ApiError(404, "not_found", "없는 주소입니다")
    }
}

/** 사진 한 장. 누가 보낸 파일이든 사진으로만 읽히게 하고, 볼 때마다 아직 볼 수 있는지 다시 묻게 한다 (그대로면 304) */
internal fun HttpApi.sendFeedbackPic(ex: HttpExchange, viewer: String, id: String, n: String) {
    val file = n.toIntOrNull()?.let { feedback.pic(id, it) } ?: throw ApiError(404, "not_found", "사진이 없습니다")
    val tag = "\"${file.lastModified()}-${file.length()}\""
    ex.responseHeaders.apply {
        set("Content-Security-Policy", "default-src 'none'; sandbox")
        set("Cache-Control", "private, no-cache")
        set("ETag", tag)
    }
    if (ex.requestHeaders.getFirst("If-None-Match")?.removePrefix("W/") == tag) return ex.sendResponseHeaders(304, -1)
    sendFile(ex, viewer, file, "image/jpeg")
}
