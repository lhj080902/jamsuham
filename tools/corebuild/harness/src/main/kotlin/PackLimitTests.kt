import com.sun.net.httpserver.HttpServer
import kr.jamsuham.core.CoreLog
import kr.jamsuham.core.pack.PackFonts
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.Deflater

/**
 * 리소스팩 읽기의 한도(`harness packlimits`): 악의적인 서버가 준 팩이 데이터·메모리를 끝없이 쓰게 하지 못하는지.
 * 시험 안에서 zip 을 손으로 만들고(목록의 위치·크기를 마음대로 적을 수 있게), Range 를 지원하는 작은 HTTP 서버로 내준다.
 * 서버가 실제로 보낸 바이트 수를 세어 "받는 양의 상한"이 지켜지는지 본다.
 * 한도를 넘어도 팩 전체를 버리지 않고 읽던 것까지는 쓰는지도 같이 본다 (보통 팩의 글자가 빠지면 안 된다).
 */
fun packLimitsTest(): Boolean {
    val checks = ArrayList<Pair<String, Boolean>>()
    val server = RangeServer()
    val quiet = CoreLog { _, _, _ -> }
    fun load(zip: ByteArray): PackFonts.FontSet {
        server.body = zip
        server.served.set(0)
        val cache = File("" + TMP + "/packlimits-" + System.nanoTime())
        try {
            return PackFonts.load(server.url, null, cache, 0, quiet)
        } finally {
            cache.deleteRecursively()
        }
    }
    fun attempt(name: String, body: () -> Boolean) {
        checks += name to try {
            body()
        } catch (t: Throwable) {
            println("    $name: ${t.javaClass.simpleName} ${t.message}")
            false
        }
    }
    val mb = 1024L * 1024

    try {
        // 1. 시험 도구가 맞는지: 보통 팩
        attempt("보통 팩은 그대로 읽힌다 (글자 2개)") {
            val set = load(craftZip(listOf(
                CraftEntry("assets/minecraft/font/default.json", fontJson(listOf(Provider("a.png", listOf(0xE000, 0xE001))))),
                CraftEntry("assets/minecraft/textures/font/a.png", realPng(16, 8)),
            )))
            set.glyphCount == 2 && set.glyph(null, 0xE000) != null && set.glyph(null, 0xE001) != null
        }

        // 도스온라인의 팩은 31.5MB 를 받는다 (2027-01-02, 한 달 전 29MB). 덜 받으면 그림이 빠지고, 빠진 글꼴의 서버 창은 버튼 목록이 된다
        attempt("그림이 44MB 인 팩도 다 읽는다") {
            val six = (0 until 6).map { Provider("pic$it.png", listOf(0xE000 + it)) }
            val set = load(craftZip(listOf(CraftEntry("assets/minecraft/font/default.json", fontJson(six))) +
                (0 until 6).map { CraftEntry("assets/minecraft/textures/font/pic$it.png", ByteArray((7.4 * mb).toInt())) }))
            println("    받은 양 ${server.served.get() / mb}MB, 글자 ${set.glyphCount}개, 덜 읽은 글꼴 ${set.holes}")
            set.glyphCount == 6 && set.holes.isEmpty()
        }

        // 2·3. 목록에 "파일 밖 위치"를 적어 받은 양 계산을 음수로 만들기 → 64MB 상한이 풀리면 안 된다
        var afterBypass: PackFonts.FontSet? = null
        attempt("파일 밖 위치를 적어도 받는 양의 상한(64MB)이 지켜진다") {
            val real = (0 until 11).map { Provider("real$it.png", listOf(0xE000 + it)) }
            val ghost = (0 until 30).map { Provider("ghost$it.png", listOf(0xE100 + it)) }
            val entries = ArrayList<CraftEntry>()
            entries += CraftEntry("assets/minecraft/font/default.json", fontJson(real + ghost))
            for (i in 0 until 11) entries += CraftEntry("assets/minecraft/textures/font/real$i.png", ByteArray(7 * mb.toInt()))
            for (i in 0 until 30) entries += CraftEntry("assets/minecraft/textures/font/ghost$i.png", phantomOffset = 0xF0000000L, phantomSize = 1000)
            afterBypass = load(craftZip(entries))
            println("    서버가 보낸 양 ${server.served.get() / mb}MB, 글자 ${afterBypass?.glyphCount}개")
            server.served.get() < 68 * mb
        }
        attempt("그때도 상한 안에서 받은 글자는 살아 있다") { (afterBypass?.glyphCount ?: 0) in 1..6 }

        // 4. 압축하면 작지만 풀면 큰 그림을 여러 장 → 그림 합계 상한
        attempt("그림 합계가 48MB 를 넘지 않는다") {
            val n = 10
            val entries = ArrayList<CraftEntry>()
            entries += CraftEntry("assets/minecraft/font/default.json", fontJson((0 until n).map { Provider("bomb$it.png", listOf(0xE000 + it)) }))
            val zeros = ByteArray((7.9 * mb).toInt())
            for (i in 0 until n) entries += CraftEntry("assets/minecraft/textures/font/bomb$i.png", zeros, deflate = true)
            val set = load(craftZip(entries))
            val total = set.images.values.sumOf { it.size.toLong() }
            println("    그림 합계 ${total / mb}MB, 글자 ${set.glyphCount}개")
            total <= 48 * mb && set.glyphCount in 1 until n && set.report?.contains("그림이 너무 많아") == true
        }

        // 5. 가로세로가 터무니없는 그림 (풀면 수백 MB)
        attempt("너무 큰 그림은 버리고, 4096x4096 은 받는다") {
            val set = load(craftZip(listOf(
                CraftEntry("assets/minecraft/font/default.json", fontJson(listOf(
                    Provider("a.png", listOf(0xE000)), Provider("huge.png", listOf(0xE001)), Provider("ok.png", listOf(0xE002)),
                    Provider("zero.png", listOf(0xE003)), Provider("strip.png", listOf(0xE004)),
                ))),
                CraftEntry("assets/minecraft/textures/font/a.png", realPng(8, 8)),
                CraftEntry("assets/minecraft/textures/font/huge.png", fakePng(20000, 20000)),
                CraftEntry("assets/minecraft/textures/font/ok.png", fakePng(4096, 4096)),
                CraftEntry("assets/minecraft/textures/font/zero.png", fakePng(0, 100)),
                CraftEntry("assets/minecraft/textures/font/strip.png", fakePng(20000, 10)),
            )))
            set.glyph(null, 0xE000) != null && set.glyph(null, 0xE002) != null &&
                set.glyph(null, 0xE001) == null && set.glyph(null, 0xE003) == null && set.glyph(null, 0xE004) == null &&
                set.report?.contains("너무 큼") == true
        }

        // 6. 그림 글자 수
        var keptInOrder = false
        attempt("그림 글자는 팩 전체에서 250,000개까지") {
            val entries = ArrayList<CraftEntry>()
            for (f in 0 until 4) {
                val cps = (0 until 150_000).map { 0x10000 + f * 0x30000 + it }
                entries += CraftEntry("assets/minecraft/font/big$f.json", fontJson(listOf(Provider("a.png", cps, perRow = 500))))
            }
            entries += CraftEntry("assets/minecraft/textures/font/a.png", realPng(8, 8))
            val set = load(craftZip(entries))
            println("    글자 ${set.glyphCount}개: " + set.fonts.entries.sortedBy { it.key }.joinToString { it.key + "=" + it.value.size })
            keptInOrder = set.fonts["minecraft:big0"]?.size == 150_000 && set.fonts.keys.all { it <= "minecraft:big1" }
            set.glyphCount in 1..250_000 && set.report?.contains("그림 글자가 너무 많아") == true
        }
        // 기본 글꼴 밖의 글꼴은 이름 순서로: 어느 글꼴이 잘릴지 팩을 만든 사람이 알 수 있게 (예전에는 내부 표의 순서라 종잡을 수 없었다)
        checks += "글자 수 한도에 걸리면 이름이 앞선 글꼴부터 남긴다" to keptInOrder

        // 7. 서로 참조하는 글꼴로 일을 끝없이 시키기 (12갈래 x 8겹 = 4억 번)
        attempt("참조가 폭주해도 5초 안에 끝난다") {
            val entries = ArrayList<CraftEntry>()
            for (i in 0 until 8) {
                val refs = (0 until 12).joinToString(",") { """{"type":"reference","id":"minecraft:f${i + 1}"}""" }
                entries += CraftEntry("assets/minecraft/font/f$i.json", """{"providers":[$refs]}""".toByteArray())
            }
            entries += CraftEntry("assets/minecraft/font/f8.json", fontJson(listOf(Provider("a.png", listOf(0xE000)))))
            entries += CraftEntry("assets/minecraft/textures/font/a.png", realPng(8, 8))
            val zip = craftZip(entries)
            var done: PackFonts.FontSet? = null
            val worker = Thread { done = load(zip) }.apply { isDaemon = true; start() }
            worker.join(5000)
            val finished = !worker.isAlive
            if (!finished) println("    5초가 지나도 끝나지 않음")
            finished && done?.glyph("minecraft:f8", 0xE000) != null
        }

        // 8. 목록 항목 수
        attempt("zip 목록은 200,000개까지만 읽는다") {
            val entries = ArrayList<CraftEntry>()
            entries += CraftEntry("assets/minecraft/font/default.json", fontJson(listOf(Provider("a.png", listOf(0xE000, 0xE001)))))
            entries += CraftEntry("assets/minecraft/textures/font/a.png", realPng(16, 8))
            for (i in 0 until 250_000) entries += CraftEntry("f/%06d".format(i))
            val set = load(craftZip(entries))
            val files = Regex("파일 ([0-9]+)개").find(set.report ?: "")?.groupValues?.get(1)?.toInt()
            println("    읽은 파일 수 $files, 글자 ${set.glyphCount}개")
            files != null && files <= 200_000 && set.glyphCount == 2 && set.report?.contains("목록이 너무 길어") == true
        }

        // 9. 압축하면 작지만 풀면 큰 글꼴 설정을 수없이 → 푸는 일을 끝없이 시키기
        attempt("글꼴 설정은 푼 크기 합계 8MB 까지만 읽는다") {
            val entries = ArrayList<CraftEntry>()
            val pad = " ".repeat((1.9 * mb).toInt())
            for (i in 0 until 40) {
                val json = String(fontJson(listOf(Provider("a.png", listOf(0xE000 + i))))).dropLast(1) + pad + "}"
                entries += CraftEntry("assets/minecraft/font/pad%02d.json".format(i), json.toByteArray(), deflate = true)
            }
            entries += CraftEntry("assets/minecraft/textures/font/a.png", realPng(8, 8))
            val set = load(craftZip(entries))
            val configs = Regex("글꼴 설정 ([0-9]+)개").find(set.report ?: "")?.groupValues?.get(1)?.toInt()
            println("    읽은 글꼴 설정 $configs 개")
            configs != null && configs in 1..5 && set.report?.contains("글꼴 설정이 너무 많아") == true
        }

        // 10. 참조 한 번이 큰 글꼴 하나를 통째로 다시 훑게 하기 (참조 횟수만 세면 20,000번 x 200,000자 = 40억 번)
        attempt("큰 글꼴을 수없이 참조해도 5초 안에 끝난다") {
            val entries = ArrayList<CraftEntry>()
            val cps = (0 until 200_000).map { 0x10000 + it }
            entries += CraftEntry("assets/minecraft/font/big.json", fontJson(listOf(Provider("a.png", cps, perRow = 200_000))), deflate = true)
            val refs = (0 until 20_000).joinToString(",") { """{"type":"reference","id":"minecraft:big"}""" }
            entries += CraftEntry("assets/minecraft/font/fan.json", """{"providers":[$refs]}""".toByteArray(), deflate = true)
            entries += CraftEntry("assets/minecraft/textures/font/a.png", realPng(8, 8))
            val zip = craftZip(entries)
            var done: PackFonts.FontSet? = null
            val worker = Thread { done = load(zip) }.apply { isDaemon = true; start() }
            worker.join(5000)
            val finished = !worker.isAlive
            if (!finished) println("    5초가 지나도 끝나지 않음")
            finished && done?.report?.contains("글꼴이 너무 복잡해") == true
        }

        // 11. 글자 수는 적지만 항목이 촘촘한 글꼴 설정 (압축하면 수십 KB, 풀어서 읽으면 메모리 수백 MB)
        attempt("촘촘한 글꼴 설정은 항목 400,000개까지만 읽는다") {
            val entries = ArrayList<CraftEntry>()
            val zeros = (0 until 100_000).joinToString(",") { "0" }
            for (i in 0 until 10) {
                val json = """{"providers":[{"type":"bitmap","file":"minecraft:font/a.png","ascent":7,"height":8,"chars":["${String(Character.toChars(0xE000 + i))}"],"x":[$zeros]}]}"""
                entries += CraftEntry("assets/minecraft/font/dense%02d.json".format(i), json.toByteArray(), deflate = true)
            }
            entries += CraftEntry("assets/minecraft/textures/font/a.png", realPng(8, 8))
            val set = load(craftZip(entries))
            val configs = Regex("글꼴 설정 ([0-9]+)개").find(set.report ?: "")?.groupValues?.get(1)?.toInt()
            println("    읽은 글꼴 설정 $configs 개")
            configs != null && configs in 1..4 && set.report?.contains("글꼴 설정이 너무 복잡해") == true
        }

        // 12. 팩 하나하나는 한도 안이어도, 서버가 팩을 여러 개 보내면 메모리에 올려 두는 양이 그만큼 는다
        attempt("메모리에 올려 두는 팩의 합계에도 한도가 있다") {
            fun set(imageBytes: Int, glyphs: Int): PackFonts.FontSet {
                val font = HashMap<Int, PackFonts.Glyph>()
                for (i in 0 until glyphs) font[0xE000 + i] = PackFonts.Glyph("a.png", i, 0, glyphs, 1, 8, 7)
                return PackFonts.FontSet(mapOf(PackFonts.DEFAULT_FONT to font), mapOf("a.png" to ByteArray(imageBytes)))
            }
            val budget = kr.jamsuham.core.pack.PackBudget(10_000)
            val a = budget.admit("a", set(4_000, 1))
            val b = budget.admit("b", set(4_000, 1))
            val c = budget.admit("c", set(4_000, 1))
            // 이미 올려 둔 주소는 다시 와도 두 번 세지 않는다
            val again = budget.admit("a", set(4_000, 1))
            // 그림이 없어도 글자 수가 많으면 무겁다
            val manyGlyphs = kr.jamsuham.core.pack.PackBudget(10_000).admit("g", set(0, 500))
            budget.clear()
            val afterClear = budget.admit("c", set(4_000, 1))
            println("    a=$a b=$b c=$c again=$again manyGlyphs=$manyGlyphs afterClear=$afterClear")
            a && b && !c && again && !manyGlyphs && afterClear
        }

        // 13. Range 를 지원하지 않는 서버의 팩은 통째로 받아 자바 zip 으로 읽는다 — 그 길에서도 목록을 잘랐으면 알려야 한다
        attempt("통째로 받은 zip 도 목록이 길면 알린다") {
            val bos = ByteArrayOutputStream()
            java.util.zip.ZipOutputStream(bos).use { z ->
                z.putNextEntry(java.util.zip.ZipEntry("assets/minecraft/font/default.json"))
                z.write(fontJson(listOf(Provider("a.png", listOf(0xE000, 0xE001)))))
                z.closeEntry()
                z.putNextEntry(java.util.zip.ZipEntry("assets/minecraft/textures/font/a.png"))
                z.write(realPng(16, 8))
                z.closeEntry()
                for (i in 0 until 200_010) {
                    z.putNextEntry(java.util.zip.ZipEntry("f/%06d".format(i)))
                    z.closeEntry()
                }
            }
            server.body = bos.toByteArray()
            server.ranges = false
            val cache = File("" + TMP + "/packlimits-" + System.nanoTime())
            try {
                val set = PackFonts.load(server.url, null, cache, 100 * mb, quiet)
                println("    통째로 받은 팩: 글자 ${set.glyphCount}개")
                set.glyphCount == 2 && set.report?.contains("목록이 너무 길어") == true
            } finally {
                server.ranges = true
                cache.deleteRecursively()
            }
        }

        // 14. 앱은 풀어 둔 그림을 보관해 두고 다시 쓴다. 서로 다른 서버의 팩에 같은 경로의 그림이 있으면 남의 그림이 나오면 안 된다
        attempt("서로 다른 팩의 같은 경로 그림은 보관 열쇠가 다르다") {
            val a = PackFonts.FontSet(emptyMap(), mapOf("assets/x.png" to ByteArray(1)))
            val b = PackFonts.FontSet(emptyMap(), mapOf("assets/x.png" to ByteArray(1)))
            a.imageKey("assets/x.png") != b.imageKey("assets/x.png") &&
                a.imageKey("assets/x.png") == a.imageKey("assets/x.png") &&
                a.imageKey("assets/x.png") != a.imageKey("assets/y.png")
        }

        // 15. 팩이 둘 이상인 서버는 팩이 올 때마다 겹친 표를 새로 만든다. 그때마다 열쇠가 바뀌면 풀어 둔 그림을 못 쓰고 다시 풀게 된다
        attempt("겹친 팩의 보관 열쇠는 원래 팩의 것을 그대로 쓴다") {
            val a = PackFonts.FontSet(emptyMap(), mapOf("assets/x.png" to ByteArray(1)))
            val b = PackFonts.FontSet(emptyMap(), mapOf("assets/x.png" to ByteArray(1)))
            val first = PackFonts.FontSet.merge(listOf(a, b))
            val again = PackFonts.FontSet.merge(listOf(a, b))
            first.images.containsKey("0/assets/x.png") &&
                first.imageKey("0/assets/x.png") == a.imageKey("assets/x.png") &&
                first.imageKey("1/assets/x.png") == b.imageKey("assets/x.png") &&
                again.imageKey("0/assets/x.png") == first.imageKey("0/assets/x.png")
        }
    } finally {
        server.stop()
    }

    for ((name, pass) in checks) if (!pass) println("  실패  $name")
    val passed = checks.count { it.second }
    println("RESULT packlimits $passed/${checks.size}")
    return passed == checks.size
}

// ------------------------------------------------------------ 시험용 도구

/** Range 요청에 답하고 보낸 바이트 수를 세는 서버 (packweb 도 쓴다) */
internal class RangeServer {
    val served = AtomicLong()
    /** 받은 요청 수 */
    val requests = AtomicInteger()
    /** 부분 다운로드 확인(`Range: bytes=0-0`) 요청 수 */
    val probes = AtomicInteger()
    @Volatile var body = ByteArray(0)
    /** false 면 Range 를 못 본 척하고 전체를 보낸다 (Range 를 지원하지 않는 서버) */
    @Volatile var ranges = true
    /** 있으면 302 + Location 으로만 답한다 */
    @Volatile var redirect: String? = null
    /** 있으면 그 상태로만 답한다 (본문 없음) */
    @Volatile var status: Int? = null
    /** 답하기 전에 기다릴 시간(ms) */
    @Volatile var delayMs = 0L
    /** 0 보다 크면 Range 없이 받는 본문을 한 바이트씩 이만큼(ms) 쉬며 보낸다 (느리게 흘려 보내는 서버) */
    @Volatile var dripMs = 0L
    /** 받은 요청의 Host 머리 */
    val hosts = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val pool = Executors.newFixedThreadPool(8)
    private val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    val url: String get() = "http://127.0.0.1:${http.address.port}/pack.zip"

    init {
        http.createContext("/") { ex ->
            try {
                requests.incrementAndGet()
                ex.requestHeaders.getFirst("Host")?.let { hosts += it }
                if (ex.requestHeaders.getFirst("Range") == "bytes=0-0") probes.incrementAndGet()
                delayMs.let { if (it > 0) Thread.sleep(it) }
                val moved = redirect
                val fixed = status
                if (moved != null) {
                    ex.responseHeaders.add("Location", moved)
                    ex.sendResponseHeaders(302, -1)
                    return@createContext
                }
                if (fixed != null) {
                    ex.sendResponseHeaders(fixed, -1)
                    return@createContext
                }
                val data = body
                val range = if (ranges) ex.requestHeaders.getFirst("Range") else null
                val m = range?.let { Regex("bytes=([0-9]+)-([0-9]+)").matchEntire(it) }
                if (range == null) {
                    ex.sendResponseHeaders(200, data.size.toLong())
                    val drip = dripMs
                    if (drip > 0) {
                        for (b in data) {
                            ex.responseBody.write(b.toInt())
                            ex.responseBody.flush()
                            served.incrementAndGet()
                            Thread.sleep(drip)
                        }
                    } else {
                        ex.responseBody.write(data)
                        served.addAndGet(data.size.toLong())
                    }
                } else if (m == null) {
                    ex.sendResponseHeaders(416, -1)
                } else {
                    val from = m.groupValues[1].toLong()
                    val to = minOf(m.groupValues[2].toLong(), data.size - 1L)
                    if (from > to) {
                        ex.responseHeaders.add("Content-Range", "bytes */${data.size}")
                        ex.sendResponseHeaders(416, -1)
                    } else {
                        ex.responseHeaders.add("Content-Range", "bytes $from-$to/${data.size}")
                        ex.sendResponseHeaders(206, to - from + 1)
                        ex.responseBody.write(data, from.toInt(), (to - from + 1).toInt())
                        served.addAndGet(to - from + 1)
                    }
                }
            } catch (_: Throwable) {
            } finally {
                ex.close()
            }
        }
        http.executor = pool
        http.start()
    }

    fun stop() {
        http.stop(0)
        pool.shutdownNow()
    }
}

/**
 * zip 에 넣을 항목. [phantomOffset] 이 있으면 목록에만 그 위치로 적고 실제 내용은 넣지 않는다.
 * [localName] 이 있으면 파일 앞 머리에는 그 이름을 적는다 (보호된 팩: 목록 "pack.mcmeta/", 머리 "PACK.MCMETA")
 */
internal class CraftEntry(
    val name: String,
    val data: ByteArray = ByteArray(0),
    val deflate: Boolean = false,
    val phantomOffset: Long? = null,
    val phantomSize: Int = 0,
    val localName: String? = null,
)

/** zip 을 손으로 만든다 (검사값은 0 — 앱의 부분 다운로드 읽기는 검사값을 보지 않는다) */
internal fun craftZip(entries: List<CraftEntry>): ByteArray {
    val out = ByteArrayOutputStream()
    fun u16(v: Int) { out.write(v and 0xFF); out.write((v ushr 8) and 0xFF) }
    fun u32(v: Long) { u16((v and 0xFFFF).toInt()); u16(((v ushr 16) and 0xFFFF).toInt()) }
    class Rec(val name: ByteArray, val offset: Long, val comp: Int, val size: Int, val method: Int)
    val recs = ArrayList<Rec>(entries.size)
    for (e in entries) {
        val name = e.name.toByteArray()
        if (e.phantomOffset != null) {
            recs += Rec(name, e.phantomOffset, e.phantomSize, e.phantomSize, 0)
            continue
        }
        val body = if (e.deflate) deflateRaw(e.data) else e.data
        val method = if (e.deflate) 8 else 0
        val offset = out.size().toLong()
        val local = e.localName?.toByteArray() ?: name
        u32(0x04034b50); u16(20); u16(0); u16(method); u16(0); u16(0)
        u32(0); u32(body.size.toLong()); u32(e.data.size.toLong()); u16(local.size); u16(0)
        out.write(local)
        out.write(body)
        recs += Rec(name, offset, body.size, e.data.size, method)
    }
    val cdStart = out.size().toLong()
    for (r in recs) {
        u32(0x02014b50); u16(20); u16(20); u16(0); u16(r.method); u16(0); u16(0)
        u32(0); u32(r.comp.toLong()); u32(r.size.toLong()); u16(r.name.size); u16(0); u16(0); u16(0); u16(0); u32(0); u32(r.offset)
        out.write(r.name)
    }
    val cdSize = out.size() - cdStart
    val count = minOf(recs.size, 65535)
    u32(0x06054b50); u16(0); u16(0); u16(count); u16(count); u32(cdSize); u32(cdStart); u16(0)
    return out.toByteArray()
}

internal fun deflateRaw(data: ByteArray): ByteArray {
    val d = Deflater(Deflater.BEST_SPEED, true)
    d.setInput(data)
    d.finish()
    val out = ByteArrayOutputStream()
    val buf = ByteArray(64 * 1024)
    while (!d.finished()) out.write(buf, 0, d.deflate(buf))
    d.end()
    return out.toByteArray()
}

/** 그림 글자 공급자 하나: [file] 그림에 [codePoints] 글자들 (한 줄에 [perRow] 개) */
internal class Provider(val file: String, val codePoints: List<Int>, val perRow: Int = 1000)

internal fun fontJson(providers: List<Provider>): ByteArray {
    val sb = StringBuilder("{\"providers\":[")
    providers.forEachIndexed { i, p ->
        if (i > 0) sb.append(',')
        sb.append("{\"type\":\"bitmap\",\"file\":\"minecraft:font/").append(p.file).append("\",\"ascent\":7,\"height\":8,\"chars\":[")
        p.codePoints.chunked(p.perRow).forEachIndexed { r, row ->
            if (r > 0) sb.append(',')
            sb.append('"')
            for (cp in row) sb.appendCodePoint(cp)
            sb.append('"')
        }
        sb.append("]}")
    }
    sb.append("]}")
    return sb.toString().toByteArray()
}

/** 실제로 풀리는 작은 PNG */
internal fun realPng(w: Int, h: Int): ByteArray {
    val img = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB)
    for (x in 0 until w) for (y in 0 until h) img.setRGB(x, y, 0xFFFFFFFF.toInt())
    return ByteArrayOutputStream().also { javax.imageio.ImageIO.write(img, "png", it) }.toByteArray()
}

/** 머리(IHDR)에 가로세로만 적힌 PNG — 앱은 풀기 전에 이 숫자를 본다 */
internal fun fakePng(w: Int, h: Int): ByteArray {
    val out = ByteArrayOutputStream()
    fun be32(v: Int) { out.write(v ushr 24); out.write(v ushr 16); out.write(v ushr 8); out.write(v) }
    out.write(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0x0D, 0x0A, 0x1A, 0x0A))
    be32(13); out.write("IHDR".toByteArray()); be32(w); be32(h); out.write(byteArrayOf(8, 6, 0, 0, 0)); be32(0)
    be32(0); out.write("IEND".toByteArray()); be32(0)
    return out.toByteArray()
}
