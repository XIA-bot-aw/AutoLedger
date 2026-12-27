package com.personal.autoledger

import com.personal.autoledger.core.CsvExporter
import com.personal.autoledger.core.CsvImporter
import com.personal.autoledger.core.DateUtils
import com.personal.autoledger.core.StatsCalculator
import com.personal.autoledger.model.Categories
import com.personal.autoledger.model.Origin
import com.personal.autoledger.model.Transaction
import com.personal.autoledger.model.TxSource
import com.personal.autoledger.model.TxStatus
import com.personal.autoledger.model.TxType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/**
 * 统计聚合（日/月趋势、按日分组、占比）与 CSV 备份恢复的纯逻辑测试。
 * 全部使用固定时区 Asia/Shanghai，避免测试机时区不同导致断言漂移。
 */
class StatsAndImportTest {

    private val zone: TimeZone = TimeZone.getTimeZone("Asia/Shanghai")

    private fun at(year: Int, month0: Int, day: Int, hour: Int = 12, minute: Int = 0): Long {
        val cal = Calendar.getInstance(zone)
        cal.clear()
        cal.set(year, month0, day, hour, minute, 0)
        return cal.timeInMillis
    }

    private fun txn(
        amount: Long,
        type: TxType = TxType.EXPENSE,
        time: Long,
        status: TxStatus = TxStatus.CONFIRMED,
        category: String = if (type == TxType.INCOME) Categories.SALARY else Categories.FOOD,
        merchant: String = "测试商户",
        source: TxSource = TxSource.WECHAT,
        method: String = "零钱",
        remark: String = ""
    ) = Transaction(
        amountCents = amount, type = type, merchant = merchant, txnTime = time,
        paymentMethod = method, source = source, category = category, remark = remark,
        status = status, origin = Origin.MANUAL
    )

    // ---------------------------------------------------------------- StatsCalculator

    @Test
    fun dailyBuckets_onlyConfirmedInTargetMonth_areAggregatedByDay() {
        val list = listOf(
            txn(2500, time = at(2026, 11, 1, 8)),
            txn(1500, time = at(2026, 11, 1, 20)),
            txn(800, type = TxType.INCOME, time = at(2026, 11, 1, 9)),
            txn(9999, status = TxStatus.PENDING, time = at(2026, 11, 2, 12)),
            txn(500, time = at(2026, 11, 15, 23, 59)),
            txn(700, time = at(2026, 10, 30, 23, 59)), // 上个月最后一天，不计入 12 月
            txn(600, time = at(2026, 12, 1, 0, 0)),   // 下个月第一天，不计入 12 月
            txn(0, time = at(2026, 11, 3, 10))        // 金额非正，忽略
        )
        val buckets = StatsCalculator.dailyBuckets(2026, 11, list, zone)
        assertEquals(31, buckets.size)
        assertEquals(4000L, buckets[0].expenseCents)
        assertEquals(800L, buckets[0].incomeCents)
        assertEquals(0L, buckets[1].expenseCents) // 待确认不计入
        assertEquals(500L, buckets[14].expenseCents)
        assertEquals(15, buckets[14].day)
        assertEquals("全年支出合计", 4500L, buckets.sumOf { it.expenseCents })
    }

    @Test
    fun dailyBuckets_februaryLength_followsLeapYear() {
        assertEquals(29, StatsCalculator.daysInMonth(2024, 1, zone))
        assertEquals(28, StatsCalculator.daysInMonth(2026, 1, zone))
        assertEquals(31, StatsCalculator.daysInMonth(2026, 11, zone))
        assertEquals(29, StatsCalculator.dailyBuckets(2024, 1, emptyList(), zone).size)
    }

    @Test
    fun monthlyBuckets_crossYearWindow_isOrderedOldestToNewest() {
        val list = listOf(
            txn(1000, time = at(2025, 11, 10)), // 2025-12（窗口第 1 个月）
            txn(2000, time = at(2026, 0, 5)),   // 2026-01（窗口第 2 个月）
            txn(3000, type = TxType.INCOME, time = at(2026, 3, 1)),   // 2026-04（窗口第 5 个月）
            txn(4000, time = at(2026, 3, 20)),
            txn(5000, time = at(2026, 3, 21), status = TxStatus.PENDING),
            txn(6000, time = at(2026, 5, 1))    // 窗口外（结束月的下个月）
        )
        val buckets = StatsCalculator.monthlyBuckets(2026, 4, 6, list, zone)
        assertEquals(6, buckets.size)
        assertEquals(2025, buckets[0].year); assertEquals(11, buckets[0].month0)
        assertEquals(2026, buckets[1].year); assertEquals(0, buckets[1].month0)
        assertEquals(2026, buckets[5].year); assertEquals(4, buckets[5].month0)
        assertEquals(1000L, buckets[0].expenseCents)
        assertEquals(2000L, buckets[1].expenseCents)
        assertEquals(3000L, buckets[4].incomeCents)
        assertEquals(4000L, buckets[4].expenseCents)
        assertEquals(0L, buckets[5].expenseCents) // 窗口外与待确认均不计
        assertEquals(7000L, buckets.sumOf { it.expenseCents })
        assertEquals(3000L, buckets.sumOf { it.incomeCents })
    }

    @Test
    fun monthlyBuckets_zeroCount_returnsEmpty() {
        assertTrue(StatsCalculator.monthlyBuckets(2026, 4, 0, emptyList(), zone).isEmpty())
    }

    @Test
    fun groupByDay_formsDescendingDayGroups_withDailyConfirmedSummary() {
        val day1 = at(2026, 11, 20, 9)
        val day1b = at(2026, 11, 20, 21)
        val day2 = at(2026, 11, 18, 13)
        // 输入已按时间倒序（与 DAO 查询一致）
        val list = listOf(
            txn(1200, time = day1b, status = TxStatus.PENDING), // 待确认：计入组内笔数，不计汇总
            txn(2000, time = day1),
            txn(500, type = TxType.INCOME, time = day1),
            txn(3000, time = day2)
        )
        val groups = StatsCalculator.groupByDay(list, zone)
        assertEquals(2, groups.size)
        assertEquals(3, groups[0].items.size)
        assertEquals(2000L, groups[0].expenseCents)
        assertEquals(500L, groups[0].incomeCents)
        assertEquals(at(2026, 11, 20, 0, 0), groups[0].dayStart) // 当天 00:00
        assertEquals(1, groups[1].items.size)
        assertEquals(3000L, groups[1].expenseCents)
        assertEquals(0L, groups[1].incomeCents)
        assertTrue("组按日期倒序", groups[0].dayStart > groups[1].dayStart)
    }

    @Test
    fun percent_roundsHalfUp_andClamps() {
        assertEquals(0, StatsCalculator.percent(0, 0))
        assertEquals(0, StatsCalculator.percent(5, 0))
        assertEquals(50, StatsCalculator.percent(50, 100))
        assertEquals(33, StatsCalculator.percent(1, 3))
        assertEquals(67, StatsCalculator.percent(2, 3))
        assertEquals(100, StatsCalculator.percent(100, 100))
        assertEquals(100, StatsCalculator.percent(500, 100))
    }

    @Test
    fun shiftMonth_handlesYearBoundaries() {
        assertEquals(2025, StatsCalculator.shiftMonth(2026, 0, -1)[0])
        assertEquals(11, StatsCalculator.shiftMonth(2026, 0, -1)[1])
        assertEquals(2027, StatsCalculator.shiftMonth(2026, 11, 1)[0])
        assertEquals(0, StatsCalculator.shiftMonth(2026, 11, 1)[1])
        assertEquals(2026, StatsCalculator.shiftMonth(2026, 5, -5)[0])
        assertEquals(0, StatsCalculator.shiftMonth(2026, 5, -5)[1])
    }

    // ---------------------------------------------------------------- CsvImporter

    private val trickyRows = listOf(
        txn(
            12345, type = TxType.EXPENSE, time = at(2026, 11, 15, 8, 30),
            merchant = "星巴克, 上海\"旗舰\"店", category = Categories.FOOD,
            source = TxSource.WECHAT, method = "零钱", remark = "第一行\n第二行,带逗号\"引号\""
        ),
        txn(
            800000, type = TxType.INCOME, time = at(2026, 11, 1, 0, 0),
            merchant = "某某科技有限公司", category = Categories.SALARY,
            source = TxSource.ALIPAY, method = "余额宝", remark = ""
        ),
        txn(
            5000, type = TxType.EXPENSE, time = at(2026, 11, 20, 23, 59),
            merchant = " 前后有空格 ", category = Categories.SHOPPING,
            source = TxSource.ALIPAY, method = "花呗", remark = "待确认", status = TxStatus.PENDING
        )
    )

    @Test
    fun csvRoundTrip_restoresAllFieldsAndTrickyCharacters() {
        val csv = CsvExporter.toCsv(trickyRows, zone)
        val result = CsvImporter.parse(csv, zone, now = 1_800_000_000_000L)
        assertEquals(0, result.skipped)
        assertEquals(3, result.rows.size)

        val first = result.rows[0]
        assertEquals(12345L, first.amountCents)
        assertEquals(TxType.EXPENSE, first.type)
        assertEquals("星巴克, 上海\"旗舰\"店", first.merchant)
        assertEquals(Categories.FOOD, first.category)
        assertEquals(TxSource.WECHAT, first.source)
        assertEquals("零钱", first.paymentMethod)
        assertEquals("第一行\n第二行,带逗号\"引号\"", first.remark)
        assertEquals(TxStatus.CONFIRMED, first.status)
        assertEquals(at(2026, 11, 15, 8, 30), first.txnTime)
        assertEquals(Origin.MANUAL, first.origin)

        val second = result.rows[1]
        assertEquals(TxType.INCOME, second.type)
        assertEquals(800000L, second.amountCents)
        assertEquals(Categories.SALARY, second.category)
        assertEquals(TxSource.ALIPAY, second.source)
        assertEquals(TxStatus.CONFIRMED, second.status)

        val third = result.rows[2]
        assertEquals("前后有空格", third.merchant)
        assertEquals(TxStatus.PENDING, third.status)
        assertEquals(Categories.SHOPPING, third.category)
    }

    @Test
    fun csvParse_skipsInvalidRows_andFallsBackInvalidCategory() {
        val csv = CsvExporter.BOM +
            "交易时间,类型,金额(元),商户,分类,支付方式,来源,状态,备注\r\n" +
            "2026-11-15 08:30:00,支出,-12.50,便利店,餐饮美食,零钱,微信支付,已入账,\r\n" +
            "2026-11-15 09:00:00,转账,10.00,坏类型,餐饮美食,零钱,微信支付,已入账,\r\n" +
            "2026-11-15 10:00:00,支出,abc,坏金额,餐饮美食,零钱,微信支付,已入账,\r\n" +
            "2026-11-15 11:00:00,支出,20.00,收入分类误用,工资收入,零钱,微信支付,已入账,\r\n" +
            "不是时间,支出,30.00,坏时间,餐饮美食,零钱,微信支付,已入账,\r\n" +
            "2026-11-16 00:00:00,收入,100.00,工资,不存在的分类,银行卡,支付宝,未知状态,\r\n" +
            "\r\n"
        val result = CsvImporter.parse(csv, zone, now = 123L)
        assertEquals(3, result.skipped)
        assertEquals(3, result.rows.size)

        val negative = result.rows[0]
        assertEquals(1250L, negative.amountCents) // "-12.50" 归一化为正金额
        assertEquals(TxType.EXPENSE, negative.type)
        assertEquals(Categories.FOOD, negative.category)

        // 支出却带收入分类 → 回退为默认支出分类，但不丢弃
        val wrongCategory = result.rows[1]
        assertEquals(2000L, wrongCategory.amountCents)
        assertEquals(TxType.EXPENSE, wrongCategory.type)
        assertEquals(Categories.DEFAULT, wrongCategory.category)

        val income = result.rows[2]
        assertEquals(TxType.INCOME, income.type)
        assertEquals(Categories.OTHER_INCOME, income.category) // 收入非法分类回退到其他收入
        assertEquals(TxSource.ALIPAY, income.source)
        assertEquals(TxStatus.CONFIRMED, income.status) // 非「待确认」一律按已入账恢复
        assertEquals(123L, income.createdAt)
    }

    @Test
    fun csvParse_missingRequiredHeader_returnsNothing() {
        val csv = "时间,类型,金额\r\n2026-11-15 08:30:00,支出,10.00\r\n"
        val result = CsvImporter.parse(csv, zone)
        assertTrue(result.rows.isEmpty())
        assertEquals(1, result.skipped)
        assertTrue(CsvImporter.parse("", zone).rows.isEmpty())
        assertTrue(CsvImporter.parse("   ", zone).rows.isEmpty())
    }

    @Test
    fun csvParse_acceptsAlternativeAmountHeaderAndTimestampFormat() {
        // 宽松兼容：金额列名为「金额」，时间缺少秒
        val csv = "交易时间,类型,金额,商户,分类\r\n2026-11-15 08:30,支出,9.90,早餐店,餐饮美食\r\n"
        val result = CsvImporter.parse(csv, zone)
        assertEquals(0, result.skipped)
        assertEquals(1, result.rows.size)
        assertEquals(990L, result.rows[0].amountCents)
        assertNotNull(DateUtils.parseDateTime("2026-11-15 08:30", zone))
        assertNull(DateUtils.parseDateTime("2026-13-40 99:99", zone))
    }
}
