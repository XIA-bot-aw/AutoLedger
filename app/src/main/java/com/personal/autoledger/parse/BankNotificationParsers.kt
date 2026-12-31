package com.personal.autoledger.parse

import com.personal.autoledger.model.Observation
import com.personal.autoledger.model.Origin
import com.personal.autoledger.model.TxSource
import com.personal.autoledger.model.TxType

/** 支持的银行：名称、通知里可能出现的称呼、手机银行 App 包名 */
data class BankInfo(val name: String, val keywords: List<String>, val packages: List<String>)

/**
 * 银行动账通知解析器（仅解析通知正文，不做任何主动查询）：
 * 支持招商银行与另外 13 家银行的消费 / 入账类 App 推送通知。
 * 保守策略：必须同时满足「能确认银行」「方向触发词唯一」「金额唯一且排除余额/额度/手续费」才生成记录；
 * 未提供商户的通知不猜测商户，记录会进入「待确认」等待人工补全；验证码、营销、账单、还款提醒等一律忽略。
 */
object BankNotificationParser {

    val BANKS: List<BankInfo> = listOf(
        BankInfo("招商银行", listOf("招商银行", "招行"), listOf("cmb.pb")),
        BankInfo("工商银行", listOf("工商银行", "工行"), listOf("com.icbc", "com.icbc.im")),
        BankInfo("建设银行", listOf("建设银行", "建行"), listOf("com.chinamworld.main")),
        BankInfo("农业银行", listOf("农业银行", "农行"), listOf("com.android.bankabc")),
        BankInfo("中国银行", listOf("中国银行", "中行"), listOf("com.chinamworld.bocmbci")),
        BankInfo("交通银行", listOf("交通银行", "交行"), listOf("com.bankcomm.Bankcomm")),
        BankInfo("邮储银行", listOf("邮储银行", "邮政储蓄", "邮储"), listOf("com.yitong.mbank.psbc")),
        BankInfo("平安银行", listOf("平安银行"), listOf("com.pingan.paces.ccms", "com.pingan.bank")),
        BankInfo("中信银行", listOf("中信银行"), listOf("com.ecitic.bank.mobile")),
        BankInfo("浦发银行", listOf("浦发银行", "浦东发展银行"), listOf("cn.com.spdb.mobilebank.per")),
        BankInfo("光大银行", listOf("光大银行"), listOf("com.cebbank.mobile.cemb")),
        BankInfo("兴业银行", listOf("兴业银行"), listOf("com.cib.cibmb")),
        BankInfo("民生银行", listOf("民生银行"), listOf("com.cmbc.cc.mbank")),
        BankInfo("广发银行", listOf("广发银行"), listOf("com.cgbchina.xpt"))
    )

    private val EXPENSE_TRIGGERS = listOf("支出", "消费", "扣款", "转出", "支付", "取现", "取款", "缴费", "代扣", "POS")
    private val INCOME_TRIGGERS = listOf("收入", "入账", "转入", "存入", "代发", "工资", "收款", "汇入", "到账")
    private val IGNORE_WORDS = listOf(
        "验证码", "校验码", "动态码", "登录", "密码", "优惠", "活动", "抽奖", "领券", "立减金", "分期",
        "额度", "账单已出", "还款提醒", "自动还款", "理财", "基金", "积分", "邀请", "手续费减免",
        "最低还款", "年费", "退款", "退货", "请核对", "谨防", "诈骗", "贷款", "提现", "红包"
    )
    private val CURRENCY = Regex("""(?:人民币|RMB|CNY|[¥￥])\s*([0-9][0-9,]*(?:\.\d{1,2})?)""")
    private val YUAN = Regex("""([0-9][0-9,]*(?:\.\d{1,2})?)\s*元""")
    private val TAIL = Regex("""(?:尾号|末四位|后四位)\s*[:：]?\s*(\d{4})""")
    private val MERCHANT_LABEL = Regex("""(?:商户名称|商户|交易对手|对方户名|收款方|收款人)\s*[:：]?\s*([^\s，,。;；|]{1,30})""")
    private val MERCHANT_INLINE = Regex("""在\s*([^\s，,。;；]{1,20}?)\s*(?:消费|支出|扣款|支付|刷卡)""")

    /** 按包名或通知文本识别银行；识别不到返回 null */
    fun detectBank(pkg: String, text: String): BankInfo? {
        for (bank in BANKS) {
            if (bank.keywords.any { text.contains(it) }) return bank
        }
        // 文本未写全称时再按 App 包名匹配
        return BANKS.firstOrNull { pkg in it.packages }
    }

    fun parse(raw: RawNotification, trace: ParseTrace? = null): Observation? {
        val title = raw.title.trim()
        val full = raw.lines().joinToString(" ")
        if (full.isBlank()) {
            trace?.fail("文本非空", "通知没有任何文本")
            return null
        }
        val bank = detectBank(raw.pkg, full)
        if (bank == null) {
            trace?.fail("银行识别", "文本未出现 14 家支持银行的名称，也不是其手机银行 App")
            return null
        }
        trace?.pass("银行识别", bank.name)
        val ignoreHit = IGNORE_WORDS.firstOrNull { full.contains(it) }
        if (ignoreHit != null) {
            trace?.fail("忽略词过滤", "命中「$ignoreHit」（验证码 / 营销 / 账单 / 还款类通知不入账）")
            return null
        }
        trace?.pass("忽略词过滤")

        val expenseHit = firstHit(full, EXPENSE_TRIGGERS)
        val incomeHit = firstHit(full, INCOME_TRIGGERS)
        // 方向必须唯一：同时出现支出与收入词时放弃
        if ((expenseHit == null) == (incomeHit == null)) {
            trace?.fail(
                "方向唯一",
                if (expenseHit != null) "支出与收入触发词同时出现" else "没有出现支出 / 入账类触发词"
            )
            return null
        }
        val type = if (expenseHit != null) TxType.EXPENSE else TxType.INCOME
        val amount = extractAmount(full)
        if (amount == null) {
            trace?.fail("金额唯一", "除余额 / 额度 / 手续费之外的金额不唯一或缺失")
            return null
        }
        trace?.pass(
            "方向与金额",
            "命中「" + (if (expenseHit != null) expenseHit.first else incomeHit!!.first) +
                "」→ ${type.label} ¥${Money.formatYuan(amount)}"
        )

        val tail = TAIL.find(full)?.groupValues?.get(1)
        val cardType = when {
            full.contains("信用卡") -> "信用卡"
            full.contains("储蓄卡") || full.contains("借记卡") -> "储蓄卡"
            else -> "银行卡"
        }
        // 同一银行不同卡通过尾号区分，避免去重时误合并
        val method = bank.name + cardType + (if (tail != null) "($tail)" else "")

        val merchant = if (type == TxType.EXPENSE) {
            val rawMerchant = MERCHANT_LABEL.find(full)?.groupValues?.get(1)
                ?: MERCHANT_INLINE.find(full)?.groupValues?.get(1)
            rawMerchant?.let { FieldCleaner.cleanMerchant(it) } ?: ""
        } else ""
        // 防止把银行名 / 营销词当商户
        val cleanMerchant = if (merchant.length < 2 || BANKS.any { b -> merchant.contains(b.name) || merchant.contains("银行") }) "" else merchant
        trace?.pass("生成账目", if (cleanMerchant.isEmpty()) "商户未提供，将进入待确认" else "商户：$cleanMerchant")

        val now = System.currentTimeMillis()
        return Observation(
            source = TxSource.BANK,
            type = type,
            amountCents = amount,
            merchant = cleanMerchant,
            paymentMethod = method,
            txnTime = if (raw.postTime > 0) raw.postTime else now,
            timeInferred = true,
            origin = Origin.NOTIFY,
            rawText = full.take(500),
            observedAt = now
        )
    }

    /**
     * 金额提取：所有带货币单位（人民币 / ¥ / 元）的数字中，排除紧邻「余额 / 额度 / 可用 / 手续费」的候选；
     * 剩余候选必须只对应唯一金额值，出现多个不同金额视为歧义放弃。
     */
    private fun extractAmount(text: String): Long? {
        data class Cand(val start: Int, val cents: Long)

        val found = ArrayList<Cand>()
        for (m in CURRENCY.findAll(text)) {
            Money.parseToCents(m.groupValues[1])?.let { found.add(Cand(m.range.first, it)) }
        }
        for (m in YUAN.findAll(text)) {
            Money.parseToCents(m.groupValues[1])?.let { found.add(Cand(m.range.first, it)) }
        }
        val filtered = found.filter { c ->
            val prefix = text.substring((c.start - 12).coerceAtLeast(0), c.start)
            listOf("余额", "额度", "可用", "手续费").none { prefix.contains(it) }
        }
        val distinct = filtered.map { it.cents }.distinct()
        return if (distinct.size == 1) distinct[0] else null
    }

    private fun firstHit(text: String, triggers: List<String>): Pair<String, Int>? {
        var best: Pair<String, Int>? = null
        for (t in triggers) {
            val idx = text.indexOf(t)
            if (idx >= 0 && (best == null || idx < best.second)) best = t to (idx + t.length)
        }
        return best
    }
}
