import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kr.jamsuham.cloud.ApiError
import kr.jamsuham.cloud.Feedback
import kr.jamsuham.cloud.FeedbackRec
import kr.jamsuham.cloud.cleanJpeg
import kr.jamsuham.cloud.jsonOf
import kr.jamsuham.cloud.routeForLog
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.Socket
import java.net.URI
import javax.imageio.ImageIO

// 건의·문의 (`harness feedback`). 계획: docs/superpowers/plans/2027-01-01-feedback-panel.md

private const val MINUTE = 60_000L
private const val DAY = 86_400_000L

fun feedbackTest(): Boolean {
    val c = Checks("feedback")
    val root = File(TMP, "feedback-${System.nanoTime()}").also { it.mkdirs() }
    try {
        feedbackRules(c, File(root, "rules"))
        feedbackPictures(c, File(root, "pictures"))
        feedbackSweep(c, File(root, "sweep"))
        System.setProperty("jamsu.devLogin", "true")
        val rig = LinkRig(root)
        try {
            rig.memberScenario(c)
            rig.phoneScenario(c)
            rig.leaveScenario(c)
            rig.deskScenario(c)
        } finally {
            rig.apps.forEach { try { it.stop() } catch (_: Exception) { } }
        }
    } finally {
        root.deleteRecursively()
    }
    return c.done()
}

/** 거절의 코드. 거절하지 않았으면 "-" */
private fun refused(f: () -> Unit): String = try {
    f()
    "-"
} catch (e: ApiError) {
    e.code
}

/** 시계를 손으로 돌리는 저장소 하나 ([again] = 프로그램을 다시 켠 것처럼 같은 파일을 새로 읽는다) */
private class Desk(val dir: File, private val cap: Long? = null) {
    var now = 1_800_000_000_000L
    val file = File(dir, "data/feedback.json")
    val pics = File(dir, "feedback-pics")
    var box = open()
    private fun open() = if (cap == null) Feedback(file, pics, { now }) else Feedback(file, pics, { now }, cap)
    fun again() { box = open() }
    /** 하루 한도에 걸리지 않게 날을 넘겨 하나 보낸다 */
    fun send(member: String = "m1", text: String = "글"): FeedbackRec { now += DAY + 1; return box.create(member, "idea", text, "웹 3.13.0") }
    fun close(f: FeedbackRec, status: String = "done", text: String = "끝") = box.decide(f.id, box.find(f.id)!!.status, status, text, "admin:a")
    fun files(): List<String> = pics.list()?.sorted() ?: emptyList()
}

private fun feedbackRules(c: Checks, dir: File) {
    val d = Desk(File(dir, "basic"))
    val first = d.box.create("m1", "bug", "지도가 멈춥니다", "웹 3.13.0 · Chrome · Windows")
    val second = d.box.create("m2", "idea", "둘째", "")
    c.check("보내면 접수됨, 번호는 이어서", first.id == "F1" && second.id == "F2" && first.status == "new" && first.waits && first.open && !first.unread &&
        first.messages.single().let { it.by == "member" && it.at == d.now && it.text == "지도가 멈춥니다" } && first.about == "웹 3.13.0 · Chrome · Windows")
    d.again()
    c.check("다시 켜도 그대로이고 번호도 이어짐", d.box.find("F1") == first && d.box.create("m1", "ask", "셋째", "").id == "F3")
    c.check("보낸 사람 것만, 최근 것부터", d.box.of("m1").map { it.id } == listOf("F3", "F1") && d.box.all().map { it.id } == listOf("F3", "F2", "F1"))

    val t = Desk(File(dir, "text"))
    c.check("글: 앞뒤 빈칸은 떼고 줄바꿈은 둠", t.box.create("m1", "bug", "  첫 줄\r\n둘째\u0000 줄\t끝 \n", "").messages[0].text == "첫 줄\n둘째 줄\t끝")
    c.check("글: 2,000자까지", t.box.create("m1", "bug", "가".repeat(2000), "").messages[0].text.length == 2000 &&
        refused { t.box.create("m1", "bug", "가".repeat(2001), "") } == "bad_text" && refused { t.box.create("m1", "bug", " \n\u0007 ", "") } == "bad_text")
    c.check("모르는 종류는 거절", refused { t.box.create("m1", "spam", "글", "") } == "bad_request")
    c.check("함께 보낸 글은 100자까지, 줄바꿈·제어 문자는 빈칸", t.box.create("m1", "bug", "글", "웹\n3.13\u0001" + "x".repeat(200)).about.let { it.length == 100 && it.startsWith("웹 3.13 x") })

    val q = Desk(File(dir, "limits"))
    repeat(5) { q.box.create("m1", "idea", "글 $it", "") }
    q.box.delete("F1")
    c.check("하루 5개 — 지워도 센다", refused { q.box.create("m1", "idea", "여섯째", "") } == "rate_limited" && q.box.create("m2", "idea", "다른 회원", "").id == "F6")
    q.now += DAY + 1
    repeat(5) { q.box.create("m1", "idea", "글 $it", "") }
    q.now += DAY + 1
    val tenth = q.box.create("m1", "idea", "열째", "")
    c.check("하루 지나면 다시, 열린 것은 10개까지", q.box.of("m1").count { it.open } == 10 && refused { q.box.create("m1", "idea", "열한째", "") } == "limit")
    q.close(tenth)
    c.check("하나가 끝나면 다시", refused { q.box.create("m1", "idea", "열한째", "") } == "-")
    c.check("거절된 것은 하루 수에 세지 않음", run {
        val x = Desk(File(dir, "count"))
        repeat(8) { refused { x.box.create("m1", "idea", "", "") } }
        (1..5).all { refused { x.box.create("m1", "idea", "글", "") } == "-" }
    })

    val s = Desk(File(dir, "status"))
    val f = s.send()
    s.now += MINUTE
    val working = s.box.decide(f.id, "new", "working", "", "admin:a")
    c.check("처리중: 글 없이도, 보낸 사람에게 새 답", working.status == "working" && !working.waits && working.open && working.unread && working.messages.size == 1 && working.closedAt == null)
    c.check("펼쳐 보면 새 답이 아님", !s.box.seen(f.id).unread)
    s.now += MINUTE
    val done = s.box.decide(f.id, "working", "done", "고쳤습니다", "admin:a")
    c.check("처리완료: 글이 붙고 끝난 때가 적힘", done.status == "done" && !done.open && done.closedAt == s.now && done.unread && done.messages.last().let { it.by == "admin:a" && it.text == "고쳤습니다" && it.at == s.now })
    val back = s.box.decide(f.id, "done", "working", "", "admin:b")
    c.check("끝난 것을 처리중으로 되돌림", back.status == "working" && back.closedAt == null)
    val no = s.box.decide(f.id, "working", "rejected", "광고입니다", "admin:b")
    c.check("기각", no.status == "rejected" && !no.open && no.messages.last().text == "광고입니다")
    c.check("접수됨에서 바로 끝내기", s.close(s.send()).status == "done" && s.close(s.send(), "rejected", "까닭").status == "rejected")
    s.again()
    c.check("다시 켜도 상태와 글이 그대로", s.box.find(f.id) == no)

    val g = s.send()
    var called = 0
    c.check("그 사이 상태가 바뀌었으면 거절하고 이용권을 건드리지 않음", refused { s.box.decide(g.id, "working", "rejected", "까닭", "admin:a") { called++ } } == "changed" && called == 0 && s.box.find(g.id) == g)
    s.close(g)
    c.check("끝난 것을 바로 다른 끝으로는 못 바꿈", refused { s.close(g, "rejected", "까닭") } == "changed" && refused { s.close(g, "done", "또") } == "changed")
    val h = s.send()
    c.check("기각에는 까닭이 꼭", refused { s.box.decide(h.id, "new", "rejected", "  ", "admin:a") { called++ } } == "bad_text" && called == 0)
    s.box.decide(h.id, "new", "working", "", "admin:a")
    c.check("처리중에서 처리중은 답만 — 글이 꼭", refused { s.box.decide(h.id, "working", "working", "", "admin:a") } == "bad_text" && s.box.decide(h.id, "working", "working", "보고 있습니다", "admin:a").messages.size == 2)
    c.check("모르는 상태·없는 번호", refused { s.box.decide(h.id, "working", "new", "글", "admin:a") } == "bad_request" && refused { s.box.decide("F999", "new", "done", "", "admin:a") } == "not_found")
    val before = s.box.find(h.id)
    c.check("이용권을 바꾸다 실패하면 상태도 그대로", runCatching { s.box.decide(h.id, "working", "rejected", "까닭", "admin:a") { error("실패") } }.isFailure && s.box.find(h.id) == before)

    val a = Desk(File(dir, "add"))
    val i = a.send()
    a.box.decide(i.id, "new", "working", "무엇을 눌렀나요?", "admin:a")
    a.now += MINUTE
    val more = a.box.add(i.id, " 지도를요 ")
    c.check("처리중에 덧붙이면 상태는 그대로, 다시 볼 것", more.status == "working" && more.waits && more.messages.last().let { it.by == "member" && it.text == "지도를요" })
    c.check("답하면 볼 것이 아님", !a.box.decide(i.id, "working", "working", "알겠습니다", "admin:a").waits)
    // 시계가 멈춰 있어도(같은 천분의 일초) 나중에 쓴 것이 나중이다
    val asked = a.box.add(i.id, "또")
    val seen = a.box.seen(i.id)
    val told = a.box.decide(i.id, "working", "working", "네", "admin:a")
    c.check("같은 순간의 덧붙임·읽음·답도 차례대로", asked.waits && !seen.unread && told.unread && !told.waits)
    a.close(i)
    c.check("끝난 것에는 못 덧붙임", refused { a.box.add(i.id, "글") } == "closed")
    val full = a.send()
    repeat(29) { a.box.add(full.id, "글 $it") }
    c.check("한 건에 글 30개까지, 운영자는 그래도 처리할 수 있음", refused { a.box.add(full.id, "서른하나") } == "limit" && a.close(full, "done", "끝").messages.size == 31)
    val gone = a.send()
    a.close(gone, "rejected", "까닭")
    val mine = a.send()
    a.box.delete(mine.id)
    c.check("지우기: 기각된 것은 못 지움", a.box.find(mine.id) == null && refused { a.box.delete(gone.id) } == "rejected" && a.box.find(gone.id) != null && refused { a.box.delete("F999") } == "not_found")

    val b = Desk(File(dir, "broken"))
    b.send()
    b.file.writeText("{\"nextId\": 7, \"items\": [{")
    b.again()
    c.check("깨진 파일은 따로 남기고 빈 목록으로", b.box.all().isEmpty() && b.file.parentFile.listFiles()!!.any { it.name.startsWith("feedback.json.broken-") && it.readText().endsWith("[{") })
}

/** 시험 사진: [w]×[h], 잡음을 섞어 [noise] 면 크게 */
internal fun jpeg(w: Int = 320, h: Int = 200, noise: Boolean = false): ByteArray {
    val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
    val g = img.createGraphics()
    g.color = Color(0x33, 0x77, 0xaa)
    g.fillRect(0, 0, w, h)
    g.color = Color.WHITE
    g.fillRect(w / 4, h / 4, w / 2, h / 2)
    g.dispose()
    if (noise) { val r = java.util.Random(7); for (y in 0 until h) for (x in 0 until w) img.setRGB(x, y, r.nextInt(0x1000000)) }
    return ByteArrayOutputStream().also { ImageIO.write(img, "jpg", it) }.toByteArray()
}

/** 머리(FF D8) 바로 뒤에 조각 [marker] 를 끼운다 */
private fun withSegment(jpg: ByteArray, marker: Int, body: ByteArray): ByteArray =
    jpg.copyOfRange(0, 2) + byteArrayOf(0xFF.toByte(), marker.toByte(), ((body.size + 2) shr 8).toByte(), (body.size + 2).toByte()) + body + jpg.copyOfRange(2, jpg.size)

private fun ByteArray.has(text: String) = String(this, Charsets.ISO_8859_1).contains(text)

private fun feedbackPictures(c: Checks, dir: File) {
    val plain = jpeg()
    val gps = withSegment(withSegment(plain, 0xE1, "Exif\u0000\u0000GPS 37.5665 126.9780".toByteArray()), 0xFE, "찍은 곳: 집".toByteArray())
    val clean = cleanJpeg(gps + "끝 뒤에 붙인 글".toByteArray())!!
    val shown = ImageIO.read(ByteArrayInputStream(clean))
    c.check("사진의 위치 정보·덧붙인 글이 떨어지고 그림은 그대로", gps.has("GPS") && !clean.has("GPS") && !clean.has("Exif") && !clean.has("찍은 곳".toByteArray().toString(Charsets.ISO_8859_1)) && !clean.has("끝 뒤".toByteArray().toString(Charsets.ISO_8859_1)) &&
        shown.width == 320 && shown.height == 200 && shown.getRGB(160, 100) == ImageIO.read(ByteArrayInputStream(plain)).getRGB(160, 100))
    c.check("모든 이름표 조각(APP1~13·15·설명)이 떨어짐", ((0xE1..0xED) + 0xEF + 0xFE).all { cleanJpeg(withSegment(plain, it, "SECRET".toByteArray()))!!.contentEquals(cleanJpeg(plain)) })
    c.check("색 정보(APP14)는 둠", cleanJpeg(withSegment(plain, 0xEE, "Adobe-X".toByteArray()))!!.has("Adobe-X"))
    val thumb = withSegment(byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + plain.copyOfRange(20, plain.size), 0xE0, "JFIF\u0000".toByteArray() + byteArrayOf(1, 2, 0, 0, 1, 0, 1, 2, 2) + "THUMBNAIL-12".toByteArray())
    c.check("앞에 붙은 작은 미리보기는 뗌", thumb.has("THUMBNAIL") && cleanJpeg(thumb)!!.let { !it.has("THUMBNAIL") && ImageIO.read(ByteArrayInputStream(it)).width == 320 })
    val progressive = ByteArrayOutputStream().also { out ->
        val w = ImageIO.getImageWritersByFormatName("jpg").next()
        val p = w.defaultWriteParam.also { it.progressiveMode = javax.imageio.ImageWriteParam.MODE_DEFAULT }
        w.output = ImageIO.createImageOutputStream(out)
        w.write(null, javax.imageio.IIOImage(ImageIO.read(ByteArrayInputStream(plain)), null, null), p)
        (w.output as javax.imageio.stream.ImageOutputStream).close()
    }.toByteArray()
    c.check("여러 번에 나눠 그리는 JPEG 도 됨", cleanJpeg(progressive)?.let { ImageIO.read(ByteArrayInputStream(it)).width } == 320)
    val scans = progressive.indices.filter { progressive[it] == 0xFF.toByte() && progressive.getOrNull(it + 1) == 0xDA.toByte() }
    /** 마지막 차례를 되풀이해 모두 [n] 번에 나눠 그리는 사진 */
    fun inScans(n: Int) = progressive.copyOf(progressive.size - 2).let { all -> List(n - scans.size) { all.copyOfRange(scans.last(), all.size) }.fold(all) { a, b -> a + b } } + byteArrayOf(0xFF.toByte(), 0xD9.toByte())
    c.check("나눠 그리는 것은 30번까지 (작은 파일 하나가 보는 사람의 브라우저를 몇 초씩 붙잡지 않게)", scans.size in 2..30 && cleanJpeg(inScans(30)) != null && cleanJpeg(inScans(31)) == null)

    val png = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB), "png", it) }.toByteArray()
    c.check("JPEG 가 아니면 거절", listOf(png, ByteArray(0), "<html>".toByteArray(), byteArrayOf(0xFF.toByte(), 0xD8.toByte()), byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())).all { cleanJpeg(it) == null })
    c.check("어디서 잘려도 거절", (2 until plain.size).all { cleanJpeg(plain.copyOf(it)) == null })
    c.check("가로세로 4,096 까지", cleanJpeg(jpeg(4096, 8)) != null && cleanJpeg(jpeg(4097, 8)) == null && cleanJpeg(jpeg(8, 4097)) == null)
    c.check("아무 글자나 넣어도 멈추거나 터지지 않음", run {
        val r = java.util.Random(3)
        (0 until 3000).all { val x = plain.clone(); repeat(1 + r.nextInt(12)) { x[r.nextInt(x.size)] = r.nextInt().toByte() }; runCatching { cleanJpeg(x) }.isSuccess }
    })

    val d = Desk(File(dir, "add"))
    val f = d.send()
    val one = d.box.addPic(f.id, gps)
    c.check("사진: 번호가 붙고 파일이 생김, 위치 정보 없이", one.pics == listOf(1) && d.files() == listOf("F1-1.jpg") && d.box.pic("F1", 1)!!.readBytes().let { !it.has("GPS") && it.contentEquals(cleanJpeg(gps)) })
    c.check("없는 번호의 사진", d.box.pic("F1", 2) == null && d.box.pic("F2", 1) == null && d.box.pic("F1", -1) == null)
    val kept = d.files()
    val bad = listOf(png, ByteArray(0), plain.copyOf(plain.size - 9), jpeg(4097, 8)).map { refused { d.box.addPic(f.id, it) } }
    val big = refused { d.box.addPic(f.id, jpeg(2200, 2200, noise = true).also { check(it.size > 2 * 1024 * 1024) }) }
    c.check("못 쓰는 사진은 거절하고 파일을 남기지 않음", bad.all { it == "bad_picture" } && big == "too_large" && d.files() == kept && d.box.find(f.id)!!.pics == listOf(1))
    d.box.addPic(f.id, plain)
    d.box.addPic(f.id, plain)
    c.check("세 장까지", refused { d.box.addPic(f.id, plain) } == "limit" && d.files() == listOf("F1-1.jpg", "F1-2.jpg", "F1-3.jpg"))
    d.again()
    c.check("다시 켜도 사진이 그대로", d.box.find(f.id)!!.pics == listOf(1, 2, 3) && d.box.pic(f.id, 3) != null)
    c.check("사진만 지우기", d.box.dropPics(f.id).let { it.pics.isEmpty() && it.messages.size == 1 } && d.files().isEmpty() && refused { d.box.addPic(f.id, plain) } == "limit")
    val late = d.send()
    d.now += 10 * MINUTE
    val inTime = refused { d.box.addPic(late.id, plain) }
    d.now += 1
    c.check("사진은 보낸 지 10분 안에", inTime == "-" && refused { d.box.addPic(late.id, plain) } == "late")
    c.check("끝난 것에는 사진을 못 넣음", d.send().let { x -> d.close(x); refused { d.box.addPic(x.id, plain) } == "closed" })
    d.box.delete(late.id)
    c.check("지우면 사진도 사라짐", d.files().isEmpty())
    val again = d.send()
    d.box.addPic(again.id, plain)
    d.box.dropPics(again.id)
    d.box.addPic(again.id, plain)
    c.check("지운 사진의 번호는 다시 쓰지 않음 (브라우저가 옛 사진을 보이지 않게)", d.box.find(again.id)!!.pics == listOf(2) && d.files() == listOf("${again.id}-2.jpg"))
    val other = d.send("m2")
    d.box.addPic(other.id, plain)
    d.box.dropMember("m2")
    c.check("회원 지우기: 그 회원의 글과 사진만", d.box.of("m2").isEmpty() && d.files() == listOf("${again.id}-2.jpg") && d.box.of("m1").isNotEmpty())
    d.pics.deleteRecursively()
    c.check("백업에서 되살려 사진 파일이 없어도 글은 그대로", d.box.pic(again.id, 2) == null && d.box.find(again.id)!!.pics == listOf(2))

    // 사진은 들어갔는데 답만 끊기면 화면이 같은 사진을 다시 보낸다 — 몇 번째 사진인지 함께 온다
    val r = Desk(File(dir, "resend"))
    val t = r.send()
    c.check("다시 온 같은 사진은 한 장", listOf(1, 1, 2, 2, 3, 3).all { n -> refused { r.box.addPic(t.id, plain, n) } == "-" } && r.box.find(t.id)!!.pics == listOf(1, 2, 3) && r.files() == listOf("F1-1.jpg", "F1-2.jpg", "F1-3.jpg"))
    val u = r.send()
    r.box.addPic(u.id, plain, 1)
    r.now += 10 * MINUTE + 1
    val late2 = listOf(1, 2).map { n -> refused { r.box.addPic(u.id, plain, n) } }
    r.box.dropPics(u.id)
    r.close(u)
    val ended = listOf(1, 2).map { n -> refused { r.box.addPic(u.id, plain, n) } }
    c.check("그 사이 10분이 지났거나 끝났거나 운영자가 지웠어도 이미 받은 것은 받은 것 $late2 $ended", late2 == listOf("-", "late") && ended == listOf("-", "closed") && r.box.find(u.id)!!.pics.isEmpty() && r.files().none { it.startsWith("${u.id}-") })
}

private fun feedbackSweep(c: Checks, dir: File) {
    val photo = jpeg()
    val size = cleanJpeg(photo)!!.size.toLong()
    val full = Desk(File(dir, "cap"), cap = size * 3)
    val (a, b, open) = List(3) { full.send().also { f -> full.box.addPic(f.id, photo) } }
    full.close(b)
    full.now += MINUTE
    full.close(a)
    val next = full.send()
    full.box.addPic(next.id, photo)
    c.check("합계를 넘으면 끝난 지 오래된 것의 사진부터 지움", full.box.find(b.id)!!.pics.isEmpty() && full.box.find(a.id)!!.pics == listOf(1) && full.files() == listOf("${a.id}-1.jpg", "${open.id}-1.jpg", "${next.id}-1.jpg").sorted())
    val last = full.send()
    full.box.addPic(last.id, photo)
    c.check("열린 것만 남았으면 새 사진만 거절하고 글은 남음", full.box.find(a.id)!!.pics.isEmpty() && full.send().let { f -> refused { full.box.addPic(f.id, photo) } == "full" && full.box.find(f.id) != null && full.files().size == 3 })

    val d = Desk(File(dir, "age"))
    val old = d.send().also { d.box.addPic(it.id, photo); d.close(it) }
    val closedAt = d.box.find(old.id)!!.closedAt!!
    val live = d.send("m2").also { d.box.addPic(it.id, photo) }
    File(d.pics, "F999-1.jpg").also { it.writeBytes(photo); it.setLastModified(d.now) }
    d.now = closedAt + 30 * DAY
    d.box.sweep()
    val stays = d.files()
    d.now += 1
    d.box.sweep()
    c.check("끝난 지 30일이 지나면 사진만 지움", stays.contains("${old.id}-1.jpg") && !d.files().contains("${old.id}-1.jpg") && d.box.find(old.id)!!.let { it.pics.isEmpty() && it.messages.size == 2 } && d.files().contains("${live.id}-1.jpg"))
    c.check("기록에 없는 파일은 30일까지는 둠 (백업을 되살린 직후일 수 있다)", d.files().contains("F999-1.jpg"))
    d.now += DAY * 2
    d.box.sweep()
    c.check("30일이 지난 주인 없는 파일은 지움", d.files() == listOf("${live.id}-1.jpg"))
    d.now = closedAt + 365 * DAY
    d.box.sweep()
    val year = d.box.find(old.id) != null
    d.now += 1
    d.box.sweep()
    d.again()
    c.check("끝난 지 1년이 지나면 글까지 지움, 열린 것은 그대로", year && d.box.find(old.id) == null && d.box.find(live.id)!!.pics == listOf(1))
}

// ------------------------------------------------------------ 회원의 주소와 소식 (서버를 띄워서)

private fun WebBrowser.write(text: String, kind: String = "bug") = call("POST", "feedback", jsonOf("kind" to kind, "text" to text, "about" to "웹 3.13.0 · Chrome · Windows"))
private fun WebBrowser.photo(id: String, jpg: ByteArray = jpeg()) = exchange("POST", "feedback/$id/pics", jpg)
private fun WebBrowser.Res.item(): JsonObject = json!!.getAsJsonObject("item")
private fun WebBrowser.Res.id(): String = item().get("id").asString
private fun WebBrowser.Res.ids(): List<String> = json!!.getAsJsonArray("items").map { it.asJsonObject.get("id").asString }
private fun WebBrowser.twin() = WebBrowser(base).also { it.ip = ip; it.cookies.putAll(cookies) }
private fun errorIn(body: ByteArray): String? = (JsonParser.parseString(String(body)) as JsonObject).get("error")?.asString
/** 소식 글 가운데 [type] 것들 */
private fun List<String>.news(type: String): List<JsonObject> = toList().zipWithNext().filter { (a, b) -> a == "event: $type" && b.startsWith("data: ") }.map { JsonParser.parseString(it.second.substring(6)).asJsonObject }

/** 몸통을 반만 보낸 채 둔 요청. [finish] = 나머지를 보내고 답의 상태 번호를 받는다 */
private class HalfSent(br: WebBrowser, path: String, private val body: ByteArray) {
    private val socket = Socket("127.0.0.1", URI(br.base).port)
    init {
        socket.getOutputStream().let {
            it.write("POST /api/$path HTTP/1.1\r\nHost: x\r\nCookie: ${br.cookieHeader()}\r\nX-Jamsu: 1\r\nContent-Length: ${body.size}\r\n\r\n".toByteArray())
            it.write(body, 0, body.size / 2)
            it.flush()
        }
    }
    fun finish(): Int {
        socket.getOutputStream().let { it.write(body, body.size / 2, body.size - body.size / 2); it.flush() }
        return socket.getInputStream().bufferedReader().readLine().split(' ')[1].toInt().also { close() }
    }
    fun close() = socket.close()
}

private fun LinkRig.memberScenario(c: Checks) {
    val (app, base, _) = launch("member", premiumMode = "allowlist")
    val pics = File(app.config.dataDir.absoluteFile.parentFile, "feedback-pics")
    c.check("로그인·약관 동의를 먼저", browser(base).call("GET", "feedback").status == 401 && browser(base).also { login(it, "Fresh") }.let { errorOf(it.write("글")) == "terms_required" && errorOf(it.call("GET", "feedback")) == "terms_required" })
    val ann = user(base, "Ann")
    val screens = listOf(ann.watch(), ann.watch())
    waitFor(3000) { screens.all { it.news("ready").isNotEmpty() } }
    val sent = ann.write("지도가 멈춥니다\n두 번째 줄")
    c.check("이용권이 없어도 보냄", sent.status == 200 && !ann.call("GET", "me").json!!.getAsJsonObject("license").get("active").asBoolean && sent.item().let {
        it.get("status").asString == "new" && it.get("kind").asString == "bug" && it.get("about").asString == "웹 3.13.0 · Chrome · Windows" && !it.get("unread").asBoolean &&
            it.getAsJsonArray("messages").single().asJsonObject.let { m -> m.get("text").asString == "지도가 멈춥니다\n두 번째 줄" && !m.get("staff").asBoolean }
    })
    val id = sent.id()
    c.check("못 쓰는 글은 400", errorOf(ann.write(" ")) == "bad_text" && errorOf(ann.write("글", "spam")) == "bad_request" && ann.call("POST", "feedback").status == 400)
    val up = ann.photo(id)
    val shown = ann.exchange("GET", "feedback/$id/pics/1")
    fun head(name: String) = shown.headers().firstValue(name).orElse("")
    c.check("사진을 붙이고 다시 봄: 사진으로만 읽히게", up.statusCode() == 200 && shown.statusCode() == 200 && ImageIO.read(ByteArrayInputStream(shown.body())).width == 320 && File(pics, "$id-1.jpg").isFile &&
        head("Content-Type") == "image/jpeg" && head("X-Content-Type-Options") == "nosniff" && head("Content-Security-Policy") == "default-src 'none'; sandbox" && head("Cache-Control") == "private, no-cache")
    c.check("그대로면 다시 보내지 않음 (304)", ann.exchange("GET", "feedback/$id/pics/1", headers = mapOf("If-None-Match" to head("ETag"))).let { it.statusCode() == 304 && it.body().isEmpty() })
    c.check("사진이 아닌 것·너무 큰 것", errorIn(ann.photo(id, "<script>".toByteArray()).body()) == "bad_picture" && ann.photo(id, ByteArray(3_000_000)).statusCode() == 413 && app.feedback.find(id)!!.pics == listOf(1))
    c.check("목록", ann.call("GET", "feedback").let { it.ids() == listOf(id) && it.json!!.get("unread").asInt == 0 && it.json.getAsJsonArray("items")[0].asJsonObject.getAsJsonArray("pics").map { n -> n.asInt } == listOf(1) })

    val bob = user(base, "Bob")
    val routes = listOf("GET" to "feedback/$id/pics/1", "POST" to "feedback/$id/pics", "POST" to "feedback/$id/messages", "POST" to "feedback/$id/seen", "DELETE" to "feedback/$id")
    val others = routes.map { (m, p) -> "$m $p" to bob.exchange(m, p, if (p.endsWith("pics")) jpeg() else "{\"text\":\"글\"}".toByteArray().takeIf { m == "POST" }).let { it.statusCode() to errorIn(it.body()) } }.filter { it.second != 404 to "not_found" }
    c.check("남의 것은 모두 없는 것 $others", others.isEmpty() && bob.call("GET", "feedback").ids().isEmpty() && app.feedback.find(id)!!.let { it.pics == listOf(1) && it.messages.size == 1 })
    val wrong = listOf("GET" to "feedback/$id", "PUT" to "feedback/$id", "POST" to "feedback/$id/other", "POST" to "feedback/$id/pics/1", "GET" to "feedback/$id/pics", "GET" to "feedback/$id/pics/9", "GET" to "feedback/$id/pics/x", "GET" to "feedback/$id/pics/1/x")
        .filter { (m, p) -> ann.exchange(m, p).statusCode() != 404 }
    c.check("없는 주소 $wrong", wrong.isEmpty())

    val add = ann.call("POST", "feedback/$id/messages", jsonOf("text" to "또 멈췄습니다"))
    c.check("덧붙이기: 내 다른 화면에도 소식", add.status == 200 && add.item().getAsJsonArray("messages").size() == 2 && waitFor(3000) { screens.all { it.news("feedback").size >= 3 } } && screens[0].news("feedback").all { it.get("unread").asInt == 0 && !it.has("item") })
    app.feedback.decide(id, "new", "working", "어느 서버인가요?", "admin:x")
    val late = ann.watch()
    c.check("새 답: 목록과 새로 붙은 화면에", waitFor(3000) { late.news("hello").singleOrNull()?.get("feedbackUnread")?.asInt == 1 } && ann.call("GET", "feedback").json!!.let { it.get("unread").asInt == 1 && it.getAsJsonArray("items")[0].asJsonObject.get("unread").asBoolean && !it.toString().contains("admin:x") })
    val before = screens.map { it.news("feedback").size }
    c.check("펼쳐 보면 다른 화면의 표시도 사라짐", ann.call("POST", "feedback/$id/seen").status == 200 && waitFor(3000) { screens.withIndex().all { (i, s) -> s.news("feedback").drop(before[i]).any { it.get("unread").asInt == 0 } } } && ann.call("GET", "feedback").json!!.get("unread").asInt == 0)

    val two = ann.write("둘째", "idea").id()
    val slow = HalfSent(ann, "feedback/$two/pics", jpeg())
    val busy = waitFor(3000) { errorIn(ann.photo(two, ByteArray(0)).body()) == "busy" }
    val bobToo = bob.photo(bob.write("밥의 글").id()).statusCode()
    slow.close()
    c.check("사진은 회원마다 한 번에 한 장, 끊긴 것은 남지 않음", busy && bobToo == 200 && waitFor(3000) { ann.photo(two).statusCode() == 200 } && app.feedback.find(two)!!.pics == listOf(1) && pics.list()!!.count { it.startsWith("$two-") } == 1)
    c.check("몇 번째 사진인지 적어 다시 보내면 한 장", listOf(1, 2, 2).map { ann.exchange("POST", "feedback/$two/pics?n=$it", jpeg()).statusCode() } == listOf(200, 200, 200) && app.feedback.find(two)!!.pics == listOf(1, 2))

    val m = app.store.account(offlineId("Ann"))!!.memberId!!
    app.license.setSuspended(m, true, "까닭", "admin:x", "admin:feedback-1")
    val no = listOf(ann.write("글"), ann.call("POST", "feedback/$id/messages", jsonOf("text" to "글")), ann.call("DELETE", "feedback/$id")).map { errorOf(it) } + errorIn(ann.photo(two).body())
    c.check("정지되면 보기와 읽음만 $no", no.all { it == "suspended" } && ann.call("GET", "feedback").ids() == listOf(two, id) && ann.call("POST", "feedback/$id/seen").status == 200 && ann.exchange("GET", "feedback/$id/pics/1").statusCode() == 200)
    val unsaid = listOf("privacy-ko.html" to "이용이 정지된 동안에는", "delete-account.html" to "이용이 정지된 동안에는", "privacy-en.html" to "while your access is suspended", "delete-account.html" to "while your access is suspended")
        .filter { (page, words) -> !ann.page("/$page", ann.ip!!).body.contains(words, ignoreCase = true) }
    c.check("정지된 동안 못 지우는 것이 방침과 탈퇴 안내에 적혀 있음 $unsaid", unsaid.isEmpty())
    app.license.setSuspended(m, false, null, "admin:x", "admin:feedback-2")
    c.check("지우기: 사진도", ann.call("DELETE", "feedback/$id").status == 200 && ann.call("GET", "feedback").ids() == listOf(two) && pics.list()!!.none { it.startsWith("$id-") })
    c.check("서버 기록의 경로는 번호를 가림", routeForLog("/api/feedback/F1/pics/2") == "/api/feedback/{…}/pics/{…}" && routeForLog("/api/feedback/F1/messages") == "/api/feedback/{…}/messages" && routeForLog("/api/feedback/F1/seen") == "/api/feedback/{…}/seen")
}

/** 앱에서는 이용권·입금 이야기가 어디로도 보이지 않는다 (결제 이야기가 오가는 것을 앱에 넣지 않는다) */
private fun LinkRig.phoneScenario(c: Checks) {
    val (app, base, _) = launch("phone", "admins=${offlineId("Boss")}\n")
    val ann = user(base, "Ann")
    val phone = FakePhone(base, token(ann, jsonOf("client" to "app", "device" to "Galaxy S24")))
    val bug = ann.write("버그").id()
    val pay = ann.write("입금했습니다", "pay").id()
    for (id in listOf(bug, pay)) app.feedback.decide(id, "new", "working", "답", "admin:x")
    phone.listen(all = true)
    val desk = ann.watch()
    waitFor(3000) { desk.news("hello").isNotEmpty() }
    c.check("앱의 목록과 새 답 수에 이용권·입금이 없음", phone.call("GET", "feedback").let { it.ids() == listOf(bug) && it.json!!.get("unread").asInt == 1 } && phone.last("hello")!!.get("feedbackUnread").asInt == 1 &&
        ann.call("GET", "feedback").let { it.ids() == listOf(pay, bug) && it.json!!.get("unread").asInt == 2 } && desk.news("hello").single().get("feedbackUnread").asInt == 2)
    c.check("앱에서 그 번호를 불러도 없는 것", listOf("POST" to "feedback/$pay/seen", "POST" to "feedback/$pay/messages", "DELETE" to "feedback/$pay").all { (m, p) -> phone.call(m, p, jsonOf("text" to "글").takeIf { m == "POST" }).let { it.status == 404 && errorOf(it) == "not_found" } })
    c.check("앱에서는 그 종류로 보내지 못함", phone.call("POST", "feedback", jsonOf("kind" to "pay", "text" to "글")).let { it.status == 400 && errorOf(it) == "bad_request" })
    ann.call("POST", "feedback/$pay/messages", jsonOf("text" to "확인 부탁드립니다"))
    ann.call("POST", "feedback/$bug/seen")
    c.check("소식도 앱의 것만", waitFor(3000) { desk.news("feedback").size == 2 && phone.count("feedback") == 1 } && phone.last("feedback")!!.get("unread").asInt == 0 && desk.news("feedback").last().get("unread").asInt == 1)
    val fromPhone = phone.call("POST", "feedback", jsonOf("kind" to "idea", "text" to "앱에서 보냄", "about" to "앱 2.12.0 (빌드 #102) · Galaxy S24 · Android 16"))
    val auth = mapOf("Authorization" to "Bearer ${phone.token}")
    val up = WebBrowser(base).exchange("POST", "feedback/${fromPhone.id()}/pics", jpeg(), auth)
    c.check("앱에서 글과 사진을 보내면 웹에도", up.statusCode() == 200 && ann.call("GET", "feedback").json!!.getAsJsonArray("items")[0].asJsonObject.let { it.get("id").asString == fromPhone.id() && it.get("about").asString.startsWith("앱 2.12.0") && it.getAsJsonArray("pics").size() == 1 } &&
        ann.exchange("GET", "feedback/${fromPhone.id()}/pics/1").statusCode() == 200)
    put(ann, "s1", "play.example.org")
    user(base, "Boss").call("POST", "admin/feedback/$pay", jsonOf("was" to "working", "status" to "rejected", "text" to "입금이 보이지 않습니다", "act" to "suspend", "ref" to "feedback-phone"))
    val told = waitFor(3000) { phone.last("license")?.has("reason") == true }
    val blocked = phone.call("POST", "servers/s1/start", JsonObject())
    val leaks = (phone.seen.map { it.second } + listOf(blocked.json, phone.call("GET", "feedback").json, phone.call("GET", "me").json)).map { it.toString() }.filter { it.contains("입금") }
    c.check("이용권·입금을 기각하면서 막아도 그 까닭은 앱에 가지 않음, 웹에는 보임 ${blocked.status} $leaks", told && blocked.status == 402 && blocked.json!!.get("message").asString.contains(pay) && leaks.isEmpty() && ann.call("GET", "feedback").json.toString().contains("입금이 보이지 않습니다"))
}

/** 탈퇴: 보내는 사이에 탈퇴해도 주인 없는 글과 사진이 남지 않는다 */
private fun LinkRig.leaveScenario(c: Checks) {
    val (app, base, _) = launch("leave")
    val pics = File(app.config.dataDir.absoluteFile.parentFile, "feedback-pics")
    val stay = user(base, "Stay").also { it.photo(it.write("남는 글").id()) }
    val gone = user(base, "Gone").also { it.photo(it.write("지울 글").id()) }
    app.license.setSuspended(app.store.account(offlineId("Gone"))!!.memberId!!, true, "까닭", "admin:x", "admin:feedback-3")
    gone.call("DELETE", "account")
    c.check("탈퇴하면 글과 사진이 사라짐 (정지된 회원도, 다른 회원 것은 그대로)", app.feedback.all().map { it.id } == listOf("F1") && pics.list()!!.toList() == listOf("F1-1.jpg") && stay.call("GET", "feedback").ids() == listOf("F1"))

    val racer = user(base, "Racer")
    val first = racer.write("먼저 보낸 글").id()
    val text = HalfSent(racer, "feedback", "{\"kind\":\"bug\",\"text\":\"보내는 사이에 탈퇴\"}".toByteArray())
    val photo = HalfSent(racer, "feedback/$first/pics", jpeg())
    Thread.sleep(500) // 두 요청이 로그인 확인을 지나 몸통을 기다리게
    racer.twin().call("DELETE", "account")
    val answers = listOf(text.finish(), photo.finish())
    c.check("탈퇴와 겹친 보내기: 남는 글과 사진이 없음 $answers", answers == listOf(401, 404) && app.feedback.all().map { it.id } == listOf("F1") && pics.list()!!.toList() == listOf("F1-1.jpg"))
}

/** 운영자: 목록·답·상태, 기각하면서 이용 막기 */
private fun LinkRig.deskScenario(c: Checks) {
    val admins = "admins=${offlineId("Boss")}\n"
    val (app, base, runner) = launch("desk", admins, premiumMode = "allowlist")
    File(app.config.dataDir, "premium.txt").writeText("Free\n")
    val (boss, staff, mem, free) = listOf("Boss", "Staff", "Mem", "Free").map { user(base, it) }
    val zed = user(base, "Zed")
    fun idOf(name: String) = app.store.account(offlineId(name))!!.memberId!!
    fun rec(name: String) = app.store.member(idOf(name))!!
    boss.call("POST", "admin/staff", jsonOf("member" to idOf("Staff")))
    val until = System.currentTimeMillis() + 30 * DAY - MINUTE
    for (name in listOf("Mem", "Zed")) app.license.setLicense(idOf(name), until, 2, "admin:x", "admin:feedback-$name")
    put(mem, "s1", "play.example.org")
    start(mem, "s1")
    val seen = mem.watch()
    val desk = boss.watch()
    waitFor(3000) { listOf(seen, desk).all { it.news("ready").isNotEmpty() } }
    var made = 0
    fun WebBrowser.decide(id: String, was: String, status: String, text: String = "", act: String? = null, ref: String? = "feedback-${made++}") =
        call("POST", "admin/feedback/$id", jsonOf("was" to was, "status" to status, "text" to text, "act" to act, "ref" to ref))
    fun WebBrowser.inbox(status: String) = call("GET", "admin/feedback?status=$status")
    fun WebBrowser.Res.row(id: String) = json!!.getAsJsonArray("items").map { it.asJsonObject }.first { it.get("id").asString == id }
    fun code(r: WebBrowser.Res) = if (r.status == 200) "200" else "${r.status} ${errorOf(r)}"

    val a = mem.write("첫째").id()
    val b = mem.write("입금했는데요", "pay").id()
    val answered = staff.decide(b, "new", "working", "확인하고 있습니다")
    c.check("목록 셋과 수", answered.status == 200 && boss.inbox("wait").let { it.ids() == listOf(a) && it.json!!.get("waiting").asInt == 1 && it.json.get("working").asInt == 1 } &&
        staff.inbox("working").ids() == listOf(b) && boss.inbox("closed").ids().isEmpty() && boss.call("GET", "admin/summary").json!!.get("waitingFeedback").asInt == 1)
    c.check("답: 보낸 사람 화면에 바로, 처리한 사람의 이름은 운영 화면에만", waitFor(3000) { seen.news("feedback").any { n -> n.get("unread").asInt == 1 && n.getAsJsonObject("item")?.let { it.get("id").asString == b && it.get("status").asString == "working" } == true } } &&
        boss.inbox("working").row(b).getAsJsonArray("messages")[1].asJsonObject.let { it.get("byName").asString == "Staff" && it.get("text").asString == "확인하고 있습니다" } && mem.call("GET", "feedback").json.toString().let { it.contains("확인하고 있습니다") && !it.contains("Staff") })
    mem.call("POST", "feedback/$b/messages", jsonOf("text" to "언제 되나요"))
    c.check("처리중에 덧붙이면 볼 것에도, 마지막에 움직인 것이 위로", boss.inbox("wait").let { it.ids() == listOf(b, a) && it.json!!.get("waiting").asInt == 2 && it.row(b).get("waits").asBoolean } && boss.inbox("working").ids() == listOf(b))
    mem.call("POST", "feedback/$a/messages", jsonOf("text" to "저도요"))
    c.check("먼저 보낸 것도 나중에 움직이면 맨 위로", boss.inbox("wait").ids() == listOf(a, b))
    c.check("보낸 사람의 이용권이 함께 보임", boss.inbox("wait").row(a).getAsJsonObject("member").let { it.get("name").asString == "Mem" && it.get("daysLeft").asInt in 29..30 && !it.get("keeps").asBoolean })
    c.check("하나만 새로 받기", boss.call("GET", "admin/feedback/$a").let { it.item().get("id").asString == a && it.item().has("member") } && code(boss.call("GET", "admin/feedback/F99")) == "404 not_found")
    c.check("운영자만", listOf(mem.inbox("wait"), mem.decide(a, "new", "done"), mem.call("DELETE", "admin/feedback/$a/pics"), mem.call("GET", "admin/feedback/$a")).all { code(it) == "403 forbidden" } && code(boss.inbox("other")) == "400 bad_request" && code(boss.call("POST", "admin/feedback")) == "404 not_found")

    mem.photo(a)
    val look = staff.exchange("GET", "feedback/$a/pics/1").statusCode() to free.exchange("GET", "feedback/$a/pics/1").statusCode()
    val cleared = staff.call("DELETE", "admin/feedback/$a/pics")
    c.check("사진: 운영자는 남의 것도 보고 지울 수 있음", look == 200 to 404 && cleared.item().getAsJsonArray("pics").isEmpty && staff.exchange("GET", "feedback/$a/pics/1").statusCode() == 404 && mem.call("GET", "feedback").json!!.getAsJsonArray("items").all { it.asJsonObject.getAsJsonArray("pics").isEmpty })
    val news = desk.news("feedbackNews")
    c.check("운영 화면의 소식: 새로 온 것과 덧붙인 것만 알림 줄", news.map { it.get("fresh").asBoolean } == listOf(true, true, false, true, true, false, false) && news[0].let { n -> n.get("waiting").asInt == 1 && n.getAsJsonObject("item").let { it.get("name").asString == "Mem" && it.get("kind").asString == "bug" } } &&
        news.last().get("waiting").asInt == 2 && seen.news("feedbackNews").isEmpty())

    val plain = mem.write("광고 1").id()
    c.check("기각만: 이용권은 그대로", code(boss.decide(plain, "new", "rejected", "광고입니다")) == "200" && rec("Mem").let { !it.suspended && it.licenseUntil == until } && runner.runs.single().stops == 0 && boss.inbox("closed").ids() == listOf(plain))
    val spam = mem.write("광고 2").id()
    val odd = listOf(boss.decide(spam, "new", "done", "", "suspend"), boss.decide(spam, "new", "rejected", " ", "suspend"), boss.decide(spam, "new", "rejected", "까닭", "delete"), boss.decide(spam, "new", "rejected", "까닭", "suspend", ref = null), boss.decide(spam, "new", "gone")).map(::code)
    c.check("잘못된 처리는 아무것도 바꾸지 않음 $odd", odd == listOf("400 bad_request", "400 bad_text", "400 bad_request", "400 bad_request", "400 bad_request") && !rec("Mem").suspended && app.feedback.find(spam)!!.status == "new")
    val mine = listOf(staff.write("관리자의 글"), boss.write("주인의 글")).map { it.id() }
    val guarded = listOf(boss.decide(mine[0], "new", "rejected", "까닭", "suspend"), staff.decide(mine[1], "new", "rejected", "까닭", "end"), boss.decide(mine[1], "new", "rejected", "까닭", "suspend")).map(::code)
    c.check("주인·관리자가 보낸 것은 기각만 $guarded", guarded.all { it == "403 staff_target" } && !rec("Staff").suspended && !rec("Boss").suspended && code(staff.decide(mine[0], "new", "rejected", "까닭")) == "200")

    val stopped = staff.decide(spam, "new", "rejected", "광고\n그만", "suspend", "feedback-once")
    val why = "건의·문의 기각 ($spam)" // 까닭 글은 그 건에만 — 정지 사유는 연결한 앱과 게임에도 가고 기간 기록에 오래 남는다
    c.check("기각 + 정지: 잠수가 멈추고 어느 건 때문인지 남음, 남은 기간은 그대로", code(stopped) == "200" && rec("Mem").let { it.suspended && it.suspendReason == why && it.licenseUntil == until } && runner.runs.single().stops == 1 &&
        app.ledger.of(idOf("Mem"), 1).single().let { it.kind == "suspend" && it.note == why && it.by == "admin:${offlineId("Staff")}" } && waitFor(3000) { seen.news("license").lastOrNull()?.let { !it.get("active").asBoolean && it.get("reason").asString == why } == true && seen.news("role").isNotEmpty() })
    c.check("같은 것을 다시 보내도 한 번만", code(staff.decide(spam, "new", "rejected", "광고\n그만", "suspend", "feedback-once")) == "409 changed" && app.ledger.entries().count { it.ref == "admin:feedback-once" } == 1)
    boss.call("POST", "admin/members/${idOf("Mem")}/unsuspend", jsonOf("ref" to "feedback-free-1"))
    val back = boss.decide(spam, "rejected", "working")
    val between = rec("Mem").suspended
    c.check("되돌려도 이용권은 그대로이고, 다시 기각하면 다시 막힘", code(back) == "200" && !between && code(boss.decide(spam, "working", "rejected", "역시 광고 ".repeat(99), "suspend")) == "200" && rec("Mem").let { it.suspended && it.suspendReason == why })

    boss.call("POST", "admin/members/${idOf("Mem")}/unsuspend", jsonOf("ref" to "feedback-free-2"))
    start(mem, "s1")
    val last = mem.write("장난").id()
    c.check("기각 + 기간 없애기: 잠수가 바로 멈춤", code(boss.decide(last, "new", "rejected", "장난", "end")) == "200" && rec("Mem").let { it.licenseUntil == null && !it.suspended && it.sessions == 2 } && runner.runs.size == 2 && runner.runs.last().stops == 1 &&
        app.ledger.of(idOf("Mem"), 1).single().note == "건의·문의 기각 ($last)" && !mem.call("GET", "me").json!!.getAsJsonObject("license").get("active").asBoolean)
    val listed = free.write("무료 회원의 글").id()
    c.check("무료 명단의 회원은 기간을 없앨 수 없음 (없애도 계속 쓴다)", boss.inbox("wait").row(listed).getAsJsonObject("member").get("keeps").asBoolean && code(boss.decide(listed, "new", "rejected", "까닭", "end")) == "409 keeps" && app.feedback.find(listed)!!.status == "new" &&
        code(boss.decide(listed, "new", "rejected", "까닭", "suspend")) == "200" && rec("Free").suspended && boss.inbox("closed").row(listed).getAsJsonObject("member").get("keeps").asBoolean)
    val junk = zed.write("사진 아닌 것을 계속").id()
    c.check("사진은 10분에 서른 번까지 (거절한 것도 셈)", List(31) { errorIn(zed.exchange("POST", "feedback/$junk/pics", ByteArray(9)).body()) }.let { it.take(30).all { e -> e == "bad_picture" } && it.last() == "rate_limited" })

    val race = zed.write("둘이 함께").id()
    val both = listOf(boss, staff).mapIndexed { i, who -> java.util.concurrent.CompletableFuture.supplyAsync { code(who.decide(race, "new", "rejected", "까닭", "suspend", "feedback-race-$i")) } }.map { it.get() }.sorted()
    c.check("늦은 처리는 거절: 둘이 함께 눌러도 한 번만 $both", both == listOf("200", "409 changed") && app.ledger.of(idOf("Zed"), 10).count { it.kind == "suspend" } == 1)
    boss.call("POST", "admin/members/${idOf("Zed")}/unsuspend", jsonOf("ref" to "feedback-free-3"))
    val erased = zed.write("지울 글").id()
    zed.call("DELETE", "feedback/$erased")
    c.check("그 사이 지운 것", code(boss.decide(erased, "new", "rejected", "까닭", "suspend")) == "404 not_found" && !rec("Zed").suspended)

    // 이용권을 바꾼 기록을 쓴 직후 꺼졌다: 다시 켜고 같은 창에서 다시 누르면 이어서 기각된다
    val cut = zed.write("꺼지는 사이").id()
    app.license.crashAfterLedgerForTest = true
    val crashed = boss.decide(cut, "new", "rejected", "까닭", "suspend", "feedback-crash").status
    val kept = app.feedback.find(cut)!!.status
    app.stop()
    val (next, base2, _) = launch("desk", admins, premiumMode = "allowlist")
    val again = WebBrowser(base2).also { it.ip = boss.ip; it.cookies.putAll(boss.cookies) }
    c.check("이용권을 바꾼 직후 꺼졌어도 다시 누르면 이어짐 (이용권은 한 번만)", crashed == 500 && kept == "new" && code(again.decide(cut, "new", "rejected", "까닭", "suspend", "feedback-crash")) == "200" && next.feedback.find(cut)!!.status == "rejected" &&
        next.store.member(next.store.account(offlineId("Zed"))!!.memberId!!)!!.suspended && next.ledger.entries().count { it.ref == "admin:feedback-crash" } == 1)
}
