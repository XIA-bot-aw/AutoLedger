package com.personal.autoledger.core

import com.personal.autoledger.model.Observation
import com.personal.autoledger.model.Origin
import com.personal.autoledger.model.Transaction
import com.personal.autoledger.model.TxStatus
import com.personal.autoledger.parse.FieldCleaner
import kotlin.math.abs

/**
 * 去重策略（纯函数）：
 *  - 通知之间：时间窗 3 分钟（同一笔支付的通知可能被系统重复投递）
 *  - 页面与已有记录：页面给出了明确的交易时间 → 时间窗 15 分钟（用户可能过一会儿才查看账单详情）；
 *    页面未给出交易时间（取采集时刻）→ 时间窗 3 分钟（页面刚打开时采集）
 *  - 金额、来源、收支类型必须完全一致；商户双方都非空时必须互相兼容，避免把两笔同额消费误合并
 *  - 多个候选时取时间最接近的；时间差相同则优先合并到待确认记录，再按 id 升序，保证结果确定
 */
object DedupePolicy {
    const val NOTIFY_WINDOW_MS = 3 * 60 * 1000L
    const val PAGE_INFERRED_WINDOW_MS = 3 * 60 * 1000L
    const val PAGE_EXPLICIT_WINDOW_MS = 15 * 60 * 1000L

    fun windowFor(obs: Observation): Long = when {
        obs.origin == Origin.NOTIFY -> NOTIFY_WINDOW_MS
        obs.timeInferred -> PAGE_INFERRED_WINDOW_MS
        else -> PAGE_EXPLICIT_WINDOW_MS
    }

    /** candidates 应已按 source/type/amount 预筛，这里做完整判定 */
    fun choose(candidates: List<Transaction>, obs: Observation): Transaction? {
        val window = windowFor(obs)
        return candidates.asSequence()
            .filter { c ->
                c.source == obs.source &&
                    c.type == obs.type &&
                    c.amountCents == obs.amountCents &&
                    abs(c.txnTime - obs.txnTime) <= window &&
                    FieldCleaner.merchantsCompatible(c.merchant, obs.merchant)
            }
            .sortedWith(
                compareBy<Transaction> { abs(it.txnTime - obs.txnTime) }
                    .thenBy { if (it.status == TxStatus.PENDING) 0 else 1 }
                    .thenBy { it.id }
            )
            .firstOrNull()
    }
}

/**
 * 合并策略（纯函数）：把新观察到的字段补进已有记录。
 * 规则：
 *  - 商户、支付方式：已有为空才用新值补齐（人工修改过的字段不会被采集覆盖）
 *  - 交易时间：已有是「采集时刻推断」而新观察带明确交易时间时，用明确时间覆盖
 *  - 待确认记录：合并后重新分类；分类命中且商户非空 → 自动转为已入账；已入账记录的分类保持不变
 *  - 原始文本：保留两份（相同则不重复追加），总长不超过 1500 字
 */
object MergePolicy {
    fun merge(existing: Transaction, obs: Observation, classify: (String) -> String?): Transaction {
        val merchant = existing.merchant.ifBlank { obs.merchant }
        val paymentMethod = existing.paymentMethod.ifBlank { obs.paymentMethod }
        val useNewTime = existing.timeInferred && !obs.timeInferred
        val txnTime = if (useNewTime) obs.txnTime else existing.txnTime
        val timeInferred = if (useNewTime) false else existing.timeInferred

        var category = existing.category
        var status = existing.status
        var remark = existing.remark
        if (existing.status == TxStatus.PENDING) {
            val c = classify(merchant)
            if (c != null) category = c
            if (c != null && merchant.isNotBlank()) {
                status = TxStatus.CONFIRMED
                remark = if (timeInferred) "交易时间取采集时刻" else ""
            }
        }

        var raw = existing.rawText
        if (obs.rawText.isNotBlank() && !existing.rawText.contains(obs.rawText)) {
            raw = if (existing.rawText.isBlank()) obs.rawText else (existing.rawText + "\n" + obs.rawText)
            if (raw.length > 1500) raw = raw.substring(0, 1500)
        }

        return existing.copy(
            merchant = merchant,
            paymentMethod = paymentMethod,
            txnTime = txnTime,
            timeInferred = timeInferred,
            category = category,
            status = status,
            remark = remark,
            rawText = raw
        )
    }
}
