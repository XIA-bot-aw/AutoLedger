package com.personal.autoledger

import com.personal.autoledger.core.CsvExporter
import com.personal.autoledger.core.CsvImporter
import com.personal.autoledger.core.DateUtils
import com.personal.autoledger.data.LedgerDao
import com.personal.autoledger.model.Categories
import com.personal.autoledger.model.CategoryRule
import com.personal.autoledger.model.Origin
import com.personal.autoledger.model.Transaction
import com.personal.autoledger.model.TxSource
import com.personal.autoledger.model.TxStatus
import com.personal.autoledger.model.TxType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

/**
 * 新版账单页筛选、备份恢复与本地数据管理（清空）的真实 SQLite 测试。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupAndFilterTest {

    private lateinit var app: App
    private val dao get() = app.dao
    private val zone: TimeZone = TimeZone.getTimeZone("Asia/Shanghai")

    private fun at(year: Int, month0: Int, day: Int, hour: Int = 12, minute: Int = 0): Long {
        val cal = Calendar.getInstance(zone)
        cal.clear()
        cal.set(year, month0, day, hour, minute, 0)
        return cal.timeInMillis
    }

    private fun tx(
        amount: Long,
        type: TxType,
        time: Long,
        merchant: String,
        category: String,
        source: TxSource = TxSource.WECHAT,
        method: String = "零钱",
        status: TxStatus = TxStatus.CONFIRMED,
        remark: String = ""
    ) = Transaction(
        amountCents = amount, type = type, merchant = merchant, txnTime = time,
        paymentMethod = method, source = source, category = category, remark = remark,
        status = status, origin = Origin.MANUAL
    )

    private fun seed(): List<Transaction> = listOf(
        tx(2500, TxType.EXPENSE, at(2026, 10, 5, 10), "星巴克", Categories.FOOD, remark = "早餐咖啡"),
        tx(1200, TxType.EXPENSE, at(2026, 10, 6, 12), "地铁", Categories.TRAFFIC, TxSource.ALIPAY, "余额宝"),
        tx(3500, TxType.EXPENSE, at(2026, 10, 20, 18), "100%果汁店", Categories.FOOD, remark = "聚会"),
        tx(900, TxType.EXPENSE, at(2026, 11, 1, 0, 30), "便利店", Categories.FOOD, remark = "a_b"),
        tx(500000, TxType.INCOME, at(2026, 10, 10, 9), "公司", Categories.SALARY, TxSource.ALIPAY, "银行卡", remark = "11月工资"),
        tx(700, TxType.EXPENSE, at(2026, 10, 15, 9), "楼下小店", Categories.FOOD, status = TxStatus.PENDING),
        tx(800, TxType.EXPENSE, at(2026, 10, 16, 9), "axb 商店", Categories.SHOPPING)
    )

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication() as App
        val db = app.db.writableDatabase
        db.delete("transactions", null, null)
        db.delete("rules", "priority = ?", arrayOf(CategoryRule.PRIORITY_USER.toString()))
    }

    @After
    fun tearDown() {
        app.db.close()
    }

    @Test
    fun filteredQuery_combinesTypeCategoryRangeAndKeyword() {
        assertEquals(7, dao.importTransactions(seed()))

        assertEquals(7, dao.queryTransactionsFiltered().size)
        assertEquals(6, dao.queryTransactionsFiltered(type = TxType.EXPENSE).size)
        assertEquals(1, dao.queryTransactionsFiltered(type = TxType.INCOME).size)
        assertEquals(4, dao.queryTransactionsFiltered(category = Categories.FOOD).size)
        assertEquals(4, dao.queryTransactionsFiltered(type = TxType.EXPENSE, category = Categories.FOOD).size)
        assertEquals(0, dao.queryTransactionsFiltered(type = TxType.INCOME, category = Categories.FOOD).size)

        val nov = DateUtils.monthRange(2026, 10, zone)
        // 2026-11 内：E1、E2、E3、E5、E6、E7 共 6 条（E4 在 12 月）
        assertEquals(6, dao.queryTransactionsFiltered(startMs = nov[0], endMs = nov[1]).size)
        assertEquals(4, dao.queryTransactionsFiltered(type = TxType.EXPENSE, category = Categories.FOOD).size)

        // 关键词匹配商户 / 分类 / 支付方式 / 备注
        assertEquals(1, dao.queryTransactionsFiltered(keyword = "星巴克").size)
        assertEquals(1, dao.queryTransactionsFiltered(keyword = "工资").size)
        assertEquals(1, dao.queryTransactionsFiltered(keyword = "聚会").size)
        assertEquals(1, dao.queryTransactionsFiltered(keyword = "余额宝").size)
        assertEquals(0, dao.queryTransactionsFiltered(keyword = "不存在的词").size)
        // 空白关键词视为不筛选
        assertEquals(7, dao.queryTransactionsFiltered(keyword = "   ").size)

        // 组合筛选：11 月 + 支出 + 餐饮 + 关键词「零钱」 → 星巴克、100%果汁店、楼下小店(待确认也属于账单记录)
        val combined = dao.queryTransactionsFiltered(
            type = TxType.EXPENSE, category = Categories.FOOD,
            startMs = nov[0], endMs = nov[1], keyword = "零钱"
        )
        assertEquals(3, combined.size)
        // 结果按交易时间倒序
        assertEquals(listOf("100%果汁店", "楼下小店", "星巴克"), combined.map { it.merchant })
    }

    @Test
    fun keywordFilter_escapesLikeWildcards() {
        assertEquals(7, dao.importTransactions(seed()))
        // % 必须按字面匹配，只命中「100%果汁店」
        val percent = dao.queryTransactionsFiltered(keyword = "%")
        assertEquals(1, percent.size)
        assertEquals("100%果汁店", percent[0].merchant)
        // _ 必须按字面匹配：只命中备注为 a_b 的便利店，不命中「axb 商店」
        val underscore = dao.queryTransactionsFiltered(keyword = "a_b")
        assertEquals(1, underscore.size)
        assertEquals("便利店", underscore[0].merchant)
        // 反斜杠同样按字面处理，不抛异常
        assertEquals(0, dao.queryTransactionsFiltered(keyword = "\\").size)
    }

    @Test
    fun recentAndConfirmedBetween_obeyOrderAndStatus() {
        assertEquals(7, dao.importTransactions(seed()))
        val recent = dao.recentTransactions(2)
        assertEquals(listOf("便利店", "100%果汁店"), recent.map { it.merchant })
        assertTrue(dao.recentTransactions(0).isEmpty())

        val nov = DateUtils.monthRange(2026, 10, zone)
        val confirmed = dao.confirmedBetween(nov[0], nov[1])
        assertEquals(5, confirmed.size) // 排除待确认的楼下小店与 12 月的便利店
        assertTrue(confirmed.all { it.status == TxStatus.CONFIRMED })
        for (i in 1 until confirmed.size) {
            assertTrue("按时间正序", confirmed[i].txnTime >= confirmed[i - 1].txnTime)
        }
        assertEquals(0, dao.confirmedBetween(nov[0], nov[1]).count { it.merchant == "楼下小店" })
    }

    @Test
    fun monthSummaryAndCategoryStats_onlyCountConfirmed() {
        assertEquals(7, dao.importTransactions(seed()))
        val nov = DateUtils.monthRange(2026, 10, zone)
        val summary = dao.monthSummary(nov[0], nov[1])
        assertEquals(500000L, summary.incomeCents)
        assertEquals(8000L, summary.expenseCents) // 2500 + 1200 + 3500 + 800
        assertEquals(1, summary.pendingCount)
        assertEquals(492000L, summary.balanceCents)

        val stats = dao.categoryStats(nov[0], nov[1])
        assertEquals(listOf(Categories.FOOD, Categories.TRAFFIC, Categories.SHOPPING), stats.map { it.category })
        assertEquals(6000L, stats[0].totalCents)
        assertEquals(1200L, stats[1].totalCents)
        assertEquals(800L, stats[2].totalCents)
    }

    @Test
    fun importTransactions_skipsInvalidRows() {
        val rows = listOf(
            tx(1000, TxType.EXPENSE, at(2026, 10, 1), "正常商户", Categories.FOOD),
            tx(0, TxType.EXPENSE, at(2026, 10, 1), "零金额", Categories.FOOD),
            tx(-50, TxType.EXPENSE, at(2026, 10, 1), "负金额", Categories.FOOD),
            tx(2000, TxType.EXPENSE, at(2026, 10, 1), "分类不匹配", Categories.SALARY),
            tx(3000, TxType.INCOME, at(2026, 10, 1), "收入误用支出分类", Categories.FOOD),
            tx(4000, TxType.INCOME, at(2026, 10, 1), " 合法收入 ", Categories.OTHER_INCOME)
        )
        assertEquals(2, dao.importTransactions(rows))
        assertEquals(2, dao.transactionCount())
        val income = dao.queryTransactionsFiltered(type = TxType.INCOME).single()
        assertEquals("合法收入", income.merchant) // 商户名经过清洗
        assertTrue(dao.queryTransactionsFiltered(keyword = "零金额").isEmpty())
        assertEquals(0, dao.importTransactions(emptyList()))
    }

    @Test
    fun exportThenImportAfterClear_restoresRecords() {
        assertEquals(7, dao.importTransactions(seed()))
        dao.addRule("我的小店", Categories.SHOPPING, CategoryRule.PRIORITY_USER)
        val exported = CsvExporter.toCsv(dao.queryAll(), zone)

        // 清空流水，不影响用户规则
        assertEquals(7, dao.clearAllTransactions())
        assertEquals(0, dao.transactionCount())
        assertEquals(1, dao.userRuleCount())
        assertTrue(dao.queryPending().isEmpty())

        val parsed = CsvImporter.parse(exported, zone, now = 1_800_000_000_000L)
        assertEquals(0, parsed.skipped)
        assertEquals(7, parsed.rows.size)
        assertEquals(7, dao.importTransactions(parsed.rows))

        val restored = dao.queryTransactionsFiltered()
        assertEquals(7, restored.size)
        val starbucks = restored.single { it.merchant == "星巴克" }
        assertEquals(2500L, starbucks.amountCents)
        assertEquals(Categories.FOOD, starbucks.category)
        assertEquals("零钱", starbucks.paymentMethod)
        assertEquals(TxSource.WECHAT, starbucks.source)
        assertEquals("早餐咖啡", starbucks.remark)
        assertEquals(TxStatus.CONFIRMED, starbucks.status)
        assertEquals(at(2026, 10, 5, 10), starbucks.txnTime)
        // 待确认状态在导出/恢复后保持不变
        assertEquals(TxStatus.PENDING, restored.single { it.merchant == "楼下小店" }.status)
        // 收入记录完整恢复
        val salary = restored.single { it.merchant == "公司" }
        assertEquals(TxType.INCOME, salary.type)
        assertEquals(Categories.SALARY, salary.category)
        assertEquals(TxSource.ALIPAY, salary.source)
        assertTrue(salary.amountCents == 500000L)
        assertFalse(restored.any { it.merchant.isEmpty() })
    }
}
