package com.personal.autoledger.core

import com.personal.autoledger.model.Categories
import com.personal.autoledger.model.Origin
import com.personal.autoledger.model.Transaction
import com.personal.autoledger.model.TxSource
import com.personal.autoledger.model.TxStatus
import com.personal.autoledger.model.TxType
import com.personal.autoledger.parse.Money
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.util.TimeZone

/**
 * 账单 CSV 解析器：支持三种文件并自动识别
 * 1. 本应用导出的备份 CSV（表头：交易时间,类型,金额(元),商户,分类,支付方式,来源,状态,备注）；
 * 2. 微信支付导出的账单 CSV（表头含：交易时间,交易类型,交易对方,商品,收/支,金额(元),支付方式,当前状态,...）；
 * 3. 支付宝导出的账单 CSV（表头含：交易时间/交易创建时间,交易对方,收/支,金额,交易状态/当前状态,...，可带文件头尾说明行）。
 * 解析失败或字段不合法的行会跳过并计入 skipped，绝不把无法确认的内容写入账目。
 */
data class ImportResult(
    val rows: List<Transaction>,
    val skipped: Int,
    val format: String = CsvImporter.FORMAT_BACKUP,
    val detectedSource: TxSource? = null
)

/** 增量导入计划：fresh 为可新增记录，duplicateCount 为与现有账目重复（将被跳过）的行数 */
data class ImportPlan(
    val fresh: List<Transaction>,
    val duplicateCount: Int
)

object CsvImporter {

    const val FORMAT_BACKUP = "应用备份 CSV"
    const val FORMAT_WECHAT = "微信账单 CSV"
    const val FORMAT_ALIPAY = "支付宝账单 CSV"

    private val EXPECTED_HEADER = listOf("交易时间", "类型", "金额(元)", "商户", "分类", "支付方式", "来源", "状态", "备注")

    /**
     * 将文件字节解码为文本：支持 UTF-8 / UTF-16 BOM，无 BOM 时先按严格 UTF-8 解码，
     * 失败再按 GB18030 解码（微信、支付宝导出的中文账单常见 GBK 编码）。
     */
    fun decode(bytes: ByteArray): String {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        try {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            return decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (ignored: Exception) {
            // 不是合法 UTF-8，继续尝试 GB18030
        }
        return try {
            String(bytes, Charset.forName("GB18030"))
        } catch (t: Throwable) {
            String(bytes, Charsets.UTF_8)
        }
    }

    /** 解码字节并自动识别账单格式 */
    fun parseBytes(
        bytes: ByteArray,
        zone: TimeZone = TimeZone.getDefault(),
        now: Long = System.currentTimeMillis()
    ): ImportResult = parseAuto(decode(bytes), zone, now)

    /**
     * 自动识别 CSV 类型并解析：
     * 表头含「类型 + 来源」按应用备份解析；含微信 / 支付宝账单表头按对应平台解析；其余返回空结果。
     * 官方账单的文件说明行、分隔线、汇总行不会计入 skipped。
     */
    fun parseAuto(
        text: String,
        zone: TimeZone = TimeZone.getDefault(),
        now: Long = System.currentTimeMillis()
    ): ImportResult {
        val records = parseRecords(text)
        if (records.isEmpty()) return ImportResult(emptyList(), 0)
        val limit = minOf(records.size, 40)
        for (idx in 0 until limit) {
            val header = records[idx].map { it.trim().trimStart('\uFEFF') }
            val hasTime = header.any { it == "交易时间" || it == "交易创建时间" || it == "付款时间" }
            val hasAmount = header.any { it == "金额(元)" || it == "金额（元）" || it == "金额" }
            if (!hasTime || !hasAmount) continue
            val hasFlow = header.contains("收/支") || header.contains("收支")
            val isBackup = header.contains("类型") && header.contains("来源")
            if (isBackup) return parse(text, zone, now)
            if (!hasFlow) continue
            val isWechat = header.contains("交易对方") &&
                (header.contains("当前状态") || header.contains("交易单号") || header.contains("交易类型") || header.contains("商品"))
            val isAlipay = !isWechat &&
                (header.contains("交易号") || header.contains("商家订单号") || header.contains("交易订单号") ||
                    header.contains("收/付款方式") || header.contains("交易分类") || header.contains("交易状态"))
            if (isWechat) {
                return parsePlatform(header, records, idx + 1, TxSource.WECHAT, FORMAT_WECHAT, zone, now)
            }
            if (isAlipay) {
                return parsePlatform(header, records, idx + 1, TxSource.ALIPAY, FORMAT_ALIPAY, zone, now)
            }
        }
        return ImportResult(emptyList(), 0, "", null)
    }

    /** 解析完整 CSV 文本（应用备份格式）。支持 UTF-8 BOM、CRLF/LF、字段内逗号/引号/换行（RFC 4180） */
    fun parse(
        text: String,
        zone: TimeZone = TimeZone.getDefault(),
        now: Long = System.currentTimeMillis()
    ): ImportResult {
        val records = parseRecords(text)
        if (records.isEmpty()) return ImportResult(emptyList(), 0)
        val header = records[0].map { it.trim() }
        val index = HashMap<String, Int>()
        header.forEachIndexed { i, name -> index[name] = i }
        val iTime = index["交易时间"] ?: return ImportResult(emptyList(), records.size - 1, FORMAT_BACKUP, null)
        val iType = index["类型"] ?: return ImportResult(emptyList(), records.size - 1, FORMAT_BACKUP, null)
        val iAmount = index["金额(元)"] ?: index["金额"] ?: return ImportResult(emptyList(), records.size - 1, FORMAT_BACKUP, null)
        val iMerchant = index["商户"]
        val iCategory = index["分类"]
        val iMethod = index["支付方式"]
        val iSource = index["来源"]
        val iStatus = index["状态"]
        val iRemark = index["备注"]

        val rows = ArrayList<Transaction>()
        var skipped = 0
        for (r in 1 until records.size) {
            val record = records[r]
            if (record.size == 1 && record[0].isBlank()) continue // 末尾空行不计数
            fun field(i: Int?): String = if (i != null && i < record.size) record[i].trim() else ""
            val time = DateUtils.parseDateTime(field(iTime), zone)
            if (time == null) {
                skipped++
                continue
            }
            val type = when (field(iType)) {
                "支出" -> TxType.EXPENSE
                "收入" -> TxType.INCOME
                else -> null
            }
            if (type == null) {
                skipped++
                continue
            }
            val cents = Money.parseToCents(field(iAmount))
            if (cents == null) {
                skipped++
                continue
            }
            val merchant = field(iMerchant)
            val rawCategory = field(iCategory)
            val category = if (Categories.isValidFor(type, rawCategory)) rawCategory
            else if (type == TxType.INCOME) Categories.OTHER_INCOME else Categories.DEFAULT
            val sourceText = field(iSource)
            val source = when {
                sourceText.contains("支付宝") -> TxSource.ALIPAY
                sourceText.contains("银行") -> TxSource.BANK
                else -> TxSource.WECHAT
            }
            val status = if (field(iStatus) == TxStatus.PENDING.label) TxStatus.PENDING else TxStatus.CONFIRMED
            rows.add(
                Transaction(
                    amountCents = cents,
                    type = type,
                    merchant = merchant,
                    txnTime = time,
                    paymentMethod = field(iMethod),
                    source = source,
                    category = category,
                    remark = field(iRemark),
                    status = status,
                    rawText = "",
                    origin = Origin.MANUAL,
                    timeInferred = false,
                    createdAt = now,
                    updatedAt = now
                )
            )
        }
        return ImportResult(rows, skipped)
    }

    /**
     * 解析微信 / 支付宝导出的账单记录（从表头下一行开始）：
     * 以「收/支」判定方向；「不计收支」、交易关闭 / 失败 / 取消的行直接忽略（不算异常）；
     * 交易时间无法解析且不含收支字段的行视为文件头尾说明行，不计入 skipped。
     */
    private fun parsePlatform(
        header: List<String>,
        records: List<List<String>>,
        start: Int,
        source: TxSource,
        format: String,
        zone: TimeZone,
        now: Long
    ): ImportResult {
        val index = HashMap<String, Int>()
        header.forEachIndexed { i, name -> if (name.isNotEmpty()) index[name] = i }
        fun idxOf(vararg names: String): Int? {
            for (n in names) index[n]?.let { return it }
            return null
        }
        val iTime = idxOf("交易时间", "交易创建时间", "付款时间")
        val iType = idxOf("收/支", "收支")
        val iAmount = idxOf("金额(元)", "金额（元）", "金额")
        if (iTime == null || iType == null || iAmount == null) {
            return ImportResult(emptyList(), 0, format, source)
        }
        val iMerchant = idxOf("交易对方", "商品", "商品说明", "商品名称")
        val iMethod = idxOf("支付方式", "收/付款方式", "收付款方式")
        val iStatus = idxOf("当前状态", "交易状态")
        val iRemark = idxOf("备注")

        val rows = ArrayList<Transaction>()
        var skipped = 0
        for (r in start until records.size) {
            val record = records[r]
            if (record.size == 1 && record[0].isBlank()) continue
            fun field(i: Int?): String = if (i != null && i < record.size) record[i].trim() else ""
            val time = DateUtils.parseDateTime(field(iTime), zone)
            val rawType = field(iType).replace(" ", "")
            val type = when (rawType) {
                "支出" -> TxType.EXPENSE
                "收入" -> TxType.INCOME
                else -> null
            }
            val cents = parseBillAmount(field(iAmount))
            if (time == null) {
                // 文件说明行、分隔线、汇总行不计异常；只有明显是数据行却时间损坏才计 skipped
                if (type != null && cents != null) skipped++
                continue
            }
            if (type == null) {
                // 不计收支 / 中性交易不计入账目，也不算错误
                if (rawType == "/" || rawType == "不计收支" || rawType == "其他" || rawType.isEmpty()) continue
                skipped++
                continue
            }
            val status = field(iStatus)
            if (status.contains("关闭") || status.contains("失败") || status.contains("取消")) continue
            if (cents == null || cents <= 0L) {
                skipped++
                continue
            }
            val merchant = field(iMerchant).ifBlank { field(idxOf("商品", "商品说明", "商品名称")) }
            rows.add(
                Transaction(
                    amountCents = cents,
                    type = type,
                    merchant = merchant,
                    txnTime = time,
                    paymentMethod = field(iMethod),
                    source = source,
                    category = if (type == TxType.INCOME) Categories.OTHER_INCOME else Categories.DEFAULT,
                    remark = field(iRemark),
                    status = TxStatus.CONFIRMED,
                    rawText = "",
                    origin = Origin.SYNC,
                    timeInferred = false,
                    createdAt = now,
                    updatedAt = now
                )
            )
        }
        return ImportResult(rows, skipped, format, source)
    }

    /** 账单金额：去掉货币符号、千分位逗号与空格后按分解析（必须为纯数字，正数） */
    private fun parseBillAmount(text: String): Long? {
        val cleaned = text.replace("¥", "").replace("￥", "").replace(",", "").replace(" ", "").trim()
        if (cleaned.isEmpty()) return null
        if (cleaned.startsWith("-")) return null
        return Money.parseToCents(cleaned.removePrefix("+"))
    }

    /**
     * 增量导入规划：把解析出的记录与现有账目比对。
     * 重复判定：类型、金额、交易时间（精确到秒）与商户（去除首尾空格、忽略大小写）全部相同。
     */
    fun planImport(rows: List<Transaction>, existing: List<Transaction>): ImportPlan {
        fun key(type: TxType, amount: Long, time: Long, merchant: String): String =
            type.code + "|" + amount + "|" + time + "|" + merchant.trim().lowercase(Locale.ROOT)
        val seen = HashSet<String>()
        for (t in existing) seen.add(key(t.type, t.amountCents, t.txnTime, t.merchant))
        val fresh = ArrayList<Transaction>()
        var duplicates = 0
        for (r in rows) {
            val k = key(r.type, r.amountCents, r.txnTime, r.merchant)
            if (!seen.add(k)) {
                duplicates++
            } else {
                fresh.add(r)
            }
        }
        return ImportPlan(fresh, duplicates)
    }

    /** RFC 4180 记录拆分：处理引号包裹、双引号转义与字段内换行 */
    fun parseRecords(text: String): List<List<String>> {
        val s = text.removePrefix("\uFEFF")
        val records = ArrayList<List<String>>()
        var record = ArrayList<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        fun endRecord() {
            record.add(field.toString())
            field.setLength(0)
            records.add(record)
            record = ArrayList()
        }
        while (i < s.length) {
            val c = s[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < s.length && s[i + 1] == '"') {
                        field.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    field.append(c)
                }
            } else {
                when (c) {
                    '"' -> inQuotes = true
                    ',' -> {
                        record.add(field.toString())
                        field.setLength(0)
                    }
                    '\r' -> {
                        if (i + 1 < s.length && s[i + 1] == '\n') i++
                        endRecord()
                    }
                    '\n' -> endRecord()
                    else -> field.append(c)
                }
            }
            i++
        }
        if (field.isNotEmpty() || record.isNotEmpty()) {
            record.add(field.toString())
            records.add(record)
        }
        return records
    }

    fun expectedHeader(): List<String> = EXPECTED_HEADER
}
