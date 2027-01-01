import kr.jamsuham.cloud.ApiError
import kr.jamsuham.cloud.Feedback
import kr.jamsuham.cloud.FeedbackRec
import kr.jamsuham.cloud.cleanJpeg
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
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
private fun jpeg(w: Int = 320, h: Int = 200, noise: Boolean = false): ByteArray {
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
