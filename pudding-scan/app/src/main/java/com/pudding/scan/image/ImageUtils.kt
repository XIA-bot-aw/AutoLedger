package com.pudding.scan.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.PointF
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min

/** 归一化(0~1)的四角点，顺序：左上、右上、右下、左下 */
data class Quad(val tl: PointF, val tr: PointF, val br: PointF, val bl: PointF) {

    fun asList(): List<PointF> = listOf(tl, tr, br, bl)

    fun scaled(w: Float, h: Float): Quad = Quad(
        PointF(tl.x * w, tl.y * h),
        PointF(tr.x * w, tr.y * h),
        PointF(br.x * w, br.y * h),
        PointF(bl.x * w, bl.y * h)
    )

    fun isValid(): Boolean {
        val pts = asList()
        val poly = polygonArea(pts)
        if (poly < 0.05f) return false
        var positive = 0
        var negative = 0
        for (i in 0 until 4) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            val c = pts[(i + 2) % 4]
            val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
            if (cross > 0) positive++ else negative++
        }
        return positive == 4 || negative == 4
    }

    companion object {
        fun full(): Quad = Quad(PointF(0.03f, 0.03f), PointF(0.97f, 0.03f), PointF(0.97f, 0.97f), PointF(0.03f, 0.97f))

        fun polygonArea(pts: List<PointF>): Float {
            var s = 0f
            for (i in pts.indices) {
                val a = pts[i]
                val b = pts[(i + 1) % pts.size]
                s += a.x * b.y - b.x * a.y
            }
            return kotlin.math.abs(s) / 2f
        }
    }
}

object ImageUtils {

    /** 按最长边限制解码，自动应用 EXIF 旋转 */
    fun decode(file: File, maxDim: Int = 2400): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        var longSide = max(bounds.outWidth, bounds.outHeight)
        while (longSide / sample > maxDim * 2) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        var bmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        val rotation = runCatching {
            when (ExifInterface(file).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }.getOrDefault(0f)
        if (rotation != 0f) {
            val m = Matrix().apply { postRotate(rotation) }
            val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (rotated != bmp) bmp.recycle()
            bmp = rotated
        }
        // 二次缩放，保证内存可控
        val ls = max(bmp.width, bmp.height)
        if (ls > maxDim) {
            val scale = maxDim.toFloat() / ls
            val scaled = Bitmap.createScaledBitmap(
                bmp,
                max(1, (bmp.width * scale).toInt()),
                max(1, (bmp.height * scale).toInt()),
                true
            )
            if (scaled != bmp) bmp.recycle()
            bmp = scaled
        }
        return bmp
    }

    fun saveJpeg(bitmap: Bitmap, file: File, quality: Int = 92): File {
        file.parentFile?.mkdirs()
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        }
        return file
    }

    fun rotate(bitmap: Bitmap, degrees: Float): Bitmap {
        val m = Matrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
    }

    fun scaleTo(bitmap: Bitmap, maxDim: Int): Bitmap {
        val ls = max(bitmap.width, bitmap.height)
        if (ls <= maxDim) return bitmap
        val s = maxDim.toFloat() / ls
        return Bitmap.createScaledBitmap(
            bitmap,
            max(1, (bitmap.width * s).toInt()),
            min(maxDim, (bitmap.height * s).toInt()),
            true
        )
    }

    fun toGray(bitmap: Bitmap): IntArray {
        val w = bitmap.width
        val h = bitmap.height
        val px = IntArray(w * h)
        bitmap.getPixels(px, 0, w, 0, 0, w, h)
        val gray = IntArray(w * h)
        for (i in px.indices) {
            val c = px[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            gray[i] = (r * 77 + g * 151 + b * 28) shr 8
        }
        return gray
    }
}
