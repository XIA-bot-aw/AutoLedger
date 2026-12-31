package com.personal.autoledger

import android.app.Dialog
import android.content.Intent
import android.os.Looper
import android.widget.EditText
import android.widget.ListView
import android.widget.Spinner
import android.widget.TextView
import com.personal.autoledger.model.Categories
import com.personal.autoledger.model.CategoryRule
import com.personal.autoledger.model.Observation
import com.personal.autoledger.model.Origin
import com.personal.autoledger.model.TxSource
import com.personal.autoledger.model.TxStatus
import com.personal.autoledger.model.TxType
import com.personal.autoledger.ui.KeywordsActivity
import com.personal.autoledger.ui.MainActivity
import com.personal.autoledger.ui.PendingActivity
import com.personal.autoledger.ui.PendingEditActivity
import com.personal.autoledger.ui.RulesActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/**
 * 使用 Robolectric 启动各个 Activity，验证布局能真实 inflate、页面绑定与交互不崩溃，
 * 以及「待确认编辑页 → 点击确认入账 → 数据库状态变为已入账」的完整闭环。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ActivitySmokeTest {

    private lateinit var app: App
    private val dao get() = app.dao

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication() as App
        val db = app.db.writableDatabase
        db.delete("transactions", null, null)
        db.delete("rules", "priority = ?", arrayOf(CategoryRule.PRIORITY_USER.toString()))
        app.getSharedPreferences("autoledger_status", android.content.Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun idleUntil(timeoutMs: Long = 5000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(20)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun confirmedExpense(amount: Long, merchant: String, method: String = "零钱"): Long {
        val now = System.currentTimeMillis()
        val obs = Observation(
            TxSource.WECHAT, TxType.EXPENSE, amount, merchant, method, now, false, Origin.PAGE, "账单详情", now
        )
        return dao.ingest(obs).id
    }

    private fun pendingExpense(amount: Long, merchant: String): Long {
        val now = System.currentTimeMillis()
        val obs = Observation(
            TxSource.WECHAT, TxType.EXPENSE, amount, merchant, "", now, true, Origin.PAGE, "页面采集（无分类）", now
        )
        return dao.ingest(obs).id
    }

    @Test
    fun mainActivityRendersHomeAndTransactions() {
        confirmedExpense(2500, "星巴克咖啡")
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        // 首次启动会停在「设置」页（权限引导）并弹出说明
        val dialog: Dialog? = ShadowDialog.getLatestDialog()
        assertNotNull(dialog)
        assertTrue(dialog!!.isShowing)
        dialog.dismiss()

        // 切到首页，等待后台统计完成
        activity.findViewById<android.view.View>(R.id.tab_home).performClick()
        idleUntil { activity.findViewById<TextView>(R.id.home_expense).text.toString() == "¥25.00" }
        assertEquals("¥25.00", activity.findViewById<TextView>(R.id.home_expense).text.toString())
        assertEquals("¥0.00", activity.findViewById<TextView>(R.id.home_income).text.toString())
        assertEquals("-¥25.00", activity.findViewById<TextView>(R.id.home_balance).text.toString())
        assertEquals("0 笔", activity.findViewById<TextView>(R.id.home_pending_count).text.toString())
        // 新版首页：最近记录渲染一行、每日趋势图可见（有 1 笔支出）
        val recentList = activity.findViewById<android.widget.LinearLayout>(R.id.home_recent_list)
        assertEquals(1, recentList.childCount)
        assertEquals(android.view.View.VISIBLE, activity.findViewById<android.view.View>(R.id.home_trend_chart).visibility)
        assertEquals("¥25.00", activity.findViewById<TextView>(R.id.home_expense).text.toString())
        // 首页「最近记录」不重复显示分类占比列表，分类占比在统计页验证
        assertEquals(android.view.View.GONE, activity.findViewById<android.view.View>(R.id.home_recent_empty).visibility)

        // 切到流水页
        activity.findViewById<android.view.View>(R.id.tab_transactions).performClick()
        val list = activity.findViewById<ListView>(R.id.list_transactions)
        idleUntil { list.adapter != null && list.adapter.count == 2 }
        // 按日分组列表：1 个日期分组头 + 1 条流水
        assertEquals(2, list.adapter.count)

        // 按收入筛选 → 列表清空
        activity.findViewById<android.view.View>(R.id.filter_income).performClick()
        idleUntil { list.adapter.count == 0 }
        assertEquals(0, list.adapter.count)

        // 切到统计页：月度概览、分类占比列表与趋势图
        activity.findViewById<android.view.View>(R.id.tab_stats).performClick()
        idleUntil { activity.findViewById<TextView>(R.id.stats_expense).text.toString() == "¥25.00" }
        assertEquals("¥25.00", activity.findViewById<TextView>(R.id.stats_expense).text.toString())
        assertEquals("¥0.00", activity.findViewById<TextView>(R.id.stats_income).text.toString())
        assertEquals("-¥25.00", activity.findViewById<TextView>(R.id.stats_balance).text.toString())
        val statsList = activity.findViewById<android.widget.LinearLayout>(R.id.stats_category_list)
        idleUntil { statsList.childCount == 1 }
        assertEquals(1, statsList.childCount)
        assertEquals("共 1 类", activity.findViewById<TextView>(R.id.stats_category_count).text.toString())
        assertEquals(android.view.View.VISIBLE, activity.findViewById<android.view.View>(R.id.stats_trend_chart).visibility)

        // 切到设置页
        activity.findViewById<android.view.View>(R.id.tab_settings).performClick()
        idleUntil { activity.findViewById<TextView>(R.id.set_nls_status).text.toString() != "状态检测中" }
        assertTrue(activity.findViewById<TextView>(R.id.set_version).text.toString().contains("1.8.0"))
        // 设置页提供「分类效果与复盘」入口
        assertNotNull(activity.findViewById<android.view.View>(R.id.set_review))

        controller.pause().stop().destroy()
    }

    @Test
    fun pendingListAndEditActivityConfirmFlow() {
        val pendingId = pendingExpense(1800, "楼下小店")
        assertEquals(TxStatus.PENDING, dao.getById(pendingId)!!.status)

        // 待确认列表
        val pendingController = Robolectric.buildActivity(PendingActivity::class.java).setup()
        val pendingActivity = pendingController.get()
        val pendingList = pendingActivity.findViewById<ListView>(R.id.list_pending)
        idleUntil { pendingList.adapter.count == 1 }
        assertEquals(1, pendingList.adapter.count)
        pendingController.pause().stop().destroy()

        // 编辑页
        val intent = Intent(RuntimeEnvironment.getApplication(), PendingEditActivity::class.java)
            .putExtra(PendingEditActivity.EXTRA_ID, pendingId)
        val editController = Robolectric.buildActivity(PendingEditActivity::class.java, intent).setup()
        val editActivity = editController.get()
        val merchantInput = editActivity.findViewById<EditText>(R.id.edit_merchant)
        idleUntil { merchantInput.text.toString() == "楼下小店" }
        assertEquals("楼下小店", merchantInput.text.toString())
        assertEquals("18.00", editActivity.findViewById<EditText>(R.id.edit_amount).text.toString())

        // 修改金额与分类后点击确认入账
        editActivity.findViewById<EditText>(R.id.edit_amount).setText("19.50")
        val categorySpinner = editActivity.findViewById<Spinner>(R.id.edit_category)
        val categories = Categories.EXPENSE
        categorySpinner.setSelection(categories.indexOf(Categories.SHOPPING))
        editActivity.findViewById<android.view.View>(R.id.btn_confirm).performClick()

        idleUntil { dao.getById(pendingId)?.status == TxStatus.CONFIRMED }
        // 确认入库后页面关闭回调通过主线程 Handler 派发，等待其执行完再断言
        idleUntil { editActivity.isFinishing }
        val txn = dao.getById(pendingId)!!
        assertEquals(TxStatus.CONFIRMED, txn.status)
        assertEquals(1950L, txn.amountCents)
        assertEquals(Categories.SHOPPING, txn.category)
        assertEquals("楼下小店", txn.merchant)
        assertTrue(editActivity.isFinishing)
    }

    @Test
    fun pendingEditRejectsEmptyMerchant() {
        val pendingId = pendingExpense(1800, "楼下小店")
        val intent = Intent(RuntimeEnvironment.getApplication(), PendingEditActivity::class.java)
            .putExtra(PendingEditActivity.EXTRA_ID, pendingId)
        val controller = Robolectric.buildActivity(PendingEditActivity::class.java, intent).setup()
        val activity = controller.get()
        val merchantInput = activity.findViewById<EditText>(R.id.edit_merchant)
        idleUntil { merchantInput.text.toString() == "楼下小店" }

        merchantInput.setText("   ")
        activity.findViewById<android.view.View>(R.id.btn_confirm).performClick()
        idleUntil(timeoutMs = 300) { false }
        // 仍然待确认，页面未关闭
        assertEquals(TxStatus.PENDING, dao.getById(pendingId)!!.status)
        assertTrue(!activity.isFinishing)
    }

    @Test
    fun rulesAndKeywordsActivitiesLaunch() {
        dao.addRule("我的小店", Categories.SHOPPING, CategoryRule.PRIORITY_USER)

        val rulesController = Robolectric.buildActivity(RulesActivity::class.java).setup()
        val rulesActivity = rulesController.get()
        val rulesList = rulesActivity.findViewById<ListView>(R.id.list_rules)
        idleUntil { rulesList.adapter.count == 1 }
        assertEquals(1, rulesList.adapter.count)
        rulesController.pause().stop().destroy()

        val kwController = Robolectric.buildActivity(KeywordsActivity::class.java).setup()
        val kwActivity = kwController.get()
        val kwList = kwActivity.findViewById<ListView>(R.id.list_keywords)
        idleUntil { kwList.adapter.count > 0 }
        assertTrue(kwList.adapter.count >= 50)
        kwController.pause().stop().destroy()
    }
}
