package kr.jamsuham.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LightingColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import kr.jamsuham.core.pack.PackFonts
import kr.jamsuham.core.window.Box
import kr.jamsuham.core.window.Letter
import kr.jamsuham.core.window.Mark

/** 놓은 것의 일부: ([x0], [y0]) 칸부터 [w]×[h] 칸 */
data class Cells(val x0: Int, val y0: Int, val w: Int, val h: Int) {
    companion object {
        /** [b] 를 덮는 칸들 */
        fun of(b: Box): Cells {
            val x0 = Math.floor(b.x0.toDouble()).toInt()
            val y0 = Math.floor(b.y0.toDouble()).toInt()
            return Cells(x0, y0, maxOf(1, Math.ceil(b.x1.toDouble()).toInt() - x0), maxOf(1, Math.ceil(b.y1.toDouble()).toInt() - y0))
        }
    }
}

/** [at] 을 한 칸 [n] 화소로 그린 것 */
class Picture(val at: Cells, val n: Int, val bitmap: Bitmap)

/**
 * core 의 WindowLayout 이 놓은 것을 비트맵에 그린다 (앱 2.14.0). 웹 window.js 의 "그리기" 와 같은 규칙이다 — 한쪽을 고치면 다른 쪽도:
 * 글자마다 그림자 → 굵은 그림자 → 글자 → 굵은 글자 차례이고, 자리는 화소에 맞춘다 (반 화소에 걸치면 가는 줄이 흐려진다)
 */
class WindowPaint(private val set: PackFonts.FontSet, private val at: Cells, private val n: Int) {
    private val bitmap = Bitmap.createBitmap(at.w * n, at.h * n, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bitmap)
    private val image = Paint()
    private val fill = Paint()
    private val font = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tints = HashMap<Int, ColorFilter>()
    private val spot = Rect()

    fun draw(marks: List<Mark>): Picture {
        for (m in marks) {
            // 보이는 칸 밖의 것은 건너뛴다 (그림자·굵기·기울임으로 3칸까지 밀린다)
            if (m.x > at.x0 + at.w + 3 || m.y > at.y0 + at.h || m.x + m.w < at.x0 - 3 || m.y + m.h < at.y0 - 3) continue
            if (m.shadow != 0) {
                draw(m, m.step, m.step, m.shadow)
                if (m.bold) draw(m, 2 * m.step, m.step, m.shadow)
            }
            draw(m, 0f, 0f, m.color or OPAQUE)
            if (m.bold) draw(m, m.step, 0f, m.color or OPAQUE)
        }
        return Picture(at, n, bitmap)
    }

    private fun round(v: Double) = Math.floor(v + 0.5).toInt()

    private fun draw(m: Mark, dx: Float, dy: Float, argb: Int) {
        val g = m.glyph
        if (g == null && argb ushr 24 < 26) return
        val x = (m.x.toDouble() - at.x0 + dx) * n
        val y = (m.y.toDouble() - at.y0 + dy) * n
        if (m.italic) {
            canvas.save()
            canvas.concat(Matrix().apply { setValues(floatArrayOf(1f, -0.25f, n + (m.top - at.y0 + dy) * n / 4, 0f, 1f, 0f, 0f, 0f, 1f)) })
        }
        fill.isAntiAlias = m.italic
        fill.color = argb
        when {
            g != null -> Glyphs.windowTile(set, g, argb ushr 24)?.let { tile ->
                spot.set(round(x), round(y), round(x + m.seen * n), round(y + m.h * n))
                image.isFilterBitmap = spot.width() < tile.width || spot.height() < tile.height // 키울 때는 게임처럼 또렷하게, 줄일 때는 가는 줄이 사라지지 않게
                image.colorFilter = tints.getOrPut(argb and 0xFFFFFF) { LightingColorFilter(argb and 0xFFFFFF, 0) }
                image.alpha = argb ushr 24
                canvas.drawBitmap(tile, null, spot, image)
            }
            m.letter != null -> letter(m.letter!!, m.cp, x, y)
            else -> canvas.drawRect(round(x).toFloat(), round(y).toFloat(), round(x + m.w * n).toFloat(), round(y + m.h * n).toFloat(), fill)
        }
        if (m.italic) canvas.restore()
    }

    private fun letter(l: Letter, cp: Int, left: Double, top: Double) {
        if (l.device) { // 모양을 갖고 있지 않은 한자: 기기의 글꼴로 8×8 칸에
            val s = String(Character.toChars(cp))
            font.color = fill.color
            font.textSize = 8f * n
            font.textScaleX = 1f
            font.textScaleX = minOf(1f, 8f * n / font.measureText(s))
            canvas.drawText(s, left.toFloat(), (top + 7 * n).toFloat(), font)
            return
        }
        fun on(bits: Int, x: Int) = bits shr (l.w - 1 - x) and 1 == 1
        l.rows.forEachIndexed { y, bits ->
            val from = round(top + y * l.sy * n).toFloat()
            val to = round(top + (y + 1) * l.sy * n).toFloat()
            var x = 0
            while (x < l.w) {
                val start = x
                while (x < l.w && on(bits, x)) x++
                if (x > start) canvas.drawRect(round(left + start * l.sx * n).toFloat(), from, round(left + x * l.sx * n).toFloat(), to, fill) else x++
            }
        }
    }

    companion object {
        private const val OPAQUE = 0xFF000000.toInt()

        /** 드는 그림 칸이 모두 있는지 보고 만들어 둔다: null = 그릴 수 있음, 아니면 까닭 ([windowWhy]) */
        fun missing(set: PackFonts.FontSet, marks: List<Mark>): String? {
            val seen = HashSet<Pair<PackFonts.Glyph, Int>>()
            var bytes = 0L
            for (m in marks) {
                val g = m.glyph ?: continue
                for (alpha in intArrayOf(m.shadow ushr 24, 255)) {
                    if (alpha == 0 || !seen.add(g to alpha)) continue
                    val tile = Glyphs.windowTile(set, g, alpha) ?: return "image"
                    bytes += tile.allocationByteCount
                    if (bytes > Glyphs.TILE_CACHE_BYTES) return "big"
                }
            }
            return null
        }
    }
}

/** 서버 창을 그림 대신 버튼 목록으로 보여 주는 까닭 한 줄 */
fun windowWhy(why: String): String = when (why) {
    "input" -> tr("글을 쓰거나 고르는 칸이 있는 창이라 버튼 목록으로 보여 드립니다", "This window has input fields, so it is shown as a button list")
    "glyph" -> tr("모양을 알 수 없는 글자가 있는 창이라 버튼 목록으로 보여 드립니다", "This window has characters we cannot draw, so it is shown as a button list")
    "off" -> tr("이 서버의 리소스팩 그림 글자를 꺼 두셔서 버튼 목록으로 보여 드립니다", "Resource pack glyphs are off for this server, so this is shown as a button list")
    "image" -> tr("창의 그림을 받지 못해 버튼 목록으로 보여 드립니다", "The window images could not be downloaded, so this is shown as a button list")
    "slow" -> tr("창의 그림을 아직 받는 중입니다. 다 받으면 그림으로 바꿔 드립니다", "Still downloading the window images. It will switch to the picture when ready")
    else -> tr("창이 너무 커서 버튼 목록으로 보여 드립니다", "This window is too large to draw, so it is shown as a button list")
}
