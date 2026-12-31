package com.personal.autoledger.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.personal.autoledger.App
import com.personal.autoledger.R
import com.personal.autoledger.core.CategoryChange
import com.personal.autoledger.core.DateUtils
import com.personal.autoledger.core.MonthlyReview
import com.personal.autoledger.core.ReviewCalculator
import com.personal.autoledger.core.StatsCalculator
import com.personal.autoledger.core.changePercent
import com.personal.autoledger.model.CategoryRule
import com.personal.autoledger.parse.Money

/**
 * 分类效果与月度复盘：用与自动记账同源的规则重跑所选月份已入账记录，给出规则命中率、
 * 未命中商户（可一键加规则）、需复核规则，以及月度收支对比、支出结构与待确认积压。
 * 全部计算在本机完成，不联网。
 */
class ReviewActivity : Activity() {

    private val dao get() = App.instance.dao
    private val io get() = App.instance.io
    private val main get() = App.instance.main

    private var monthOffset = 0
    private var request = 0
    private var latest: MonthlyReview? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(ThemeController.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeController.applyWindow(this)
        setContentView(R.layout.activity_review)
        Ui.applyInsets(findViewById(R.id.review_root))

        findViewById<View>(R.id.review_back).setOnClickListener { finish() }
        findViewById<View>(R.id.review_month_prev).setOnClickListener {
            monthOffset -= 1
            refresh()
        }
        findViewById<View>(R.id.review_month_next).setOnClickListener {
            if (monthOffset < 0) {
                monthOffset += 1
                refresh()
            }
        }
        findViewById<View>(R.id.review_pending_go).setOnClickListener {
            startActivity(Intent(this, PendingActivity::class.java))
        }
        findViewById<View>(R.id.review_copy).setOnClickListener { copyReport() }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val now = DateUtils.currentYearMonth()
        val ym = StatsCalculator.shiftMonth(now[0], now[1], monthOffset)
        val prevYm = StatsCalculator.shiftMonth(ym[0], ym[1], -1)
        findViewById<TextView>(R.id.review_month).text = DateUtils.formatMonthTitle(ym[0], ym[1])
        val next = findViewById<ImageView>(R.id.review_month_next)
        next.alpha = if (monthOffset < 0) 1f else 0.3f
        next.isEnabled = monthOffset < 0

        val range = DateUtils.monthRange(ym[0], ym[1])
        val prevRange = DateUtils.monthRange(prevYm[0], prevYm[1])
        val req = ++request
        io.execute {
            val monthTxns = dao.queryTransactionsFiltered(startMs = range[0], endMs = range[1])
            val prevTxns = dao.queryTransactionsFiltered(startMs = prevRange[0], endMs = prevRange[1])
            val pending = dao.queryPending()
            val userRules = dao.getRules(CategoryRule.PRIORITY_USER)
            val builtinRules = dao.getRules(CategoryRule.PRIORITY_BUILTIN)
            val aliases = dao.getMerchantAliases()
            val review = ReviewCalculator.build(
                ym[0], ym[1], monthTxns, prevTxns, pending, userRules, builtinRules, aliases
            )
            main.post {
                if (isFinishing || req != request) return@post
                render(review)
            }
        }
    }

    private fun render(review: MonthlyReview) {
        latest = review
        val coverage = review.coverage

        findViewById<TextView>(R.id.review_rate).text = "${coverage.autoRate}%"
        findViewById<TextView>(R.id.review_rate_sub).text =
            "${coverage.hits} / ${coverage.total} 笔由规则自动归类"
        findViewById<TextView>(R.id.review_hits).text =
            "用户规则 ${coverage.userHits} 笔 · 内置关键词 ${coverage.builtinHits} 笔 · 未命中 ${coverage.misses} 笔"

        val mismatchNote = findViewById<TextView>(R.id.review_mismatch_note)
        if (coverage.mismatches > 0) {
            mismatchNote.visibility = View.VISIBLE
            mismatchNote.text =
                "其中 ${coverage.mismatches} 笔的规则分类与你记录的分类不一致，说明规则该改或分类该统一，见下方「需要复核的规则」。"
        } else {
            mismatchNote.visibility = View.GONE
        }

        renderMissMerchants(review)
        renderMismatches(review)
        renderSummary(review)
        renderCategories(review)
        renderMerchants(review)
        renderPending(review)
    }

    // ------------------------------------------------------------------ 未命中商户（可一键加规则）

    private fun renderMissMerchants(review: MonthlyReview) {
        val container = findViewById<LinearLayout>(R.id.review_miss_list)
        val empty = findViewById<TextView>(R.id.review_miss_empty)
        container.removeAllViews()
        val misses = review.coverage.missMerchants
        if (misses.isEmpty()) {
            empty.visibility = View.VISIBLE
            empty.text = if (review.coverage.total == 0) {
                "这个月还没有已入账记录"
            } else {
                "这个月所有已入账记录都命中了规则，命中率 100%"
            }
            return
        }
        empty.visibility = View.GONE
        val inflater = LayoutInflater.from(this)
        for (case in misses) {
            val row = inflater.inflate(R.layout.item_review_row, container, false)
            row.findViewById<TextView>(R.id.row_title).text = case.merchant
            row.findViewById<TextView>(R.id.row_sub).text = "未命中任何规则 · 共 ¥${Money.formatGrouped(case.amountCents)}"
            row.findViewById<TextView>(R.id.row_value).text = "${case.count} 笔"
            row.setOnClickListener { addRuleFor(case.merchant) }
            container.addView(row)
        }
    }

    private fun addRuleFor(merchant: String) {
        RuleDialogs.showAddRule(this, "为「$merchant」添加规则", null, merchant) { keyword, category ->
            io.execute {
                val ok = dao.addRule(keyword, category, CategoryRule.PRIORITY_USER)
                main.post {
                    toast(if (ok) "已添加规则：$keyword → $category" else "添加失败：关键词为空或分类不合法")
                    if (ok) refresh()
                }
            }
        }
    }

    // ------------------------------------------------------------------ 需要复核的规则

    private fun renderMismatches(review: MonthlyReview) {
        val title = findViewById<View>(R.id.review_mismatch_title)
        val card = findViewById<View>(R.id.review_mismatch_card)
        val container = findViewById<LinearLayout>(R.id.review_mismatch_list)
        container.removeAllViews()
        val cases = review.coverage.mismatchCases
        if (cases.isEmpty()) {
            title.visibility = View.GONE
            card.visibility = View.GONE
            return
        }
        title.visibility = View.VISIBLE
        card.visibility = View.VISIBLE
        val inflater = LayoutInflater.from(this)
        for (case in cases) {
            val row = inflater.inflate(R.layout.item_review_row, container, false)
            row.findViewById<TextView>(R.id.row_title).text = case.merchant
            row.findViewById<TextView>(R.id.row_sub).text =
                "命中「${case.keyword}」→ 规则给「${case.ruleCategory}」，实际记为「${case.actualCategory}」"
            row.findViewById<TextView>(R.id.row_value).text = "${case.count} 笔"
            row.setOnClickListener {
                startActivity(Intent(this, RulesActivity::class.java))
            }
            container.addView(row)
        }
    }

    // ------------------------------------------------------------------ 月度复盘汇总

    private fun renderSummary(review: MonthlyReview) {
        findViewById<TextView>(R.id.review_expense).text = "¥" + Money.formatGrouped(review.expenseCents)
        findViewById<TextView>(R.id.review_income).text = "¥" + Money.formatGrouped(review.incomeCents)
        findViewById<TextView>(R.id.review_balance).text = "¥" + Money.formatGrouped(review.balanceCents)
        findViewById<TextView>(R.id.review_expense_delta).text =
            deltaText(review.expenseCents, review.prevExpenseCents)
        findViewById<TextView>(R.id.review_income_delta).text =
            deltaText(review.incomeCents, review.prevIncomeCents)
        findViewById<TextView>(R.id.review_balance_delta).text =
            deltaText(review.balanceCents, review.prevBalanceCents)
        findViewById<TextView>(R.id.review_meta).text =
            "共 ${review.txnCount} 笔（上月 ${review.prevTxnCount} 笔）· 有记账 ${review.activeDays} 天 · " +
                "日均支出 ¥${Money.formatGrouped(review.dailyAverageCents)}"
    }

    /** 环比文案：与上月对比的涨跌（百分比不截断到 100%），上月无数据时说明原因 */
    private fun deltaText(current: Long, previous: Long): String {
        if (previous == 0L) return if (current == 0L) "与上月持平" else "上月无数据"
        val diff = current - previous
        if (diff == 0L) return "与上月持平"
        val arrow = if (diff > 0) "↑" else "↓"
        return "较上月 $arrow${changePercent(current, previous)}%（" +
            (if (diff > 0) "+" else "-") + "¥" + Money.formatGrouped(kotlin.math.abs(diff)) + "）"
    }

    private fun renderCategories(review: MonthlyReview) {
        val container = findViewById<LinearLayout>(R.id.review_category_list)
        val empty = findViewById<TextView>(R.id.review_category_empty)
        container.removeAllViews()
        val changes = review.categoryChanges
        if (changes.isEmpty()) {
            empty.visibility = View.VISIBLE
            return
        }
        empty.visibility = View.GONE
        val total = changes.sumOf { it.currentCents }
        val inflater = LayoutInflater.from(this)
        for (change in changes) {
            val row = inflater.inflate(R.layout.item_category_stat, container, false)
            val percent = StatsCalculator.percent(change.currentCents, total)
            val color = CategoryStyle.color(this, change.category)
            row.findViewById<View>(R.id.cat_dot).backgroundTintList =
                android.content.res.ColorStateList.valueOf(color)
            row.findViewById<TextView>(R.id.cat_name).text = change.category
            row.findViewById<TextView>(R.id.cat_value).text =
                "¥${Money.formatGrouped(change.currentCents)} · $percent% · ${categoryDelta(change)}"
            row.findViewById<android.widget.ProgressBar>(R.id.cat_bar).progress = percent
            container.addView(row)
        }
    }

    private fun categoryDelta(change: CategoryChange): String {
        val diff = change.deltaCents
        if (change.previousCents == 0L) return if (change.currentCents > 0) "本月新增" else "—"
        if (diff == 0L) return "持平"
        val arrow = if (diff > 0) "↑" else "↓"
        return "$arrow¥${Money.formatGrouped(kotlin.math.abs(diff))}"
    }

    private fun renderMerchants(review: MonthlyReview) {
        val container = findViewById<LinearLayout>(R.id.review_merchant_list)
        val empty = findViewById<TextView>(R.id.review_merchant_empty)
        container.removeAllViews()
        if (review.topMerchants.isEmpty()) {
            empty.visibility = View.VISIBLE
            return
        }
        empty.visibility = View.GONE
        val inflater = LayoutInflater.from(this)
        for (stat in review.topMerchants) {
            val row = inflater.inflate(R.layout.item_review_row, container, false)
            row.findViewById<TextView>(R.id.row_title).text = stat.merchant
            row.findViewById<TextView>(R.id.row_sub).text =
                "${stat.count} 笔 · 客单价 ¥${Money.formatGrouped(stat.avgCents)}"
            row.findViewById<TextView>(R.id.row_value).text = "¥" + Money.formatGrouped(stat.netCents)
            row.isClickable = false
            container.addView(row)
        }
    }

    private fun renderPending(review: MonthlyReview) {
        findViewById<TextView>(R.id.review_pending_main).text =
            if (review.pendingTotal == 0) "没有待确认记录" else "积压 ${review.pendingTotal} 笔待确认"
        findViewById<TextView>(R.id.review_pending_sub).text =
            if (review.pendingTotal == 0) {
                "本月新增 0 笔；采集与分类链路没有留下待补全的记录"
            } else {
                "本月新增 ${review.pendingThisMonth} 笔 · 其中 ${review.pendingReady} 笔可直接批量确认，" +
                    "其余需要在待确认页补全商户"
            }
        val merchants = findViewById<TextView>(R.id.review_pending_merchants)
        if (review.pendingMerchants.isEmpty()) {
            merchants.visibility = View.GONE
        } else {
            merchants.visibility = View.VISIBLE
            merchants.text = "集中在：" + review.pendingMerchants.joinToString("、") {
                "${it.merchant}（${it.count} 笔）"
            }
        }
        findViewById<View>(R.id.review_pending_go).visibility =
            if (review.pendingTotal == 0) View.GONE else View.VISIBLE
    }

    // ------------------------------------------------------------------ 复制复盘文本

    private fun copyReport() {
        val review = latest ?: run {
            toast("数据还在统计中，请稍后再试")
            return
        }
        val text = review.toText()
        if (text.isEmpty()) {
            toast("暂无可复制的复盘内容")
            return
        }
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("记账复盘", text))
            toast("已复制复盘文本，可粘贴到任意笔记")
        } catch (t: Throwable) {
            toast("复制失败：系统剪贴板不可用")
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}
