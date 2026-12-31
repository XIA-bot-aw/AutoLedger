package com.personal.autoledger.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import com.personal.autoledger.App
import com.personal.autoledger.R
import com.personal.autoledger.data.BatchResult
import com.personal.autoledger.model.Transaction

/**
 * 待确认列表：点击条目进入编辑页补全并确认入账。
 * 右上角「批量」或长按任意条目进入多选模式，可批量确认入账、批量改分类、生成分类规则、批量删除。
 */
class PendingActivity : Activity() {

    private val dao get() = App.instance.dao
    private val io get() = App.instance.io
    private val main get() = App.instance.main
    private lateinit var adapter: TransactionAdapter
    private lateinit var listView: ListView
    private lateinit var summary: TextView
    private lateinit var empty: View
    private lateinit var batchToggle: TextView
    private lateinit var selectBar: View
    private lateinit var selectCount: TextView
    private lateinit var selectAll: TextView

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(ThemeController.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeController.applyWindow(this)
        setContentView(R.layout.activity_pending)
        Ui.applyInsets(findViewById(R.id.pending_root))

        findViewById<View>(R.id.pending_back).setOnClickListener { finish() }
        summary = findViewById(R.id.pending_summary)
        empty = findViewById(R.id.empty_pending)
        listView = findViewById(R.id.list_pending)
        batchToggle = findViewById(R.id.pending_batch)
        selectBar = findViewById(R.id.pending_select_bar)
        selectCount = findViewById(R.id.pending_select_count)
        selectAll = findViewById(R.id.pending_select_all)

        adapter = TransactionAdapter(this)
        listView.adapter = adapter
        listView.emptyView = empty
        listView.setOnItemClickListener { _, _, position, _ ->
            val t: Transaction = adapter.getItem(position)
            if (adapter.selectionMode) {
                adapter.toggle(t.id)
                renderSelection()
            } else {
                startActivityForResult(
                    Intent(this, PendingEditActivity::class.java).putExtra(PendingEditActivity.EXTRA_ID, t.id),
                    REQ_EDIT
                )
            }
        }
        // 长按直接进入多选并选中该条，省去「先点批量再勾选」的两步
        listView.setOnItemLongClickListener { _, _, position, _ ->
            adapter.setSelectionMode(true)
            adapter.toggle(adapter.getItem(position).id)
            selectBar.visibility = View.VISIBLE
            batchToggle.text = "完成"
            renderSelection()
            true
        }

        batchToggle.setOnClickListener {
            if (adapter.selectionMode) {
                exitSelectionMode()
            } else if (adapter.count == 0) {
                toast("没有待确认记录")
            } else {
                // 直接进入多选并全选：待确认积压时最常见的是「全部确认 / 全部改分类」
                adapter.setSelectionMode(true)
                adapter.selectAll()
                selectBar.visibility = View.VISIBLE
                batchToggle.text = "完成"
                renderSelection()
            }
        }
        selectAll.setOnClickListener {
            if (adapter.allSelected()) adapter.clearSelection() else adapter.selectAll()
            renderSelection()
        }
        findViewById<View>(R.id.btn_batch_confirm).setOnClickListener { confirmBatchConfirm() }
        findViewById<View>(R.id.btn_batch_category).setOnClickListener { showBatchCategory() }
        findViewById<View>(R.id.btn_batch_rule).setOnClickListener { confirmBatchRule() }
        findViewById<View>(R.id.btn_batch_delete).setOnClickListener { confirmBatchDelete() }
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    private fun load() {
        io.execute {
            val pending = dao.queryPending()
            main.post {
                if (isFinishing) return@post
                adapter.submit(pending)
                summary.text = if (pending.isEmpty()) {
                    "字段不完整或未能自动分类的记录会出现在这里"
                } else {
                    "共 ${pending.size} 笔待确认：点击补全后确认入账；长按或「批量」可多选处理"
                }
                renderSelection()
            }
        }
    }

    // ------------------------------------------------------------------ 多选模式

    private fun exitSelectionMode() {
        adapter.setSelectionMode(false)
        selectBar.visibility = View.GONE
        batchToggle.text = "批量"
        renderSelection()
    }

    private fun renderSelection() {
        val count = adapter.selectedCount()
        selectCount.text = "已选 $count 笔"
        selectAll.text = if (adapter.allSelected()) "全不选" else "全选"
        val enabled = adapter.selectionMode && count > 0
        listOf(R.id.btn_batch_confirm, R.id.btn_batch_category, R.id.btn_batch_rule, R.id.btn_batch_delete)
            .forEach { id ->
                val v = findViewById<View>(id)
                v.isEnabled = enabled
                v.alpha = if (enabled) 1f else 0.4f
            }
    }

    /** 批量操作前置校验：未选任何记录时给出提示而不是静默失败 */
    private fun requireSelection(): List<Transaction>? {
        val picked = adapter.selectedItems()
        if (picked.isEmpty()) {
            toast("请先选择要处理的记录")
            return null
        }
        return picked
    }

    // ------------------------------------------------------------------ 批量确认入账

    private fun confirmBatchConfirm() {
        val picked = requireSelection() ?: return
        AlertDialog.Builder(this)
            .setTitle("批量确认入账")
            .setMessage(
                "将按记录现有内容直接入账 ${picked.size} 笔。\n\n" +
                    "缺少商户、金额为 0 或分类与类型不匹配的记录会自动跳过，请在列表里单独补全。"
            )
            .setPositiveButton("确认入账") { _, _ ->
                val ids = picked.map { it.id }
                io.execute {
                    val result = dao.confirmPendingBatch(ids)
                    main.post {
                        toast(batchToast("已确认入账", result, "跳过的记录缺少商户或金额"))
                        exitSelectionMode()
                        load()
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ------------------------------------------------------------------ 批量改分类

    private fun showBatchCategory() {
        val picked = requireSelection() ?: return
        RuleDialogs.showBatchCategory(this, "批量改分类（${picked.size} 笔）") { category, saveRule ->
            val ids = picked.map { it.id }
            io.execute {
                val result = dao.updateCategoryBatch(ids, category, saveRule)
                main.post {
                    val ruleHint = if (saveRule && result.ok > 0) "，并已保存商户规则" else ""
                    toast(batchToast("已改为「$category」", result, "分类与类型不匹配的记录被跳过") + ruleHint)
                    exitSelectionMode()
                    load()
                }
            }
        }
    }

    // ------------------------------------------------------------------ 一键生成分类规则

    private fun confirmBatchRule() {
        val picked = requireSelection() ?: return
        val merchants = picked.map { it.merchant.trim() }.filter { it.isNotEmpty() }.distinct()
        if (merchants.isEmpty()) {
            toast("选中的记录都没有商户名，无法生成规则")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("生成分类规则")
            .setMessage(
                "按每条记录的商户与分类生成 ${merchants.size} 条用户规则（同名商户只生成一条）。\n\n" +
                    "规则优先级最高：以后同一商户的支付会自动归入对应分类，不再进入待确认。"
            )
            .setPositiveButton("生成规则") { _, _ ->
                val ids = picked.map { it.id }
                io.execute {
                    val result = dao.generateRulesBatch(ids)
                    main.post {
                        toast(
                            if (result.ok > 0) {
                                "已生成 ${result.ok} 条分类规则" +
                                    if (result.skipped > 0) "（${result.skipped} 笔缺少商户，已跳过）" else ""
                            } else {
                                "没有可生成的规则"
                            }
                        )
                        exitSelectionMode()
                        load()
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ------------------------------------------------------------------ 批量删除

    private fun confirmBatchDelete() {
        val picked = requireSelection() ?: return
        AlertDialog.Builder(this)
            .setTitle("批量删除")
            .setMessage("将删除选中的 ${picked.size} 笔记录，删除后不可恢复。")
            .setPositiveButton("删除") { _, _ ->
                val ids = picked.map { it.id }
                io.execute {
                    val deleted = dao.deleteTransactions(ids)
                    main.post {
                        toast("已删除 $deleted 笔记录")
                        exitSelectionMode()
                        load()
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun batchToast(prefix: String, result: BatchResult, skipHint: String): String = when {
        result.ok == 0 -> "没有可处理的记录：$skipHint"
        result.skipped > 0 -> "$prefix ${result.ok} 笔，跳过 ${result.skipped} 笔（$skipHint）"
        else -> "$prefix ${result.ok} 笔"
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    @Deprecated("Activity 原生结果回调")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_EDIT) load()
    }

    companion object {
        private const val REQ_EDIT = 2001
    }
}
