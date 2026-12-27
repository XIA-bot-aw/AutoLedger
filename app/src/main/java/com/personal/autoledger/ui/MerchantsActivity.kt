package com.personal.autoledger.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import com.personal.autoledger.App
import com.personal.autoledger.R
import com.personal.autoledger.core.DateUtils
import com.personal.autoledger.core.StatsCalculator
import com.personal.autoledger.model.MerchantStat
import com.personal.autoledger.model.Transaction
import com.personal.autoledger.model.TxStatus
import com.personal.autoledger.model.TxType
import com.personal.autoledger.parse.Money

/**
 * 商家统计：按时间范围统计已入账支出，支持按净支出 / 次数 / 客单价排序；
 * 点击商家可把它的店名合并到另一个商家（仅影响统计口径，不修改原始账单的商户名和分类）。
 */
class MerchantsActivity : Activity() {

    private val dao get() = App.instance.dao
    private val io get() = App.instance.io
    private val main get() = App.instance.main

    private var range = RANGE_MONTH
    private var sort = SORT_NET
    private val adapter = MerchantAdapter()
    private var current: List<MerchantStat> = emptyList()

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(ThemeController.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeController.applyWindow(this)
        setContentView(R.layout.activity_merchants)
        Ui.applyInsets(findViewById(R.id.merchants_root))

        findViewById<View>(R.id.merchants_back).setOnClickListener { finish() }
        findViewById<View>(R.id.m_range_month).setOnClickListener { setRange(RANGE_MONTH) }
        findViewById<View>(R.id.m_range_3m).setOnClickListener { setRange(RANGE_3M) }
        findViewById<View>(R.id.m_range_all).setOnClickListener { setRange(RANGE_ALL) }
        findViewById<View>(R.id.m_sort_net).setOnClickListener { setSort(SORT_NET) }
        findViewById<View>(R.id.m_sort_count).setOnClickListener { setSort(SORT_COUNT) }
        findViewById<View>(R.id.m_sort_avg).setOnClickListener { setSort(SORT_AVG) }

        val list = findViewById<ListView>(R.id.list_merchants)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ ->
            val stat = adapter.getItem(position)
            showMergeDialog(stat)
        }
        styleChips()
        load()
    }

    private fun setRange(value: Int) {
        if (range == value) return
        range = value
        styleChips()
        load()
    }

    private fun setSort(value: Int) {
        if (sort == value) return
        sort = value
        styleChips()
        render(current)
    }

    private fun styleChips() {
        styleChip(R.id.m_range_month, range == RANGE_MONTH)
        styleChip(R.id.m_range_3m, range == RANGE_3M)
        styleChip(R.id.m_range_all, range == RANGE_ALL)
        styleChip(R.id.m_sort_net, sort == SORT_NET)
        styleChip(R.id.m_sort_count, sort == SORT_COUNT)
        styleChip(R.id.m_sort_avg, sort == SORT_AVG)
    }

    private fun styleChip(id: Int, selected: Boolean) {
        val view = findViewById<TextView>(id)
        view.setBackgroundResource(if (selected) R.drawable.bg_chip_selected else R.drawable.bg_chip)
        view.setTextColor(getColor(if (selected) R.color.on_primary else R.color.text_secondary))
    }

    private fun load() {
        val now = DateUtils.currentYearMonth()
        val monthRange = DateUtils.monthRange(now[0], now[1])
        val start: Long?
        val end: Long?
        when (range) {
            RANGE_MONTH -> {
                start = monthRange[0]; end = monthRange[1]
            }
            RANGE_3M -> {
                val ym = StatsCalculator.shiftMonth(now[0], now[1], -2)
                start = DateUtils.monthRange(ym[0], ym[1])[0]; end = monthRange[1]
            }
            else -> {
                start = null; end = null
            }
        }
        io.execute {
            val aliases = dao.getMerchantAliases()
            val all: List<Transaction> = dao.queryAll()
            val expenses = all.filter {
                it.type == TxType.EXPENSE && it.status == TxStatus.CONFIRMED &&
                    (start == null || it.txnTime >= start) && (end == null || it.txnTime < end)
            }
            val stats = StatsCalculator.merchantStats(expenses, all, aliases)
            main.post {
                if (isFinishing) return@post
                current = stats
                render(stats)
            }
        }
    }

    private fun render(stats: List<MerchantStat>) {
        val sorted = when (sort) {
            SORT_COUNT -> stats.sortedWith(compareByDescending<MerchantStat> { it.count }.thenByDescending { it.netCents }.thenBy { it.merchant })
            SORT_AVG -> stats.sortedWith(compareByDescending<MerchantStat> { it.avgCents }.thenByDescending { it.netCents }.thenBy { it.merchant })
            else -> stats.sortedWith(compareByDescending<MerchantStat> { it.netCents }.thenByDescending { it.count }.thenBy { it.merchant })
        }
        adapter.submit(sorted)
        val empty = findViewById<TextView>(R.id.empty_merchants)
        empty.visibility = if (sorted.isEmpty()) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.m_summary).text = if (sorted.isEmpty()) {
            "仅统计已入账支出；净支出已扣除关联退款 / AA 回款。点击商家可合并不同店名。"
        } else {
            "共 ${sorted.size} 个商家 · 净支出 ¥${Money.formatGrouped(sorted.sumOf { it.netCents })} · 点击商家可合并店名"
        }
    }

    private fun showMergeDialog(stat: MerchantStat) {
        val candidates = current.filter { it.merchant != stat.merchant }
        if (candidates.isEmpty()) {
            toast("暂无其他商家可合并")
            return
        }
        val ordered = candidates.sortedWith(compareByDescending<MerchantStat> { it.netCents }.thenBy { it.merchant })
        val names = ordered.map { "${it.merchant}（${it.count} 笔 · 净支出 ¥${Money.formatGrouped(it.netCents)}）" }

        AlertDialog.Builder(this)
            .setTitle("将「${stat.merchant}」合并到…")
            .setItems(names.toTypedArray()) { _, which ->
                val target = ordered[which]
                confirmMerge(stat, target)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun confirmMerge(source: MerchantStat, target: MerchantStat) {
        val count = source.count + target.count
        val net = source.netCents + target.netCents
        AlertDialog.Builder(this)
            .setTitle("确认合并商家")
            .setMessage(
                "把「${source.merchant}」合并到「${target.merchant}」。\n\n" +
                    "合并后统计为：$count 笔，净支出 ¥${Money.formatGrouped(net)}。\n" +
                    "仅影响商家统计与后续推荐口径，原始账单中的商户名称与分类不会改变。"
            )
            .setPositiveButton("合并") { _, _ ->
                io.execute {
                    val ok = dao.mergeMerchant(source.merchant, target.merchant)
                    main.post {
                        if (isFinishing) return@post
                        if (ok) {
                            toast("已合并到「${target.merchant}」")
                            load()
                        } else {
                            toast("合并失败：商家名称无效")
                        }
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private inner class MerchantAdapter : BaseAdapter() {
        private var items: List<MerchantStat> = emptyList()

        fun submit(list: List<MerchantStat>) {
            items = list
            notifyDataSetChanged()
        }

        override fun getCount(): Int = items.size
        override fun getItem(position: Int): MerchantStat = items[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val view = convertView ?: LayoutInflater.from(this@MerchantsActivity)
                .inflate(R.layout.item_merchant_stat, parent, false)
            val stat = items[position]
            view.findViewById<TextView>(R.id.merchant_rank).text = "${position + 1}"
            view.findViewById<TextView>(R.id.merchant_name).text = stat.merchant
            view.findViewById<TextView>(R.id.merchant_sub).text =
                "${stat.count} 笔 · 客单价 ¥${Money.formatGrouped(stat.avgCents)}"
            view.findViewById<TextView>(R.id.merchant_amount).text = "¥${Money.formatGrouped(stat.netCents)}"
            val label = view.findViewById<TextView>(R.id.merchant_amount_label)
            when (sort) {
                SORT_COUNT -> label.text = "次数"
                SORT_AVG -> label.text = "客单价"
                else -> label.text = "净支出"
            }
            return view
        }
    }

    companion object {
        private const val RANGE_MONTH = 0
        private const val RANGE_3M = 1
        private const val RANGE_ALL = 2
        private const val SORT_NET = 0
        private const val SORT_COUNT = 1
        private const val SORT_AVG = 2
    }
}
