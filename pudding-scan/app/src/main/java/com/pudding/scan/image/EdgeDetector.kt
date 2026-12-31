package com.pudding.scan.image

import android.graphics.Bitmap
import android.graphics.PointF
import kotlin.math.max
import kotlin.math.min

/**
 * 文档边界自动识别：
 * 灰度 → Otsu 二值化 → 最大连通域 → 取四个极值点拟合四边形 → 凸性/面积校验。
 * 对浅色纸张、深色背景的常见拍摄场景效果稳定，失败时回退为整幅画布。
 */
object EdgeDetector {

    fun detect(bitmap: Bitmap): Quad? {
        val target = 360
        val small = if (bitmap.width > target) {
            Bitmap.createScaledBitmap(
                bitmap,
                target,
                max(1, bitmap.height * target / bitmap.width),
                true
            )
        } else bitmap
        val gray = ImageUtils.toGray(small)
        val quad = detectGray(gray, small.width, small.height)
        if (small != bitmap) small.recycle()
        return quad
    }

    fun detectGray(gray: IntArray, w: Int, h: Int): Quad? {
        if (w < 20 || h < 20) return null
        val threshold = otsu(gray)
        var bright = 0
        val mask = ByteArray(w * h)
        for (i in gray.indices) {
            if (gray[i] > threshold) {
                mask[i] = 1
                bright++
            }
        }
        // 纸张一般占画面 15% 以上，太亮或太暗都说明不是文档
        val ratio = bright.toFloat() / (w * h)
        if (ratio < 0.12f || ratio > 0.985f) return null

        val labels = IntArray(w * h)
        val queue = IntArray(w * h)
        var bestLabel = 0
        var bestArea = 0
        var label = 0
        for (start in mask.indices) {
            if (mask[start].toInt() != 1 || labels[start] != 0) continue
            label++
            var head = 0
            var tail = 0
            queue[tail++] = start
            labels[start] = label
            var area = 0
            while (head < tail) {
                val idx = queue[head++]
                area++
                val x = idx % w
                val y = idx / w
                if (x > 0) {
                    val n = idx - 1
                    if (mask[n].toInt() == 1 && labels[n] == 0) { labels[n] = label; queue[tail++] = n }
                }
                if (x < w - 1) {
                    val n = idx + 1
                    if (mask[n].toInt() == 1 && labels[n] == 0) { labels[n] = label; queue[tail++] = n }
                }
                if (y > 0) {
                    val n = idx - w
                    if (mask[n].toInt() == 1 && labels[n] == 0) { labels[n] = label; queue[tail++] = n }
                }
                if (y < h - 1) {
                    val n = idx + w
                    if (mask[n].toInt() == 1 && labels[n] == 0) { labels[n] = label; queue[tail++] = n }
                }
            }
            if (area > bestArea) {
                bestArea = area
                bestLabel = label
            }
        }
        if (bestLabel == 0 || bestArea < (w * h) * 0.12f) return null

        var minSum = Float.MAX_VALUE
        var maxSum = -Float.MAX_VALUE
        var minDiff = Float.MAX_VALUE
        var maxDiff = -Float.MAX_VALUE
        var cx = 0f
        var cy = 0f
        var tl = PointF(); var tr = PointF(); var br = PointF(); var bl = PointF()
        var count = 0
        for (i in labels.indices) {
            if (labels[i] != bestLabel) continue
            val x = (i % w).toFloat()
            val y = (i / w).toFloat()
            cx += x; cy += y; count++
            val sum = x + y
            val diff = x - y
            if (sum < minSum) { minSum = sum; tl = PointF(x, y) }
            if (sum > maxSum) { maxSum = sum; br = PointF(x, y) }
            if (diff > maxDiff) { maxDiff = diff; tr = PointF(x, y) }
            if (diff < minDiff) { minDiff = diff; bl = PointF(x, y) }
        }
        if (count == 0) return null
        cx /= count; cy /= count
        // 轻微外扩，避免边缘被裁掉
        fun expand(p: PointF): PointF {
            val dx = p.x - cx
            val dy = p.y - cy
            val len = max(1f, kotlin.math.sqrt(dx * dx + dy * dy))
            val out = 1f + 14f / len
            return PointF(
                min(w - 1f, max(0f, cx + dx * out)),
                min(h - 1f, max(0f, cy + dy * out))
            )
        }
        val quad = Quad(expand(tl), expand(tr), expand(br), expand(bl))
        if (!quad.isValid()) return null
        val polyArea = Quad.polygonArea(quad.asList())
        if (polyArea < w * h * 0.14f) return null
        return Quad(
            PointF(quad.tl.x / w, quad.tl.y / h),
            PointF(quad.tr.x / w, quad.tr.y / h),
            PointF(quad.br.x / w, quad.br.y / h),
            PointF(quad.bl.x / w, quad.bl.y / h)
        )
    }

    private fun otsu(gray: IntArray): Int {
        val hist = IntArray(256)
        for (v in gray) hist[v.coerceIn(0, 255)]++
        val total = gray.size
        var sum = 0.0
        for (i in 0..255) sum += i.toDouble() * hist[i]
        var sumB = 0.0
        var wB = 0
        var maxVar = -1.0
        var threshold = 128
        for (t in 0..255) {
            wB += hist[t]
            if (wB == 0) continue
            val wF = total - wB
            if (wF == 0) break
            sumB += t.toDouble() * hist[t]
            val mB = sumB / wB
            val mF = (sum - sumB) / wF
            val between = wB.toDouble() * wF * (mB - mF) * (mB - mF)
            if (between > maxVar) {
                maxVar = between
                threshold = t
            }
        }
        return threshold
    }
}
