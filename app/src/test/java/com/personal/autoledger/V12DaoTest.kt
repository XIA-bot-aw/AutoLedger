package com.personal.autoledger

import android.content.Context
import com.personal.autoledger.core.CsvImporter
import com.personal.autoledger.core.StatsCalculator
import com.personal.autoledger.data.DbHelper
import com.personal.autoledger.data.LedgerDao
import com.personal.autoledger.model.BudgetMode
import com.personal.autoledger.model.Categories
import com.personal.autoledger.model.CategoryRule
import com.personal.autoledger.model.Observation
import com.personal.autoledger.model.Origin
import com.personal.autoledger.model.SettleKind
import com.personal.autoledger.model.Transaction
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
import java.util.Calendar
import java.util.TimeZone

/**
 * v1.2.0 数据层测试（Robolectric + 真实 SQLite）：
 * 手动记账与疑似重复、结算关联（退款 / AA 回款）与上限校验、预算方式与 AA 人数、
 * 商家合并别名、银行卡去重、数据库 v1→v2 升级迁移与 CSV 增量导入。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class V12DaoTest {

    private lateinit var app: App
    private val dao get() = app.dao
    private val zone: TimeZone = TimeZone.getTimeZone("Asia/Shanghai")

    private fun at(year: Int, month0: Int, day: Int, hour: Int = 12, minute: Int = 0): Long {
        val cal = Calendar.getInstance(zone)
        cal.clear()
        cal.set(year, month0, day, hour, minute, 0)
        return cal.timeInMillis
    }

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication() as App
        val db = app.db.writableDatabase
        db.delete("transactions", null, null)
        db.delete("merchant_alias", null, null)
        db.delete("rules", "priority = ?", arrayOf(CategoryRule.PRIORITY_USER.toString()))
        Prefs.setBudgetCents(0)
    }

    @After
    fun tearDown() {
        app.db.close()
    }

    private fun addExpense(
        amount: Long,
        time: Long,
        merchant: String = "星巴克",
        category: String = Categories.FOOD,
        method: String = "零钱"
    ): Long {
        val id = dao.addManualTransaction(
            Transaction(
                amountCents = amount, type = TxType.EXPENSE, merchant = merchant, txnTime = time,
                paymentMethod = method, source = TxSource.WECHAT, category = category, remark = "",
                status = TxStatus.CONFIRMED
            )
        )
        assertTrue("新增支出失败", id > 0)
        return id
    }

    private fun addIncome(
        amount: Long,
        time: Long,
        merchant: String = "退款",
        category: String = Categories.OTHER_INCOME
    ): Long {
        val id = dao.addManualTransaction(
            Transaction(
                amountCents = amount, type = TxType.INCOME, merchant = merchant, txnTime = time,
                paymentMethod = "零钱", source = TxSource.WECHAT, category = category, remark = "",
                status = TxStatus.CONFIRMED
            )
        )
        assertTrue("新增收入失败", id > 0)
        return id
    }

    // ---------------------------------------------------------------- 手动记账

    @Test
    fun manualTransaction_cleansFieldsAndValidates() {
        val time = at(2026, 11, 10, 12)
        val id = dao.addManualTransaction(
            Transaction(
                amountCents = 2500, type = TxType.EXPENSE, merchant = "  星巴克  ", txnTime = time,
                paymentMethod = "  零钱  ", source = TxSource.WECHAT, category = Categories.FOOD,
                remark = "  午饭  ", status = TxStatus.PENDING, linkId = 99,
                settleKind = SettleKind.REFUND, budgetMode = BudgetMode.SPREAD
            )
        )
        assertTrue(id > 0)
        val t = dao.getById(id)!!
        assertEquals("星巴克", t.merchant)
        assertEquals("零钱", t.paymentMethod)
        assertEquals("午饭", t.remark)
        assertEquals(TxStatus.CONFIRMED, t.status)
        assertEquals(Origin.MANUAL, t.origin)
        assertEquals(0L, t.linkId)
        assertEquals(SettleKind.NONE, t.settleKind)
        assertEquals(BudgetMode.NORMAL, t.budgetMode)
        assertFalse(t.timeInferred)

        // 金额非法
        assertEquals(
            -1L,
            dao.addManualTransaction(
                Transaction(
                    amountCents = 0, type = TxType.EXPENSE, merchant = "x", txnTime = time,
                    paymentMethod = "", source = TxSource.WECHAT, category = Categories.FOOD,
                    remark = "", status = TxStatus.CONFIRMED
                )
            )
        )
        // 分类与类型不匹配（支出不能用工资收入分类）
        assertEquals(
            -1L,
            dao.addManualTransaction(
                Transaction(
                    amountCents = 100, type = TxType.EXPENSE, merchant = "x", txnTime = time,
                    paymentMethod = "", source = TxSource.WECHAT, category = Categories.SALARY,
                    remark = "", status = TxStatus.CONFIRMED
                )
            )
        )
        // 商户留空 → 占位名
        val blankId = addExpense(300, time, merchant = "   ")
        assertEquals("未填写商户", dao.getById(blankId)!!.merchant)
    }

    @Test
    fun findPotentialDuplicates_filtersByTypeAmountAndWindow() {
        val t0 = at(2026, 11, 10, 12)
        val first = addExpense(2500, t0)
        val second = addExpense(2500, t0 + 2 * 60_000L)
        // 同额不同时间（超过 3 分钟）与不同类型
        addExpense(2500, t0 + 10 * 60_000L)
        addIncome(2500, t0)

        val dup = dao.findPotentialDuplicates(TxType.EXPENSE, 2500, t0 + 60_000L)
        assertEquals(2, dup.size)
        assertEquals(setOf(first, second), dup.map { it.id }.toSet())

        // excludeId 排除自身
        val excluding = dao.findPotentialDuplicates(TxType.EXPENSE, 2500, t0 + 60_000L, excludeId = first)
        assertEquals(listOf(second), excluding.map { it.id })

        // 金额不同不提示
        assertTrue(dao.findPotentialDuplicates(TxType.EXPENSE, 2501, t0).isEmpty())
        // 窗口可调
        assertEquals(1, dao.findPotentialDuplicates(TxType.EXPENSE, 2500, t0, windowMs = 30_000L).size)
    }

    // ---------------------------------------------------------------- 结算关联

    @Test
    fun linkSettlement_enforcesStatusAndAmountCap() {
        val t0 = at(2026, 11, 15, 12)
        val expense = addExpense(10000, t0)
        val refund = addIncome(3000, t0 + 3_600_000L)
        val aa = addIncome(5000, t0 + 7_200_000L)
        val extra = addIncome(3000, t0 + 10_800_000L)
        val otherExpense = addExpense(20000, t0 + 60_000L)

        // 非已入账 / 类型不对 / 跨类型
        val pendingId = dao.ingest(
            Observation(
                source = TxSource.WECHAT, type = TxType.EXPENSE, amountCents = 5555, merchant = "",
                paymentMethod = "", txnTime = t0 + 24 * 3_600_000L, timeInferred = true,
                origin = Origin.NOTIFY, rawText = "微信支付 已支付¥55.55", observedAt = t0
            )
        ).id
        assertEquals(TxStatus.PENDING, dao.getById(pendingId)!!.status)
        assertFalse(dao.linkSettlement(refund, pendingId, SettleKind.REFUND))
        assertFalse(dao.linkSettlement(expense, otherExpense, SettleKind.REFUND))
        assertFalse(dao.linkSettlement(refund, expense, SettleKind.NONE))
        assertFalse(dao.linkSettlement(refund, expense, "OTHER"))
        assertFalse(dao.linkSettlement(99999, expense, SettleKind.REFUND))

        // 正常关联
        assertTrue(dao.linkSettlement(refund, expense, SettleKind.REFUND))
        val refundAfter = dao.getById(refund)!!
        assertEquals(expense, refundAfter.linkId)
        assertEquals(SettleKind.REFUND, refundAfter.settleKind)
        assertTrue(refundAfter.isSettlement)

        // 同一笔收入不能重复关联
        assertFalse(dao.linkSettlement(refund, expense, SettleKind.AA_REPAY))
        assertFalse(dao.linkSettlement(refund, otherExpense, SettleKind.REFUND))

        // 累计不得超过原消费：3000 + 5000 = 8000 ≤ 10000 通过；再加 3000 超过 10000 拒绝
        assertTrue(dao.linkSettlement(aa, expense, SettleKind.AA_REPAY))
        assertFalse(dao.linkSettlement(extra, expense, SettleKind.REFUND))
        assertEquals(2, dao.linkedSettlements(expense).size)
        assertEquals(listOf(refund, aa), dao.linkedSettlements(expense).map { it.id })

        // 取消关联后可重新关联，但不能再超过上限
        assertTrue(dao.unlinkSettlement(refund))
        assertFalse(dao.getById(refund)!!.isSettlement)
        assertEquals(1, dao.linkedSettlements(expense).size)
        assertTrue(dao.linkSettlement(extra, expense, SettleKind.REFUND))
        assertFalse(dao.linkSettlement(refund, expense, SettleKind.REFUND)) // 8000 + 3000 > 10000
        // 取消不存在的记录 → false
        assertFalse(dao.unlinkSettlement(99999))
    }

    @Test
    fun monthSummaryAndCategoryStats_useNetAmounts() {
        val start = at(2026, 11, 1, 0)
        val end = at(2027, 0, 1, 0)
        val food = addExpense(10000, at(2026, 11, 5, 12), merchant = "星巴克", category = Categories.FOOD)
        addExpense(2000, at(2026, 11, 6, 12), merchant = "地铁", category = Categories.TRAFFIC)
        addExpense(1000, at(2026, 11, 7, 12), merchant = "电影", category = Categories.ENTERTAINMENT)
        val salary = addIncome(50000, at(2026, 11, 8, 12), merchant = "工资", category = Categories.SALARY)
        val refund = addIncome(2500, at(2026, 11, 9, 12))
        val aa = addIncome(1500, at(2026, 11, 10, 12))
        val plainIncome = addIncome(500, at(2026, 11, 11, 12))
        val movieRefund = addIncome(1000, at(2026, 11, 12, 12))
        // 一笔待确认支出不计入统计
        dao.ingest(
            Observation(
                source = TxSource.WECHAT, type = TxType.EXPENSE, amountCents = 7000, merchant = "",
                paymentMethod = "", txnTime = at(2026, 11, 13, 12), timeInferred = true,
                origin = Origin.NOTIFY, rawText = "微信支付 已支付¥70.00", observedAt = at(2026, 11, 13, 12)
            )
        )

        assertTrue(dao.linkSettlement(refund, food, SettleKind.REFUND))
        assertTrue(dao.linkSettlement(aa, food, SettleKind.AA_REPAY))
        val entertainment = dao.queryTransactions(TxType.EXPENSE, Categories.ENTERTAINMENT).single()
        assertTrue(dao.linkSettlement(movieRefund, entertainment.id, SettleKind.REFUND))
        assertNotNull(salary)
        assertNotNull(plainIncome)

        val summary = dao.monthSummary(start, end)
        // 收入只算普通收入（不含退款 / AA 回款）
        assertEquals(50000L + 500L, summary.incomeCents)
        // 支出为净支出：10000 + 2000 + 1000 − 2500 − 1500 − 1000 = 8000
        assertEquals(8000L, summary.expenseCents)
        assertEquals(42500L, summary.balanceCents)
        assertEquals(1, summary.pendingCount)

        val cats = dao.categoryStats(start, end)
        // 净额 ≤ 0 的分类（娱乐：1000 − 1000 = 0）不展示
        assertEquals(2, cats.size)
        assertEquals(Categories.FOOD, cats[0].category)
        assertEquals(6000L, cats[0].totalCents)
        assertEquals(Categories.TRAFFIC, cats[1].category)
        assertEquals(2000L, cats[1].totalCents)

        // 原消费被删除后，该笔关联回款无法归属分类，不再计入分类统计
        assertTrue(dao.deleteTransaction(food))
        val afterDelete = dao.categoryStats(start, end)
        assertEquals(1, afterDelete.size)
        assertEquals(Categories.TRAFFIC, afterDelete[0].category)
        assertEquals(2000L, afterDelete[0].totalCents)
        // 关联记录本身仍保留（只是原消费不在了）
        assertEquals(2, dao.linkedSettlements(food).size)
    }

    // ---------------------------------------------------------------- 预算方式 / AA 人数 / 商家合并

    @Test
    fun budgetModeAndAaPeople_onlyApplyToExpense() {
        val t0 = at(2026, 11, 15, 12)
        val expense = addExpense(3600, t0)
        val income = addIncome(500, t0)

        assertTrue(dao.setBudgetMode(expense, BudgetMode.SPREAD))
        assertEquals(BudgetMode.SPREAD, dao.getById(expense)!!.budgetMode)
        assertTrue(dao.setBudgetMode(expense, BudgetMode.EXCLUDE))
        assertEquals(BudgetMode.EXCLUDE, dao.getById(expense)!!.budgetMode)
        assertTrue(dao.setBudgetMode(expense, BudgetMode.NORMAL))
        assertFalse(dao.setBudgetMode(expense, "INVALID"))
        assertFalse(dao.setBudgetMode(income, BudgetMode.SPREAD))
        assertFalse(dao.setBudgetMode(99999, BudgetMode.SPREAD))

        assertTrue(dao.setAaPeople(expense, 4))
        assertEquals(4, dao.getById(expense)!!.aaPeople)
        assertTrue(dao.setAaPeople(expense, 1))
        assertEquals(1, dao.getById(expense)!!.aaPeople)
        assertFalse(dao.setAaPeople(expense, 0))
        assertFalse(dao.setAaPeople(expense, 21))
        assertFalse(dao.setAaPeople(income, 2))
        assertFalse(dao.setAaPeople(99999, 2))
    }

    @Test
    fun mergeMerchant_createsAliasAndRewritesChains() {
        val stats0 = StatsCalculator.merchantStats(
            dao.queryTransactions(TxType.EXPENSE), dao.queryAll(), dao.getMerchantAliases()
        )
        assertTrue(stats0.isEmpty())

        assertFalse(dao.mergeMerchant("星巴克", "星巴克"))
        assertFalse(dao.mergeMerchant("  ", "星巴克"))
        assertFalse(dao.mergeMerchant("星巴克", ""))
        assertTrue(dao.mergeMerchant("星巴克咖啡", "星巴克"))
        assertEquals("星巴克", dao.getMerchantAliases()["星巴克咖啡"])

        // 再合并：指向旧 canonical 的别名链一并改指新名称
        assertTrue(dao.mergeMerchant("星巴克", "星巴克中国"))
        val aliases = dao.getMerchantAliases()
        assertEquals("星巴克中国", aliases["星巴克"])
        assertEquals("星巴克中国", aliases["星巴克咖啡"])

        // 统计口径使用别名表：两笔不同原始商户合并为一
        addExpense(2500, at(2026, 11, 5, 12), merchant = "星巴克")
        addExpense(3000, at(2026, 11, 6, 12), merchant = "星巴克咖啡")
        addExpense(1200, at(2026, 11, 7, 12), merchant = "地铁", category = Categories.TRAFFIC)
        val stats = StatsCalculator.merchantStats(
            dao.queryTransactions(TxType.EXPENSE), dao.queryAll(), dao.getMerchantAliases()
        )
        assertEquals(2, stats.size)
        val merged = stats.single { it.merchant == "星巴克中国" }
        assertEquals(2, merged.count)
        assertEquals(5500L, merged.netCents)
    }

    // ---------------------------------------------------------------- 银行卡去重

    @Test
    fun bankNotifications_dedupeByCardNumber() {
        val t0 = at(2026, 11, 15, 12)
        fun bankObs(method: String, amount: Long = 3550L, at: Long = t0) = Observation(
            source = TxSource.BANK, type = TxType.EXPENSE, amountCents = amount, merchant = "",
            paymentMethod = method, txnTime = at, timeInferred = true, origin = Origin.NOTIFY,
            rawText = "招商银行 您尾号储蓄卡消费人民币35.50元", observedAt = at
        )

        val r1 = dao.ingest(bankObs("招商银行储蓄卡(1234)"))
        assertTrue(r1.inserted)
        assertEquals(TxStatus.PENDING, r1.status)
        assertEquals(TxSource.BANK, dao.getById(r1.id)!!.source)

        // 同卡同额同时间 → 合并，不新增
        val r2 = dao.ingest(bankObs("招商银行储蓄卡(1234)"))
        assertFalse(r2.inserted)
        assertEquals(r1.id, r2.id)

        // 同银行不同卡（尾号不同）同额同时间 → 视为两笔
        val r3 = dao.ingest(bankObs("招商银行储蓄卡(5678)"))
        assertTrue(r3.inserted)
        assertTrue(r3.id != r1.id)

        // 同卡不同金额 → 新增
        val r4 = dao.ingest(bankObs("招商银行储蓄卡(1234)", amount = 4000L))
        assertTrue(r4.inserted)
        assertEquals(3, dao.queryAll().size)

        // 银行通知无商户且无法分类 → 待确认；补全商户后确认
        assertEquals(3, dao.pendingCount())
    }

    // ---------------------------------------------------------------- 数据库升级

    @Test
    fun dbUpgradeFromV1_preservesRowsAndAddsNewColumns() {
        val name = "legacy_v1_test.db"
        app.deleteDatabase(name)
        val raw = app.openOrCreateDatabase(name, Context.MODE_PRIVATE, null)
        raw.execSQL(
            "CREATE TABLE transactions (id INTEGER PRIMARY KEY AUTOINCREMENT, amount_cents INTEGER NOT NULL, " +
                "type TEXT NOT NULL, merchant TEXT NOT NULL DEFAULT '', txn_time INTEGER NOT NULL, " +
                "payment_method TEXT NOT NULL DEFAULT '', source TEXT NOT NULL, category TEXT NOT NULL DEFAULT '其他', " +
                "remark TEXT NOT NULL DEFAULT '', status TEXT NOT NULL, raw_text TEXT NOT NULL DEFAULT '', " +
                "origin TEXT NOT NULL DEFAULT 'MANUAL', time_inferred INTEGER NOT NULL DEFAULT 0, " +
                "created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)"
        )
        raw.execSQL(
            "CREATE TABLE rules (id INTEGER PRIMARY KEY AUTOINCREMENT, keyword TEXT NOT NULL, " +
                "category TEXT NOT NULL, priority INTEGER NOT NULL, created_at INTEGER NOT NULL)"
        )
        raw.execSQL(
            "INSERT INTO transactions (amount_cents,type,merchant,txn_time,payment_method,source,category,status,created_at,updated_at) " +
                "VALUES (2500,'EXPENSE','星巴克',1000,'零钱','WECHAT','餐饮美食','CONFIRMED',1000,1000)"
        )
        raw.version = 1
        raw.close()

        val helper = DbHelper(app, name)
        try {
            val oldDao = LedgerDao(helper)
            val rows = oldDao.queryAll()
            assertEquals(1, rows.size)
            val t = rows[0]
            assertEquals(2500L, t.amountCents)
            assertEquals("星巴克", t.merchant)
            assertEquals(0L, t.linkId)
            assertEquals(SettleKind.NONE, t.settleKind)
            assertEquals(1, t.aaPeople)
            assertEquals(BudgetMode.NORMAL, t.budgetMode)
            assertEquals(DbHelper.DB_VERSION, helper.readableDatabase.version)

            // 升级后新功能可用
            assertTrue(oldDao.setBudgetMode(t.id, BudgetMode.SPREAD))
            assertEquals(BudgetMode.SPREAD, oldDao.getById(t.id)!!.budgetMode)
            assertTrue(oldDao.mergeMerchant("星巴克", "星巴克咖啡"))
            assertEquals("星巴克咖啡", oldDao.getMerchantAliases()["星巴克"])
        } finally {
            helper.close()
            app.deleteDatabase(name)
        }
    }

    private fun drain() {
        app.io.submit {}.get(5, java.util.concurrent.TimeUnit.SECONDS)
    }
}

/** CSV 增量导入规划纯逻辑测试 */
class CsvPlanImportTest {

    @Test
    fun planImport_skipsExistingAndIntraBatchDuplicates() {
        val csv = "交易时间,类型,金额(元),商户,分类,支付方式,来源,状态,备注\r\n" +
            "2026-12-20 14:30,支出,35.50,星巴克,餐饮美食,零钱,微信支付,已入账,\r\n" +
            "2026-12-20 15:00,支出,20.00,McDonald's,餐饮美食,零钱,微信支付,已入账,\r\n" +
            "2026-12-21 09:00,收入,100.00,红包,其他收入,零钱,支付宝,已入账,\r\n" +
            "bad-time,支出,1.00,x,餐饮美食,零钱,微信支付,已入账,\r\n" +
            "2026-12-22 10:00,支出,5.00,地铁,交通出行,零钱,银行,已入账,\r\n"
        val zone = TimeZone.getTimeZone("Asia/Shanghai")
        val parsed = CsvImporter.parse(csv, zone, 1_700_000_000_000L)
        assertEquals(4, parsed.rows.size)
        assertEquals(1, parsed.skipped)
        assertEquals(TxSource.BANK, parsed.rows.single { it.merchant == "地铁" }.source)
        assertEquals(TxSource.ALIPAY, parsed.rows.single { it.merchant == "红包" }.source)

        // 已有一笔相同的（首尾空格 / 大小写差异的商户名也算同一笔）
        val existing = listOf(
            parsed.rows[1].copy(id = 7L, merchant = "  mcdonald'S ")
        )
        val plan = CsvImporter.planImport(parsed.rows, existing)
        // 星巴克、红包、地铁新增；McDonald's 重复
        assertEquals(3, plan.fresh.size)
        assertEquals(1, plan.duplicateCount)
        assertTrue(plan.fresh.none { it.merchant == "McDonald's" })

        // 批次内重复也只保留第一笔
        val withDup = parsed.rows + parsed.rows[0].copy(merchant = "星巴克 ")
        val plan2 = CsvImporter.planImport(withDup, existing)
        assertEquals(3, plan2.fresh.size)
        assertEquals(2, plan2.duplicateCount)

        // 时间差 1 秒 / 金额不同 / 类型不同 → 不算重复
        val tweaked = listOf(
            parsed.rows[0].copy(id = 1, txnTime = parsed.rows[0].txnTime + 1000L),
            parsed.rows[0].copy(id = 2, amountCents = 3551L),
            parsed.rows[0].copy(id = 3, type = TxType.INCOME)
        )
        val plan3 = CsvImporter.planImport(listOf(parsed.rows[0]), tweaked)
        assertEquals(1, plan3.fresh.size)
        assertEquals(0, plan3.duplicateCount)
    }

    @Test
    fun planImport_emptyExisting_keepsAll() {
        val zone = TimeZone.getTimeZone("Asia/Shanghai")
        val parsed = CsvImporter.parse(
            "交易时间,类型,金额(元),商户,分类\r\n2026-11-15 08:30,支出,9.90,早餐店,餐饮美食\r\n", zone, 1000L
        )
        val plan = CsvImporter.planImport(parsed.rows, emptyList())
        assertEquals(1, plan.fresh.size)
        assertEquals(0, plan.duplicateCount)
    }
}
