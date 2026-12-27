package com.personal.autoledger.ui.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import com.personal.autoledger.R
import com.personal.autoledger.core.DayBucket
import com.personal.autoledger.core.MonthBucket
import com.personal.autoledger.core.StatsCalculator
import com.personal.autoledger.core.DateUtils
import com.personal.autoledger.parse.Money
import com.personal.autoledger.ui.Ui

/**
 * 首页「本月每日收支」趋势柱状图：每天两根细圆角柱（收入绿 / 支出红），
 * 只绘制基线与少量日期刻度，保持轻量、避免复杂图表。
 */
class DailyTrendChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val incomeColor = context.getColor(R.color.income)
    private val expenseColor = context.getColor(R.color.expense)
    private val gridColor = context.getColor(R.color.divider)
    private val labelColor = context.getColor(R.color.text_tertiary)

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = gridColor
        strokeWidth = Ui.dp(context, 1f)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = labelColor
        textSize = Ui.sp(context, 10f)
        textAlign = Paint.Align.CENTER
    }

    private var buckets: List<DayBucket> = emptyList()

    fun setData(list: List<DayBucket>) {
        buckets = list
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val labelBand = Ui.dp(context, 20f)
        val topPad = Ui.dp(context, 8f)
        val baseline = h - labelBand
        val avail = baseline - topPad

        // 基线
        canvas.drawLine(0f, baseline, w, baseline, linePaint)
        if (buckets.isEmpty()) return

        var max = 0L
        for (b in buckets) {
            if (b.incomeCents > max) max = b.incomeCents
            if (b.expenseCents > max) max = b.expenseCents
        }
        if (max <= 0L) return

        // 顶部参考线
        canvas.drawLine(0f, topPad, w, topPad, linePaint)

        val n = buckets.size
        val slot = w / n
        val barW = minOf(Ui.dp(context, 4f), slot * 0.27f)
        val gap = minOf(Ui.dp(context, 1.5f), slot * 0.08f)
        val minBarH = Ui.dp(context, 2f)
        val radius = barW / 2f
        val rect = RectF()

        buckets.forEachIndexed { i, b ->
            val cx = slot * (i + 0.5f)
            if (b.incomeCents > 0L) {
                val bh = (b.incomeCents.toFloat() / max * avail).coerceAtLeast(minBarH)
                val left = cx - barW - gap / 2f
                rect.set(left, baseline - bh, left + barW, baseline)
                barPaint.color = incomeColor
                canvas.drawRoundRect(rect, radius, radius, barPaint)
            }
            if (b.expenseCents > 0L) {
                val bh = (b.expenseCents.toFloat() / max * avail).coerceAtLeast(minBarH)
                val left = cx + gap / 2f
                rect.set(left, baseline - bh, left + barW, baseline)
                barPaint.color = expenseColor
                canvas.drawRoundRect(rect, radius, radius, barPaint)
            }
            // 每 5 天标一次日期，避免刻度拥挤
            if (b.day == 1 || (b.day - 1) % 5 == 0) {
                canvas.drawText(b.day.toString(), cx, h - Ui.dp(context, 4f), labelPaint)
            }
        }
    }
}

/**
 * 统计页「近 N 个月收支」分组柱状图：每个月一组，收入绿柱 + 支出红柱，下方为月份标签。
 */
class MonthlyTrendChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val incomeColor = context.getColor(R.color.income)
    private val expenseColor = context.getColor(R.color.expense)
    private val gridColor = context.getColor(R.color.divider)
    private val labelColor = context.getColor(R.color.text_secondary)

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = gridColor
        strokeWidth = Ui.dp(context, 1f)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = labelColor
        textSize = Ui.sp(context, 11f)
        textAlign = Paint.Align.CENTER
    }

    private var buckets: List<MonthBucket> = emptyList()

    fun setData(list: List<MonthBucket>) {
        buckets = list
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val labelBand = Ui.dp(context, 22f)
        val topPad = Ui.dp(context, 10f)
        val baseline = h - labelBand
        val avail = baseline - topPad

        canvas.drawLine(0f, baseline, w, baseline, linePaint)
        if (buckets.isEmpty()) return
        var max = 0L
        for (b in buckets) {
            if (b.incomeCents > max) max = b.incomeCents
            if (b.expenseCents > max) max = b.expenseCents
        }
        if (max <= 0L) return
        canvas.drawLine(0f, topPad, w, topPad, linePaint)

        val n = buckets.size
        val slot = w / n
        val barW = minOf(Ui.dp(context, 14f), slot * 0.24f)
        val gap = minOf(Ui.dp(context, 4f), slot * 0.08f)
        val minBarH = Ui.dp(context, 3f)
        val radius = minOf(barW / 2f, Ui.dp(context, 4f))
        val rect = RectF()

        buckets.forEachIndexed { i, b ->
            val cx = slot * (i + 0.5f)
            if (b.incomeCents > 0L) {
                val bh = (b.incomeCents.toFloat() / max * avail).coerceAtLeast(minBarH)
                val left = cx - barW - gap / 2f
                rect.set(left, baseline - bh, left + barW, baseline)
                barPaint.color = incomeColor
                canvas.drawRoundRect(rect, radius, radius, barPaint)
            }
            if (b.expenseCents > 0L) {
                val bh = (b.expenseCents.toFloat() / max * avail).coerceAtLeast(minBarH)
                val left = cx + gap / 2f
                rect.set(left, baseline - bh, left + barW, baseline)
                barPaint.color = expenseColor
                canvas.drawRoundRect(rect, radius, radius, barPaint)
            }
            val showYear = i > 0 && buckets[i - 1].year != b.year
            val label = DateUtils.formatMonthShort(b.year, b.month0, showYear)
            canvas.drawText(label, cx, h - Ui.dp(context, 5f), labelPaint)
        }
    }
}

/**
 * 支出分类占比环形图：中心显示本月支出总额，各分类按统一配色绘制圆弧。
 */
class DonutChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val trackColor = context.getColor(R.color.track)
    private val centerLabelColor = context.getColor(R.color.text_secondary)
    private val centerValueColor = context.getColor(R.color.text_primary)

    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = centerLabelColor
        textSize = Ui.sp(context, 11f)
        textAlign = Paint.Align.CENTER
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = centerValueColor
        textSize = Ui.sp(context, 17f)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    /** 每一项：金额占比数据；颜色由外部统一传入（分类主色） */
    data class Slice(val cents: Long, val color: Int)

    private var slices: List<Slice> = emptyList()

    fun setData(list: List<Slice>) {
        slices = list
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val stroke = Ui.dp(context, 18f)
        val radius = (minOf(w, h) - stroke) / 2f - Ui.dp(context, 2f)
        val cx = w / 2f
        val cy = h / 2f
        arcPaint.strokeWidth = stroke
        val box = RectF(cx - radius, cy - radius, cx + radius, cy + radius)

        var total = 0L
        for (s in slices) if (s.cents > 0) total += s.cents

        arcPaint.color = trackColor
        canvas.drawArc(box, 0f, 360f, false, arcPaint)

        if (total > 0L) {
            val gapDeg = 2.2f
            var start = -90f
            for (s in slices) {
                if (s.cents <= 0L) continue
                val sweep = s.cents.toFloat() / total * 360f
                val drawSweep = if (slices.count { it.cents > 0 } > 1) (sweep - gapDeg).coerceAtLeast(0.6f) else sweep
                arcPaint.color = s.color
                canvas.drawArc(box, start + gapDeg / 2f, drawSweep, false, arcPaint)
                start += sweep
            }
        }

        // 中心文字：标签 + 金额
        canvas.drawText("本月支出", cx, cy - Ui.dp(context, 4f), labelPaint)
        val totalText = "¥" + Money.formatGrouped(total)
        var size = Ui.sp(context, 17f)
        valuePaint.textSize = size
        val maxWidth = radius * 2f - stroke * 2.2f
        while (size > Ui.sp(context, 11f) && valuePaint.measureText(totalText) > maxWidth) {
            size -= Ui.sp(context, 1f)
            valuePaint.textSize = size
        }
        canvas.drawText(totalText, cx, cy + Ui.dp(context, 16f), valuePaint)
    }
}
