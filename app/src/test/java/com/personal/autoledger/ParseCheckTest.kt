package com.personal.autoledger

import android.os.Looper
import android.view.View
import android.widget.EditText
import android.widget.TextView
import com.personal.autoledger.core.CategoryEngine
import com.personal.autoledger.core.IngestPreview
import com.personal.autoledger.model.Categories
import com.personal.autoledger.model.CategoryRule
import com.personal.autoledger.model.Observation
import com.personal.autoledger.model.Origin
import com.personal.autoledger.model.TxSource
import com.personal.autoledger.model.TxStatus
import com.personal.autoledger.model.TxType
import com.personal.autoledger.parse.ParseCheck
import com.personal.autoledger.ui.ParseCheckActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

/**
 * 解析自检测试：各通道的命中与放弃原因（ParseTrace）、自动识别路由、入库预演，
 * 以及「解析自检」页面的真实 inflate 与运行闭环。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ParseCheckTest {

    @Before
    fun setUp() {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"))
    }

    private fun capturedAt(y: Int, m0: Int, d: Int, h: Int, min: Int, s: Int): Long {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai"))
        cal.clear()
        cal.set(y, m0, d, h, min, s)
        return cal.timeInMillis
    }

    /** 微信账单详情页（复制自 PageCaptureTest 的真实页面结构） */
    private val wechatPageText = listOf(
        "账单详情", "星巴克咖啡", "-12.00", "当前状态", "支付成功",
        "支付时间", "2026-12-30 10:21:33", "商品", "星巴克咖啡",
        "商户全称", "星巴克企业管理（中国）有限公司", "支付方式", "零钱", "交易单号", "4200001234"
    ).joinToString("\n")

    private fun idleUntil(timeoutMs: Long = 5000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(20)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun builtinRules(): List<CategoryRule> =
        CategoryEngine.BUILTIN.mapIndexed { index, pair ->
            CategoryRule(index.toLong() + 1, pair.first, pair.second, CategoryRule.PRIORITY_BUILTIN)
        }

    // ------------------------------------------------------------------ 页面通道

    @Test
    fun pageChannel_hitParsesAllFieldsAndAllStepsPassed() {
        val result = ParseCheck.run(ParseCheck.Channel.PAGE_WECHAT, wechatPageText, capturedAt(2026, 11, 31, 9, 0, 0))
        assertEquals(1, result.results.size)
        assertEquals(1, result.hitCount)
        val item = result.primary!!
        val obs = item.observation!!
        assertEquals(TxSource.WECHAT, obs.source)
        assertEquals(TxType.EXPENSE, obs.type)
        assertEquals(1200L, obs.amountCents)
        assertEquals("星巴克企业管理（中国）有限公司", obs.merchant)
        assertEquals("零钱", obs.paymentMethod)
        assertEquals(Origin.PAGE, obs.origin)
        assertEquals(capturedAt(2026, 11, 30, 10, 21, 33), obs.txnTime)
        assertNull(item.blockedReason)
        assertTrue(item.trace.succeeded())
        val labels = item.trace.snapshot().map { it.label }
        assertTrue(labels.contains("字段标记"))
        assertTrue(labels.contains("方向与金额"))
        assertTrue(labels.contains("生成账目"))
    }

    @Test
    fun pageChannel_pendingPageReportsBlockedStep() {
        val text = listOf("账单详情", "待支付", "¥12.00", "商户全称", "某商户", "支付方式", "零钱").joinToString("\n")
        val result = ParseCheck.run(ParseCheck.Channel.PAGE_WECHAT, text, capturedAt(2026, 11, 31, 9, 0, 0))
        assertEquals(0, result.hitCount)
        val blocked = result.primary!!.trace.blockedStep
        assertNotNull(blocked)
        assertEquals("失败 / 取消页过滤", blocked!!.label)
        assertTrue(blocked.detail.contains("待支付"))
    }

    @Test
    fun pageChannel_ambiguousAmountStopsAtAmountStep() {
        val text = listOf(
            "账单详情", "支付成功", "¥12.00", "已优惠 ¥3.00", "商户全称", "某商户", "支付方式", "零钱"
        ).joinToString("\n")
        val result = ParseCheck.run(ParseCheck.Channel.PAGE_WECHAT, text, capturedAt(2026, 11, 31, 9, 0, 0))
        assertEquals(0, result.hitCount)
        assertEquals("金额唯一", result.primary!!.trace.blockedStep?.label)
    }

    // ------------------------------------------------------------------ 通知通道

    @Test
    fun notifyWechatChannel_parsesPaymentNotification() {
        val text = "微信支付\n微信支付凭证\n已支付 ¥12.00\n收款方：星巴克"
        val result = ParseCheck.run(ParseCheck.Channel.NOTIFY_WECHAT, text)
        assertEquals(1, result.hitCount)
        val obs = result.primary!!.observation!!
        assertEquals(TxSource.WECHAT, obs.source)
        assertEquals(TxType.EXPENSE, obs.type)
        assertEquals(1200L, obs.amountCents)
        assertEquals("星巴克", obs.merchant)
        assertEquals(Origin.NOTIFY, obs.origin)
    }

    @Test
    fun notifyWechatChannel_marketingNotificationIsFiltered() {
        val text = "微信支付\n立减金已到账，点击领取"
        val result = ParseCheck.run(ParseCheck.Channel.NOTIFY_WECHAT, text)
        assertEquals(0, result.hitCount)
        assertEquals("营销过滤", result.primary!!.trace.blockedStep?.label)
    }

    @Test
    fun notifyBankChannel_identifiesBankCardAndAmount() {
        val text = "【招商银行】您尾号1234账户12月31日消费人民币12.50元，商户：星巴克"
        val result = ParseCheck.run(ParseCheck.Channel.NOTIFY_BANK, text)
        assertEquals(1, result.hitCount)
        val obs = result.primary!!.observation!!
        assertEquals(TxSource.BANK, obs.source)
        assertEquals(1250L, obs.amountCents)
        assertEquals("星巴克", obs.merchant)
        assertTrue(obs.paymentMethod.contains("招商银行"))
        assertTrue(obs.paymentMethod.contains("1234"))
    }

    // ------------------------------------------------------------------ 自动识别

    @Test
    fun autoChannel_triesEveryChannelAndReportsReasonForEachMiss() {
        val result = ParseCheck.run(ParseCheck.Channel.AUTO, wechatPageText, capturedAt(2026, 11, 31, 9, 0, 0))
        assertEquals(ParseCheck.AUTO_ORDER.size, result.results.size)
        assertTrue(result.hitCount >= 1)
        // 自动识别按「通知优先、页面在后」的顺序取第一个命中的通道
        assertEquals(ParseCheck.Channel.PAGE_WECHAT, result.primary!!.channel)
        // 每个未命中的通道都必须给出明确原因，页面不给黑盒结论
        for (item in result.results) {
            assertTrue(item.hit || item.blockedReason != null)
        }
    }

    @Test
    fun blankTextIsRejectedWithHint() {
        val result = ParseCheck.run(ParseCheck.Channel.AUTO, "   ")
        assertEquals(0, result.hitCount)
        assertEquals("文本非空", result.primary!!.trace.blockedStep?.label)
    }

    // ------------------------------------------------------------------ 入库预演

    @Test
    fun ingestPreview_matchesIngestStatusRule() {
        val now = System.currentTimeMillis()
        val hit = IngestPreview.predict(
            Observation(TxSource.WECHAT, TxType.EXPENSE, 1200, "星巴克咖啡", "", now, true, Origin.NOTIFY, "", now),
            emptyList(), builtinRules()
        )
        assertEquals(Categories.FOOD, hit.category)
        assertEquals(TxStatus.CONFIRMED, hit.status)

        val pending = IngestPreview.predict(
            Observation(TxSource.BANK, TxType.EXPENSE, 1200, "", "招商银行储蓄卡(1234)", now, true, Origin.NOTIFY, "", now),
            emptyList(), builtinRules()
        )
        assertEquals(Categories.DEFAULT, pending.category)
        assertEquals(TxStatus.PENDING, pending.status)
    }

    // ------------------------------------------------------------------ 页面闭环

    @Test
    fun activity_runsCheckAndRendersResult() {
        val controller = Robolectric.buildActivity(ParseCheckActivity::class.java).setup()
        val activity = controller.get()

        activity.findViewById<EditText>(R.id.parse_input).setText(wechatPageText)
        activity.findViewById<View>(R.id.chip_page_wechat).performClick()
        activity.findViewById<View>(R.id.parse_run).performClick()

        val detail = activity.findViewById<TextView>(R.id.parse_result_detail)
        idleUntil { detail.visibility == View.VISIBLE && detail.text.contains("12.00") }
        assertEquals(View.VISIBLE, detail.visibility)
        assertTrue(detail.text.toString().contains("星巴克企业管理（中国）有限公司"))
        assertEquals("可以生成账目", activity.findViewById<TextView>(R.id.parse_result_title).text.toString())

        val steps = activity.findViewById<TextView>(R.id.parse_result_steps)
        assertEquals(View.VISIBLE, steps.visibility)
        assertTrue(steps.text.toString().contains("解析链路"))

        // 复制与清空都不应崩溃
        activity.findViewById<View>(R.id.parse_copy).performClick()
        activity.findViewById<View>(R.id.parse_clear).performClick()
        assertEquals(View.GONE, activity.findViewById<TextView>(R.id.parse_result_detail).visibility)
        assertEquals("还没有自检结果", activity.findViewById<TextView>(R.id.parse_result_title).text.toString())

        controller.pause().stop().destroy()
    }

    @Test
    fun activity_blankInputShowsHintWithoutResult() {
        val controller = Robolectric.buildActivity(ParseCheckActivity::class.java).setup()
        val activity = controller.get()
        activity.findViewById<View>(R.id.parse_run).performClick()
        idleUntil(timeoutMs = 300) { false }
        assertEquals("还没有自检结果", activity.findViewById<TextView>(R.id.parse_result_title).text.toString())
        controller.pause().stop().destroy()
    }
}
