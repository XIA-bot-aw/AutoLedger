package com.personal.autoledger.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.CheckBox
import com.personal.autoledger.R
import com.personal.autoledger.core.DateUtils
import com.personal.autoledger.model.Transaction

/**
 * 待确认列表适配器（单列卡片，展示完整时间）。
 * 支持多选模式：进入批量后每行右侧出现勾选框，点击行即切换选中状态。
 */
class TransactionAdapter(private val context: Context) : BaseAdapter() {

    private val items = ArrayList<Transaction>()
    private val selected = LinkedHashSet<Long>()

    var selectionMode: Boolean = false
        private set

    fun submit(list: List<Transaction>) {
        items.clear()
        items.addAll(list)
        // 数据刷新后丢弃已不存在的选中项，避免批量操作作用到旧记录
        val ids = list.map { it.id }.toHashSet()
        selected.retainAll(ids)
        notifyDataSetChanged()
    }

    fun setSelectionMode(enabled: Boolean) {
        selectionMode = enabled
        if (!enabled) selected.clear()
        notifyDataSetChanged()
    }

    fun isSelected(id: Long): Boolean = selected.contains(id)

    fun toggle(id: Long) {
        if (!selected.remove(id)) selected.add(id)
        notifyDataSetChanged()
    }

    fun selectAll() {
        items.forEach { selected.add(it.id) }
        notifyDataSetChanged()
    }

    fun clearSelection() {
        selected.clear()
        notifyDataSetChanged()
    }

    fun selectedCount(): Int = selected.size

    fun allSelected(): Boolean = items.isNotEmpty() && selected.size == items.size

    /** 按列表顺序返回选中记录，保证批量生成规则时「先出现的分类为准」 */
    fun selectedItems(): List<Transaction> = items.filter { selected.contains(it.id) }

    override fun getCount(): Int = items.size

    override fun getItem(position: Int): Transaction = items[position]

    override fun getItemId(position: Int): Long = items[position].id

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_transaction, parent, false)
        val t = items[position]
        TxnRowBinder.bind(view, t, DateUtils.formatShortDateTime(t.txnTime))
        val check = view.findViewById<CheckBox>(R.id.item_check)
        check.visibility = if (selectionMode) View.VISIBLE else View.GONE
        check.isChecked = selected.contains(t.id)
        return view
    }
}
