package com.personal.autoledger.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import com.personal.autoledger.R
import com.personal.autoledger.core.DateUtils
import com.personal.autoledger.model.Transaction

/** 待确认列表适配器（单列卡片，展示完整时间） */
class TransactionAdapter(private val context: Context) : BaseAdapter() {

    private val items = ArrayList<Transaction>()

    fun submit(list: List<Transaction>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    override fun getCount(): Int = items.size

    override fun getItem(position: Int): Transaction = items[position]

    override fun getItemId(position: Int): Long = items[position].id

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_transaction, parent, false)
        val t = items[position]
        TxnRowBinder.bind(view, t, DateUtils.formatShortDateTime(t.txnTime))
        return view
    }
}
