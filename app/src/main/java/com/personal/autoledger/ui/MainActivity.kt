package com.personal.autoledger.ui

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.view.LayoutInflater
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.personal.autoledger.App
import com.personal.autoledger.Prefs
import com.personal.autoledger.R
import com.personal.autoledger.core.BudgetCalculator
import com.personal.autoledger.core.CsvExporter
import com.personal.autoledger.core.CsvImporter
import com.personal.autoledger.core.DateUtils
import com.personal.autoledger.core.ImportResult
import com.personal.autoledger.core.PermissionHelper
import com.personal.autoledger.core.RunLog
import com.personal.autoledger.core.StatsCalculator
import com.personal.autoledger.model.BudgetMode
import com.personal.autoledger.model.BudgetState
import com.personal.autoledger.model.Categories
import com.personal.autoledger.model.CategoryStat
import com.personal.autoledger.model.MonthSummary
import com.personal.autoledger.model.SettleKind
import com.personal.autoledger.core.MonthBucket
import com.personal.autoledger.model.Origin
import com.personal.autoledger.model.Transaction
import com.personal.autoledger.model.TxSource
import com.personal.autoledger.model.TxStatus
import com.personal.autoledger.model.TxType
import com.personal.autoledger.parse.Money
import com.personal.autoledger.service.KeepAliveService
import com.personal.autoledger.ui.widget.DailyTrendChartView
import com.personal.autoledger.ui.widget.DonutChartView
import com.personal.autoledger.ui.widget.MonthlyTrendChartView

/**
 * 主界面：首页 / 账单 / 统计 / 设置 四个页面通过底部导航切换，全部为原生 View（零第三方依赖）。
 * 所有统计与列表数据都从本地 SQLite 查询后在单线程队列上计算，再回主线程渲染。
 */
class MainActivity : Activity() {

    private val dao get() = App.instance.dao
    private val io get() = App.instance.io
    private val main get() = App.instance.main

    private var currentTab = TAB_HOME

    // 首页与统计页的月份偏移（0 = 本月，只允许回看历史月份）
    private var homeOffset = 0
    private var statsOffset = 0

    // 账单页筛选条件
    private var txnOffset: Int? = null // null = 全部月份
    private var typeFilter: TxType? = null
    private var categoryFilter: String? = null
    private var searchKeyword: String = ""
    private var searchPending: Runnable? = null

    // 请求序号：仅渲染最新一次异步结果，避免快速切换月份/筛选时旧结果覆盖新结果
    private var homeReq = 0
    private var txnReq = 0
    private var statsReq = 0
    private var settingsReq = 0

    private lateinit var txnAdapter: GroupedTransactionAdapter
    private var pendingCsv: String? = null
    private var pendingCsvCount = 0
    private var captureSwitchGuard = false
    private var pageSwitchGuard = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(ThemeController.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeController.applyWindow(this)
        setContentView(R.layout.activity_main)

        // 内容区避开状态栏，底部导航背景延伸到手势导航栏
        Ui.applyInsets(findViewById(R.id.main_content), top = true, bottom = false)
        Ui.applyInsets(findViewById(R.id.bottom_nav), top = false, bottom = true)

        setupTabs()
        setupHome()
        setupTransactions()
        setupStats()
        setupSettings()

        val firstLaunch = !Prefs.isFirstLaunchDone()
        showTab(if (firstLaunch) TAB_SETTINGS else TAB_HOME)
        if (firstLaunch) {
            Prefs.setFirstLaunchDone()
            showOnboardingDialog()
        }
    }

    override fun onResume() {
        super.onResume()
        syncKeepAliveService()
        refreshCurrentTab()
    }

    // ------------------------------------------------------------------ 底部导航与标签切换

    private fun setupTabs() {
        findViewById<View>(R.id.tab_home).setOnClickListener { showTab(TAB_HOME) }
        findViewById<View>(R.id.tab_transactions).setOnClickListener { showTab(TAB_TRANSACTIONS) }
        findViewById<View>(R.id.tab_stats).setOnClickListener { showTab(TAB_STATS) }
        findViewById<View>(R.id.tab_settings).setOnClickListener { showTab(TAB_SETTINGS) }
    }

    private fun showTab(tab: Int) {
        currentTab = tab
        findViewById<View>(R.id.page_home).visibility = if (tab == TAB_HOME) View.VISIBLE else View.GONE
        findViewById<View>(R.id.page_transactions).visibility = if (tab == TAB_TRANSACTIONS) View.VISIBLE else View.GONE
        findViewById<View>(R.id.page_stats).visibility = if (tab == TAB_STATS) View.VISIBLE else View.GONE
        findViewById<View>(R.id.page_settings).visibility = if (tab == TAB_SETTINGS) View.VISIBLE else View.GONE
        styleTab(R.id.tab_home_icon, R.id.tab_home_label, R.id.tab_home_indicator, tab == TAB_HOME)
        styleTab(R.id.tab_transactions_icon, R.id.tab_transactions_label, R.id.tab_transactions_indicator, tab == TAB_TRANSACTIONS)
        styleTab(R.id.tab_stats_icon, R.id.tab_stats_label, R.id.tab_stats_indicator, tab == TAB_STATS)
        styleTab(R.id.tab_settings_icon, R.id.tab_settings_label, R.id.tab_settings_indicator, tab == TAB_SETTINGS)
        refreshCurrentTab()
    }

    private fun styleTab(iconId: Int, labelId: Int, indicatorId: Int, selected: Boolean) {
        val color = getColor(if (selected) R.color.primary else R.color.text_tertiary)
        findViewById<ImageView>(iconId).setColorFilter(color)
        findViewById<TextView>(labelId).setTextColor(color)
        findViewById<View>(indicatorId).visibility = if (selected) View.VISIBLE else View.INVISIBLE
    }

    private fun refreshCurrentTab() {
        when (currentTab) {
            TAB_HOME -> refreshHome()
            TAB_TRANSACTIONS -> refreshTransactions()
            TAB_STATS -> refreshStats()
            TAB_SETTINGS -> refreshSettings()
        }
    }

    // ------------------------------------------------------------------ 首页

    private fun setupHome() {
        findViewById<View>(R.id.home_month_prev).setOnClickListener {
            homeOffset -= 1
            refreshHome()
        }
        findViewById<View>(R.id.home_month_next).setOnClickListener {
            if (homeOffset < 0) {
                homeOffset += 1
                refreshHome()
            }
        }
        findViewById<View>(R.id.home_pending_card).setOnClickListener {
            startActivity(Intent(this, PendingActivity::class.java))
        }
        findViewById<View>(R.id.home_perm_banner).setOnClickListener { showTab(TAB_SETTINGS) }
        findViewById<View>(R.id.home_view_all).setOnClickListener { showTab(TAB_TRANSACTIONS) }
        findViewById<View>(R.id.home_status_more).setOnClickListener { showTab(TAB_SETTINGS) }
        findViewById<View>(R.id.home_add_txn).setOnClickListener { startAddTransaction() }
        findViewById<View>(R.id.home_budget_card).setOnClickListener { showBudgetDialog() }
        findViewById<View>(R.id.home_budget_edit).setOnClickListener { showBudgetDialog() }
    }

    private fun startAddTransaction() {
        startActivity(Intent(this, AddTransactionActivity::class.java))
    }

    private fun refreshHome() {
        val now = DateUtils.currentYearMonth()
        val ym = StatsCalculator.shiftMonth(now[0], now[1], homeOffset)
        findViewById<TextView>(R.id.home_month).text = DateUtils.formatMonthTitle(ym[0], ym[1])
        val next = findViewById<ImageView>(R.id.home_month_next)
        next.alpha = if (homeOffset < 0) 1f else 0.3f
        next.isEnabled = homeOffset < 0

        // 权限被关闭时在首页顶部及时提示；无障碍被系统自动关闭时也在这里提醒（否则只有打开设置页才发现）
        val banner = findViewById<TextView>(R.id.home_perm_banner)
        val nlsOn = PermissionHelper.isNotificationListenerEnabled(this)
        val pageOn = Prefs.isPageCaptureEnabled()
        val a11yOn = PermissionHelper.isAccessibilityServiceEnabled(this)
        when {
            !nlsOn -> {
                banner.visibility = View.VISIBLE
                banner.text = "通知使用权未开启，无法监听支付通知。点击前往设置开启 →"
                banner.setOnClickListener { showTab(TAB_SETTINGS) }
            }
            pageOn && !a11yOn -> {
                banner.visibility = View.VISIBLE
                banner.text = "无障碍服务已被系统关闭：商户名与支付方式会缺失。点击重新开启 →"
                banner.setOnClickListener { PermissionHelper.openAccessibilitySettings(this) }
            }
            else -> banner.visibility = View.GONE
        }

        refreshHomeStatus()

        val range = DateUtils.monthRange(ym[0], ym[1])
        val req = ++homeReq
        val showBudget = homeOffset == 0
        io.execute {
            val summary = dao.monthSummary(range[0], range[1])
            val monthTxns = dao.confirmedBetween(range[0], range[1])
            val recent = dao.recentTransactions(RECENT_LIMIT)
            val daily = StatsCalculator.dailyBuckets(ym[0], ym[1], monthTxns)
            val budgetCents = Prefs.getBudgetCents()
            val budget = if (showBudget && budgetCents > 0) {
                BudgetCalculator.state(budgetCents, ym[0], ym[1], System.currentTimeMillis(), monthTxns)
            } else null
            main.post {
                if (isFinishing || req != homeReq) return@post
                renderHome(summary, daily, recent, showBudget, budget)
            }
        }
    }

    /** 自动记账运行状态：低干扰的一行状态摘要，不喧宾夺主 */
    private fun refreshHomeStatus() {
        val enabled = Prefs.isCaptureEnabled()
        val nlsOn = PermissionHelper.isNotificationListenerEnabled(this)
        val connected = Prefs.isListenerConnected()
        val ready = nlsOn && connected
        val allReady = enabled && ready

        findViewById<View>(R.id.home_status_dot).backgroundTintList =
            android.content.res.ColorStateList.valueOf(getColor(
                when {
                    !enabled -> R.color.text_tertiary
                    allReady -> R.color.income
                    else -> R.color.warning
                }
            ))
        findViewById<TextView>(R.id.home_status_title).text = when {
            !enabled -> "自动记账已暂停"
            ready -> "自动记账运行中"
            else -> "自动记账部分就绪"
        }

        val sb = SpannableStringBuilder()
        appendStatus(sb, "通知监听", nlsOn && connected, "已连接", if (nlsOn) "连接中" else "未开启")
        appendStatus(sb, "微信", ready, "已就绪", "未就绪")
        appendStatus(sb, "支付宝", ready, "已就绪", "未就绪")
        val pageOn = Prefs.isPageCaptureEnabled()
        val a11yOn = PermissionHelper.isAccessibilityServiceEnabled(this)
        appendStatus(sb, "页面采集", pageOn && a11yOn, "已开启", if (pageOn) "未开启" else "已关闭")
        findViewById<TextView>(R.id.home_status_summary).text = sb
    }

    private fun appendStatus(sb: SpannableStringBuilder, label: String, ok: Boolean, okText: String, badText: String) {
        if (sb.isNotEmpty()) sb.append("  ·  ")
        sb.append("$label ")
        val start = sb.length
        sb.append(if (ok) okText else badText)
        sb.setSpan(
            ForegroundColorSpan(getColor(if (ok) R.color.income else R.color.text_tertiary)),
            start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
    }

    private fun renderHome(
        summary: MonthSummary,
        daily: List<com.personal.autoledger.core.DayBucket>,
        recent: List<Transaction>,
        showBudget: Boolean,
        budget: BudgetState?
    ) {
        renderBudgetCard(showBudget, budget)
        findViewById<TextView>(R.id.home_income).text = "¥" + Money.formatGrouped(summary.incomeCents)
        findViewById<TextView>(R.id.home_expense).text = "¥" + Money.formatGrouped(summary.expenseCents)
        findViewById<TextView>(R.id.home_balance).text =
            (if (summary.balanceCents < 0) "-¥" else "¥") + Money.formatGrouped(Math.abs(summary.balanceCents))

        findViewById<TextView>(R.id.home_pending_count).text = "${summary.pendingCount} 笔"
        findViewById<TextView>(R.id.home_pending_count).setTextColor(
            getColor(if (summary.pendingCount > 0) R.color.warning else R.color.text_tertiary)
        )
        findViewById<TextView>(R.id.home_pending_desc).text = if (summary.pendingCount > 0) {
            "有记录待补全或未匹配分类，点击处理"
        } else {
            "暂无待确认记录"
        }

        // 本月每日收支趋势
        val chart = findViewById<DailyTrendChartView>(R.id.home_trend_chart)
        val hasTrend = daily.any { it.incomeCents > 0 || it.expenseCents > 0 }
        chart.visibility = if (hasTrend) View.VISIBLE else View.INVISIBLE
        if (hasTrend) chart.setData(daily)
        findViewById<TextView>(R.id.home_trend_empty).visibility = if (hasTrend) View.GONE else View.VISIBLE

        // 最近记录
        val container = findViewById<LinearLayout>(R.id.home_recent_list)
        container.removeAllViews()
        val empty = findViewById<TextView>(R.id.home_recent_empty)
        if (recent.isEmpty()) {
            empty.visibility = View.VISIBLE
            return
        }
        empty.visibility = View.GONE
        val inflater = LayoutInflater.from(this)
        for (t in recent) {
            val row = inflater.inflate(R.layout.item_home_recent, container, false)
            val color = CategoryStyle.color(this, t.category)
            val avatar = row.findViewById<TextView>(R.id.recent_avatar)
            avatar.text = CategoryStyle.glyph(t.category)
            avatar.setTextColor(color)
            avatar.backgroundTintList = android.content.res.ColorStateList.valueOf(Ui.withAlpha(color, 0.16f))
            row.findViewById<TextView>(R.id.recent_merchant).text = t.merchant.ifBlank { "未识别商户" }
            val sub = ArrayList<String>(3)
            sub.add(t.category)
            sub.add(DateUtils.formatShortDateTime(t.txnTime))
            sub.add(CategoryStyle.sourceShort(t.source))
            row.findViewById<TextView>(R.id.recent_sub).text = sub.joinToString(" · ")
            val amount = row.findViewById<TextView>(R.id.recent_amount)
            amount.text = Money.formatSignedGrouped(t.type, t.amountCents)
            amount.setTextColor(getColor(if (t.type == TxType.INCOME) R.color.income else R.color.expense))
            row.setOnClickListener { showDetailDialog(t) }
            container.addView(row)
        }
    }

    private fun renderBudgetCard(show: Boolean, budget: BudgetState?) {
        val card = findViewById<View>(R.id.home_budget_card)
        card.visibility = if (show) View.VISIBLE else View.GONE
        if (!show) return
        val available = findViewById<TextView>(R.id.home_today_available)
        val summary = findViewById<TextView>(R.id.home_budget_summary)
        val bar = findViewById<android.widget.ProgressBar>(R.id.home_budget_bar)
        val edit = findViewById<TextView>(R.id.home_budget_edit)
        if (budget == null) {
            available.text = "未设置"
            available.setTextColor(getColor(R.color.text_tertiary))
            summary.text = "设置月度预算后，按本月剩余天数计算每天可花金额"
            bar.visibility = View.GONE
            edit.text = "设置预算 ›"
        } else {
            available.text = "¥" + Money.formatGrouped(budget.todayAvailableCents)
            available.setTextColor(getColor(if (budget.remainingCents > 0) R.color.primary else R.color.expense))
            summary.text = "本月预算 ¥" + Money.formatGrouped(budget.budgetCents) +
                " · 已用 ¥" + Money.formatGrouped(budget.spentCents) +
                " · 剩余 ${budget.remainingDays} 天（已用 ${budget.usagePercent}%）"
            bar.visibility = View.VISIBLE
            bar.progress = budget.usagePercent.coerceIn(0, 100)
            bar.progressTintList = android.content.res.ColorStateList.valueOf(
                getColor(if (budget.usagePercent >= 100) R.color.expense else R.color.primary)
            )
            edit.text = "调整 ›"
        }
    }

    private fun showBudgetDialog() {
        val current = Prefs.getBudgetCents()
        val input = EditText(this).apply {
            hint = "例如 3000"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            filters = arrayOf(android.text.InputFilter.LengthFilter(10))
            setText(if (current > 0) Money.formatYuan(current) else "")
            setSelection(text.length)
        }
        val container = android.widget.FrameLayout(this).apply {
            val pad = Ui.dp(this@MainActivity, 18f).toInt()
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("月度预算")
            .setMessage("预算每月循环使用。首页「今日可花」= 剩余预算 ÷ 本月剩余天数；" +
                "支出可在详情中设为「本月均摊」或「非本月预算」。")
            .setView(container)
            .setPositiveButton("保存", null)
            .setNegativeButton("取消", null)
            .create()
        if (current > 0) dialog.setButton(AlertDialog.BUTTON_NEUTRAL, "清除预算") { _, _ ->
            Prefs.setBudgetCents(0L)
            RunLog.info("预算", "已清除月度预算")
            toast("已清除月度预算")
            refreshCurrentTab()
        }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val text = input.text.toString().trim()
            if (text.isEmpty() || text == "0" || text == "0.0" || text == "0.00") {
                Prefs.setBudgetCents(0L)
                toast("已关闭月度预算")
                dialog.dismiss()
                refreshCurrentTab()
                return@setOnClickListener
            }
            val cents = Money.parseToCents(text)
            if (cents == null) {
                toast("请输入正确的预算金额：大于 0，最多两位小数")
                return@setOnClickListener
            }
            Prefs.setBudgetCents(cents)
            RunLog.info("预算", "月度预算设为 ¥" + Money.formatYuan(cents))
            toast("月度预算已保存：¥" + Money.formatGrouped(cents))
            dialog.dismiss()
            refreshCurrentTab()
        }
    }

    // ------------------------------------------------------------------ 账单

    private fun setupTransactions() {
        txnAdapter = GroupedTransactionAdapter(this)
        findViewById<View>(R.id.txn_add).setOnClickListener { startAddTransaction() }
        val list = findViewById<ListView>(R.id.list_transactions)
        list.adapter = txnAdapter
        list.emptyView = findViewById(R.id.empty_transactions)
        list.setOnItemClickListener { _, _, position, _ ->
            val txn = txnAdapter.txnAt(position) ?: return@setOnItemClickListener
            showDetailDialog(txn)
        }

        findViewById<View>(R.id.filter_all).setOnClickListener { setTypeFilter(null) }
        findViewById<View>(R.id.filter_expense).setOnClickListener { setTypeFilter(TxType.EXPENSE) }
        findViewById<View>(R.id.filter_income).setOnClickListener { setTypeFilter(TxType.INCOME) }
        styleFilterChip(R.id.filter_all, true)
        styleFilterChip(R.id.filter_expense, false)
        styleFilterChip(R.id.filter_income, false)

        findViewById<View>(R.id.txn_month_filter).setOnClickListener { pickTxnMonth() }
        findViewById<View>(R.id.txn_category_filter).setOnClickListener { pickTxnCategory() }

        val search = findViewById<EditText>(R.id.txn_search)
        val clear = findViewById<View>(R.id.txn_search_clear)
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val text = s?.toString().orEmpty().trim()
                clear.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
                searchKeyword = text
                searchPending?.let { main.removeCallbacks(it) }
                val runnable = Runnable { refreshTransactions() }
                searchPending = runnable
                main.postDelayed(runnable, 220)
            }
        })
        clear.setOnClickListener {
            searchPending?.let { main.removeCallbacks(it) }
            search.setText("")
        }
    }

    private fun setTypeFilter(type: TxType?) {
        typeFilter = type
        styleFilterChip(R.id.filter_all, type == null)
        styleFilterChip(R.id.filter_expense, type == TxType.EXPENSE)
        styleFilterChip(R.id.filter_income, type == TxType.INCOME)
        refreshTransactions()
    }

    private fun styleFilterChip(id: Int, selected: Boolean) {
        val view = findViewById<TextView>(id)
        view.setBackgroundResource(if (selected) R.drawable.bg_chip_selected else R.drawable.bg_chip)
        view.setTextColor(getColor(if (selected) R.color.on_primary else R.color.text_secondary))
    }

    private fun pickTxnMonth() {
        val now = DateUtils.currentYearMonth()
        val options = ArrayList<String>(MONTH_BACK_COUNT + 1)
        options.add("全部月份")
        for (i in 0 until MONTH_BACK_COUNT) {
            val ym = StatsCalculator.shiftMonth(now[0], now[1], -i)
            options.add(DateUtils.formatMonthTitle(ym[0], ym[1]) + if (i == 0) "（本月）" else "")
        }
        val checked = if (txnOffset == null) 0 else (1 - txnOffset!!).coerceIn(0, options.size - 1)
        AlertDialog.Builder(this)
            .setTitle("按月份筛选")
            .setSingleChoiceItems(options.toTypedArray(), checked) { dialog, which ->
                txnOffset = if (which == 0) null else -(which - 1)
                updateTxnFilterLabels()
                dialog.dismiss()
                refreshTransactions()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun pickTxnCategory() {
        val options = listOf("全部分类") + Categories.ALL
        val checked = if (categoryFilter == null) 0 else options.indexOf(categoryFilter).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("按分类筛选")
            .setSingleChoiceItems(options.toTypedArray(), checked) { dialog, which ->
                categoryFilter = if (which == 0) null else options[which]
                updateTxnFilterLabels()
                dialog.dismiss()
                refreshTransactions()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun updateTxnFilterLabels() {
        val monthView = findViewById<TextView>(R.id.txn_month_filter)
        if (txnOffset == null) {
            monthView.text = "全部月份"
            styleChipView(monthView, false)
        } else {
            val now = DateUtils.currentYearMonth()
            val ym = StatsCalculator.shiftMonth(now[0], now[1], txnOffset!!)
            monthView.text = DateUtils.formatMonthTitle(ym[0], ym[1])
            styleChipView(monthView, true)
        }
        val categoryView = findViewById<TextView>(R.id.txn_category_filter)
        categoryView.text = categoryFilter ?: "全部分类"
        styleChipView(categoryView, categoryFilter != null)
    }

    private fun styleChipView(view: TextView, selected: Boolean) {
        view.setBackgroundResource(if (selected) R.drawable.bg_chip_selected else R.drawable.bg_chip)
        view.setTextColor(getColor(if (selected) R.color.on_primary else R.color.text_secondary))
    }

    private fun refreshTransactions() {
        val type = typeFilter
        val category = categoryFilter
        val keyword = searchKeyword.trim().ifEmpty { null }
        val range: LongArray? = txnOffset?.let {
            val now = DateUtils.currentYearMonth()
            val ym = StatsCalculator.shiftMonth(now[0], now[1], it)
            DateUtils.monthRange(ym[0], ym[1])
        }
        val filtered = type != null || category != null || range != null || keyword != null
        val req = ++txnReq
        io.execute {
            val list = dao.queryTransactionsFiltered(type, category, range?.get(0), range?.get(1), keyword)
            main.post {
                if (isFinishing || req != txnReq) return@post
                txnAdapter.submit(list)
                findViewById<TextView>(R.id.txn_count).text = "共 ${list.size} 笔"
                findViewById<TextView>(R.id.empty_transactions_desc).text = if (filtered) {
                    "没有符合当前筛选条件的账单，试试放宽搜索或筛选条件"
                } else {
                    "用微信 / 支付宝完成一笔支付后，记录会自动出现在这里"
                }
            }
        }
    }

    // ------------------------------------------------------------------ 统计

    private fun setupStats() {
        findViewById<View>(R.id.stats_month_prev).setOnClickListener {
            statsOffset -= 1
            refreshStats()
        }
        findViewById<View>(R.id.stats_month_next).setOnClickListener {
            if (statsOffset < 0) {
                statsOffset += 1
                refreshStats()
            }
        }
        findViewById<View>(R.id.stats_merchants_entry).setOnClickListener {
            startActivity(Intent(this, MerchantsActivity::class.java))
        }
    }

    private fun refreshStats() {
        val now = DateUtils.currentYearMonth()
        val ym = StatsCalculator.shiftMonth(now[0], now[1], statsOffset)
        findViewById<TextView>(R.id.stats_month).text = DateUtils.formatMonthTitle(ym[0], ym[1])
        val next = findViewById<ImageView>(R.id.stats_month_next)
        next.alpha = if (statsOffset < 0) 1f else 0.3f
        next.isEnabled = statsOffset < 0

        val range = DateUtils.monthRange(ym[0], ym[1])
        val trendStart = DateUtils.monthRange(
            StatsCalculator.shiftMonth(ym[0], ym[1], -(TREND_MONTHS - 1))[0],
            StatsCalculator.shiftMonth(ym[0], ym[1], -(TREND_MONTHS - 1))[1]
        )[0]
        val req = ++statsReq
        io.execute {
            val summary = dao.monthSummary(range[0], range[1])
            val stats = dao.categoryStats(range[0], range[1])
            val trendTxns = dao.confirmedBetween(trendStart, range[1])
            val monthly = StatsCalculator.monthlyBuckets(ym[0], ym[1], TREND_MONTHS, trendTxns)
            main.post {
                if (isFinishing || req != statsReq) return@post
                renderStats(ym[0], ym[1], summary, stats, monthly)
            }
        }
    }

    private fun renderStats(year: Int, month0: Int, summary: MonthSummary, stats: List<CategoryStat>, monthly: List<MonthBucket>) {
        findViewById<TextView>(R.id.stats_income).text = "¥" + Money.formatGrouped(summary.incomeCents)
        findViewById<TextView>(R.id.stats_expense).text = "¥" + Money.formatGrouped(summary.expenseCents)
        val balanceView = findViewById<TextView>(R.id.stats_balance)
        balanceView.text = (if (summary.balanceCents < 0) "-¥" else "¥") + Money.formatGrouped(Math.abs(summary.balanceCents))
        balanceView.setTextColor(getColor(if (summary.balanceCents < 0) R.color.expense else R.color.text_primary))
        val tip = if (summary.incomeCents > 0) {
            val rate = ((summary.balanceCents * 100 + summary.incomeCents / 2) / summary.incomeCents).toInt()
            "本月结余率 $rate% · 仅统计已入账，支出已扣除关联退款 / AA 回款"
        } else {
            "结余 = 收入 − 净支出，仅统计已入账记录"
        }
        findViewById<TextView>(R.id.stats_balance_tip).text = tip

        // 支出分类环形图
        val total = stats.sumOf { it.totalCents }
        val donut = findViewById<DonutChartView>(R.id.stats_donut)
        donut.setData(stats.map { DonutChartView.Slice(it.totalCents, CategoryStyle.color(this, it.category)) })
        val container = findViewById<LinearLayout>(R.id.stats_category_list)
        container.removeAllViews()
        val empty = findViewById<TextView>(R.id.stats_category_empty)
        val countView = findViewById<TextView>(R.id.stats_category_count)
        if (stats.isEmpty() || total <= 0) {
            empty.visibility = View.VISIBLE
            countView.text = ""
        } else {
            empty.visibility = View.GONE
            countView.text = "共 ${stats.size} 类"
            val inflater = LayoutInflater.from(this)
            for (stat in stats) {
                val row = inflater.inflate(R.layout.item_category_stat, container, false)
                val percent = StatsCalculator.percent(stat.totalCents, total)
                val color = CategoryStyle.color(this, stat.category)
                row.findViewById<View>(R.id.cat_dot).backgroundTintList =
                    android.content.res.ColorStateList.valueOf(color)
                row.findViewById<TextView>(R.id.cat_name).text = stat.category
                row.findViewById<TextView>(R.id.cat_value).text =
                    "¥" + Money.formatGrouped(stat.totalCents) + " · " + percent + "%"
                val bar = row.findViewById<android.widget.ProgressBar>(R.id.cat_bar)
                bar.progress = percent
                bar.progressTintList = android.content.res.ColorStateList.valueOf(color)
                container.addView(row)
            }
        }

        // 近 6 个月收支趋势
        val chart = findViewById<MonthlyTrendChartView>(R.id.stats_trend_chart)
        val hasTrend = monthly.any { it.incomeCents > 0 || it.expenseCents > 0 }
        chart.visibility = if (hasTrend) View.VISIBLE else View.INVISIBLE
        if (hasTrend) chart.setData(monthly)
        findViewById<TextView>(R.id.stats_trend_empty).visibility = if (hasTrend) View.GONE else View.VISIBLE
    }

    // ------------------------------------------------------------------ 设置

    private fun setupSettings() {
        val captureSwitch = findViewById<Switch>(R.id.set_capture_switch)
        captureSwitchGuard = true
        captureSwitch.isChecked = Prefs.isCaptureEnabled()
        captureSwitchGuard = false
        captureSwitch.setOnCheckedChangeListener { _, checked ->
            if (captureSwitchGuard) return@setOnCheckedChangeListener
            Prefs.setCaptureEnabled(checked)
            syncKeepAliveService()
            refreshSettingsStatus()
            toast(if (checked) "已开启自动记账" else "已暂停自动记账，不再记录新交易")
        }

        findViewById<View>(R.id.btn_nls).setOnClickListener { PermissionHelper.openNotificationListenerSettings(this) }
        findViewById<View>(R.id.btn_a11y).setOnClickListener { PermissionHelper.openAccessibilitySettings(this) }
        // 点击状态文字查看「为什么总被系统关闭」与对策
        findViewById<View>(R.id.set_a11y_status).setOnClickListener { showAccessibilityLostHelp() }
        val pageSwitch = findViewById<Switch>(R.id.set_page_switch)
        pageSwitchGuard = true
        pageSwitch.isChecked = Prefs.isPageCaptureEnabled()
        pageSwitchGuard = false
        pageSwitch.setOnCheckedChangeListener { _, checked ->
            if (pageSwitchGuard) return@setOnCheckedChangeListener
            Prefs.setPageCaptureEnabled(checked)
            refreshSettingsStatus()
            toast(if (checked) "已开启页面采集" else "已关闭页面采集，仅保留通知监听")
        }
        findViewById<View>(R.id.btn_batt).setOnClickListener {
            if (PermissionHelper.isIgnoringBatteryOptimizations(this)) {
                PermissionHelper.openBatteryOptimizationSettings(this)
            } else {
                PermissionHelper.requestIgnoreBatteryOptimization(this)
            }
        }
        findViewById<View>(R.id.btn_keepalive).setOnClickListener { showKeepAliveDialog() }
        findViewById<View>(R.id.btn_post).setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_POST_NOTIFICATIONS)
            } else {
                PermissionHelper.openAppDetailsSettings(this)
            }
        }
        findViewById<View>(R.id.set_wechat_row).setOnClickListener { showSourceDialog(TxSource.WECHAT) }
        findViewById<View>(R.id.set_alipay_row).setOnClickListener { showSourceDialog(TxSource.ALIPAY) }
        findViewById<View>(R.id.set_rules).setOnClickListener {
            startActivity(Intent(this, RulesActivity::class.java))
        }
        findViewById<View>(R.id.set_keywords).setOnClickListener {
            startActivity(Intent(this, KeywordsActivity::class.java))
        }
        findViewById<View>(R.id.set_review).setOnClickListener {
            startActivity(Intent(this, ReviewActivity::class.java))
        }
        findViewById<View>(R.id.set_export).setOnClickListener { startCsvExport() }
        findViewById<View>(R.id.set_import).setOnClickListener { startCsvImport() }
        findViewById<View>(R.id.set_logs).setOnClickListener {
            startActivity(Intent(this, LogsActivity::class.java))
        }
        findViewById<View>(R.id.set_parse_check).setOnClickListener {
            startActivity(Intent(this, ParseCheckActivity::class.java))
        }
        findViewById<View>(R.id.set_data_manage).setOnClickListener { showDataManageDialog() }
        findViewById<View>(R.id.set_theme).setOnClickListener { showThemeDialog() }
    }

    private fun refreshSettings() {
        refreshSettingsStatus()
        val req = ++settingsReq
        io.execute {
            val count = dao.transactionCount()
            val pending = dao.pendingCount()
            val rules = dao.userRuleCount()
            main.post {
                if (isFinishing || req != settingsReq) return@post
                findViewById<TextView>(R.id.set_data_summary).text =
                    "$count 笔记录 · $pending 笔待确认 · $rules 条自定义规则"
            }
        }
    }

    /**
     * 说明无障碍为什么会「自己关闭」：系统不允许第三方应用自行开启无障碍，
     * 能做的只有降低被回收概率 + 断开后立刻知道并一键恢复。
     */
    private fun showAccessibilityLostHelp() {
        val lostAt = Prefs.getAccessibilityLostAt()
        val whenText = if (lostAt > 0) {
            "最近一次被系统关闭：${DateUtils.formatShortDateTime(lostAt)}\n\n"
        } else ""
        AlertDialog.Builder(this)
            .setTitle("无障碍为什么总被系统关闭")
            .setMessage(
                whenText +
                    "系统不允许任何应用自己开启无障碍服务，以下情况系统会自动把它关掉：\n" +
                    "1. 省电 / 后台清理策略回收了进程（小米、华为、荣耀、OPPO、vivo 最常见）；\n" +
                    "2. 应用被「强行停止」，或长时间没有打开过；\n" +
                    "3. 应用更新后，部分系统会重置无障碍授权；\n" +
                    "4. 系统的「权限回收 / 受限设置」限制侧载应用。\n\n" +
                    "降低被关闭概率的做法：\n" +
                    "· 电池优化设为「不限制 / 允许后台活动」；\n" +
                    "· 允许自启动，并在最近任务里把本应用锁定；\n" +
                    "· 每次更新 App 后回来检查一次无障碍是否仍开启。\n\n" +
                    "即使无障碍被关闭，通知监听仍然能记账，只是商户名、支付方式与精确时间会缺失（记录会进入待确认，可批量补全）。"
            )
            .setPositiveButton("去开启") { _, _ -> PermissionHelper.openAccessibilitySettings(this) }
            .setNeutralButton("电池优化") { _, _ -> PermissionHelper.requestIgnoreBatteryOptimization(this) }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun refreshSettingsStatus() {
        val enabled = Prefs.isCaptureEnabled()
        val captureSwitch = findViewById<Switch>(R.id.set_capture_switch)
        if (captureSwitch.isChecked != enabled) {
            captureSwitchGuard = true
            captureSwitch.isChecked = enabled
            captureSwitchGuard = false
        }
        findViewById<TextView>(R.id.set_capture_desc).text =
            if (enabled) "已开启 · 新交易会自动记录" else "已暂停 · 不再记录新交易"

        val nlsOn = PermissionHelper.isNotificationListenerEnabled(this)
        val a11yOn = PermissionHelper.isAccessibilityServiceEnabled(this)
        val battOn = PermissionHelper.isIgnoringBatteryOptimizations(this)
        val postOn = PermissionHelper.hasNotificationPermission(this)
        val listenerConnected = Prefs.isListenerConnected()

        setStatusText(R.id.set_nls_status, nlsOn, "已开启", "未开启：无法监听到支付通知")
        val lostAt = Prefs.getAccessibilityLostAt()
        val a11yBadText = if (!a11yOn && lostAt > 0) {
            "被系统关闭（${DateUtils.formatShortDateTime(lostAt)}）· 点击查看原因与对策"
        } else {
            "未开启：无法读取支付页面补充商户信息"
        }
        setStatusText(
            R.id.set_a11y_status, a11yOn,
            "已开启：可读取支付页面补充商户信息",
            a11yBadText
        )
        setStatusText(R.id.set_batt_status, battOn, "已加入白名单", "未加入：系统可能在后台清理进程（可选）")
        findViewById<TextView>(R.id.btn_nls).text = if (nlsOn) "查看" else "去开启"
        findViewById<TextView>(R.id.btn_a11y).text = if (a11yOn) "查看" else "去开启"
        findViewById<TextView>(R.id.btn_batt).text = if (battOn) "查看" else "去设置"

        val pageOn = Prefs.isPageCaptureEnabled()
        val pageSwitch = findViewById<Switch>(R.id.set_page_switch)
        if (pageSwitch.isChecked != pageOn) {
            pageSwitchGuard = true
            pageSwitch.isChecked = pageOn
            pageSwitchGuard = false
        }
        findViewById<TextView>(R.id.set_page_desc).text =
            if (pageOn) "已开启 · 读取微信 / 支付宝支付页面补充商户信息" else "已关闭 · 仅保留通知监听采集"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            setStatusText(R.id.set_post_status, postOn, "已允许", "未允许：记账提醒通知无法显示")
            findViewById<View>(R.id.btn_post).visibility = View.VISIBLE
            findViewById<TextView>(R.id.btn_post).text = if (postOn) "查看" else "去开启"
        } else {
            findViewById<View>(R.id.row_post).visibility = View.GONE
            findViewById<View>(R.id.divider_post).visibility = View.GONE
        }

        val summary = sourceShortStatus(nlsOn, listenerConnected, a11yOn && pageOn, pageOn)
        val sourceColor = getColor(if (nlsOn && listenerConnected) R.color.income else R.color.warning)
        val wx = findViewById<TextView>(R.id.set_wx_status)
        val zfb = findViewById<TextView>(R.id.set_zfb_status)
        wx.text = summary
        zfb.text = summary
        wx.setTextColor(sourceColor)
        zfb.setTextColor(sourceColor)

        findViewById<TextView>(R.id.set_theme_value).text = when (ThemeController.mode(this)) {
            ThemeController.MODE_LIGHT -> "浅色"
            ThemeController.MODE_DARK -> "深色"
            else -> "跟随系统"
        }

    }

    private fun showKeepAliveDialog() {
        AlertDialog.Builder(this)
            .setTitle("后台保活指引")
            .setMessage(
                "通知监听服务被系统停止后，将无法自动记录新交易。常见原因与处理：\n\n" +
                    "1. 覆盖安装或重新安装本应用：升级后请回到设置页确认「通知使用权」仍为已开启；\n" +
                    "2. 「强行停止」本应用或在最近任务里清理本应用：系统会同时停止通知监听，重新打开应用即可恢复；\n" +
                    "3. 小米 / 华为 / 荣耀 / OPPO / vivo 等系统的省电策略：请把本应用设为允许自启动、电池无限制，并在最近任务界面锁定本应用；\n" +
                    "4. 电池优化白名单：在设置页把「电池优化白名单」设为已加入，可降低后台被清理的概率；\n" +
                    "5. 无障碍页面采集：覆盖安装或强行停止后系统也会关闭无障碍服务，需到 设置 → 无障碍 重新开启「自动记账 · 支付页面采集」。"
            )
            .setPositiveButton("自启动 / 后台管理") { _, _ -> PermissionHelper.openAutoStartSettings(this) }
            .setNeutralButton("应用详情") { _, _ -> PermissionHelper.openAppDetailsSettings(this) }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun sourceShortStatus(nlsOn: Boolean, connected: Boolean, pageReady: Boolean, pageOn: Boolean): String {
        val notify = when {
            !nlsOn -> "通知监听未开启"
            connected -> "通知监听已连接"
            else -> "通知监听等待连接"
        }
        val page = when {
            !pageOn -> "页面采集已关闭"
            pageReady -> "页面采集已开启"
            else -> "页面采集未开启"
        }
        return "$notify · $page"
    }

    private fun setStatusText(id: Int, ok: Boolean, okText: String, badText: String) {
        val tv = findViewById<TextView>(id)
        tv.text = if (ok) okText else badText
        tv.setTextColor(getColor(if (ok) R.color.income else R.color.warning))
    }

    private fun showSourceDialog(source: TxSource) {
        val nlsOn = PermissionHelper.isNotificationListenerEnabled(this)
        val connected = Prefs.isListenerConnected()
        val nlsState = when {
            !nlsOn -> "未开启"
            connected -> "已连接"
            else -> "已授权（等待系统连接）"
        }
        val last = Prefs.lastCapture(source.code)
        val lastText = if (last > 0) DateUtils.formatDateTime(last) else "暂无"
        val name = if (source == TxSource.WECHAT) "微信支付" else "支付宝"
        val a11yOn = PermissionHelper.isAccessibilityServiceEnabled(this)
        val pageOn = Prefs.isPageCaptureEnabled()
        val pageState = when {
            !pageOn -> "已关闭（设置页可重新开启）"
            a11yOn -> "已开启"
            else -> "未开启（无障碍服务未开启）"
        }
        val message = "通知监听：$nlsState\n页面采集：$pageState\n最近采集：$lastText\n\n" +
            "$name 的支付通知与支付页面会在本机解析：页面采集可补充商户名称、支付方式与交易时间。" +
            "解析失败或字段不完整时不会生成错误账目，信息不完整的记录会进入「待确认」。"
        AlertDialog.Builder(this)
            .setTitle("$name 采集配置")
            .setMessage(message)
            .setPositiveButton("通知使用权") { _, _ -> PermissionHelper.openNotificationListenerSettings(this) }
            .setNeutralButton("无障碍服务") { _, _ -> PermissionHelper.openAccessibilitySettings(this) }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun showThemeDialog() {
        val options = arrayOf("跟随系统", "浅色", "深色")
        val current = ThemeController.mode(this)
        AlertDialog.Builder(this)
            .setTitle("主题")
            .setSingleChoiceItems(options, current) { dialog, which ->
                dialog.dismiss()
                if (which != current) {
                    ThemeController.setMode(this, which)
                    // 重新创建界面，让颜色、图标与状态栏样式按新主题立即生效
                    recreate()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showDataManageDialog() {
        io.execute {
            val count = dao.transactionCount()
            val pending = dao.pendingCount()
            val rules = dao.userRuleCount()
            main.post {
                if (isFinishing) return@post
                val message = "本机共有 $count 笔交易记录（其中待确认 $pending 笔）、$rules 条自定义规则。\n\n" +
                    "所有数据仅保存在本机应用私有数据库，不联网、不上传。卸载应用会清除全部数据，建议先导出 CSV 备份。"
                AlertDialog.Builder(this)
                    .setTitle("本地数据管理")
                    .setMessage(message)
                    .setPositiveButton("清空交易记录") { _, _ -> confirmClearAll(count) }
                    .setNeutralButton("导出备份") { _, _ -> startCsvExport() }
                    .setNegativeButton("关闭", null)
                    .show()
            }
        }
    }

    private fun confirmClearAll(count: Int) {
        AlertDialog.Builder(this)
            .setTitle("清空全部交易记录？")
            .setMessage("将删除本机全部 $count 笔交易记录，分类规则与关键词库不受影响。此操作不可恢复，建议先导出 CSV 备份。")
            .setPositiveButton("确认清空") { _, _ ->
                io.execute {
                    val deleted = dao.clearAllTransactions()
                    RunLog.warn("数据", "已清空全部交易记录（$deleted 笔）")
                    main.post {
                        toast("已清空 $deleted 笔交易记录")
                        refreshCurrentTab()
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ------------------------------------------------------------------ 交易详情弹窗

    private fun showDetailDialog(txn: Transaction) {
        io.execute {
            val fresh = dao.getById(txn.id) ?: txn
            val links = if (fresh.type == TxType.EXPENSE) dao.linkedSettlements(fresh.id) else emptyList()
            val original = if (fresh.isSettlement) dao.getById(fresh.linkId) else null
            main.post {
                if (isFinishing) return@post
                buildDetailDialog(fresh, links, original)
            }
        }
    }

    private fun buildDetailDialog(txn: Transaction, links: List<Transaction>, original: Transaction?) {
        val view = layoutInflater.inflate(R.layout.dialog_transaction_detail, null)
        val amountInput = view.findViewById<EditText>(R.id.dlg_amount)
        val merchantInput = view.findViewById<EditText>(R.id.dlg_merchant)
        val methodInput = view.findViewById<EditText>(R.id.dlg_method)
        val remarkInput = view.findViewById<EditText>(R.id.dlg_remark)
        val categorySpinner = view.findViewById<Spinner>(R.id.dlg_category)
        val saveRuleBox = view.findViewById<CheckBox>(R.id.dlg_save_rule)

        val originLabel = when (txn.origin) {
            Origin.NOTIFY -> "通知采集"
            Origin.PAGE -> "页面采集"
            Origin.SYNC -> "账单导入"
            Origin.MANUAL -> "手工录入"
        }
        view.findViewById<TextView>(R.id.dlg_meta).text =
            "${txn.source.label} · ${txn.type.label} · $originLabel"
        amountInput.setText(Money.formatYuan(txn.amountCents))
        merchantInput.setText(txn.merchant)
        methodInput.setText(txn.paymentMethod)
        remarkInput.setText(txn.remark)
        view.findViewById<TextView>(R.id.dlg_time).text =
            "交易时间：${DateUtils.formatDateTime(txn.txnTime)}" + if (txn.timeInferred) "（采集时刻）" else ""
        view.findViewById<TextView>(R.id.dlg_status).text =
            "状态：${txn.status.label}" + (if (txn.status == TxStatus.PENDING) "（请到「待确认」页确认入账）" else "") +
                if (txn.isSettlement) " · ${SettleKind.label(txn.settleKind)}" else ""
        val categories = Categories.forType(txn.type)
        categorySpinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_item, categories
        ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        categorySpinner.setSelection(categories.indexOf(txn.category).coerceAtLeast(0))

        // 关联 / AA / 预算信息与操作
        val infoView = view.findViewById<TextView>(R.id.dlg_link_info)
        val btnLink = view.findViewById<TextView>(R.id.dlg_btn_link)
        val btnAa = view.findViewById<TextView>(R.id.dlg_btn_aa)
        val btnBudget = view.findViewById<TextView>(R.id.dlg_btn_budget)
        if (txn.type == TxType.EXPENSE) {
            val linkedTotal = links.sumOf { it.amountCents }
            val refund = links.filter { it.settleKind == SettleKind.REFUND }.sumOf { it.amountCents }
            val aaBack = links.filter { it.settleKind == SettleKind.AA_REPAY }.sumOf { it.amountCents }
            val net = txn.amountCents - linkedTotal
            val sb = StringBuilder()
            sb.append("净支出 ¥").append(Money.formatGrouped(net.coerceAtLeast(0)))
            if (links.isNotEmpty()) {
                sb.append("（原支出 ¥").append(Money.formatGrouped(txn.amountCents)).append("，")
                val parts = ArrayList<String>()
                if (refund > 0) parts.add("退款 ¥" + Money.formatGrouped(refund))
                if (aaBack > 0) parts.add("AA 回款 ¥" + Money.formatGrouped(aaBack))
                sb.append(parts.joinToString(" + ")).append("）")
            }
            if (txn.aaPeople > 1) {
                val share = (txn.amountCents + txn.aaPeople / 2) / txn.aaPeople
                sb.append("\n拆 AA：${txn.aaPeople} 人，人均约 ¥").append(Money.formatGrouped(share))
                sb.append(" · 已回款 ¥").append(Money.formatGrouped(aaBack)).append("（${links.count { it.settleKind == SettleKind.AA_REPAY }} 笔）")
            } else if (txn.status == TxStatus.CONFIRMED) {
                sb.append("\n可点「拆 AA」设置分摊人数；朋友转回的钱请作为收入关联为本笔的 AA 回款")
            }
            infoView.text = sb.toString()
            infoView.visibility = View.VISIBLE
            btnAa.visibility = if (txn.status == TxStatus.CONFIRMED) View.VISIBLE else View.GONE
            btnAa.text = if (txn.aaPeople > 1) "拆 AA（${txn.aaPeople} 人）" else "拆 AA"
            btnBudget.visibility = View.VISIBLE
            btnBudget.text = "预算：${BudgetMode.label(txn.budgetMode)}"
        } else {
            btnAa.visibility = View.GONE
            btnBudget.visibility = View.GONE
            if (txn.status == TxStatus.CONFIRMED) {
                btnLink.visibility = View.VISIBLE
                if (txn.isSettlement && original != null) {
                    infoView.text = "已关联${SettleKind.label(txn.settleKind)}：原消费「${original.merchant.ifBlank { "未填写商户" }}」" +
                        " ¥${Money.formatGrouped(original.amountCents)}（${DateUtils.formatShortDateTime(original.txnTime)}）\n" +
                        "该笔不计入普通收入，而是冲减原消费的净支出。"
                    btnLink.text = "取消关联"
                } else if (txn.isSettlement) {
                    infoView.text = "已关联的${SettleKind.label(txn.settleKind)}，但原消费已不存在。可取消关联恢复为普通收入。"
                    btnLink.text = "取消关联"
                } else {
                    infoView.text = "退款或朋友 AA 回款可关联到一笔原消费：关联后不计入普通收入，而是冲减原消费的净支出。"
                    btnLink.text = "关联到原消费"
                }
                infoView.visibility = View.VISIBLE
            }
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle("交易详情")
            .setView(view)
            .setPositiveButton("保存", null)
            .setNeutralButton("删除", null)
            .setNegativeButton("取消", null)
            .create()
        dialog.show()

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val amount = Money.parseToCents(amountInput.text.toString())
            if (amount == null) {
                toast("金额格式不正确：请输入大于 0、最多两位小数的数字")
                return@setOnClickListener
            }
            val merchant = merchantInput.text.toString().trim()
            val category = categories[categorySpinner.selectedItemPosition.coerceIn(0, categories.size - 1)]
            val method = methodInput.text.toString().trim()
            val remark = remarkInput.text.toString().trim()
            val saveRule = saveRuleBox.isChecked && merchant.isNotEmpty()
            io.execute {
                val status = dao.updateTransaction(txn.id, merchant, amount, category, method, remark, saveRule)
                main.post {
                    if (status == null) {
                        toast("保存失败：请检查填写内容" + if (txn.isSettlement) "（回款金额不能超过原消费）" else "")
                    } else {
                        toast(if (saveRule) "已保存，并已加入自定义规则" else "已保存")
                        dialog.dismiss()
                        refreshCurrentTab()
                    }
                }
            }
        }
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            confirmDelete(txn.id) { dialog.dismiss() }
        }

        btnLink.setOnClickListener {
            if (txn.isSettlement) {
                dialog.dismiss()
                confirmUnlink(txn)
            } else {
                dialog.dismiss()
                pickExpenseToLink(txn)
            }
        }
        btnAa.setOnClickListener {
            dialog.dismiss()
            showAaDialog(txn)
        }
        btnBudget.setOnClickListener {
            dialog.dismiss()
            showBudgetModeDialog(txn)
        }
    }

    private fun confirmUnlink(income: Transaction) {
        AlertDialog.Builder(this)
            .setTitle("取消关联")
            .setMessage("取消后该笔收入将恢复为普通收入，计入本月收入。")
            .setPositiveButton("取消关联") { _, _ ->
                io.execute {
                    val ok = dao.unlinkSettlement(income.id)
                    main.post {
                        toast(if (ok) "已取消关联" else "操作失败：记录不存在")
                        refreshCurrentTab()
                    }
                }
            }
            .setNegativeButton("返回", null)
            .show()
    }

    private fun pickExpenseToLink(income: Transaction) {
        io.execute {
            val candidates = dao.queryTransactionsFiltered(type = TxType.EXPENSE)
                .filter { it.status == TxStatus.CONFIRMED }
                .sortedWith(compareBy<Transaction> { kotlin.math.abs(it.amountCents - income.amountCents) }.thenByDescending { it.txnTime })
                .take(30)
            main.post {
                if (isFinishing) return@post
                if (candidates.isEmpty()) {
                    toast("暂无可关联的已入账支出")
                    return@post
                }
                val labels = candidates.map {
                    "${DateUtils.formatShortDateTime(it.txnTime)} · ${it.merchant.ifBlank { "未填写商户" }} · ¥${Money.formatGrouped(it.amountCents)}（${it.category}）"
                }.toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle("选择要关联的原消费")
                    .setItems(labels) { _, which -> showSettleKindDialog(income, candidates[which]) }
                    .setNegativeButton("取消", null)
                    .show()
            }
        }
    }

    private fun showSettleKindDialog(income: Transaction, expense: Transaction) {
        val kinds = arrayOf(SettleKind.REFUND to "退款（原路退回）", SettleKind.AA_REPAY to "AA 回款（朋友转回）")
        AlertDialog.Builder(this)
            .setTitle("关联方式")
            .setItems(kinds.map { it.second }.toTypedArray()) { _, which ->
                val kind = kinds[which].first
                io.execute {
                    val ok = dao.linkSettlement(income.id, expense.id, kind)
                    main.post {
                        toast(
                            if (ok) "已关联为${SettleKind.label(kind)}，将冲减原消费的净支出"
                            else "关联失败：两笔记录须均为已入账，且累计回款不能超过原消费金额"
                        )
                        refreshCurrentTab()
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showAaDialog(txn: Transaction) {
        val input = EditText(this).apply {
            hint = "分摊人数（2-20，填 1 取消分摊）"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            filters = arrayOf(android.text.InputFilter.LengthFilter(2))
            if (txn.aaPeople > 1) setText(txn.aaPeople.toString())
        }
        val container = android.widget.FrameLayout(this).apply {
            val pad = Ui.dp(this@MainActivity, 18f).toInt()
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle("拆 AA")
            .setMessage("设置分摊人数后，详情会显示人均参考金额。朋友转回的款项请记为一笔收入，再在收入详情中「关联到原消费」并选择 AA 回款。")
            .setView(container)
            .setPositiveButton("保存") { _, _ ->
                val people = input.text.toString().trim().toIntOrNull()
                if (people == null || people !in 1..20) {
                    toast("请输入 1-20 之间的人数")
                    return@setPositiveButton
                }
                io.execute {
                    val ok = dao.setAaPeople(txn.id, people)
                    main.post {
                        toast(if (ok) (if (people == 1) "已取消 AA 分摊" else "已设置 AA 分摊：$people 人") else "设置失败")
                        refreshCurrentTab()
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showBudgetModeDialog(txn: Transaction) {
        val modes = BudgetMode.ALL
        val labels = modes.map { BudgetMode.label(it) }.toTypedArray()
        val checked = modes.indexOf(txn.budgetMode).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("预算方式")
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                dialog.dismiss()
                val mode = modes[which]
                if (mode == txn.budgetMode) return@setSingleChoiceItems
                io.execute {
                    val ok = dao.setBudgetMode(txn.id, mode)
                    main.post {
                        toast(if (ok) "预算方式已改为：${BudgetMode.label(mode)}" else "设置失败：仅支出记录可设置预算方式")
                        refreshCurrentTab()
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun confirmDelete(id: Long, onDeleted: () -> Unit) {
        AlertDialog.Builder(this)
            .setTitle("删除记录")
            .setMessage("确认删除这笔交易记录？删除后不可恢复。")
            .setPositiveButton("删除") { _, _ ->
                io.execute {
                    dao.deleteTransaction(id)
                    main.post {
                        toast("已删除")
                        onDeleted()
                        refreshCurrentTab()
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ------------------------------------------------------------------ CSV 导出与恢复

    private fun startCsvExport() {
        toast("正在整理数据…")
        io.execute {
            val rows = dao.queryAll()
            val csv = CsvExporter.toCsv(rows)
            main.post {
                if (isFinishing) return@post
                pendingCsv = csv
                pendingCsvCount = rows.size
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "text/csv"
                    putExtra(Intent.EXTRA_TITLE, DateUtils.exportFileName())
                }
                try {
                    @Suppress("DEPRECATION")
                    startActivityForResult(intent, REQ_EXPORT_CSV)
                } catch (e: Exception) {
                    pendingCsv = null
                    toast("未找到可用的文件保存界面")
                }
            }
        }
    }

    private fun startCsvImport() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf("text/csv", "text/comma-separated-values", "text/plain", "application/csv", "application/vnd.ms-excel")
            )
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQ_IMPORT_CSV)
        } catch (e: Exception) {
            toast("未找到可用的文件选择界面")
        }
    }

    @Deprecated("Activity 原生结果回调，避免引入 AndroidX ActivityResult 依赖")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_EXPORT_CSV -> handleExportResult(resultCode, data)
            REQ_IMPORT_CSV -> handleImportResult(resultCode, data)
        }
    }

    private fun handleExportResult(resultCode: Int, data: Intent?) {
        val uri = data?.data
        val csv = pendingCsv
        if (resultCode != RESULT_OK || uri == null || csv == null) {
            pendingCsv = null
            return
        }
        val count = pendingCsvCount
        io.execute {
            val ok = try {
                contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(csv.toByteArray(Charsets.UTF_8))
                    out.flush()
                } != null
            } catch (e: Exception) {
                false
            }
            main.post {
                pendingCsv = null
                if (isFinishing) return@post
                if (ok) {
                    RunLog.info("导出", "已导出 $count 条记录为 CSV 备份")
                    toast("已导出 $count 条记录为 CSV 文件")
                } else {
                    RunLog.warn("导出", "CSV 备份写入失败")
                    toast("导出失败：无法写入所选位置")
                }
            }
        }
    }

    private fun handleImportResult(resultCode: Int, data: Intent?) {
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        io.execute {
            val parsed: ImportResult? = try {
                val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (bytes == null) null else CsvImporter.parseBytes(bytes)
            } catch (e: Exception) {
                RunLog.warn("导入", "读取所选文件失败：" + (e.message ?: e.javaClass.simpleName))
                null
            }
            val plan = if (parsed != null) CsvImporter.planImport(parsed.rows, dao.queryAll()) else null
            main.post {
                if (isFinishing) return@post
                when {
                    parsed == null || plan == null -> toast("读取失败：无法读取所选文件或未识别到账单表头")
                    parsed.rows.isEmpty() -> {
                        RunLog.info("导入", "文件「${parsed.format}」未发现可导入记录，异常 ${parsed.skipped} 行")
                        toast(
                            "未识别到可导入的账单记录" +
                                if (parsed.format.isEmpty()) "：请选择微信 / 支付宝导出的账单 CSV 或本应用备份" else ""
                        )
                    }
                    plan.fresh.isEmpty() -> {
                        RunLog.info("导入", "文件「${parsed.format}」共 ${parsed.rows.size} 条记录，全部与现有账目重复")
                        toast("共 ${parsed.rows.size} 条有效记录，均与现有账目重复，无需导入")
                    }
                    else -> confirmImport(plan, parsed)
                }
            }
        }
    }

    private fun confirmImport(plan: com.personal.autoledger.core.ImportPlan, parsed: ImportResult) {
        val skipped = parsed.skipped
        val total = plan.fresh.size + plan.duplicateCount
        val message = buildString {
            append("识别格式：").append(parsed.format).append("\n")
            append("解析到 ").append(total).append(" 条有效记录：\n")
            append("· 可新增 ").append(plan.fresh.size).append(" 条\n")
            if (plan.duplicateCount > 0) append("· 与现有记录重复 ").append(plan.duplicateCount).append(" 条（将跳过）\n")
            if (skipped > 0) append("· 格式异常 ").append(skipped).append(" 行（将跳过）\n")
            append("\n重复判定：类型、金额、交易时间与商户均相同。导入只追加新记录，不覆盖现有账目；")
            append("官方账单未提供分类，导入后默认归入「其他 / 其他收入」并可随时修改。")
        }
        AlertDialog.Builder(this)
            .setTitle("增量导入预览")
            .setMessage(message)
            .setPositiveButton("导入 ${plan.fresh.size} 条") { _, _ ->
                io.execute {
                    try {
                        val inserted = dao.importTransactions(plan.fresh)
                        RunLog.info(
                            "导入",
                            "「${parsed.format}」导入完成：新增 $inserted 条，重复跳过 ${plan.duplicateCount} 条，异常跳过 $skipped 行"
                        )
                        main.post {
                            if (isFinishing) return@post
                            val extra = if (plan.duplicateCount > 0) "，跳过重复 ${plan.duplicateCount} 条" else ""
                            toast("已导入 $inserted 条记录$extra")
                            refreshCurrentTab()
                        }
                    } catch (e: Exception) {
                        RunLog.error("导入", "写入数据库失败：" + (e.message ?: e.javaClass.simpleName))
                        main.post { if (!isFinishing) toast("导入失败：写入数据库时出错，已回滚") }
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_POST_NOTIFICATIONS) refreshSettings()
    }

    // ------------------------------------------------------------------ 前台保活与首次引导

    private fun syncKeepAliveService() {
        val needed = Prefs.isCaptureEnabled() &&
            (PermissionHelper.isNotificationListenerEnabled(this) || PermissionHelper.isAccessibilityServiceEnabled(this))
        try {
            if (needed) {
                startForegroundService(Intent(this, KeepAliveService::class.java))
            } else {
                stopService(Intent(this, KeepAliveService::class.java))
            }
        } catch (t: Throwable) {
            // 系统限制后台启动前台服务时忽略，通知监听服务本身由系统维护
        }
    }

    private fun showOnboardingDialog() {
        AlertDialog.Builder(this)
            .setTitle("欢迎使用自动记账")
            .setMessage(
                "本应用完全离线运行：不联网、不上传、不调用任何云端或 AI 服务。\n\n" +
                    "自动记账需要开启两项权限：\n" +
                    "1. 通知使用权：监听微信支付、支付宝的支付通知；\n" +
                    "2. 无障碍服务（可选）：读取微信 / 支付宝的支付页面，补充商户名称、支付方式与交易时间；\n" +
                    "3. 电池优化白名单（可选）：降低后台被系统清理的概率。\n\n" +
                    "开启后，用微信或支付宝完成一笔支付，回到首页即可看到记录；也可以手动记一笔或导入账单 CSV；信息不完整或未匹配分类的记录会进入「待确认」。"
            )
            .setPositiveButton("去开启通知使用权") { _, _ -> PermissionHelper.openNotificationListenerSettings(this) }
            .setNegativeButton("稍后", null)
            .show()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    companion object {
        private const val TAB_HOME = 0
        private const val TAB_TRANSACTIONS = 1
        private const val TAB_STATS = 2
        private const val TAB_SETTINGS = 3
        private const val REQ_EXPORT_CSV = 1001
        private const val REQ_POST_NOTIFICATIONS = 1002
        private const val REQ_IMPORT_CSV = 1003
        private const val RECENT_LIMIT = 5
        private const val MONTH_BACK_COUNT = 24
        private const val TREND_MONTHS = 6
    }
}
