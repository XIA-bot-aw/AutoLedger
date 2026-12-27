package com.personal.autoledger.core

import android.content.Context
import android.content.SharedPreferences
import com.personal.autoledger.App
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 运行日志：把采集、解析、入库、导入等关键事件按时间顺序保存在本机（最多保留最近 400 条）。
 * 仅本地存储，不联网、不上传；在设置页「运行日志」中查看、复制、导出或清空。
 */
object RunLog {
    private const val PREFS_NAME = "autoledger_runlog"
    private const val KEY_ENTRIES = "entries"
    const val MAX_ENTRIES = 400

    private var cache: ArrayDeque<String>? = null

    private fun sp(): SharedPreferences =
        App.instance.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun ensureLoaded(): ArrayDeque<String> {
        cache?.let { return it }
        val loaded = ArrayDeque<String>()
        val saved = try {
            sp().getString(KEY_ENTRIES, "").orEmpty()
        } catch (t: Throwable) {
            ""
        }
        if (saved.isNotEmpty()) {
            for (line in saved.split('\n')) {
                if (line.isNotBlank()) loaded.addLast(line)
            }
            while (loaded.size > MAX_ENTRIES) loaded.removeFirst()
        }
        cache = loaded
        return loaded
    }

    /** 追加一条日志：自动加时间前缀，单行化并限制长度，写满后自动丢弃最旧的记录 */
    fun log(tag: String, message: String, at: Long = System.currentTimeMillis()) {
        try {
            val stamp = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date(at))
            val line = "$stamp [${sanitize(tag, 12)}] ${sanitize(message, 300)}"
            synchronized(this) {
                val list = ensureLoaded()
                list.addLast(line)
                while (list.size > MAX_ENTRIES) list.removeFirst()
                sp().edit().putString(KEY_ENTRIES, list.joinToString("\n")).apply()
            }
        } catch (t: Throwable) {
            // 日志写入失败不能影响主流程
        }
    }

    fun info(tag: String, message: String) = log(tag, message)

    fun warn(tag: String, message: String) = log(tag, "警告：$message")

    fun error(tag: String, message: String) = log(tag, "异常：$message")

    /** 按时间先后返回全部日志（旧 → 新） */
    fun snapshot(): List<String> = synchronized(this) { ensureLoaded().toList() }

    fun text(): String = snapshot().joinToString("\n")

    fun count(): Int = synchronized(this) { ensureLoaded().size }

    fun clear() {
        synchronized(this) {
            cache = ArrayDeque()
            try {
                sp().edit().remove(KEY_ENTRIES).apply()
            } catch (t: Throwable) {
                // 清空失败不影响后续记录
            }
        }
    }

    private fun sanitize(text: String, max: Int): String {
        val oneLine = text.replace('\n', ' ').replace('\r', ' ').trim()
        return if (oneLine.length <= max) oneLine else oneLine.take(max) + "…"
    }
}
