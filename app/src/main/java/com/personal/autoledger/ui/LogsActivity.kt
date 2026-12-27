package com.personal.autoledger.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.personal.autoledger.R
import com.personal.autoledger.core.RunLog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 运行日志：查看本机记录的采集、解析、入库、导入等事件，支持复制、导出为文本文件与清空。
 * 日志仅保存在本机应用私有空间，不联网、不上传。
 */
class LogsActivity : Activity() {

    private var pendingExport: String? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(ThemeController.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeController.applyWindow(this)
        setContentView(R.layout.activity_logs)
        Ui.applyInsets(findViewById(R.id.logs_root))

        findViewById<View>(R.id.logs_back).setOnClickListener { finish() }
        findViewById<View>(R.id.logs_copy).setOnClickListener { copyAll() }
        findViewById<View>(R.id.logs_export).setOnClickListener { startExport() }
        findViewById<View>(R.id.logs_clear).setOnClickListener { confirmClear() }
        render(scrollToBottom = true)
    }

    override fun onResume() {
        super.onResume()
        render(scrollToBottom = false)
    }

    private fun render(scrollToBottom: Boolean) {
        val entries = RunLog.snapshot()
        findViewById<TextView>(R.id.logs_count).text = "共 ${entries.size} 条"
        val empty = findViewById<View>(R.id.logs_empty)
        val scroll = findViewById<ScrollView>(R.id.logs_scroll)
        val text = findViewById<TextView>(R.id.logs_text)
        if (entries.isEmpty()) {
            empty.visibility = View.VISIBLE
            scroll.visibility = View.GONE
            text.text = ""
        } else {
            empty.visibility = View.GONE
            scroll.visibility = View.VISIBLE
            text.text = entries.joinToString("\n")
            if (scrollToBottom) {
                scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
            }
        }
    }

    private fun copyAll() {
        val content = RunLog.text()
        if (content.isEmpty()) {
            toast("暂无运行日志可复制")
            return
        }
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("运行日志", content))
            toast("已复制 ${RunLog.count()} 条运行日志")
        } catch (t: Throwable) {
            toast("复制失败：系统剪贴板不可用")
        }
    }

    private fun startExport() {
        val content = RunLog.text()
        if (content.isEmpty()) {
            toast("暂无运行日志可导出")
            return
        }
        pendingExport = content
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/plain"
            putExtra(Intent.EXTRA_TITLE, "记账运行日志_$stamp.txt")
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQ_EXPORT_LOG)
        } catch (e: Exception) {
            pendingExport = null
            toast("未找到可用的文件保存界面")
        }
    }

    @Deprecated("Activity 原生结果回调，避免引入 AndroidX ActivityResult 依赖")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_EXPORT_LOG) return
        val content = pendingExport
        pendingExport = null
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null || content == null) return
        val count = RunLog.count()
        val ok = try {
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
                out.flush()
            } != null
        } catch (e: Exception) {
            false
        }
        toast(if (ok) "已导出 $count 条运行日志" else "导出失败：无法写入所选位置")
    }

    private fun confirmClear() {
        if (RunLog.count() == 0) {
            toast("暂无运行日志可清空")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("清空运行日志？")
            .setMessage("将删除本机保存的全部运行日志，不影响交易记录与设置。")
            .setPositiveButton("确认清空") { _, _ ->
                RunLog.clear()
                render(scrollToBottom = false)
                toast("已清空运行日志")
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    companion object {
        private const val REQ_EXPORT_LOG = 301
    }
}
