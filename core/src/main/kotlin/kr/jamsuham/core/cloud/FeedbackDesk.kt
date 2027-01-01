package kr.jamsuham.core.cloud

import kr.jamsuham.core.tr

/**
 * 앱의 건의·문의 화면이 쓰는 판단 (웹 feedback.js 와 같은 규칙). 연결 하나에 하나라서, 화면을 닫았다 열어도 보내던 것이 그대로고 같은 글이 두 번 가지 않는다.
 * 모두 메인 스레드에서 부른다. 요청은 [back] 이 뒤에서 하고 결과는 [main] 으로 돌아온다. 보일 것이 바뀌면 [changed], 연결이 풀렸으면(401) 까닭 없이 [lost] 만.
 * 사진은 메모리에만 있어서 올리는 동안 앱이 꺼지면 사라진다 → 사진을 붙이기로 한 건과 장수를 [keep] 으로 적어 두게 하고, 다음에 켤 때 [kept] 로 받아 못 올린 것을 말한다.
 */
class FeedbackDesk(
    private val api: Api,
    private val back: (() -> Unit) -> Unit,
    private val main: (() -> Unit) -> Unit,
    private val changed: () -> Unit,
    private val lost: () -> Unit,
    kept: Map<String, Int> = emptyMap(),
    private val keep: (Map<String, Int>) -> Unit = {},
) {
    /** 서버에 하는 요청 ([CloudClient]) */
    interface Api {
        fun feedback(): List<FeedbackItem>
        fun sendFeedback(kind: String, text: String, about: String): FeedbackItem
        fun sendFeedbackPic(id: String, n: Int, jpeg: ByteArray): FeedbackItem
        fun addFeedback(id: String, text: String): FeedbackItem
        fun seenFeedback(id: String)
        fun deleteFeedback(id: String)
    }

    /** 글은 갔는데 아직 올리지 못한 사진들. 앱이 꺼져서 사라진 사진이면 [pics] 가 비어 있다 */
    class Upload internal constructor(internal val pics: List<ByteArray>, left: Int = pics.size) {
        /** 못 올린 장수 */
        var left = left
            internal set
        var busy = false
            internal set
        /** 못 올린 까닭 */
        var why: String? = null
            internal set
        /** 다시 보내도 서버가 받지 않는다 */
        var over = false
            internal set
    }

    /** 최근 것부터. null = 아직 못 받음 */
    var items: List<FeedbackItem>? = null
        private set
    /** 목록을 못 받은 까닭 */
    var problem: String? = null
        private set
    /** 건의·문의가 없는 예전 서버다 → 메일로 */
    var unsupported = false
        private set
    /** 새 글을 보내는 중 */
    var sending = false
        private set
    private val adding = HashSet<String>()
    private val uploads = HashMap<String, Upload>()
    /** 사진을 붙이기로 하고 아직 다 올리지 못한 건 → 장수 */
    private val promised = HashMap(kept)

    private var loading = false
    private var again = false
    /** 목록이 바뀔 때마다 는다 (새로 받았을 때도). 묻는 사이에 늘었으면 그 답은 옛것이다 */
    private var turn = 0

    fun uploadOf(id: String): Upload? = uploads[id]

    /** 그 건에 글을 덧붙이는 중 */
    fun adding(id: String): Boolean = id in adding

    fun load() {
        again = loading
        if (loading) return
        loading = true
        val at = turn
        ask({ api.feedback() }, free = { loading = false }, bad = { e ->
            if (e is CloudException && (e.code == "not_allowed" || e.code == "not_found")) unsupported = true else problem = why(e)
            if (again) load()
        }) { got ->
            val old = at != turn
            if (!old) {
                items = got
                turn++
                problem = null
                unsupported = false
                for ((id, n) in promised.toList()) if (id !in uploads) lostPics(id, n - (got.find { it.id == id }?.pics ?: n))
            }
            if (again || old) load()
        }
    }

    /** 새로 보낸다. 사진은 글이 간 뒤 그 건에 이어서 올린다 (사진이 안 가도 글은 남는다). [done] = 글이 갔으면 null, 아니면 까닭 */
    fun send(kind: String, text: String, about: String, pics: List<ByteArray>, done: (problem: String?) -> Unit) {
        if (sending) return
        sending = true
        changed()
        val at = turn
        ask({ api.sendFeedback(kind, text, about) }, free = { sending = false }, bad = { done(why(it)) }) { item ->
            if (pics.isNotEmpty()) {
                uploads[item.id] = Upload(pics)
                promised[item.id] = pics.size
                keep(HashMap(promised))
            }
            put(item, at, fresh = true)
            done(null)
            sendPicsAgain(item.id)
        }
    }

    /** 남은 사진을 한 장씩 올린다. 몇 번째 장인지 함께 보내서, 들어갔는데 답만 끊긴 사진을 다시 보내도 한 장이다 */
    fun sendPicsAgain(id: String) {
        val u = uploads[id]?.takeIf { !it.busy } ?: return
        u.busy = true
        u.why = null
        changed()
        val at = turn
        val n = u.pics.size - u.left
        ask({ api.sendFeedbackPic(id, n + 1, u.pics[n]) }, free = { u.busy = false }, bad = { e ->
            u.why = why(e)
            u.over = e is CloudException && e.status in 400..499 && e.status != 429
        }) { item ->
            u.left--
            put(item, at)
            if (u.left == 0) settle(id) else sendPicsAgain(id)
        }
    }

    /** 받지 않는 사진의 까닭을 봤다 */
    fun forgetPics(id: String) {
        settle(id)
        changed()
    }

    /** 그 건의 사진은 끝났다: 다 올렸거나, 못 올린 까닭을 봤거나, 지웠다 */
    private fun settle(id: String) {
        uploads -= id
        if (promised.remove(id) != null) keep(HashMap(promised))
    }

    /** 지난번에 올리던 건에 [left] 장이 없다 */
    private fun lostPics(id: String, left: Int) {
        if (left <= 0) return settle(id)
        uploads[id] = Upload(emptyList(), left).apply {
            over = true
            why = tr("올리는 동안 앱이 꺼졌습니다. 사진이 필요하면 지우고 다시 보내 주세요", "the app was closed while uploading. If the photos matter, delete this and send it again")
        }
    }

    fun add(id: String, text: String, done: (problem: String?) -> Unit) {
        if (!adding.add(id)) return
        changed()
        val at = turn
        ask({ api.addFeedback(id, text) }, free = { adding -= id }, bad = { done(why(it)) }) { item ->
            put(item, at)
            done(null)
        }
    }

    /** 펼쳐 보았다. 서버에 닿지 못했으면 다음에 받은 목록에서 다시 새 답이다 */
    fun seen(id: String) {
        if (items.orEmpty().none { it.id == id && it.unread }) return
        items = items?.map { if (it.id == id) it.copy(unread = false) else it }
        turn++
        changed()
        ask({ api.seenFeedback(id) }) { }
    }

    fun delete(id: String, done: (problem: String?) -> Unit) = ask({ api.deleteFeedback(id) }, bad = { done(why(it)) }) {
        items = items?.filter { it.id != id }
        settle(id)
        turn++
        done(null)
    }

    /** 서버가 돌려준 한 건을 목록에. 아직 못 받은 목록이거나 묻는 사이에([at]) 다른 것이 바뀌었으면 목록을 새로 받는다 */
    private fun put(item: FeedbackItem, at: Int, fresh: Boolean = false) {
        val old = items == null || at != turn
        items = items?.let { all -> if (fresh && all.none { it.id == item.id }) listOf(item) + all else all.map { if (it.id == item.id) item else it } }
        turn++
        if (old) load()
    }

    /** 뒤에서 [job] → 메인 스레드에서 [free](중이던 표시를 풂), 그리고 [ok] 또는 [bad] */
    private fun <T> ask(job: () -> T, free: () -> Unit = {}, bad: (Throwable) -> Unit = {}, ok: (T) -> Unit) = back {
        val got = runCatching(job)
        main {
            free()
            got.onSuccess(ok).onFailure { if ((it as? CloudException)?.status == 401) lost() else bad(it) }
            changed()
        }
    }

    private fun why(e: Throwable): String = (e as? CloudException)?.message ?: tr("인터넷 연결이 끊겼습니다. 다시 해 주세요", "The connection was lost. Please try again")
}
