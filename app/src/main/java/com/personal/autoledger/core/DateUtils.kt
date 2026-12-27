package com.personal.autoledger.core

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** 时间与月份边界工具 */
object DateUtils {

    /** 返回 [本月 1 日 00:00:00.000, 下月 1 日 00:00:00.000) 的毫秒区间 */
    fun monthRange(year: Int, month0: Int, zone: TimeZone = TimeZone.getDefault()): LongArray {
        val cal = Calendar.getInstance(zone)
        cal.clear()
        cal.set(year, month0, 1, 0, 0, 0)
        val start = cal.timeInMillis
        cal.add(Calendar.MONTH, 1)
        return longArrayOf(start, cal.timeInMillis)
    }

    /** 当前年份与 0 基月份 */
    fun currentYearMonth(zone: TimeZone = TimeZone.getDefault()): IntArray {
        val cal = Calendar.getInstance(zone)
        return intArrayOf(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH))
    }

    fun formatDateTime(epochMs: Long, zone: TimeZone = TimeZone.getDefault()): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).apply { timeZone = zone }.format(Date(epochMs))

    fun formatShortDateTime(epochMs: Long, zone: TimeZone = TimeZone.getDefault()): String =
        SimpleDateFormat("MM-dd HH:mm", Locale.US).apply { timeZone = zone }.format(Date(epochMs))

    fun formatMonthTitle(year: Int, month0: Int): String = "${year}年${month0 + 1}月"

    /** 生成导出文件名：记账数据_20261227_183000.csv */
    fun exportFileName(now: Long = System.currentTimeMillis()): String =
        "记账数据_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(now)) + ".csv"

    /** 生成恢复用文件名 */
    fun restoreFileName(now: Long = System.currentTimeMillis()): String =
        "记账数据_" + SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(now)) + ".csv"

    /** 当天时刻：14:05 */
    fun formatClock(epochMs: Long, zone: TimeZone = TimeZone.getDefault()): String =
        SimpleDateFormat("HH:mm", Locale.US).apply { timeZone = zone }.format(Date(epochMs))

    /** 账单页日期分组标题：12月27日 周日 */
    fun formatDayTitle(epochMs: Long, zone: TimeZone = TimeZone.getDefault()): String {
        val cal = Calendar.getInstance(zone)
        cal.timeInMillis = epochMs
        val week = arrayOf("周日", "周一", "周二", "周三", "周四", "周五", "周六")[cal.get(Calendar.DAY_OF_WEEK) - 1]
        return "${cal.get(Calendar.MONTH) + 1}月${cal.get(Calendar.DAY_OF_MONTH)}日 $week"
    }

    /** 图表横轴月份简写：12月，跨年时显示 25年12月 */
    fun formatMonthShort(year: Int, month0: Int, withYear: Boolean = false): String =
        if (withYear) "${(year % 100).toString().padStart(2, '0')}年${month0 + 1}月" else "${month0 + 1}月"

    /** 解析 CSV 中的时间：yyyy-MM-dd HH:mm:ss（也兼容 yyyy-MM-dd HH:mm） */
    fun parseDateTime(text: String?, zone: TimeZone = TimeZone.getDefault()): Long? {
        val s = text?.trim().orEmpty()
        if (s.isEmpty()) return null
        for (pattern in arrayOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy/MM/dd HH:mm:ss", "yyyy/MM/dd HH:mm")) {
            try {
                val fmt = SimpleDateFormat(pattern, Locale.US)
                fmt.isLenient = false
                fmt.timeZone = zone
                val parsed = fmt.parse(s) ?: continue
                // 拒绝 SimpleDateFormat 对尾部多余字符的静默忽略
                if (fmt.format(parsed) == s) return parsed.time
            } catch (ignored: Exception) {
            }
        }
        return null
    }
}
