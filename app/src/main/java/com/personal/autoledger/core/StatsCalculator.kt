package com.personal.autoledger.core

import com.personal.autoledger.model.MerchantStat
import com.personal.autoledger.model.Transaction
import com.personal.autoledger.model.TxStatus
import com.personal.autoledger.model.TxType
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** 某一天的收支汇总（用于首页 / 统计页趋势图） */
data class DayBucket(val day: Int, val incomeCents: Long, val expenseCents: Long)

/** 某个月的收支汇总（用于近 N 个月趋势图） */
data class MonthBucket(val year: Int, val month0: Int, val incomeCents: Long, val expenseCents: Long)

/** 账单页按日分组的组数据；金额只汇总已入账记录，与月度统计口径一致 */
data class DayGroup(
    val dayStart: Long,
    val items: List<Transaction>,
    val incomeCents: Long,
    val expenseCents: Long
)

/**
 * 统计聚合纯函数：所有数值都来自本地数据库查询结果，不读写数据库，便于单元测试。
 * 统一口径：只有「已入账（CONFIRMED）」记录计入收入 / 支出 / 结余。
 */
object StatsCalculator {

    fun daysInMonth(year: Int, month0: Int, zone: TimeZone = TimeZone.getDefault()): Int {
        val cal = Calendar.getInstance(zone)
        cal.clear()
        cal.set(year, month0, 1)
        return cal.getActualMaximum(Calendar.DAY_OF_MONTH)
    }

    /** 将指定月份内已入账交易按「日」汇总，返回该月每一天（无交易的日子金额为 0） */
    fun dailyBuckets(
        year: Int,
        month0: Int,
        transactions: List<Transaction>,
        zone: TimeZone = TimeZone.getDefault()
    ): List<DayBucket> {
        val days = daysInMonth(year, month0, zone)
        val income = LongArray(days)
        val expense = LongArray(days)
        val cal = Calendar.getInstance(zone)
        for (t in transactions) {
            if (t.status != TxStatus.CONFIRMED || t.amountCents <= 0) continue
            cal.timeInMillis = t.txnTime
            if (cal.get(Calendar.YEAR) != year || cal.get(Calendar.MONTH) != month0) continue
            val idx = cal.get(Calendar.DAY_OF_MONTH) - 1
            if (idx !in 0 until days) continue
            when {
                t.isSettlement -> expense[idx] -= t.amountCents // 退款 / AA 回款冲减当日支出，不计入收入
                t.type == TxType.INCOME -> income[idx] += t.amountCents
                else -> expense[idx] += t.amountCents
            }
        }
        return (0 until days).map { DayBucket(it + 1, income[it], expense[it]) }
    }

    /**
     * 以 endYear / endMonth0 为最后一个月，向前取 count 个月，输出按时间正序的月度收支。
     * 不在区间内的月份、非已入账记录都会被忽略。
     */
    fun monthlyBuckets(
        endYear: Int,
        endMonth0: Int,
        count: Int,
        transactions: List<Transaction>,
        zone: TimeZone = TimeZone.getDefault()
    ): List<MonthBucket> {
        if (count <= 0) return emptyList()
        val keys = ArrayList<Int>(count) // year * 12 + month0
        for (offset in count - 1 downTo 0) {
            val ym = shiftMonth(endYear, endMonth0, -offset)
            keys.add(ym[0] * 12 + ym[1])
        }
        val indexOf = HashMap<Int, Int>()
        keys.forEachIndexed { index, key -> indexOf[key] = index }
        val income = LongArray(count)
        val expense = LongArray(count)
        val cal = Calendar.getInstance(zone)
        for (t in transactions) {
            if (t.status != TxStatus.CONFIRMED || t.amountCents <= 0) continue
            cal.timeInMillis = t.txnTime
            val key = cal.get(Calendar.YEAR) * 12 + cal.get(Calendar.MONTH)
            val idx = indexOf[key] ?: continue
            when {
                t.isSettlement -> expense[idx] -= t.amountCents // 退款 / AA 回款冲减当月支出，不计入收入
                t.type == TxType.INCOME -> income[idx] += t.amountCents
                else -> expense[idx] += t.amountCents
            }
        }
        return keys.mapIndexed { index, key ->
            MonthBucket(key / 12, key % 12, income[index], expense[index])
        }
    }

    /** 将账单列表（已按时间倒序）按自然日分组；组内保持原顺序，组按日期倒序 */
    fun groupByDay(
        transactions: List<Transaction>,
        zone: TimeZone = TimeZone.getDefault()
    ): List<DayGroup> {
        val cal = Calendar.getInstance(zone)
        val order = ArrayList<Long>()
        val grouped = HashMap<Long, ArrayList<Transaction>>()
        for (t in transactions) {
            cal.timeInMillis = t.txnTime
            cal.set(Calendar.HOUR_OF_DAY, 0)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            val key = cal.timeInMillis
            val bucket = grouped[key]
            if (bucket == null) {
                val created = ArrayList<Transaction>()
                created.add(t)
                grouped[key] = created
                order.add(key)
            } else {
                bucket.add(t)
            }
        }
        return order.map { key ->
            val items = grouped[key] ?: emptyList()
            var income = 0L
            var expense = 0L
            for (t in items) {
                if (t.status != TxStatus.CONFIRMED) continue
                when {
                    t.isSettlement -> expense -= t.amountCents
                    t.type == TxType.INCOME -> income += t.amountCents
                    else -> expense += t.amountCents
                }
            }
            DayGroup(key, items, income, expense)
        }
    }

    /**
     * 商家统计（仅统计已入账支出）：
     * - 商家名先按合并别名映射为统一名称（原名与分类不被修改）；
     * - 净支出 = 该商家支出合计 − 关联到这些支出的退款 / AA 回款（不论回款发生时间）；
     * - 客单价 = 净支出 / 笔数（四舍五入到分）。
     * @param expenses 作为统计口径的支出流水（调用方按时间范围筛好）
     * @param allTxns 全部流水（用于查找关联到这些支出的退款 / AA 回款）
     */
    fun merchantStats(expenses: List<Transaction>, allTxns: List<Transaction>, aliases: Map<String, String>): List<MerchantStat> {
        val linkedByExpense = HashMap<Long, Long>()
        for (t in allTxns) {
            if (!t.isSettlement || t.status != TxStatus.CONFIRMED) continue
            linkedByExpense[t.linkId] = (linkedByExpense[t.linkId] ?: 0L) + t.amountCents
        }
        class Acc {
            var count = 0
            var gross = 0L
            var net = 0L
        }
        val map = LinkedHashMap<String, Acc>()
        for (t in expenses) {
            if (t.type != TxType.EXPENSE || t.status != TxStatus.CONFIRMED || t.amountCents <= 0) continue
            val raw = t.merchant.trim().ifEmpty { "未识别商户" }
            val key = aliases[raw]?.takeIf { it.isNotBlank() } ?: raw
            val acc = map.getOrPut(key) { Acc() }
            acc.count++
            acc.gross += t.amountCents
            acc.net += t.amountCents - (linkedByExpense[t.id] ?: 0L)
        }
        return map.map { (name, acc) ->
            val avg = if (acc.count > 0) {
                if (acc.net >= 0) (acc.net + acc.count / 2) / acc.count else -((-acc.net + acc.count / 2) / acc.count)
            } else 0L
            MerchantStat(name, acc.count, acc.gross, acc.net, avg)
        }
    }

    /** 占比整数百分比（四舍五入，0..100） */
    fun percent(part: Long, total: Long): Int {
        if (total <= 0 || part <= 0) return 0
        return ((part * 100 + total / 2) / total).toInt().coerceIn(0, 100)
    }

    /** 月份偏移：返回 [year, month0]，自动跨年进位 */
    fun shiftMonth(year: Int, month0: Int, delta: Int): IntArray {
        val cal = Calendar.getInstance(Locale.US)
        cal.clear()
        cal.set(year, month0, 1)
        cal.add(Calendar.MONTH, delta)
        return intArrayOf(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH))
    }
}
