package com.personal.autoledger.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ListView
import android.widget.TextView
import com.personal.autoledger.App
import com.personal.autoledger.R
import com.personal.autoledger.model.Transaction

/** 待确认列表：点击条目进入编辑页补全并确认入账 */
class PendingActivity : Activity() {

    private val dao get() = App.instance.dao
    private val io get() = App.instance.io
    private val main get() = App.instance.main
    private lateinit var adapter: TransactionAdapter
    private lateinit var listView: ListView
    private lateinit var summary: TextView
    private lateinit var empty: View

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
        adapter = TransactionAdapter(this)
        listView.adapter = adapter
        listView.emptyView = empty
        listView.setOnItemClickListener { _, _, position, _ ->
            val t: Transaction = adapter.getItem(position)
            startActivityForResult(
                Intent(this, PendingEditActivity::class.java).putExtra(PendingEditActivity.EXTRA_ID, t.id),
                REQ_EDIT
            )
        }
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
                    "共 ${pending.size} 笔待确认：补全金额、商户并选择分类后点击「确认入账」"
                }
            }
        }
    }

    @Deprecated("Activity 原生结果回调")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_EDIT) load()
    }

    companion object {
        private const val REQ_EDIT = 2001
    }
}
