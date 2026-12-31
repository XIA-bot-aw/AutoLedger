package com.personal.autoledger.core

import com.personal.autoledger.model.CategoryRule
import com.personal.autoledger.model.MerchantStat
import com.personal.autoledger.model.Transaction
import com.personal.autoledger.model.TxStatus
import com.personal.autoledger.model.TxType
import com.personal.autoledger.parse.Money
import java.util.Calendar
import java.util.TimeZone

/** 单个支出分类的月度净支出口径与环比 */
data class CategoryChange(
    val category: String,
    val currentCents: Long,
    val previousCents: Long
) {
    val deltaCents: Long get() = currentCents - previousCents
}

/**
 * 月度复盘数据（纯数据，不含任何 IO）。
 * 金额口径与统计页一致：只算已入账记录；支出为「净支出」（扣除关联的退款 / AA 回款）。
 */
data class MonthlyReview(
    val year: Int,
    val month0: Int,
    val expenseCents: Long,
    val incomeCents: Long,
    val prevExpenseCents: Long,
    val prevIncomeCents: Long,
    val txnCount: Int,
    val prevTxnCount: Int,
    val activeDays: Int,
    val coverage: RuleCoverage,
    val categoryChanges: List<CategoryChange>,
    val topMerchants: List<MerchantStat>,
    val pendingTotal: Int,
    val pendingThisMonth: Int,
    val pendingReady: Int,
    val pendingMerchants: List<MerchantCase>
) {
    val balanceCents: Long get() = incomeCents - expenseCents
    val prevBalanceCents: Long get() = prevIncomeCents - prevExpenseCents
    val dailyAverageCents: Long get() = if (activeDays <= 0) 0L else expenseCents / activeDays

    /** 环比变化最大的支出分类（按绝对金额差倒序），最多 3 个 */
    fun topCategoryChanges(limit: Int = 3): List<CategoryChange> =
        categoryChanges.sortedByDescending { kotlin.math.abs(it.deltaCents) }.take(limit)

    /** 生成可复制的纯文本复盘 */
    fun toText(): String {
        val sb = StringBuilder()
        sb.append("【").append(DateUtils.formatMonthTitle(year, month0)).append(" 记账复盘】\n")
        sb.append("支出 ¥").append(Money.formatGrouped(expenseCents))
            .append("（上月 ¥").append(Money.formatGrouped(prevExpenseCents)).append("，")
            .append(changeText(expenseCents, prevExpenseCents)).append("）")
        sb.append("｜收入 ¥").append(Money.formatGrouped(incomeCents))
            .append("（上月 ¥").append(Money.formatGrouped(prevIncomeCents)).append("，")
            .append(changeText(incomeCents, prevIncomeCents)).append("）")
        sb.append("｜结余 ¥").append(Money.formatGrouped(balanceCents)).append("\n")
        sb.append("共 ").append(txnCount).append(" 笔（上月 ").append(prevTxnCount).append(" 笔），有记账 ")
            .append(activeDays).append(" 天，日均支出 ¥").append(Money.formatGrouped(dailyAverageCents)).append("\n")

        sb.append("\n【自动分类效果（仅支出）】\n")
        sb.append("规则命中率 ").append(coverage.autoRate).append("%（")
            .append(coverage.hits).append("/").append(coverage.total).append(" 笔支出）：用户规则 ")
            .append(coverage.userHits).append(" 笔、内置关键词 ").append(coverage.builtinHits)
            .append(" 笔、未命中 ").append(coverage.misses).append(" 笔\n")
        if (coverage.missMerchants.isNotEmpty()) {
            sb.append("未命中集中在：")
            sb.append(coverage.missMerchants.joinToString("、") { "${it.merchant}（${it.count} 笔）" })
            sb.append("\n")
        }
        if (coverage.mismatchCases.isNotEmpty()) {
            sb.append("需复核规则：")
            sb.append(
                coverage.mismatchCases.joinToString("；") {
                    "「${it.merchant}」命中「${it.keyword}」→ 规则给「${it.ruleCategory}」，实际记为「${it.actualCategory}」（${it.count} 笔）"
                }
            )
            sb.append("\n")
        }

        if (categoryChanges.isNotEmpty()) {
            sb.append("\n【支出结构】\n")
            val total = categoryChanges.sumOf { it.currentCents }
            for (change in categoryChanges.take(5)) {
                sb.append(change.category).append(" ¥").append(Money.formatGrouped(change.currentCents))
                    .append("（").append(StatsCalculator.percent(change.currentCents, total)).append("%），")
                    .append(changeText(change.currentCents, change.previousCents)).append("\n")
            }
        }

        if (topMerchants.isNotEmpty()) {
            sb.append("\n【支出商户】\n")
            for (m in topMerchants.take(3)) {
                sb.append(m.merchant).append(" ¥").append(Money.formatGrouped(m.netCents))
                    .append("（").append(m.count).append(" 笔，客单价 ¥").append(Money.formatGrouped(m.avgCents)).append("）\n")
            }
        }

        sb.append("\n【待确认】\n")
        sb.append("积压 ").append(pendingTotal).append(" 笔（本月新增 ").append(pendingThisMonth).append(" 笔）")
        sb.append("，其中 ").append(pendingReady).append(" 笔可直接批量确认\n")
        if (pendingMerchants.isNotEmpty()) {
            sb.append("集中在：")
            sb.append(pendingMerchants.joinToString("、") { "${it.merchant}（${it.count} 笔）" })
            sb.append("\n")
        }
        return sb.toString().trimEnd()
    }

    /** 环比文案：上涨 / 下降 / 持平 / 新增 */
    private fun changeText(current: Long, previous: Long): String {
        if (previous <= 0) return if (current > 0) "新增" else "持平"
        val diff = current - previous
        if (diff == 0L) return "持平"
        val sign = if (diff > 0) "↑" else "↓"
        return "$sign${changePercent(current, previous)}%"
    }
}

/**
 * 环比涨跌百分比（四舍五入，**不做 0..100 截断**：支出翻倍就是 ↑100%，
 * 从负数结余转正这类变化可能远超 100%，截断会给出误导性的数字）。
 * @param previous 为 0 时无意义，返回 0，调用方应按「新增 / 持平」展示
 */
fun changePercent(current: Long, previous: Long): Int {
    val base = kotlin.math.abs(previous)
    if (base == 0L) return 0
    val diff = kotlin.math.abs(current - previous)
    return ((diff * 100 + base / 2) / base).toInt()
}

/**
 * 月度复盘计算（纯函数）：只做聚合，不读写数据库。
 * @param monthTxns 目标月份的全部记录（含待确认，用于统计本月新增待确认）
 * @param prevMonthTxns 上一个月的全部记录
 * @param pendingAll 数据库中全部待确认记录（用于积压统计）
 */
object ReviewCalculator {

    fun build(
        year: Int,
        month0: Int,
        monthTxns: List<Transaction>,
        prevMonthTxns: List<Transaction>,
        pendingAll: List<Transaction>,
        userRules: List<CategoryRule>,
        builtinRules: List<CategoryRule>,
        aliases: Map<String, String> = emptyMap(),
        zone: TimeZone = TimeZone.getDefault()
    ): MonthlyReview {
        val confirmed = monthTxns.filter { it.status == TxStatus.CONFIRMED && it.amountCents > 0 }
        val prevConfirmed = prevMonthTxns.filter { it.status == TxStatus.CONFIRMED && it.amountCents > 0 }

        val expense = netExpense(confirmed)
        val income = netIncome(confirmed)
        val prevExpense = netExpense(prevConfirmed)
        val prevIncome = netIncome(prevConfirmed)

        val currentByCategory = categoryNet(confirmed)
        val prevByCategory = categoryNet(prevConfirmed)
        val categories = LinkedHashSet<String>()
        categories.addAll(currentByCategory.keys)
        categories.addAll(prevByCategory.keys)
        val changes = categories
            .map { CategoryChange(it, currentByCategory[it] ?: 0L, prevByCategory[it] ?: 0L) }
            .filter { it.currentCents != 0L || it.previousCents != 0L }
            .sortedByDescending { it.currentCents }

        val topMerchants = StatsCalculator.merchantStats(
            expenses = confirmed.filter { it.type == TxType.EXPENSE },
            allTxns = confirmed,
            aliases = aliases
        ).sortedByDescending { it.netCents }.take(3)

        val pendingThisMonth = monthTxns.count { it.status == TxStatus.PENDING }
        val pendingReady = pendingAll.count { it.amountCents > 0 && it.merchant.isNotBlank() }
        val pendingMerchants = pendingAll
            .groupBy { it.merchant.trim().ifEmpty { "未识别商户" } }
            .map { (merchant, list) -> MerchantCase(merchant, list.size, list.sumOf { it.amountCents }) }
            .sortedWith(compareByDescending<MerchantCase> { it.count }.thenByDescending { it.amountCents })
            .take(5)

        return MonthlyReview(
            year = year,
            month0 = month0,
            expenseCents = expense,
            incomeCents = income,
            prevExpenseCents = prevExpense,
            prevIncomeCents = prevIncome,
            txnCount = confirmed.size,
            prevTxnCount = prevConfirmed.size,
            activeDays = activeDays(confirmed, year, month0, zone),
            coverage = RuleCoverageCalculator.analyze(confirmed, userRules, builtinRules),
            categoryChanges = changes,
            topMerchants = topMerchants,
            pendingTotal = pendingAll.size,
            pendingThisMonth = pendingThisMonth,
            pendingReady = pendingReady,
            pendingMerchants = pendingMerchants
        )
    }

    /** 净支出：支出合计 − 关联到这些支出的退款 / AA 回款（与统计页口径一致） */
    private fun netExpense(txns: List<Transaction>): Long {
        val linked = linkedByExpense(txns)
        return txns.filter { it.type == TxType.EXPENSE && !it.isSettlement }
            .sumOf { it.amountCents - (linked[it.id] ?: 0L) }
    }

    /** 收入：不含退款 / AA 回款（它们冲减支出，不计收入） */
    private fun netIncome(txns: List<Transaction>): Long =
        txns.filter { it.type == TxType.INCOME && !it.isSettlement }.sumOf { it.amountCents }

    /** 各支出分类净额（> 0 才保留） */
    private fun categoryNet(txns: List<Transaction>): Map<String, Long> {
        val linked = linkedByExpense(txns)
        val map = LinkedHashMap<String, Long>()
        for (t in txns) {
            if (t.type != TxType.EXPENSE || t.isSettlement) continue
            val net = t.amountCents - (linked[t.id] ?: 0L)
            map[t.category] = (map[t.category] ?: 0L) + net
        }
        return map.filterValues { it > 0 }
    }

    private fun linkedByExpense(txns: List<Transaction>): Map<Long, Long> {
        val linked = HashMap<Long, Long>()
        for (t in txns) {
            if (!t.isSettlement) continue
            linked[t.linkId] = (linked[t.linkId] ?: 0L) + t.amountCents
        }
        return linked
    }

    private fun activeDays(txns: List<Transaction>, year: Int, month0: Int, zone: TimeZone): Int {
        val cal = Calendar.getInstance(zone)
        val days = HashSet<Int>()
        for (t in txns) {
            cal.timeInMillis = t.txnTime
            if (cal.get(Calendar.YEAR) == year && cal.get(Calendar.MONTH) == month0) {
                days.add(cal.get(Calendar.DAY_OF_MONTH))
            }
        }
        return days.size
    }
}
