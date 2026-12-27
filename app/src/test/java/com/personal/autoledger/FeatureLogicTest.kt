package com.personal.autoledger

import com.personal.autoledger.core.BudgetCalculator
import com.personal.autoledger.core.StatsCalculator
import com.personal.autoledger.model.BudgetMode
import com.personal.autoledger.model.Categories
import com.personal.autoledger.model.Origin
import com.personal.autoledger.model.SettleKind
import com.personal.autoledger.model.Transaction
import com.personal.autoledger.model.TxSource
import com.personal.autoledger.model.TxStatus
import com.personal.autoledger.model.TxType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/**
 * 预算（今日可花）、商家统计（含合并别名）、结算关联冲减趋势桶的纯逻辑测试。
 * 固定时区 Asia/Shanghai，保证不同机器结果一致。
 */
class FeatureLogicTest {

    private val zone: TimeZone = TimeZone.getTimeZone("Asia/Shanghai")

    private fun at(year: Int, month0: Int, day: Int, hour: Int = 12, minute: Int = 0): Long {
        val cal = Calendar.getInstance(zone)
        cal.clear()
        cal.set(year, month0, day, hour, minute, 0)
        return cal.timeInMillis
    }

    private fun txn(
        id: Long = 0L,
        amount: Long,
        type: TxType = TxType.EXPENSE,
        time: Long,
        status: TxStatus = TxStatus.CONFIRMED,
        category: String = if (type == TxType.INCOME) Categories.OTHER_INCOME else Categories.FOOD,
        merchant: String = "测试商户",
        linkId: Long = 0L,
        settleKind: String = SettleKind.NONE,
        aaPeople: Int = 1,
        budgetMode: String = BudgetMode.NORMAL
    ) = Transaction(
        id = id, amountCents = amount, type = type, merchant = merchant, txnTime = time,
        paymentMethod = "零钱", source = TxSource.WECHAT, category = category, remark = "",
        status = status, origin = Origin.MANUAL, linkId = linkId, settleKind = settleKind,
        aaPeople = aaPeople, budgetMode = budgetMode
    )

    // ---------------------------------------------------------------- 预算

    @Test
    fun budget_spentThrough_countsNormalSpreadExclude_andSubtractsSettlements() {
        val list = listOf(
            txn(id = 1, amount = 3000, time = at(2026, 11, 10, 10)),
            txn(id = 2, amount = 5000, time = at(2026, 11, 10, 11), budgetMode = BudgetMode.EXCLUDE),
            txn(id = 3, amount = 3100, time = at(2026, 11, 21, 9), budgetMode = BudgetMode.SPREAD),
            txn(id = 4, amount = 10000, type = TxType.INCOME, time = at(2026, 11, 5), category = Categories.SALARY),
            txn(id = 5, amount = 1000, type = TxType.INCOME, time = at(2026, 11, 12), linkId = 1, settleKind = SettleKind.REFUND),
            txn(id = 6, amount = 500, type = TxType.INCOME, time = at(2026, 11, 25), linkId = 3, settleKind = SettleKind.AA_REPAY)
        )
        // 12 月 9 日：尚无支出占用
        assertEquals(0L, BudgetCalculator.spentThrough(2026, 11, 9, list, zone))
        // 12 月 21 日：普通 3000 + 本月均摊第 1 天 282 − 退款 1000（AA 回款在 25 日，不计入）
        assertEquals(2282L, BudgetCalculator.spentThrough(2026, 11, 21, list, zone))
        // 12 月 25 日：3000 + 3100×5/11=1409 − 1000 − 500×5/11=227
        assertEquals(3182L, BudgetCalculator.spentThrough(2026, 11, 25, list, zone))
        // 12 月 31 日：均摊到月末正好全额 3100，AA 回款也全额冲减
        assertEquals(4600L, BudgetCalculator.spentThrough(2026, 11, 31, list, zone))
    }

    @Test
    fun budget_state_computesTodayAvailableAndUsagePercent() {
        val list = listOf(
            txn(id = 1, amount = 3000, time = at(2026, 11, 10, 10)),
            txn(id = 2, amount = 5000, time = at(2026, 11, 10, 11), budgetMode = BudgetMode.EXCLUDE),
            txn(id = 3, amount = 3100, time = at(2026, 11, 21, 9), budgetMode = BudgetMode.SPREAD),
            txn(id = 5, amount = 1000, type = TxType.INCOME, time = at(2026, 11, 12), linkId = 1, settleKind = SettleKind.REFUND),
            txn(id = 6, amount = 500, type = TxType.INCOME, time = at(2026, 11, 25), linkId = 3, settleKind = SettleKind.AA_REPAY)
        )
        val state = BudgetCalculator.state(100000, 2026, 11, at(2026, 11, 25, 12), list, zone)
        assertEquals(100000L, state.budgetCents)
        assertEquals(3182L, state.spentCents)
        assertEquals(96818L, state.remainingCents)
        assertEquals(7, state.remainingDays) // 25 日到 31 日含今天共 7 天
        assertEquals(96818L / 7, state.todayAvailableCents) // 向下取整到分
        assertEquals(3, state.usagePercent)
        assertEquals("2026年12月", state.monthTitle)

        // 未设置预算：可花 0、占比 0
        val noBudget = BudgetCalculator.state(0, 2026, 11, at(2026, 11, 25, 12), list, zone)
        assertEquals(0L, noBudget.todayAvailableCents)
        assertEquals(0, noBudget.usagePercent)

        // 月初第一天：剩余天数 = 整月天数
        val firstDay = BudgetCalculator.state(300000, 2026, 11, at(2026, 11, 1, 8), emptyList(), zone)
        assertEquals(31, firstDay.remainingDays)
        assertEquals(300000L / 31, firstDay.todayAvailableCents)

        // 支出超过预算：剩余与可花为 0，占比封顶 100
        val over = BudgetCalculator.state(1000, 2026, 11, at(2026, 11, 25, 12), list, zone)
        assertEquals(0L, over.remainingCents)
        assertEquals(0L, over.todayAvailableCents)
        assertEquals(100, over.usagePercent)
    }

    @Test
    fun budget_excludeSettlementForExcludedOriginal_doesNotReduceSpend() {
        val list = listOf(
            txn(id = 1, amount = 4000, time = at(2026, 11, 5), budgetMode = BudgetMode.EXCLUDE),
            txn(id = 2, amount = 1000, type = TxType.INCOME, time = at(2026, 11, 6), linkId = 1, settleKind = SettleKind.REFUND),
            txn(id = 3, amount = 2000, time = at(2026, 11, 7), budgetMode = BudgetMode.NORMAL)
        )
        assertEquals(2000L, BudgetCalculator.spentThrough(2026, 11, 10, list, zone))
    }

    // ---------------------------------------------------------------- 商家统计

    @Test
    fun merchantStats_mergesAliasesAndDeductsLinkedSettlements() {
        val expenses = listOf(
            txn(id = 1, amount = 2500, time = at(2026, 11, 5), merchant = "星巴克"),
            txn(id = 2, amount = 3000, time = at(2026, 11, 6), merchant = "星巴克咖啡"),
            txn(id = 3, amount = 1200, time = at(2026, 11, 7), merchant = "地铁", category = Categories.TRAFFIC),
            txn(id = 4, amount = 999, time = at(2026, 11, 8), merchant = "星巴克", status = TxStatus.PENDING),
            txn(id = 5, amount = 800, time = at(2026, 11, 9), merchant = "  ")
        )
        val all = expenses + listOf(
            txn(id = 10, amount = 500, type = TxType.INCOME, time = at(2026, 11, 10), linkId = 1, settleKind = SettleKind.REFUND),
            txn(id = 11, amount = 300, type = TxType.INCOME, time = at(2026, 11, 11), linkId = 2, settleKind = SettleKind.AA_REPAY),
            txn(id = 12, amount = 9000, type = TxType.INCOME, time = at(2026, 11, 12), category = Categories.SALARY),
            txn(id = 13, amount = 100, type = TxType.EXPENSE, time = at(2026, 11, 13), merchant = "星巴克", status = TxStatus.PENDING)
        )
        val stats = StatsCalculator.merchantStats(expenses, all, mapOf("星巴克咖啡" to "星巴克"))
        assertEquals(3, stats.size)
        val sb = stats.single { it.merchant == "星巴克" }
        assertEquals(2, sb.count)
        assertEquals(5500L, sb.grossCents)
        assertEquals(4700L, sb.netCents) // 5500 − 500 − 300
        assertEquals(2350L, sb.avgCents) // 4700 / 2
        val metro = stats.single { it.merchant == "地铁" }
        assertEquals(1, metro.count)
        assertEquals(1200L, metro.netCents)
        assertEquals(1200L, metro.avgCents)
        val blank = stats.single { it.merchant == "未识别商户" }
        assertEquals(1, blank.count)
        assertEquals(800L, blank.grossCents)
    }

    @Test
    fun merchantStats_noAliases_usesOriginalNames() {
        val expenses = listOf(
            txn(id = 1, amount = 2500, time = at(2026, 11, 5), merchant = "星巴克"),
            txn(id = 2, amount = 3000, time = at(2026, 11, 6), merchant = "星巴克咖啡")
        )
        val stats = StatsCalculator.merchantStats(expenses, expenses, emptyMap())
        assertEquals(2, stats.size)
        assertTrue(stats.any { it.merchant == "星巴克咖啡" && it.netCents == 3000L })
    }

    // ---------------------------------------------------------------- 趋势桶结算冲减

    @Test
    fun dailyAndMonthlyBuckets_linkedSettlementReducesExpenseNotIncome() {
        val list = listOf(
            txn(id = 1, amount = 2500, time = at(2026, 11, 1, 10)),
            txn(id = 2, amount = 500, type = TxType.INCOME, time = at(2026, 11, 1, 11), category = Categories.SALARY),
            txn(id = 3, amount = 1000, type = TxType.INCOME, time = at(2026, 11, 2, 9), linkId = 1, settleKind = SettleKind.REFUND),
            txn(id = 4, amount = 300, type = TxType.INCOME, time = at(2026, 11, 2, 10), category = Categories.OTHER_INCOME) // 普通收入
        )
        val daily = StatsCalculator.dailyBuckets(2026, 11, list, zone)
        assertEquals(2500L, daily[0].expenseCents)
        assertEquals(500L, daily[0].incomeCents)
        assertEquals(-1000L, daily[1].expenseCents) // 退款冲减当日支出，不计入收入
        assertEquals(300L, daily[1].incomeCents) // 普通收入正常计入

        // 3 个月窗口以 12 月（month0 = 11）为末月：index 0=10 月，1=11 月，2=12 月
        val monthly = StatsCalculator.monthlyBuckets(2026, 11, 3, list, zone)
        assertEquals(1500L, monthly[2].expenseCents) // 2500 − 1000 退款（退款不计为负收入）
        assertEquals(800L, monthly[2].incomeCents) // 500 + 300，退款不算收入
        assertEquals(11, monthly[2].month0)
    }

    @Test
    fun groupByDay_linkedSettlementReducesDailyExpense() {
        val list = listOf(
            txn(id = 1, amount = 2500, time = at(2026, 11, 5, 10)),
            txn(id = 2, amount = 1000, type = TxType.INCOME, time = at(2026, 11, 5, 18), linkId = 1, settleKind = SettleKind.AA_REPAY)
        )
        val groups = StatsCalculator.groupByDay(list, zone)
        assertEquals(1, groups.size)
        assertEquals(1500L, groups[0].expenseCents)
        assertEquals(0L, groups[0].incomeCents)
    }
}
