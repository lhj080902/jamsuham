package kr.jamsuham.cloud

import com.google.gson.Gson
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/** 주고받은 글 하나. [by] = "member"(보낸 사람) 또는 처리한 계정 "admin:<uuid>" */
data class FeedbackMsg(val by: String, val at: Long, val text: String)

/**
 * 건의·문의 하나. [kind] = idea | bug | ask | pay, [status] = new → working → done | rejected, [about] = 보낸 쪽의 버전과 기기.
 * [pics] = 남아 있는 사진의 번호, [picsMade] = 지금까지 붙인 사진 수 (지운 번호를 다시 쓰지 않는다).
 * [staffAt] = 운영자가 마지막으로 답하거나 상태를 바꾼 때, [seenAt] = 보낸 사람이 마지막으로 펼쳐 본 때
 */
data class FeedbackRec(
    val id: String,
    val member: String,
    val kind: String,
    val about: String,
    val createdAt: Long,
    val status: String,
    val closedAt: Long?,
    val pics: List<Int>,
    val picsMade: Int,
    val messages: List<FeedbackMsg>,
    val staffAt: Long?,
    val seenAt: Long?,
) {
    val open: Boolean get() = status == "new" || status == "working"
    /** 운영자가 볼 것: 새로 왔거나, 처리중인데 보낸 사람이 답 뒤에 글을 덧붙였다 */
    val waits: Boolean get() = status == "new" || (status == "working" && messages.last { it.by == MEMBER }.at > (staffAt ?: 0))
    /** 보낸 사람이 아직 보지 않은 답이나 상태가 있다 */
    val unread: Boolean get() = (staffAt ?: 0) > (seenAt ?: 0)

    companion object {
        const val MEMBER = "member"
    }
}

/**
 * 건의·문의 `data/feedback.json` (통째로 다시 쓴다)과 그 사진(data 폴더 밖 [picsDir] — 백업에 들어가지 않는다). 번호는 "F" + 파일 안의 nextId.
 * 규칙을 어긴 일은 [ApiError] 로 거절한다. 모든 일을 이 객체의 잠금 안에서 하고, 이용 기간까지 바꾸는 [decide] 의 잠금 순서는 Feedback → License.
 * 이 잠금을 쥔 채 회원의 잠금([SessionManager])을 잡지 말 것 — hello 는 거꾸로 회원의 잠금 안에서 여기를 읽는다
 */
class Feedback(
    private val file: File,
    private val picsDir: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val picsCap: Long = 300L * 1024 * 1024,
) {
    private class State(var nextId: Long = 1, val items: ArrayList<FeedbackRec> = ArrayList())

    private val gson = Gson()
    private val state: State = load()
    private val daily = RateLimiter(clock) // 지우고 다시 보내도 세게 목록과 따로 센다
    private var sweeper: ScheduledExecutorService? = null

    private fun load(): State {
        if (!file.exists()) return State()
        return try {
            val raw = gson.fromJson(file.readText(Charsets.UTF_8), State::class.java)
            @Suppress("SENSELESS_COMPARISON")
            State(raw.nextId.coerceAtLeast(1), ArrayList(raw.items?.filter { it.id != null && it.member != null && it.messages != null && it.pics != null } ?: emptyList()))
        } catch (t: Throwable) {
            // 읽지 못한 파일을 다음 저장이 덮어쓰지 않게 따로 남겨 둔다
            val copy = File(file.absoluteFile.parentFile, "${file.name}.broken-" + System.currentTimeMillis())
            file.copyTo(copy)
            Log.w("건의·문의 파일(${file.name})을 읽지 못했습니다. 원본을 ${copy.name} 으로 남겨 둡니다", t)
            State()
        }
    }

    private fun save() = file.writeAtomic(gson.toJson(state))

    private fun get(id: String): FeedbackRec = find(id) ?: throw ApiError(404, "not_found", "없는 건의·문의입니다")

    private fun put(f: FeedbackRec): FeedbackRec {
        state.items[state.items.indexOfFirst { it.id == f.id }] = f
        save()
        return f
    }

    /** 이 건에서 일어난 일은 늘 앞의 일보다 나중이다 (같은 천분의 일초에 답하고 덧붙여도 차례가 남게) */
    private fun next(f: FeedbackRec): Long = maxOf(clock(), maxOf(f.messages.last().at, f.staffAt ?: 0, f.seenAt ?: 0) + 1)

    /** 보낸 글을 다듬는다: 줄바꿈과 탭은 두고 다른 제어 문자는 뺀다 */
    private fun words(text: String, required: Boolean = true): String {
        val t = text.replace("\r\n", "\n").filter { it == '\n' || it == '\t' || !it.isISOControl() }.trim()
        if (required && t.isEmpty()) throw ApiError(400, "bad_text", "내용을 적어 주세요")
        if (t.length > TEXT_MAX) throw ApiError(400, "bad_text", "글은 2,000자까지 적을 수 있습니다")
        return t
    }

    @Synchronized
    fun find(id: String): FeedbackRec? = state.items.firstOrNull { it.id == id }

    /** [member] 가 보낸 것, 최근 것부터 */
    @Synchronized
    fun of(member: String): List<FeedbackRec> = state.items.asReversed().filter { it.member == member }

    /** 모두, 최근 것부터 */
    @Synchronized
    fun all(): List<FeedbackRec> = state.items.reversed()

    /** 운영자가 볼 것의 수 */
    @Synchronized
    fun waiting(): Int = state.items.count { it.waits }

    @Synchronized
    fun create(member: String, kind: String, text: String, about: String): FeedbackRec {
        if (kind !in KINDS) throw ApiError(400, "bad_request", "종류를 골라 주세요")
        val t = words(text)
        if (of(member).count { it.open } >= OPEN_MAX) throw ApiError(409, "limit", "끝나지 않은 건의·문의가 ${OPEN_MAX}개 있습니다. 답을 받은 뒤 다시 보내 주세요")
        if (!daily.allow(member, DAILY_MAX, 86_400)) throw ApiError(429, "rate_limited", "하루에 ${DAILY_MAX}개까지 보낼 수 있습니다. 내일 다시 보내 주세요")
        val now = clock()
        val f = FeedbackRec("F" + state.nextId++, member, kind, about.replace(Regex("\\p{Cntrl}"), " ").trim().take(ABOUT_MAX), now, "new", null, emptyList(), 0,
            listOf(FeedbackMsg(FeedbackRec.MEMBER, now, t)), null, null)
        state.items += f
        save()
        return f
    }

    /** 보낸 사람이 글을 덧붙인다 */
    @Synchronized
    fun add(id: String, text: String): FeedbackRec {
        val f = get(id)
        if (!f.open) throw ApiError(409, "closed", "이미 끝난 건의·문의입니다. 새로 보내 주세요")
        if (f.messages.size >= MESSAGES_MAX) throw ApiError(409, "limit", "여기에는 더 덧붙일 수 없습니다. 새로 보내 주세요")
        return put(f.copy(messages = f.messages + FeedbackMsg(FeedbackRec.MEMBER, next(f), words(text))))
    }

    /** 보낸 사람이 펼쳐 봤다 */
    @Synchronized
    fun seen(id: String): FeedbackRec = get(id).let { if (it.unread) put(it.copy(seenAt = next(it))) else it }

    @Synchronized
    fun delete(id: String): FeedbackRec {
        val f = get(id)
        if (f.status == "rejected") throw ApiError(409, "rejected", "기각된 것은 지울 수 없습니다")
        remove(listOf(f))
        return f
    }

    /**
     * 운영자([by])가 상태를 [status](working | done | rejected)로 바꾸고 [text] 를 적는다. [was] = 운영자가 보던 상태 — 그 사이 바뀌었으면 거절한다.
     * 끝난 것은 처리중으로만 되돌린다. 기각의 까닭과, 처리중인 것에 답만 할 때의 글은 꼭 있어야 한다.
     * [first] = 상태를 적기 전에 할 일(이용 막기). 여기서 오류가 나면 상태도 그대로다
     */
    @Synchronized
    fun decide(id: String, was: String, status: String, text: String, by: String, first: (FeedbackRec) -> Unit = {}): FeedbackRec {
        val f = get(id)
        if (status !in DECISIONS) throw ApiError(400, "bad_request", "모르는 상태입니다")
        if (f.status != was || (!f.open && status != "working")) throw ApiError(409, "changed", "그 사이 상태가 바뀌었습니다. 다시 봐 주세요")
        val t = words(text, required = status == "rejected" || status == f.status)
        first(f)
        val at = next(f)
        return put(f.copy(status = status, closedAt = at.takeIf { status != "working" }, staffAt = at, messages = if (t.isEmpty()) f.messages else f.messages + FeedbackMsg(by, at, t)))
    }

    /**
     * 사진 한 장을 붙인다 (위치·기기 정보를 떼고 적는다). 보낸 지 10분 안, 모두 3장까지.
     * [nth] = 보낸 쪽이 센 몇 번째 사진인지. 이미 받은 번호면 답만 끊겨 다시 보낸 것이라 더 붙이지 않는다
     */
    fun addPic(id: String, raw: ByteArray, nth: Int? = null): FeedbackRec {
        if (raw.size > PIC_MAX) throw ApiError(413, "too_large", "사진 한 장은 2MB 까지입니다")
        val jpg = cleanJpeg(raw) ?: throw ApiError(400, "bad_picture", "사진을 읽을 수 없습니다")
        synchronized(this) {
            val f = get(id)
            if (nth in 1..f.picsMade) return f
            if (!f.open) throw ApiError(409, "closed", "이미 끝난 건의·문의입니다. 새로 보내 주세요")
            if (f.picsMade >= PICS_MAX) throw ApiError(409, "limit", "사진은 ${PICS_MAX}장까지입니다")
            if (clock() - f.createdAt > PIC_WITHIN) throw ApiError(409, "late", "사진은 보낸 지 10분 안에만 붙일 수 있습니다")
            makeRoom(jpg.size)
            val n = f.picsMade + 1
            val to = picFile(id, n)
            val tmp = File(picsDir, "${to.name}.tmp")
            picsDir.mkdirs()
            try {
                tmp.writeBytes(jpg)
                Files.move(tmp.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } finally {
                tmp.delete()
            }
            return put(f.copy(pics = f.pics + n, picsMade = n))
        }
    }

    /** 사진이 모두 [picsCap] 을 넘지 않게, 끝난 지 오래된 것의 사진부터 지운다. 그래도 모자라면 거절 */
    private fun makeRoom(bytes: Int) {
        fun fits() = (picsDir.listFiles() ?: emptyArray()).sumOf { it.length() } + bytes <= picsCap
        for (f in state.items.filter { !it.open && it.pics.isNotEmpty() }.sortedBy { it.closedAt }) {
            if (fits()) return
            dropPics(f.id)
        }
        if (!fits()) throw ApiError(409, "full", "지금은 사진을 둘 자리가 없습니다")
    }

    private fun picFile(id: String, n: Int) = File(picsDir, "$id-$n.jpg")

    /** 사진 파일 (지웠거나, 백업에서 되살려 파일이 없으면 null) */
    @Synchronized
    fun pic(id: String, n: Int): File? = find(id)?.takeIf { n in it.pics }?.let { picFile(id, n) }?.takeIf { it.isFile }

    /** 사진만 지운다 */
    @Synchronized
    fun dropPics(id: String): FeedbackRec {
        val f = get(id)
        for (n in f.pics) picFile(id, n).delete()
        return if (f.pics.isEmpty()) f else put(f.copy(pics = emptyList()))
    }

    @Synchronized
    fun dropMember(member: String) = remove(of(member))

    private fun remove(items: List<FeedbackRec>) {
        if (items.isEmpty()) return
        for (f in items) for (n in f.pics) picFile(f.id, n).delete()
        state.items.removeAll(items.toSet())
        save()
    }

    /** 끝난 지 30일이 지난 사진, 1년이 지난 글, 30일이 지난 주인 없는 파일(백업을 되살린 뒤의 사진)을 지운다 */
    @Synchronized
    fun sweep() {
        val now = clock()
        remove(state.items.filter { it.closedAt != null && now - it.closedAt > KEEP_TEXT })
        for (f in state.items.filter { it.closedAt != null && now - it.closedAt > KEEP_PICS }) dropPics(f.id)
        val used = state.items.flatMap { f -> f.pics.map { picFile(f.id, it).name } }.toSet()
        for (x in picsDir.listFiles() ?: emptyArray()) if (x.name !in used && now - x.lastModified() > KEEP_PICS) x.delete()
    }

    /** 켠 직후와 한 시간마다 정리한다 */
    fun start() {
        sweeper = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "jamsu-feedback").apply { isDaemon = true } }.also {
            it.scheduleWithFixedDelay({ try { sweep() } catch (t: Throwable) { Log.w("건의·문의를 정리하지 못했습니다", t) } }, 0, 1, TimeUnit.HOURS)
        }
    }

    fun close() { sweeper?.shutdownNow() }

    companion object {
        private val KINDS = setOf("idea", "bug", "ask", "pay")
        private val DECISIONS = setOf("working", "done", "rejected")
        private const val DAILY_MAX = 5
        private const val OPEN_MAX = 10
        private const val TEXT_MAX = 2000
        private const val ABOUT_MAX = 100
        private const val MESSAGES_MAX = 30
        private const val PICS_MAX = 3
        private const val PIC_WITHIN = 10 * 60_000L
        private const val KEEP_PICS = 30 * 86_400_000L
        private const val KEEP_TEXT = 365 * 86_400_000L
        const val PIC_MAX = 2 * 1024 * 1024
        const val PIC_SIDE = 4096
        /** 여러 번에 나눠 그리는 사진의 횟수. 보통 10번이고, 브라우저는 가장 큰 사진을 한 번 그리는 데 0.01초쯤 쓴다 */
        const val PIC_SCANS = 30
    }
}

/**
 * 사진(JPEG)을 조각마다 훑어 그림에 필요한 것만 옮겨 적는다: 찍은 곳·기기·설명·미리보기(APP1~13·15, 설명, 긴 APP0·APP14)와 끝 뒤에 붙은 것은 버린다.
 * 그림을 풀지는 않는다 (작은 파일이 풀면 수백 MB 가 되는 그림 때문). JPEG 가 아니거나, 끝까지 오지 않았거나(잘림), 가로세로가 4,096 을 넘거나, 너무 여러 번에 나눠 그리면 null
 */
fun cleanJpeg(raw: ByteArray): ByteArray? {
    fun at(i: Int) = raw[i].toInt() and 0xFF
    fun pair(i: Int) = (at(i) shl 8) or at(i + 1)
    if (raw.size < 4 || pair(0) != 0xFFD8) return null
    val out = ByteArrayOutputStream(raw.size)
    out.write(raw, 0, 2)
    var i = 2
    var sized = false
    var scans = 0
    while (true) {
        if (i >= raw.size || at(i) != 0xFF) return null
        while (i < raw.size && at(i) == 0xFF) i++ // 조각 앞의 채움 글자
        if (i >= raw.size) return null
        val marker = at(i++)
        if (marker == 0xD9) { // 끝
            if (scans == 0) return null
            out.write(0xFF)
            out.write(marker)
            return out.toByteArray()
        }
        if (i + 2 > raw.size) return null
        val len = pair(i)
        if (len < 2 || i + len > raw.size) return null
        val keep = when (marker) {
            0xC4, 0xDB, 0xDD -> true // 그림을 푸는 표
            0xE0, 0xEE -> len <= 16 // 색을 읽는 법 (더 길면 미리보기나 다른 것이 들어 있다)
            in 0xE1..0xEF, 0xFE -> false
            0xC8, 0xCC -> return null
            in 0xC0..0xCF -> { // 그림의 크기
                if (sized || len < 8 || pair(i + 3) !in 1..Feedback.PIC_SIDE || pair(i + 5) !in 1..Feedback.PIC_SIDE) return null
                sized = true
                true
            }
            0xDA -> { // 그림 (뒤에 길이를 적지 않은 자료가 이어진다)
                if (!sized || ++scans > Feedback.PIC_SCANS) return null
                true
            }
            else -> return null
        }
        if (keep) {
            out.write(0xFF)
            out.write(marker)
            out.write(raw, i, len)
        }
        i += len
        if (marker == 0xDA) {
            val from = i
            while (i + 1 < raw.size && (at(i) != 0xFF || at(i + 1) == 0 || at(i + 1) in 0xD0..0xD7)) i++
            out.write(raw, from, i - from)
        }
    }
}
