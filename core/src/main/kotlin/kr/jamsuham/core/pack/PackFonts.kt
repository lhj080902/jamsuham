package kr.jamsuham.core.pack

import kr.jamsuham.core.tr
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kr.jamsuham.core.CoreLog
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.Inflater
import java.util.zip.ZipFile

/**
 * 서버 리소스팩의 "그림 글자"(비트맵 글꼴)만 골라 읽는다.
 *
 * 서버는 칭호·아이콘을 특정 글자(개인 사용 영역 문자, 한자 등)로 보내고, 리소스팩의 글꼴 설정
 * (assets/<ns>/font/<이름>.json 의 bitmap 공급자)이 그 글자를 그림 조각으로 바꾼다. 앱은 그 표와 그림만 있으면 된다.
 *
 * 리소스팩은 수십~수백 MB 라서 통째로 받지 않는다: zip 끝의 목록(central directory)만 받고, 글꼴 json 과
 * 그 json 이 가리키는 png 만 HTTP Range 로 골라 받는다. 서버가 Range 를 지원하지 않으면 [maxFullBytes] 까지만 전체를 받는다.
 * 결과는 [cacheDir]/<키>/ 에 저장해 다음 접속부터는 받지 않는다.
 */
object PackFonts {
    /** 리소스팩 서버가 부분 다운로드(HTTP Range)를 지원하지 않음 (앱이 이유를 따로 보여 줄 때 구분용) */
    class NoRangeException(msg: String) : IOException(msg)

    /** 그림 글자 하나: [image] 그림 파일(zip 경로)의 [col]열 [row]행 칸. 칸 크기 = 그림 크기 / [cols]·[rows] */
    data class Glyph(
        val image: String,
        val col: Int,
        val row: Int,
        val cols: Int,
        val rows: Int,
        /** 글자 높이 (바닐라 기본 글꼴 = 8) */
        val height: Int,
        /** 기준선 위 높이 */
        val ascent: Int,
    )

    /** 글꼴 id("minecraft:default", "server:rank" …) → (코드 포인트 → 그림 글자) + 그림 파일 */
    /**
     * [spaces] "space" 공급자의 글자별 가로 이동(픽셀, 음수 = 뒤로 당김). 서버는 배경 띠 그림 뒤에 음수 빈칸을 넣어
     * 그 위에 글자를 겹쳐 쓴다 → 앱은 겹쳐 그릴 수 없으므로 이런 배경 그림을 알아보고 건너뛰는 데 쓴다.
     */
    class FontSet(
        val fonts: Map<String, Map<Int, Glyph>>,
        val images: Map<String, ByteArray>,
        val report: String? = null,
        val spaces: Map<String, Map<Int, Float>> = emptyMap(),
        /** 여러 팩을 겹친 결과일 때: 그림 경로 → 그 그림이 온 팩에서의 보관 열쇠 ([imageKey]) */
        private val imageKeys: Map<String, String> = emptyMap(),
        /** 바닐라 기본 글꼴로 이어지는 글꼴: 표에 없는 글자는 게임에서 기본 글꼴로 보인다. 기본 글꼴 자신은 적혀 있지 않아도 그렇다 */
        val plain: Set<String> = emptySet(),
        /** 다 읽지 못한 글꼴(ttf, 없는 그림·참조…): 표에 없는 글자가 게임에서 어떻게 보이는지 모른다. `"*"` = 한도에 걸려 덜 읽은 팩이라 모든 글꼴이 그렇다 */
        val holes: Set<String> = emptySet(),
    ) {
        val glyphCount: Int get() = fonts.values.sumOf { it.size }

        /** 메모리에서 차지하는 대략의 크기(바이트): 그림 파일들 + 글자마다 약 96바이트 ([PackBudget] 이 합계를 센다) */
        val weight: Long get() = images.values.sumOf { it.size.toLong() } + glyphCount * 96L

        /** [font] 의 [cp] 가 빈칸 글자면 가로 이동(음수 = 뒤로), 아니면 null */
        fun advance(font: String?, cp: Int): Float? = spaces[font ?: DEFAULT_FONT]?.get(cp)

        fun glyph(font: String?, cp: Int): Glyph? = fonts[font ?: DEFAULT_FONT]?.get(cp)

        /**
         * 그릴 그림: [font] 의 그림 글자. 그 글꼴에 그림도 빈칸도 없는 개인 사용 영역 글자면 다른 글꼴의 그림 (서버가 글꼴 지정을 빼먹는 경우).
         * 그 글꼴이 빈칸으로 정한 글자는 남의 그림으로 바꾸지 않는다 — 바꾸면 "1칸 띄우기" 자리에 엉뚱한 그림이 나온다 (도스온라인 26.4 팩)
         */
        fun glyphFor(font: String?, cp: Int): Glyph? =
            glyph(font, cp) ?: if (advance(font, cp) == null && kr.jamsuham.core.text.ChatText.isPrivateUse(cp)) glyphAny(cp) else null

        /** 모든 글꼴을 합친 표 (기본 글꼴 우선). 개인 사용 영역 글자는 팩 안에서 보통 하나뿐이라, 글꼴이 안 맞을 때 찾아 쓴다 */
        private val any: Map<Int, Glyph> by lazy {
            val m = HashMap<Int, Glyph>()
            fonts[DEFAULT_FONT]?.let { m.putAll(it) }
            for ((id, f) in fonts) if (id != DEFAULT_FONT) for ((cp, g) in f) m.putIfAbsent(cp, g)
            m
        }

        /** 이 팩(또는 여러 팩을 겹친 결과)의 번호. 앱이 켜져 있는 동안 겹치지 않는다 */
        val id: Long = nextId.incrementAndGet()

        /**
         * 앱이 풀어 둔 그림을 보관할 때 쓰는 열쇠. 경로만 쓰면 서로 다른 서버의 팩에 같은 경로의 그림이 있을 때
         * (font/icons.png 같은 흔한 이름) 먼저 풀어 둔 남의 그림이 나온다.
         * 여러 팩을 겹친 결과는 그림이 온 팩의 열쇠를 그대로 쓴다 — 팩이 둘 이상인 서버는 팩이 올 때마다 겹친 표를 새로 만드는데,
         * 그때마다 열쇠가 바뀌면 풀어 둔 그림을 못 쓰고 다시 풀게 된다.
         */
        fun imageKey(path: String): String = imageKeys[path] ?: "$id|$path"

        /** [cp] 가 들어 있는 아무 글꼴의 그림 글자 */
        fun glyphAny(cp: Int): Glyph? = any[cp]

        companion object {
            private val nextId = java.util.concurrent.atomic.AtomicLong()
            val EMPTY = FontSet(emptyMap(), emptyMap())

            /**
             * 여러 리소스팩을 겹친다 (뒤의 팩이 같은 글자를 덮어씀, 바닐라와 같은 순서).
             * 글자 하나는 그림이거나 빈칸이거나 하나뿐이다: 뒤의 팩이 빈칸으로 정하면 앞 팩의 그림을, 그림으로 정하면 앞 팩의 빈칸을 지운다
             */
            fun merge(sets: List<FontSet>): FontSet {
                if (sets.isEmpty()) return EMPTY
                if (sets.size == 1) return sets[0]
                val fonts = HashMap<String, HashMap<Int, Glyph>>()
                val images = HashMap<String, ByteArray>()
                val spaces = HashMap<String, HashMap<Int, Float>>()
                val keys = HashMap<String, String>()
                val plain = sets.flatMapTo(HashSet()) { it.plain }
                sets.forEachIndexed { i, set ->
                    for ((font, map) in set.spaces) {
                        val sp = spaces.getOrPut(font) { HashMap() }
                        for ((cp, a) in map) {
                            sp[cp] = a
                            fonts[font]?.remove(cp)
                        }
                    }
                    // 다른 팩의 같은 경로 그림과 섞이지 않게 팩 번호를 붙인다
                    for ((path, bytes) in set.images) {
                        images["$i/$path"] = bytes
                        keys["$i/$path"] = set.imageKey(path)
                    }
                    for ((font, map) in set.fonts) {
                        val m = fonts.getOrPut(font) { HashMap() }
                        for ((cp, g) in map) {
                            m[cp] = g.copy(image = "$i/${g.image}")
                            spaces[font]?.remove(cp)
                        }
                    }
                }
                return FontSet(fonts, images, null, spaces, keys, plain, withPlain(sets.flatMapTo(HashSet()) { it.holes }, plain))
            }

            /** 기본 글꼴을 다 모르면 그것으로 이어지는 글꼴도 모르는 것이다 */
            internal fun withPlain(holes: Set<String>, plain: Set<String>) = if (DEFAULT_FONT in holes) holes + plain else holes
        }

        internal fun reported(report: String?) = FontSet(fonts, images, report, spaces, imageKeys, plain, holes)
    }

    const val DEFAULT_FONT = "minecraft:default"

    /** 가리키기만 하면 바닐라 기본 글꼴(의 일부)이 이어지는 것 */
    private val VANILLA_FONTS = setOf(DEFAULT_FONT, "minecraft:include/space", "minecraft:include/default", "minecraft:include/unifont")

    /** 바닐라 기본 글꼴의 그림과 그 높이·ascent. 팩이 이것을 그대로 옮겨 적은 것은(그림 파일은 팩에 없다) 기본 글꼴과 같다 — 높이를 바꿔 적었으면 우리가 모르는 글꼴 */
    private val VANILLA_PICTURES = mapOf("ascii" to (8 to 7), "accented" to (12 to 10), "nonlatin_european" to (8 to 7))
        .mapKeys { "assets/minecraft/textures/font/${it.key}.png" }
    private const val VANILLA_HEX = "minecraft:font/unifont.zip"
    // 아래 한도 값을 바꾸면(특히 늘리면) 이 번호도 올릴 것 — 한도에 걸려 일부만 읽은 결과도 그대로 저장된다
    // 7: 숨긴 pack.mcmeta 의 오버레이·먼저 나온 공급자 우선(빈칸과 그림 사이) — 예전에 잘못 읽어 둔 결과를 쓰지 않게 (앱 2.8.2 / 클라우드 3.9.2)
    // 8: 기본 글꼴로 이어지는 글꼴·다 읽지 못한 글꼴 (서버 창 그리기, 앱 2.14.0 / 클라우드 3.16.0)
    private const val CACHE_VERSION = 8

    /** 부분 다운로드로 받는 양의 상한 (글꼴 json + png 합계). 아래의 그림·글꼴 설정 상한을 더한 것보다 크게 — 도스온라인이 31.5MB (2027-01-02) */
    private const val MAX_RANGED_BYTES = 64L * 1024 * 1024

    /** 그림 파일 하나의 상한 (이상한 팩이 거대한 그림을 쓰는 경우) */
    private const val MAX_IMAGE_BYTES = 8L * 1024 * 1024

    // ---- 악의적인 서버가 준 팩이 데이터·메모리·시간을 끝없이 쓰게 하지 못하게 하는 한도 (시험 `harness packlimits`).
    // 넘으면 팩 전체를 버리지 않고 읽던 것까지만 쓰며, 이유를 상태 글(report)에 적는다. 보통 팩은 한참 못 미친다

    /** 그림 전체의 상한 (푼 크기 합계). 압축하면 작지만 풀면 큰 그림을 여러 장 넣은 팩 대비 */
    private const val MAX_TOTAL_IMAGE_BYTES = 48L * 1024 * 1024

    /** 그림 한 장의 화소 수(4096×4096 — 풀면 화소당 4바이트라 이것만으로 64MB)와 한 변의 상한 */
    private const val MAX_IMAGE_PIXELS = 4096L * 4096
    private const val MAX_IMAGE_SIDE = 16_384

    /** 글꼴 설정(json) 전체의 상한 (푼 크기 합계). 보통 팩은 1~3MB */
    private const val MAX_TOTAL_JSON_BYTES = 8L * 1024 * 1024

    /**
     * 글꼴 설정에서 읽어 두는 항목(값·배열·객체) 수의 상한. 글자 수는 적어도 항목이 촘촘한 json 은
     * 읽어 두면 원래 크기의 스무 배가 넘는 메모리를 쓴다 (100KB 짜리 zip 으로 1GB 넘게). 공급자 5만 개짜리 팩이 40만 개쯤
     */
    private const val MAX_JSON_NODES = 400_000

    /** 팩 전체의 그림 글자 수 상한 (글꼴마다 따로 세어 더한 수) */
    private const val MAX_GLYPHS = 250_000

    /** 글꼴 하나를 펼칠 때 공급자 목록을 따라가는 횟수의 상한 (서로 참조하는 글꼴로 끝없이 돌게 하는 팩 대비) */
    private const val MAX_PROVIDER_VISITS = 20_000

    /**
     * 글꼴을 펼치는 일의 양 상한 (공급자 하나·글자 하나를 훑을 때마다 1). 참조 횟수만 세면 참조 한 번이 큰 글꼴 하나를
     * 통째로 다시 훑게 할 수 있다 (8KB 짜리 zip 으로 1분 가까이). 글자 25만 개를 글꼴 100개가 참조해도 2,500만
     */
    private const val MAX_WORK = 50_000_000L

    /** zip 목록에서 읽는 항목 수의 상한 */
    private const val MAX_ZIP_ENTRIES = 200_000

    /** json 나무의 항목 수 (값·배열·객체 하나씩). [stopAt] 을 넘으면 더 세지 않는다. 깊이 겹친 json 에도 스택을 쓰지 않는다 */
    private fun countNodes(root: com.google.gson.JsonElement, stopAt: Int): Int {
        var n = 0
        val todo = ArrayDeque<com.google.gson.JsonElement>()
        todo.add(root)
        while (todo.isNotEmpty()) {
            val e = todo.removeLast()
            if (++n > stopAt) return n
            when {
                e.isJsonArray -> for (c in e.asJsonArray) todo.add(c)
                e.isJsonObject -> for ((_, v) in e.asJsonObject.entrySet()) todo.add(v)
            }
        }
        return n
    }

    /** 그림의 가로세로가 풀어도 되는 크기인지. 앱은 그림을 풀기 전에, 여기서는 받은 직후에 본다 */
    fun imageSizeOk(width: Int, height: Int): Boolean =
        width in 1..MAX_IMAGE_SIDE && height in 1..MAX_IMAGE_SIDE && width.toLong() * height <= MAX_IMAGE_PIXELS

    private val gson = Gson()

    /**
     * 리소스팩 [url] 의 그림 글자를 읽는다 (네트워크 사용 - 백그라운드에서 호출).
     * [hash] 서버가 알려 준 SHA-1 (캐시 키, 없으면 주소로 만듦). [maxFullBytes] Range 를 지원하지 않을 때 전체를 받을 상한 (0 = 받지 않음).
     * [net] 연결마다(리디렉션 포함) 주소를 확인하고 받은 양을 센다 (클라우드). 앱은 기본값.
     */
    @Throws(IOException::class)
    fun load(url: String, hash: String?, cacheDir: File, maxFullBytes: Long, log: CoreLog = CoreLog.STDOUT, net: PackNet = PackNet.OPEN): FontSet {
        val key = cacheKey(url, hash)
        // 읽는 방식이 바뀌면 예전 캐시를 쓰지 않도록 판 번호를 붙인다 (v2: 오버레이 폴더 지원)
        val dir = File(cacheDir, cacheName(url, hash))
        readCache(dir)?.let { return it }

        val started = System.currentTimeMillis()
        val source: ZipSource = try {
            RangedZip.open(url, maxFullBytes, File(cacheDir, "$key.download"), net)
        } catch (e: IOException) {
            throw e
        } catch (t: Throwable) {
            throw IOException(tr("리소스팩을 열지 못했습니다: ${t.message}", "Couldn't open the resource pack: ${t.message}"), t)
        }
        try {
            var set = extract(source, log)
            // 부분 다운로드로 zip 목록을 하나도 못 읽었으면(보호된 팩 등), 받을 수 있는 크기일 때 통째로 받아
            // 자바 zip 읽기(마인크래프트와 같은 방식)로 다시 시도한다
            if (source is RangedZip && source.empty && source.total > maxFullBytes) {
                set = set.reported(set.report + tr("\n통째로 받기: ", "\nFull download: ") +
                    if (maxFullBytes <= 0) tr("와이파이에서만 받기라서 건너뜀 (와이파이에서 다시 접속하면 시도)", "skipped: Wi-Fi only (will try when you reconnect on Wi-Fi)") else tr("너무 커서 건너뜀 (${source.total / 1048576}MB)", "skipped: too large (${source.total / 1048576}MB)"))
            }
            if (source is RangedZip && source.empty && source.total <= maxFullBytes) {
                log.i("부분 다운로드로 zip 목록을 읽지 못해 리소스팩을 통째로 받습니다 (${source.total / 1048576}MB)")
                val full = try {
                    FullZip.download(open(url, null, net), maxFullBytes, File(cacheDir, "$key.download"), net)
                } catch (t: Throwable) {
                    set = set.reported(set.report + tr("\n통째로 받기 실패: ${t.message ?: t.javaClass.simpleName}", "\nFull download failed: ${t.message ?: t.javaClass.simpleName}"))
                    null
                }
                if (full != null) {
                    try {
                        val again = extract(full, log)
                        set = again.reported(tr("통째로 받아 다시 읽음\n", "Downloaded in full and re-read\n") + again.report + tr("\n[부분 다운로드 때]\n", "\n[With partial download]\n") + set.report)
                    } finally {
                        full.close()
                    }
                }
            }
            val secs = (System.currentTimeMillis() - started) / 1000.0
            set = set.reported((set.report ?: "") + tr("\n받는 데 ${"%.1f".format(secs)}초", "\nDownload took ${"%.1f".format(secs)}s") + (source.stats?.let { " ($it)" } ?: ""))
            log.i("리소스팩 그림 글자 ${set.glyphCount}개, ${"%.1f".format(secs)}초 ${source.stats ?: ""}")
            // 그림 글자가 없으면 저장하지 않는다 (읽는 방법을 고친 뒤에도 실패한 결과를 계속 보여 주지 않게, 다음 접속 때 다시 시도)
            if (set.glyphCount > 0) writeCache(dir, set)
            return set
        } finally {
            source.close()
        }
    }

    /** zip 에서 글꼴 json 들을 읽고, bitmap 공급자가 쓰는 그림만 꺼낸다 */
    private fun extract(raw: ZipSource, log: CoreLog): FontSet {
        val notes = ArrayList<String>()
        raw.note?.let { notes += it }
        val zip = Overlays.apply(raw, log, notes)
        val names = zip.names()
        val fontRe = Regex("^assets/([^/]+)/font/(.+)\\.json$")
        // 글꼴 id → 공급자 목록 (참조 공급자는 나중에 펼침)
        val providers = HashMap<String, List<JsonObject>>()
        val errors = ArrayList<String>()
        val missing = LinkedHashSet<String>()
        val types = java.util.TreeMap<String, Int>()
        // 한도에 걸려 일부만 읽었을 때의 이유 (상태 탭에 보임)
        val limits = LinkedHashSet<String>()
        val plain = HashSet<String>()
        val holes = HashSet<String>()
        /** [font] = 그것 때문에 덜 읽은 글꼴 (null = 뒤의 글꼴을 모두 못 읽음) */
        fun limit(note: String, font: String?) {
            if (limits.size < 6) limits += note
            holes += font ?: "*"
        }
        var jsonBytes = 0L
        var jsonNodes = 0
        // 글꼴 설정들을 한꺼번에 미리 받는다
        zip.prefetchListed(names.filter { fontRe.containsMatchIn(it) })
        for (name in names) {
            val m = fontRe.find(name) ?: continue
            if (jsonBytes > MAX_TOTAL_JSON_BYTES) {
                limit(tr("글꼴 설정이 너무 많아 일부만 읽음", "Too many font configs; read only part"), null)
                break
            }
            val id = "${m.groupValues[1]}:${m.groupValues[2]}"
            try {
                val bytes = zip.readListed(name, 2L * 1024 * 1024)
                jsonBytes += bytes.size
                val json = parseJson(bytes).asJsonObject
                val list = json.getAsJsonArray("providers")
                // 읽어 두는 것은 providers 뿐이다. 너무 촘촘한 설정은 건너뛰고 나머지는 계속 읽는다
                val nodes = if (list == null) 0 else countNodes(list, MAX_JSON_NODES - jsonNodes)
                if (jsonNodes + nodes > MAX_JSON_NODES) {
                    limit(tr("글꼴 설정이 너무 복잡해 일부만 읽음", "Font configs are too dense; read only part"), id)
                    continue
                }
                jsonNodes += nodes
                providers[id] = list?.mapNotNull { it.takeIf { e -> e.isJsonObject }?.asJsonObject } ?: emptyList()
            } catch (t: Throwable) {
                log.w("글꼴 설정을 읽지 못했습니다: $name (${t.message})")
                errors += tr("글꼴 설정 읽기 실패 $name: ${t.message}", "Failed to read font config $name: ${t.message}")
                holes += id
            }
        }
        val fonts = HashMap<String, MutableMap<Int, Glyph>>()
        val images = HashMap<String, ByteArray>()
        // 그림 글자 공급자가 쓰는 그림들도 한꺼번에 미리 받는다 (그림은 이름으로 바로 찾는다 — 숨긴 그림도 나온다)
        zip.prefetch(
            providers.values.flatten().filter { it.get("type")?.asString == "bitmap" }
                .mapNotNull { p -> p.get("file")?.takeIf { it.isJsonPrimitive }?.asString?.let { texturePath(it) } }
                .toSet().filter { zip.has(it) },
        )

        var imageBytes = 0L
        var imagesFull = false
        // 받지 않기로 했거나(너무 큼) 읽지 못한 그림 (다른 공급자가 또 가리켜도 다시 받지 않는다)
        val rejected = HashSet<String>()
        var glyphs = 0
        var visits = 0
        var work = 0L
        var overworked = false
        /** 일의 양을 센다. 한도를 넘었으면 false (그만 읽는다) */
        fun spend(units: Int): Boolean {
            work += units
            if (work <= MAX_WORK) return true
            if (!overworked) {
                overworked = true
                limit(tr("글꼴이 너무 복잡해 일부만 읽음", "Fonts are too complex; read only part"), null)
            }
            return false
        }

        /** [id] = 처음 펼치기 시작한 글꼴 */
        fun addProviders(id: String, target: MutableMap<Int, Glyph>, spaceTarget: MutableMap<Int, Float>, list: List<JsonObject>, depth: Int) {
            if (overworked) return
            if (depth > 8) {
                holes += id
                return
            }
            if (++visits > MAX_PROVIDER_VISITS) {
                limit(tr("글꼴 참조가 너무 많아 일부만 읽음", "Too many font references; read only part"), id)
                return
            }
            for (p in list) {
                if (!spend(1)) return
                val type = p.get("type")?.asString ?: "?"
                if (depth == 0) types[type] = (types[type] ?: 0) + 1
                when (type) {
                    "reference" -> {
                        val ref = normalize(p.get("id")?.asString ?: continue)
                        if (ref in VANILLA_FONTS) plain += id else if (ref !in providers) holes += id
                        providers[ref]?.let { addProviders(id, target, spaceTarget, it, depth + 1) }
                    }
                    "bitmap" -> {
                        val file = p.get("file")?.asString ?: continue
                        val path = texturePath(file)
                        val height = p.get("height")?.asInt ?: 8
                        val ascent = p.get("ascent")?.asInt ?: 7
                        if (!zip.has(path)) {
                            missing += path
                            if (VANILLA_PICTURES[path] == height to ascent) plain += id else holes += id
                            continue
                        }
                        if (path in rejected) { holes += id; continue }
                        val rows = p.getAsJsonArray("chars")?.map { it.asString } ?: continue
                        if (rows.isEmpty()) continue
                        // 이 공급자의 글자를 모두 훑는다 (참조될 때마다 다시)
                        if (!spend(rows.size + rows.sumOf { it.length })) return
                        val cols = rows.maxOf { it.codePointCount(0, it.length) }
                        if (cols <= 0) continue
                        // 이 공급자가 정할 글자: 0 은 빈 칸, 이미 앞 공급자가 정한 글자는 그대로 (바닐라: 먼저 나온 공급자가 우선 — 빈칸 공급자도)
                        val claims = LinkedHashMap<Int, Glyph>()
                        rows.forEachIndexed { r, row ->
                            var c = 0
                            var i = 0
                            while (i < row.length) {
                                val cp = row.codePointAt(i)
                                if (cp != 0 && cp != 0x20 && cp !in target && cp !in spaceTarget && cp !in claims) {
                                    if (glyphs + claims.size >= MAX_GLYPHS) {
                                        limit(tr("그림 글자가 너무 많아 ${MAX_GLYPHS}개까지만 읽음", "Too many glyphs; read only the first $MAX_GLYPHS"), id)
                                        break
                                    }
                                    claims[cp] = Glyph(path, c, r, cols, rows.size, height, ascent)
                                }
                                c++
                                i += Character.charCount(cp)
                            }
                        }
                        if (claims.isEmpty()) continue
                        // 그림을 먼저 읽는다: 읽지 못했거나 받지 않기로 한 그림의 공급자는 건너뛰어 그 글자는 뒤의 공급자가 정한다
                        // (바닐라도 그림을 못 읽은 공급자는 뺀다. 예전에는 글자를 먼저 차지한 뒤 그림을 못 읽으면 그 글자가 아무것도 아니게 됐다)
                        if (path !in images) {
                            if (imagesFull) {
                                rejected += path
                                holes += id
                                continue
                            }
                            val ok = try {
                                val bytes = zip.read(path, MAX_IMAGE_BYTES)
                                val size = pngSize(bytes)
                                when {
                                    // 크기를 못 읽은 그림(보호된 팩의 망가진 PNG 등)은 그대로 둔다 — 앱이 풀기 전에 다시 본다
                                    size != null && !imageSizeOk(size.first, size.second) -> {
                                        rejected += path
                                        limit(tr("그림이 너무 큼: $path (${size.first}x${size.second})", "Image too large: $path (${size.first}x${size.second})"), id)
                                        false
                                    }
                                    imageBytes + bytes.size > MAX_TOTAL_IMAGE_BYTES -> {
                                        rejected += path
                                        imagesFull = true
                                        limit(tr("그림이 너무 많아 일부만 읽음 (합계 ${MAX_TOTAL_IMAGE_BYTES / 1048576}MB 까지)", "Too many images; read only part (up to ${MAX_TOTAL_IMAGE_BYTES / 1048576}MB in total)"), id)
                                        false
                                    }
                                    else -> {
                                        images[path] = bytes
                                        imageBytes += bytes.size
                                        true
                                    }
                                }
                            } catch (t: Throwable) {
                                rejected += path // 다른 공급자가 또 가리켜도 다시 읽지 않는다
                                log.w("글꼴 그림을 읽지 못했습니다: $path (${t.message})")
                                errors += tr("그림 읽기 실패 $path: ${t.message}", "Failed to read image $path: ${t.message}")
                                false
                            }
                            if (!ok) { holes += id; continue }
                        }
                        target.putAll(claims)
                        glyphs += claims.size
                    }
                    "space" -> {
                        // 빈칸 글자의 가로 이동 (먼저 나온 공급자가 우선)
                        val adv = p.getAsJsonObject("advances") ?: continue
                        if (!spend(adv.size())) return
                        for ((k, v) in adv.entrySet()) {
                            if (k.isEmpty()) continue
                            val cp = k.codePointAt(0)
                            val a = try { v.asFloat } catch (_: Throwable) { continue }
                            // 앞 공급자가 그림으로 정한 글자는 그대로
                            if (cp !in spaceTarget && cp !in target) spaceTarget[cp] = a
                        }
                    }
                    // ttf, unihex 등은 그림이 아니라 건너뜀
                    else -> if (type == "unihex" && normalize(p.get("hex_file")?.asString ?: "") == VANILLA_HEX) plain += id else holes += id
                }
            }
        }

        val spaces = HashMap<String, Map<Int, Float>>()
        // 기본 글꼴부터: 글자 수 한도에 걸리더라도 채팅에 가장 많이 쓰이는 글꼴은 온전하게.
        // 나머지는 이름 순서로 (내부 표의 순서대로 두면 어느 글꼴이 잘릴지 종잡을 수 없다)
        for ((id, list) in providers.entries.sortedWith(compareBy({ it.key != DEFAULT_FONT }, { it.key }))) {
            if (overworked) break
            val target = HashMap<Int, Glyph>()
            val spaceTarget = HashMap<Int, Float>()
            visits = 0
            addProviders(id, target, spaceTarget, list, 0)
            if (spaceTarget.isNotEmpty()) spaces[id] = spaceTarget
            // 그림을 못 읽은 글자는 뺀다
            target.entries.removeIf { it.value.image !in images }
            if (target.isNotEmpty()) fonts[id] = target
        }
        // 바닐라의 글꼴 그림을 바꿔 치운 팩: 기본 글꼴이 어떻게 생겼는지 모른다 (글꼴 설정이 그 그림을 가리켜서 읽었으면 표에 있다)
        if (VANILLA_PICTURES.keys.any { it !in images && zip.has(it) }) holes += DEFAULT_FONT
        // 그림 글자가 없을 때 이유를 찾을 수 있도록 팩 안 모습을 요약한다 (상태 탭에 보임)
        val report = buildString {
            append(tr("파일 ${names.size}개", "${names.size} files"))
            val tops = names.map { it.substringBefore('/') }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(5)
            append(" (" + tops.joinToString { "${it.key} ${it.value}" } + ")")
            notes.forEach { append("\n").append(it) }
            limits.forEach { append("\n").append(it) }
            append(tr("\n글꼴 설정 ${providers.size}개, 기본 글꼴 그림 글자 ${fonts[DEFAULT_FONT]?.size ?: 0}개", "\n${providers.size} font configs, ${fonts[DEFAULT_FONT]?.size ?: 0} glyphs in the default font"))
            if (providers.isNotEmpty()) append(": " + providers.keys.sorted().take(8).joinToString() + if (providers.size > 8) " …" else "")
            if (types.isNotEmpty()) append(tr("\n공급자 종류: ", "\nProvider types: ") + types.entries.joinToString { "${it.key} ${it.value}" })
            if (missing.isNotEmpty()) append(tr("\n없는 그림 ${missing.size}개: ", "\n${missing.size} missing images: ") + missing.take(3).joinToString() + if (missing.size > 3) " …" else "")
            errors.take(3).forEach { append("\n").append(it) }
            if (providers.isEmpty()) {
                val jsons = names.filter { it.endsWith(".json") && "font" in it }.take(3)
                if (jsons.isNotEmpty()) append(tr("\n글꼴처럼 보이는 파일: ", "\nFiles that look like fonts: ") + jsons.joinToString())
            }
        }
        return FontSet(fonts, images, report, spaces, plain = plain, holes = FontSet.withPlain(holes, plain))
    }

    private fun cacheKey(url: String, hash: String?): String =
        hash?.takeIf { it.matches(Regex("[0-9a-fA-F]{40}")) }?.lowercase() ?: sha1(url)

    /** 이 팩의 그림 글자를 이미 받아 두었는지 (받지 않고 기기에서 바로 읽을 수 있는지) */
    fun isCached(cacheDir: File, url: String, hash: String?): Boolean = File(File(cacheDir, cacheName(url, hash)), "fonts.json").isFile

    /** 이 팩을 저장하는 폴더 이름 ([cacheDir] 아래) */
    fun cacheName(url: String, hash: String?): String = "${cacheKey(url, hash)}-v$CACHE_VERSION"

    /**
     * [keep] 에 든 팩(주소, SHA-1)만 남기고 [cacheDir] 의 다른 팩·받다 만 파일을 지운다.
     * 다른 서버로 옮기면 예전 서버의 팩을 지워 저장 공간을 아낀다. 지운 바이트 수를 돌려준다.
     */
    fun pruneCache(cacheDir: File, keep: Collection<Pair<String, String?>>): Long {
        val keepNames = keep.flatMap { (u, h) -> listOf(cacheName(u, h), "${cacheKey(u, h)}.download") }.toSet()
        var freed = 0L
        for (f in cacheDir.listFiles().orEmpty()) {
            if (f.name in keepNames) continue
            freed += f.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            f.deleteRecursively()
        }
        return freed
    }

    /** 마인크래프트처럼 너그럽게 읽는다 (BOM, 주석, 따옴표 없는 이름 등) */
    internal fun parseJson(bytes: ByteArray): com.google.gson.JsonElement {
        var text = String(bytes, Charsets.UTF_8)
        if (text.startsWith("\uFEFF")) text = text.substring(1)
        val reader = com.google.gson.stream.JsonReader(java.io.StringReader(text))
        reader.isLenient = true
        return JsonParser.parseReader(reader)
    }

    /**
     * pack.mcmeta 의 오버레이(1.20.2+): 특정 버전용 폴더(예: "overlay_1_21/assets/...")가 기본 assets 를 덮어쓴다.
     * 앱은 1.21.4(팩 형식 46) 이상을 기준으로, 46 이상을 지원하는 오버레이를 적어 둔 순서대로 겹친다.
     */
    private object Overlays {
        private const val FORMAT = 46
        /** 적용하는 오버레이 수 상한 (악의적인 pack.mcmeta — 파일을 찾을 때마다 오버레이를 훑는다). 넘으면 뒤에 적힌 것(먼저 찾는 것)만 */
        private const val MAX_OVERLAYS = 64

        fun apply(zip: ZipSource, log: CoreLog, notes: MutableList<String>): ZipSource {
            // 보호된 팩은 pack.mcmeta 를 목록에 "pack.mcmeta/"(폴더처럼)로 숨긴다 — 목록이 아니라 이름으로 바로 찾는다
            // (마인크래프트도 자바 ZipFile 로 이렇게 읽어서 오버레이가 적용된다. 도스온라인 26.4 팩)
            if (!zip.has("pack.mcmeta")) return zip
            val listedDirs = try {
                val meta = parseJson(zip.read("pack.mcmeta", 1024 * 1024)).asJsonObject
                val entries = meta.getAsJsonObject("overlays")?.getAsJsonArray("entries") ?: return zip
                entries.mapNotNull { el ->
                    val o = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                    val dir = o.get("directory")?.asString?.trim('/')?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    if (supportsNewer(o)) dir else { notes += tr("오버레이 건너뜀(옛 버전용): $dir", "Overlay skipped (for older versions): $dir"); null }
                }
            } catch (t: Throwable) {
                log.w("pack.mcmeta 를 읽지 못했습니다: ${t.message}")
                return zip
            }
            // 같은 폴더를 여러 번 적었으면 마지막 자리 하나만 (찾는 결과는 같다)
            var dirs = listedDirs.asReversed().distinct().asReversed()
            if (dirs.size > MAX_OVERLAYS) {
                notes += tr("오버레이가 너무 많아 뒤의 ${MAX_OVERLAYS}개만 적용 (${dirs.size}개)", "Too many overlays; applied only the last $MAX_OVERLAYS (${dirs.size})")
                dirs = dirs.takeLast(MAX_OVERLAYS)
            }
            if (dirs.isEmpty()) return zip
            // 목록(글꼴 설정을 찾고 읽는 데 씀): 논리 경로(assets/...) → 실제 zip 경로, 뒤에 적힌 오버레이가 우선.
            // 숨긴 파일은 목록에 없다 — 마인크래프트도 목록에서는 폴더로 보고 건너뛰고, 글꼴 설정은 목록에서 찾은 그 파일을 읽는다
            val names = zip.names()
            val listed = LinkedHashMap<String, String>()
            for (n in names) if (n.startsWith("assets/")) listed[n] = n
            for (d in dirs) {
                val prefix = "$d/"
                for (n in names) if (n.startsWith(prefix + "assets/")) listed[n.substring(prefix.length)] = n
            }
            // 이름으로 바로 찾는 파일(그림): 뒤에 적힌 오버레이부터 — 숨긴 파일도 나온다 (자바 ZipFile.getEntry). 찾은 것은 기억해 둔다
            val newestFirst = dirs.asReversed()
            val found = HashMap<String, String>()
            fun real(name: String): String = found.getOrPut(name) {
                newestFirst.firstNotNullOfOrNull { d -> "$d/$name".takeIf { zip.has(it) } } ?: name
            }
            log.i("리소스팩 오버레이 ${dirs.size}개 적용: ${dirs.joinToString()}")
            notes += tr("오버레이 적용: ${dirs.joinToString()}", "Overlays applied: ${dirs.joinToString()}")
            return object : ZipSource {
                override fun names(): List<String> = listed.keys.toList()
                override fun has(name: String): Boolean = zip.has(real(name))
                override fun read(name: String, max: Long): ByteArray = zip.read(real(name), max)
                override fun readListed(name: String, max: Long): ByteArray = zip.read(listed[name] ?: name, max)
                override fun close() = zip.close()
                override fun prefetch(names: Collection<String>) = zip.prefetch(names.map { real(it) })
                override fun prefetchListed(names: Collection<String>) = zip.prefetch(names.map { listed[it] ?: it })
                override val stats: String? get() = zip.stats
            }
        }

        /** formats: 숫자 / [최소, 최대] / {min_inclusive, max_inclusive}. 1.21.9+ 는 min_format/max_format */
        private fun supportsNewer(o: JsonObject): Boolean {
            fun num(e: com.google.gson.JsonElement?): Int? = when {
                e == null || e.isJsonNull -> null
                e.isJsonPrimitive -> e.asNumber.toInt()
                e.isJsonArray && e.asJsonArray.size() > 0 -> e.asJsonArray[0].asNumber.toInt() // [주, 부] 형식
                else -> null
            }
            val max: Int? = o.get("formats")?.let { f ->
                when {
                    f.isJsonPrimitive -> f.asInt
                    f.isJsonArray -> f.asJsonArray.lastOrNull()?.asInt
                    f.isJsonObject -> num(f.asJsonObject.get("max_inclusive"))
                    else -> null
                }
            } ?: num(o.get("max_format"))
            return max == null || max >= FORMAT
        }
    }

    /** "ns:font/icons.png" → "assets/ns/textures/font/icons.png" */
    private fun texturePath(file: String): String {
        val id = normalize(file)
        val ns = id.substringBefore(':')
        return "assets/$ns/textures/${id.substringAfter(':')}"
    }

    private fun normalize(id: String): String = if (':' in id) id else "minecraft:$id"

    // ------------------------------------------------------------ 캐시

    private class CacheIndex(
        val fonts: Map<String, Map<String, Glyph>> = emptyMap(),
        val report: String? = null,
        val spaces: Map<String, Map<String, Float>>? = null,
        val plain: Set<String>? = null,
        val holes: Set<String>? = null,
    )

    private fun readCache(dir: File): FontSet? {
        val index = File(dir, "fonts.json")
        if (!index.isFile) return null
        return try {
            val data = gson.fromJson(index.readText(), CacheIndex::class.java) ?: return null
            val images = HashMap<String, ByteArray>()
            val fonts = data.fonts.mapValues { (_, m) ->
                m.mapKeys { it.key.toInt() }.onEach { (_, g) ->
                    if (g.image !in images) images[g.image] = File(dir, "img/" + safeName(g.image)).readBytes()
                }
            }
            val spaces = data.spaces.orEmpty().mapValues { (_, m) -> m.mapKeys { it.key.toInt() } }
            FontSet(fonts, images, data.report, spaces, plain = data.plain.orEmpty(), holes = data.holes.orEmpty())
        } catch (_: Throwable) {
            null
        }
    }

    private fun writeCache(dir: File, set: FontSet) {
        try {
            File(dir, "img").mkdirs()
            for ((path, bytes) in set.images) File(dir, "img/" + safeName(path)).writeBytes(bytes)
            val index = CacheIndex(
                set.fonts.mapValues { (_, m) -> m.mapKeys { it.key.toString() } },
                set.report,
                set.spaces.mapValues { (_, m) -> m.mapKeys { it.key.toString() } },
                set.plain,
                set.holes,
            )
            File(dir, "fonts.json").writeText(gson.toJson(index))
        } catch (_: Throwable) {
        }
    }

    private fun safeName(path: String) = path.replace(Regex("[^A-Za-z0-9._-]"), "_")

    private fun sha1(s: String): String =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    /**
     * 보호된 리소스팩의 망가뜨린 PNG 를 표준 PNG 로 고친다 (안드로이드가 읽을 수 있게).
     * 마인크래프트의 그림 읽기(stb_image)는 조각 검사값(CRC)·압축 검사값(adler32)을 보지 않아서, 보호 도구가 이 값들을
     * 틀리게 바꿔도 게임에서는 열리지만 안드로이드(libpng)는 거부한다. 조각을 다시 모아 IDAT 를 풀었다 다시 묶고 검사값을 새로 쓴다.
     * 고칠 수 없으면 null.
     */
    fun repairPng(png: ByteArray): ByteArray? {
        try {
            if (png.size < 8 || png[1] != 'P'.code.toByte() || png[2] != 'N'.code.toByte() || png[3] != 'G'.code.toByte()) return null
            fun int(o: Int) = ((png[o].toInt() and 0xFF) shl 24) or ((png[o + 1].toInt() and 0xFF) shl 16) or
                ((png[o + 2].toInt() and 0xFF) shl 8) or (png[o + 3].toInt() and 0xFF)
            val chunks = ArrayList<Pair<String, ByteArray>>()
            val idat = ByteArrayOutputStream()
            var p = 8
            while (p + 8 <= png.size) {
                val len = int(p)
                if (len < 0 || p + 8 + len > png.size) break
                val type = String(png, p + 4, 4, Charsets.ISO_8859_1)
                val data = png.copyOfRange(p + 8, p + 8 + len)
                when (type) {
                    "IDAT" -> idat.write(data)
                    "IEND" -> {}
                    // 그림에 꼭 필요한 조각만 남긴다 (이상한 보조 조각이 문제를 일으키지 않게)
                    "IHDR", "PLTE", "tRNS" -> chunks += type to data
                }
                if (type == "IEND") break
                p += 12 + len
            }
            if (chunks.firstOrNull()?.first != "IHDR" || idat.size() < 2) return null
            // zlib 머리(2바이트)를 건너뛰고 deflate 만 푼다 (끝의 adler32 는 검사하지 않음)
            val z = idat.toByteArray()
            val raw = ByteArrayOutputStream()
            val inf = Inflater(true)
            try {
                inf.setInput(z, 2, z.size - 2)
                val buf = ByteArray(64 * 1024)
                while (!inf.finished()) {
                    val n = inf.inflate(buf)
                    if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break
                    raw.write(buf, 0, n)
                    if (raw.size() > 64 * 1024 * 1024) return null
                }
            } finally {
                inf.end()
            }
            val def = java.util.zip.Deflater()
            val packed = ByteArrayOutputStream()
            try {
                def.setInput(raw.toByteArray())
                def.finish()
                val buf = ByteArray(64 * 1024)
                while (!def.finished()) packed.write(buf, 0, def.deflate(buf))
            } finally {
                def.end()
            }
            val out = ByteArrayOutputStream()
            out.write(png, 0, 8)
            fun chunk(type: String, data: ByteArray) {
                val t = type.toByteArray(Charsets.ISO_8859_1)
                out.write(java.nio.ByteBuffer.allocate(4).putInt(data.size).array())
                out.write(t)
                out.write(data)
                val crc = java.util.zip.CRC32().apply { update(t); update(data) }
                out.write(java.nio.ByteBuffer.allocate(4).putInt(crc.value.toInt()).array())
            }
            for ((t, d) in chunks) chunk(t, d)
            chunk("IDAT", packed.toByteArray())
            chunk("IEND", ByteArray(0))
            return out.toByteArray()
        } catch (_: Throwable) {
            return null
        }
    }

    /** PNG 의 가로·세로 (IHDR). 그림을 풀지 않고 크기만 안다 */
    fun pngSize(png: ByteArray): Pair<Int, Int>? {
        if (png.size < 24 || png[1] != 'P'.code.toByte() || png[2] != 'N'.code.toByte()) return null
        fun int(o: Int) = ((png[o].toInt() and 0xFF) shl 24) or ((png[o + 1].toInt() and 0xFF) shl 16) or
            ((png[o + 2].toInt() and 0xFF) shl 8) or (png[o + 3].toInt() and 0xFF)
        return int(16) to int(20)
    }

    // ------------------------------------------------------------ zip 읽기

    private interface ZipSource {
        /** 목록에 보이는 파일 (폴더처럼 끝에 "/" 를 붙여 숨긴 것은 빠진다 — 마인크래프트의 목록과 같음) */
        fun names(): List<String>
        /**
         * 그 이름의 파일이 있는지. 목록에 없어도 "이름/" 으로 숨긴 파일이면 있다고 본다 — 자바 ZipFile.getEntry 와 같고,
         * 마인크래프트는 pack.mcmeta·그림을 이렇게 이름으로 바로 찾는다 (보호된 팩이 그 자리에 숨겨 둔다)
         */
        fun has(name: String): Boolean
        /** [has] 와 같은 방법으로 찾아 읽는다 */
        fun read(name: String, max: Long): ByteArray
        /**
         * [names] 로 찾은 파일을 읽는다 (글꼴 설정 — 마인크래프트는 목록에서 찾은 그 파일을 읽어서, 오버레이가 같은 이름을 숨겨 두어도 목록에 보이는 것을 쓴다).
         * 오버레이가 없으면 [read] 와 같다
         */
        fun readListed(name: String, max: Long): ByteArray = read(name, max)
        fun close()
        /** 목록을 읽다 생긴 이상한 점 (진단용) */
        val note: String? get() = null
        /** 곧 읽을 파일들을 미리 한꺼번에 받아 둔다 (부분 다운로드일 때만 의미 있음) */
        fun prefetch(names: Collection<String>) {}
        /** [readListed] 로 읽을 파일들을 미리 받아 둔다 */
        fun prefetchListed(names: Collection<String>) = prefetch(names)
        /** 받은 양·요청 수 (진단용) */
        val stats: String? get() = null
    }

    /** 전체를 받아 파일로 둔 zip */
    private class FullZip(private val file: File) : ZipSource {
        private val zip = ZipFile(file)
        override val note: String?
            get() = if (zip.size() > MAX_ZIP_ENTRIES) tr("zip 목록이 너무 길어 앞의 ${MAX_ZIP_ENTRIES}개만 읽음", "The zip directory is too long; read only the first $MAX_ZIP_ENTRIES entries") else null
        // 숨긴 파일("이름/")·폴더는 목록에서 뺀다 (부분 다운로드와 같게)
        override fun names(): List<String> = zip.entries().asSequence().take(MAX_ZIP_ENTRIES).map { it.name }.filter { !it.endsWith("/") }.toList()
        /** 자바 ZipFile 은 "이름" 이 없으면 "이름/" 을 찾아 준다. 안드로이드에서도 같게 굳이 한 번 더 */
        private fun entry(name: String) = zip.getEntry(name) ?: zip.getEntry("$name/")
        override fun has(name: String): Boolean = entry(name) != null
        override fun read(name: String, max: Long): ByteArray {
            val e = entry(name) ?: throw IOException(tr("없음: $name", "Missing: $name"))
            // 적힌 크기는 믿지 않고 읽으면서 max 로 제한
            return zip.getInputStream(e).use { input -> ByteArrayOutputStream().also { copyLimited(input, it, max) }.toByteArray() }
        }
        override fun close() {
            zip.close()
            file.delete()
        }

        companion object {
            /** 이미 열린 연결(전체 응답)에서 받아 파일로 저장 — 같은 팩을 두 번 받지 않게 */
            fun download(conn: HttpURLConnection, max: Long, to: File, net: PackNet): FullZip {
                try {
                    if (conn.responseCode !in 200..299) throw IOException(tr("리소스팩 다운로드 실패 (HTTP ${conn.responseCode})", "Resource pack download failed (HTTP ${conn.responseCode})"))
                    val len = conn.contentLengthLong
                    if (len > max) throw IOException(tr("리소스팩이 너무 큽니다 (${len / 1048576}MB)", "The resource pack is too large (${len / 1048576}MB)"))
                    to.parentFile?.mkdirs()
                    conn.inputStream.use { input -> to.outputStream().use { out -> copyLimited(input, out, max, net) } }
                } finally {
                    conn.disconnect()
                }
                return FullZip(to)
            }
        }
    }

    /** HTTP Range 로 필요한 부분만 받는 zip */
    private class RangedZip(private val url: String, val total: Long, private val net: PackNet) : ZipSource {
        /** [offset] 바로잡은 위치, [rawOffset] 목록에 적힌 위치 (바로잡은 곳에 파일이 없으면 이쪽을 시도) */
        private class Entry(val method: Int, val compSize: Long, val size: Long, val offset: Long, val rawOffset: Long = offset)

        private val entries = LinkedHashMap<String, Entry>()
        /** 목록에 "이름/" 로 숨긴 파일 ("/" 를 뗀 이름 → 항목). 이름으로 찾을 때만 쓴다 ([has]) */
        private val hidden = HashMap<String, Entry>()
        private fun entry(name: String): Entry? = entries[name] ?: hidden[name]
        private val fetched = java.util.concurrent.atomic.AtomicLong()
        private val requests = java.util.concurrent.atomic.AtomicInteger()
        /** 미리 받아 둔 구간 (시작 위치, 내용) */
        private val blocks = java.util.concurrent.CopyOnWriteArrayList<Pair<Long, ByteArray>>()

        override val stats: String get() = tr("요청 ${requests.get()}번, ${"%.1f".format(fetched.get() / 1048576.0)}MB", "${requests.get()} requests, ${"%.1f".format(fetched.get() / 1048576.0)}MB")

        /**
         * 파일마다 따로 요청하면 왕복 시간 × 수백 번이 걸린다. 팩 안에서 가까이 붙은 파일들은 한 요청으로 묶고(사이 간격 64KB 이하,
         * 한 묶음 4MB 이하), 묶음들을 동시에 6개씩 받는다. 실패한 묶음은 나중에 파일별로 다시 받는다.
         */
        override fun prefetch(names: Collection<String>) {
            val spans = names.mapNotNull { entry(it) }
                .map { it.offset to (it.offset + 30 + 1024 + it.compSize).coerceAtMost(total) }
                // 위치가 파일 밖인 항목은 미리 받지 않는다 (읽을 때 실패로 처리된다)
                .filter { (a, b) -> a >= 0 && a < b }
                .filter { (a, b) -> blocks.none { (s, d) -> a >= s && b <= s + d.size } }
                .sortedBy { it.first }
            if (spans.isEmpty()) return
            fun group(gap: Long): List<LongArray> {
                val groups = ArrayList<LongArray>()
                for ((a, b) in spans) {
                    val last = groups.lastOrNull()
                    if (last != null && a - last[1] <= gap && b - last[0] <= 4L * 1024 * 1024) last[1] = maxOf(last[1], b)
                    else groups += longArrayOf(a, b)
                }
                return groups
            }
            // 묶느라 사이의 필요 없는 부분까지 너무 많이 받게 되면(16MB 넘게) 간격을 줄여 거의 필요한 부분만 받는다
            val budget = 16L * 1024 * 1024
            var groups = group(64 * 1024)
            if (groups.sumOf { it[1] - it[0] } > budget) groups = group(4 * 1024)
            val pool = java.util.concurrent.Executors.newFixedThreadPool(minOf(6, groups.size))
            try {
                for (g in groups) pool.execute {
                    try {
                        blocks += g[0] to range(g[0], g[1] - 1)
                    } catch (_: Throwable) {
                    }
                }
            } finally {
                pool.shutdown()
                pool.awaitTermination(3, java.util.concurrent.TimeUnit.MINUTES)
            }
        }

        /** [from]~[to] 를 미리 받아 둔 구간에서 꺼내고, 없으면 새로 받는다 */
        /**
         * 받을 구간이 파일 안인지. 목록에 적힌 위치가 파일 밖이면(망가진 팩, 일부러 틀리게 적은 팩) 요청하지 않는다
         * — 그대로 두면 "받은 양"에 음수가 더해져 상한(MAX_RANGED_BYTES)이 풀린다.
         */
        private fun inside(from: Long, end: Long) {
            if (from < 0 || from > end) throw IOException(tr("zip 안의 위치가 파일 밖입니다", "Position outside the zip file"))
        }

        private fun bytes(from: Long, to: Long): ByteArray {
            val end = to.coerceAtMost(total - 1)
            inside(from, end)
            for ((s, d) in blocks) {
                if (from >= s && end < s + d.size) return d.copyOfRange((from - s).toInt(), (end - s + 1).toInt())
            }
            return range(from, end)
        }
        override var note: String? = null
        private var truncated = false

        override fun names(): List<String> = entries.keys.toList()
        override fun has(name: String): Boolean = entry(name) != null

        /** 목록을 하나도 못 읽음 */
        val empty: Boolean get() = entries.isEmpty()

        override fun read(name: String, max: Long): ByteArray {
            val e = entry(name) ?: throw IOException(tr("없음: $name", "Missing: $name"))
            // 압축 전 크기(e.size)는 보호된 팩이 틀리게 적기도 해서 보지 않는다 (풀 때 max 로 제한)
            if (e.compSize > max) throw IOException(tr("너무 큼: $name", "Too large: $name"))
            // 로컬 헤더(30바이트 + 이름 + extra) 뒤에 압축 데이터. extra 길이를 모르니 넉넉히 받는다
            var at = e.offset
            var head = bytes(at, at + 30 + 1024 + e.compSize - 1)
            if (u32(head, 0) != 0x04034b50L && e.rawOffset != e.offset) {
                at = e.rawOffset
                head = range(at, at + 30 + 1024 + e.compSize - 1)
            }
            if (u32(head, 0) != 0x04034b50L) throw IOException(tr("zip 형식이 이상합니다: $name", "Malformed zip: $name"))
            val start = 30 + u16(head, 26) + u16(head, 28)
            // 보호된 팩은 로컬 헤더에 큰 extra 를 넣기도 한다: 모자라면 정확한 길이로 다시 받는다
            if (start + e.compSize > head.size) head = bytes(at, at + start + e.compSize - 1)
            val data = head.copyOfRange(start, (start + e.compSize).toInt().coerceAtMost(head.size))
            return when (e.method) {
                0 -> data
                8 -> inflate(data, e.size, max)
                else -> throw IOException(tr("지원하지 않는 압축 방식 ${e.method}: $name", "Unsupported compression method ${e.method}: $name"))
            }
        }

        override fun close() {
            blocks.clear()
        }

        private fun range(from: Long, to: Long): ByteArray {
            val end = to.coerceAtMost(total - 1)
            inside(from, end)
            requests.incrementAndGet()
            if (fetched.addAndGet(end - from + 1) > MAX_RANGED_BYTES) throw IOException(tr("받을 양이 너무 많습니다", "Too much data to download"))
            val conn = open(url, "bytes=$from-$end", net)
            try {
                if (conn.responseCode != 206) throw IOException(tr("부분 다운로드 실패 (HTTP ${conn.responseCode})", "Partial download failed (HTTP ${conn.responseCode})"))
                return conn.inputStream.use { readLimited(it, end - from + 1, net) }
            } finally {
                conn.disconnect()
            }
        }

        /**
         * zip 끝(EOCD)과 목록을 읽어 항목 표를 만든다.
         * 자바(마인크래프트)처럼 목록의 실제 위치는 "끝 기록 위치 - 목록 크기"로 계산한다. 보호된 팩은 끝 기록의
         * 목록 위치(cdOffset)를 일부러 틀리게 적거나 앞에 다른 데이터를 붙이고, 가짜 끝 기록을 주석에 숨기기도 한다.
         * 자바는 cdOffset 을 무시하고 실제 위치와의 차이(delta)를 각 파일 위치에 더하므로 똑같이 한다.
         * 끝에서부터 끝 기록 후보를 찾아, 계산한 위치에 실제로 목록이 있는 것을 쓴다.
         */
        private fun readDirectory() {
            val tailLen = minOf(total, 66_000L)
            val tail = range(total - tailLen, total - 1)
            val tailStart = total - tailLen
            var lastDeclared = 0
            val tried = ArrayList<String>()
            for (eocd in tail.size - 22 downTo 0) {
                if (u32(tail, eocd) != 0x06054b50L) continue
                val declared = u16(tail, eocd + 10)
                val cdSize = u32(tail, eocd + 12)
                val cdOffset = u32(tail, eocd + 16)
                lastDeclared = declared
                if (cdOffset == 0xFFFFFFFFL || cdSize == 0xFFFFFFFFL) throw IOException(tr("ZIP64 는 부분 다운로드를 지원하지 않습니다", "ZIP64 is not supported with partial download"))
                val eocdAbs = tailStart + eocd
                // 실제 위치(자바 방식) → 안 되면 적힌 위치
                tried += tr("끝기록@$eocdAbs 목록크기 $cdSize 위치 $cdOffset", "EOCD@$eocdAbs dir size $cdSize offset $cdOffset")
                for (cdStart in listOf(eocdAbs - cdSize, cdOffset).distinct()) {
                    if (cdStart < 0 || cdStart + cdSize > eocdAbs || cdSize < 46) { tried += tr("  @$cdStart 범위 밖", "  @$cdStart out of range"); continue }
                    val cd = if (cdStart >= tailStart) {
                        tail.copyOfRange((cdStart - tailStart).toInt(), (cdStart - tailStart + cdSize).toInt())
                    } else {
                        // 목록 첫 부분만 먼저 확인해서 엉뚱한 곳을 몇 MB 씩 받지 않게
                        val sig = range(cdStart, cdStart + 3)
                        if (u32(sig, 0) != 0x02014b50L) { tried += tr("  @$cdStart 시작 ", "  @$cdStart starts with ") + sig.joinToString(" ") { "%02X".format(it) }; continue }
                        range(cdStart, cdStart + cdSize - 1)
                    }
                    if (u32(cd, 0) != 0x02014b50L) { tried += tr("  @$cdStart 시작 ", "  @$cdStart starts with ") + cd.take(4).joinToString(" ") { "%02X".format(it) }; continue }
                    val delta = cdStart - cdOffset
                    val parsed = parseDirectory(cd, delta)
                    if (parsed == 0) { tried += tr("  @$cdStart 항목 0개", "  @$cdStart 0 entries"); continue }
                    note = when {
                        parsed < declared -> tr("zip 목록 ${declared}개 중 ${parsed}개만 읽음 (보호된 팩일 수 있음)", "Read only ${parsed} of ${declared} zip entries (may be a protected pack)")
                        delta != 0L -> tr("보호된 팩: zip 목록 위치를 바로잡아 읽음", "Protected pack: read after correcting the zip directory offset")
                        else -> null
                    }
                    if (truncated) {
                        note = listOfNotNull(note, tr("zip 목록이 너무 길어 앞의 ${MAX_ZIP_ENTRIES}개만 읽음", "The zip directory is too long; read only the first $MAX_ZIP_ENTRIES")).joinToString("\n")
                    }
                    return
                }
            }
            if (lastDeclared > 0) {
                note = tr("zip 목록 ${lastDeclared}개 중 0개만 읽음 (보호된 팩일 수 있음)\n파일 크기 $total\n", "Read 0 of ${lastDeclared} zip entries (may be a protected pack)\nFile size $total\n") + tried.take(6).joinToString("\n")
                return
            }
            throw IOException(tr("zip 목록을 찾지 못했습니다", "Couldn't find the zip directory"))
        }

        /** 목록을 읽어 항목 표에 넣는다. 읽은 개수를 돌려준다 */
        private fun parseDirectory(cd: ByteArray, delta: Long): Int {
            entries.clear()
            hidden.clear()
            truncated = false
            var p = 0
            var parsed = 0
            while (p + 46 <= cd.size && u32(cd, p) == 0x02014b50L) {
                if (parsed >= MAX_ZIP_ENTRIES) {
                    truncated = true
                    break
                }
                val method = u16(cd, p + 10)
                val comp = u32(cd, p + 20)
                val size = u32(cd, p + 24)
                val nameLen = u16(cd, p + 28)
                val extraLen = u16(cd, p + 30)
                val commentLen = u16(cd, p + 32)
                val offset = u32(cd, p + 42)
                if (p + 46 + nameLen > cd.size) break
                val name = String(cd, p + 46, nameLen, Charsets.UTF_8)
                // 같은 이름이 여러 번 있으면 뒤의 것 (자바 ZipFile 과 같음). 끝이 "/" 면 폴더 또는 숨긴 파일
                val e = Entry(method, comp, size, offset + delta, offset)
                if (!name.endsWith("/")) entries[name] = e else hidden[name.dropLast(1)] = e
                p += 46 + nameLen + extraLen + commentLen
                parsed++
            }
            return parsed
        }

        companion object {
            /**
             * Range 를 지원하면 목록까지 읽은 RangedZip. 지원하지 않으면(서버가 전체를 보냄) 그 응답을 그대로
             * [maxFull] 까지 받아 FullZip 으로 (0 이면 받지 않고 실패).
             */
            fun open(url: String, maxFull: Long, fullFile: File, net: PackNet): ZipSource {
                val conn = open(url, "bytes=0-0", net)
                if (conn.responseCode == 206) {
                    // Content-Range: bytes 0-0/12345
                    val total = conn.getHeaderField("Content-Range")?.substringAfter('/')?.trim()?.toLongOrNull()
                    conn.disconnect()
                    if (total == null || total < 22) throw IOException(tr("리소스팩 파일이 이상합니다", "The resource pack file is malformed"))
                    return RangedZip(url, total, net).also { it.readDirectory() }
                }
                if (maxFull <= 0) {
                    conn.disconnect()
                    throw NoRangeException(tr("이 리소스팩 서버는 부분 다운로드를 지원하지 않습니다", "This resource pack server doesn't support partial downloads"))
                }
                return FullZip.download(conn, maxFull, fullFile, net)
            }
        }
    }

    /** 연결은 [net] 이 만든다 (처음 주소와 리디렉션한 주소마다 — 기본은 확인한 뒤 그 주소 그대로) */
    private fun open(url: String, range: String?, net: PackNet): HttpURLConnection {
        var u = url
        repeat(5) {
            @Suppress("DEPRECATION")
            val target = URL(u)
            val conn = net.open(target)
            conn.connectTimeout = 10_000
            conn.readTimeout = 20_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "Jamsuham-Android")
            if (range != null) conn.setRequestProperty("Range", range)
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc == null) throw IOException(tr("리소스팩 주소가 이동했지만 새 주소가 없습니다", "The resource pack URL redirected without a new location"))
                u = URL(URL(u), loc).toString()
                return@repeat
            }
            return conn
        }
        throw IOException(tr("리소스팩 주소가 너무 많이 이동했습니다", "The resource pack URL redirected too many times"))
    }

    /** [net] 에는 네트워크에서 받은 바이트만 알린다 (받아 둔 zip 파일에서 꺼낼 때는 기본값) */
    private fun copyLimited(input: InputStream, out: java.io.OutputStream, max: Long, net: PackNet = PackNet.OPEN) {
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (n > 0) net.received(n)
            total += n
            if (total > max) throw IOException(tr("리소스팩이 너무 큽니다", "The resource pack is too large"))
            out.write(buf, 0, n)
        }
    }

    private fun readLimited(input: InputStream, expected: Long, net: PackNet): ByteArray {
        val out = ByteArrayOutputStream(expected.toInt().coerceIn(0, 1 shl 20))
        copyLimited(input, out, expected + 1024, net)
        return out.toByteArray()
    }

    /**
     * deflate 풀기. 목록에 적힌 크기([size])는 참고만 한다: 보호된 팩은 이 값을 틀리게 적는데 자바(마인크래프트)는
     * 검사하지 않고 끝까지 푼다. 대신 [max] 를 넘으면 멈춘다 (압축 폭탄 방지).
     */
    private fun inflate(data: ByteArray, size: Long, max: Long): ByteArray {
        val inf = Inflater(true)
        try {
            inf.setInput(data)
            val out = ByteArrayOutputStream(size.toInt().coerceIn(1024, 1 shl 20))
            val buf = ByteArray(64 * 1024)
            while (!inf.finished()) {
                val n = inf.inflate(buf)
                if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break
                out.write(buf, 0, n)
                if (out.size() > max) throw IOException(tr("압축을 풀면 너무 큽니다", "Too large when decompressed"))
            }
            return out.toByteArray()
        } finally {
            inf.end()
        }
    }

    private fun u16(b: ByteArray, o: Int) = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)
    private fun u32(b: ByteArray, o: Int): Long = (u16(b, o).toLong()) or (u16(b, o + 2).toLong() shl 16)
}
