package com.personal.autoledger.parse

/** 商户名、支付方式、关键词的清洗与归一化（纯函数） */
object FieldCleaner {
    private val ZERO_WIDTH = Regex("[\u200B-\u200D\uFEFF]")
    private val MULTI_SPACE = Regex("""\s+""")
    private val LEADING_NOISE = Regex("""^[\s:：,，.。、'"“”‘’<>《》]+""")
    private val TRAILING_NOISE = Regex("""[\s:：,，.。、;；'"“”‘’<>《》]+$""")

    private val GENERIC_MERCHANT = setOf(
        "商户", "收款方", "交易对方", "付款方", "商家", "商户名称", "对方", "未知", "暂无", "-", "--", "—"
    )

    /** 清洗商户名：去掉零宽字符、多余空白与首尾标点；通用占位符直接视为无商户 */
    fun cleanMerchant(raw: String?): String {
        if (raw == null) return ""
        var s = ZERO_WIDTH.replace(raw, "")
        s = s.replace('\n', ' ').replace('\r', ' ')
        s = MULTI_SPACE.replace(s, " ")
        s = LEADING_NOISE.replace(s, "")
        s = TRAILING_NOISE.replace(s, "")
        s = s.trim()
        if (s.isEmpty() || s in GENERIC_MERCHANT) return ""
        if (s.length > 60) s = s.substring(0, 60).trim()
        return s
    }

    /** 清洗支付方式，仅保留简短描述 */
    fun cleanPaymentMethod(raw: String?): String {
        if (raw == null) return ""
        var s = ZERO_WIDTH.replace(raw, "")
        s = MULTI_SPACE.replace(s.trim(), " ")
        s = TRAILING_NOISE.replace(s, "").trim()
        if (s.isEmpty()) return ""
        if (s.length > 30) s = s.substring(0, 30).trim()
        return s
    }

    /** 关键词/商户匹配归一化：去空白、转小写 */
    fun normalizeKeyword(raw: String?): String {
        if (raw == null) return ""
        return ZERO_WIDTH.replace(raw, "").lowercase().replace(MULTI_SPACE, "")
    }

    /** 判断两个商户名是否可视为同一商户（用于去重合并时防误合并） */
    fun merchantsCompatible(a: String, b: String): Boolean {
        if (a.isBlank() || b.isBlank()) return true
        if (a == b) return true
        return a.contains(b) || b.contains(a)
    }
}
