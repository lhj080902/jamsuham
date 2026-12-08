import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kr.jamsuham.cloud.NetGuard
import kr.jamsuham.cloud.Packs
import kr.jamsuham.core.CoreLog
import kr.jamsuham.core.pack.PackFonts
import kr.jamsuham.core.pack.PackNet
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.CRC32
import java.util.zip.Inflater
import javax.imageio.ImageIO

// 웹 칭호 그림 시험 (`harness packweb`, 서버 없이). 계획: docs/superpowers/plans/2026-12-09-web-phase5-glyphs.md
// 묶음: 엔진(PackNet) — Task 1 · 팩 저장(Packs) — Task 2

/** 그림 글자 둘(U+E001·U+E002, 16×8 그림의 두 칸)이 든 작은 팩 */
internal fun tinyPack(): ByteArray = craftZip(
    listOf(
        CraftEntry("assets/minecraft/font/default.json", fontJson(listOf(Provider("a.png", listOf(0xE001, 0xE002), perRow = 2)))),
        CraftEntry("assets/minecraft/textures/font/a.png", realPng(16, 8)),
    ),
)

/** 기본 글꼴에 [cps] 글자들을 [png] 한 장(한 줄)으로 넣은 팩 */
private fun packOf(cps: List<Int>, png: ByteArray): ByteArray = craftZip(
    listOf(
        CraftEntry("assets/minecraft/font/default.json", fontJson(listOf(Provider("a.png", cps, perRow = cps.size)))),
        CraftEntry("assets/minecraft/textures/font/a.png", png),
    ),
)

/** 화소가 무작위인(줄여지지 않는) 불투명 PNG */
private fun noisyPng(w: Int, h: Int, seed: Long): ByteArray {
    val rnd = java.util.Random(seed)
    val img = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB)
    for (x in 0 until w) for (y in 0 until h) img.setRGB(x, y, 0xFF000000.toInt() or rnd.nextInt(0x1000000))
    return ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()
}

/** PNG 조각들: (종류, 내용 시작 위치, 길이) */
private fun pngChunks(png: ByteArray): List<Triple<String, Int, Int>> {
    fun int(o: Int) = ((png[o].toInt() and 0xFF) shl 24) or ((png[o + 1].toInt() and 0xFF) shl 16) or ((png[o + 2].toInt() and 0xFF) shl 8) or (png[o + 3].toInt() and 0xFF)
    val out = ArrayList<Triple<String, Int, Int>>()
    var o = 8
    while (o + 12 <= png.size) {
        val len = int(o)
        out += Triple(String(png, o + 4, 4, Charsets.ISO_8859_1), o + 8, len)
        o += 12 + len
    }
    return out
}

/** 보호 도구처럼 IDAT 조각의 CRC 와 zlib 의 adler32 를 틀리게 만든다 (마인크래프트는 읽고 libpng·브라우저는 거부) */
private fun breakPng(png: ByteArray): ByteArray {
    val b = png.copyOf()
    val idats = pngChunks(b).filter { it.first == "IDAT" }
    for ((_, start, len) in idats) b[start + len] = (b[start + len].toInt() xor 0x5A).toByte()
    idats.last().let { (_, start, len) -> b[start + len - 1] = (b[start + len - 1].toInt() xor 0x5A).toByte() }
    return b
}

/** 모든 조각의 CRC 가 맞는지 */
private fun crcsOk(png: ByteArray): Boolean = pngChunks(png).all { (type, start, len) ->
    val crc = CRC32().apply { update(type.toByteArray(Charsets.ISO_8859_1)); update(png, start, len) }.value
    val stored = ((png[start + len].toLong() and 0xFF) shl 24) or ((png[start + len + 1].toLong() and 0xFF) shl 16) or
        ((png[start + len + 2].toLong() and 0xFF) shl 8) or (png[start + len + 3].toLong() and 0xFF)
    crc == stored
}

/** IDAT 를 zlib(adler32 확인)으로 끝까지 풀 수 있는지 */
private fun inflatesClean(png: ByteArray): Boolean {
    val data = ByteArrayOutputStream()
    for ((type, start, len) in pngChunks(png)) if (type == "IDAT") data.write(png, start, len)
    val inf = Inflater()
    return try {
        inf.setInput(data.toByteArray())
        val buf = ByteArray(64 * 1024)
        while (!inf.finished()) {
            if (inf.inflate(buf) == 0 && (inf.needsInput() || inf.needsDictionary())) return false
        }
        true
    } catch (e: java.util.zip.DataFormatException) {
        false
    } finally {
        inf.end()
    }
}

private fun pixelsOf(png: ByteArray): List<Int>? = ImageIO.read(png.inputStream())?.let { img -> (0 until img.height).flatMap { y -> (0 until img.width).map { x -> img.getRGB(x, y) } } }

/** fonts.json 의 그림 크기들과 기본 글꼴의 줄들 */
private fun imagesOf(t: JsonObject?): List<List<Int>>? = t?.getAsJsonArray("images")?.map { e -> e.asJsonArray.map { it.asInt } }
private fun rowsOf(t: JsonObject?, font: String = "minecraft:default"): List<List<Int>> =
    t?.getAsJsonObject("fonts")?.getAsJsonArray(font)?.map { e -> e.asJsonArray.map { it.asInt } } ?: emptyList()

/** 확인한 주소와 받은 양을 적어 두는 PackNet. [refuse] 가 true 인 주소는 막는다 */
private class RecordingNet(private val refuse: (URL) -> Boolean = { false }) : PackNet {
    val checked = CopyOnWriteArrayList<String>()
    val got = AtomicLong()
    override fun check(url: URL) {
        checked += url.toString()
        if (refuse(url)) throw IOException("막음: $url")
    }
    override fun received(bytes: Int) {
        got.addAndGet(bytes.toLong())
    }
}

fun packWebTest(): Boolean {
    val c = Checks("packweb")
    val quiet = CoreLog { _, _, _ -> }
    val dirs = ArrayList<File>()
    fun fresh(name: String) = File("" + TMP + "/packweb-$name-" + System.nanoTime()).also { dirs += it }
    val servers = ArrayList<RangeServer>()
    fun server() = RangeServer().also { servers += it }
    val stores = ArrayList<Packs>()
    fun attempt(name: String, body: () -> Boolean) {
        c.check(name, try {
            body()
        } catch (t: Throwable) {
            println("    $name: ${t.javaClass.simpleName} ${t.message}")
            false
        })
    }
    try {
        // ---- 엔진: PackNet
        val a = server()
        val b = server()
        b.body = tinyPack()
        a.redirect = b.url
        attempt("check: 처음 주소와 리디렉션한 주소를 차례로") {
            val net = RecordingNet()
            val set = PackFonts.load(a.url, null, fresh("e1"), 0, quiet, net)
            println("    → 글자 ${set.glyphCount} · 확인한 주소 ${net.checked.take(4)}")
            set.glyphCount == 2 && net.checked.take(2) == listOf(a.url, b.url)
        }
        attempt("check 가 막은 리디렉션 주소로는 요청이 가지 않음") {
            val a2 = server()
            val b2 = server()
            b2.body = tinyPack()
            a2.redirect = b2.url
            val port = URL(b2.url).port
            val blocked = try {
                PackFonts.load(a2.url, null, fresh("e2"), 0, quiet, RecordingNet { it.port == port })
                false
            } catch (e: IOException) {
                true
            }
            blocked && a2.requests.get() == 1 && b2.requests.get() == 0
        }
        attempt("received: 받은 바이트를 모두 셈") {
            b.served.set(0)
            val net = RecordingNet()
            val set = PackFonts.load(b.url, null, fresh("e3"), 0, quiet, net)
            val diff = b.served.get() - net.got.get()
            println("    → 서버가 보냄 ${b.served.get()} · 셈 ${net.got.get()}")
            set.glyphCount == 2 && net.got.get() > 0 && diff in 0..1
        }
        attempt("net 없이 부르면 예전과 같음") {
            PackFonts.load(b.url, null, fresh("e4"), 0, quiet).glyphCount == 2
        }

        // ---- 팩 저장 (Packs)
        storeTests(c, ::attempt, ::fresh, ::server, stores)
    } finally {
        stores.forEach { it.close() }
        servers.forEach { it.stop() }
        dirs.forEach { it.deleteRecursively() }
    }
    return c.done()
}

/** 받기를 부르고, loading 이면 끝날 때(done)까지 기다린다 → (돌려받은 상태, done 의 상태 또는 null) */
private fun fetch(packs: Packs, member: String, url: String, hash: String, ms: Long = 8000): Pair<Packs.State, Packs.State?> {
    val q = LinkedBlockingQueue<Packs.State>()
    val first = packs.request(member, url, hash) { q.put(it) }
    return first to (if (first.state == "loading") q.poll(ms, TimeUnit.MILLISECONDS) else null)
}

private fun tableOf(packs: Packs, id: String): JsonObject? = packs.fonts(id)?.let { JsonParser.parseString(it.readText()).asJsonObject }

private fun storeTests(
    c: Checks,
    attempt: (String, () -> Boolean) -> Unit,
    fresh: (String) -> File,
    server: () -> RangeServer,
    stores: MutableList<Packs>,
) {
    fun store(dir: File, allowPrivate: Boolean = true, dayQuota: Long = Packs.DAY_QUOTA, diskCap: Long = Packs.DISK_CAP, clock: () -> Long) =
        Packs(dir, allowPrivate, dayQuota, diskCap, clock).also { stores += it }
    var now = System.currentTimeMillis()
    val root = fresh("store")
    val packs = store(root) { now }
    val ps = server()
    ps.body = tinyPack()
    val id1 = Packs.id(ps.url, "h1")
    val id2 = Packs.id(ps.url, "h2")

    attempt("id: url 이나 hash 가 다르면 다름, 소문자 40자") {
        val ids = listOf(Packs.id("http://x.example/p.zip", "a"), Packs.id("http://x.example/p.zip", "b"), Packs.id("http://y.example/p.zip", "a"))
        ids.toSet().size == 3 && ids.all { Regex("[0-9a-f]{40}").matches(it) }
    }
    attempt("받기 → loading → ready(글자 2·글꼴 1), 표와 그림") {
        val (first, done) = fetch(packs, "A", ps.url, "h1")
        val t = tableOf(packs, id1)
        val img = packs.image(id1, 0)?.let { ImageIO.read(it) }
        println("    → ${first.state} → ${done?.state} 글자 ${done?.glyphs} 글꼴 ${done?.fonts} note ${done?.note} / 그림 ${imagesOf(t)} 줄 ${rowsOf(t)}")
        first.state == "loading" && done?.state == "ready" && done.glyphs == 2 && done.fonts == 1 && done.gen > 0 &&
            imagesOf(t) == listOf(listOf(16, 8)) && rowsOf(t).containsAll(listOf(listOf(0xE001, 0, 0, 0, 2, 1, 8, 7), listOf(0xE002, 0, 1, 0, 2, 1, 8, 7))) &&
            img?.width == 16 && img.height == 8
    }
    attempt("ready 면 다시 받지 않음") {
        val before = ps.requests.get()
        var called = false
        val again = packs.request("A", ps.url, "h1") { called = true }
        Thread.sleep(300)
        again.state == "ready" && again.glyphs == 2 && !called && ps.requests.get() == before
    }
    attempt("두 회원이 동시에 → 한 번만 받고 둘 다 ready, 받는 양은 처음 회원만") {
        ps.delayMs = 300
        val probes = ps.probes.get()
        val qa = LinkedBlockingQueue<Packs.State>()
        val qb = LinkedBlockingQueue<Packs.State>()
        val sa = packs.request("A2", ps.url, "h2") { qa.put(it) }
        val sb = packs.request("B2", ps.url, "h2") { qb.put(it) }
        val da = qa.poll(10, TimeUnit.SECONDS)
        val db = qb.poll(10, TimeUnit.SECONDS)
        ps.delayMs = 0
        println("    → ${sa.state}/${sb.state} → ${da?.state}/${db?.state} 확인 요청 ${ps.probes.get() - probes} 받은 양 ${packs.usedToday("A2")}/${packs.usedToday("B2")}")
        sa.state == "loading" && sb.state == "loading" && da?.state == "ready" && db?.state == "ready" &&
            ps.probes.get() - probes == 1 && packs.usedToday("A2") > 0 && packs.usedToday("B2") == 0L
    }
    attempt("같은 주소라도 hash 가 다르면 따로 받음(남의 그림을 받지 않음)") {
        ps.body = packOf(listOf(0xE00A), realPng(8, 8))
        val (_, done) = fetch(packs, "A", ps.url, "h3")
        ps.body = tinyPack()
        done?.state == "ready" && rowsOf(tableOf(packs, Packs.id(ps.url, "h3"))).map { it[0] } == listOf(0xE00A)
    }
    attempt("망가진 PNG 는 고쳐서 내줌") {
        val original = noisyPng(16, 8, 11)
        val broken = breakPng(original)
        ps.body = packOf(listOf(0xE001, 0xE002), broken)
        val (_, done) = fetch(packs, "A", ps.url, "h4")
        ps.body = tinyPack()
        val served = packs.image(Packs.id(ps.url, "h4"), 0)?.readBytes()
        println("    → ${done?.state} 깨뜨린 것: CRC ${crcsOk(broken)} 풀림 ${inflatesClean(broken)} / 내준 것: ${served?.let { "CRC ${crcsOk(it)} 풀림 ${inflatesClean(it)}" }}")
        !crcsOk(broken) && !inflatesClean(broken) && done?.state == "ready" && served != null &&
            crcsOk(served) && inflatesClean(served) && pixelsOf(served) == pixelsOf(original)
    }
    attempt("읽을 수 없는 그림의 글자는 표에서 뺌") {
        ps.body = packOf(listOf(0xE001, 0xE002), "this is not a png".toByteArray())
        val (first, done) = fetch(packs, "A", ps.url, "h5")
        ps.body = tinyPack()
        val t = tableOf(packs, Packs.id(ps.url, "h5"))
        println("    → ${(done ?: first).state} 그림 ${imagesOf(t)} 줄 ${rowsOf(t)}")
        done?.state == "ready" && imagesOf(t) == emptyList<List<Int>>() && rowsOf(t).isEmpty()
    }
    attempt("받는 양: 넘으면 failed(받는 양 글)·파일 없음, 쉬는 횟수에 안 셈, 다음 날 다시") {
        var qnow = System.currentTimeMillis()
        val qp = store(fresh("quota"), dayQuota = 2000) { qnow }
        val qs = server()
        qs.body = packOf(listOf(0xE001), noisyPng(64, 64, 7))
        val quota = "오늘 이 회원이 받을 수 있는 리소스팩 양("
        val notes = ArrayList<String?>()
        fetch(qp, "Q", qs.url, "q").let { (f, d) -> notes += (d ?: f).note }
        val afterFirst = qs.requests.get()
        repeat(3) { fetch(qp, "Q", qs.url, "q").let { (f, d) -> notes += (d ?: f).note } }
        val sameAfter = qs.requests.get() == afterFirst
        val rNote = fetch(qp, "R", qs.url, "q").let { (f, d) -> (d ?: f).note }
        val afterR = qs.requests.get()
        qnow += 24L * 60 * 60 * 1000
        fetch(qp, "Q", qs.url, "q")
        println("    → 글 ${notes.map { it?.take(24) }} · 요청 $afterFirst/$afterR/${qs.requests.get()} · R ${rNote?.take(24)}")
        notes.size == 4 && notes.all { it?.startsWith(quota) == true } && qp.fonts(Packs.id(qs.url, "q")) == null && sameAfter &&
            afterR > afterFirst && rNote?.startsWith(quota) == true && qs.requests.get() > afterR
    }
    attempt("세 번 실패 → 10분 쉼") {
        var fnow = System.currentTimeMillis()
        val fp = store(fresh("fail")) { fnow }
        val fs = server()
        fs.status = 404
        val notes = (1..3).map { fetch(fp, "F", fs.url, "f").let { (f, d) -> (d ?: f).note } }
        val before = fs.requests.get()
        val rest = fetch(fp, "F", fs.url, "f").let { (f, d) -> (d ?: f).note }
        val same = fs.requests.get() == before
        fnow += 10L * 60 * 1000
        fetch(fp, "F", fs.url, "f")
        println("    → ${notes.map { it?.take(30) }} · 넷째 $rest · 요청 $before → ${fs.requests.get()}")
        notes.all { it?.contains("HTTP 404") == true } && rest == "여러 번 실패해서 10분 뒤에 다시 받습니다" && same && fs.requests.get() > before
    }
    attempt("내부망 막기") {
        val gp = store(fresh("guard"), allowPrivate = false) { System.currentTimeMillis() }
        val gs = server()
        gs.body = tinyPack()
        val st = fetch(gp, "G", gs.url, "g").let { (f, d) -> d ?: f }
        fun refused(u: String, allow: Boolean) = try {
            NetGuard.checkPackUrl(URL(u), allow)
            false
        } catch (e: IOException) {
            true
        }
        println("    → ${st.state} ${st.note} · 요청 ${gs.requests.get()}")
        st.state == "failed" && st.note?.contains("내부망·특수 주소") == true && gs.requests.get() == 0 &&
            refused("file:///x", true) && refused("http://8.8.8.8:22/", false) && !refused("http://8.8.8.8/p.zip", false) &&
            refused("http://localhost/", false) && refused("http://10.0.0.1/", false) && refused("http://[::1]/", false)
    }
    attempt("다시 켜도 디스크에서 ready") {
        val before = ps.requests.get()
        val again = store(root) { now }
        val st = again.state(ps.url, "h1")
        st?.state == "ready" && st.glyphs == 2 && again.fonts(id1) != null && ps.requests.get() == before
    }
    attempt("정리: 7일 안 쓰고 안 쓰는 중이면 지움, 쓰는 중이면 남김, 합계 넘으면 오래된 것부터") {
        val old = now - 8L * 24 * 60 * 60 * 1000
        File(root, "$id1/used").setLastModified(old)
        File(root, "$id2/used").setLastModified(old)
        packs.prune(setOf(id1))
        val aged = File(root, id1).isDirectory && !File(root, id2).exists() && File(root, Packs.id(ps.url, "h3")).isDirectory
        var cnow = System.currentTimeMillis()
        val capRoot = fresh("cap")
        val cp = store(capRoot, diskCap = 1) { cnow }
        val ids = listOf("c1", "c2", "c3").map { h -> fetch(cp, "C", ps.url, h); Packs.id(ps.url, h) }
        ids.forEachIndexed { i, id -> File(capRoot, "$id/used").setLastModified(cnow - (i + 1) * 60_000L) }
        cp.prune(setOf(ids[2]))
        val kept = ids.map { File(capRoot, it).isDirectory }
        cp.prune(emptySet())
        val gone = !File(capRoot, ids[2]).exists()
        println("    → 7일: $aged · 합계: $kept → 마지막 $gone")
        aged && kept == listOf(false, false, true) && gone
    }
}
