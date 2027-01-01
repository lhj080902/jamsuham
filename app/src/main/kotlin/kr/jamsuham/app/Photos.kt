package kr.jamsuham.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Build
import kr.jamsuham.core.cloud.FeedbackItem
import java.io.ByteArrayOutputStream
import java.io.InputStream

/** 건의·문의에 붙일 사진을 웹과 같은 크기로 줄인다 ([FeedbackItem.scale]). 새로 만들므로 찍은 곳 같은 사진 정보는 빠진다 */
internal object Photos {
    /** 보낼 사진과, 화면에 보일 작은 그림 */
    class Shot(val jpeg: ByteArray, val small: Bitmap)

    /** 읽을 수 없는 사진이면 null. 오래 걸리니 뒤에서 부를 것 */
    fun shrink(ctx: Context, uri: Uri): Shot? = try {
        (if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { decoder, info, _ ->
                val k = FeedbackItem.scale(info.size.width, info.size.height)
                decoder.setTargetSize(sized(info.size.width, k), sized(info.size.height, k))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            }
        } else {
            decodeOld(ctx, uri)
        })?.let(::encode)
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    private fun sized(side: Int, k: Double): Int = Math.round(side * k).toInt().coerceAtLeast(1)

    /** 안드로이드 8: 줄일 크기보다 작아지지 않을 만큼만 성기게 읽고, 돌려서 찍은 사진은 바로 세운다 */
    private fun decodeOld(ctx: Context, uri: Uri): Bitmap? {
        fun <T> open(f: (InputStream) -> T): T? = ctx.contentResolver.openInputStream(uri)?.use(f)
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open { BitmapFactory.decodeStream(it, null, o) }
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        val k = FeedbackItem.scale(o.outWidth, o.outHeight)
        val w = sized(o.outWidth, k)
        val h = sized(o.outHeight, k)
        o.inJustDecodeBounds = false
        o.inSampleSize = (1 / k).toInt()
        val raw = open { BitmapFactory.decodeStream(it, null, o) } ?: return null
        val turn = when (runCatching { open { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 0) } }.getOrNull()) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        val m = Matrix().apply { setScale(w / raw.width.toFloat(), h / raw.height.toFloat()); postRotate(turn) }
        return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
    }

    private fun encode(src: Bitmap): Shot? {
        // 밝은 화면용 정보(HDR)는 서버가 버리므로 보내지 않는다
        if (Build.VERSION.SDK_INT >= 34) src.gainmap = null
        // 비치는 곳은 흰색으로 (JPEG 는 비칠 수 없어서 그냥 두면 검게 된다)
        val flat = if (!src.hasAlpha()) src else Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888).also {
            Canvas(it).run { drawColor(Color.WHITE); drawBitmap(src, 0f, 0f, null) }
        }
        for (quality in intArrayOf(85, 60, 40)) {
            val out = ByteArrayOutputStream()
            if (flat.compress(Bitmap.CompressFormat.JPEG, quality, out) && out.size() <= FeedbackItem.PIC_BYTES) return Shot(out.toByteArray(), ThumbnailUtils.extractThumbnail(flat, SMALL, SMALL))
        }
        return null
    }

    private const val SMALL = 240
}
