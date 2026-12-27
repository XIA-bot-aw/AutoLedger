package com.personal.autoledger

import com.personal.autoledger.core.CategoryEngine
import com.personal.autoledger.core.CsvExporter
import com.personal.autoledger.core.DedupePolicy
import com.personal.autoledger.core.MergePolicy
import com.personal.autoledger.model.Categories
import com.personal.autoledger.model.CategoryRule
import com.personal.autoledger.model.Observation
import com.personal.autoledger.model.Origin
import com.personal.autoledger.model.Transaction
import com.personal.autoledger.model.TxSource
import com.personal.autoledger.model.TxStatus
import com.personal.autoledger.model.TxType
import com.personal.autoledger.parse.FieldCleaner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class DedupePolicyTest {
    private val base = 1_000_000L

    private fun existing(
        time: Long = base,
        merchant: String = "",
        status: TxStatus = TxStatus.PENDING,
        category: String = Categories.DEFAULT,
        id: Long = 1,
        source: TxSource = TxSource.WECHAT,
        type: TxType = TxType.EXPENSE,
        amount: Long = 2500,
        method: String = "",
        timeInferred: Boolean = true,
        raw: String = "notify",
        remark: String = ""
    ) = Transaction(
        id = id, amountCents = amount, type = type, merchant = merchant, txnTime = time,
        paymentMethod = method, source = source, category = category, remark = remark,
        status = status, rawText = raw, origin = Origin.NOTIFY, timeInferred = timeInferred
    )

    private fun obs(
        time: Long = base,
        merchant: String = "",
        origin: Origin = Origin.PAGE,
        timeInferred: Boolean = false,
        source: TxSource = TxSource.WECHAT,
        type: TxType = TxType.EXPENSE,
        amount: Long = 2500,
        method: String = "",
        raw: String = "page"
    ) = Observation(
        source = source, type = type, amountCents = amount, merchant = merchant,
        paymentMethod = method, txnTime = time, timeInferred = timeInferred,
        origin = origin, rawText = raw, observedAt = time
    )

    @Test fun notificationMergesIntoRecentPageRecordWithinThreeMinutes() {
        val e = existing(time = base + 60_000)
        assertNotNull(DedupePolicy.choose(listOf(e), obs(time = base, origin = Origin.NOTIFY, timeInferred = true)))
    }

    @Test fun notificationOutsideThreeMinutesDoesNotMerge() {
        val e = existing(time = base + 4 * 60_000)
        assertNull(DedupePolicy.choose(listOf(e), obs(time = base, origin = Origin.NOTIFY, timeInferred = true)))
    }

    @Test fun pageWithExplicitTimeMergesWithinFifteenMinutes() {
        val e = existing(time = base)
        val match = DedupePolicy.choose(listOf(e), obs(time = base + 12 * 60_000, timeInferred = false))
        assertNotNull(match)
        assertEquals(1L, match!!.id)
    }

    @Test fun pageWithExplicitTimeOutsideFifteenMinutesDoesNotMerge() {
        val e = existing(time = base)
        assertNull(DedupePolicy.choose(listOf(e), obs(time = base + 16 * 60_000, timeInferred = false)))
    }

    @Test fun pageWithInferredTimeOnlyMergesWithinThreeMinutes() {
        val e = existing(time = base)
        assertNotNull(DedupePolicy.choose(listOf(e), obs(time = base + 2 * 60_000, timeInferred = true)))
        assertNull(DedupePolicy.choose(listOf(e), obs(time = base + 5 * 60_000, timeInferred = true)))
    }

    @Test fun differentAmountOrSourceOrTypeNeverMerges() {
        val e = existing()
        assertNull(DedupePolicy.choose(listOf(e), obs(amount = 2501)))
        assertNull(DedupePolicy.choose(listOf(e), obs(source = TxSource.ALIPAY)))
        assertNull(DedupePolicy.choose(listOf(e), obs(type = TxType.INCOME)))
    }

    @Test fun conflictingMerchantPreventsMergeButCompatibleMerchantAllows() {
        val e = existing(merchant = "星巴克")
        assertNull(DedupePolicy.choose(listOf(e), obs(merchant = "麦当劳")))
        assertNotNull(DedupePolicy.choose(listOf(e), obs(merchant = "星巴克咖啡(国贸店)")))
    }

    @Test fun prefersNearestThenPendingThenLowestId() {
        val pendingFar = existing(id = 3, time = base - 120_000)
        val pendingNear = existing(id = 5, time = base - 20_000)
        val confirmedNear = existing(id = 2, time = base - 20_000, status = TxStatus.CONFIRMED, merchant = "星巴克")
        val chosen = DedupePolicy.choose(listOf(pendingFar, confirmedNear, pendingNear), obs(time = base))
        assertEquals(5L, chosen!!.id)
    }

    @Test fun mergeFillsMissingFieldsAndConfirmsPending() {
        val e = existing(remark = "交易时间取采集时刻")
        val incoming = obs(time = base + 5 * 60_000, merchant = "星巴克咖啡", method = "零钱", raw = "page-raw")
        val merged = MergePolicy.merge(e, incoming) { m -> CategoryEngine.classify(m, TxType.EXPENSE, emptyList(), builtin()) }
        assertEquals("星巴克咖啡", merged.merchant)
        assertEquals("零钱", merged.paymentMethod)
        assertEquals(base + 5 * 60_000, merged.txnTime)
        assertEquals(Categories.FOOD, merged.category)
        assertEquals(TxStatus.CONFIRMED, merged.status)
        assertEquals(false, merged.timeInferred)
        assertTrue(merged.rawText.contains("notify") && merged.rawText.contains("page-raw"))
    }

    @Test fun mergeKeepsExistingManualFields() {
        val e = existing(merchant = "我改过的商户名", status = TxStatus.CONFIRMED, category = Categories.SHOPPING, timeInferred = false)
        val incoming = obs(time = base, merchant = "星巴克", method = "零钱", raw = "page-raw")
        val merged = MergePolicy.merge(e, incoming) { "餐饮美食" }
        assertEquals("我改过的商户名", merged.merchant)
        assertEquals(Categories.SHOPPING, merged.category)
        assertEquals("零钱", merged.paymentMethod)
        assertEquals(TxStatus.CONFIRMED, merged.status)
    }

    @Test fun mergeWithoutClassifiedCategoryStaysPending() {
        val e = existing(merchant = "星巴克咖啡")
        val incoming = obs(time = base, merchant = "星巴克咖啡", method = "零钱")
        val merged = MergePolicy.merge(e, incoming) { null }
        assertEquals(Categories.DEFAULT, merged.category)
        assertEquals(TxStatus.PENDING, merged.status)
    }

    @Test fun mergeDoesNotDuplicateIdenticalRawText() {
        val e = existing(raw = "same-raw")
        val merged = MergePolicy.merge(e, obs(raw = "same-raw")) { "餐饮美食" }
        assertEquals("same-raw", merged.rawText)
    }

    private fun builtin(): List<CategoryRule> =
        CategoryEngine.BUILTIN.mapIndexed { i, (kw, cat) -> CategoryRule(i + 1L, kw, cat, CategoryRule.PRIORITY_BUILTIN) }
}

class CategoryEngineTest {
    private fun builtin(): List<CategoryRule> =
        CategoryEngine.BUILTIN.mapIndexed { i, (kw, cat) -> CategoryRule(i + 1L, kw, cat, CategoryRule.PRIORITY_BUILTIN) }

    @Test fun builtinKeywordsClassify() {
        assertEquals(Categories.FOOD, CategoryEngine.classify("星巴克咖啡(国贸店)", TxType.EXPENSE, emptyList(), builtin()))
        assertEquals(Categories.TRAFFIC, CategoryEngine.classify("滴滴出行", TxType.EXPENSE, emptyList(), builtin()))
        assertEquals(Categories.UTILITIES, CategoryEngine.classify("国家电网电费", TxType.EXPENSE, emptyList(), builtin()))
        assertEquals(Categories.SALARY, CategoryEngine.classify("XX公司工资代发", TxType.INCOME, emptyList(), builtin()))
        assertEquals(Categories.OTHER_INCOME, CategoryEngine.classify("订单退款", TxType.INCOME, emptyList(), builtin()))
    }

    @Test fun userRuleWinsOverBuiltin() {
        val user = listOf(CategoryRule(1, "星巴克", Categories.SHOPPING, CategoryRule.PRIORITY_USER))
        assertEquals(Categories.SHOPPING, CategoryEngine.classify("星巴克咖啡", TxType.EXPENSE, user, builtin()))
    }

    @Test fun longerKeywordWinsWithinSamePriority() {
        val user = listOf(
            CategoryRule(1, "巴克", Categories.SHOPPING, CategoryRule.PRIORITY_USER),
            CategoryRule(2, "星巴克咖啡", Categories.FOOD, CategoryRule.PRIORITY_USER)
        )
        assertEquals(Categories.FOOD, CategoryEngine.classify("星巴克咖啡(国贸店)", TxType.EXPENSE, user, builtin()))
    }

    @Test fun incomeCategoryNotAppliedToExpense() {
        // 「工资」是收入分类关键词，支出交易不能命中它
        assertNull(CategoryEngine.classify("工资", TxType.EXPENSE, emptyList(), builtin()))
    }

    @Test fun unmatchedOrBlankReturnsNull() {
        assertNull(CategoryEngine.classify("神秘小店", TxType.EXPENSE, emptyList(), builtin()))
        assertNull(CategoryEngine.classify("", TxType.EXPENSE, emptyList(), builtin()))
        assertNull(CategoryEngine.classify("   ", TxType.EXPENSE, emptyList(), builtin()))
    }

    @Test fun builtinKeywordsAreUniqueAfterNormalization() {
        val normalized = CategoryEngine.BUILTIN.map { FieldCleaner.normalizeKeyword(it.first) }
        assertEquals(normalized.size, normalized.toSet().size)
        // 所有内置关键词都归属合法分类
        for ((kw, cat) in CategoryEngine.BUILTIN) {
            assertTrue("关键词 $kw 分类非法: $cat", cat in Categories.ALL)
            assertTrue(kw.isNotBlank())
        }
    }
}

class CsvExporterTest {
    private val zone: TimeZone = TimeZone.getTimeZone("UTC")

    private fun txn(
        merchant: String = "星巴克",
        remark: String = "",
        amount: Long = 2500,
        type: TxType = TxType.EXPENSE
    ) = Transaction(
        id = 1, amountCents = amount, type = type, merchant = merchant, txnTime = 0L,
        paymentMethod = "零钱", source = TxSource.WECHAT, category = Categories.FOOD,
        remark = remark, status = TxStatus.CONFIRMED
    )

    @Test fun escapeFollowsRfc4180() {
        assertEquals("星巴克", CsvExporter.escape("星巴克"))
        assertEquals("\"星巴克,咖啡\"", CsvExporter.escape("星巴克,咖啡"))
        assertEquals("\"他说\"\"好\"\"\"", CsvExporter.escape("他说\"好\""))
        assertEquals("\"第一行\n第二行\"", CsvExporter.escape("第一行\n第二行"))
        assertEquals("\" 前导空格\"", CsvExporter.escape(" 前导空格"))
    }

    @Test fun csvStartsWithBomHeaderAndCrlf() {
        val csv = CsvExporter.toCsv(listOf(txn()), zone)
        assertTrue(csv.startsWith("\uFEFF交易时间,类型,金额(元),商户,分类,支付方式,来源,状态,备注\r\n"))
        assertTrue(csv.endsWith("\r\n"))
        val lines = csv.removePrefix("\uFEFF").split("\r\n").filter { it.isNotEmpty() }
        assertEquals(2, lines.size)
        assertEquals("1970-01-01 00:00:00,支出,25.00,星巴克,餐饮美食,零钱,微信支付,已入账,", lines[1])
    }

    @Test fun csvEscapesSpecialFields() {
        val csv = CsvExporter.toCsv(listOf(txn(merchant = "星巴克,\"旗舰\"店", remark = "备注,含逗号\n换行", type = TxType.INCOME)), zone)
        val lines = csv.removePrefix("\uFEFF").split("\r\n")
        // 带换行的字段会使一条记录占多行，直接检查转义后的片段
        assertTrue(csv.contains("\"星巴克,\"\"旗舰\"\"店\""))
        assertTrue(csv.contains("\"备注,含逗号\n换行\""))
        assertTrue(lines[1].startsWith("1970-01-01 00:00:00,收入,25.00,"))
    }
}
