package com.personal.autoledger

import com.personal.autoledger.core.CategoryEngine
import com.personal.autoledger.core.DateUtils
import com.personal.autoledger.model.Categories
import com.personal.autoledger.model.CategoryRule
import com.personal.autoledger.model.Observation
import com.personal.autoledger.model.Origin
import com.personal.autoledger.model.TxSource
import com.personal.autoledger.model.TxStatus
import com.personal.autoledger.model.TxType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 使用 Robolectric 在 JVM 上跑真实 SQLite，验证：
 * 通知 → 页面补充 → 去重合并 → 分类 → 入库 → 统计 → 人工确认/修改/删除 的完整数据链路。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LedgerFlowTest {

    private lateinit var app: App
    private val dao get() = app.dao

    private val monthStart: Long = DateUtils.monthRange(2026, 11)[0]
    private val monthEnd: Long = DateUtils.monthRange(2026, 11)[1]
    private val t0: Long = monthStart + 14L * 24 * 3600 * 1000 + 5 * 3600 * 1000 // 当月 15 日 05:00 UTC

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

    private fun notifyWechatExpense(amount: Long, at: Long = t0, merchant: String = "") = Observation(
        source = TxSource.WECHAT, type = TxType.EXPENSE, amountCents = amount, merchant = merchant,
        paymentMethod = "", txnTime = at, timeInferred = true, origin = Origin.NOTIFY,
        rawText = "微信支付 已支付¥" + amount / 100, observedAt = at
    )

    private fun pageWechatExpense(
        amount: Long,
        merchant: String,
        at: Long = t0,
        observedAt: Long = t0 + 25 * 60_000L,
        method: String = "零钱"
    ) = Observation(
        source = TxSource.WECHAT, type = TxType.EXPENSE, amountCents = amount, merchant = merchant,
        paymentMethod = method, txnTime = at, timeInferred = false, origin = Origin.PAGE,
        rawText = "账单详情 交易对方 $merchant", observedAt = observedAt
    )

    @Test
    fun notificationCreatesPendingThenPageMergesAndConfirms() {
        val r1 = dao.ingest(notifyWechatExpense(2500))
        assertTrue(r1.inserted)
        assertEquals(TxStatus.PENDING, r1.status)
        assertEquals(Categories.DEFAULT, r1.category)
        assertEquals(1, dao.pendingCount())
        assertEquals(2500L, dao.getById(r1.id)!!.amountCents)

        // 25 分钟后用户打开账单详情页，页面给出明确交易时间 t0，与通知时间一致 → 合并
        val r2 = dao.ingest(pageWechatExpense(2500, "星巴克咖啡"))
        assertFalse(r2.inserted)
        assertEquals(r1.id, r2.id)
        assertTrue(r2.statusChanged)
        assertEquals(TxStatus.CONFIRMED, r2.status)
        assertEquals(Categories.FOOD, r2.category)

        val txn = dao.getById(r1.id)!!
        assertEquals("星巴克咖啡", txn.merchant)
        assertEquals("零钱", txn.paymentMethod)
        assertEquals(t0, txn.txnTime)
        assertFalse(txn.timeInferred)
        assertEquals(0, dao.pendingCount())
        assertEquals(1, dao.queryTransactions().size)

        // 同一页面事件再次回调（完全重复）→ 不新增、不改变状态
        val r3 = dao.ingest(pageWechatExpense(2500, "星巴克咖啡"))
        assertFalse(r3.inserted)
        assertFalse(r3.statusChanged)
        assertEquals(1, dao.queryTransactions().size)
    }

    @Test
    fun differentMerchantWithSameAmountNearbyIsNotMerged() {
        dao.ingest(pageWechatExpense(2500, "星巴克咖啡", at = t0, observedAt = t0))
        val r2 = dao.ingest(pageWechatExpense(2500, "麦当劳", at = t0 + 60_000L, observedAt = t0 + 60_000L))
        assertTrue(r2.inserted)
        assertEquals(2, dao.queryTransactions().size)
        assertEquals(Categories.FOOD, r2.category)
    }

    @Test
    fun userRuleOverridesBuiltinAndNewRuleAppliesToNextIngest() {
        val before = dao.getRules(CategoryRule.PRIORITY_BUILTIN).size
        assertEquals(CategoryEngine.BUILTIN.size, before)

        dao.ingest(pageWechatExpense(1000, "星巴克咖啡", observedAt = t0))
        assertEquals(Categories.FOOD, dao.queryTransactions().first().category)

        assertTrue(dao.addRule("星巴克", Categories.SHOPPING, CategoryRule.PRIORITY_USER))
        // 同关键词覆盖内置规则：条数不变，分类改变
        assertTrue(dao.addRule("星巴克", Categories.SHOPPING, CategoryRule.PRIORITY_BUILTIN))
        assertEquals(before, dao.getRules(CategoryRule.PRIORITY_BUILTIN).size)
        assertEquals(
            Categories.SHOPPING,
            dao.getRules(CategoryRule.PRIORITY_BUILTIN).first { it.keyword == "星巴克" }.category
        )

        val r = dao.ingest(pageWechatExpense(1000, "星巴克咖啡", at = t0 + 3600_000L, observedAt = t0 + 3600_000L))
        assertEquals(Categories.SHOPPING, r.category)
        assertEquals(TxStatus.CONFIRMED, r.status)
    }

    @Test
    fun pageObservationFromUnknownMerchantStaysPending() {
        val obs = Observation(
            TxSource.ALIPAY, TxType.EXPENSE, 1200, "", "余额宝", t0, false, Origin.PAGE, "账单详情 -12.00", t0
        )
        val r = dao.ingest(obs)
        assertTrue(r.inserted)
        assertEquals(TxStatus.PENDING, r.status)
        assertEquals(Categories.DEFAULT, r.category)
    }

    @Test
    fun confirmPendingValidatesInputAndSavesRule() {
        val r = dao.ingest(notifyWechatExpense(3000))
        assertEquals(TxStatus.PENDING, r.status)

        // 非法输入被拒绝
        assertFalse(dao.confirmPending(r.id, "   ", 3000, t0, Categories.FOOD, "", "", false))
        assertFalse(dao.confirmPending(r.id, "菜市场", 0, t0, Categories.FOOD, "", "", false))
        assertFalse(dao.confirmPending(r.id, "菜市场", 3000, t0, Categories.SALARY, "", "", false))
        assertEquals(TxStatus.PENDING, dao.getById(r.id)!!.status)

        assertTrue(dao.confirmPending(r.id, "菜市场", 3200, t0 + 120_000L, Categories.FOOD, "零钱", "手动核对", true))
        val txn = dao.getById(r.id)!!
        assertEquals(TxStatus.CONFIRMED, txn.status)
        assertEquals("菜市场", txn.merchant)
        assertEquals(3200L, txn.amountCents)
        assertEquals(t0 + 120_000L, txn.txnTime)
        assertFalse(txn.timeInferred)
        assertEquals(Categories.FOOD, txn.category)
        assertEquals("手动核对", txn.remark)
        assertEquals(0, dao.pendingCount())

        val userRules = dao.getRules(CategoryRule.PRIORITY_USER)
        assertTrue(userRules.any { it.keyword == "菜市场" && it.category == Categories.FOOD })
    }

    @Test
    fun updateCategoryUpdateTransactionAndDelete() {
        val page = dao.ingest(pageWechatExpense(2500, "星巴克咖啡", observedAt = t0))
        val id = page.id

        assertTrue(dao.updateCategory(id, Categories.ENTERTAINMENT, true))
        assertEquals(Categories.ENTERTAINMENT, dao.getById(id)!!.category)
        assertTrue(dao.getRules(CategoryRule.PRIORITY_USER).any { it.keyword == "星巴克咖啡" && it.category == Categories.ENTERTAINMENT })
        // 收入分类不能用于支出记录
        assertFalse(dao.updateCategory(id, Categories.SALARY, false))

        assertEquals(
            TxStatus.CONFIRMED,
            dao.updateTransaction(id, "星巴克", 2600, Categories.FOOD, "花呗", "备注", false)
        )
        val updated = dao.getById(id)!!
        assertEquals("星巴克", updated.merchant)
        assertEquals(2600L, updated.amountCents)
        assertEquals("花呗", updated.paymentMethod)
        assertEquals("备注", updated.remark)
        assertEquals(Categories.FOOD, updated.category)

        assertNull(dao.updateTransaction(id, "星巴克", -5, Categories.FOOD, "", "", false))
        assertTrue(dao.deleteTransaction(id))
        assertNull(dao.getById(id))
        assertEquals(0, dao.queryTransactions().size)
    }

    @Test
    fun editingPendingInDetailKeepsPendingUntilConfirmed() {
        val r = dao.ingest(notifyWechatExpense(3000))
        assertEquals(
            TxStatus.PENDING,
            dao.updateTransaction(r.id, "菜市场", 3000, Categories.FOOD, "", "", false)
        )
        assertEquals(TxStatus.PENDING, dao.getById(r.id)!!.status)
        assertTrue(dao.confirmPending(r.id, "菜市场", 3000, t0, Categories.FOOD, "", "", false))
        assertEquals(TxStatus.CONFIRMED, dao.getById(r.id)!!.status)
        // 已入账后仍可在流水详情中修改分类，状态保持已入账
        assertEquals(
            TxStatus.CONFIRMED,
            dao.updateTransaction(r.id, "菜市场", 3000, Categories.SHOPPING, "", "", false)
        )
        assertEquals(Categories.SHOPPING, dao.getById(r.id)!!.category)
    }

    @Test
    fun monthlyStatsAndFiltersCountOnlyConfirmed() {
        // 已入账支出：餐饮 25.00 + 交通 8.00；已入账收入：工资 5000.00；待确认：一笔 99.00（不计入统计）
        dao.ingest(pageWechatExpense(2500, "星巴克咖啡", observedAt = t0))
        val traffic = Observation(
            TxSource.ALIPAY, TxType.EXPENSE, 800, "滴滴出行", "余额宝", t0 + 3600_000L, false, Origin.PAGE, "账单详情", t0
        )
        assertEquals(Categories.TRAFFIC, dao.ingest(traffic).category)
        val salary = Observation(
            TxSource.ALIPAY, TxType.INCOME, 500000, "XX公司工资代发", "", t0 + 7200_000L, false, Origin.PAGE, "账单详情", t0
        )
        assertEquals(Categories.SALARY, dao.ingest(salary).category)
        dao.ingest(notifyWechatExpense(9900, at = t0 + 10_800_000L))

        val summary = dao.monthSummary(monthStart, monthEnd)
        assertEquals(500000L, summary.incomeCents)
        assertEquals(3300L, summary.expenseCents)
        assertEquals(500000L - 3300L, summary.balanceCents)
        assertEquals(1, summary.pendingCount)

        val stats = dao.categoryStats(monthStart, monthEnd)
        assertEquals(2, stats.size)
        assertEquals(Categories.FOOD, stats[0].category)
        assertEquals(2500L, stats[0].totalCents)
        assertEquals(Categories.TRAFFIC, stats[1].category)

        // 筛选：仅支出 2 笔已入账 + 1 笔待确认
        assertEquals(3, dao.queryTransactions(TxType.EXPENSE, null).size)
        assertEquals(1, dao.queryTransactions(TxType.INCOME, null).size)
        assertEquals(1, dao.queryTransactions(null, Categories.FOOD).size)
        assertEquals(1, dao.queryPending().size)
        // 按时间倒序
        val all = dao.queryTransactions()
        assertNotNull(all.firstOrNull())
        for (i in 0 until all.size - 1) assertTrue(all[i].txnTime >= all[i + 1].txnTime)
    }

    @Test
    fun rulesAddDeleteAndValidation() {
        val builtinBefore = dao.getRules(CategoryRule.PRIORITY_BUILTIN).size
        assertFalse(dao.addRule("   ", Categories.FOOD, CategoryRule.PRIORITY_BUILTIN))
        assertFalse(dao.addRule("测试", "不存在的分类", CategoryRule.PRIORITY_BUILTIN))
        assertFalse(dao.addRule("测试", Categories.FOOD, 99))
        assertTrue(dao.addRule("测试关键词", Categories.FOOD, CategoryRule.PRIORITY_BUILTIN))
        assertEquals(builtinBefore + 1, dao.getRules(CategoryRule.PRIORITY_BUILTIN).size)
        val added = dao.getRules(CategoryRule.PRIORITY_BUILTIN).first { it.keyword == "测试关键词" }

        // 用另一种大小写重复添加同一关键词：应覆盖而不是新增
        assertTrue(dao.addRule("测试关键词", Categories.SHOPPING, CategoryRule.PRIORITY_BUILTIN))
        assertEquals(builtinBefore + 1, dao.getRules(CategoryRule.PRIORITY_BUILTIN).size)
        assertEquals(Categories.SHOPPING, dao.getRules(CategoryRule.PRIORITY_BUILTIN).first { it.keyword == "测试关键词" }.category)

        val addedAgain = dao.getRules(CategoryRule.PRIORITY_BUILTIN).first { it.keyword == "测试关键词" }
        assertTrue(dao.deleteRule(addedAgain.id))
        assertEquals(builtinBefore, dao.getRules(CategoryRule.PRIORITY_BUILTIN).size)
    }
}
