package kr.jamsuham.cloud

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.sun.net.httpserver.HttpExchange
import kr.jamsuham.core.cloud.str
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore

// 건의·문의 (3.13.0). 회원: feedback…, 주인·관리자: admin/feedback…. 규칙과 저장은 [Feedback].
// 약관에 동의한 회원이면 이용권이 없어도 보낼 수 있고, 정지된 회원은 보기만 한다. 글과 사진은 서버 기록에 남기지 않는다.

/** 이용권·입금 이야기 — 앱에는 목록·소식·주소 어디로도 보이지 않는다 */
internal const val FEEDBACK_PAY = "pay"

private val STATUS_NAMES = mapOf("working" to "처리중", "done" to "처리완료", "rejected" to "기각")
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

private val news = Any()

/** 운영 화면들에 볼 것의 수와 그 건을 알린다. [fresh] = 보낸 사람이 새로 보냈거나 덧붙였다 (알림 줄) */
private fun HttpApi.tellStaff(f: FeedbackRec, fresh: Boolean = false) = synchronized(news) { // 하나씩 — 마지막에 나간 수가 지금 값이게
    sessions.notifyStaff(
        "feedbackNews",
        jsonOf("waiting" to feedback.waiting(), "fresh" to fresh, "item" to jsonOf("id" to f.id, "kind" to f.kind, "status" to f.status, "name" to store.member(f.member)?.name)),
        games = false,
    )
}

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
            tellStaff(f, fresh = true)
            ok(ex, "item" to itemJson(f))
        }

        what == null && id != null && method == "DELETE" -> {
            canWrite()
            val f = feedback.delete(mine().id)
            sessions.feedbackChanged(f)
            tellStaff(f)
            ok(ex)
        }

        what == "messages" && n == null && method == "POST" -> {
            canWrite()
            val f = feedback.add(mine().id, body(ex).str("text").orEmpty())
            sessions.feedbackChanged(f)
            tellStaff(f, fresh = true)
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
                    feedback.addPic(f.id, ex.requestBody.readNBytes(Feedback.PIC_MAX + 1), queryOf(ex)["n"]?.toIntOrNull())
                } finally {
                    uploads.release()
                }
            } finally {
                uploading.remove(m.id)
            }
            sessions.feedbackChanged(done)
            tellStaff(done)
            ok(ex, "item" to itemJson(done))
        }

        // 사진 보기: 보낸 사람과 주인·관리자
        what == "pics" && n != null && seg.size == 3 && method == "GET" -> sendPic(ex, m.id, if (roles.of(m) != Role.NONE) id.orEmpty() else mine().id, n)

        else -> throw ApiError(404, "not_found", "없는 주소입니다")
    }
}

/** 사진 한 장. 누가 보낸 파일이든 사진으로만 읽히게 하고, 볼 때마다 아직 볼 수 있는지 다시 묻게 한다 (그대로면 304) */
private fun HttpApi.sendPic(ex: HttpExchange, viewer: String, id: String, n: String) {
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

/** 운영 화면의 한 건: 글마다 처리한 사람, 보낸 회원(회원 목록의 줄 + [keeps] = 이용권을 없애도 계속 쓸 수 있다: 무료 명단). 탈퇴하는 중이면 null */
private fun HttpApi.staffItem(f: FeedbackRec): JsonObject? {
    val m = store.member(f.member) ?: return null
    return itemJson(f).also { o ->
        o.addProperty("waits", f.waits)
        f.messages.forEachIndexed { i, x -> nameOfBy(store, x.by)?.let { o.getAsJsonArray("messages")[i].asJsonObject.addProperty("byName", it) } }
        o.add("member", memberRow(viewOf(m, System.currentTimeMillis())).also { it.addProperty("keeps", keeps(m)) })
    }
}

private fun HttpApi.keeps(m: MemberRec) = license.allowance(m.copy(licenseUntil = null, suspended = false)).active

/** admin/feedback…. [by] = 기록에 적을 "admin:<uuid>", [who] = 서버 기록에 적을 이름 */
internal fun HttpApi.adminFeedbackRoute(ex: HttpExchange, by: String, who: String, seg: List<String>, method: String) {
    val (id, what) = List(2) { seg.getOrNull(it) }
    fun row(f: FeedbackRec) = staffItem(f) ?: throw ApiError(404, "not_found", "없는 건의·문의입니다")
    when {
        id == null && method == "GET" -> {
            val all = feedback.all()
            val fits: (FeedbackRec) -> Boolean = when (queryOf(ex)["status"]) {
                "wait" -> { f -> f.waits }
                "working" -> { f -> f.status == "working" }
                "closed" -> { f -> !f.open }
                else -> bad("status 는 wait·working·closed 가운데 하나여야 합니다")
            }
            // 마지막에 움직인 것부터
            val rows = all.filter(fits).sortedByDescending { maxOf(it.messages.last().at, it.staffAt ?: 0) }.take(200).mapNotNull { staffItem(it) }
            ok(ex, "items" to JsonArray().also { arr -> rows.forEach(arr::add) }, "waiting" to all.count { it.waits }, "working" to all.count { it.status == "working" })
        }

        id != null && what == null && method == "GET" -> ok(ex, "item" to row(feedback.find(id) ?: throw ApiError(404, "not_found", "없는 건의·문의입니다")))

        // 답하기·상태 바꾸기. 기각하면서 이용까지 막을 때([act] = suspend 정지 | end 남은 기간 없애기)는 이용권을 먼저 바꾸고 그 뒤에 기각을 적는다 —
        // 그 사이 꺼지면 같은 창에서 다시 누를 때 같은 ref 라 이용권은 한 번만 바뀐다
        id != null && what == null && method == "POST" -> {
            val o = body(ex)
            val status = o.str("status").orEmpty()
            val act = o.str("act")
            if (act != null && (act !in setOf("suspend", "end") || status != "rejected")) bad("이용을 막는 것은 기각할 때만 할 수 있습니다")
            val ref = if (act != null) refOf(o) else ""
            val f = feedback.decide(id, o.str("was").orEmpty(), status, o.str("text").orEmpty(), by) { f ->
                if (act == null) return@decide
                val m = store.member(f.member) ?: throw ApiError(404, "not_found", "탈퇴한 회원입니다")
                if (roles.marked(m) != Role.NONE) throw ApiError(403, "staff_target", "주인과 관리자가 보낸 것은 기각만 할 수 있습니다")
                if (act == "end" && keeps(m)) throw ApiError(409, "keeps", "무료 이용 명단에 있어 기간을 없애도 계속 쓸 수 있습니다. 정지를 골라 주세요")
                // 까닭 글은 싣지 않는다 — 정지 사유는 연결한 앱·게임에도 가고(이용권·입금 이야기일 수 있다) 기간 기록에 오래 남는다. 까닭은 보낸 사람의 그 건에 보인다
                val why = "건의·문의 기각 (${f.id})"
                val c = if (act == "suspend") license.setSuspended(m.id, true, why, by, ref) else license.setLicense(m.id, null, m.sessions, by, ref, why)
                if (c == Credit.NoMember) throw ApiError(404, "not_found", "탈퇴한 회원입니다")
            }
            if (act != null) {
                sessions.stopAll(f.member, if (act == "suspend") "이용이 정지돼 클라우드 잠수를 멈췄습니다" else "이용 기간이 끝나 클라우드 잠수를 멈췄습니다")
                sessions.roleChanged(f.member)
                licenseChanged(f.member)
            }
            Log.i("[운영] $who: 문의 ${f.id} ${STATUS_NAMES[status]}" + when (act) { "suspend" -> " + 정지"; "end" -> " + 기간 없앰"; else -> "" })
            sessions.feedbackChanged(f, answered = true)
            tellStaff(f)
            ok(ex, "item" to row(f))
        }

        id != null && what == "pics" && seg.size == 2 && method == "DELETE" -> {
            val f = feedback.dropPics(id)
            Log.i("[운영] $who: 문의 ${f.id} 사진 지움")
            sessions.feedbackChanged(f)
            tellStaff(f)
            ok(ex, "item" to row(f))
        }

        else -> throw ApiError(404, "not_found", "없는 주소입니다")
    }
}
