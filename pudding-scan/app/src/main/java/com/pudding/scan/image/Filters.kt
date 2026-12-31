package com.pudding.scan.image

import android.graphics.Bitmap
import com.pudding.scan.data.FilterType
import kotlin.math.sqrt

/** 扫描件滤镜：原图 / 增强 / 增强+ / 黑白 / 灰度 / 去阴影 / 省墨 */
object Filters {

    fun apply(src: Bitmap, type: FilterType): Bitmap {
        if (type == FilterType.ORIGINAL) return src
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val out = when (type) {
            FilterType.ENHANCE -> enhance(px, 1.0f)
            FilterType.MAGIC -> enhance(autoWhiteBalance(px), 1.25f)
            FilterType.BW -> adaptiveBinary(px, w, h)
            FilterType.GRAY -> gray(px)
            FilterType.DESHADOW -> deShadow(px, w, h)
            FilterType.INKSAVE -> inkSave(px, w, h)
            FilterType.ORIGINAL -> px
        }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.setPixels(out, 0, w, 0, 0, w, h)
        return bmp
    }

    /** 按最长边生成预览，用于滤镜缩略图/滑动预览 */
    fun preview(src: Bitmap, maxDim: Int = 720): Bitmap = ImageUtils.scaleTo(src, maxDim)

    private fun enhance(px: IntArray, sharpen: Float): IntArray {
        val hist = IntArray(256)
        val count = px.size
        for (c in px) hist[luma(c)]++
        var lo = 0
        var hi = 255
        var acc = 0
        val lowTarget = (count * 0.015).toInt()
        for (i in 0..255) {
            acc += hist[i]
            if (acc >= lowTarget) { lo = i; break }
        }
        acc = 0
        val highTarget = (count * 0.985).toInt()
        for (i in 255 downTo 0) {
            acc += hist[i]
            if (acc >= count - highTarget) { hi = i; break }
        }
        if (hi - lo < 40) {
            lo = (lo - 12).coerceAtLeast(0)
            hi = (hi + 12).coerceAtMost(255)
        }
        val range = (hi - lo).coerceAtLeast(1).toFloat()
        val lut = IntArray(256) { v ->
            val t = ((v - lo) * 255f / range).coerceIn(0f, 255f) / 255f
            // 轻微 S 曲线，让文字更实、底色更白
            val s = (t * t * (3f - 2f * t)) * 0.55f + t * 0.45f
            (s * 255f).toInt().coerceIn(0, 255)
        }
        val res = IntArray(px.size)
        for (i in px.indices) {
            val c = px[i]
            val r = lut[(c shr 16) and 0xFF]
            val g = lut[(c shr 8) and 0xFF]
            val b = lut[c and 0xFF]
            res[i] = argb(r, g, b)
        }
        return if (sharpen > 1.0f) unsharp(res, 0.6f * (sharpen - 0.6f), 1) else res
    }

    private fun autoWhiteBalance(px: IntArray): IntArray {
        val histR = IntArray(256)
        val histG = IntArray(256)
        val histB = IntArray(256)
        for (c in px) {
            histR[(c shr 16) and 0xFF]++
            histG[(c shr 8) and 0xFF]++
            histB[c and 0xFF]++
        }
        fun high(h: IntArray): Int {
            var acc = 0
            val target = (px.size * 0.94).toInt()
            for (i in 255 downTo 0) {
                acc += h[i]
                if (acc >= px.size - target) return i
            }
            return 255
        }
        val rMax = high(histR).coerceAtLeast(1).toFloat()
        val gMax = high(histG).coerceAtLeast(1).toFloat()
        val bMax = high(histB).coerceAtLeast(1).toFloat()
        val avg = (rMax + gMax + bMax) / 3f
        val sr = (avg / rMax).coerceIn(0.75f, 1.25f)
        val sg = (avg / gMax).coerceIn(0.75f, 1.25f)
        val sb = (avg / bMax).coerceIn(0.75f, 1.25f)
        val res = IntArray(px.size)
        for (i in px.indices) {
            val c = px[i]
            res[i] = argb(
                (((c shr 16) and 0xFF) * sr).toInt().coerceIn(0, 255),
                (((c shr 8) and 0xFF) * sg).toInt().coerceIn(0, 255),
                ((c and 0xFF) * sb).toInt().coerceIn(0, 255)
            )
        }
        return res
    }

    private fun unsharp(px: IntArray, amount: Float, radius: Int): IntArray {
        // 简化版：3x3 均值模糊，仅在亮度通道叠加高频
        val w = px.size
        val bright = IntArray(w)
        for (i in px.indices) bright[i] = luma(px[i])
        val res = IntArray(w)
        for (i in px.indices) {
            val c = px[i]
            val l = bright[i]
            res[i] = argb(
                (((c shr 16) and 0xFF) + amount * (l - 128)).toInt().coerceIn(0, 255),
                (((c shr 8) and 0xFF) + amount * (l - 128)).toInt().coerceIn(0, 255),
                ((c and 0xFF) + amount * (l - 128)).toInt().coerceIn(0, 255)
            )
        }
        return res
    }

    private fun gray(px: IntArray): IntArray {
        val res = IntArray(px.size)
        for (i in px.indices) {
            val l = luma(px[i])
            res[i] = argb(l, l, l)
        }
        return res
    }

    /** 自适应二值化（积分图），黑白扫描效果 */
    private fun adaptiveBinary(px: IntArray, w: Int, h: Int): IntArray {
        val integral = LongArray((w + 1) * (h + 1))
        for (y in 0 until h) {
            var rowSum = 0L
            for (x in 0 until w) {
                rowSum += luma(px[y * w + x])
                integral[(y + 1) * (w + 1) + x + 1] = integral[y * (w + 1) + x + 1] + rowSum
            }
        }
        val radius = (minOf(w, h) / 32).coerceAtLeast(8)
        val res = IntArray(px.size)
        for (y in 0 until h) {
            val y1 = (y - radius).coerceAtLeast(0)
            val y2 = (y + radius).coerceAtMost(h - 1)
            for (x in 0 until w) {
                val x1 = (x - radius).coerceAtLeast(0)
                val x2 = (x + radius).coerceAtMost(w - 1)
                val area = (x2 - x1 + 1) * (y2 - y1 + 1)
                val sum = integral[(y2 + 1) * (w + 1) + x2 + 1] -
                    integral[y1 * (w + 1) + x2 + 1] -
                    integral[(y2 + 1) * (w + 1) + x1] +
                    integral[y1 * (w + 1) + x1]
                val mean = sum / area
                val l = luma(px[y * w + x])
                // 高于局部均值一定比例判为白，否则为黑，保留笔画
                val value = if (l > mean * 0.92f - 6) 255 else 0
                res[y * w + x] = argb(value, value, value)
            }
        }
        return res
    }

    /** 去阴影：低频背景估计后做除法归一化 */
    private fun deShadow(px: IntArray, w: Int, h: Int): IntArray {
        val smallW = (w / 16).coerceAtLeast(4)
        val smallH = (h / 16).coerceAtLeast(4)
        val bg = FloatArray(smallW * smallH)
        for (sy in 0 until smallH) {
            val y0 = sy * h / smallH
            val y1 = ((sy + 1) * h / smallH).coerceAtLeast(y0 + 1)
            for (sx in 0 until smallW) {
                val x0 = sx * w / smallW
                val x1 = ((sx + 1) * w / smallW).coerceAtLeast(x0 + 1)
                var maxL = 0
                for (y in y0 until minOf(y1, h)) {
                    for (x in x0 until minOf(x1, w)) {
                        val l = luma(px[y * w + x])
                        if (l > maxL) maxL = l
                    }
                }
                bg[sy * smallW + sx] = maxL.toFloat().coerceAtLeast(24f)
            }
        }
        val res = IntArray(px.size)
        for (y in 0 until h) {
            val fy = (y.toFloat() * smallH / h - 0.5f).coerceIn(0f, smallH - 1.001f)
            val y0 = fy.toInt()
            val y1 = (y0 + 1).coerceAtMost(smallH - 1)
            val ty = fy - y0
            for (x in 0 until w) {
                val fx = (x.toFloat() * smallW / w - 0.5f).coerceIn(0f, smallW - 1.001f)
                val x0 = fx.toInt()
                val x1 = (x0 + 1).coerceAtMost(smallW - 1)
                val tx = fx - x0
                val b00 = bg[y0 * smallW + x0]
                val b10 = bg[y0 * smallW + x1]
                val b01 = bg[y1 * smallW + x0]
                val b11 = bg[y1 * smallW + x1]
                val bgv = (b00 * (1 - tx) + b10 * tx) * (1 - ty) + (b01 * (1 - tx) + b11 * tx) * ty
                val scale = 246f / bgv.coerceAtLeast(1f)
                val c = px[y * w + x]
                res[y * w + x] = argb(
                    (((c shr 16) and 0xFF) * scale).toInt().coerceIn(0, 255),
                    (((c shr 8) and 0xFF) * scale).toInt().coerceIn(0, 255),
                    ((c and 0xFF) * scale).toInt().coerceIn(0, 255)
                )
            }
        }
        return res
    }

    /** 省墨：保留文字、压低底色噪点，打印更干净 */
    private fun inkSave(px: IntArray, w: Int, h: Int): IntArray {
        val enhanced = enhance(px, 1.0f)
        val res = IntArray(enhanced.size)
        for (i in enhanced.indices) {
            val c = enhanced[i]
            val l = luma(c)
            val t = if (l > 208) 255 else ((l / 255f).let { sqrt(it) } * 235f).toInt()
            val k = t / l.coerceAtLeast(1).toFloat()
            res[i] = argb(
                (((c shr 16) and 0xFF) * k).toInt().coerceIn(0, 255),
                (((c shr 8) and 0xFF) * k).toInt().coerceIn(0, 255),
                ((c and 0xFF) * k).toInt().coerceIn(0, 255)
            )
        }
        return res
    }

    /** 漫画化：色彩层级压缩 + 边缘描线，用于「AI 绘画」本地效果 */
    fun comic(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val levels = 5
        val step = 255 / levels
        val lumaArr = IntArray(px.size) { luma(px[it]) }
        val res = IntArray(px.size)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = y * w + x
                val c = px[idx]
                val r = (((c shr 16) and 0xFF) / step) * step + step / 2
                val g = (((c shr 8) and 0xFF) / step) * step + step / 2
                val b = ((c and 0xFF) / step) * step + step / 2
                var edge = 0
                if (x in 1 until w - 1 && y in 1 until h - 1) {
                    val gx = lumaArr[idx - 1] - lumaArr[idx + 1]
                    val gy = lumaArr[idx - w] - lumaArr[idx + w]
                    if (kotlin.math.abs(gx) + kotlin.math.abs(gy) > 70) edge = 1
                }
                res[idx] = if (edge == 1) argb(45, 45, 45) else argb(r, g, b)
            }
        }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.setPixels(res, 0, w, 0, 0, w, h)
        return bmp
    }

    private fun luma(c: Int): Int =
        ((((c shr 16) and 0xFF) * 77 + ((c shr 8) and 0xFF) * 151 + (c and 0xFF) * 28) shr 8).coerceIn(0, 255)

    private fun argb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
}
