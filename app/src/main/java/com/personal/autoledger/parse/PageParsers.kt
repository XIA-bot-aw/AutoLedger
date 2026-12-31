package com.personal.autoledger.parse

import com.personal.autoledger.model.Observation
import com.personal.autoledger.model.Origin
import com.personal.autoledger.model.TxSource
import com.personal.autoledger.model.TxType
import java.util.Calendar

/** 无障碍服务从页面节点树收集到的原始文本（按页面顺序拼接的各节点文本） */
data class RawPage(
    val pkg: String,
    val lines: List<String>,
    val capturedAt: Long
)

/**
 * 页面采集统一入口：仅处理微信与支付宝页面，其余包名直接返回 null。
 * 解析策略保守：页面必须同时出现交易状态触发词、页面字段标记与唯一金额，否则放弃，避免生成错误账目。
 */
object PageParsers {
    const val PKG_WECHAT = "com.tencent.mm"
    const val PKG_ALIPAY = "com.eg.android.AlipayGphone"

    fun isSupportedPackage(pkg: String?): Boolean = pkg == PKG_WECHAT || pkg == PKG_ALIPAY

    fun parse(raw: RawPage, trace: ParseTrace? = null): Observation? = when (raw.pkg) {
        PKG_WECHAT -> WeChatPageParser.parse(raw, trace)
        PKG_ALIPAY -> AlipayPageParser.parse(raw, trace)
        else -> {
            trace?.fail("包名支持", "只解析微信（$PKG_WECHAT）与支付宝（$PKG_ALIPAY）页面，当前包名：${pkgOrEmpty(raw.pkg)}")
            null
        }
    }

    private fun pkgOrEmpty(pkg: String): String = if (pkg.isBlank()) "（空）" else pkg
}

/** 页面采集去抖（纯函数）：同一页面内容签名在 SAME_PAGE_MS 内只处理一次，内容变化则立即处理 */
object PageThrottle {
    const val SAME_PAGE_MS = 10_000L

    fun shouldProcess(signature: String, lastSignature: String, lastAt: Long, now: Long): Boolean {
        if (signature.isEmpty()) return false
        if (signature != lastSignature) return true
        return now - lastAt >= SAME_PAGE_MS
    }
}

/** 页面解析的适配器规格 */
internal class PageCaptureSpec(
    val source: TxSource,
    val expenseTriggers: List<String>,
    val incomeTriggers: List<String>,
    val negative: List<String>,
    val promo: List<String>,
    val pageMarkers: List<String>,
    val merchantLabels: List<String>,
    val methodLabels: List<String>,
    val amountLabels: List<String>,
    val uiWords: Set<String>
)

internal object PageParseCore {
    fun parse(raw: RawPage, spec: PageCaptureSpec, trace: ParseTrace? = null): Observation? {
        val lines = raw.lines.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (lines.size < 2) {
            trace?.fail("内容行数", "页面文本不足 2 行，无法判定为支付 / 账单页")
            return null
        }
        val full = lines.joinToString("\n")

        // 失败 / 待支付 / 取消 / 退款页面直接放弃
        val negativeHit = spec.negative.firstOrNull { full.contains(it) }
        if (negativeHit != null) {
            trace?.fail("失败 / 取消页过滤", "命中「$negativeHit」")
            return null
        }
        // 营销、借贷类页面放弃
        val promoHit = spec.promo.firstOrNull { full.contains(it) }
        if (promoHit != null) {
            trace?.fail("营销页过滤", "命中营销 / 借贷词「$promoHit」")
            return null
        }
        // 必须出现账单 / 交易详情类字段标记，避免聊天文本里的「支付成功」误触发
        if (spec.pageMarkers.none { full.contains(it) }) {
            trace?.fail("字段标记", "未出现「${spec.pageMarkers.first()}」等账单详情字段，疑似聊天或列表页")
            return null
        }
        trace?.pass("字段标记", "命中「${spec.pageMarkers.first { full.contains(it) }}」")

        val expenseHit = spec.expenseTriggers.firstOrNull { full.contains(it) }
        val incomeHit = spec.incomeTriggers.firstOrNull { full.contains(it) }
        // 同时命中或都未命中 → 方向不明，放弃
        if ((expenseHit != null) == (incomeHit != null)) {
            trace?.fail(
                "方向唯一",
                if (expenseHit != null) "支出与收入触发词同时出现（$expenseHit / $incomeHit）" else "没有出现支付成功 / 收款到账类触发词"
            )
            return null
        }
        val type = if (expenseHit != null) TxType.EXPENSE else TxType.INCOME

        val amount = PageFields.extractAmount(lines, spec.amountLabels)
        if (amount == null) {
            trace?.fail("金额唯一", "页面没有唯一的金额（多个金额并列或缺少 ¥ / 实付标签）")
            return null
        }
        trace?.pass(
            "方向与金额",
            "命中「${expenseHit ?: incomeHit}」→ ${type.label} ¥${Money.formatYuan(amount)}"
        )

        val merchant = if (type == TxType.EXPENSE) {
            val labelled = PageFields.valueAfterLabel(lines, spec.merchantLabels)
                ?.let { FieldCleaner.cleanMerchant(it) }
                ?.takeIf { it.isNotEmpty() && !PageFields.looksLikeNonMerchant(it) }
            labelled ?: PageFields.fallbackMerchant(lines, spec.uiWords)
        } else ""
        trace?.pass("生成账目", if (merchant.isEmpty()) "商户未识别，将进入待确认" else "商户：$merchant")

        val method = PageFields.extractPaymentMethod(lines, spec.methodLabels)
        val explicitTime = TimeTextParser.parse(full, raw.capturedAt)
        val now = System.currentTimeMillis()
        return Observation(
            source = spec.source,
            type = type,
            amountCents = amount,
            merchant = merchant,
            paymentMethod = method,
            txnTime = explicitTime ?: raw.capturedAt,
            timeInferred = explicitTime == null,
            origin = Origin.PAGE,
            rawText = full.take(500),
            observedAt = now
        )
    }
}

/** 页面字段提取工具（纯函数） */
internal object PageFields {
    private val CURRENCY = Regex("""[¥￥]\s*(\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)""")
    private val SIGNED_LINE = Regex("""^[-+]\s*(\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)$""")
    private val NUMBER = Regex("""^\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?$|^\d+(?:\.\d{1,2})?$""")

    private val METHOD_WORDS = listOf(
        "零钱通", "零钱", "余额宝", "花呗", "信用卡", "储蓄卡", "借记卡", "银行卡", "云闪付",
        "招商银行", "工商银行", "建设银行", "农业银行", "中国银行", "交通银行", "邮储银行",
        "平安银行", "中信银行", "浦发银行", "光大银行", "兴业银行", "民生银行", "广发银行", "余额"
    )

    private val TIME_LIKE = Regex("""\d{1,4}[-/年月日:：]""")

    /**
     * 金额提取：优先取「实付 / 金额」等标签后的数值；否则取带 ¥/￥ 的金额；否则取独立成行的带符号金额。
     * 同级别出现多个不同金额视为歧义，返回 null（宁可放弃，不生成错误账目）。
     */
    fun extractAmount(lines: List<String>, amountLabels: List<String>): Long? {
        val labelled = LinkedHashSet<Long>()
        for (i in lines.indices) {
            val line = lines[i]
            for (label in amountLabels) {
                if (line == label) {
                    for (j in i + 1 until minOf(i + 3, lines.size)) {
                        val v = parseMoneyLine(lines[j]) ?: continue
                        labelled.add(v)
                        break
                    }
                } else if (line.startsWith(label) && line.length > label.length) {
                    val rest = line.substring(label.length).trimStart(':', '：', ' ').trim()
                    parseMoneyLine(rest)?.let { labelled.add(it) }
                }
            }
        }
        if (labelled.size == 1) return labelled.first()
        if (labelled.size > 1) return null

        val currency = LinkedHashSet<Long>()
        for (line in lines) {
            CURRENCY.findAll(line).forEach { m -> Money.parseToCents(m.groupValues[1])?.let { currency.add(it) } }
        }
        if (currency.size == 1) return currency.first()
        if (currency.size > 1) return null

        val signed = LinkedHashSet<Long>()
        for (line in lines) {
            SIGNED_LINE.matchEntire(line)?.let { m -> Money.parseToCents(m.groupValues[1])?.let { signed.add(it) } }
        }
        return if (signed.size == 1) signed.first() else null
    }

    private fun parseMoneyLine(text: String): Long? {
        val s = text.trim()
        if (s.isEmpty()) return null
        CURRENCY.find(s)?.let { m -> return Money.parseToCents(m.groupValues[1]) }
        val cleaned = s.trimStart('-', '+', ' ').trim()
        if (NUMBER.matches(cleaned)) return Money.parseToCents(cleaned)
        return null
    }

    /** 取「标签行 → 下一行值」或「标签：值」形式的字段值；按 labels 的优先级顺序查找，找不到返回 null */
    fun valueAfterLabel(lines: List<String>, labels: List<String>): String? {
        for (label in labels) {
            for (i in lines.indices) {
                val line = lines[i].trim()
                if (line == label) {
                    val next = lines.getOrNull(i + 1)?.trim().orEmpty()
                    if (next.isNotEmpty() && next != label) return next
                } else if (line.startsWith(label) && line.length > label.length) {
                    val tail = line.substring(label.length)
                    // 前缀匹配要求标签后紧跟冒号或空格，避免「商户」误匹配「商户全称」这类标签行
                    if (tail.first() != ':' && tail.first() != '：' && tail.first() != ' ') continue
                    val rest = tail.trimStart(':', '：', ' ').trim()
                    if (rest.isNotEmpty()) return rest
                }
            }
        }
        return null
    }

    fun extractPaymentMethod(lines: List<String>, methodLabels: List<String>): String {
        valueAfterLabel(lines, methodLabels)?.let { raw ->
            val c = FieldCleaner.cleanPaymentMethod(raw)
            if (c.isNotEmpty() && c.length <= 20) return c
        }
        for (line in lines) {
            for (w in METHOD_WORDS) {
                if (line.contains(w)) return w
            }
        }
        return ""
    }

    /** 标签缺失时的商户回退：取页面中第一个不像界面文案 / 金额 / 时间的短文本行 */
    fun fallbackMerchant(lines: List<String>, uiWords: Set<String>): String {
        for (line in lines) {
            if (line in uiWords) continue
            // 支付方式词（零钱、余额宝等）不是商户
            if (METHOD_WORDS.any { line == it || line == "支付方式" + it || line == "付款方式" + it }) continue
            if (line.length !in 2..30) continue
            if (line.contains("¥") || line.contains("￥")) continue
            if (line.contains("：") || line.contains(":")) continue
            if (TIME_LIKE.containsMatchIn(line)) continue
            if (line.any { it.isDigit() }) continue
            if (line.contains("成功") || line.contains("支付") || line.contains("收款") || line.contains("账单")) continue
            val c = FieldCleaner.cleanMerchant(line)
            if (c.isNotEmpty()) return c
        }
        return ""
    }

    fun looksLikeNonMerchant(s: String): Boolean =
        s.contains("¥") || s.contains("￥") ||
            s.contains("支付成功") || s.contains("付款成功") || s.contains("交易成功") ||
            TIME_LIKE.containsMatchIn(s) || s.length > 40
}

/** 页面时间解析：支持 yyyy-MM-dd HH:mm[:ss]、yyyy年M月d日 HH:mm、MM-dd HH:mm 与 HH:mm（缺失部分用采集时刻补齐） */
object TimeTextParser {
    private val FULL = Regex("""(20\d{2})[-/年.](\d{1,2})[-/月.](\d{1,2})日?\s+(\d{1,2}):(\d{2})(?::(\d{2}))?""")
    private val MONTH_DAY = Regex("""(?<!\d)(\d{1,2})[-/月](\d{1,2})日?\s+(\d{1,2}):(\d{2})(?::(\d{2}))?""")
    private val CLOCK = Regex("""(?<![\d:])(\d{1,2}):(\d{2})(?::(\d{2}))?(?![\d:])""")

    fun parse(text: String, capturedAt: Long): Long? {
        val base = Calendar.getInstance().apply { timeInMillis = capturedAt }
        FULL.find(text)?.let { m ->
            return build(
                m.groupValues[1].toInt(), m.groupValues[2].toInt() - 1, m.groupValues[3].toInt(),
                m.groupValues[4].toInt(), m.groupValues[5].toInt(), m.groupValues[6].ifEmpty { "0" }.toInt()
            )
        }
        MONTH_DAY.find(text)?.let { m ->
            return build(
                base.get(Calendar.YEAR), m.groupValues[1].toInt() - 1, m.groupValues[2].toInt(),
                m.groupValues[3].toInt(), m.groupValues[4].toInt(), m.groupValues[5].ifEmpty { "0" }.toInt()
            )
        }
        CLOCK.find(text)?.let { m ->
            return build(
                base.get(Calendar.YEAR), base.get(Calendar.MONTH), base.get(Calendar.DAY_OF_MONTH),
                m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].ifEmpty { "0" }.toInt()
            )
        }
        return null
    }

    private fun build(year: Int, month0: Int, day: Int, hour: Int, minute: Int, second: Int): Long? {
        if (month0 !in 0..11 || day !in 1..31 || hour !in 0..23 || minute !in 0..59 || second !in 0..59) return null
        return try {
            val cal = Calendar.getInstance()
            cal.isLenient = false
            cal.clear()
            cal.set(year, month0, day, hour, minute, second)
            cal.timeInMillis
        } catch (e: IllegalArgumentException) {
            null
        }
    }
}

/** 微信支付页面解析：支付成功页 / 账单详情页 / 转账详情页 */
object WeChatPageParser {
    private val SPEC = PageCaptureSpec(
        source = TxSource.WECHAT,
        expenseTriggers = listOf("支付成功", "付款成功", "交易成功", "已支付", "已付款", "付款给", "已转账"),
        incomeTriggers = listOf("收款到账", "已收款", "收款成功", "已收钱", "收到转账"),
        negative = listOf("支付失败", "付款失败", "交易失败", "待支付", "待付款", "未支付", "已取消", "取消支付", "已关闭", "退款成功", "已退款"),
        promo = listOf("优惠券", "立减金", "抽奖", "领券", "最高减", "免单", "借款", "额度", "还款", "免息", "分期"),
        pageMarkers = listOf("账单详情", "交易单号", "商户单号", "支付方式", "扣款方式", "收款方", "商户全称", "商户名称", "商品说明", "转账详情"),
        merchantLabels = listOf("商户全称", "商户名称", "收款方", "收款商户", "商户", "商品说明", "商品"),
        methodLabels = listOf("支付方式", "扣款方式"),
        amountLabels = listOf("实付金额", "实付", "付款金额", "支付金额", "交易金额", "金额"),
        uiWords = WECHAT_UI_WORDS
    )

    fun parse(raw: RawPage, trace: ParseTrace? = null): Observation? = PageParseCore.parse(raw, SPEC, trace)
}

/** 支付宝支付页面解析：支付成功页 / 账单详情页 / 收款到账页 */
object AlipayPageParser {
    private val SPEC = PageCaptureSpec(
        source = TxSource.ALIPAY,
        expenseTriggers = listOf("支付成功", "付款成功", "交易成功", "已支付", "已付款", "付款给", "成功付款", "已成功付款"),
        incomeTriggers = listOf("收款成功", "已收款", "收款到账", "已收钱", "到账", "收到一笔"),
        negative = listOf("支付失败", "付款失败", "待支付", "待付款", "未支付", "已取消", "取消支付", "交易关闭", "退款"),
        promo = listOf("优惠券", "抽奖", "领券", "借贷", "借款", "额度", "理财", "基金", "分期"),
        pageMarkers = listOf("账单详情", "交易单号", "商户订单号", "支付方式", "付款方式", "收款方", "付款给", "收款人", "商品说明", "商品名称"),
        merchantLabels = listOf("收款方", "商户名称", "商户全称", "付款给", "收款人", "商品说明", "商品名称", "商品"),
        methodLabels = listOf("支付方式", "付款方式"),
        amountLabels = listOf("实付金额", "实付", "付款金额", "支付金额", "交易金额", "金额"),
        uiWords = ALIPAY_UI_WORDS
    )

    fun parse(raw: RawPage, trace: ParseTrace? = null): Observation? = PageParseCore.parse(raw, SPEC, trace)
}

private val WECHAT_UI_WORDS = setOf(
    "账单详情", "支付成功", "付款成功", "交易成功", "当前状态", "支付时间", "支付方式", "扣款方式",
    "交易单号", "商户单号", "商品", "商户全称", "收款方", "完成", "查看账单", "微信支付", "返回", "关闭",
    "全部账单", "联系商户", "常见问题", "账单服务", "找商家", "转账详情", "收款到账"
)

private val ALIPAY_UI_WORDS = setOf(
    "账单详情", "支付成功", "付款成功", "交易成功", "当前状态", "支付时间", "付款方式", "支付方式",
    "交易单号", "订单号", "商户订单号", "商品说明", "商品名称", "收款方", "付款给", "收款人",
    "完成", "查看账单", "支付宝", "返回", "关闭", "全部账单", "联系商户", "常见问题"
)
