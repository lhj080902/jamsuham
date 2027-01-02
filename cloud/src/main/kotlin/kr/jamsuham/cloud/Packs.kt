package kr.jamsuham.cloud

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kr.jamsuham.core.pack.PackAttempts
import kr.jamsuham.core.pack.PackFonts
import kr.jamsuham.core.pack.PackNet
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * 리소스팩 그림 글자 (3.5.0, 설계 7절 5단계). 마인크래프트 서버가 보낸 리소스팩에서 엔진 `PackFonts` 로 그림 글자만 읽어
 * 웹이 쓰는 표(`fonts.json`)와 고친 PNG(`img/<n>.png`)로 [root]`/<팩 id>/` 에 적고, 읽은 것은 메모리에서 버린다.
 *
 * - 팩 id = SHA-1("pack3\n" + 주소 + "\n" + hash). 서버가 알려 준 hash 만으로 캐시하면 다른 회원의 서버가 같은 hash 로 다른 그림을 넣을 수 있다.
 *   팩을 읽는 법이 바뀌면 앞 글자를 바꾼다 — 디스크의 표를 다시 만들고, 브라우저도 1년 캐시한 옛 표·그림 대신 새 주소로 받는다 (3.9.2: pack1 → pack2, 숨긴 pack.mcmeta 의 오버레이. 3.16.0: → pack3, 표에 `plain`·`holes`)
 * - 받는 길은 연결마다(리디렉션 포함) [NetGuard.checkPackUrl] 로 확인하고, 받은 양은 회원마다 하루(한국 날짜) [dayQuota] 까지 센다 (메모리 — 다시 켜면 처음부터).
 * - 같은 팩을 받는 중이면 기다리는 쪽에 붙고, 받는 양은 처음 부른 회원에게만 센다. 이어서 실패한 팩은 엔진의 [PackAttempts] 대로 쉰다(받는 양·밀림은 세지 않음).
 * - 7일 동안 안 쓴 팩은 지우고, 합계가 [diskCap] 을 넘으면 지금 안 쓰는 것 가운데 오래된 것부터 지운다 ([prune]).
 * - 악의적인 마인크래프트 서버가 hash 만 바꿔 계속 보내거나 아주 느리게 보내도 (3.5.0 마지막 검토): 회원마다 하루에 새로 받기 시작하는 팩 [dayStarts]개,
 *   동시에 받거나 기다리는 팩 [memberActive]개, 한 팩을 받는 시간 [deadlineMs], 팩 하나의 그림 파일 [maxImages]개, 캐시의 팩 [maxPacks]개.
 *   평문 http 는 확인한 IP 로 바로 붙는다 ([NetGuard.checkPackUrl] 의 주소 — 이름을 다시 묻지 않는다).
 */
class Packs(
    val root: File,
    private val allowPrivate: Boolean,
    private val dayQuota: Long = DAY_QUOTA,
    private val diskCap: Long = DISK_CAP,
    private val clock: () -> Long = System::currentTimeMillis,
    private val dayStarts: Int = DAY_STARTS,
    private val memberActive: Int = MEMBER_ACTIVE,
    private val deadlineMs: Long = DEADLINE_MS,
    private val maxImages: Int = MAX_IMAGES,
    private val maxPacks: Int = MAX_PACKS,
    private val resolve: (String) -> Array<InetAddress> = InetAddress::getAllByName,
) {
    /** state = "loading" | "ready" | "failed". [gen] = 웹 파일을 적은 시각(ms) — 웹 주소의 ?g= (오래 캐시) */
    data class State(
        val id: String,
        val url: String,
        val state: String,
        val glyphs: Int = 0,
        val fonts: Int = 0,
        val note: String? = null,
        val report: String? = null,
        val gen: Long = 0,
    )

    private val lock = Any()

    // 팩마다 마지막 상태 (가장 오래 안 본 것부터 잊는다 — 잊은 ready 는 디스크의 meta.json 에서 다시 읽는다)
    private val mem = object : LinkedHashMap<String, State>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, State>?): Boolean = size > MEM_MAX
    }

    // 받는 중인 팩 → 끝나면 부를 것들
    private val waiting = HashMap<String, MutableList<(State) -> Unit>>()

    private val attempts = PackAttempts()

    // 오늘(한국 날짜) 회원마다 받은 양·새로 받기 시작한 팩 수
    private var usedDay = ""
    private val used = HashMap<String, Long>()
    private val starts = HashMap<String, Int>()

    // 회원마다 지금 받거나 받으려고 기다리는 팩 수
    private val active = HashMap<String, Int>()

    private val quotaNote = "오늘 이 회원이 받을 수 있는 리소스팩 양(${dayQuota / 1048576}MB)을 다 써서 내일 다시 받습니다"
    private val startsNote = "오늘 이 회원이 새로 받을 수 있는 리소스팩 수(${dayStarts}개)를 다 써서 내일 다시 받습니다"

    private val pool = ThreadPoolExecutor(2, 2, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(32), object : java.util.concurrent.ThreadFactory {
        private val n = AtomicInteger()
        override fun newThread(r: Runnable) = Thread(r, "jamsu-pack-${n.incrementAndGet()}").apply { isDaemon = true }
    })
    private var pruner: ScheduledExecutorService? = null

    init {
        root.mkdirs()
        // 받다가·적다가 꺼진 것
        root.listFiles()?.filter { it.name.endsWith(".work") || it.name.endsWith(".new") }?.forEach { it.deleteRecursively() }
    }

    /** 이미 ready 면 그 상태를 돌려주고 [done] 은 부르지 않는다. 받기 시작했거나 받는 중이면 "loading" 을 돌려주고 끝나면 [done] (받는 스레드에서) */
    fun request(memberId: String, url: String, hash: String, done: (State) -> Unit): State {
        val id = id(url, hash)
        synchronized(lock) {
            val known = mem[id] ?: readMeta(id)?.also { mem[id] = it }
            if (known != null && known.state == "ready") {
                touch(id)
                return known
            }
            waiting[id]?.let {
                it += done
                return mem[id] ?: State(id, url, "loading")
            }
            // 회원 한 사람의 사정(받는 양·수·동시에 받는 수)으로 거절한 것은 쉬는 횟수(PackAttempts)에 세지 않는다
            val refused = when {
                usedLocked(memberId) >= dayQuota -> quotaNote
                (starts[memberId] ?: 0) >= dayStarts -> startsNote
                (active[memberId] ?: 0) >= memberActive -> MEMBER_BUSY_NOTE
                !attempts.mayTry(id, clock()) -> REST_NOTE
                else -> null
            }
            if (refused != null) return State(id, url, "failed", note = refused).also { mem[id] = it }
            val loading = State(id, url, "loading")
            waiting[id] = mutableListOf(done)
            mem[id] = loading
            try {
                pool.execute { download(memberId, id, url, hash) }
            } catch (e: RejectedExecutionException) {
                waiting.remove(id)
                return State(id, url, "failed", note = BUSY_NOTE).also { mem[id] = it }
            }
            starts[memberId] = (starts[memberId] ?: 0) + 1
            active[memberId] = (active[memberId] ?: 0) + 1
            return loading
        }
    }

    /** 메모리 → 없으면 디스크의 meta.json. 모르면 null */
    fun state(url: String, hash: String): State? {
        val id = id(url, hash)
        synchronized(lock) {
            return mem[id] ?: readMeta(id)?.also { mem[id] = it }
        }
    }

    fun usedToday(memberId: String): Long = synchronized(lock) { usedLocked(memberId) }

    /** ready 일 때 fonts.json */
    fun fonts(id: String): File? = if (ID.matches(id)) File(root, "$id/fonts.json").takeIf { it.isFile } else null

    /** ready 일 때 저장할 때 줄여 둔 fonts.json.gz (3.5.0 전에 저장한 팩에는 없다) */
    fun fontsGz(id: String): File? = if (ID.matches(id)) File(root, "$id/fonts.json.gz").takeIf { it.isFile } else null

    /** ready 일 때 img/<n>.png */
    fun image(id: String, n: Int): File? = if (ID.matches(id) && n >= 0) File(root, "$id/img/$n.png").takeIf { it.isFile } else null

    /**
     * [inUse] 에 없고 7일 동안 안 쓴 것을 지운 뒤, 합계가 [diskCap] 을 넘거나 팩이 [maxPacks]개를 넘으면 [inUse] 에 없는 것을 오래된 것부터.
     * 파일 하나는 적어도 [MIN_FILE_BYTES] 로 센다 (작은 그림 파일이 아주 많은 팩이 디스크의 파일 자리(inode)를 다 쓰지 못하게)
     */
    fun prune(inUse: Set<String>) {
        val now = clock()
        val dirs = root.listFiles { f -> f.isDirectory && ID.matches(f.name) }?.toMutableList() ?: return
        fun usedAt(d: File) = File(d, "used").lastModified()
        val iter = dirs.iterator()
        while (iter.hasNext()) {
            val d = iter.next()
            if (d.name !in inUse && now - usedAt(d) > KEEP_MS) {
                remove(d)
                iter.remove()
            }
        }
        var total = dirs.sumOf { sizeOf(it) }
        var count = dirs.size
        if (total <= diskCap && count <= maxPacks) return
        for (d in dirs.filter { it.name !in inUse }.sortedBy { usedAt(it) }) {
            if (total <= diskCap && count <= maxPacks) break
            total -= sizeOf(d)
            count--
            remove(d)
        }
    }

    /** 한 시간마다 [prune] (데몬 스레드 "jamsu-packs") */
    fun start(inUse: () -> Set<String>) {
        val ex = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "jamsu-packs").apply { isDaemon = true } }
        ex.scheduleWithFixedDelay({
            try {
                prune(inUse())
            } catch (t: Throwable) {
                Log.w("리소스팩 그림 글자 캐시를 정리하지 못했습니다", t)
            }
        }, 60, 60, TimeUnit.MINUTES)
        pruner = ex
    }

    fun close() {
        pruner?.shutdownNow()
        pool.shutdownNow()
    }

    // ------------------------------------------------------------ 안쪽

    private fun download(memberId: String, id: String, url: String, hash: String) {
        val work = File(root, "$id.work")
        val over = AtomicBoolean(false)
        val late = AtomicBoolean(false)
        val until = System.nanoTime() + deadlineMs * 1_000_000
        val net = object : PackNet {
            /** 정한 시간이 지났으면 그만둔다 — 연결마다·받을 때마다 본다 (받는 스레드 둘을 모든 회원이 같이 쓴다) */
            private fun inTime() {
                if (System.nanoTime() - until > 0) {
                    late.set(true)
                    throw IOException(LATE_NOTE)
                }
            }

            override fun open(url: URL): HttpURLConnection {
                inTime()
                val addrs = NetGuard.checkPackUrl(url, allowPrivate, resolve)
                if (usedToday(memberId) >= dayQuota) {
                    over.set(true)
                    throw IOException(quotaNote)
                }
                // https 는 인증서가 이름을 확인하므로 그대로. 평문 http 는 방금 확인한 IP 로 바로 붙는다 —
                // 이름을 다시 물으면 그사이 내부망 주소로 바뀔 수 있다 (DNS rebinding)
                if (!url.protocol.equals("http", ignoreCase = true)) return url.openConnection() as HttpURLConnection
                val host = if (url.port == -1) url.host else "${url.host}:${url.port}"
                @Suppress("DEPRECATION")
                val conn = URL("http", addrs.first().hostAddress, url.port, url.file).openConnection() as HttpURLConnection
                conn.setRequestProperty("Host", host)
                // Host 는 JVM 이 막는 머리라 sun.net.http.allowRestrictedHeaders=true (Main) 가 없으면 조용히 빠진다 → 엉뚱한 사이트를 받지 않게 멈춤
                if (conn.getRequestProperty("Host") != host) throw IOException(PIN_NOTE)
                return conn
            }

            override fun received(bytes: Int) {
                inTime()
                val total = synchronized(lock) {
                    usedLocked(memberId).let { (it + bytes).also { v -> used[memberId] = v } }
                }
                if (total > dayQuota) {
                    over.set(true)
                    throw IOException(quotaNote)
                }
            }
        }
        val result = try {
            work.deleteRecursively()
            val set = PackFonts.load(url, hash.ifBlank { null }, work, MAX_FULL_BYTES, cloudCoreLog, net)
            // 그림 하나를 읽다 난 오류는 엔진이 삼키므로, 받는 양·시간을 넘었으면 결과가 와도 실패로 둔다
            when {
                over.get() -> State(id, url, "failed", note = quotaNote)
                late.get() -> State(id, url, "failed", note = LATE_NOTE).also { attempts.failed(id, clock()) }
                else -> write(id, url, hash, set)
            }
        } catch (t: Throwable) {
            if (over.get()) {
                State(id, url, "failed", note = quotaNote)
            } else {
                attempts.failed(id, clock())
                State(id, url, "failed", note = if (late.get()) LATE_NOTE else t.message?.takeIf { it.isNotBlank() } ?: UNKNOWN_NOTE)
            }
        } finally {
            work.deleteRecursively()
        }
        if (result.state == "ready") attempts.succeeded(id)
        val callbacks = synchronized(lock) {
            mem[id] = result
            active[memberId]?.let { if (it <= 1) active.remove(memberId) else active[memberId] = it - 1 }
            waiting.remove(id) ?: emptyList()
        }
        for (cb in callbacks) {
            try {
                cb(result)
            } catch (t: Throwable) {
                Log.w("리소스팩 그림 글자 소식을 전하지 못했습니다", t)
            }
        }
    }

    /** 웹 파일을 `<id>.new` 에 적고 `<id>` 로 이름을 바꾼다 */
    private fun write(id: String, url: String, hash: String, set: PackFonts.FontSet): State {
        val out = File(root, "$id.new")
        out.deleteRecursively()
        File(out, "img").mkdirs()
        // 글자가 쓰는 그림만, 경로 순서로 번호. 보호된 팩의 망가진 PNG 는 고쳐서, 크기를 알 수 없거나 너무 크면 그 그림(과 글자)은 뺀다
        val index = HashMap<String, Int>()
        val sizes = JsonArray()
        var skipped = 0
        for (path in set.fonts.values.flatMap { it.values }.map { it.image }.toSortedSet()) {
            val raw = set.images[path] ?: continue
            if (index.size >= maxImages) {
                skipped++
                continue
            }
            val bytes = PackFonts.repairPng(raw) ?: raw
            val (w, h) = PackFonts.pngSize(bytes) ?: continue
            if (!PackFonts.imageSizeOk(w, h)) continue
            val n = index.size
            File(out, "img/$n.png").writeBytes(bytes)
            index[path] = n
            sizes.add(JsonArray().apply { add(w); add(h) })
        }
        val fonts = JsonObject()
        var glyphs = 0
        var fontCount = 0
        val holes = set.holes.toSortedSet()
        for (font in set.fonts.keys.sorted()) {
            val rows = JsonArray()
            for ((cp, g) in set.fonts.getValue(font).entries.sortedBy { it.key }) {
                val n = index[g.image]
                if (n == null) { // 뺀 그림의 글자: 게임에서는 보인다
                    holes += "*"
                    continue
                }
                if (g.cols <= 0 || g.rows <= 0) continue
                rows.add(JsonArray().apply { add(cp); add(n); add(g.col); add(g.row); add(g.cols); add(g.rows); add(g.height); add(g.ascent) })
            }
            if (rows.size() > 0) {
                fonts.add(font, rows)
                glyphs += rows.size()
                fontCount++
            }
        }
        val spaces = JsonObject()
        for (font in set.spaces.keys.sorted()) {
            val rows = JsonArray()
            for ((cp, advance) in set.spaces.getValue(font).entries.sortedBy { it.key }) rows.add(JsonArray().apply { add(cp); add(advance) })
            if (rows.size() > 0) spaces.add(font, rows)
        }
        // 웹이 받을 때마다 줄이지 않게 줄인 것도 같이 적는다
        val table = JsonObject().apply {
            add("images", sizes)
            add("fonts", fonts)
            add("spaces", spaces)
            add("plain", JsonArray().apply { set.plain.sorted().forEach { add(it) } })
            add("holes", JsonArray().apply { holes.forEach { add(it) } })
        }.toString().toByteArray(Charsets.UTF_8)
        File(out, "fonts.json").writeBytes(table)
        java.util.zip.GZIPOutputStream(File(out, "fonts.json.gz").outputStream()).use { it.write(table) }
        val gen = clock()
        val tooMany = if (skipped > 0) "그림 파일이 너무 많아 앞의 ${maxImages}개만 씁니다 (${skipped}개 뺌)" else null
        val report = listOfNotNull(set.report, tooMany).joinToString("\n").takeIf { it.isNotEmpty() }?.take(MAX_REPORT)
        File(out, "meta.json").writeText(
            JsonObject().apply {
                addProperty("url", url)
                addProperty("hash", hash)
                addProperty("glyphs", glyphs)
                addProperty("fonts", fontCount)
                addProperty("report", report)
                addProperty("gen", gen)
                addProperty("images", index.size)
            }.toString(),
        )
        File(out, "used").writeText("")
        File(out, "used").setLastModified(gen)
        val dir = File(root, id)
        synchronized(lock) {
            dir.deleteRecursively()
            if (!out.renameTo(dir)) throw IOException("그림 글자를 저장하지 못했습니다")
        }
        return State(id, url, "ready", glyphs, fontCount, null, report, gen)
    }

    private fun readMeta(id: String): State? {
        if (!ID.matches(id)) return null
        val f = File(root, "$id/meta.json")
        if (!f.isFile) return null
        return try {
            val o = JsonParser.parseString(f.readText()).asJsonObject
            State(id, o.get("url").asString, "ready", o.get("glyphs").asInt, o.get("fonts").asInt, null,
                o.get("report")?.takeIf { !it.isJsonNull }?.asString, o.get("gen").asLong)
        } catch (e: Exception) {
            null
        }
    }

    /** 마지막으로 쓴 시각 = `used` 의 수정 시각 */
    private fun touch(id: String) {
        val dir = File(root, id)
        if (!dir.isDirectory) return
        val f = File(dir, "used")
        try {
            if (!f.exists()) f.createNewFile()
            f.setLastModified(clock())
        } catch (_: IOException) {
        }
    }

    private fun remove(d: File) = synchronized(lock) {
        mem.remove(d.name)
        d.deleteRecursively()
    }

    private fun sizeOf(d: File): Long = d.walkTopDown().filter { it.isFile }.sumOf { maxOf(it.length(), MIN_FILE_BYTES) }

    /** [lock] 안에서 */
    private fun usedLocked(memberId: String): Long {
        val day = LocalDate.ofInstant(Instant.ofEpochMilli(clock()), KST).toString()
        if (day != usedDay) {
            used.clear()
            starts.clear()
            usedDay = day
        }
        return used[memberId] ?: 0L
    }

    companion object {
        const val DAY_QUOTA = 300L * 1024 * 1024
        const val MAX_FULL_BYTES = 150L * 1024 * 1024
        const val KEEP_MS = 7L * 24 * 60 * 60 * 1000
        const val DISK_CAP = 2L * 1024 * 1024 * 1024
        const val DAY_STARTS = 100
        const val MEMBER_ACTIVE = 4
        const val DEADLINE_MS = 120_000L
        const val MAX_IMAGES = 16_384 // 도스온라인이 4,854장 (2027-01-02, 한 달 전에는 2,814장). 하나라도 빼면 그 팩의 서버 창은 모두 버튼 목록으로 나온다
        const val MAX_PACKS = 4000
        private const val MAX_REPORT = 8000
        private const val MEM_MAX = 1024
        private const val REST_NOTE = "여러 번 실패해서 10분 뒤에 다시 받습니다"
        private const val BUSY_NOTE = "리소스팩을 받는 일이 밀려 있어 다음 접속 때 다시 받습니다"
        private const val MEMBER_BUSY_NOTE = "이 회원의 리소스팩을 이미 여러 개 받고 있어 다음 접속 때 다시 받습니다"
        private const val LATE_NOTE = "리소스팩을 받는 데 너무 오래 걸려 그만두었습니다"
        private const val PIN_NOTE = "리소스팩을 받을 준비가 안 됐습니다 (sun.net.http.allowRestrictedHeaders)"
        private const val MIN_FILE_BYTES = 4096L
        private const val UNKNOWN_NOTE = "알 수 없는 오류"
        private val ID = Regex("[0-9a-f]{40}")
        private val KST: ZoneId = ZoneId.of("Asia/Seoul")

        fun id(url: String, hash: String): String =
            MessageDigest.getInstance("SHA-1").digest("pack3\n$url\n$hash".toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
