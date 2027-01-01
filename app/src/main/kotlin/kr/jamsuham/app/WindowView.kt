package kr.jamsuham.app

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Dialog
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.Window
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.ScrollView
import kr.jamsuham.core.pack.PackFonts
import kr.jamsuham.core.text.ChatText
import kr.jamsuham.core.window.Box
import kr.jamsuham.core.window.Placed
import kr.jamsuham.core.window.ServerWindow
import kr.jamsuham.core.window.WindowAim
import kr.jamsuham.core.window.WindowLayout
import kr.jamsuham.core.window.WindowPiece
import kr.jamsuham.core.window.WindowZoom
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/**
 * 서버 창(1.21.6+ 다이얼로그)을 게임 화면처럼 보여 주고 그 그림을 누르는 칸 (앱 2.14.0). 웹 window.js 와 같은 규칙이다 — 한쪽을 고치면 다른 쪽도:
 * 폭에 맞추고, 낮은 단추는 누르기 전에 먼저 키우고, 두 손가락·끌기·빈 곳 두 번으로 키우고 옮기고, 길게 누르면 설명, 누른 단추에는 잠깐 테두리.
 *
 * 그림 파일을 풀고 그리는 데 시간이 걸리고 서버는 창을 1초에 두 번도 다시 보내므로, 놓기와 그리기는 따로 도는 스레드 하나에서 가장 새 창만 한다.
 * 다 되면 누르는 자리와 그림을 함께 바꾼다([Shown]) — 보이는 것과 눌리는 것이 어긋나지 않게. [painted] = 그려 본 결과(null = 됨, 아니면 까닭), [press] = 누른 창과 번호
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class WindowView(ui: Ui, private val painted: (String?) -> Unit, private val press: (ServerWindow, Int) -> Unit) : View(ui.ctx) {
    private class Want(val win: ServerWindow, val set: PackFonts.FontSet?)
    /** 그릴 것 하나. [zoom] = 키워서 보고 있으면 그 자리 */
    private class Job(val win: ServerWindow, val set: PackFonts.FontSet, val room: WindowZoom.Size, val zoom: WindowZoom?)

    /** 보이는 창. [whole] = 모두 들어가는 크기로 그린 것, [sharp] = 키웠을 때 보이는 곳만 그 크기로 그린 것 (끄는 동안 그 밖은 [whole] 을 늘여 보인다) */
    private class Shown(val win: ServerWindow, val set: PackFonts.FontSet, val placed: Placed, val whole: Picture, val sharp: Picture?)
    private class Tip(val picture: Picture?, val text: StaticLayout?, val w: Double, val h: Double, val x: Double, val y: Double)
    private class At(val x: Double, val y: Double)

    /** 키워서 보고 있는지 ([전체 보기] 단추). 바뀔 때마다 부르고, 정하는 때에도 한 번 */
    var zoomed: (Boolean) -> Unit = {}
        set(v) {
            field = v
            v(zoom.z > 1)
        }

    private val density = resources.displayMetrics.density.toDouble()
    private val main = Handler(Looper.getMainLooper())
    private val queue = AtomicReference<Job?>()
    /** 마지막으로 그린 것 (그리는 스레드만 쓴다): 키우기만 했으면 놓기와 전체 그림은 다시 하지 않는다 */
    private var last: Shown? = null
    private var closed = false

    private var want: Want? = null
    private var shown: Shown? = null
    /** 한 칸의 크기(dp)와 배율 1 일 때 그림의 크기 */
    private var fit = 1.0
    private var size = WindowZoom.Size(0.0, 0.0)
    private var zoom = WindowZoom()
    private var glide: ValueAnimator? = null
    private var glideFrom = zoom
    /** 이 창을 기다리기 시작한 때 */
    private var askedAt = 0L
    /** 뜬 그림들(무엇을 보고 눌렀나)과, 그것들이 놓인 자리와 크기를 정하는 것 */
    private val seen = WindowAim<Shown>()
    private var spot: List<Any>? = null
    private var tip: Tip? = null
    private var mark: Box? = null

    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
    private val line = Paint().apply { style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val note = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFC8C8D0.toInt(); textSize = ui.dp(14) * ui.scale; textAlign = Paint.Align.CENTER }
    private val words = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = ui.dp(13) * ui.scale }
    private val rect = RectF()

    init {
        contentDescription = tr("서버가 보낸 창 그림 (글로 보려면 [목록으로])", "Picture of the server window (choose List for text)")
    }

    /** 다 그린 창이 있다 */
    val ready: Boolean get() = shown != null

    /** [win] 을 보여 준다. [set] = 팩의 그림 글자 (null = 아직 받는 중). 같은 창이 다시 온 것이면 키운 자리와 손가락은 그대로 */
    fun show(win: ServerWindow, set: PackFonts.FontSet?) {
        if (want?.win === win && want?.set === set) return
        if (want?.win?.id != win.id) {
            askedAt = SystemClock.uptimeMillis()
            main.postDelayed({ invalidate() }, NOTE_MS)
        }
        want = Want(win, set)
        paintAgain()
    }

    /** 다시 쓰지 않는다 */
    fun close() {
        closed = true
        queue.set(null)
        main.removeCallbacksAndMessages(null)
        shown?.let { it.whole.bitmap.recycle(); it.sharp?.bitmap?.recycle() }
        shown = null
        want = null
    }

    fun showAll() = zoomTo(1.0, 0.0, 0.0, false)

    // ------------------------------------------------------------ 그리는 스레드

    private fun paintAgain() {
        val w = want ?: return
        val job = Job(w.win, w.set ?: return, room(), closeUp().takeIf { shown?.win?.id == w.win.id })
        if (queue.getAndSet(job) == null) painter.execute { queue.getAndSet(null)?.let(::paint) }
    }

    private fun paint(job: Job) {
        var why: String? = null
        val out = try {
            make(job) { why = it }
        } catch (t: Throwable) { // 메모리가 모자라거나 생각하지 못한 창이어도 앱이 꺼지지 않게
            SessionHub.log.w("서버 창을 그리지 못했습니다", t)
            why = "big"
            null
        }
        main.post { if (!closed) receive(job, out, why) }
    }

    /** 놓고 그린다. 그릴 수 없으면 null 이고 까닭은 [fail] 로 */
    private fun make(job: Job, fail: (String) -> Unit): Shown? {
        val same = last?.takeIf { it.win === job.win && it.set === job.set }
        val placed = same?.placed ?: WindowLayout.place(job.win, job.set) { Glyphs.windowCell(job.set, it) }
        (placed.why ?: if (placed.pending.isNotEmpty()) "image" else WindowPaint.missing(job.set, placed.marks))?.let {
            fail(it)
            return null
        }
        val all = Cells.of(placed.box)
        val k = WindowZoom.fit(all.w, all.h, job.room.w, job.room.h) * density
        val n = WindowZoom.drawScale(k, all.w, all.h)
        val whole = same?.whole?.takeIf { it.n == n } ?: WindowPaint(job.set, all, n).draw(placed.marks)
        val sharp = job.zoom?.let { z ->
            val at = visible(all, z, job.room, k * z.z / density)
            WindowPaint(job.set, at, WindowZoom.drawScale(k * z.z, at.w, at.h)).draw(placed.marks)
        }
        return Shown(job.win, job.set, placed, whole, sharp).also { last = it }
    }

    /** 키운 그림에서 보이는 칸들 ([k] = 키운 뒤 한 칸의 크기) */
    private fun visible(all: Cells, z: WindowZoom, room: WindowZoom.Size, k: Double): Cells {
        val x0 = Math.floor(maxOf(0.0, -z.x / k)).toInt().coerceAtMost(all.w - 1)
        val y0 = Math.floor(maxOf(0.0, -z.y / k)).toInt().coerceAtMost(all.h - 1)
        val x1 = Math.ceil((room.w - z.x) / k).toInt().coerceIn(x0 + 1, all.w)
        val y1 = Math.ceil((room.h - z.y) / k).toInt().coerceIn(y0 + 1, all.h)
        return Cells(all.x0 + x0, all.y0 + y0, x1 - x0, y1 - y0)
    }

    private fun receive(job: Job, out: Shown?, why: String?) {
        if (out != null) {
            val old = shown
            if (old?.win?.id != out.win.id) {
                zoom = WindowZoom()
                glide?.cancel()
                lastTap = null
                tip = null
                mark = null
                main.removeCallbacks(hold)
                if (fingers > 0) held = true // 앞 창을 누르던 손가락은 떼었다가 다시 대야 한다
            }
            shown = out
            old?.sharp?.bitmap?.recycle()
            if (old != null && old.whole !== out.whole) old.whole.bitmap.recycle()
            refit()
            // 그리는 사이에 자리가 정해졌거나 다 키웠으면 그 크기로 한 번 더
            if (fingers == 0 && job.win === want?.win && (job.room != room() || job.zoom != closeUp())) paintAgain()
        }
        painted(why)
    }

    // ------------------------------------------------------------ 자리와 크기 (dp)

    /** 그림을 놓을 수 있는 자리. 아직 화면에 놓이지 않았으면 화면 크기로 어림한다 */
    private fun room(): WindowZoom.Size {
        val screen = resources.displayMetrics
        return if (width > 0 && height > 0) WindowZoom.Size(width / density, height / density) else WindowZoom.Size(screen.widthPixels / density, screen.heightPixels / density * 0.7)
    }

    /** 키워서 보고 있으면 그 자리 */
    private fun closeUp() = zoom.takeIf { it.z > 1 }

    private fun refit() {
        val s = shown ?: return
        val all = s.whole.at
        val room = room()
        val was = size.w
        fit = WindowZoom.fit(all.w, all.h, room.w, room.h)
        size = WindowZoom.Size(all.w * fit, all.h * fit)
        if (was > 0 && was != size.w) zoom = WindowZoom(zoom.z, zoom.x * size.w / was, zoom.y * size.w / was)
        moveTo(zoom.inside(size, room))
        val now = listOf(s.win.id, all, room)
        if (now != spot) {
            spot = now
            seen.clear()
            aimed = null
        }
        seen.show(s, SystemClock.uptimeMillis())
    }

    private fun moveTo(z: WindowZoom) {
        zoom = z
        zoomed(z.z > 1)
        invalidate()
    }

    private fun zoomTo(z: Double, x: Double, y: Double, center: Boolean) {
        glide?.cancel()
        glideFrom = zoom
        tip = null
        moveTo(zoom.to(z, x, y, size, room(), center))
        glide = ValueAnimator.ofFloat(0f, 1f).setDuration(150).apply {
            interpolator = DecelerateInterpolator()
            addUpdateListener { invalidate() }
            start()
        }
        paintAgain()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        refit()
        paintAgain()
    }

    /** 화면의 자리 → 칸 */
    private fun cellX(s: Shown, x: Double) = (s.whole.at.x0 + (x - zoom.x) / (fit * zoom.z)).toFloat()
    private fun cellY(s: Shown, y: Double) = (s.whole.at.y0 + (y - zoom.y) / (fit * zoom.z)).toFloat()

    // ------------------------------------------------------------ 화면에

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(BACK)
        val s = shown
        val waiting = s == null || s.win.id != want?.win?.id
        if (waiting && SystemClock.uptimeMillis() - askedAt >= NOTE_MS) {
            canvas.drawText(tr("창 그림을 받는 중…", "Downloading the window…"), width / 2f, height / 2f, note)
            return
        }
        if (s == null) return
        var z = zoom
        glide?.takeIf { it.isRunning }?.let {
            fun mix(a: Double, b: Double) = a + (b - a) * it.animatedFraction
            z = WindowZoom(mix(glideFrom.z, zoom.z), mix(glideFrom.x, zoom.x), mix(glideFrom.y, zoom.y))
        }
        // 키우지 않았으면 화소에 딱 맞게 (반 화소 어긋나면 전체가 흐려진다)
        fun px(v: Double) = (v * density).let { if (z.z == 1.0) Math.round(it).toDouble() else it }
        val left = px(z.x)
        val top = px(z.y)
        val k = fit * z.z * density
        val all = s.whole.at
        fun put(x0: Float, y0: Float, x1: Float, y1: Float) =
            rect.set((left + (x0 - all.x0) * k).toFloat(), (top + (y0 - all.y0) * k).toFloat(), (left + (x1 - all.x0) * k).toFloat(), (top + (y1 - all.y0) * k).toFloat())
        for (p in listOfNotNull(s.whole, s.sharp)) {
            put(p.at.x0.toFloat(), p.at.y0.toFloat(), (p.at.x0 + p.at.w).toFloat(), (p.at.y0 + p.at.h).toFloat())
            canvas.drawBitmap(p.bitmap, null, rect, smooth)
        }
        mark?.let {
            put(it.x0, it.y0, it.x1, it.y1)
            for ((color, width) in listOf(Color.BLACK to 4, Color.WHITE to 2)) {
                line.color = color
                line.strokeWidth = (width * density).toFloat()
                canvas.drawRect(rect, line)
            }
        }
        tip?.let { drawTip(canvas, it) }
    }

    /** 설명 상자: 손가락이 가리지 않게 위에 (자리가 없으면 아래에) */
    private fun drawTip(canvas: Canvas, t: Tip) {
        val room = room()
        fun inside(at: Double, size: Double, space: Double) = maxOf(8.0, minOf(at, space - size - 8))
        val left = (inside(t.x - t.w / 2, t.w, room.w) * density).toFloat()
        val top = (inside(if (t.y - t.h - 28 >= 8) t.y - t.h - 28 else t.y + 28, t.h, room.h) * density).toFloat()
        fun box(pad: Double, color: Int) {
            val p = (pad * density).toFloat()
            fill.color = color
            rect.set(left + p, top + p, left + (t.w * density).toFloat() - p, top + (t.h * density).toFloat() - p)
            canvas.drawRoundRect(rect, (3 * density).toFloat(), (3 * density).toFloat(), fill)
        }
        box(0.0, 0xFF2C0A63.toInt())
        box(2.0, 0xFF100010.toInt())
        val (x, y) = (TIP_PAD * density).toFloat().let { left + it to top + it }
        t.picture?.let {
            rect.set(x, y, x + ((t.w - 2 * TIP_PAD) * density).toFloat(), y + ((t.h - 2 * TIP_PAD) * density).toFloat())
            canvas.drawBitmap(it.bitmap, null, rect, smooth)
        }
        t.text?.let {
            canvas.save()
            canvas.translate(x, y)
            it.draw(canvas)
            canvas.restore()
        }
    }

    // ------------------------------------------------------------ 설명

    /** 길게 눌렀다: 그 자리의 설명을 그려서 보인다 (다음에 닿을 때까지) */
    private val hold = Runnable {
        val s = shown ?: return@Runnable
        val at = grabbed.firstOrNull() ?: return@Runnable
        val lines = s.win.hovers[(s.placed.hoverAt(cellX(s, at.x), cellY(s, at.y)) ?: return@Runnable).hover]
        held = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        val id = touchId
        val room = room()
        val fit = fit
        painter.execute {
            val t = try {
                tipOf(s, lines, at, room, fit)
            } catch (_: OutOfMemoryError) {
                null
            }
            main.post { if (!closed && id == touchId && t != null) { tip = t; invalidate() } }
        }
    }

    private fun tipOf(s: Shown, lines: List<List<WindowPiece>>, at: At, room: WindowZoom.Size, fit: Double): Tip {
        val p = WindowLayout.placeLines(lines, s.win.styles, s.set, TIP_WIDTH) { Glyphs.windowCell(s.set, it) }
        if (p.why == null && p.pending.isEmpty() && WindowPaint.missing(s.set, p.marks) == null) {
            val c = Cells.of(p.box)
            val k = minOf(minOf(maxOf(fit, 1.5), 3.0), (room.w - 40) / c.w, (room.h - 40) / c.h)
            val picture = WindowPaint(s.set, c, WindowZoom.drawScale(k * density, c.w, c.h)).draw(p.marks)
            return Tip(picture, null, c.w * k + 2 * TIP_PAD, c.h * k + 2 * TIP_PAD, at.x, at.y)
        }
        // 그릴 수 없는 글자가 있으면 글로
        val text = windowText(lines)
        val max = ((room.w - 40) * density).toInt().coerceAtLeast(1)
        val w = Math.ceil(Layout.getDesiredWidth(text, words).toDouble()).toInt().coerceIn(1, max)
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, words, w).build()
        return Tip(null, layout, w / density + 2 * TIP_PAD, layout.height / density + 2 * TIP_PAD, at.x, at.y)
    }

    // ------------------------------------------------------------ 손가락

    /** 닿아 있는 손가락 수, 이번에 닿은 것의 번호(다시 닿으면 늦게 온 설명은 버린다) */
    private var fingers = 0
    private var touchId = 0
    private var moved = false
    private var held = false
    /** 지금 닿은 손가락이 보고 누른 그림. 떼는 사이에 창이 바뀌어도 이것에서 고른다 (엔진이 지금 창에서 같은 것을 찾고, 없으면 누르지 않는다) */
    private var aimed: Shown? = null
    /** 움직임의 시작: 그때의 손가락 자리(둘까지)와 그림의 자리 */
    private var grabbed: List<At> = emptyList()
    private var grabbedZoom = zoom
    private var lastTap: Pair<Long, At>? = null

    /** 손가락 자리 둘까지 ([gone] 번째는 떼는 중) */
    private fun points(e: MotionEvent, gone: Int = -1) = (0 until e.pointerCount).filter { it != gone }.take(2).map { At(e.getX(it) / density, e.getY(it) / density) }

    private fun apart(a: At, b: At) = Math.hypot(a.x - b.x, a.y - b.y)
    private fun middle(p: List<At>) = if (p.size > 1) At((p[0].x + p[1].x) / 2, (p[0].y + p[1].y) / 2) else p[0]

    private fun grab(p: List<At>) {
        grabbed = p
        grabbedZoom = zoom
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                fingers = 1
                touchId++
                moved = false
                held = false
                aimed = seen.pick(e.eventTime)
                tip = null
                invalidate()
                main.postDelayed(hold, HOLD_MS)
                grab(points(e))
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                fingers = e.pointerCount
                moved = true
                main.removeCallbacks(hold)
                grab(points(e))
            }
            MotionEvent.ACTION_MOVE -> drag(points(e))
            MotionEvent.ACTION_POINTER_UP -> {
                fingers = e.pointerCount - 1
                grab(points(e, e.actionIndex)) // 남은 손가락으로 이어서 끌기
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                fingers = 0
                main.removeCallbacks(hold)
                if (moved) paintAgain() // 바뀐 크기에 맞춰 또렷하게
                else if (!held && e.actionMasked == MotionEvent.ACTION_UP) tap(points(e)[0])
            }
        }
        return true
    }

    private fun drag(now: List<At>) {
        if (!moved) {
            if (apart(now[0], grabbed[0]) < SLOP) return
            moved = true
            main.removeCallbacks(hold)
            grab(now)
        }
        if (shown == null || held) return
        glide?.cancel()
        val room = room()
        val to = middle(now)
        val from = middle(grabbed)
        val z = if (now.size > 1 && grabbed.size > 1) grabbedZoom.to(grabbedZoom.z * apart(now[0], now[1]) / maxOf(1.0, apart(grabbed[0], grabbed[1])), from.x, from.y, size, room, false) else grabbedZoom
        moveTo(WindowZoom(z.z, z.x + to.x - from.x, z.y + to.y - from.y).inside(size, room))
    }

    /** 한 번 누르기: 작은 단추는 먼저 키우고, 빈 곳을 두 번 누르면 키우거나 되돌린다 */
    private fun tap(at: At) {
        val s = aimed ?: return // 막 뜬 창이거나, 누르고 있는 사이에 다른 창으로 바뀌었다
        val now = SystemClock.uptimeMillis()
        if (s.win.id != want?.win?.id) return // 다음 창을 그리는 중이다
        val hit = s.placed.pressAt(cellX(s, at.x), cellY(s, at.y))
        if (hit == null) {
            val before = lastTap
            lastTap = now to at
            if (before != null && now - before.first < DOUBLE_MS && apart(at, before.second) < 30) {
                lastTap = null
                zoomTo(if (zoom.z > 1) 1.0 else WindowZoom.TAP, at.x, at.y, false)
            }
            return
        }
        val b = s.placed.target(hit)
        if (WindowZoom.tooSmall(b.y1 - b.y0, fit, zoom.z)) {
            zoomTo(WindowZoom.TAP, at.x, at.y, true)
            seen.clear() // 습관처럼 이어서 두 번 눌렀을 때, 커진 그림에서 그 자리에 온 다른 단추가 눌리지 않게
            shown?.let { seen.show(it, now) }
            return
        }
        // 답(0.3~1초)이 오기 전에 눌렸다는 것을 알 수 있게 그 단추에 테두리를 잠깐
        mark = b
        invalidate()
        main.postDelayed({ if (mark === b) { mark = null; invalidate() } }, MARK_MS)
        press(s.win, hit.press)
    }

    private companion object {
        val painter = Executors.newSingleThreadExecutor { Thread(it, "jamsuham-window").apply { isDaemon = true } }
        const val BACK = 0xFF0F0F12.toInt()
        const val HOLD_MS = 450L
        const val DOUBLE_MS = 300L
        const val MARK_MS = 300L
        /** 이만큼 지나도 그림이 없으면 받는 중이라고 적는다 */
        const val NOTE_MS = 300L
        const val SLOP = 8.0
        /** 설명의 글을 접는 폭 (칸) */
        const val TIP_WIDTH = 320
        const val TIP_PAD = 8.0
    }
}

/** 설명을 글로 (그림 글자는 빼고) */
fun windowText(lines: List<List<WindowPiece>>): String =
    lines.joinToString("\n") { l -> l.joinToString("") { it.text } }.replace(Regex("[\\x{E000}-\\x{F8FF}\\x{F0000}-\\x{10FFFF}]"), "").trim()

/**
 * 서버 창의 그림이 뜨는 창: 화면을 꽉 채우고 위에 제목, 가운데 그림, 그 아래에 안내·다이얼로그의 진짜 단추·[목록으로] [메뉴 닫기] [숨기기].
 * 옆으로 든 폰(높이 500dp 아래)은 글과 단추를 그림 옆 칸에 둔다 — 위아래에 두면 그림이 너무 작아진다
 */
class WindowFrame(private val ui: Ui, private val picture: WindowView, private val label: (ChatText) -> CharSequence, private val press: (ServerWindow, Int) -> Unit, list: () -> Unit, close: () -> Unit) : Dialog(ui.ctx) {
    private val root = ui.vertical()
    private val side = ui.vertical()
    private val title = ui.marquee(ui.text("", 16f, bold = true))
    private val hint = ui.text("", 12f, ui.p.muted).apply { gravity = Gravity.CENTER }
    private val whole = ui.button(tr("전체 보기", "Show all")) { picture.showAll() }.apply { visibility = View.GONE }
    private val middle = ui.vertical().apply { gravity = Gravity.CENTER }
    private val rows = ui.vertical()
    /** 진짜 단추가 많은 창에서도 그림 자리가 남게, 200dp 를 넘으면 그 안에서 민다 */
    private val buttons = object : ScrollView(ui.ctx) {
        override fun onMeasure(w: Int, h: Int) =
            super.onMeasure(w, if (MeasureSpec.getMode(h) == MeasureSpec.EXACTLY) h else MeasureSpec.makeMeasureSpec(minOf(MeasureSpec.getSize(h), ui.dp(200)), MeasureSpec.AT_MOST))
    }
    private val foot = ui.horizontal()
    private val closeButton = ui.button(tr("메뉴 닫기", "Close menu"), "plain", close)
    private val footButtons = listOf(ui.button(tr("목록으로", "List"), "plain", list), closeButton, ui.button(tr("숨기기", "Hide"), "plain") { dismiss() })
    private var wide: Boolean? = null
    /** 진짜 단추를 무엇으로 만들었나와, 그것이 바뀌지 않은 동안 온 창들 */
    private var made: List<Any>? = null
    private val windows = WindowAim<ServerWindow>()

    init {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        buttons.addView(rows)
        middle.addView(hint)
        middle.addView(whole, ui.lp(Ui.WRAP, ui.dp(32)))
        picture.zoomed = { on ->
            hint.visibility = if (on) View.GONE else View.VISIBLE
            whole.visibility = if (on) View.VISIBLE else View.GONE
        }
        fun isWide(w: Int, h: Int) = h < ui.dp(500) && w > h
        ui.ctx.resources.displayMetrics.let { arrange(isWide(it.widthPixels, it.heightPixels)) }
        root.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            val w = isWide(r - l, b - t)
            if (w != wide) root.post { arrange(w) }
        }
        setContentView(root)
        window?.setBackgroundDrawable(ColorDrawable(ui.p.bg))
        window?.setLayout(Ui.MATCH, Ui.MATCH)
    }

    private fun arrange(w: Boolean) {
        if (w == wide) return
        wide = w
        for (box in listOf(root, side, foot)) box.removeAllViews()
        root.orientation = if (w) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        foot.orientation = if (w) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        val pad = ui.dp(10)
        side.setPadding(pad, pad, pad, pad)
        hint.text = tr("두 손가락으로 키우기 · 길게 누르면 설명", "Pinch to zoom · hold for details").let { if (w) it.replace(" · ", "\n") else it }
        for (b in footButtons) foot.addView(ui.fit(b), if (w) ui.lp(Ui.MATCH, ui.dp(38)).apply { topMargin = ui.dp(4) } else ui.lp(0, ui.dp(44), 1f).apply { setMargins(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3)) })
        if (w) root.addView(picture, ui.lp(0, Ui.MATCH, 1f))
        else {
            title.setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(8))
            root.addView(title)
            root.addView(picture, ui.lp(Ui.MATCH, 0, 1f))
        }
        if (w) {
            title.setPadding(0, 0, 0, 0)
            side.addView(title)
        }
        side.addView(middle, ui.lp(Ui.MATCH, if (w) Ui.WRAP else ui.dp(34)))
        side.addView(buttons, if (w) ui.lp(Ui.MATCH, 0, 1f) else ui.lp())
        side.addView(foot)
        root.addView(side, if (w) ui.lp(ui.dp(150), Ui.MATCH) else ui.lp())
    }

    private fun buttonsOf(win: ServerWindow) = win.buttons + listOfNotNull(win.exit)

    /** 제목과 진짜 단추를 지금 창의 것으로 (그림은 [picture] 가 스스로 바꾼다). 단추에 보이는 것이 그대로면 두고, 누르는 번호는 누를 때 찾는다 — 그림의 상품 수가 바뀌면 번호만 밀린다 */
    fun show(name: CharSequence, win: ServerWindow) {
        title.setTextIfChanged(name)
        closeButton.isEnabled = win.canClose // ESC 로 닫을 수 없는 창은 닫아도 바로 다시 열린다
        closeButton.alpha = if (win.canClose) 1f else 0.4f
        val all = buttonsOf(win)
        val tips = all.map { if (it.hover >= 0) windowText(win.hovers[it.hover]) else "" }
        val now = listOf(win.id, win.columns, win.buttons.size, all.map { it.label to it.width }, tips)
        if (now != made) {
            made = now
            windows.clear()
            rows.removeAllViews()
            // 한 줄에 놓는 수와 폭의 비율은 게임과 같게. 폭이 몇 칸뿐인 것은 게임에서도 안 보이는 단추다
            for (r in win.buttons.indices.chunked(maxOf(1, win.columns)) + listOf(win.buttons.size until all.size)) {
                val row = ui.horizontal()
                for (i in r) if (all[i].width >= 10) row.addView(button(i, label(all[i].label), tips[i]), ui.lp(ui.dp(all[i].width * 8 / 5), ui.dp(40), all[i].width.toFloat()).apply { setMargins(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3)) })
                if (row.childCount > 0) rows.addView(row, ui.lp(Ui.WRAP, Ui.WRAP).apply { gravity = Gravity.CENTER_HORIZONTAL })
            }
        }
        windows.show(win, SystemClock.uptimeMillis())
    }

    private fun button(i: Int, name: CharSequence, tip: String) = ui.button("", "plain") { windows.pick(SystemClock.uptimeMillis())?.let { press(it, buttonsOf(it)[i].press) } }.apply {
        text = name
        ui.fit(this)
        if (tip.isNotEmpty()) tooltipText = tip
    }
}
