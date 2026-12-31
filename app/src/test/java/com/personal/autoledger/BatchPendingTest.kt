package com.personal.autoledger

import android.app.AlertDialog
import android.os.Looper
import android.view.View
import android.widget.CheckBox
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
import com.personal.autoledger.ui.PendingActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

/**
 * 待确认批量处理测试：批量确认入账、批量改分类（含保存商户规则）、一键生成分类规则（同商户去重）、
 * 批量删除，以及待确认页多选模式的真实交互闭环。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BatchPendingTest {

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

    /** 造一条待确认记录（商户未命中内置关键词 → 分类未定、状态待确认） */
    private fun pendingEntry(
        merchant: String,
        amount: Long,
        type: TxType = TxType.EXPENSE,
        at: Long = System.currentTimeMillis()
    ): Long {
        val obs = Observation(
            TxSource.WECHAT, type, amount, merchant, "", at, true, Origin.PAGE, "页面采集（无分类）", at
        )
        val id = dao.ingest(obs).id
        assertEquals("商户「$merchant」不应命中内置关键词", TxStatus.PENDING, dao.getById(id)!!.status)
        return id
    }

    private fun userRules(): List<CategoryRule> = dao.getRules(CategoryRule.PRIORITY_USER)

    // ---------------------------------------------------------------- 批量确认入账

    @Test
    fun confirmPendingBatchConfirmsValidAndSkipsMissingMerchant() {
        val first = pendingEntry("楼下小店", 1800)
        val second = pendingEntry("城南旧铺", 2600)
        val noMerchant = pendingEntry("", 900)

        val result = dao.confirmPendingBatch(listOf(first, second, noMerchant))

        assertEquals(2, result.ok)
        assertEquals(1, result.skipped)
        assertEquals(3, result.total)
        assertEquals(TxStatus.CONFIRMED, dao.getById(first)!!.status)
        assertEquals(TxStatus.CONFIRMED, dao.getById(second)!!.status)
        assertEquals("缺少商户的记录必须保持待确认，等待人工补全", TxStatus.PENDING, dao.getById(noMerchant)!!.status)
        assertEquals(1, dao.queryPending().size)
        // 批量确认不修改金额与分类
        assertEquals(1800L, dao.getById(first)!!.amountCents)
        assertEquals(Categories.DEFAULT, dao.getById(first)!!.category)
        assertEquals(0, dao.userRuleCount())
    }

    @Test
    fun confirmPendingBatchWithSaveRuleCreatesUserRules() {
        val first = pendingEntry("楼下小店", 1800)
        val second = pendingEntry("城南旧铺", 2600)

        val result = dao.confirmPendingBatch(listOf(first, second), saveRule = true)

        assertEquals(2, result.ok)
        val rules = userRules()
        assertEquals(2, rules.size)
        assertTrue(rules.any { it.keyword == "楼下小店" && it.category == Categories.DEFAULT })
        assertTrue(rules.any { it.keyword == "城南旧铺" && it.category == Categories.DEFAULT })
    }

    @Test
    fun confirmPendingBatchIgnoresNonPendingAndUnknownIds() {
        val confirmed = dao.ingest(
            Observation(
                TxSource.WECHAT, TxType.EXPENSE, 3200, "星巴克", "零钱",
                System.currentTimeMillis(), false, Origin.PAGE, "账单详情", System.currentTimeMillis()
            )
        ).id
        assertEquals(TxStatus.CONFIRMED, dao.getById(confirmed)!!.status)

        val result = dao.confirmPendingBatch(listOf(confirmed, 9999L))

        assertEquals(0, result.ok)
        assertEquals(2, result.skipped)
        assertEquals(TxStatus.CONFIRMED, dao.getById(confirmed)!!.status)
    }

    // ---------------------------------------------------------------- 批量改分类

    @Test
    fun updateCategoryBatchSkipsRecordsWhoseTypeDoesNotAllowCategory() {
        val expense = pendingEntry("楼下小店", 1800)
        val income = pendingEntry("某公司回款", 500000, type = TxType.INCOME)

        val result = dao.updateCategoryBatch(listOf(expense, income), Categories.SHOPPING)

        assertEquals(1, result.ok)
        assertEquals(1, result.skipped)
        assertEquals(Categories.SHOPPING, dao.getById(expense)!!.category)
        assertEquals("收入记录不会被改成支出分类", Categories.DEFAULT, dao.getById(income)!!.category)
        // 批量改分类不改变入账状态
        assertEquals(TxStatus.PENDING, dao.getById(expense)!!.status)
    }

    @Test
    fun updateCategoryBatchWithSaveRuleUpsertsMerchantRule() {
        val first = pendingEntry("楼下小店", 1800)
        val second = pendingEntry("城南旧铺", 2600)

        val result = dao.updateCategoryBatch(listOf(first, second), Categories.FOOD, saveRule = true)

        assertEquals(2, result.ok)
        val rules = userRules()
        assertEquals(2, rules.size)
        assertTrue(rules.all { it.category == Categories.FOOD })
        // 商户规则默认分类为「其他」→ 覆盖为「餐饮美食」
        assertEquals(Categories.FOOD, rules.first { it.keyword == "楼下小店" }.category)
    }

    @Test
    fun updateCategoryBatchRejectsUnknownCategory() {
        val id = pendingEntry("楼下小店", 1800)

        val result = dao.updateCategoryBatch(listOf(id), "不存在的分类")

        assertEquals(0, result.ok)
        assertEquals(1, result.skipped)
        assertEquals(Categories.DEFAULT, dao.getById(id)!!.category)
    }

    // ---------------------------------------------------------------- 一键生成分类规则

    @Test
    fun generateRulesBatchDedupesSameMerchant() {
        val first = pendingEntry("楼下小店", 1800)
        val second = pendingEntry("楼下小店", 2500)
        val noMerchant = pendingEntry("", 700)

        val result = dao.generateRulesBatch(listOf(first, second, noMerchant))

        assertEquals("同一商户只生成一条规则", 1, result.ok)
        assertEquals(1, result.skipped)
        val rules = userRules()
        assertEquals(1, rules.size)
        assertEquals("楼下小店", rules[0].keyword)
        assertEquals(Categories.DEFAULT, rules[0].category)
        // 生成规则不改变记录本身的入账状态与分类
        assertEquals(TxStatus.PENDING, dao.getById(first)!!.status)
    }

    @Test
    fun generateRulesBatchUsesEachMerchantCategory() {
        // 先把一条改分类再生成规则，规则应带上该分类
        val food = pendingEntry("青竹书斋", 1200)
        val shopping = pendingEntry("城南旧铺", 3600)
        dao.updateCategoryBatch(listOf(food), Categories.FOOD)
        dao.updateCategoryBatch(listOf(shopping), Categories.SHOPPING)

        val result = dao.generateRulesBatch(listOf(food, shopping))

        assertEquals(2, result.ok)
        val rules = userRules().associate { it.keyword to it.category }
        assertEquals(Categories.FOOD, rules["青竹书斋"])
        assertEquals(Categories.SHOPPING, rules["城南旧铺"])
        assertTrue(dao.hasUserRule("青竹书斋"))
        assertFalse(dao.hasUserRule("不存在的商户"))
    }

    // ---------------------------------------------------------------- 批量删除

    @Test
    fun deleteTransactionsRemovesOnlySelectedIds() {
        val first = pendingEntry("楼下小店", 1800)
        val second = pendingEntry("城南旧铺", 2600)

        val deleted = dao.deleteTransactions(listOf(first))

        assertEquals(1, deleted)
        assertNull(dao.getById(first))
        assertNotNull(dao.getById(second))
        assertEquals(0, dao.deleteTransactions(emptyList()))
    }

    // ---------------------------------------------------------------- 待确认页多选交互

    @Test
    fun pendingActivityBatchConfirmFlow() {
        val first = pendingEntry("楼下小店", 1800)
        val second = pendingEntry("城南旧铺", 2600)
        pendingEntry("", 900)

        val controller = Robolectric.buildActivity(PendingActivity::class.java).setup()
        val activity = controller.get()
        val list = activity.findViewById<ListView>(R.id.list_pending)
        idleUntil { list.adapter.count == 3 }
        assertEquals(3, list.adapter.count)

        // 进入批量模式：默认全选，底部操作栏出现
        activity.findViewById<View>(R.id.pending_batch).performClick()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.pending_select_bar).visibility)
        assertEquals("已选 3 笔", activity.findViewById<TextView>(R.id.pending_select_count).text.toString())
        assertEquals("全不选", activity.findViewById<TextView>(R.id.pending_select_all).text.toString())

        activity.findViewById<View>(R.id.btn_batch_confirm).performClick()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull(dialog)
        assertTrue(dialog!!.isShowing)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()

        idleUntil { dao.queryPending().size == 1 }
        assertEquals(TxStatus.CONFIRMED, dao.getById(first)!!.status)
        assertEquals(TxStatus.CONFIRMED, dao.getById(second)!!.status)
        // 操作完成后自动退出多选模式
        idleUntil { activity.findViewById<View>(R.id.pending_select_bar).visibility == View.GONE }
        assertEquals(View.GONE, activity.findViewById<View>(R.id.pending_select_bar).visibility)
        assertEquals("批量", activity.findViewById<TextView>(R.id.pending_batch).text.toString())
        controller.pause().stop().destroy()
    }

    @Test
    fun pendingActivityBatchCategoryKeepsSelectionAndSavesRule() {
        val first = pendingEntry("楼下小店", 1800)
        val second = pendingEntry("城南旧铺", 2600)

        val controller = Robolectric.buildActivity(PendingActivity::class.java).setup()
        val activity = controller.get()
        val list = activity.findViewById<ListView>(R.id.list_pending)
        idleUntil { list.adapter.count == 2 }

        activity.findViewById<View>(R.id.pending_batch).performClick()
        // 取消全选后再单选一条，验证点击行切换选中
        activity.findViewById<View>(R.id.pending_select_all).performClick()
        assertEquals("已选 0 笔", activity.findViewById<TextView>(R.id.pending_select_count).text.toString())
        val listener = list.onItemClickListener ?: error("列表未设置点击监听")
        listener.onItemClick(list, null, 0, list.getItemIdAtPosition(0))
        assertEquals("已选 1 笔", activity.findViewById<TextView>(R.id.pending_select_count).text.toString())

        activity.findViewById<View>(R.id.pending_select_all).performClick()
        assertEquals("已选 2 笔", activity.findViewById<TextView>(R.id.pending_select_count).text.toString())

        activity.findViewById<View>(R.id.btn_batch_category).performClick()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull(dialog)
        val spinner = dialog!!.findViewById<Spinner>(R.id.dlg_batch_category)
        assertNotNull(spinner)
        spinner!!.setSelection(Categories.ALL.indexOf(Categories.SHOPPING))
        dialog.findViewById<CheckBox>(R.id.dlg_batch_save_rule)!!.isChecked = true
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()

        idleUntil { dao.getById(first)?.category == Categories.SHOPPING && dao.getById(second)?.category == Categories.SHOPPING }
        assertEquals(Categories.SHOPPING, dao.getById(first)!!.category)
        assertEquals(Categories.SHOPPING, dao.getById(second)!!.category)
        assertEquals(2, dao.userRuleCount())
        assertEquals(View.GONE, idleSelectBar(activity).visibility)
        controller.pause().stop().destroy()
    }

    @Test
    fun pendingActivityLongPressStartsSelectionWithThatRow() {
        pendingEntry("楼下小店", 1800)
        pendingEntry("城南旧铺", 2600)

        val controller = Robolectric.buildActivity(PendingActivity::class.java).setup()
        val activity = controller.get()
        val list = activity.findViewById<ListView>(R.id.list_pending)
        idleUntil { list.adapter.count == 2 }

        val longClick = list.onItemLongClickListener ?: error("列表未设置长按监听")
        assertTrue(longClick.onItemLongClick(list, null, 0, list.getItemIdAtPosition(0)))

        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.pending_select_bar).visibility)
        assertEquals("已选 1 笔", activity.findViewById<TextView>(R.id.pending_select_count).text.toString())
        assertEquals("全选", activity.findViewById<TextView>(R.id.pending_select_all).text.toString())
        controller.pause().stop().destroy()
    }

    private fun idleSelectBar(activity: PendingActivity): View {
        idleUntil { activity.findViewById<View>(R.id.pending_select_bar).visibility == View.GONE }
        return activity.findViewById(R.id.pending_select_bar)
    }
}
