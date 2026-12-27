package com.personal.autoledger.parse

import com.personal.autoledger.model.Observation
import com.personal.autoledger.model.Origin
import com.personal.autoledger.model.TxSource
import com.personal.autoledger.model.TxType

/** 通知监听读到的原始字段（由 NotificationListenerService 填充） */
data class RawNotification(
    val pkg: String,
    val title: String,
    val text: String,
    val bigText: String,
    val postTime: Long
) {
    fun lines(): List<String> = listOf(title, text, bigText)
        .flatMap { it.split('\n') }
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
}

object NotificationParsers {
    const val PKG_WECHAT = "com.tencent.mm"
    const val PKG_ALIPAY = "com.eg.android.AlipayGphone"

    /** 按包名路由到对应适配器；微信/支付宝以外的通知交给银行动账解析器（不匹配则返回 null） */
    fun parse(raw: RawNotification): Observation? = when (raw.pkg) {
        PKG_WECHAT -> WeChatNotificationParser.parse(raw)
        PKG_ALIPAY -> AlipayNotificationParser.parse(raw)
        else -> BankNotificationParser.parse(raw)
    }
}

/** 通知金额候选提取：仅接受带 ¥/￥ 或「元」单位的数字，避免把时间、订单号误当金额 */
internal object NotifyAmounts {
    private val CURRENCY = Regex("""[¥￥]\s*(\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)""")
    private val YUAN = Regex("""(\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?)\s*元""")

    private data class Cand(val start: Int, val cents: Long)

    private fun candidates(text: String): Pair<List<Cand>, List<Cand>> {
        val currency = CURRENCY.findAll(text).mapNotNull { m ->
            Money.parseToCents(m.groupValues[1])?.let { Cand(m.range.first, it) }
        }.toList()
        val yuan = YUAN.findAll(text).mapNotNull { m ->
            Money.parseToCents(m.groupValues[1])?.let { Cand(m.range.first, it) }
        }.toList()
        return currency to yuan
    }

    /**
     * 从触发词结束位置向后取最近的金额候选；优先带货币符号的金额。
     * 最近位置若存在不同金额并列，则视为歧义返回 null。
     */
    fun amountAfterTrigger(text: String, anchorEnd: Int): Long? {
        val (currency, yuan) = candidates(text)
        val pool = currency.ifEmpty { yuan }
        if (pool.isEmpty()) return null
        val after = pool.filter { it.start >= anchorEnd }
        val effective = after.ifEmpty { pool }
        val chosenStart = effective.minOf { it.start }
        val values = effective.filter { it.start == chosenStart }.map { it.cents }.distinct()
        return if (values.size == 1) values[0] else null
    }
}

/** 微信支付通知解析适配器 */
object WeChatNotificationParser {
    private val EXPENSE_TRIGGERS = listOf("已支付", "支付成功", "付款成功", "成功付款", "已付款", "已成功支付", "扣款成功")
    private val INCOME_TRIGGERS = listOf("收款到账", "已收款", "收款成功", "已收钱", "收到转账", "到账")
    private val TITLE_OK = listOf("微信支付", "微信收款助手", "微信收款商业版")
    private val PROMO = listOf("优惠券", "立减金", "抽奖", "领券", "最高减", "免单", "借款", "额度", "还款", "账单已出", "免息", "分期")
    private val MERCHANT = Regex("""(?:收款方|商户名称|商户全称|商户|付款方)\s*[:：]\s*([^\s，,。;；|:：]{1,30})""")

    fun parse(raw: RawNotification): Observation? {
        val lines = raw.lines()
        if (lines.isEmpty()) return null
        val title = raw.title.trim()
        val full = lines.joinToString(" ")
        // 触发词只在正文里匹配，避免标题「微信支付」等固定文案干扰判定
        val body = lines.filter { it != title }.joinToString(" ")
        if (body.isEmpty()) return null
        val titleOk = TITLE_OK.any { title.contains(it) } || title.contains("微信支付") || body.contains("微信支付") || body.contains("微信收款助手")
        if (!titleOk) return null
        if (PROMO.any { body.contains(it) }) return null

        val expenseHit = firstHit(body, EXPENSE_TRIGGERS)
        val incomeHit = firstHit(body, INCOME_TRIGGERS)
        // 同时出现支出、收入触发词 → 语义不明，直接放弃，避免生成错误账目
        if ((expenseHit != null) == (incomeHit != null)) return null
        val hit = expenseHit ?: incomeHit!!
        val type = if (expenseHit != null) TxType.EXPENSE else TxType.INCOME
        val amount = NotifyAmounts.amountAfterTrigger(body, hit.second) ?: return null
        val merchant = if (type == TxType.EXPENSE) {
            MERCHANT.find(body)?.groupValues?.get(1)?.let { FieldCleaner.cleanMerchant(it) } ?: ""
        } else ""
        val now = System.currentTimeMillis()
        val txnTime = if (raw.postTime > 0) raw.postTime else now
        return Observation(
            source = TxSource.WECHAT,
            type = type,
            amountCents = amount,
            merchant = merchant,
            paymentMethod = "",
            txnTime = txnTime,
            timeInferred = true,
            origin = Origin.NOTIFY,
            rawText = full.take(500),
            observedAt = now
        )
    }

    private fun firstHit(text: String, triggers: List<String>): Pair<String, Int>? {
        var best: Pair<String, Int>? = null
        for (t in triggers) {
            val idx = text.indexOf(t)
            if (idx >= 0 && (best == null || idx < best.second)) best = t to idx
        }
        return best?.let { it.first to (it.second + it.first.length) }
    }
}

/** 支付宝通知解析适配器 */
object AlipayNotificationParser {
    private val TITLE_OK = listOf("支付宝", "交易提醒", "服务提醒", "支付助手", "收款")
    private val EXPENSE_WORDS = listOf("付款成功", "支付成功", "成功付款", "已成功付款", "已付款", "已支付", "扣款成功")
    private val INCOME_WORDS = listOf("收款成功", "成功收款", "已收款", "收款到账", "已收钱", "到账", "收到一笔")
    private val NEGATIVE = listOf("支付失败", "付款失败", "待支付", "待付款", "未支付", "已取消", "取消支付", "退款", "待还", "请付款", "立即付款", "开通", "领取")
    private val PROMO = listOf("优惠券", "红包", "抽奖", "立减", "最高", "免单", "借款", "额度", "还款", "理财", "基金", "收益到账")
    private val MERCHANT = Regex("""(?:收款方|商户名称|商户|收款人|付款给)\s*[:：]\s*([^\s，,。;；|:：]{1,30})""")

    fun parse(raw: RawNotification): Observation? {
        val lines = raw.lines()
        if (lines.isEmpty()) return null
        val title = raw.title.trim()
        val full = lines.joinToString(" ")
        // 标题「支付宝」本身含「支付」二字，方向判定与金额提取只使用正文，避免误判
        val body = lines.filter { it != title }.joinToString(" ")
        if (body.isEmpty()) return null
        val titleOk = TITLE_OK.any { title.contains(it) } || full.contains("支付宝")
        if (!titleOk) return null
        if (NEGATIVE.any { body.contains(it) }) return null
        if (PROMO.any { body.contains(it) }) return null

        val directExpense = firstHit(body, EXPENSE_WORDS)
        val directIncome = firstHit(body, INCOME_WORDS)
        // 支付宝常见句式「你已成功向XX付款12.00元」：无连续触发词，用「付款/支付 + 成功/已」组合判定
        val looseExpenseIdx = firstIndex(body, listOf("付款", "支付"))
        val looseExpense = (looseExpenseIdx >= 0) && (body.contains("成功") || body.contains("已"))
        val looseIncomeIdx = firstIndex(body, listOf("收款", "到账"))
        val looseIncome = (looseIncomeIdx >= 0) && (body.contains("成功") || body.contains("已"))

        val expenseAnchor: Int? = when {
            directExpense != null -> directExpense.second
            looseExpense -> looseExpenseIdx + 2
            else -> null
        }
        val incomeAnchor: Int? = when {
            directIncome != null -> directIncome.second
            looseIncome -> looseIncomeIdx + 2
            else -> null
        }
        if ((expenseAnchor == null) == (incomeAnchor == null)) return null
        val isExpense = expenseAnchor != null
        val anchor = if (isExpense) expenseAnchor!! else incomeAnchor!!
        val amount = NotifyAmounts.amountAfterTrigger(body, anchor) ?: return null
        val merchant = if (isExpense) {
            MERCHANT.find(body)?.groupValues?.get(1)?.let { FieldCleaner.cleanMerchant(it) } ?: ""
        } else ""
        val now = System.currentTimeMillis()
        val txnTime = if (raw.postTime > 0) raw.postTime else now
        return Observation(
            source = TxSource.ALIPAY,
            type = if (isExpense) TxType.EXPENSE else TxType.INCOME,
            amountCents = amount,
            merchant = merchant,
            paymentMethod = "",
            txnTime = txnTime,
            timeInferred = true,
            origin = Origin.NOTIFY,
            rawText = full.take(500),
            observedAt = now
        )
    }

    private fun firstHit(text: String, triggers: List<String>): Pair<String, Int>? {
        var best: Pair<String, Int>? = null
        for (t in triggers) {
            val idx = text.indexOf(t)
            if (idx >= 0 && (best == null || idx < best.second)) best = t to idx
        }
        return best?.let { it.first to (it.second + it.first.length) }
    }

    private fun firstIndex(text: String, words: List<String>): Int {
        var idx = -1
        for (w in words) {
            val i = text.indexOf(w)
            if (i >= 0 && (idx < 0 || i < idx)) idx = i
        }
        return idx
    }
}
