package com.personal.autoledger.ui

import android.app.Activity
import android.app.AlertDialog
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.Spinner
import android.widget.Toast
import com.personal.autoledger.R
import com.personal.autoledger.model.Categories

/** 添加/编辑规则弹窗：关键词 + 分类 */
object RuleDialogs {

    /**
     * @param fixedCategory 非空时分类固定为该值（在关键词库某分类下添加）
     * @param initialKeyword 预填关键词（从复盘页的未命中商户直接加规则时使用）
     * @param onSave 校验通过后的回调（关键词, 分类）
     */
    fun showAddRule(
        activity: Activity,
        title: String,
        fixedCategory: String?,
        initialKeyword: String = "",
        onSave: (String, String) -> Unit
    ) {
        val view = activity.layoutInflater.inflate(R.layout.dialog_rule_edit, null)
        val keywordInput = view.findViewById<EditText>(R.id.dlg_rule_keyword)
        val categorySpinner = view.findViewById<Spinner>(R.id.dlg_rule_category)
        val categories = if (fixedCategory != null) listOf(fixedCategory) else Categories.ALL
        categorySpinner.adapter = ArrayAdapter(
            activity, android.R.layout.simple_spinner_item, categories
        ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        if (fixedCategory != null) categorySpinner.isEnabled = false
        if (initialKeyword.isNotEmpty()) {
            keywordInput.setText(initialKeyword)
            keywordInput.setSelection(keywordInput.text.length)
        }

        val dialog = AlertDialog.Builder(activity)
            .setTitle(title)
            .setView(view)
            .setPositiveButton("保存", null)
            .setNegativeButton("取消", null)
            .create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val keyword = keywordInput.text.toString().trim()
            if (keyword.isEmpty()) {
                Toast.makeText(activity, "请输入关键词", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val category = categories[categorySpinner.selectedItemPosition.coerceIn(0, categories.size - 1)]
            onSave(keyword, category)
            dialog.dismiss()
        }
    }

    /**
     * 批量改分类弹窗：只选目标分类，可勾选「同时保存为商户分类规则」。
     * @param onSave 校验通过后的回调（目标分类, 是否保存商户规则）
     */
    fun showBatchCategory(activity: Activity, title: String, onSave: (String, Boolean) -> Unit) {
        val view = activity.layoutInflater.inflate(R.layout.dialog_batch_category, null)
        val categorySpinner = view.findViewById<Spinner>(R.id.dlg_batch_category)
        val saveRuleBox = view.findViewById<CheckBox>(R.id.dlg_batch_save_rule)
        categorySpinner.adapter = ArrayAdapter(
            activity, android.R.layout.simple_spinner_item, Categories.ALL
        ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }

        val dialog = AlertDialog.Builder(activity)
            .setTitle(title)
            .setView(view)
            .setPositiveButton("确定", null)
            .setNegativeButton("取消", null)
            .create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val category = Categories.ALL[categorySpinner.selectedItemPosition.coerceIn(0, Categories.ALL.size - 1)]
            onSave(category, saveRuleBox.isChecked)
            dialog.dismiss()
        }
    }
}
