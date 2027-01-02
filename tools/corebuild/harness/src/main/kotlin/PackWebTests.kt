import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kr.jamsuham.cloud.CloudApp
import kr.jamsuham.cloud.Config
import kr.jamsuham.cloud.NetGuard
import kr.jamsuham.cloud.Packs
import kr.jamsuham.core.cloud.CloudClient
import kr.jamsuham.core.cloud.CloudEntry
import kr.jamsuham.core.cloud.CloudStream
import kr.jamsuham.core.cloud.Wire
import kr.jamsuham.core.CoreLog
import kr.jamsuham.core.pack.PackFonts
import kr.jamsuham.core.pack.PackNet
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URL
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.CRC32
import java.util.zip.Inflater
import javax.imageio.ImageIO

// 웹 칭호 그림 시험 (`harness packweb`, 서버 없이). 계획: docs/superpowers/plans/2026-12-09-web-phase5-glyphs.md
// 묶음: 엔진(PackNet) — Task 1 · 팩 저장(Packs) — Task 2 · 세션·REST — Task 3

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
    val apps = ArrayList<CloudApp>()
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

        // ---- 세션·REST
        sessionTests(c, ::attempt, ::fresh, ::server, apps)
    } finally {
        apps.forEach { try { it.stop() } catch (_: Throwable) {} }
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

/** 오류 답의 error */
private fun errOf(r: HttpResponse<ByteArray>): String? = try {
    JsonParser.parseString(r.body().toString(Charsets.UTF_8)).asJsonObject.get("error")?.asString
} catch (e: Exception) {
    null
}

/** 요청만 보내고 답은 읽지 않는 받기 (아주 느리게 읽는 사람) */
private fun stall(port: Int, path: String, token: String): Socket {
    val s = Socket()
    s.receiveBufferSize = 4096
    s.connect(InetSocketAddress("127.0.0.1", port), 3000)
    s.getOutputStream().write("GET $path HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nAuthorization: Bearer $token\r\n\r\n".toByteArray())
    s.getOutputStream().flush()
    return s
}

private fun tableOf(packs: Packs, id: String): JsonObject? = packs.fonts(id)?.let { JsonParser.parseString(it.readText()).asJsonObject }

private fun storeTests(
    c: Checks,
    attempt: (String, () -> Boolean) -> Unit,
    fresh: (String) -> File,
    server: () -> RangeServer,
    stores: MutableList<Packs>,
) {
    fun store(
        dir: File, allowPrivate: Boolean = true, dayQuota: Long = Packs.DAY_QUOTA, diskCap: Long = Packs.DISK_CAP,
        dayStarts: Int = Packs.DAY_STARTS, memberActive: Int = Packs.MEMBER_ACTIVE, deadlineMs: Long = Packs.DEADLINE_MS,
        maxImages: Int = Packs.MAX_IMAGES, maxPacks: Int = Packs.MAX_PACKS,
        resolve: (String) -> Array<InetAddress> = InetAddress::getAllByName, clock: () -> Long,
    ) = Packs(dir, allowPrivate, dayQuota, diskCap, clock, dayStarts, memberActive, deadlineMs, maxImages, maxPacks, resolve).also { stores += it }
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
    attempt("표에 기본 글꼴로 이어지는 글꼴과 다 읽지 못한 글꼴") {
        val fs = server().apply {
            body = craftZip(
                listOf(
                    CraftEntry("assets/p/textures/font/a.png", realPng(8, 8)),
                    CraftEntry("assets/p/font/text.json", """{"providers":[{"type":"bitmap","file":"p:font/a.png","ascent":7,"chars":["\uE001"]},{"type":"reference","id":"minecraft:default"}]}""".toByteArray()),
                    CraftEntry("assets/p/font/ttf.json", """{"providers":[{"type":"ttf","file":"p:x.ttf"}]}""".toByteArray()),
                ),
            )
        }
        fetch(packs, "F", fs.url, "f")
        val t = tableOf(packs, Packs.id(fs.url, "f"))
        println("    → plain ${t?.get("plain")} holes ${t?.get("holes")}")
        t?.get("plain").toString() == """["p:text"]""" && t?.get("holes").toString() == """["p:ttf"]"""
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
        println("    → ${(done ?: first).state} 그림 ${imagesOf(t)} 줄 ${rowsOf(t)} 모르는 글꼴 ${t?.get("holes")}")
        done?.state == "ready" && imagesOf(t) == emptyList<List<Int>>() && rowsOf(t).isEmpty() && t?.get("holes").toString() == """["*"]"""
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

    // ---- 3.5.0 마지막 검토: 받는 수·시간·그림 수·정리·DNS
    attempt("하루에 새로 받기 시작하는 팩 수: 넘으면 failed(글)·요청 없음·쉬는 횟수에 안 셈, 받아 둔 팩은 그대로, 다음 날 다시") {
        var snow = System.currentTimeMillis()
        val sp = store(fresh("starts"), dayStarts = 2) { snow }
        val ss = server().apply { body = tinyPack() }
        val first = listOf("s1", "s2").map { h -> fetch(sp, "S", ss.url, h).let { (f, d) -> (d ?: f).state } }
        val before = ss.requests.get()
        val notes = (1..3).map { fetch(sp, "S", ss.url, "s3").let { (f, d) -> (d ?: f).note } }
        val none = ss.requests.get() == before
        val cached = sp.request("S", ss.url, "s1") {}.state
        val other = fetch(sp, "T", ss.url, "s3").let { (f, d) -> (d ?: f).state }
        snow += 24L * 60 * 60 * 1000
        val next = fetch(sp, "S", ss.url, "s4").let { (f, d) -> (d ?: f).state }
        println("    → $first · 글 ${notes.map { it?.take(30) }} · 요청 그대로 $none · 받아 둔 것 $cached · 다른 회원 $other · 다음 날 $next")
        first == listOf("ready", "ready") && notes.all { it?.startsWith("오늘 이 회원이 새로 받을 수 있는 리소스팩 수(2개)") == true } && none &&
            cached == "ready" && other == "ready" && next == "ready"
    }
    attempt("회원마다 동시에 받는 팩 수: 넘으면 failed(글)·쉬는 횟수에 안 셈, 다른 회원은 받음") {
        val ap = store(fresh("active"), memberActive = 2) { System.currentTimeMillis() }
        val slow = server().apply { body = tinyPack(); delayMs = 300 }
        val q = LinkedBlockingQueue<Packs.State>()
        val running = listOf("a1", "a2").map { h -> ap.request("M", slow.url, h) { q.put(it) }.state }
        val refused = (1..3).map { ap.request("M", slow.url, "a3") { q.put(it) } }
        val other = ap.request("N", slow.url, "b1") { q.put(it) }.state
        val done = (1..3).mapNotNull { q.poll(15, TimeUnit.SECONDS)?.state }
        val again = fetch(ap, "M", slow.url, "a3").let { (f, d) -> (d ?: f).state }
        println("    → $running · 거절 ${refused.map { it.state + " " + it.note?.take(20) }} · 다른 회원 $other · 끝 $done · 다시 $again")
        running == listOf("loading", "loading") &&
            refused.all { it.state == "failed" && it.note == "이 회원의 리소스팩을 이미 여러 개 받고 있어 다음 접속 때 다시 받습니다" } &&
            other == "loading" && done == listOf("ready", "ready", "ready") && again == "ready"
    }
    attempt("느리게 흘려 보내는 서버: 정한 시간(시험은 1.5초)이 지나면 그만두고 다음 팩을 받음") {
        val dp = store(fresh("drip"), deadlineMs = 1500) { System.currentTimeMillis() }
        val ds = server().apply { body = tinyPack(); ranges = false; dripMs = 100 }
        val t0 = System.nanoTime()
        val st = fetch(dp, "D", ds.url, "d", ms = 12_000).let { (f, d) -> d ?: f }
        val took = (System.nanoTime() - t0) / 1_000_000
        val good = server().apply { body = tinyPack() }
        val next = fetch(dp, "D", good.url, "g").let { (f, d) -> (d ?: f).state }
        println("    → ${st.state} ${st.note} · ${took}ms · 보낸 바이트 ${ds.served.get()}/${tinyPack().size} · 다음 팩 $next")
        st.state == "failed" && st.note?.contains("너무 오래") == true && took < 6000 && next == "ready"
    }
    attempt("그림 파일 수 한도: 넘는 그림과 그 글자는 빼고 상태 글에 알림") {
        val ip = store(fresh("images"), maxImages = 2) { System.currentTimeMillis() }
        val isv = server().apply {
            body = craftZip(
                listOf(
                    CraftEntry(
                        "assets/minecraft/font/default.json",
                        fontJson(listOf(Provider("a.png", listOf(0xE001)), Provider("b.png", listOf(0xE002)), Provider("c.png", listOf(0xE003)))),
                    ),
                    CraftEntry("assets/minecraft/textures/font/a.png", realPng(8, 8)),
                    CraftEntry("assets/minecraft/textures/font/b.png", realPng(8, 8)),
                    CraftEntry("assets/minecraft/textures/font/c.png", realPng(8, 8)),
                ),
            )
        }
        val st = fetch(ip, "I", isv.url, "i").let { (f, d) -> d ?: f }
        val id = Packs.id(isv.url, "i")
        val files = File(ip.root, "$id/img").list()?.sorted()
        val cps = rowsOf(tableOf(ip, id)).map { it[0] }
        println("    → ${st.state} 글자 ${st.glyphs} · 그림 파일 $files · 글자 ${cps.map { "%X".format(it) }} · 알림 ${st.report}")
        st.state == "ready" && st.glyphs == 2 && files == listOf("0.png", "1.png") && cps == listOf(0xE001, 0xE002) && tableOf(ip, id)?.get("holes").toString() == """["*"]""" &&
            st.report?.contains("그림 파일이 너무 많아") == true
    }
    attempt("그림 파일이 아주 많은 팩도 다 읽음 (도스온라인 2027-01-02: 4,854장 — 한 장이라도 빠지면 그 팩의 서버 창을 모두 그리지 못한다)") {
        val n = 8_000
        val many = store(fresh("many")) { System.currentTimeMillis() }
        val png = realPng(8, 8)
        val msv = server().apply {
            body = craftZip(
                listOf(CraftEntry("assets/minecraft/font/default.json", fontJson((0 until n).map { Provider("g$it.png", listOf(0xE000 + it % 6000 + if (it < 6000) 0 else 0x10000)) }))) +
                    (0 until n).map { CraftEntry("assets/minecraft/textures/font/g$it.png", png) },
            )
        }
        val st = fetch(many, "M", msv.url, "m", ms = 30_000).let { (f, d) -> d ?: f }
        val id = Packs.id(msv.url, "m")
        val files = File(many.root, "$id/img").list()?.size
        println("    → ${st.state} ${st.note} 글자 ${st.glyphs} · 그림 파일 $files · 못 읽은 글꼴 ${tableOf(many, id)?.get("holes")}")
        st.state == "ready" && st.glyphs == n && files == n && tableOf(many, id)?.get("holes").toString() == "[]" && st.report?.contains("너무 많아") != true
    }
    attempt("http 는 확인한 주소로 바로 붙고 Host 는 원래 이름 (이름을 다시 묻지 않음)") {
        val hs = server().apply { body = tinyPack() }
        val port = URL(hs.url).port
        val asked = CopyOnWriteArrayList<String>()
        val hp = store(fresh("pin"), resolve = { host ->
            asked += host
            if (host == "pack.invalid") arrayOf(InetAddress.getByName("127.0.0.1")) else InetAddress.getAllByName(host)
        }) { System.currentTimeMillis() }
        val st = fetch(hp, "H", "http://pack.invalid:$port/pack.zip", "h").let { (f, d) -> d ?: f }
        println("    → ${st.state} ${st.note} · Host ${hs.hosts.distinct()} · 물은 이름 ${asked.distinct()}")
        st.state == "ready" && hs.hosts.isNotEmpty() && hs.hosts.all { it == "pack.invalid:$port" } && asked.contains("pack.invalid")
    }
    attempt("정리: 팩 수가 넘으면 안 쓰는 것을 오래된 것부터 지움") {
        val cnow = System.currentTimeMillis()
        val nr = fresh("count")
        val np = store(nr, maxPacks = 2) { cnow }
        val ids = listOf("n1", "n2", "n3").map { h -> fetch(np, "C", ps.url, h); Packs.id(ps.url, h) }
        ids.forEachIndexed { i, id -> File(nr, "$id/used").setLastModified(cnow - (3 - i) * 60_000L) }
        np.prune(setOf(ids[0]))
        val kept = ids.map { File(nr, it).isDirectory }
        println("    → $kept")
        kept == listOf(true, false, true)
    }
    attempt("정리: 파일 하나는 적어도 4KB 로 셈 (작은 파일이 많은 팩)") {
        val mnow = System.currentTimeMillis()
        val mr = fresh("min4k")
        val mp = store(mr) { mnow }
        val ids = listOf("m1", "m2", "m3").map { h -> fetch(mp, "K", ps.url, h); Packs.id(ps.url, h) }
        ids.forEachIndexed { i, id -> File(mr, "$id/used").setLastModified(mnow - (3 - i) * 60_000L) }
        val files = File(mr, ids[0]).walkTopDown().count { it.isFile }
        val bytes = ids.sumOf { id -> File(mr, id).walkTopDown().filter { it.isFile }.sumOf { it.length() } }
        val cap = 2L * files * 4096
        store(mr, diskCap = cap) { mnow }.prune(emptySet())
        val kept = ids.map { File(mr, it).isDirectory }
        println("    → 팩마다 파일 $files 개 · 실제 합계 ${bytes}B · 한도 ${cap}B → $kept")
        bytes < cap && kept == listOf(false, true, true)
    }
}

/** 세션·설정·REST·SSE (Task 3): 가짜 실행기로 접속한 잠수가 리소스팩 소식을 받으면 본 서버가 그림 글자를 받아 소식·스냅샷·REST 로 내준다 */
private fun sessionTests(
    c: Checks,
    attempt: (String, () -> Boolean) -> Unit,
    fresh: (String) -> File,
    server: () -> RangeServer,
    apps: MutableList<CloudApp>,
) {
    System.setProperty("jamsu.devLogin", "true")
    val dir = fresh("app").also { it.mkdirs() }
    val port = ServerSocket(0).use { it.localPort }
    val base = "http://127.0.0.1:$port"
    File(dir, "cloud.properties").writeText("port=$port\npremiumMode=open\nallowPrivateTargets=true\nlocalWorker=false\n")
    fun open(): Pair<CloudApp, FakeRunner> {
        val app = CloudApp(Config(File(dir, "cloud.properties")))
        val runner = FakeRunner("wp")
        app.scheduler.add(runner)
        app.start()
        apps += app
        return app to runner
    }
    var (app, runner) = open()
    val p = CloudClient(base).also { it.loginDev("PackP", "시험폰"); acceptTerms(it) }
    val o = CloudClient(base).also { it.loginDev("PackO", "시험폰"); acceptTerms(it) }
    val pid = p.me().getAsJsonObject("member").get("id").asString
    val events = CopyOnWriteArrayList<Pair<String, JsonObject>>()
    val stream = CloudStream(p, { null }, object : CloudStream.Listener {
        override fun onEvent(type: String, data: JsonObject, id: Long?) {
            events += type to data
        }
    })
    stream.start()
    waitFor(5000) { events.any { it.first == "hello" } }
    val http = HttpClient.newHttpClient()
    fun get(cl: CloudClient?, path: String, gzip: Boolean = false): HttpResponse<ByteArray> {
        val b = HttpRequest.newBuilder(URI.create("$base/api/$path"))
        cl?.token?.let { b.header("Authorization", "Bearer $it") }
        if (gzip) b.header("Accept-Encoding", "gzip")
        return http.send(b.GET().build(), HttpResponse.BodyHandlers.ofByteArray())
    }
    /** 따로 붙은 실시간 연결의 처음 hello (지금 상태 전체) */
    fun hello(): JsonObject? {
        val probe = CloudClient(base, p.token)
        val got = AtomicReference<JsonObject?>()
        val t = Thread {
            try {
                probe.stream(null, {}) { type, data, _ ->
                    if (type == "hello" && got.compareAndSet(null, data)) probe.closeStream()
                }
            } catch (_: Exception) {
            }
        }.apply { isDaemon = true; start() }
        t.join(5000)
        probe.closeStream()
        return got.get()
    }
    fun sessionOf(h: JsonObject?, sid: String): JsonObject? =
        h?.getAsJsonArray("sessions")?.map { it.asJsonObject }?.firstOrNull { it.getAsJsonObject("entry")?.get("id")?.asString == sid }
    fun packEvents(sid: String): List<JsonArray> =
        events.filter { it.first == "pack" && it.second.get("sid")?.asString == sid }.mapNotNull { it.second.getAsJsonArray("packs") }
    fun packIn(list: JsonArray?, id: String): JsonObject? = list?.map { it.asJsonObject }?.firstOrNull { it.get("id")?.asString == id }
    fun lineTexts(sid: String): List<String> = events.filter { it.first == "line" && it.second.get("sid")?.asString == sid }
        .map { e -> e.second.getAsJsonArray("spans").joinToString("") { it.asJsonObject.get("t").asString } }
    fun put(id: String, glyphs: Boolean? = null) = p.request("PUT", "servers/$id", Wire.entry(CloudEntry(id = id, name = "팩 시험 $id", address = "mc.example.org")).apply {
        glyphs?.let { addProperty("packGlyphs", it) }
    })

    val b1 = server().apply { body = tinyPack(); delayMs = 300 }
    val b2 = server().apply { body = packOf(listOf(0xE00B), realPng(8, 8)) }
    val id1 = Packs.id(b1.url, "h1")
    val id2 = Packs.id(b2.url, "h2")
    put("p1")
    p.start("p1")
    waitFor(3000) { runner.runs.isNotEmpty() }
    val run = runner.runs.last()
    run.online()
    run.events.onResourcePack(b1.url, "h1")

    attempt("pack 소식: loading → ready(글자 2)") {
        waitFor(8000) { packIn(packEvents("p1").lastOrNull(), id1)?.get("state")?.asString == "ready" }
        val all = packEvents("p1")
        val first = packIn(all.firstOrNull(), id1)
        val last = packIn(all.lastOrNull(), id1)
        println("    → 소식 ${all.size}개: ${all.map { l -> l.map { it.asJsonObject.get("state")?.asString } }} 마지막 $last")
        first?.get("state")?.asString == "loading" && last?.get("state")?.asString == "ready" && last.get("glyphs")?.asInt == 2 &&
            last.get("url")?.asString == b1.url && last.get("hash")?.asString == "h1" && (last.get("gen")?.asLong ?: 0) > 0
    }
    attempt("SYSTEM 줄: 리소스팩 그림 글자 2개를 불러왔습니다") {
        waitFor(3000) { lineTexts("p1").any { it == "리소스팩 그림 글자 2개를 불러왔습니다" } }
    }
    attempt("hello 의 세션에 packs·packGlyphs") {
        val s1 = sessionOf(hello(), "p1")
        println("    → packGlyphs ${s1?.get("packGlyphs")} packs ${s1?.get("packs")}")
        s1?.get("packGlyphs")?.asBoolean == true && packIn(s1.getAsJsonArray("packs"), id1)?.get("state")?.asString == "ready"
    }
    attempt("표·그림 받기 + 오래 캐시") {
        val gen = packIn(packEvents("p1").lastOrNull(), id1)?.get("gen")?.asLong
        val fonts = get(p, "pack/$id1/fonts?g=$gen")
        val cache = fonts.headers().firstValue("Cache-Control").orElse("")
        val images = try {
            JsonParser.parseString(fonts.body().toString(Charsets.UTF_8)).asJsonObject.getAsJsonArray("images").map { e -> e.asJsonArray.map { it.asInt } }
        } catch (e: Exception) {
            null
        }
        val zipped = get(p, "pack/$id1/fonts?g=$gen", gzip = true)
        val unzipped = try {
            java.util.zip.GZIPInputStream(zipped.body().inputStream()).readBytes()
        } catch (e: Exception) {
            null
        }
        val img = get(p, "pack/$id1/img/0?g=$gen")
        val sig = img.body().take(4).map { it.toInt() and 0xFF }
        println("    → 표 ${fonts.statusCode()} $images [$cache] · gzip ${zipped.headers().firstValue("Content-Encoding").orElse(null)} · 그림 ${img.statusCode()} ${img.headers().firstValue("Content-Type").orElse(null)} $sig")
        fonts.statusCode() == 200 && images == listOf(listOf(16, 8)) && cache.contains("immutable") && cache.contains("private") &&
            fonts.headers().firstValue("Content-Type").orElse("").startsWith("application/json") &&
            zipped.headers().firstValue("Content-Encoding").orElse(null) == "gzip" && unzipped?.contentEquals(fonts.body()) == true &&
            img.statusCode() == 200 && img.headers().firstValue("Content-Type").orElse(null) == "image/png" && sig == listOf(0x89, 0x50, 0x4E, 0x47) &&
            img.headers().firstValue("Cache-Control").orElse("").contains("immutable")
    }
    attempt("표 gzip 은 저장할 때 만든 fonts.json.gz 를 그대로 보냄") {
        val gen = packIn(packEvents("p1").lastOrNull(), id1)?.get("gen")?.asLong
        val dir = File(app.packs.root, id1)
        val plain = File(dir, "fonts.json").readBytes()
        val gz = File(dir, "fonts.json.gz")
        val stored = try {
            java.util.zip.GZIPInputStream(gz.inputStream()).use { it.readBytes() }
        } catch (e: Exception) {
            null
        }
        val marker = "{\"images\":[],\"fonts\":{},\"spaces\":{},\"marker\":1}".toByteArray()
        java.util.zip.GZIPOutputStream(gz.outputStream()).use { it.write(marker) }
        val r = get(p, "pack/$id1/fonts?g=$gen", gzip = true)
        val body = try {
            java.util.zip.GZIPInputStream(r.body().inputStream()).readBytes()
        } catch (e: Exception) {
            null
        }
        java.util.zip.GZIPOutputStream(gz.outputStream()).use { it.write(plain) }
        println("    → 저장한 gz 가 표와 같음 ${stored?.contentEquals(plain)} · 보낸 것 ${body?.toString(Charsets.UTF_8)?.take(60)}")
        stored?.contentEquals(plain) == true && body?.contentEquals(marker) == true
    }
    attempt("그 팩이 없는 회원·없는 그림·이상한 id 는 404") {
        val other = get(o, "pack/$id1/fonts")
        val noImg = get(p, "pack/$id1/img/5")
        val badId = get(p, "pack/xyz/fonts")
        val noLogin = get(null, "pack/$id1/fonts")
        fun err(r: HttpResponse<ByteArray>) = try {
            JsonParser.parseString(r.body().toString(Charsets.UTF_8)).asJsonObject.get("error")?.asString
        } catch (e: Exception) {
            null
        }
        println("    → 다른 회원 ${other.statusCode()} ${err(other)} · 없는 그림 ${noImg.statusCode()} · 이상한 id ${badId.statusCode()} · 로그인 없음 ${noLogin.statusCode()}")
        other.statusCode() == 404 && err(other) == "not_found" && noImg.statusCode() == 404 && badId.statusCode() == 404 && noLogin.statusCode() == 401
    }
    attempt("한 회원이 그림 글자 파일을 동시에 너무 많이 받으면 429 busy, 끝나면 다시 받음") {
        val big = server().apply { body = packOf(listOf(0xE00C), noisyPng(1400, 1200, 5)) }
        val idBig = Packs.id(big.url, "big")
        run.events.onResourcePack(big.url, "big")
        val ready = waitFor(60_000) { packIn(packEvents("p1").lastOrNull(), idBig)?.get("state")?.asString == "ready" }
        val gen = packIn(packEvents("p1").lastOrNull(), idBig)?.get("gen")?.asLong
        val size = File(app.packs.root, "$idBig/img/0.png").length()
        val held = (1..8).map { stall(port, "/api/pack/$idBig/img/0?g=$gen", p.token!!) }
        Thread.sleep(700)
        val ninth = get(p, "pack/$idBig/img/0?g=$gen")
        held.forEach { try { it.close() } catch (_: Exception) {} }
        val after = waitFor(10_000) { get(p, "pack/$idBig/img/0?g=$gen").statusCode() == 200 }
        println("    → ready $ready 그림 ${size}B · 아홉째 ${ninth.statusCode()} ${errOf(ninth)} · 닫은 뒤 $after")
        ready && size > 4_000_000 && ninth.statusCode() == 429 && errOf(ninth) == "busy" && after
    }
    attempt("설정 끄기 → 소식 off, 표 404, 다시 받지 않음") {
        val before = packEvents("p1").size
        put("p1", glyphs = false)
        val offSeen = waitFor(3000) { packEvents("p1").drop(before).any { l -> packIn(l, id1)?.get("state")?.asString == "off" } }
        val fonts = get(p, "pack/$id1/fonts")
        run.events.onResourcePack(b2.url, "h2")
        Thread.sleep(700)
        val s1 = sessionOf(hello(), "p1")
        println("    → off 소식 $offSeen · 표 ${fonts.statusCode()} · B2 요청 ${b2.requests.get()} · hello packGlyphs ${s1?.get("packGlyphs")} ${s1?.get("packs")}")
        offSeen && fonts.statusCode() == 404 && b2.requests.get() == 0 && s1?.get("packGlyphs")?.asBoolean == false &&
            packIn(s1.getAsJsonArray("packs"), id2)?.get("state")?.asString == "off"
    }
    attempt("설정 켜기 → 이미 받은 소식의 팩을 받음") {
        put("p1", glyphs = true)
        val ready = waitFor(8000) { packIn(packEvents("p1").lastOrNull(), id2)?.get("state")?.asString == "ready" }
        val s1 = sessionOf(hello(), "p1")
        println("    → B2 요청 ${b2.requests.get()} · ready $ready · hello packGlyphs ${s1?.get("packGlyphs")}")
        b2.requests.get() > 0 && ready && s1?.get("packGlyphs")?.asBoolean == true && get(p, "pack/$id1/fonts").statusCode() == 200
    }
    attempt("서버를 지우면 packOff 도 지움") {
        put("p1", glyphs = false)
        val file = File(app.config.dataDir, "servers/$pid.json")
        fun offOnDisk() = try {
            JsonParser.parseString(file.readText()).asJsonObject.getAsJsonArray("packOff")?.map { it.asString }
        } catch (e: Exception) {
            null
        }
        val before = offOnDisk()
        p.deleteEntry("p1")
        val after = offOnDisk()
        println("    → 지우기 전 $before · 지운 뒤 $after")
        before == listOf("p1") && after == emptyList<String>()
    }
    attempt("다시 켜도 그림 글자 끈 서버는 끈 채") {
        put("p2", glyphs = false)
        put("p3")
        stream.stop()
        app.stop()
        apps.remove(app)
        val reopened = open()
        app = reopened.first
        runner = reopened.second
        val h = hello()
        println("    → p2 ${sessionOf(h, "p2")?.get("packGlyphs")} · p3 ${sessionOf(h, "p3")?.get("packGlyphs")}")
        sessionOf(h, "p2")?.get("packGlyphs")?.asBoolean == false && sessionOf(h, "p3")?.get("packGlyphs")?.asBoolean == true
    }

    // ---- 한 접속에서 받는 팩 (3.5.0 마지막 검토 #1)
    val events2 = CopyOnWriteArrayList<Pair<String, JsonObject>>()
    val stream2 = CloudStream(p, { null }, object : CloudStream.Listener {
        override fun onEvent(type: String, data: JsonObject, id: Long?) {
            events2 += type to data
        }
    })
    stream2.start()
    waitFor(5000) { events2.any { it.first == "hello" } }
    p.start("p3")
    waitFor(3000) { runner.runs.isNotEmpty() }
    val run3 = runner.runs.last()
    run3.online()
    attempt("같은 팩을 받는 동안 다시 보내도 한 번만 받고 한 줄만 알림") {
        val slow = server().apply { body = tinyPack(); delayMs = 300 }
        repeat(6) {
            run3.events.onResourcePack(slow.url, "x")
            Thread.sleep(50)
        }
        val done = waitFor(15_000) { app.packs.state(slow.url, "x")?.state == "ready" }
        Thread.sleep(500)
        val lines = events2.count { e ->
            e.first == "line" && e.second.get("sid")?.asString == "p3" &&
                e.second.getAsJsonArray("spans").joinToString("") { it.asJsonObject.get("t").asString } == "리소스팩 그림 글자 2개를 불러왔습니다"
        }
        println("    → ready $done · 확인 요청 ${slow.probes.get()} · 알린 줄 $lines")
        done && slow.probes.get() == 1 && lines == 1
    }
    attempt("같은 주소에 hash 만 바꿔 보내도 한 접속에서 받는 팩은 16개까지") {
        val many = server().apply { body = tinyPack() }
        val got = (1..15).map { i ->
            run3.events.onResourcePack(many.url, "r$i")
            waitFor(8000) { app.packs.state(many.url, "r$i")?.state == "ready" }
        }
        run3.events.onResourcePack(many.url, "r16")
        Thread.sleep(700)
        val shown = sessionOf(hello(), "p3")?.getAsJsonArray("packs")?.map { it.asJsonObject }
            ?.firstOrNull { it.get("url")?.asString == many.url }?.get("hash")?.asString
        println("    → 받음 ${got.count { it }}/15 · 확인 요청 ${many.probes.get()} · r16 ${app.packs.state(many.url, "r16")?.state} · 보이는 hash $shown")
        got.all { it } && many.probes.get() == 15 && app.packs.state(many.url, "r16") == null && shown == "r15"
    }
    stream2.stop()
}
