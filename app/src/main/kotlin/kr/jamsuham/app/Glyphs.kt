package kr.jamsuham.app

import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.net.ConnectivityManager
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.DynamicDrawableSpan
import android.text.style.ForegroundColorSpan
import android.text.style.ImageSpan
import android.text.style.ReplacementSpan
import android.text.style.StyleSpan
import android.util.LruCache
import kr.jamsuham.core.cloud.Wire
import kr.jamsuham.core.pack.GlyphRuns
import kr.jamsuham.core.pack.PackFonts
import kr.jamsuham.core.text.ChatSpan
import kr.jamsuham.core.text.ChatText
import kr.jamsuham.core.window.Cell
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * 서버 리소스팩의 "그림 글자"(칭호·아이콘 글자)를 채팅에 그림으로 그린다.
 *
 * 서버가 리소스팩을 보내라고 하면([load]) 백그라운드에서 그 팩의 글꼴 설정·그림만 받아(core 의 PackFonts)
 * 서버별로 보관하고, 화면은 [append] 로 채팅 조각을 글자 + 그림으로 만든다. 팩이 없거나 아직 못 받았으면 지금처럼 숨긴다.
 */
object Glyphs {
    /** Range 를 지원하지 않는 팩을 통째로 받을 상한 */
    private const val MAX_FULL_BYTES = 150L * 1024 * 1024

    // 그림은 서버가 준 것이다: 작은 파일이 풀면 수십 MB 가 되므로 풀어 둔 크기로 센다 (4096×4096 한 장 = 64MB)
    private const val SHEET_CACHE_BYTES = 64 * 1024 * 1024
    private const val CELL_CACHE_BYTES = 24 * 1024 * 1024
    private const val RUN_CACHE_BYTES = 8 * 1024 * 1024
    /** 서버 창 하나에 드는 그림 칸의 합계 한도이기도 하다 ([WindowPaint]) */
    const val TILE_CACHE_BYTES = 64 * 1024 * 1024
    /** 글자 한 칸의 화소 수 상한 (2048×2048). 이보다 크면 그리지 않는다 — 큰 그림 한 장을 글자 하나로 쓰는 것은 칭호·아이콘이 아니다 */
    private const val MAX_CELL_PIXELS = 2048L * 2048

    /** 메모리에 올려 둔 팩들의 합계 한도 (팩 하나하나의 한도는 PackFonts) */
    private val budget = kr.jamsuham.core.pack.PackBudget()

    /** 받는 데 계속 실패하는 팩을 되풀이해 받으러 가지 않게 (앱이 켜져 있는 동안) */
    private val attempts = kr.jamsuham.core.pack.PackAttempts()

    private val loader = Executors.newSingleThreadExecutor { r -> Thread(r, "jamsuham-glyphs").apply { isDaemon = true } }

    /** 팩 주소 → 읽은 그림 글자 (같은 팩을 쓰는 서버끼리 같이 씀) */
    private val loaded = ConcurrentHashMap<String, PackFonts.FontSet>()
    /** 받는 중인 팩 → 끝나면 부를 콜백들 (받는 사이 재접속해도 결과를 놓치지 않게, 메인 스레드에서만 다룸) */
    private val waiting = HashMap<String, MutableList<(PackFonts.FontSet?, String?) -> Unit>>()

    /** 이미 읽어 둔 팩 (없으면 null) */
    fun cached(url: String): PackFonts.FontSet? = loaded[url]

    /**
     * 리소스팩 [url] 의 그림 글자를 읽기 시작한다. 끝나면 [done] 을 메인 스레드에서 부른다 (실패하면 null, 이유).
     * 같은 팩은 한 번만 받는다. 메인 스레드에서 부른다.
     */
    fun load(context: Context, url: String, hash: String, wifiOnly: Boolean, done: (PackFonts.FontSet?, String?) -> Unit) {
        loaded[url]?.let { done(it, null); return }
        waiting[url]?.let { it.add(done); return }
        // 받는 데 계속 실패한 팩은 한동안 다시 받으러 가지 않는다 (서버가 같은 팩을 되풀이해 보내도 그때마다 데이터를 쓰지 않게)
        if (!attempts.mayTry(url, android.os.SystemClock.elapsedRealtime())) {
            done(null, tr("이 팩은 여러 번 받지 못해 잠시 뒤에 다시 시도합니다", "This pack failed to load several times, so it will be retried later"))
            return
        }
        waiting[url] = mutableListOf(done)
        val app = context.applicationContext
        val metered = (app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered
        // 모바일 데이터(요금제)에서 '와이파이에서만' 이면 필요한 부분만 받고, 통째로 받아야 하는 팩은 받지 않는다
        val maxFull = if (wifiOnly && metered) 0L else MAX_FULL_BYTES
        loader.execute {
            // 받는 것까지 됐는지 (그 뒤의 메모리 한도 거절은 받기 실패로 세지 않는다 — 다시 읽어도 기기에 받아 둔 것을 읽을 뿐이다)
            var fetched = false
            val result = try {
                val set = PackFonts.load(url, hash, File(app.filesDir, "packfonts"), maxFull, SessionHub.log)
                fetched = true
                attempts.succeeded(url)
                synchronized(budget) {
                    if (!budget.admit(url, set)) {
                        throw java.io.IOException(tr("올려 둔 리소스팩 그림 글자가 너무 많아 이 팩은 올리지 않았습니다", "Too many resource pack glyphs are already loaded, so this pack was skipped"))
                    }
                    loaded[url] = set
                }
                set to null
            } catch (t: Throwable) {
                // '와이파이에서만'이라 건너뛴 것은 받으려다 실패한 것이 아니다 (와이파이에 연결되면 바로 받아야 한다)
                val skipped = maxFull == 0L && t is PackFonts.NoRangeException
                if (!fetched && !skipped) attempts.failed(url, android.os.SystemClock.elapsedRealtime())
                val why = if (maxFull == 0L && t is PackFonts.NoRangeException) {
                    tr("이 서버의 리소스팩은 통째로 받아야 해서 와이파이에 연결되면 받습니다", "This server's resource pack must be downloaded whole, so it will download on Wi-Fi")
                } else {
                    t.message ?: t.javaClass.simpleName
                }
                null to why
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                for (cb in waiting.remove(url).orEmpty()) cb(result.first, result.second)
            }
        }
    }

    /** 메모리에 올린 그림 글자를 모두 내린다 (앱이 뒤로 갔을 때). 기기의 파일은 그대로라 다시 열면 빠르게 읽는다 */
    fun releaseMemory() {
        synchronized(budget) {
            loaded.clear()
            budget.clear()
        }
        bitmaps.evictAll()
        cells.evictAll()
        runImages.evictAll()
        measured.evictAll()
        tiles.evictAll()
        noCell.clear()
        // 다시 읽은 팩은 번호가 새로 붙는다 — 예전 번호로 적어 둔 것은 쓸모가 없다
        broken.clear()
    }

    /** 지금 쓰는 팩([inUse]: 주소, SHA-1)만 남기고 예전 서버의 팩 파일을 지운다 (백그라운드에서) */
    fun pruneCache(context: Context, inUse: List<Pair<String, String>>) {
        if (inUse.isEmpty()) return
        val dir = File(context.applicationContext.filesDir, "packfonts")
        val keep = inUse.map { (u, h) -> u to h.ifBlank { null } }
        loader.execute {
            try {
                val freed = PackFonts.pruneCache(dir, keep)
                if (freed > 0) SessionHub.log.i("예전 리소스팩 그림 글자 ${freed / 1024}KB 를 지웠습니다")
            } catch (_: Throwable) {
            }
        }
    }

    /** 받아 둔 리소스팩 그림 글자 용량 (바이트) */
    fun cacheBytes(context: Context): Long =
        File(context.filesDir, "packfonts").walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /** 받아 둔 그림 글자를 지운다 (지금 접속 중인 서버는 다음 접속 때 다시 받음) */
    fun clearCache(context: Context) {
        synchronized(budget) {
            loaded.clear()
            budget.clear()
        }
        broken.clear()
        missing.clear()
        bitmaps.evictAll()
        cells.evictAll()
        runImages.evictAll()
        measured.evictAll()
        tiles.evictAll()
        noCell.clear()
        File(context.filesDir, "packfonts").deleteRecursively()
    }

    // ------------------------------------------------------------ 그리기

    /** 그림 파일 → 풀어 둔 비트맵 (메모리를 너무 쓰지 않게 풀어 둔 크기의 합으로 제한) */
    private val bitmaps = object : LruCache<String, Bitmap>(SHEET_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount.coerceAtLeast(1)
    }
    /** 채팅에 나왔는데 팩에서 못 찾은 그림 글자 ("글꼴 U+XXXX", 진단용, 최대 50개) */
    val missing: MutableSet<String> = java.util.Collections.synchronizedSet(LinkedHashSet())

    private fun miss(font: String?, cp: Int) {
        if (missing.size < 50) missing.add("${font ?: PackFonts.DEFAULT_FONT} U+%04X".format(cp))
    }

    /** 고쳐도 읽지 못한 그림의 보관 열쇠 (매번 다시 시도하지 않게) */
    private val broken: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())

    /** 읽지 못한 그림의 경로들 (상태 탭에 보여 줌). 같은 그림이 팩을 다시 읽을 때마다 새 열쇠로 들어가므로 경로로 추린다 */
    val brokenImages: List<String> get() = synchronized(broken) { broken.map { it.substringAfter('|') }.distinct() }

    /** "그림|열|행" → 잘라 낸 글자 비트맵 (오른쪽 빈 칸은 잘라 냄, 바닐라와 같음) */
    private val cells = object : LruCache<String, Bitmap>(CELL_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount.coerceAtLeast(1)
    }
    /** 겹쳐 그린 묶음 한 장 ([GlyphRuns], 앱 2.8.2): 열쇠 = 묶음의 그림·자리·색 (열쇠 글자도 크기에 센다 — 긴 묶음은 열쇠가 길다) */
    private class RunImage(val bitmap: Bitmap, val left: Double, val right: Double, val top: Double, val bottom: Double)
    private val runImages = object : LruCache<String, RunImage>(RUN_CACHE_BYTES) {
        override fun sizeOf(key: String, value: RunImage): Int = (value.bitmap.allocationByteCount + key.length * 2).coerceAtLeast(1)
    }

    /** 그릴 것이 없다고 판단한 칸 (전부 투명하거나 너무 큼) — 매번 다시 살펴보지 않게 */
    private val noCell: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())

    private fun skipCell(key: String): Bitmap? {
        synchronized(noCell) {
            if (noCell.size >= 4096) noCell.clear()
            noCell.add(key)
        }
        return null
    }

    private val solids = java.util.WeakHashMap<Bitmap, Boolean>()

    /** 보이는 픽셀이 75% 이상인 꽉 찬 그림인지 (긴 칭호는 글자 사이가 비어 있어서 아님) */
    private fun isSolid(bmp: Bitmap): Boolean = synchronized(solids) {
        solids.getOrPut(bmp) {
            val w = bmp.width
            val h = bmp.height
            if (w * h == 0) return@getOrPut false
            val px = IntArray(w * h)
            bmp.getPixels(px, 0, w, 0, 0, w, h)
            px.count { (it ushr 24) >= 128 } >= w * h * 0.75
        }
    }

    /** (글자 비트맵, 칠할 색) → "한 가지 색으로 꽉 찬 띠"인지 (공지 배경 조각, 한 번만 계산) */
    private val flatBars = java.util.WeakHashMap<Bitmap, HashMap<Int, Boolean>>()

    /**
     * 가로가 세로보다 길고, **실제로 그려질 색**(글자 색을 곱한 뒤)이 대부분 한 가지 색으로 꽉 찬 사각형이면 배경 띠 조각으로 본다.
     * 원본은 여러 색이어도 서버가 검은색으로 칠하면 검은 막대가 되므로 곱한 뒤의 색으로 판단한다.
     * (칭호·아이콘은 글자 모양·여러 색이 있어서 해당하지 않음)
     */
    private fun isFlatBar(bmp: Bitmap, tint: Int?): Boolean = synchronized(flatBars) {
        val key = tint ?: -1
        flatBars.getOrPut(bmp) { HashMap() }.getOrPut(key) {
            val w = bmp.width
            val h = bmp.height
            if (w < h * 2 || w * h == 0) return@getOrPut false
            val px = IntArray(w * h)
            bmp.getPixels(px, 0, w, 0, 0, w, h)
            val tr = if (tint == null) 255 else (tint shr 16) and 0xFF
            val tg = if (tint == null) 255 else (tint shr 8) and 0xFF
            val tb = if (tint == null) 255 else tint and 0xFF
            var opaque = 0
            val counts = HashMap<Int, Int>()
            var fullRows = 0
            for (y in 0 until h) {
                var rowOpaque = 0
                for (x in 0 until w) {
                    val c = px[y * w + x]
                    if ((c ushr 24) < 128) continue
                    opaque++
                    rowOpaque++
                    // 글자 색을 곱한 실제 색, 비슷한 색은 같은 색으로 (채널당 상위 3비트)
                    val r = (((c shr 16) and 0xFF) * tr / 255) and 0xE0
                    val g = (((c shr 8) and 0xFF) * tg / 255) and 0xE0
                    val b = ((c and 0xFF) * tb / 255) and 0xE0
                    val q = (r shl 16) or (g shl 8) or b
                    counts[q] = (counts[q] ?: 0) + 1
                }
                if (rowOpaque >= w * 0.8) fullRows++
            }
            if (opaque == 0) return@getOrPut true
            val top = counts.values.maxOrNull() ?: 0
            // 거의 빈틈 없이 꽉 찬 사각형(80% 이상)이고 그 90% 이상이 한 색일 때만 배경 띠 (글자 칭호는 글자 사이가 비어 있음)
            top >= opaque * 0.9 && opaque >= w * h * 0.8 && fullRows >= h * 0.6
        }
    }

    /** 그림을 푼다. 풀기 전에 가로세로를 먼저 보고, 터무니없이 큰 그림(풀면 수백 MB)은 풀지 않는다 — 서버가 준 그림이다 */
    private fun decode(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        // 크기를 못 읽은 그림(-1)은 아래에서 어차피 풀리지 않는다
        if (bounds.outWidth > 0 && bounds.outHeight > 0 && !PackFonts.imageSizeOk(bounds.outWidth, bounds.outHeight)) return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inScaled = false })
    }

    private fun cell(set: PackFonts.FontSet, g: PackFonts.Glyph): Bitmap? {
        // 보관 열쇠에는 팩 번호가 들어간다: 경로만 쓰면 다른 서버의 팩에 같은 경로의 그림이 있을 때 남의 그림이 나온다
        val sheetKey = set.imageKey(g.image)
        val key = "$sheetKey|${g.col}|${g.row}"
        cells.get(key)?.let { return it }
        if (key in noCell) return null
        return try {
            cut(set, g, key, sheetKey)
        } catch (_: OutOfMemoryError) {
            // 메모리가 모자라면 이 그림은 다시 시도하지 않는다 (앱이 꺼지는 것보다 그림 하나가 안 보이는 편이 낫다)
            markBroken(sheetKey)
            null
        }
    }

    private fun markBroken(sheetKey: String) {
        synchronized(broken) {
            if (broken.size >= 4096) broken.clear()
            broken.add(sheetKey)
        }
    }

    /** [cell] 의 실제 일: 그림을 풀고 그 글자의 칸을 잘라 낸다 */
    private fun cut(set: PackFonts.FontSet, g: PackFonts.Glyph, key: String, sheetKey: String): Bitmap? {
        val sheet = sheet(set, g, sheetKey) ?: return null
        val r = cellRect(sheet, g) ?: return skipCell(key)
        val w = trimWidth(sheet, r)
        if (w <= 0) return skipCell(key)
        return Bitmap.createBitmap(sheet, r.left, r.top, w, r.height()).also { cells.put(key, it) }
    }

    /** 그 글자의 그림 파일을 푼 것. 읽지 못하면 null */
    private fun sheet(set: PackFonts.FontSet, g: PackFonts.Glyph, sheetKey: String): Bitmap? {
        bitmaps.get(sheetKey)?.let { return it }
        if (sheetKey in broken) return null
        val bytes = set.images[g.image] ?: return null
        // 보호된 팩은 PNG 검사값을 망가뜨려 둔다: 안드로이드가 못 읽으면 고쳐서 다시 읽는다
        val bmp = decode(bytes) ?: PackFonts.repairPng(bytes)?.let { decode(it) }
        if (bmp == null) {
            markBroken(sheetKey)
            return null
        }
        return bmp.also { bitmaps.put(sheetKey, it) }
    }

    /** 글자의 칸이 그림의 어디인지. 너무 크거나 그림 밖이면 null */
    private fun cellRect(sheet: Bitmap, g: PackFonts.Glyph): Rect? {
        val cw = sheet.width / g.cols
        val ch = sheet.height / g.rows
        val x0 = g.col * cw
        val y0 = g.row * ch
        return if (cw > 0 && ch > 0 && cw.toLong() * ch <= MAX_CELL_PIXELS && x0 + cw <= sheet.width && y0 + ch <= sheet.height) Rect(x0, y0, x0 + cw, y0 + ch) else null
    }

    /** 칸에서 오른쪽 끝의 투명한 열을 뺀 폭 (글자 폭) */
    private fun trimWidth(sheet: Bitmap, r: Rect): Int {
        val column = IntArray(r.height())
        var w = r.width()
        while (w > 0) {
            sheet.getPixels(column, 0, 1, r.left + w - 1, r.top, 1, column.size)
            if (column.any { it ushr 24 != 0 }) break
            w--
        }
        return w
    }

    // ------------------------------------------------------------ 서버 창 ([WindowView] 의 그리는 스레드가 부른다)

    /** 잰 칸: "그림|열|행" → 크기 */
    private val measured = LruCache<String, Cell>(8192)
    /** 창에 그릴 칸: "그림|열|행|진하기" → 그림 */
    private val tiles = object : LruCache<String, Bitmap>(TILE_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount.coerceAtLeast(1)
    }

    /** 서버 창의 그림 칸의 크기. 채팅과 달리 모두 투명한 칸도 알려 준다 — 보이지 않아도 자리는 차지한다. 읽지 못하는 그림이면 null */
    fun windowCell(set: PackFonts.FontSet, g: PackFonts.Glyph): Cell? {
        val sheetKey = set.imageKey(g.image)
        val key = "$sheetKey|${g.col}|${g.row}"
        measured.get(key)?.let { return it }
        val sheet = sheet(set, g, sheetKey) ?: return null
        val r = cellRect(sheet, g) ?: return null
        return Cell(r.width(), r.height(), trimWidth(sheet, r)).also { measured.put(key, it) }
    }

    /** 그 칸의 그림 (투명한 열은 빼고). [alpha] = 칠할 때 곱할 진하기(0~255). 게임처럼 곱한 진하기가 0.1 이 안 되는 점은 지운다 — 누르는 자리로만 쓰는 거의 투명한 띠가 보이지 않게 */
    fun windowTile(set: PackFonts.FontSet, g: PackFonts.Glyph, alpha: Int): Bitmap? {
        val sheetKey = set.imageKey(g.image)
        val key = "$sheetKey|${g.col}|${g.row}|$alpha"
        tiles.get(key)?.let { return it }
        val c = windowCell(set, g)?.takeIf { it.trim > 0 } ?: return null
        val sheet = sheet(set, g, sheetKey) ?: return null
        val px = IntArray(c.trim * c.h)
        sheet.getPixels(px, 0, c.trim, g.col * c.w, g.row * c.h, c.trim, c.h)
        for (i in px.indices) if ((px[i] ushr 24) * alpha < 25.5 * 255) px[i] = 0
        return Bitmap.createBitmap(px, c.trim, c.h, Bitmap.Config.ARGB_8888).also { tiles.put(key, it) }
    }

    /**
     * 채팅 조각 하나를 [sb] 에 붙인다: 글자는 [color] 색(·굵게), 그림 글자는 그림으로.
     * [set] 이 없거나 그 글자의 그림이 없으면 그림 글자는 숨긴다(예전과 같음). [textPx] 글자 크기(px).
     * 빈 조각은 건너뛴다 (길이 0 구간에 서식을 걸면 안드로이드가 예외를 낸다).
     */
    /** 위치 열쇠: 조각 번호 · 글자 부분(0 = text, 1 = glyphs) · 그 안의 글자 위치 */
    private fun key(span: Int, part: Int, offset: Int): Long = GlyphRuns.key(span, part, offset)

    /**
     * 그 글자의 그림 (지정 글꼴에 없으면 개인 사용 영역 글자는 다른 글꼴에서. 그 글꼴이 빈칸으로 정한 글자는 남의 그림으로 바꾸지 않는다 —
     * 바꾸면 "1칸 띄우기" 자리에 엉뚱한 그림이 나온다, 앱 2.8.2)
     */
    private fun glyphOf(set: PackFonts.FontSet, font: String?, cp: Int): PackFonts.Glyph? = set.glyphFor(font, cp)

    /**
     * 한 줄을 그리는 계획: 배경으로 건너뛸 그림([backgroundMarks]) + 한 장으로 겹쳐 그릴 묶음([GlyphRuns.plan] — 점을 하나씩 찍어 만든 그림, 앱 2.8.2).
     * 줄마다 한 번 만들어 그 줄의 조각들을 [append] 할 때 넘긴다
     */
    class LinePlan(val skip: Set<Long>, val runs: GlyphRuns.Plan) {
        companion object {
            val EMPTY = LinePlan(emptySet(), GlyphRuns.Plan.EMPTY)
        }
    }

    fun plan(spans: List<ChatSpan>, set: PackFonts.FontSet?): LinePlan {
        if (set == null) return LinePlan.EMPTY
        return LinePlan(backgroundMarks(spans, set), GlyphRuns.plan(spans, set) { g -> runCell(set, g) })
    }

    /** 묶음을 놓을 때 쓰는 칸 크기 (자른 폭·칸 높이·긴 꽉 찬 띠 — [appendGlyph] 가 건너뛰는 것과 같음) */
    private fun runCell(set: PackFonts.FontSet, g: PackFonts.Glyph): GlyphRuns.Cell? {
        val bmp = cell(set, g) ?: return null
        return GlyphRuns.Cell(bmp.width, bmp.height, bmp.width > bmp.height * BACKGROUND_ASPECT && isSolid(bmp))
    }

    /**
     * 한 줄(조각들)에서 **배경으로 깔리는 그림 글자**의 위치를 찾는다.
     * 마인크래프트 서버는 배경 띠 그림 뒤에 "뒤로 당기는 빈칸"(space 공급자의 음수 가로 이동)을 넣어 그 위에 글자를 겹쳐 쓴다.
     * 채팅 앱은 겹쳐 그릴 수 없으므로, 큰 음수 빈칸 바로 앞에 이어진 그림들을 배경으로 보고 건너뛴다.
     * (-1~-2 같은 작은 음수는 글자 사이 좁히기라서 무시: 뒤로 당기는 거리가 앞 그림 폭의 절반 이상일 때만)
     */
    fun backgroundMarks(spans: List<ChatSpan>, set: PackFonts.FontSet?): Set<Long> {
        if (set == null) return emptySet()
        class E(val key: Long, val font: String?, val cp: Int)
        val seq = ArrayList<E>()
        spans.forEachIndexed { si, sp ->
            var i = 0
            while (i < sp.text.length) { val cp = sp.text.codePointAt(i); seq += E(key(si, 0, i), sp.font, cp); i += Character.charCount(cp) }
            val gl = sp.glyphs ?: ""
            i = 0
            while (i < gl.length) { val cp = gl.codePointAt(i); seq += E(key(si, 1, i), sp.font, cp); i += Character.charCount(cp) }
        }
        val marks = HashSet<Long>()
        var idx = 0
        while (idx < seq.size) {
            val adv = negativeAdvance(set, seq[idx].font, seq[idx].cp)
            if (adv == null) { idx++; continue }
            // 이어진 음수 빈칸들의 합 (예: -130, -66, -10, -8 → -214)
            var total = 0f
            var end = idx
            while (end < seq.size) {
                val a = negativeAdvance(set, seq[end].font, seq[end].cp) ?: break
                total += a
                end++
            }
            // 바로 앞에 이어진 (보이는) 그림 글자들
            var j = idx - 1
            var width = 0f
            val run = ArrayList<Long>()
            while (j >= 0) {
                val p = seq[j]
                val g = glyphOf(set, p.font, p.cp) ?: break
                if (g.height <= 0) break
                width += glyphAdvance(set, g)
                run += p.key
                j--
            }
            if (run.isNotEmpty() && -total >= width * 0.5f) marks += run
            idx = end
        }
        return marks
    }

    /**
     * 뒤로 당기는 빈칸이면 그 가로 이동(음수, 픽셀), 아니면 null.
     * ① space 공급자의 음수 이동 ② 높이가 음수인 그림 글자(예전 방식: 1×1 그림에 height -130 → 약 -130 이동)
     */
    private fun negativeAdvance(set: PackFonts.FontSet, font: String?, cp: Int): Float? {
        set.advance(font, cp)?.let { return if (it < 0) it else null }
        val g = glyphOf(set, font, cp) ?: return null
        if (g.height >= 0) return null
        val bmp = cell(set, g)
        val w = bmp?.width ?: 1
        val h = bmp?.height ?: 1
        return w * (g.height.toFloat() / h.coerceAtLeast(1))
    }

    /** 그림 글자의 마인크래프트 가로 이동(픽셀, 대략): 잘라 낸 폭을 글자 높이에 맞춘 값 + 1 */
    private fun glyphAdvance(set: PackFonts.FontSet, g: PackFonts.Glyph): Float {
        val bmp = cell(set, g) ?: return 0f
        return bmp.width * (g.height.toFloat() / bmp.height.coerceAtLeast(1)) + 1f
    }

    /**
     * 채팅 조각 하나를 [sb] 에 붙인다: 글자는 [color] 색(·굵게), 그림 글자는 그림으로.
     * [set] 이 없거나 그 글자의 그림이 없으면 그림 글자는 숨긴다(예전과 같음). [textPx] 글자 크기(px).
     * [plan] 은 그 줄의 [plan] 결과, [spanIndex] 는 이 조각의 줄 안 번호 (배경 그림 건너뛰기·겹쳐 그리기용).
     * 빈 조각은 건너뛴다 (길이 0 구간에 서식을 걸면 안드로이드가 예외를 낸다).
     */
    fun append(
        sb: SpannableStringBuilder, span: ChatSpan, color: Int, textPx: Float, set: PackFonts.FontSet?,
        tintColor: Int? = span.color, plan: LinePlan = LinePlan.EMPTY, spanIndex: Int = 0,
    ) {
        val skip = plan.skip
        val runs = plan.runs
        val text = span.text
        if (text.isNotEmpty()) {
            if (set == null || set.fonts[span.font ?: PackFonts.DEFAULT_FONT].isNullOrEmpty()) {
                appendText(sb, text, color, span.bold)
            } else {
                // 기본 글꼴의 한자 등을 리소스팩이 그림으로 바꾼 경우: 그 글자만 그림으로
                val run = StringBuilder()
                var i = 0
                val flush = { if (run.isNotEmpty()) { appendText(sb, run.toString(), color, span.bold); run.setLength(0) } }
                while (i < text.length) {
                    val cp = text.codePointAt(i)
                    val g = set.glyph(span.font, cp)
                    val k = key(spanIndex, 0, i)
                    if (k in runs.covered) {
                        // 겹쳐 그리는 묶음: 첫 글자 자리에 한 장
                        runs.runs[k]?.let { appendRun(sb, set, it, textPx, flush) }
                    } else if (k in skip) {
                        // 배경 그림: 건너뜀
                    } else if (g != null && appendGlyph(sb, set, g, textPx, tintColor, flush = flush)) {
                        // 그림으로 넣음
                    } else if (ChatText.isPrivateUse(cp)) {
                        // 그리지 못한 개인 사용 영역 글자는 앱 글꼴로 깨지므로 넣지 않는다
                    } else {
                        run.appendCodePoint(cp)
                    }
                    i += Character.charCount(cp)
                }
                if (run.isNotEmpty()) appendText(sb, run.toString(), color, span.bold)
            }
        }
        val glyphs = span.glyphs ?: return
        if (set == null) return
        var i = 0
        while (i < glyphs.length) {
            val cp = glyphs.codePointAt(i)
            val k = key(spanIndex, 1, i)
            if (k in runs.covered) {
                runs.runs[k]?.let { appendRun(sb, set, it, textPx) {} }
                if (glyphOf(set, span.font, cp) == null && set.advance(span.font, cp) == null) miss(span.font, cp)
            } else if (k !in skip) {
                // 지정된 글꼴에 없으면, 개인 사용 영역 글자는 팩의 다른 글꼴에서 찾는다 (서버가 글꼴 지정을 빼먹는 경우)
                val g = glyphOf(set, span.font, cp)
                if (g != null) appendGlyph(sb, set, g, textPx, tintColor, flush = {})
                else if (set.advance(span.font, cp) == null) miss(span.font, cp) // 빈칸 글자는 원래 그림이 없음
            }
            i += Character.charCount(cp)
        }
    }

    /** 진단 글의 글자 줄 한도 (넘으면 "… N개 더") — 점을 하나씩 찍어 그리는 그림은 한 줄에 수백 글자다 (예전 81줄에서는 뒤쪽 배지가 잘렸다. 웹과 같음) */
    private const val DESCRIBE_MAX = 2000
    /** 진단 글 끝의 줄 데이터 한도 (글자) */
    private const val DESCRIBE_DATA_MAX = 100_000

    /**
     * 진단용: 한 줄이 어떤 그림 글자·빈칸 글자로 이뤄졌는지 글로 정리한다 (채팅 줄을 길게 누르면 보임).
     * 배경 띠가 남거나 칭호가 사라질 때 원인을 찾는 데 쓴다.
     */
    fun describe(spans: List<ChatSpan>, set: PackFonts.FontSet?): String {
        if (set == null) return tr("이 서버의 리소스팩 그림 글자를 아직 불러오지 않았습니다", "Resource pack glyphs for this server aren't loaded yet")
        val skip = backgroundMarks(spans, set)
        val stacked = GlyphRuns.plan(spans, set) { g -> runCell(set, g) }.covered
        val sb = StringBuilder()
        var lines = 0
        var more = 0
        fun put(line: String) {
            if (lines < DESCRIBE_MAX) { sb.append(line).append('\n'); lines++ } else more++
        }
        spans.forEachIndexed { si, sp ->
            val color = sp.color?.let { "#%06X".format(it) } ?: "-"
            fun one(part: Int, off: Int, cp: Int) {
                if (lines >= DESCRIBE_MAX) {
                    if (glyphOf(set, sp.font, cp) != null || set.advance(sp.font, cp) != null || ChatText.isPrivateUse(cp)) more++
                    return
                }
                val font = sp.font ?: PackFonts.DEFAULT_FONT
                val g = glyphOf(set, sp.font, cp)
                val adv = set.advance(sp.font, cp)
                val neg = negativeAdvance(set, sp.font, cp)
                val what = when {
                    neg != null -> tr("뒤로 빈칸 ${"%.0f".format(neg)}", "back-space ${"%.0f".format(neg)}") + (if (g != null) " (h${g.height})" else "")
                    g != null -> {
                        val bmp = cell(set, g)
                        val size = bmp?.let { "${it.width}×${it.height}" } ?: tr("그림 못 읽음", "unreadable")
                        val flags = buildList {
                            if (key(si, part, off) in stacked) add(tr("겹쳐 그림", "stacked"))
                            else if (key(si, part, off) in skip) add(tr("배경(뒤 빈칸)", "background(space)"))
                            if (bmp != null && bmp.width > bmp.height * BACKGROUND_ASPECT && isSolid(bmp)) add(tr("긴 띠", "long bar"))
                            if (bmp != null && isFlatBar(bmp, sp.color?.takeIf { it != 0xFFFFFF })) add(tr("단색 띠", "flat bar"))
                        }
                        tr("그림 $size h${g.height}", "image $size h${g.height}") + (if (flags.isEmpty()) "" else " [" + flags.joinToString() + "]")
                    }
                    adv != null -> tr("빈칸 ${"%+.0f".format(adv)}", "space ${"%+.0f".format(adv)}")
                    ChatText.isPrivateUse(cp) -> tr("팩에 없음", "not in pack")
                    else -> return
                }
                put("#$si U+%04X $font $color → $what".format(cp))
            }
            var i = 0
            while (i < sp.text.length) { val cp = sp.text.codePointAt(i); one(0, i, cp); i += Character.charCount(cp) }
            val gl = sp.glyphs ?: ""
            i = 0
            while (i < gl.length) { val cp = gl.codePointAt(i); one(1, i, cp); i += Character.charCount(cp) }
            if (sp.text.isNotBlank()) put("#$si \"${sp.text.take(16)}\" $color")
        }
        if (lines == 0) return tr("이 줄에는 그림 글자가 없습니다", "No glyphs in this line")
        if (more > 0) sb.append(tr("… ${more}개 더", "… $more more")).append('\n')
        // 줄 데이터: 받은 조각 그대로 (웹의 진단 글과 같은 모양 — Wire 의 조각 JSON) — 복사해 보내면 같은 팩으로 똑같이 다시 만들어 볼 수 있다
        val data = Wire.text(ChatText(spans)).toString()
        sb.append(tr("줄 데이터: ", "Line data: ")).append(if (data.length > DESCRIBE_DATA_MAX) data.take(DESCRIBE_DATA_MAX) + "…" else data)
        return sb.toString()
    }

    /** [text] 전체를 화면용 글자로 (메뉴·인벤·접속자 목록용) */
    fun build(text: ChatText, colorOf: (ChatSpan) -> Int, textPx: Float, set: PackFonts.FontSet?): SpannableStringBuilder {
        val sb = SpannableStringBuilder()
        val plan = plan(text.spans, set)
        text.spans.forEachIndexed { i, s -> append(sb, s, colorOf(s), textPx, set, plan = plan, spanIndex = i) }
        return sb
    }

    fun appendText(sb: SpannableStringBuilder, s: String, color: Int, bold: Boolean) {
        if (s.isEmpty()) return
        val start = sb.length
        sb.append(s)
        sb.setSpan(ForegroundColorSpan(color), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (bold) sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    /** 배경 띠로 보고 빼는 가로세로 비율 (칭호·아이콘은 이보다 짧다) */
    private const val BACKGROUND_ASPECT = 5f

    /**
     * 그림 글자 하나를 붙인다. 못 그리면 false.
     * 가로로 아주 긴 그림(공지 배경 띠, 밑줄 등)이나 한 가지 색으로 꽉 찬 띠 조각은 마인크래프트에서 "뒤로 당기는 빈칸 글자"로 글자 밑에 겹쳐 깔리는데,
     * 채팅 앱은 겹쳐 그릴 수 없어서 긴 막대만 남는다 → 그리지 않고 건너뛴다 (true 를 돌려 글자로도 넣지 않음).
     */
    private fun appendGlyph(sb: SpannableStringBuilder, set: PackFonts.FontSet, g: PackFonts.Glyph, textPx: Float, tint: Int?, flush: () -> Unit): Boolean {
        // 높이가 0 이하인 그림 글자는 빈칸(뒤로 당기기) 용도라 그리지 않는다
        if (g.height <= 0) return true
        val bmp = cell(set, g) ?: return false
        // 배경 띠는 주로 backgroundMarks(뒤 빈칸)로 건너뛴다. 여기서는 빈칸 없이 오는 아주 긴 꽉 찬 띠만 예비로 건너뜀
        // (단색 띠 추정은 칭호까지 숨길 수 있어 쓰지 않음, 진단 창에만 표시)
        if (bmp.width > bmp.height * BACKGROUND_ASPECT && isSolid(bmp)) return true
        flush()
        // 바닐라 기본 글자 높이 8 = 글자 크기 정도. 너무 큰 그림은 줄 높이의 2.5배로 제한
        val targetH = (textPx * 0.95f * g.height / 8f).coerceIn(textPx * 0.4f, textPx * 2.5f)
        val scale = targetH / bmp.height
        val d = BitmapDrawable(Resources.getSystem(), bmp).apply {
            setFilterBitmap(false) // 픽셀 그림이 뭉개지지 않게
            setBounds(0, 0, (bmp.width * scale).toInt().coerceAtLeast(1), targetH.toInt().coerceAtLeast(1))
            // 바닐라처럼 글자 색을 곱한다 (흰색이면 그대로)
            if (tint != null && tint != 0xFFFFFF) colorFilter = PorterDuffColorFilter(0xFF000000.toInt() or tint, PorterDuff.Mode.MULTIPLY)
        }
        val start = sb.length
        sb.append('￼')
        sb.setSpan(ImageSpan(d, DynamicDrawableSpan.ALIGN_BASELINE), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return true
    }

    /**
     * 겹쳐 그리는 묶음([GlyphRuns.plan])을 한 장으로 붙인다 (앱 2.8.2 — 웹 3.9.2 의 compositeNode 와 같은 자리 맞춤).
     * 그림마다 그 조각의 글자 색을 곱해 합치고, 마인크래프트 단위의 자리를 화면 화소로 ([GlyphRuns.placement] × 글자 크기: 한 칸 = 글자 크기 × 0.95 / 8 —
     * 보통 글자 높이 8 = [appendGlyph] 와 같음, 높이·위아래 자리는 글자 크기의 2.5배까지), y 8 = 글자 기준선. 그린 것이 없으면 아무것도 붙이지 않는다
     */
    private fun appendRun(sb: SpannableStringBuilder, set: PackFonts.FontSet, lay: GlyphRuns.Layout, textPx: Float, flush: () -> Unit) {
        val img = runImage(set, lay) ?: return
        flush()
        val start = sb.length
        sb.append('￼')
        sb.setSpan(RunSpan(img, GlyphRuns.placement(img.left, img.right, img.top, img.bottom, lay.end), textPx), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun runImage(set: PackFonts.FontSet, lay: GlyphRuns.Layout): RunImage? {
        val key = "run|" + lay.parts.joinToString(";") { p ->
            "${set.imageKey(p.glyph.image)}|${p.glyph.col}|${p.glyph.row}|${p.tint ?: ""}|${p.x}|${p.top}|${p.scale}|${if (p.bold) 1 else 0}"
        }
        runImages.get(key)?.let { return it }
        return try {
            // 같은 칸·색은 한 번만 읽고 물들인다 (점 그림은 같은 글자를 여러 번 쓴다)
            val read = HashMap<String, IntArray>()
            val out = GlyphRuns.compose(lay, { p ->
                val bmp = cell(set, p.glyph)
                if (bmp == null || bmp.width != p.w || bmp.height != p.h) null
                else read.getOrPut("${set.imageKey(p.glyph.image)}|${p.glyph.col}|${p.glyph.row}|${p.tint ?: ""}") {
                    val px = IntArray(p.w * p.h)
                    bmp.getPixels(px, 0, p.w, 0, 0, p.w, p.h)
                    p.tint?.let { GlyphRuns.tint(px, it) } ?: px
                }
            }) ?: return null
            val bmp = Bitmap.createBitmap(out.argb, out.w, out.h, Bitmap.Config.ARGB_8888)
            RunImage(bmp, out.left, out.right, out.top, out.bottom).also { runImages.put(key, it) }
        } catch (_: OutOfMemoryError) {
            null // 메모리가 모자라면 이 묶음은 그리지 않는다 (앱이 꺼지는 것보다 낫다)
        }
    }

    /**
     * 겹쳐 그린 한 장 ([pl] 은 글자 크기 배수, [textPx] 를 곱해 화소로): 차지하는 폭은 묶음의 펜이 끝나는 곳까지,
     * 그림은 그린 범위(왼쪽이 펜 앞일 수도 — 뒤로 당긴 그림)에. 줄 높이는 그림이 글자보다 위아래로 나가는 만큼만 늘린다
     */
    private class RunSpan(private val img: RunImage, pl: GlyphRuns.Placement, textPx: Float) : ReplacementSpan() {
        private val pixel = Paint().apply { isFilterBitmap = false } // 픽셀 그림이 뭉개지지 않게
        private val left = pl.left * textPx
        private val right = left + (img.right - img.left) * pl.unit * textPx
        private val width = right + pl.right * textPx
        private val bottomPx = pl.drop * textPx
        private val topPx = bottomPx - pl.height * textPx

        override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
            if (fm != null) {
                val p = paint.fontMetricsInt
                val top = Math.floor(topPx).toInt()
                val bottom = Math.ceil(bottomPx).toInt()
                fm.ascent = minOf(p.ascent, top)
                fm.top = minOf(p.top, top)
                fm.descent = maxOf(p.descent, bottom)
                fm.bottom = maxOf(p.bottom, bottom)
            }
            return Math.round(width).toInt().coerceAtLeast(0)
        }

        override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
            val rect = RectF((x + left).toFloat(), (y + topPx).toFloat(), (x + right).toFloat(), (y + bottomPx).toFloat())
            canvas.drawBitmap(img.bitmap, null, rect, pixel)
        }
    }
}
