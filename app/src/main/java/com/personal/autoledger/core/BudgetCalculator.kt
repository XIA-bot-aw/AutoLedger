package com.personal.autoledger.core

import com.personal.autoledger.model.BudgetMode
import com.personal.autoledger.model.BudgetState
import com.personal.autoledger.model.Transaction
import com.personal.autoledger.model.TxStatus
import com.personal.autoledger.model.TxType
import java.util.Calendar
import java.util.TimeZone

/**
 * 月度预算与「今日可花」计算（纯函数，统一口径）：
 * - 只统计已入账记录；
 * - 普通支出自交易当日起全额占用预算；
 * - 「本月均摊」支出自交易当日起，按「已过天数 / 交易日至月末总天数」比例逐步占用，到月末正好全额；
 * - 「非本月预算」支出完全不占用本月预算；
 * - 关联到原消费的退款 / AA 回款冲减预算占用（原消费为非本月预算时同样不冲减）；
 * - 今日可花 = 剩余预算 / 本月剩余天数（含今天），向下取整到分。
 */
object BudgetCalculator {

    private fun roundDiv(numerator: Long, denominator: Long): Long =
        if (denominator <= 0) 0L else (numerator + denominator / 2) / denominator

    /** 距离月末（含当天）的天数 */
    private fun daysSpan(daysInMonth: Int, day: Int): Int = daysInMonth - day + 1

    /** 截至 throughDay 当天，指定月份已占用的预算（分），结果不小于 0 */
    fun spentThrough(
        year: Int,
        month0: Int,
        throughDay: Int,
        transactions: List<Transaction>,
        zone: TimeZone = TimeZone.getDefault()
    ): Long {
        if (throughDay <= 0) return 0L
        val days = StatsCalculator.daysInMonth(year, month0, zone)
        val limitDay = throughDay.coerceAtMost(days)
        val range = DateUtils.monthRange(year, month0, zone)
        val cal = Calendar.getInstance(zone)

        // 原消费索引：用于判断关联回款的预算方式（原消费可能不在本月，故遍历全部已入账交易）
        val originals = HashMap<Long, Transaction>()
        for (t in transactions) {
            if (t.type == TxType.EXPENSE && t.status == TxStatus.CONFIRMED) originals[t.id] = t
        }

        var spent = 0L
        for (t in transactions) {
            if (t.status != TxStatus.CONFIRMED || t.amountCents <= 0) continue
            if (t.txnTime < range[0] || t.txnTime >= range[1]) continue
            cal.timeInMillis = t.txnTime
            val day = cal.get(Calendar.DAY_OF_MONTH)
            if (day > limitDay) continue

            if (t.type == TxType.EXPENSE) {
                when (t.budgetMode) {
                    BudgetMode.EXCLUDE -> Unit
                    BudgetMode.SPREAD -> {
                        val total = daysSpan(days, day)
                        val elapsed = limitDay - day + 1
                        if (elapsed > 0) spent += roundDiv(t.amountCents * elapsed, total.toLong())
                    }
                    else -> spent += t.amountCents
                }
            } else if (t.isSettlement) {
                val original = originals[t.linkId]
                when (original?.budgetMode) {
                    BudgetMode.EXCLUDE -> Unit
                    BudgetMode.SPREAD -> {
                        val origDay = dayOf(original.txnTime, zone)
                        val total = daysSpan(days, origDay)
                        val elapsed = limitDay - origDay + 1
                        if (elapsed > 0) spent -= roundDiv(t.amountCents * elapsed, total.toLong())
                    }
                    else -> spent -= t.amountCents
                }
            }
        }
        return spent.coerceAtLeast(0L)
    }

    private fun dayOf(epochMs: Long, zone: TimeZone): Int {
        val cal = Calendar.getInstance(zone)
        cal.timeInMillis = epochMs
        return cal.get(Calendar.DAY_OF_MONTH)
    }

    /**
     * 计算目标月份的预算状态。nowMs 位于目标月份内时按当天计算；晚于该月按月末；早于该月按月初（今日可花为 0）。
     */
    fun state(
        budgetCents: Long,
        year: Int,
        month0: Int,
        nowMs: Long,
        transactions: List<Transaction>,
        zone: TimeZone = TimeZone.getDefault()
    ): BudgetState {
        val days = StatsCalculator.daysInMonth(year, month0, zone)
        val cal = Calendar.getInstance(zone)
        cal.timeInMillis = nowMs
        val nowKey = cal.get(Calendar.YEAR) * 12 + cal.get(Calendar.MONTH)
        val targetKey = year * 12 + month0
        val today = when {
            nowKey == targetKey -> cal.get(Calendar.DAY_OF_MONTH)
            nowKey > targetKey -> days
            else -> 0
        }
        val spent = spentThrough(year, month0, today, transactions, zone)
        val budget = budgetCents.coerceAtLeast(0L)
        val remaining = (budget - spent).coerceAtLeast(0L)
        val remainingDays = if (today <= 0) days else (days - today + 1).coerceAtLeast(1)
        val available = if (budget <= 0 || today <= 0) 0L else remaining / remainingDays
        val percent = if (budget <= 0) 0 else StatsCalculator.percent(spent, budget)
        return BudgetState(
            budgetCents = budget,
            spentCents = spent,
            remainingCents = remaining,
            remainingDays = remainingDays,
            todayAvailableCents = available,
            usagePercent = percent,
            monthTitle = DateUtils.formatMonthTitle(year, month0)
        )
    }
}
