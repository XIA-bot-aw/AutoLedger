package com.personal.autoledger

import android.app.AlertDialog
import android.app.Dialog
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ListView
import android.widget.Spinner
import android.widget.TextView
import com.personal.autoledger.model.BudgetMode
import com.personal.autoledger.model.Categories
import com.personal.autoledger.model.CategoryRule
import com.personal.autoledger.model.Observation
import com.personal.autoledger.model.Origin
import com.personal.autoledger.model.Transaction
import com.personal.autoledger.model.TxSource
import com.personal.autoledger.model.TxStatus
import com.personal.autoledger.model.TxType
import com.personal.autoledger.ui.AddTransactionActivity
import com.personal.autoledger.ui.MainActivity
import com.personal.autoledger.ui.MerchantsActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowDialog

/**
 * v1.2.0 界面冒烟与交互闭环测试：
 * 手动记一笔（含疑似重复确认）、商家排行与合并、首页预算设置与记一笔入口、
 * 交易详情中的退款关联 / 拆 AA / 预算方式。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class V12UiTest {

    private lateinit var app: App
    private val dao get() = app.dao

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication() as App
        val db = app.db.writableDatabase
        db.delete("transactions", null, null)
        db.delete("merchant_alias", null, null)
        db.delete("rules", "priority = ?", arrayOf(CategoryRule.PRIORITY_USER.toString()))
        app.getSharedPreferences("autoledger_status", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        Prefs.setBudgetCents(0)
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

    private fun confirmedExpense(amount: Long, merchant: String, at: Long = System.currentTimeMillis()): Long {
        return dao.ingest(
            Observation(
                TxSource.WECHAT, TxType.EXPENSE, amount, merchant, "零钱", at, false, Origin.PAGE, "账单详情", at
            )
        ).id
    }

    private fun manualIncome(amount: Long, merchant: String, at: Long): Long =
        dao.addManualTransaction(
            Transaction(
                amountCents = amount, type = TxType.INCOME, merchant = merchant, txnTime = at,
                paymentMethod = "零钱", source = TxSource.WECHAT, category = Categories.OTHER_INCOME,
                remark = "", status = TxStatus.CONFIRMED
            )
        )

    private fun viewContainsText(v: View?, text: String): Boolean {
        if (v == null) return false
        if (v is TextView && v.text?.toString()?.contains(text) == true) return true
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                if (viewContainsText(v.getChildAt(i), text)) return true
            }
        }
        return false
    }

    private fun dialogShowsText(dialog: Dialog, text: String): Boolean = viewContainsText(dialog.window?.decorView, text)

    private fun waitDialog(text: String): AlertDialog {
        var found: AlertDialog? = null
        idleUntil {
            val d = ShadowAlertDialog.getLatestAlertDialog()
            if (d != null && d.isShowing && dialogShowsText(d, text)) {
                found = d
                true
            } else {
                false
            }
        }
        return found ?: error("未出现包含「$text」的对话框")
    }

    private fun clickRow(list: ListView, position: Int) {
        val listener = list.onItemClickListener ?: error("列表未设置点击监听")
        listener.onItemClick(list, null, position, list.getItemIdAtPosition(position))
    }

    private fun findEditText(v: View?): EditText? {
        if (v == null) return null
        if (v is EditText) return v
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                findEditText(v.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    // ---------------------------------------------------------------- 手动记一笔

    @Test
    fun addTransactionActivity_savesManualEntryAndWarnsDuplicate() {
        val c1 = Robolectric.buildActivity(AddTransactionActivity::class.java).setup()
        val a1 = c1.get()
        a1.findViewById<EditText>(R.id.add_amount).setText("35.50")
        a1.findViewById<EditText>(R.id.add_merchant).setText("星巴克")
        a1.findViewById<EditText>(R.id.add_method).setText("零钱")
        a1.findViewById<EditText>(R.id.add_remark).setText("午饭")
        a1.findViewById<Spinner>(R.id.add_category)
            .setSelection(Categories.EXPENSE.indexOf(Categories.SHOPPING))
        a1.findViewById<View>(R.id.add_save).performClick()

        idleUntil { dao.queryTransactions().size == 1 && a1.isFinishing }
        assertTrue(a1.isFinishing)
        val saved = dao.queryTransactions().single()
        assertEquals(3550L, saved.amountCents)
        assertEquals(TxType.EXPENSE, saved.type)
        assertEquals("星巴克", saved.merchant)
        assertEquals(Categories.SHOPPING, saved.category)
        assertEquals("零钱", saved.paymentMethod)
        assertEquals("午饭", saved.remark)
        assertEquals(Origin.MANUAL, saved.origin)
        assertEquals(TxStatus.CONFIRMED, saved.status)

        // 第二笔：同额同类型且时间在 3 分钟内 → 先弹疑似重复提示，确认前不保存
        val c2 = Robolectric.buildActivity(AddTransactionActivity::class.java).setup()
        val a2 = c2.get()
        a2.findViewById<EditText>(R.id.add_amount).setText("35.50")
        a2.findViewById<EditText>(R.id.add_merchant).setText("星巴克")
        a2.findViewById<View>(R.id.add_save).performClick()
        val dupDialog = waitDialog("疑似重复记录")
        assertEquals(1, dao.queryTransactions().size)
        assertFalse(a2.isFinishing)
        dupDialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        idleUntil { dao.queryTransactions().size == 2 && a2.isFinishing }
        assertEquals(2, dao.queryTransactions().size)

        // 第三笔：切换为收入，分类选「其他收入」
        val c3 = Robolectric.buildActivity(AddTransactionActivity::class.java).setup()
        val a3 = c3.get()
        a3.findViewById<View>(R.id.add_type_income).performClick()
        a3.findViewById<EditText>(R.id.add_amount).setText("100")
        a3.findViewById<EditText>(R.id.add_merchant).setText("红包")
        a3.findViewById<Spinner>(R.id.add_category)
            .setSelection(Categories.INCOME.indexOf(Categories.OTHER_INCOME))
        a3.findViewById<View>(R.id.add_save).performClick()
        idleUntil { dao.queryTransactions().size == 3 && a3.isFinishing }
        val inc = dao.queryTransactions().single { it.type == TxType.INCOME }
        assertEquals(10000L, inc.amountCents)
        assertEquals(Categories.OTHER_INCOME, inc.category)
        assertEquals("红包", inc.merchant)
    }

    @Test
    fun addTransactionActivity_rejectsInvalidAmount() {
        val c = Robolectric.buildActivity(AddTransactionActivity::class.java).setup()
        val a = c.get()
        a.findViewById<EditText>(R.id.add_amount).setText("12.345")
        a.findViewById<View>(R.id.add_save).performClick()
        idleUntil(timeoutMs = 300) { false }
        assertEquals(0, dao.queryTransactions().size)
        assertFalse(a.isFinishing)

        a.findViewById<EditText>(R.id.add_amount).setText("")
        a.findViewById<View>(R.id.add_save).performClick()
        idleUntil(timeoutMs = 300) { false }
        assertEquals(0, dao.queryTransactions().size)
        assertFalse(a.isFinishing)
    }

    // ---------------------------------------------------------------- 商家排行

    @Test
    fun merchantsActivity_listsSortsAndMerges() {
        confirmedExpense(2500, "星巴克")
        confirmedExpense(3000, "星巴克咖啡")
        confirmedExpense(1200, "地铁")

        val c = Robolectric.buildActivity(MerchantsActivity::class.java).setup()
        val a = c.get()
        val list = a.findViewById<ListView>(R.id.list_merchants)
        idleUntil { list.adapter != null && list.adapter.count == 3 }
        assertEquals(3, list.adapter.count)
        assertTrue(a.findViewById<TextView>(R.id.m_summary).text.toString().contains("共 3 个商家"))

        // 排序切换不崩溃且数量不变
        a.findViewById<View>(R.id.m_sort_count).performClick()
        assertEquals(3, list.adapter.count)
        a.findViewById<View>(R.id.m_sort_avg).performClick()
        assertEquals(3, list.adapter.count)
        a.findViewById<View>(R.id.m_sort_net).performClick()
        assertEquals(3, list.adapter.count)

        // 净支出最高的是「星巴克咖啡」（¥30.00）→ 点击它合并到列表中的第一位（星巴克 ¥25.00）
        clickRow(list, 0)
        val pick = waitDialog("合并到")
        shadowOf(pick).clickOnItem(0)
        val confirm = waitDialog("确认合并商家")
        confirm.getButton(AlertDialog.BUTTON_POSITIVE).performClick()

        idleUntil { dao.getMerchantAliases()["星巴克咖啡"] == "星巴克" && list.adapter.count == 2 }
        assertEquals("星巴克", dao.getMerchantAliases()["星巴克咖啡"])
        assertEquals(2, list.adapter.count)
        assertTrue(a.findViewById<TextView>(R.id.m_summary).text.toString().contains("共 2 个商家"))
    }

    // ---------------------------------------------------------------- 首页新入口

    @Test
    fun mainActivity_homeAddButtonAndBudgetDialog() {
        confirmedExpense(2500, "星巴克")

        val c = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = c.get()
        ShadowDialog.getLatestDialog()?.dismiss()
        a.findViewById<View>(R.id.tab_home).performClick()
        idleUntil { a.findViewById<TextView>(R.id.home_expense).text.toString() == "¥25.00" }

        // 「＋ 记一笔」入口
        a.findViewById<View>(R.id.home_add_txn).performClick()
        val started = shadowOf(a).nextStartedActivity
        assertNotNull(started)
        assertEquals(AddTransactionActivity::class.java.name, started.component?.className)

        // 未设置预算时预算卡显示「未设置」；点击编辑弹出预算设置
        assertEquals(View.VISIBLE, a.findViewById<View>(R.id.home_budget_card).visibility)
        assertEquals("未设置", a.findViewById<TextView>(R.id.home_today_available).text.toString())
        a.findViewById<View>(R.id.home_budget_edit).performClick()
        val budgetDialog = waitDialog("月度预算")
        val input = findEditText(budgetDialog.window?.decorView)
        assertNotNull(input)
        input!!.setText("3000")
        budgetDialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        assertEquals(300000L, Prefs.getBudgetCents())
        idleUntil {
            a.findViewById<TextView>(R.id.home_budget_summary).text.toString().contains("本月预算 ¥3,000.00")
        }
        val available = a.findViewById<TextView>(R.id.home_today_available).text.toString()
        assertTrue("今日可花应已计算：$available", available.startsWith("¥") && available != "¥0.00")
        assertEquals("调整 ›", a.findViewById<TextView>(R.id.home_budget_edit).text.toString())

    }

    // ---------------------------------------------------------------- 详情弹窗新操作

    @Test
    fun transactionDetail_linkRefundSetAaAndBudgetMode() {
        val expenseId = confirmedExpense(2500, "星巴克")
        val incomeId = manualIncome(1000, "退款", System.currentTimeMillis() + 1000L)

        val c = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = c.get()
        ShadowDialog.getLatestDialog()?.dismiss()
        a.findViewById<View>(R.id.tab_transactions).performClick()
        val list = a.findViewById<ListView>(R.id.list_transactions)
        idleUntil { list.adapter != null && list.adapter.count == 3 }
        // 0 = 日期分组头，1 = 收入（时间稍晚），2 = 支出
        clickRow(list, 1)
        val incomeDialog = waitDialog("交易详情")
        assertEquals(View.VISIBLE, incomeDialog.findViewById<View>(R.id.dlg_btn_link).visibility)
        assertEquals(View.GONE, incomeDialog.findViewById<View>(R.id.dlg_btn_aa).visibility)
        assertTrue(incomeDialog.findViewById<TextView>(R.id.dlg_btn_link).text.toString().contains("关联到原消费"))

        // 关联到原消费 → 选第一笔支出 → 选「退款」
        incomeDialog.findViewById<View>(R.id.dlg_btn_link).performClick()
        val pickDialog = waitDialog("选择要关联的原消费")
        shadowOf(pickDialog).clickOnItem(0)
        val kindDialog = waitDialog("关联方式")
        shadowOf(kindDialog).clickOnItem(0)
        idleUntil { dao.getById(incomeId)!!.linkId == expenseId }
        assertEquals(expenseId, dao.getById(incomeId)!!.linkId)
        assertEquals("退款", com.personal.autoledger.model.SettleKind.label(dao.getById(incomeId)!!.settleKind))

        // 支出详情：显示净支出并支持预算方式 / 拆 AA
        clickRow(list, 2)
        val expenseDialog = waitDialog("交易详情")
        assertEquals(View.VISIBLE, expenseDialog.findViewById<View>(R.id.dlg_btn_aa).visibility)
        assertEquals(View.VISIBLE, expenseDialog.findViewById<View>(R.id.dlg_btn_budget).visibility)
        assertEquals(View.GONE, expenseDialog.findViewById<View>(R.id.dlg_btn_link).visibility)
        val info = expenseDialog.findViewById<TextView>(R.id.dlg_link_info).text.toString()
        assertTrue("应显示净支出与退款：$info", info.contains("净支出 ¥15.00") && info.contains("退款 ¥10.00"))
        assertEquals("预算：计入本月", expenseDialog.findViewById<TextView>(R.id.dlg_btn_budget).text.toString())

        // 预算方式 → 本月均摊（第二项）
        expenseDialog.findViewById<View>(R.id.dlg_btn_budget).performClick()
        val modeDialog = waitDialog("预算方式")
        shadowOf(modeDialog).clickOnItem(1)
        idleUntil { dao.getById(expenseId)!!.budgetMode == BudgetMode.SPREAD }
        assertEquals(BudgetMode.SPREAD, dao.getById(expenseId)!!.budgetMode)

        // 拆 AA → 4 人
        clickRow(list, 2)
        val expenseDialog2 = waitDialog("交易详情")
        assertEquals("预算：本月均摊", expenseDialog2.findViewById<TextView>(R.id.dlg_btn_budget).text.toString())
        expenseDialog2.findViewById<View>(R.id.dlg_btn_aa).performClick()
        val aaDialog = waitDialog("拆 AA")
        val aaInput = findEditText(aaDialog.window?.decorView)
        assertNotNull(aaInput)
        aaInput!!.setText("4")
        aaDialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        idleUntil { dao.getById(expenseId)!!.aaPeople == 4 }
        assertEquals(4, dao.getById(expenseId)!!.aaPeople)

        // 再次打开详情：展示 AA 分摊与人均
        clickRow(list, 2)
        val expenseDialog3 = waitDialog("交易详情")
        val info3 = expenseDialog3.findViewById<TextView>(R.id.dlg_link_info).text.toString()
        assertTrue("应显示 AA 分摊：$info3", info3.contains("拆 AA：4 人") && info3.contains("人均约 ¥6.25"))
        assertEquals("拆 AA（4 人）", expenseDialog3.findViewById<TextView>(R.id.dlg_btn_aa).text.toString())
    }
}
