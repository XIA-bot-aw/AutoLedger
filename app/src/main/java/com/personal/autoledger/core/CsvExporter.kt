package com.personal.autoledger.core

import com.personal.autoledger.model.Transaction
import com.personal.autoledger.parse.Money
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * CSV 导出（纯函数）：
 *  - 文件开头写入 UTF-8 BOM，保证 Windows 版 Excel 双击打开时中文不乱码
 *  - 行分隔使用 CRLF，字段按 RFC 4180 转义：含逗号、引号、换行或首尾空格时用双引号包裹，内部引号写成两个引号
 */
object CsvExporter {
    const val BOM = "\uFEFF"
    const val HEADER = "交易时间,类型,金额(元),商户,分类,支付方式,来源,状态,备注"

    fun escape(field: String): String {
        val needQuote = field.any { it == ',' || it == '"' || it == '\n' || it == '\r' } ||
            field.startsWith(" ") || field.endsWith(" ")
        if (!needQuote) return field
        return "\"" + field.replace("\"", "\"\"") + "\""
    }

    fun formatTime(epochMs: Long, zone: TimeZone = TimeZone.getDefault()): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        fmt.timeZone = zone
        return fmt.format(Date(epochMs))
    }

    fun cells(t: Transaction, zone: TimeZone = TimeZone.getDefault()): List<String> = listOf(
        formatTime(t.txnTime, zone),
        t.type.label,
        Money.formatYuan(t.amountCents),
        t.merchant,
        t.category,
        t.paymentMethod,
        t.source.label,
        t.status.label,
        t.remark
    )

    fun toCsv(rows: List<Transaction>, zone: TimeZone = TimeZone.getDefault()): String {
        val sb = StringBuilder(BOM)
        sb.append(HEADER).append("\r\n")
        for (t in rows) {
            sb.append(cells(t, zone).joinToString(",") { escape(it) }).append("\r\n")
        }
        return sb.toString()
    }
}
