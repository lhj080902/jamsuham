import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpServer
import kr.jamsuham.cloud.cleanJpeg
import kr.jamsuham.cloud.jsonOf
import kr.jamsuham.core.cloud.CloudClient
import kr.jamsuham.core.cloud.CloudException
import kr.jamsuham.core.cloud.FeedbackDesk
import kr.jamsuham.core.cloud.FeedbackItem
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

// 앱의 건의·문의 (`harness feedbackapp`): 앱이 쓰는 통신과 판단을 그대로 진짜 서버에 붙여 본다. 계획: docs/superpowers/plans/2027-01-01-feedback-app.md

private const val ABOUT = "앱 2.12.0 (빌드 #102, Play) · SM-S921N · Android 16"

fun feedbackAppTest(): Boolean {
    val c = Checks("feedbackapp")
    val root = File(TMP, "feedbackapp-${System.nanoTime()}").also { it.mkdirs() }
    try {
        itemRules(c)
        System.setProperty("jamsu.devLogin", "true")
        val rig = LinkRig(root)
        try {
            rig.sending(c)
            rig.restarted(c)
            rig.talking(c)
            rig.between(c)
            rig.trouble(c)
        } finally {
            rig.apps.forEach { try { it.stop() } catch (_: Exception) { } }
        }
    } finally {
        root.deleteRecursively()
    }
    return c.done()
}

private fun itemRules(c: Checks) {
    fun item(json: String) = FeedbackItem.parse(JsonParser.parseString(json) as? JsonObject)
    val full = item(
        """{"id":"F12","kind":"bug","about":"앱","createdAt":1800000000000,"status":"working","unread":true,"pics":[1,3],"messages":[
        {"staff":false,"at":1800000000000,"text":"지도가 멈춥니다"},{"staff":true,"at":1800000001000,"text":"보고 있습니다"}]}""",
    )
    c.check("한 건 읽기", full != null && full.id == "F12" && full.kind == "bug" && full.status == "working" && full.createdAt == 1_800_000_000_000L && full.unread && full.pics == 2 &&
        full.messages.map { Triple(it.staff, it.at, it.text) } == listOf(Triple(false, 1_800_000_000_000L, "지도가 멈춥니다"), Triple(true, 1_800_000_001_000L, "보고 있습니다")))
    c.check("모자라거나 이상한 것은 버림", listOf(
        "null", "[]", "{}",
        """{"id":7,"kind":"bug","status":"new","messages":[{"text":"글"}]}""",
        """{"id":"F1","status":"new","messages":[{"text":"글"}]}""",
        """{"id":"F1","kind":"bug","messages":[{"text":"글"}]}""",
        """{"id":"F1","kind":"bug","status":"new"}""",
        """{"id":"F1","kind":"bug","status":"new","messages":[]}""",
        """{"id":"F1","kind":"bug","status":"new","messages":[{"staff":true}]}""",
        """{"id":"F1","kind":"bug","status":"new","messages":[{"text":"글"},3]}""",
    ).all { item(it) == null })
    fun with(status: String) = item("""{"id":"F1","kind":"bug","status":"$status","messages":[{"text":"글"}]}""")
    c.check("빠진 값은 처음 값으로", with("new")?.let { it.createdAt == 0L && !it.unread && it.pics == 0 && !it.messages[0].staff && it.messages[0].at == 0L } == true)
    c.check("덧붙이기는 끝나기 전까지, 지우기는 기각된 것만 못 함", listOf("new", "working", "done", "rejected").map { s -> with(s)?.let { it.open to it.canDelete } } ==
        listOf(true to true, true to true, false to true, false to false))
    c.check("종류와 상태의 이름 (이용권·입금은 종류에 없음)", FeedbackItem.KINDS.map(FeedbackItem::kindName) == listOf("건의", "버그", "문의") &&
        listOf("new", "working", "done", "rejected").map(FeedbackItem::statusName) == listOf("접수됨", "처리중", "처리완료", "기각") && FeedbackItem.kindName("x") == "x" && FeedbackItem.statusName("y") == "y")
    c.check("사진은 모두 세 장까지, 넘게 있어도 0장 더", listOf(0, 2, 3, 6).map(FeedbackItem::room) == listOf(3, 1, 0, 0))
    c.check("사진을 줄이는 배율은 웹과 같음", listOf(4000 to 3000, 800 to 600, 1080 to 20000, 1080 to 5000, 1080 to 2400, 2400 to 1080, 12000 to 9000).map { (w, h) -> Math.round(FeedbackItem.scale(w, h) * 10_000) } ==
        listOf(4000L, 10_000L, 2048L, 6667L, 6667L, 6667L, 1333L))
}

/** 앱과 서버 사이의 인터넷: 끊기거나 늦게 오게 한다 */
private class Wire(private val real: FeedbackDesk.Api) : FeedbackDesk.Api {
    val asked = CopyOnWriteArrayList<String>()
    /** 모든 요청이 닿지 못한다 */
    @Volatile var down = false
    /** 이 이름의 다음 요청 하나가 받을 거절 */
    val refuse = ConcurrentHashMap<String, CloudException>()
    /** 다음 사진들: "" = 그대로, "before" = 닿기 전에 끊김, "after" = 들어갔는데 답만 끊김 */
    val pics = ConcurrentLinkedQueue<String>()
    /** 있으면 이 이름의 요청은 서버의 답을 받고 나서 풀릴 때까지 늦게 온다 */
    @Volatile var late: Pair<String, CountDownLatch>? = null
    /** 늦게 오던 답이 끝내 끊긴다 */
    @Volatile var gone = false

    private fun <T> go(name: String, f: () -> T): T {
        asked += name
        if (down) throw IOException("끊김")
        refuse.remove(name)?.let { throw it }
        val got = f()
        late?.takeIf { it.first == name }?.let { (_, gate) ->
            asked += "$name answered"
            gate.await(5, TimeUnit.SECONDS)
            if (gone) throw IOException("끊김")
        }
        return got
    }
    override fun feedback() = go("list") { real.feedback() }
    override fun sendFeedback(kind: String, text: String, about: String) = go("send") { real.sendFeedback(kind, text, about) }
    override fun sendFeedbackPic(id: String, n: Int, jpeg: ByteArray) = go("pic $n") {
        val cut = pics.poll()
        if (cut == "before") throw IOException("끊김")
        real.sendFeedbackPic(id, n, jpeg).also { if (cut == "after") throw IOException("끊김") }
    }
    override fun addFeedback(id: String, text: String) = go("add") { real.addFeedback(id, text) }
    override fun seenFeedback(id: String) = go("seen") { real.seenFeedback(id) }
    override fun deleteFeedback(id: String) = go("delete") { real.deleteFeedback(id) }
}

/** 앱처럼 요청은 뒤에서, 나머지는 한 스레드에서 하는 폰 */
private class DeskApp(private val base: String, private val token: String?, @Volatile var kept: Map<String, Int> = emptyMap()) {
    private val one = Executors.newSingleThreadExecutor { r -> Thread(r, "desk-main").apply { isDaemon = true } }
    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "desk-ask").apply { isDaemon = true } }
    private val jobs = AtomicInteger()
    val line = Wire(CloudClient(base, token))
    val lost = AtomicInteger()
    val drawn = AtomicInteger()
    val desk = FeedbackDesk(
        line,
        back = { f -> jobs.incrementAndGet(); pool.execute { try { f() } finally { jobs.decrementAndGet() } } },
        main = { f -> one.execute { f() } },
        changed = { drawn.incrementAndGet() },
        lost = { lost.incrementAndGet() },
        kept = kept,
        keep = { kept = it },
    )
    /** 앱이 꺼졌다 켜짐: 적어 둔 것만 남는다 */
    fun restarted() = DeskApp(base, token, kept)
    fun <T> on(f: (FeedbackDesk) -> T): T = one.submit<T> { f(desk) }.get(5, TimeUnit.SECONDS)
    fun until(f: (FeedbackDesk) -> Boolean) = waitFor(4000) { on(f) }
    /** 시킨 일이 모두 끝날 때까지 (그 일이 시킨 일까지) */
    fun quiet(): Boolean = waitFor(6000) { jobs.get() == 0 && on { jobs.get() } == 0 }
    /** [ask] 로 [name] 을 물어 놓고, 서버의 답이 오는 중인 사이에 [meanwhile] 을 한 뒤 모두 끝날 때까지 */
    fun during(name: String, ask: (FeedbackDesk) -> Unit, meanwhile: () -> Unit): Boolean {
        val gate = CountDownLatch(1)
        line.asked.clear()
        line.late = name to gate
        on(ask)
        val held = waitFor(3000) { "$name answered" in line.asked }
        line.late = null
        meanwhile()
        gate.countDown()
        return held && quiet()
    }
    private fun wait(f: (FeedbackDesk, (String?) -> Unit) -> Unit): String? {
        val end = CompletableFuture<String?>()
        on { f(it) { problem -> end.complete(problem) } }
        return end.get(5, TimeUnit.SECONDS)
    }
    fun load(): List<FeedbackItem>? { on { it.load() }; quiet(); return items() }
    fun items(): List<FeedbackItem>? = on { it.items }
    fun top(): FeedbackItem = items()!!.first()
    /** 돌려주는 값 = 안 된 까닭 */
    fun send(kind: String, text: String, vararg pics: ByteArray): String? = wait { d, end -> d.send(kind, text, ABOUT, pics.toList(), end) }
    fun add(id: String, text: String): String? = wait { d, end -> d.add(id, text, end) }
    fun delete(id: String): String? = wait { d, end -> d.delete(id, end) }
}

private fun LinkRig.phone(base: String, name: String): Pair<WebBrowser, DeskApp> = user(base, name).let { it to DeskApp(base, token(it, jsonOf("client" to "app", "device" to "Galaxy S24"))) }

private fun LinkRig.sending(c: Checks) {
    val (app, base, _) = launch("send")
    fun member(name: String) = app.store.account(offlineId(name))!!.memberId!!
    val dir = File(app.config.dataDir.absoluteFile.parentFile, "feedback-pics")
    val one = jpeg()
    val two = jpeg(200, 300)

    val (_, a) = phone(base, "Ann")
    c.check("처음에는 아직 못 받은 목록, 받으면 빈 목록", a.items() == null && a.load()?.isEmpty() == true && a.on { it.problem == null && !it.unsupported })
    c.check("보내면 접수됨, 글과 함께 보낸 것이 그대로", a.send("bug", "지도가 멈춥니다\n둘째 줄") == null && a.top().let { it.kind == "bug" && it.status == "new" && it.messages.single().let { m -> !m.staff && m.text == "지도가 멈춥니다\n둘째 줄" } } &&
        a.on { !it.sending && it.uploadOf(it.items!!.single().id) == null } && app.feedback.of(member("Ann")).single().about == ABOUT && a.drawn.get() > 0)

    val (_, b) = phone(base, "Bob")
    b.load()
    val first = b.send("idea", "사진 두 장", one, two).let { b.top().id }
    c.check("사진 두 장이 차례대로 들어감", b.quiet() && b.top().pics == 2 && b.on { it.uploadOf(first) } == null && b.line.asked.filter { it.startsWith("pic") } == listOf("pic 1", "pic 2") &&
        File(dir, "$first-1.jpg").readBytes().contentEquals(cleanJpeg(one)!!) && File(dir, "$first-2.jpg").readBytes().contentEquals(cleanJpeg(two)!!))

    b.line.pics += listOf("", "before")
    val cut = b.send("bug", "둘째 사진에서 끊김", one, two).let { b.top().id }
    c.check("둘째 사진에서 끊기면 글과 첫 사진은 남고 한 장이 남음", b.quiet() && b.items()!!.size == 2 && b.top().pics == 1 && b.on { it.uploadOf(cut) }?.let { it.left == 1 && !it.busy && !it.why.isNullOrEmpty() && !it.over } == true)
    b.line.asked.clear()
    b.on { it.sendPicsAgain(cut) }
    c.check("다시 보내면 남은 사진만", b.quiet() && b.line.asked.toList() == listOf("pic 2") && b.top().pics == 2 && b.items()!!.size == 2 && b.on { it.uploadOf(cut) } == null)

    b.line.pics += "after"
    val twice = b.send("ask", "답만 끊김", one, two).let { b.top().id }
    val stuck = b.quiet() && b.on { it.uploadOf(twice) }?.left == 2 && app.feedback.find(twice)!!.pics == listOf(1)
    b.on { it.sendPicsAgain(twice) }
    c.check("들어갔는데 답만 끊긴 사진을 다시 보내도 두 장", stuck && b.quiet() && b.top().pics == 2 && app.feedback.find(twice)!!.pics == listOf(1, 2) && File(dir, "$twice-2.jpg").readBytes().contentEquals(cleanJpeg(two)!!))

    val bad = b.send("ask", "사진이 아닌 것", "글자".toByteArray(), one).let { b.top().id }
    c.check("서버가 거절한 사진은 다시 보낼 수 없고 까닭이 보임, 글은 남음", b.quiet() && b.on { it.uploadOf(bad) }?.let { it.over && !it.busy && it.left == 2 && it.why == "사진을 읽을 수 없습니다" } == true && b.top().messages.single().text == "사진이 아닌 것")
    b.on { it.forgetPics(bad) }
    c.check("[확인] 을 누르면 그 줄이 사라짐", b.on { it.uploadOf(bad) } == null && b.top().id == bad)

    val (_, e) = phone(base, "Eve")
    e.load()
    val gate = CountDownLatch(1)
    e.line.late = "send" to gate
    e.on { d -> repeat(2) { d.send("bug", "한 번만", ABOUT, emptyList()) {} } }
    val busy = waitFor(3000) { "send answered" in e.line.asked } && e.on { it.sending }
    gate.countDown()
    c.check("보내는 중에 또 눌러도 한 건", busy && e.quiet() && e.on { !it.sending } && e.items()!!.size == 1 && app.feedback.of(member("Eve")).size == 1)
    e.line.late = null
    repeat(4) { e.send("ask", "글 $it") }
    c.check("하루 한도의 까닭이 그대로, 목록은 그대로", e.send("ask", "여섯째") == "하루에 5개까지 보낼 수 있습니다. 내일 다시 보내 주세요" && e.items()!!.size == 5 && e.on { !it.sending })

    val (_, f) = phone(base, "Fay")
    f.line.down = true
    val offline = f.load() == null && f.on { it.problem != null }
    val failed = f.send("bug", "끊긴 동안") != null && f.on { !it.sending }
    f.line.down = false
    c.check("목록을 못 받은 채 보내도 지난 것까지 함께 보임", offline && failed && app.feedback.create(member("Fay"), "idea", "웹에서 보낸 것", "").id.isNotEmpty() && f.send("bug", "이제 됨") == null && f.quiet() &&
        f.items()!!.map { it.messages.first().text } == listOf("이제 됨", "웹에서 보낸 것") && f.on { it.problem } == null)
}

/** 사진을 올리는 동안 앱이 꺼진다 — 사진은 메모리에만 있었으니 못 올렸다는 말이라도 해야 한다 */
private fun LinkRig.restarted(c: Checks) {
    val (app, base, _) = launch("restart")
    val one = jpeg()

    val (_, a) = phone(base, "Ann")
    a.load()
    a.send("idea", "사진 없이")
    c.check("사진이 없거나 다 올렸으면 적어 둔 것이 없음", a.quiet() && a.kept.isEmpty() && a.send("idea", "다 올림", one, one) == null && a.quiet() && a.top().pics == 2 && a.kept.isEmpty())

    a.line.pics += listOf("", "before")
    val cut = a.send("bug", "올리다 꺼짐", one, one, one).let { a.top().id }
    val b = a.also { it.quiet() }.restarted()
    val before = b.on { it.uploadOf(cut) }
    c.check("올리는 동안 꺼졌으면 켠 뒤에 못 올린 장수를 말함, 글과 올린 사진은 그대로", before == null && b.load()!!.first().let { it.id == cut && it.pics == 1 } &&
        b.on { it.uploadOf(cut) }?.let { it.left == 2 && it.over && !it.busy && it.why!!.startsWith("올리는 동안 앱이 꺼졌습니다") } == true)
    c.check("다시 받아도, 또 꺼졌다 켜져도 [확인] 전까지는 말함", b.load() != null && b.on { it.uploadOf(cut) }?.left == 2 && b.restarted().let { it.load() != null && it.on { d -> d.uploadOf(cut) }?.left == 2 })
    b.on { it.forgetPics(cut) }
    c.check("[확인] 뒤에는 말하지 않음", b.load() != null && b.on { it.uploadOf(cut) } == null && b.restarted().let { it.load() != null && it.on { d -> d.uploadOf(cut) } == null })

    a.line.pics += listOf("", "after")
    val late = a.send("bug", "마지막 답만 못 받고 꺼짐", one, one).let { a.top().id }
    val d = a.also { it.quiet() }.restarted()
    c.check("다 들어갔으면 말하지 않음", d.kept[late] == 2 && d.load()!!.first().pics == 2 && d.on { it.uploadOf(late) } == null && late !in d.kept)

    val (_, e) = phone(base, "Eve")
    e.load()
    e.line.pics += "before"
    val gone = e.send("bug", "지운 것", one).let { e.top().id }
    val f = e.also { it.quiet() }.restarted()
    app.feedback.delete(gone)
    c.check("그 사이 지운 것은 잊음", f.kept == mapOf(gone to 1) && f.load()!!.isEmpty() && f.on { it.uploadOf(gone) } == null && f.kept.isEmpty())
    e.line.pics += "before"
    val own = e.send("bug", "앱에서 지움", one).let { e.top().id }
    c.check("지우면 적어 둔 것도 지움", e.quiet() && e.kept == mapOf(gone to 1, own to 1) && e.delete(own) == null && e.kept == mapOf(gone to 1))

    // 이번에 올리는 중인 것은 꺼진 것이 아니다
    e.load()
    val during = e.during("pic 1", { it.send("bug", "올리는 중", ABOUT, listOf(one, one)) {} }) {
        app.feedback.create(app.store.account(offlineId("Eve"))!!.memberId!!, "idea", "웹에서 보낸 것", "")
        e.on { it.load() }
        e.until { it.items!!.size == 2 }
    }
    val up = e.items()!!.last()
    c.check("올리는 중에 목록을 받아도 그대로 올림", during && e.items()!!.size == 2 && up.pics == 2 && e.on { it.uploadOf(up.id) } == null && up.id !in e.kept)
}

private fun LinkRig.talking(c: Checks) {
    val (app, base, _) = launch("talk")
    val (web, p) = phone(base, "Ann")
    fun decide(id: String, was: String, status: String, text: String) = app.feedback.decide(id, was, status, text, "admin:x")
    web.call("POST", "feedback", jsonOf("kind" to "pay", "text" to "입금했습니다"))
    p.load()
    p.send("bug", "첫 글")
    val id = p.top().id
    c.check("이용권·입금은 앱의 목록에 없음", p.load()!!.map { it.kind } == listOf("bug") && app.feedback.all().size == 2)
    c.check("덧붙이기", p.add(id, "둘째 글") == null && p.top().messages.map { it.text } == listOf("첫 글", "둘째 글") && p.on { !it.adding(id) })

    p.line.asked.clear()
    p.on { it.seen(id) }
    c.check("볼 것이 없으면 봤다고 알리지 않음", p.quiet() && p.line.asked.isEmpty())
    decide(id, "new", "working", "보고 있습니다")
    val told = p.load()!!.single().let { it.unread && it.status == "working" && it.messages.last().let { m -> m.staff && m.text == "보고 있습니다" } }
    p.on { it.seen(id); it.seen(id) }
    c.check("답이 오면 새 답, 펼쳐 보면 서버에서도 본 것", told && !p.top().unread && p.quiet() && p.line.asked.count { it == "seen" } == 1 && !app.feedback.find(id)!!.unread && !p.load()!!.single().unread)

    val gate = CountDownLatch(1)
    p.line.asked.clear()
    p.line.late = "list" to gate
    p.on { it.load() }
    val stale = waitFor(3000) { "list answered" in p.line.asked }
    p.add(id, "그 사이 덧붙임")
    gate.countDown()
    c.check("늦게 온 옛 목록이 방금 덧붙인 글을 지우지 않음", stale && p.quiet() && p.top().messages.last().text == "그 사이 덧붙임")
    p.line.late = null

    val hold = CountDownLatch(1)
    p.line.late = "add" to hold
    p.line.asked.clear()
    p.on { d -> repeat(2) { d.add(id, "한 번만", {}) } }
    val adding = waitFor(3000) { "add answered" in p.line.asked } && p.on { it.adding(id) }
    hold.countDown()
    c.check("덧붙이는 중에 또 눌러도 한 번", adding && p.quiet() && p.on { !it.adding(id) } && p.top().messages.count { it.text == "한 번만" } == 1)
    p.line.late = null

    decide(id, "working", "done", "고쳤습니다")
    c.check("끝난 것에 덧붙이면 까닭이 그대로", p.add(id, "늦은 글") == "이미 끝난 건의·문의입니다. 새로 보내 주세요" && p.on { !it.adding(id) } && p.load()!!.single().let { it.status == "done" && !it.open && it.canDelete })
    c.check("지우면 목록과 서버에서 사라짐", p.delete(id) == null && p.items()!!.isEmpty() && app.feedback.find(id) == null)
    p.send("ask", "장난")
    decide(p.top().id, "new", "rejected", "장난은 받지 않습니다")
    c.check("기각된 것은 지울 수 없음", p.load()!!.single().let { it.status == "rejected" && !it.canDelete } && p.delete(p.top().id) == "기각된 것은 지울 수 없습니다" && p.items()!!.size == 1)
}

/** 답을 기다리는 사이에 다른 일이 생겼을 때 */
private fun LinkRig.between(c: Checks) {
    val (app, base, _) = launch("between")
    fun reply(id: String) = app.feedback.decide(id, app.feedback.find(id)!!.status, "working", "보고 있습니다", "admin:x")
    fun DeskApp.firsts() = items()!!.map { it.messages.first().text }

    val (web, a) = phone(base, "Ann")
    c.check("받는 중에 또 부르면 끝난 뒤 한 번만 더 받음", a.during("list", { it.load() }) { a.on { it.load(); it.load() } } && a.line.asked.count { it == "list" } == 2 && a.items()?.isEmpty() == true)
    a.line.gone = true
    val cut = a.during("list", { it.load() }) { a.on { it.load() } }
    a.line.gone = false
    c.check("받다가 끊겨도 그 사이에 또 부른 것은 받음", cut && a.line.asked.count { it == "list" } == 2 && a.on { it.problem } == null)

    a.send("bug", "첫 글")
    val id = a.top().id
    val newer = a.during("list", { it.load() }) { a.add(id, "둘째 글"); web.call("POST", "feedback", jsonOf("kind" to "idea", "text" to "웹에서 보낸 것")) }
    c.check("옛 목록이 늦게 오면 새로 받음", newer && a.firsts() == listOf("웹에서 보낸 것", "첫 글"))
    val kept = a.during("list", { it.load() }) { a.add(id, "셋째 글"); a.line.down = true }
    a.line.down = false
    c.check("새로 받지 못해도 늦게 온 옛 목록은 안 씀", kept && a.on { it.problem } != null && a.items()!!.last().messages.last().text == "셋째 글")

    val other = a.items()!!.first().id
    reply(id)
    reply(other)
    a.load()
    fun unread(d: FeedbackDesk) = d.items!!.associate { it.id to it.unread }
    val want = mapOf(id to false, other to true)
    var only = false
    val read = a.during("list", { it.load() }) { only = a.on { it.seen(id); unread(it) } == want; waitFor(3000) { !app.feedback.find(id)!!.unread } }
    c.check("보면 그것만 본 것이 되고, 늦게 온 옛 목록이 되돌리지 않음", only && read && a.on(::unread) == want)
    a.on { it.seen(other) }
    a.quiet()
    reply(id)
    a.load()
    a.line.asked.clear()
    a.on { it.seen(other) }
    c.check("다른 것에 새 답이 있어도 본 것을 또 알리지 않음", a.quiet() && a.line.asked.isEmpty() && a.on { d -> d.seen(id); d.items!!.single { it.id == id }.unread.not() } && a.quiet())
    val dropped = a.during("list", { it.load() }) { a.delete(id) }
    c.check("지운 뒤에 늦게 온 옛 목록이 되살리지 않음", dropped && a.items()!!.map { it.id } == listOf(other))

    val (_, b) = phone(base, "Bob")
    b.load()
    b.send("bug", "첫 글")
    val own = b.top().id
    val answered = b.during("add", { d -> d.add(own, "둘째 글") {} }) { reply(own); b.on { it.load() }; b.until { it.items!!.single().unread } }
    c.check("덧붙인 답이 늦게 와도 그 사이에 받은 운영자의 답이 그대로", answered && b.top().let { it.status == "working" && it.unread && it.messages.map { m -> m.text } == listOf("첫 글", "둘째 글", "보고 있습니다") })
    val once = b.during("send", { d -> d.send("ask", "한 번만", ABOUT, emptyList()) {} }) { b.on { it.load() }; b.until { it.items!!.size == 2 }; b.line.down = true }
    b.line.down = false
    c.check("보낸 답이 늦게 와도 이미 받은 목록에 두 번 들어가지 않음", once && b.firsts() == listOf("한 번만", "첫 글"))
    val dead = b.during("add", { d -> d.add(own, "늦은 글") {} }) { b.delete(own); b.line.down = true }
    b.line.down = false
    c.check("지운 것에 덧붙인 답이 늦게 와도 되살아나지 않음", dead && b.firsts() == listOf("한 번만"))

    val (_, e) = phone(base, "Cat")
    val before = e.drawn.get()
    c.check("받기만 해도 화면에 알림", e.load()?.isEmpty() == true && e.drawn.get() > before)
    e.line.refuse["pic 1"] = CloudException(429, "rate_limited", "잠시 뒤 다시 해 주세요")
    e.send("bug", "사진 한 장", jpeg())
    val shot = e.top().id
    val often = e.quiet() && e.on { it.uploadOf(shot) }?.let { it.why == "잠시 뒤 다시 해 주세요" && !it.over } == true
    e.line.refuse["pic 1"] = CloudException(502, "http_502", "클라우드 서버 오류 (502)")
    e.on { it.sendPicsAgain(shot) }
    c.check("잦다는 거절과 서버의 잠깐 오류는 다시 보낼 수 있음", often && e.quiet() && e.on { it.uploadOf(shot) }?.let { it.why == "클라우드 서버 오류 (502)" && !it.over } == true)
    var clean = false
    val single = e.during("pic 1", { it.sendPicsAgain(shot) }) { clean = e.on { d -> d.uploadOf(shot)!!.let { it.busy && it.why == null }.also { d.sendPicsAgain(shot) } } }
    c.check("올리는 중에는 옛 까닭이 없고 또 눌러도 한 번", clean && single && e.line.asked.count { it == "pic 1" } == 1 && e.top().pics == 1 && e.on { it.uploadOf(shot) } == null)
    e.line.pics += "before"
    e.send("bug", "지울 것", jpeg())
    val left = e.top().id
    c.check("지우면 못 올린 사진도 잊음", e.quiet() && e.on { it.uploadOf(left) } != null && e.delete(left) == null && e.on { it.uploadOf(left) } == null)
}

/** 모든 요청에 [status] 로 [body] 를 돌려주는 서버에서 [f]. 받은 글의 종류는 [types] 에 */
private fun <T> answering(status: Int, body: String, types: MutableList<String> = ArrayList(), f: (base: String) -> T): T {
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/") { x ->
        x.requestHeaders.getFirst("Content-Type")?.let { types += it }
        x.sendResponseHeaders(status, body.toByteArray().size.toLong())
        x.responseBody.use { it.write(body.toByteArray()) }
    }
    server.start()
    try {
        return f("http://127.0.0.1:${server.address.port}")
    } finally {
        server.stop(0)
    }
}

private fun LinkRig.trouble(c: Checks) {
    for ((status, body) in listOf(403 to """{"error":"not_allowed"}""", 404 to """{"error":"not_found"}""")) answering(status, body) { base ->
        val old = DeskApp(base, "t")
        c.check("예전 서버($status)면 메일로", old.load() == null && old.on { it.unsupported && it.problem == null })
    }
    answering(403, """{"error":"terms_required","message":"약관에 동의해 주세요"}""") { base ->
        val held = DeskApp(base, "t")
        c.check("다른 거절은 그 까닭이 보임", held.load() == null && held.on { !it.unsupported && it.problem == "약관에 동의해 주세요" })
    }
    val types = CopyOnWriteArrayList<String>()
    answering(200, """{"item":{"id":"F1","kind":"bug","status":"new","messages":[{"text":"글"}]}}""", types) { base -> CloudClient(base, "t").let { it.sendFeedbackPic("F1", 1, jpeg()); it.addFeedback("F1", "글") } }
    c.check("사진은 사진으로, 글은 글로 보냄", types.toList() == listOf("image/jpeg", "application/json; charset=utf-8"))
    answering(200, "<html>잠시 뒤 다시</html>") { base ->
        val odd = DeskApp(base, "t")
        c.check("답이 이상하면 까닭을 말함", odd.load() == null && odd.on { !it.unsupported && !it.problem.isNullOrEmpty() })
    }

    val (app, base, _) = launch("trouble")
    val (web, p) = phone(base, "Ann")
    p.load()
    p.send("bug", "글")
    p.line.down = true
    val off = p.load()!!.size == 1 && p.on { it.problem != null }
    p.line.down = false
    c.check("끊긴 동안에는 까닭과 함께 받아 둔 것이 그대로, 다시 받으면 까닭이 지워짐", off && p.load()!!.size == 1 && p.on { it.problem } == null)

    p.line.refuse["list"] = CloudException(403, "not_allowed", "쓸 수 없습니다")
    p.load()
    c.check("예전 서버가 새로워지면 다시 받음", p.on { it.unsupported } && p.load()!!.size == 1 && p.on { !it.unsupported })

    val member = app.store.account(offlineId("Ann"))!!.memberId!!
    app.license.setSuspended(member, true, "장난", "admin:x", "t-suspend")
    c.check("정지된 동안에는 읽기만", p.send("bug", "정지된 뒤") == "이용이 정지된 동안에는 보낼 수 없습니다" && p.load()!!.size == 1)
    app.license.setSuspended(member, false, null, "admin:x", "t-unsuspend")

    web.call("POST", "devices/${devices(web).first { it.get("kind").asString == "app" }.get("id").asString}/revoke")
    val told = AtomicInteger()
    p.on { it.load(); it.send("bug", "연결이 풀린 뒤", ABOUT, emptyList()) { told.incrementAndGet() } }
    c.check("연결이 풀리면 그것만 알리고 오류 글은 없음", p.quiet() && p.lost.get() == 2 && told.get() == 0 && p.on { it.problem } == null && p.items()!!.size == 1)
}
