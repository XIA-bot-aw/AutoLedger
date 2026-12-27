package com.personal.autoledger.ui

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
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
import com.personal.autoledger.model.TxSource
import com.personal.autoledger.model.TxStatus
import com.personal.autoledger.model.TxType
import com.personal.autoledger.parse.Money
import java.util.Calendar

/**
 * 手动记一笔：不依赖任何采集权限即可使用。
 * 金额 > 0、分类属于当前类型；保存前对「同类型 + 同金额 + 3 分钟内」的已有记录给出疑似重复提示。
 */
class AddTransactionActivity : Activity() {

    private val dao get() = App.instance.dao
    private val io get() = App.instance.io
    private val main get() = App.instance.main

    private var type: TxType = TxType.EXPENSE
    private var selectedTime: Long = System.currentTimeMillis()
    private var categories: List<String> = Categories.EXPENSE

    private lateinit var amountInput: EditText
    private lateinit var merchantInput: EditText
    private lateinit var methodInput: EditText
    private lateinit var remarkInput: EditText
    private lateinit var timeView: TextView
    private lateinit var categorySpinner: Spinner

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(ThemeController.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeController.applyWindow(this)
        setContentView(R.layout.activity_add_transaction)
        Ui.applyInsets(findViewById(R.id.add_root))

        amountInput = findViewById(R.id.add_amount)
        merchantInput = findViewById(R.id.add_merchant)
        methodInput = findViewById(R.id.add_method)
        remarkInput = findViewById(R.id.add_remark)
        timeView = findViewById(R.id.add_time)
        categorySpinner = findViewById(R.id.add_category)

        findViewById<View>(R.id.add_back).setOnClickListener { finish() }
        findViewById<View>(R.id.add_type_expense).setOnClickListener { selectType(TxType.EXPENSE) }
        findViewById<View>(R.id.add_type_income).setOnClickListener { selectType(TxType.INCOME) }
        timeView.setOnClickListener { pickDateTime() }
        findViewById<View>(R.id.add_save).setOnClickListener { onSaveClicked() }

        selectType(TxType.EXPENSE)
        timeView.text = DateUtils.formatDateTime(selectedTime)
    }

    private fun selectType(newType: TxType) {
        type = newType
        styleTypeChip(R.id.add_type_expense, newType == TxType.EXPENSE)
        styleTypeChip(R.id.add_type_income, newType == TxType.INCOME)
        categories = Categories.forType(newType)
        categorySpinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_item, categories
        ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        categorySpinner.setSelection(0)
    }

    private fun styleTypeChip(id: Int, selected: Boolean) {
        val view = findViewById<TextView>(id)
        view.setBackgroundResource(if (selected) R.drawable.bg_chip_selected else R.drawable.bg_chip)
        view.setTextColor(getColor(if (selected) R.color.on_primary else R.color.text_secondary))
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
            }, cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), true).show()
        }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show()
    }

    private fun onSaveClicked() {
        val amount = Money.parseToCents(amountInput.text.toString())
        if (amount == null) {
            toast("请输入正确的金额：大于 0，最多两位小数")
            return
        }
        val merchant = merchantInput.text.toString().trim()
        val category = categories[categorySpinner.selectedItemPosition.coerceIn(0, categories.size - 1)]
        val method = methodInput.text.toString().trim()
        val remark = remarkInput.text.toString().trim()
        val time = selectedTime
        io.execute {
            val duplicates = dao.findPotentialDuplicates(type, amount, time)
            main.post {
                if (isFinishing) return@post
                if (duplicates.isEmpty()) {
                    doSave(amount, merchant, category, method, remark, time)
                } else {
                    val d = duplicates.first()
                    AlertDialog.Builder(this)
                        .setTitle("疑似重复记录")
                        .setMessage(
                            "已有一笔相同类型、相同金额的记录：\n" +
                                "${d.merchant.ifBlank { "未填写商户" }} · ${Money.formatSigned(d.type, d.amountCents)} · ${DateUtils.formatDateTime(d.txnTime)}\n\n" +
                                "确认是两笔不同的交易才继续保存。"
                        )
                        .setPositiveButton("仍然保存") { _, _ -> doSave(amount, merchant, category, method, remark, time) }
                        .setNegativeButton("取消", null)
                        .show()
                }
            }
        }
    }

    private fun doSave(amount: Long, merchant: String, category: String, method: String, remark: String, time: Long) {
        io.execute {
            val txn = Transaction(
                amountCents = amount,
                type = type,
                merchant = merchant,
                txnTime = time,
                paymentMethod = method,
                source = TxSource.WECHAT,
                category = category,
                remark = remark,
                status = TxStatus.CONFIRMED,
                origin = Origin.MANUAL,
                timeInferred = false
            )
            val id = dao.addManualTransaction(txn)
            main.post {
                if (isFinishing) return@post
                if (id > 0) {
                    toast("已记入账本")
                    setResult(RESULT_OK)
                    finish()
                } else {
                    toast("保存失败：请检查金额和分类")
                }
            }
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
