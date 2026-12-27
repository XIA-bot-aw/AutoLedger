package com.personal.autoledger.ui

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.personal.autoledger.App
import com.personal.autoledger.R
import com.personal.autoledger.core.DateUtils
import com.personal.autoledger.model.Categories
import com.personal.autoledger.model.Origin
import com.personal.autoledger.model.Transaction
import com.personal.autoledger.parse.Money
import java.util.Calendar

/**
 * 待确认记录编辑页：可修改金额、商户、时间、分类、支付方式、备注，点击「确认入账」后写入数据库。
 * 确认入账要求：金额 > 0、商户非空、分类属于该交易类型允许的分类集合。
 */
class PendingEditActivity : Activity() {

    private val dao get() = App.instance.dao
    private val io get() = App.instance.io
    private val main get() = App.instance.main

    private var txnId: Long = 0L
    private var txn: Transaction? = null
    private var selectedTime: Long = System.currentTimeMillis()

    private lateinit var amountInput: EditText
    private lateinit var merchantInput: EditText
    private lateinit var methodInput: EditText
    private lateinit var remarkInput: EditText
    private lateinit var timeView: TextView
    private lateinit var categorySpinner: Spinner
    private lateinit var saveRuleBox: CheckBox
    private var categories: List<String> = emptyList()

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(ThemeController.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeController.applyWindow(this)
        setContentView(R.layout.activity_pending_edit)
        Ui.applyInsets(findViewById(R.id.edit_root))
        txnId = intent.getLongExtra(EXTRA_ID, 0L)

        amountInput = findViewById(R.id.edit_amount)
        merchantInput = findViewById(R.id.edit_merchant)
        methodInput = findViewById(R.id.edit_method)
        remarkInput = findViewById(R.id.edit_remark)
        timeView = findViewById(R.id.edit_time)
        categorySpinner = findViewById(R.id.edit_category)
        saveRuleBox = findViewById(R.id.edit_save_rule)

        findViewById<View>(R.id.edit_back).setOnClickListener { finish() }
        timeView.setOnClickListener { pickDateTime() }
        findViewById<View>(R.id.btn_confirm).setOnClickListener { onConfirmClicked() }
        findViewById<View>(R.id.btn_delete).setOnClickListener { confirmDelete() }

        loadTransaction()
    }

    private fun loadTransaction() {
        io.execute {
            val t = dao.getById(txnId)
            main.post {
                if (isFinishing) return@post
                if (t == null) {
                    toast("记录不存在或已被删除")
                    finish()
                    return@post
                }
                bind(t)
            }
        }
    }

    private fun bind(t: Transaction) {
        txn = t
        selectedTime = t.txnTime
        val originLabel = when (t.origin) {
            Origin.NOTIFY -> "通知采集"
            Origin.PAGE -> "页面采集（旧版）"
            Origin.SYNC -> "账单导入"
            Origin.MANUAL -> "手工录入"
        }
        findViewById<TextView>(R.id.edit_meta).text = "${t.source.label} · ${t.type.label} · $originLabel"
        findViewById<TextView>(R.id.edit_raw).text =
            if (t.rawText.isBlank()) "（无原始文本）" else t.rawText
        amountInput.setText(Money.formatYuan(t.amountCents))
        merchantInput.setText(t.merchant)
        methodInput.setText(t.paymentMethod)
        remarkInput.setText(t.remark)
        timeView.text = DateUtils.formatDateTime(selectedTime) + if (t.timeInferred) "（采集时刻，请核对）" else ""
        timeView.setTextColor(getColor(if (t.timeInferred) R.color.warning else R.color.text_primary))

        categories = Categories.forType(t.type)
        categorySpinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_item, categories
        ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        categorySpinner.setSelection(categories.indexOf(t.category).coerceAtLeast(0))
    }

    private fun pickDateTime() {
        val cal = Calendar.getInstance().apply { timeInMillis = selectedTime }
        DatePickerDialog(this, { _, year, month, day ->
            TimePickerDialog(this, { _, hour, minute ->
                val picked = Calendar.getInstance().apply {
                    timeInMillis = selectedTime
                    set(Calendar.YEAR, year)
                    set(Calendar.MONTH, month)
                    set(Calendar.DAY_OF_MONTH, day)
                    set(Calendar.HOUR_OF_DAY, hour)
                    set(Calendar.MINUTE, minute)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                selectedTime = picked.timeInMillis
                timeView.text = DateUtils.formatDateTime(selectedTime)
                timeView.setTextColor(getColor(R.color.text_primary))
            }, cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), true).show()
        }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show()
    }

    private fun onConfirmClicked() {
        val t = txn ?: return
        val amount = Money.parseToCents(amountInput.text.toString())
        if (amount == null) {
            toast("请输入正确的金额：大于 0，最多两位小数")
            return
        }
        val merchant = merchantInput.text.toString().trim()
        if (merchant.isEmpty()) {
            toast("请填写商户名称")
            return
        }
        val category = categories[categorySpinner.selectedItemPosition.coerceIn(0, categories.size - 1)]
        val method = methodInput.text.toString().trim()
        val remark = remarkInput.text.toString().trim()
        val saveRule = saveRuleBox.isChecked
        val time = selectedTime
        io.execute {
            val ok = dao.confirmPending(t.id, merchant, amount, time, category, method, remark, saveRule)
            main.post {
                if (ok) {
                    toast("已确认入账")
                    setResult(RESULT_OK)
                    finish()
                } else {
                    toast("确认失败：请检查金额、商户和分类")
                }
            }
        }
    }

    private fun confirmDelete() {
        AlertDialog.Builder(this)
            .setTitle("删除记录")
            .setMessage("确认删除这条待确认记录？删除后不可恢复。")
            .setPositiveButton("删除") { _, _ ->
                io.execute {
                    dao.deleteTransaction(txnId)
                    main.post {
                        toast("已删除")
                        setResult(RESULT_OK)
                        finish()
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    companion object {
        const val EXTRA_ID = "txn_id"
    }
}
