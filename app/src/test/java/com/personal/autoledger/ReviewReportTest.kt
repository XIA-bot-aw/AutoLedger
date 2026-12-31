package com.personal.autoledger

import android.app.AlertDialog
import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import com.personal.autoledger.core.RuleCoverageCalculator
import com.personal.autoledger.core.ReviewCalculator
import com.personal.autoledger.core.MatchSource
import com.personal.autoledger.model.Categories
import com.personal.autoledger.model.CategoryRule
import com.personal.autoledger.model.Observation
import com.personal.autoledger.model.Origin
import com.personal.autoledger.model.SettleKind
import com.personal.autoledger.model.Transaction
import com.personal.autoledger.model.TxSource
import com.personal.autoledger.model.TxStatus
import com.personal.autoledger.model.TxType
import com.personal.autoledger.ui.ReviewActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import java.util.Calendar
import java.util.TimeZone

/**
 * 分类效果与复盘测试：规则命中率（用户规则 / 内置关键词 / 未命中 / 规则与人工分类不一致）、
 * 月度复盘（净支出、环比、分类结构、商户 Top、待确认积压）与复盘页面的真实渲染。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReviewReportTest {

    private lateinit var app: App
    private val dao get() = app.dao

    @Before
    fun setUp() {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"))
        app = RuntimeEnvironment.getApplication() as App
        val db = app.db.writableDatabase
        db.delete("transactions", null, null)
        db.delete("merchant_alias", null, null)
        db.delete("rules", "priority = ?", arrayOf(CategoryRule.PRIORITY_USER.toString()))
        app.getSharedPreferences("autoledger_status", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun idleUntil(timeoutMs: Long = 5000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(20)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun at(y: Int, m0: Int, d: Int, h: Int = 12): Long {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai"))
        cal.clear()
        cal.set(y, m0, d, h, 0, 0)
        return cal.timeInMillis
    }

    private fun txn(
        merchant: String,
        amount: Long,
        category: String,
        time: Long,
        type: TxType = TxType.EXPENSE,
        status: TxStatus = TxStatus.CONFIRMED,
        id: Long = 0L,
        linkId: Long = 0L,
        settleKind: String = SettleKind.NONE
    ): Transaction = Transaction(
        id = id,
        amountCents = amount,
        type = type,
        merchant = merchant,
        txnTime = time,
        paymentMethod = "零钱",
        source = TxSource.WECHAT,
        category = category,
        remark = "",
        status = status,
        linkId = linkId,
        settleKind = settleKind
    )

    private fun userRule(keyword: String, category: String, id: Long = 1L) =
        CategoryRule(id, keyword, category, CategoryRule.PRIORITY_USER)

    private val builtin = listOf(
        CategoryRule(101, "星巴克", Categories.FOOD, CategoryRule.PRIORITY_BUILTIN),
        CategoryRule(102, "地铁", Categories.TRAFFIC, CategoryRule.PRIORITY_BUILTIN)
    )

    // ---------------------------------------------------------------- 规则命中率

    @Test
    fun coverageSeparatesUserAndBuiltinHits() {
        val txns = listOf(
            txn("星巴克咖啡", 3200, Categories.FOOD, at(2026, 11, 10)),
            txn("地铁四号线", 500, Categories.TRAFFIC, at(2026, 11, 11)),
            txn("我的小店", 1800, Categories.SHOPPING, at(2026, 11, 12))
        )
        val coverage = RuleCoverageCalculator.analyze(txns, listOf(userRule("我的小店", Categories.SHOPPING)), builtin)

        assertEquals(3, coverage.total)
        assertEquals(1, coverage.userHits)
        assertEquals(2, coverage.builtinHits)
        assertEquals(0, coverage.misses)
        assertEquals(3, coverage.hits)
        assertEquals(100, coverage.autoRate)
        assertTrue(coverage.keywordHits.any { it.keyword == "我的小店" && it.source == MatchSource.USER })
        assertTrue(coverage.keywordHits.any { it.keyword == "星巴克" && it.source == MatchSource.BUILTIN })
    }

    @Test
    fun coverageListsMissMerchantsByCountAndAmount() {
        val txns = listOf(
            txn("楼下小店", 1800, Categories.DEFAULT, at(2026, 11, 1)),
            txn("楼下小店", 2200, Categories.DEFAULT, at(2026, 11, 2)),
            txn("青竹书斋", 900, Categories.DEFAULT, at(2026, 11, 3)),
            txn("星巴克", 3000, Categories.FOOD, at(2026, 11, 4))
        )
        val coverage = RuleCoverageCalculator.analyze(txns, emptyList(), builtin)

        assertEquals(3, coverage.misses)
        assertEquals(25, coverage.autoRate)
        assertEquals(1, coverage.builtinHits)
        assertEquals("楼下小店", coverage.missMerchants.first().merchant)
        assertEquals(2, coverage.missMerchants.first().count)
        assertEquals(4000L, coverage.missMerchants.first().amountCents)
        assertEquals("青竹书斋", coverage.missMerchants[1].merchant)
    }

    @Test
    fun coverageFlagsMismatchBetweenRuleAndActualCategory() {
        // 规则给「餐饮美食」，但人工改成了「购物消费」→ 需要复核
        val txns = listOf(
            txn("星巴克", 3000, Categories.SHOPPING, at(2026, 11, 5)),
            txn("星巴克", 2000, Categories.SHOPPING, at(2026, 11, 6)),
            txn("地铁", 400, Categories.TRAFFIC, at(2026, 11, 7))
        )
        val coverage = RuleCoverageCalculator.analyze(txns, emptyList(), builtin)

        assertEquals(2, coverage.mismatches)
        val item = coverage.mismatchCases.first()
        assertEquals("星巴克", item.merchant)
        assertEquals("星巴克", item.keyword)
        assertEquals(Categories.FOOD, item.ruleCategory)
        assertEquals(Categories.SHOPPING, item.actualCategory)
        assertEquals(2, item.count)
    }

    @Test
    fun coverageIgnoresPendingAndZeroAmountRecords() {
        val txns = listOf(
            txn("楼下小店", 1800, Categories.DEFAULT, at(2026, 11, 8), status = TxStatus.PENDING),
            txn("楼下小店", 0, Categories.DEFAULT, at(2026, 11, 8)),
            txn("星巴克", 3000, Categories.FOOD, at(2026, 11, 9))
        )
        val coverage = RuleCoverageCalculator.analyze(txns, emptyList(), builtin)

        assertEquals("待确认与金额为 0 的记录不计入命中率", 1, coverage.total)
        assertEquals(100, coverage.autoRate)
        assertEquals(0, coverage.misses)
    }

    @Test
    fun coverageAutoRateIsRoundedPercent() {
        val txns = (1..3).map { txn("星巴克", 1000, Categories.FOOD, at(2026, 11, it)) } +
            txn("楼下小店", 1000, Categories.DEFAULT, at(2026, 11, 4))
        val coverage = RuleCoverageCalculator.analyze(txns, emptyList(), builtin)
        assertEquals(4, coverage.total)
        assertEquals(1, coverage.misses)
        assertEquals(75, coverage.autoRate)
    }

    @Test
    fun coverageIgnoresIncomeRecords() {
        // 收入（工资 / 退款）不计入命中率：收入分类只有两类，与商户关键词规则关系不大，
        // 否则「星巴克」的退款会被算成「星巴克未命中」
        val txns = listOf(
            txn("星巴克", 3000, Categories.FOOD, at(2026, 11, 3)),
            txn("某公司", 800000, Categories.SALARY, at(2026, 11, 4), type = TxType.INCOME),
            txn("星巴克", 500, Categories.OTHER_INCOME, at(2026, 11, 5), type = TxType.INCOME)
        )
        val coverage = RuleCoverageCalculator.analyze(txns, emptyList(), builtin)

        assertEquals("只统计已入账支出", 1, coverage.total)
        assertEquals(1, coverage.builtinHits)
        assertEquals(0, coverage.misses)
        assertEquals(100, coverage.autoRate)
        assertTrue(coverage.missMerchants.isEmpty())
    }

    @Test
    fun changePercentIsNotClampedToOneHundred() {
        // 结余从负数转正时涨跌幅会远超 100%，不能截断成 100%
        assertEquals(492, com.personal.autoledger.core.changePercent(1192800L, -304500L))
        assertEquals(100, com.personal.autoledger.core.changePercent(2000L, 1000L))
        assertEquals(50, com.personal.autoledger.core.changePercent(500L, 1000L))
        assertEquals(0, com.personal.autoledger.core.changePercent(1000L, 0L))
    }

    // ---------------------------------------------------------------- 月度复盘

    @Test
    fun reviewComputesNetExpenseAndIncome() {
        val month = listOf(
            txn("星巴克", 3000, Categories.FOOD, at(2026, 11, 3), id = 1),
            txn("地铁", 1000, Categories.TRAFFIC, at(2026, 11, 4), id = 2),
            // 退款冲减原消费，不计入收入
            txn("星巴克", 500, Categories.FOOD, at(2026, 11, 5), type = TxType.INCOME, id = 3,
                linkId = 1, settleKind = SettleKind.REFUND),
            txn("公司", 800000, Categories.SALARY, at(2026, 11, 6), type = TxType.INCOME)
        )
        val review = ReviewCalculator.build(2026, 11, month, emptyList(), emptyList(), emptyList(), builtin)

        assertEquals(3000L + 1000L - 500L, review.expenseCents)
        assertEquals(800000L, review.incomeCents)
        assertEquals(800000L - 3500L, review.balanceCents)
        assertEquals(4, review.txnCount)
        assertEquals("有记录的日期为 3、4、5、6 日", 4, review.activeDays)
    }

    @Test
    fun reviewComparesWithPreviousMonth() {
        val current = listOf(txn("星巴克", 500000, Categories.FOOD, at(2026, 11, 3)))
        val previous = listOf(
            txn("星巴克", 250000, Categories.FOOD, at(2026, 10, 3)),
            txn("星巴克", 250000, Categories.FOOD, at(2026, 10, 4))
        )
        val review = ReviewCalculator.build(2026, 11, current, previous, emptyList(), emptyList(), builtin)

        assertEquals(500000L, review.expenseCents)
        assertEquals(500000L, review.prevExpenseCents)
        assertEquals(1, review.txnCount)
        assertEquals(2, review.prevTxnCount)
        assertTrue(review.toText().contains("上月 ¥5,000.00"))
        assertTrue(review.toText().contains("持平"))
    }

    @Test
    fun reviewCategoryChangesCoverBothMonths() {
        val current = listOf(
            txn("星巴克", 5000, Categories.FOOD, at(2026, 11, 3)),
            txn("地铁", 1000, Categories.TRAFFIC, at(2026, 11, 4))
        )
        val previous = listOf(
            txn("星巴克", 3000, Categories.FOOD, at(2026, 10, 3)),
            txn("租房", 20000, Categories.HOUSING, at(2026, 10, 4))
        )
        val review = ReviewCalculator.build(2026, 11, current, previous, emptyList(), emptyList(), builtin)

        val food = review.categoryChanges.first { it.category == Categories.FOOD }
        assertEquals(5000L, food.currentCents)
        assertEquals(3000L, food.previousCents)
        assertEquals(2000L, food.deltaCents)
        // 本月没有的住房分类也要保留（显示为下降），便于看出结构变化
        val housing = review.categoryChanges.first { it.category == Categories.HOUSING }
        assertEquals(0L, housing.currentCents)
        assertEquals(20000L, housing.previousCents)
        assertTrue(review.topCategoryChanges().any { it.category == Categories.HOUSING })
    }

    @Test
    fun reviewMerchantsAndPendingStats() {
        val pending = listOf(
            txn("楼下小店", 1800, Categories.DEFAULT, at(2026, 11, 8), status = TxStatus.PENDING),
            txn("楼下小店", 2200, Categories.DEFAULT, at(2026, 11, 9), status = TxStatus.PENDING),
            txn("", 900, Categories.DEFAULT, at(2026, 11, 10), status = TxStatus.PENDING)
        )
        val month = listOf(
            txn("星巴克", 6000, Categories.FOOD, at(2026, 11, 3)),
            txn("星巴克", 3000, Categories.FOOD, at(2026, 11, 4))
        ) + pending
        val review = ReviewCalculator.build(2026, 11, month, emptyList(), pending, emptyList(), builtin)

        assertEquals("待确认记录不计入商户排行", 1, review.topMerchants.size)
        assertEquals("星巴克", review.topMerchants.first().merchant)
        assertEquals(9000L, review.topMerchants.first().netCents)
        assertEquals(4500L, review.topMerchants.first().avgCents)
        assertEquals(3, review.pendingTotal)
        assertEquals(3, review.pendingThisMonth)
        assertEquals("缺少商户的待确认记录不能直接批量确认", 2, review.pendingReady)
        assertEquals("楼下小店", review.pendingMerchants.first().merchant)
        assertEquals(2, review.pendingMerchants.first().count)
    }

    @Test
    fun reviewTextMentionsKeySections() {
        val month = listOf(
            txn("星巴克", 6000, Categories.FOOD, at(2026, 11, 3)),
            txn("楼下小店", 1800, Categories.DEFAULT, at(2026, 11, 8), status = TxStatus.PENDING)
        )
        val review = ReviewCalculator.build(2026, 11, month, emptyList(), emptyList(), emptyList(), builtin)
        val text = review.toText()

        assertTrue(text.contains("2026年12月 记账复盘"))
        assertTrue(text.contains("自动分类效果"))
        assertTrue(text.contains("规则命中率 100%"))
        assertTrue(text.contains("支出结构"))
        assertTrue(text.contains("待确认"))
        assertFalse(text.contains("需复核规则"))
    }

    // ---------------------------------------------------------------- 复盘页面

    @Test
    fun reviewActivityRendersCoverageAndSwitchesMonth() {
        val now = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai"))
        val today = now.timeInMillis
        dao.ingest(Observation(TxSource.WECHAT, TxType.EXPENSE, 3200, "星巴克", "零钱", today, false, Origin.PAGE, "账单详情", today))
        // 手动记一笔未命中关键词的支出（已入账），用于验证未命中列表
        manualExpense("楼下小店", 1800, today - 60_000)

        val controller = Robolectric.buildActivity(ReviewActivity::class.java).setup()
        val activity = controller.get()
        idleUntil { activity.findViewById<TextView>(R.id.review_rate).text.toString() != "--%" }

        assertEquals("50%", activity.findViewById<TextView>(R.id.review_rate).text.toString())
        assertTrue(activity.findViewById<TextView>(R.id.review_rate_sub).text.contains("1 / 2"))
        // 未命中商户出现在列表里（可点击加规则）
        val missList = activity.findViewById<LinearLayout>(R.id.review_miss_list)
        assertEquals(1, missList.childCount)
        assertTrue(viewContainsText(missList, "楼下小店"))

        // 回看上个月：本月数据不参与统计
        activity.findViewById<View>(R.id.review_month_prev).performClick()
        idleUntil { activity.findViewById<TextView>(R.id.review_expense).text.toString() == "¥0.00" }
        assertEquals("¥0.00", activity.findViewById<TextView>(R.id.review_expense).text.toString())

        // 回到本月（下个月按钮）
        activity.findViewById<View>(R.id.review_month_next).performClick()
        idleUntil { activity.findViewById<TextView>(R.id.review_expense).text.toString() != "¥0.00" }
        controller.pause().stop().destroy()
    }

    @Test
    fun reviewActivityMissRowOpensRuleDialogPrefilled() {
        manualExpense("楼下小店", 1800, System.currentTimeMillis())

        val controller = Robolectric.buildActivity(ReviewActivity::class.java).setup()
        val activity = controller.get()
        idleUntil { activity.findViewById<LinearLayout>(R.id.review_miss_list).childCount == 1 }

        val row = activity.findViewById<LinearLayout>(R.id.review_miss_list).getChildAt(0)
        row.performClick()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull(dialog)
        val input = dialog!!.findViewById<EditText>(R.id.dlg_rule_keyword)
        assertNotNull(input)
        assertEquals("未命中商户应预填到规则关键词", "楼下小店", input.text.toString())

        val spinner = dialog.findViewById<Spinner>(R.id.dlg_rule_category)
        spinner.setSelection(Categories.ALL.indexOf(Categories.SHOPPING))
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()

        idleUntil { dao.getRules(CategoryRule.PRIORITY_USER).isNotEmpty() }
        val rules = dao.getRules(CategoryRule.PRIORITY_USER)
        assertEquals(1, rules.size)
        assertEquals("楼下小店", rules[0].keyword)
        assertEquals(Categories.SHOPPING, rules[0].category)
        // 加完规则后命中率刷新为 100%
        idleUntil { activity.findViewById<TextView>(R.id.review_rate).text.toString() == "100%" }
        assertEquals("100%", activity.findViewById<TextView>(R.id.review_rate).text.toString())
        controller.pause().stop().destroy()
    }

    /** 手动记一笔已入账支出（不受关键词分类影响），用于构造「规则未命中」的样本 */
    private fun manualExpense(merchant: String, amount: Long, time: Long): Long =
        dao.addManualTransaction(
            Transaction(
                amountCents = amount,
                type = TxType.EXPENSE,
                merchant = merchant,
                txnTime = time,
                paymentMethod = "零钱",
                source = TxSource.WECHAT,
                category = Categories.DEFAULT,
                remark = "",
                status = TxStatus.CONFIRMED
            )
        )

    private fun viewContainsText(v: View?, text: String): Boolean {
        if (v == null) return false
        if (v is TextView && v.text?.toString()?.contains(text) == true) return true
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                if (viewContainsText(v.getChildAt(i), text)) return true
            }
        }
        return false
    }
}
