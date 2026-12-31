package com.pudding.scan.image

import android.graphics.Bitmap
import android.graphics.PointF
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** 透视矫正：把四点四边形映射成矩形（类似扫描仪逐行采样） */
object Perspective {

    fun warp(src: Bitmap, quad: Quad, maxDim: Int = 2400): Bitmap {
        val w = src.width.toFloat()
        val h = src.height.toFloat()
        val p = listOf(
            PointF(quad.tl.x * w, quad.tl.y * h),
            PointF(quad.tr.x * w, quad.tr.y * h),
            PointF(quad.br.x * w, quad.br.y * h),
            PointF(quad.bl.x * w, quad.bl.y * h)
        )
        var outW = max(hypot((p[1].x - p[0].x).toDouble(), (p[1].y - p[0].y).toDouble()).toInt(),
            hypot((p[2].x - p[3].x).toDouble(), (p[2].y - p[3].y).toDouble()).toInt())
        var outH = max(hypot((p[3].x - p[0].x).toDouble(), (p[3].y - p[0].y).toDouble()).toInt(),
            hypot((p[2].x - p[1].x).toDouble(), (p[2].y - p[1].y).toDouble()).toInt())
        outW = outW.coerceAtLeast(32)
        outH = outH.coerceAtLeast(32)
        val longSide = max(outW, outH)
        if (longSide > maxDim) {
            val s = maxDim.toFloat() / longSide
            outW = (outW * s).toInt().coerceAtLeast(32)
            outH = (outH * s).toInt().coerceAtLeast(32)
        }

        // 目标矩形 → 源四边形 的单应矩阵
        val dst = listOf(
            PointF(0f, 0f),
            PointF(outW.toFloat(), 0f),
            PointF(outW.toFloat(), outH.toFloat()),
            PointF(0f, outH.toFloat())
        )
        val m = homography(dst, p) ?: return Bitmap.createBitmap(src, 0, 0, src.width, src.height)

        val srcPx = IntArray(src.width * src.height)
        src.getPixels(srcPx, 0, src.width, 0, 0, src.width, src.height)
        val out = IntArray(outW * outH)
        val sw = src.width
        val sh = src.height
        for (y in 0 until outH) {
            val v = y.toFloat()
            for (x in 0 until outW) {
                val u = x.toFloat()
                val denom = m[6] * u + m[7] * v + 1f
                if (abs(denom) < 1e-6f) continue
                val sx = (m[0] * u + m[1] * v + m[2]) / denom
                val sy = (m[3] * u + m[4] * v + m[5]) / denom
                out[y * outW + x] = sampleBilinear(srcPx, sw, sh, sx, sy)
            }
        }
        val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        bmp.setPixels(out, 0, outW, 0, 0, outW, outH)
        return bmp
    }

    private fun sampleBilinear(px: IntArray, w: Int, h: Int, x: Float, y: Float): Int {
        if (x < 0f || y < 0f || x > w - 1.001f || y > h - 1.001f) return 0xFFFFFFFF.toInt()
        val x0 = x.toInt()
        val y0 = y.toInt()
        val x1 = min(x0 + 1, w - 1)
        val y1 = min(y0 + 1, h - 1)
        val fx = x - x0
        val fy = y - y0
        val c00 = px[y0 * w + x0]
        val c10 = px[y0 * w + x1]
        val c01 = px[y1 * w + x0]
        val c11 = px[y1 * w + x1]
        fun mix(c0: Float, c1: Float, f: Float): Float = c0 + (c1 - c0) * f
        val r = mix(
            mix(((c00 shr 16) and 0xFF).toFloat(), ((c10 shr 16) and 0xFF).toFloat(), fx),
            mix(((c01 shr 16) and 0xFF).toFloat(), ((c11 shr 16) and 0xFF).toFloat(), fx),
            fy
        ).toInt()
        val g = mix(
            mix(((c00 shr 8) and 0xFF).toFloat(), ((c10 shr 8) and 0xFF).toFloat(), fx),
            mix(((c01 shr 8) and 0xFF).toFloat(), ((c11 shr 8) and 0xFF).toFloat(), fx),
            fy
        ).toInt()
        val b = mix(
            mix((c00 and 0xFF).toFloat(), (c10 and 0xFF).toFloat(), fx),
            mix((c01 and 0xFF).toFloat(), (c11 and 0xFF).toFloat(), fx),
            fy
        ).toInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** 解 8 元一次方程，得到把 from(4点) 映射到 to(4点) 的 H */
    private fun homography(from: List<PointF>, to: List<PointF>): FloatArray? {
        val a = Array(8) { DoubleArray(9) }
        for (i in 0 until 4) {
            val u = from[i].x.toDouble()
            val v = from[i].y.toDouble()
            val x = to[i].x.toDouble()
            val y = to[i].y.toDouble()
            a[2 * i] = doubleArrayOf(u, v, 1.0, 0.0, 0.0, 0.0, -u * x, -v * x, x)
            a[2 * i + 1] = doubleArrayOf(0.0, 0.0, 0.0, u, v, 1.0, -u * y, -v * y, y)
        }
        for (col in 0 until 8) {
            var pivot = col
            for (r in col + 1 until 8) if (abs(a[r][col]) > abs(a[pivot][col])) pivot = r
            if (abs(a[pivot][col]) < 1e-12) return null
            val tmp = a[col]; a[col] = a[pivot]; a[pivot] = tmp
            val div = a[col][col]
            for (c in col until 9) a[col][c] /= div
            for (r in 0 until 8) {
                if (r == col) continue
                val f = a[r][col]
                if (f == 0.0) continue
                for (c in col until 9) a[r][c] -= f * a[col][c]
            }
        }
        return FloatArray(8) { a[it][8].toFloat() }
    }
}
