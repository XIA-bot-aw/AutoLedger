package com.personal.autoledger.parse

import java.math.BigDecimal

/**
 * 金额解析与格式化（纯函数，可单元测试）。
 * 约定：全部换算为「分」（Long），不接受负数、0、超过两位小数或超出上限的值。
 */
object Money {
    /** 合法的无符号金额文本：最多 9 位整数 + 最多 2 位小数 */
    private val PLAIN = Regex("""^\d{1,9}(?:\.\d{1,2})?$""")
    private const val MAX_CENTS: Long = 999_999_999_99L

    /**
     * 将 "¥25.00" "25.00元" "-12.5" "1,234.56" 等文本解析为分。
     * 解析失败返回 null（绝不猜测）。
     */
    fun parseToCents(raw: String?): Long? {
        if (raw == null) return null
        var s = raw.trim()
        if (s.isEmpty()) return null
        s = s.replace("¥", "")
            .replace("￥", "")
            .replace("RMB", "")
            .replace("rmb", "")
            .replace("元", "")
            .replace(",", "")
            .replace("，", "")
            .replace(" ", "")
            .replace("\u00A0", "")
            .replace("\u2212", "-")
        if (s.startsWith("-") || s.startsWith("+")) s = s.substring(1)
        if (!PLAIN.matches(s)) return null
        val cents = try {
            BigDecimal(s).movePointRight(2).longValueExact()
        } catch (e: ArithmeticException) {
            return null
        } catch (e: NumberFormatException) {
            return null
        }
        return if (cents in 1..MAX_CENTS) cents else null
    }

    /** 符号：-1 负数（含 "¥-12.00"、"−12.00" 写法），1 正数，0 无符号 */
    fun sign(raw: String): Int {
        val s = raw.trim().replace("¥", "").replace("￥", "").replace(" ", "").replace("\u00A0", "")
        return when {
            s.startsWith("-") || s.startsWith("\u2212") -> -1
            s.startsWith("+") -> 1
            else -> 0
        }
    }

    /** 金额文本是否带负号（用于判断支出方向） */
    fun hasNegativeSign(raw: String): Boolean = sign(raw) < 0

    /** 金额文本中是否带正号 */
    fun hasPositiveSign(raw: String): Boolean = sign(raw) > 0

    /** 分 → "12.50" */
    fun formatYuan(cents: Long): String = BigDecimal.valueOf(cents, 2).toPlainString()

    /** 分 → "-¥12.50" / "+¥12.50"，用于列表展示 */
    fun formatSigned(type: com.personal.autoledger.model.TxType, cents: Long): String {
        val sign = if (type == com.personal.autoledger.model.TxType.EXPENSE) "-" else "+"
        return sign + "¥" + formatYuan(cents)
    }

    /** 分 → "1,234.50"，带千分位的展示格式 */
    fun formatGrouped(cents: Long): String =
        java.text.DecimalFormat("#,##0.00", java.text.DecimalFormatSymbols(java.util.Locale.US))
            .format(BigDecimal.valueOf(cents, 2))

    /** 分 → "-¥1,234.50" / "+¥1,234.50"，列表与图表金额展示 */
    fun formatSignedGrouped(type: com.personal.autoledger.model.TxType, cents: Long): String {
        val sign = if (type == com.personal.autoledger.model.TxType.EXPENSE) "-" else "+"
        return sign + "¥" + formatGrouped(cents)
    }
}
