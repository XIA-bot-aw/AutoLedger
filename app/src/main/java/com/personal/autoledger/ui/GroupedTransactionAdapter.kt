package com.personal.autoledger.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.TextView
import com.personal.autoledger.R
import com.personal.autoledger.core.DateUtils
import com.personal.autoledger.core.StatsCalculator
import com.personal.autoledger.model.Transaction
import com.personal.autoledger.parse.Money

/**
 * 账单页适配器：按自然日分组，每组一个日期头（含当日已入账收支汇总）+ 若干账单卡片行。
 * 采用两种视图类型，复用 convertView；数据在提交时一次算好分组，滑动时不重复计算。
 */
class GroupedTransactionAdapter(private val context: Context) : BaseAdapter() {

    private sealed class Row {
        data class Header(val group: com.personal.autoledger.core.DayGroup) : Row()
        data class Item(val txn: Transaction) : Row()
    }

    private val rows = ArrayList<Row>()
    private var transactionCount = 0

    fun submit(list: List<Transaction>) {
        rows.clear()
        val groups = StatsCalculator.groupByDay(list)
        for (g in groups) {
            rows.add(Row.Header(g))
            for (t in g.items) rows.add(Row.Item(t))
        }
        transactionCount = list.size
        notifyDataSetChanged()
    }

    /** 账单条数（不含日期分组头） */
    fun transactionCount(): Int = transactionCount

    /** 该位置对应的交易；位置为日期头时返回 null */
    fun txnAt(position: Int): Transaction? = (rows.getOrNull(position) as? Row.Item)?.txn

    override fun getCount(): Int = rows.size

    override fun getItem(position: Int): Any = rows[position]

    override fun getItemId(position: Int): Long = when (val r = rows[position]) {
        is Row.Header -> -100000L - r.group.dayStart
        is Row.Item -> r.txn.id
    }

    override fun getViewTypeCount(): Int = 2

    override fun getItemViewType(position: Int): Int = if (rows[position] is Row.Header) 0 else 1

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val inflater = LayoutInflater.from(context)
        return when (val r = rows[position]) {
            is Row.Header -> {
                val view = convertView ?: inflater.inflate(R.layout.item_txn_header, parent, false)
                view.findViewById<TextView>(R.id.header_day).text = DateUtils.formatDayTitle(r.group.dayStart)
                val expense = view.findViewById<TextView>(R.id.header_expense)
                val income = view.findViewById<TextView>(R.id.header_income)
                if (r.group.expenseCents > 0) {
                    expense.text = "支 ¥" + Money.formatGrouped(r.group.expenseCents)
                    expense.visibility = View.VISIBLE
                } else {
                    expense.visibility = View.GONE
                }
                if (r.group.incomeCents > 0) {
                    income.text = "收 ¥" + Money.formatGrouped(r.group.incomeCents)
                    income.visibility = View.VISIBLE
                } else {
                    income.visibility = View.GONE
                }
                view
            }
            is Row.Item -> {
                val view = convertView ?: inflater.inflate(R.layout.item_transaction, parent, false)
                TxnRowBinder.bind(view, r.txn, DateUtils.formatClock(r.txn.txnTime))
                view
            }
        }
    }
}
