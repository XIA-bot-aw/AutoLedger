package com.personal.autoledger

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import com.personal.autoledger.core.PermissionHelper
import com.personal.autoledger.model.Origin
import com.personal.autoledger.model.TxSource
import com.personal.autoledger.model.TxType
import com.personal.autoledger.parse.AlipayPageParser
import com.personal.autoledger.parse.PageParsers
import com.personal.autoledger.parse.PageThrottle
import com.personal.autoledger.parse.RawPage
import com.personal.autoledger.parse.TimeTextParser
import com.personal.autoledger.parse.WeChatPageParser
import com.personal.autoledger.service.PayAccessibilityService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

/**
 * 无障碍页面采集测试：页面解析（微信 / 支付宝、字段提取、歧义与营销页放弃）、
 * 页面时间去抖、无障碍权限检测与页面采集开关。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PageCaptureTest {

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

    // ------------------------------------------------------------------ 微信页面解析

    @Test
    fun wechatPaymentSuccessPage_parsesAllFields() {
        val raw = RawPage(
            PageParsers.PKG_WECHAT,
            listOf(
                "账单详情", "星巴克咖啡", "-12.00", "当前状态", "支付成功",
                "支付时间", "2026-12-30 10:21:33", "商品", "星巴克咖啡",
                "商户全称", "星巴克企业管理（中国）有限公司", "支付方式", "零钱", "交易单号", "4200001234"
            ),
            capturedAt(2026, 11, 31, 9, 0, 0)
        )
        val obs = WeChatPageParser.parse(raw)
        assertNotNull(obs)
        assertEquals(TxSource.WECHAT, obs!!.source)
        assertEquals(TxType.EXPENSE, obs.type)
        assertEquals(1200L, obs.amountCents)
        assertEquals("星巴克企业管理（中国）有限公司", obs.merchant)
        assertEquals("零钱", obs.paymentMethod)
        assertEquals(Origin.PAGE, obs.origin)
        assertFalse(obs.timeInferred)
        assertEquals(capturedAt(2026, 11, 30, 10, 21, 33), obs.txnTime)
    }

    @Test
    fun wechatCurrencyAmount_withoutMerchantLabel_usesFallbackMerchant() {
        val raw = RawPage(
            PageParsers.PKG_WECHAT,
            listOf("支付成功", "支付方式", "零钱", "¥38.50", "交易单号", "123456"),
            capturedAt(2026, 11, 31, 9, 0, 0)
        )
        val obs = WeChatPageParser.parse(raw)
        assertNotNull(obs)
        assertEquals(3850L, obs!!.amountCents)
        assertEquals("", obs.merchant)
        assertEquals("零钱", obs.paymentMethod)
        assertTrue("页面无时间时应取采集时刻", obs.timeInferred)
        assertEquals(capturedAt(2026, 11, 31, 9, 0, 0), obs.txnTime)
    }

    @Test
    fun wechatIncomePage_isIncomeWithoutMerchant() {
        val raw = RawPage(
            PageParsers.PKG_WECHAT,
            listOf("账单详情", "收款到账", "¥200.00", "收款方式", "零钱", "交易单号", "999"),
            capturedAt(2026, 11, 31, 9, 0, 0)
        )
        val obs = WeChatPageParser.parse(raw)
        assertNotNull(obs)
        assertEquals(TxType.INCOME, obs!!.type)
        assertEquals(20000L, obs.amountCents)
        assertEquals("", obs.merchant)
    }

    // ------------------------------------------------------------------ 支付宝页面解析

    @Test
    fun alipayPaymentSuccessPage_parsesAllFields() {
        val raw = RawPage(
            PageParsers.PKG_ALIPAY,
            listOf(
                "账单详情", "支付成功", "¥68.00", "收款方", "瑞幸咖啡",
                "付款方式", "余额宝", "支付时间", "2026-12-30 12:05", "交易单号", "2026123022001"
            ),
            capturedAt(2026, 11, 31, 9, 0, 0)
        )
        val obs = AlipayPageParser.parse(raw)
        assertNotNull(obs)
        assertEquals(TxSource.ALIPAY, obs!!.source)
        assertEquals(TxType.EXPENSE, obs.type)
        assertEquals(6800L, obs.amountCents)
        assertEquals("瑞幸咖啡", obs.merchant)
        assertEquals("余额宝", obs.paymentMethod)
        assertEquals(Origin.PAGE, obs.origin)
        assertFalse(obs.timeInferred)
        assertEquals(capturedAt(2026, 11, 30, 12, 5, 0), obs.txnTime)
    }

    // ------------------------------------------------------------------ 放弃策略

    @Test
    fun failedOrPendingPage_isRejected() {
        val raw = RawPage(
            PageParsers.PKG_WECHAT,
            listOf("账单详情", "待支付", "¥12.00", "商户全称", "某商户", "支付方式", "零钱"),
            capturedAt(2026, 11, 31, 9, 0, 0)
        )
        assertNull(WeChatPageParser.parse(raw))
    }

    @Test
    fun chatTextWithoutPageMarkers_isRejected() {
        val raw = RawPage(
            PageParsers.PKG_WECHAT,
            listOf("张三", "支付成功 ¥12.00", "好的收到"),
            capturedAt(2026, 11, 31, 9, 0, 0)
        )
        assertNull(WeChatPageParser.parse(raw))
    }

    @Test
    fun ambiguousAmountsWithoutLabel_isRejected() {
        val raw = RawPage(
            PageParsers.PKG_WECHAT,
            listOf("账单详情", "支付成功", "¥12.00", "已优惠 ¥3.00", "商户全称", "某商户", "支付方式", "零钱"),
            capturedAt(2026, 11, 31, 9, 0, 0)
        )
        assertNull(WeChatPageParser.parse(raw))
    }

    @Test
    fun labelledAmount_winsOverOtherCurrencyValues() {
        val raw = RawPage(
            PageParsers.PKG_WECHAT,
            listOf("账单详情", "支付成功", "¥15.00", "实付", "¥12.00", "已优惠 ¥3.00", "商户全称", "某商户", "支付方式", "零钱"),
            capturedAt(2026, 11, 31, 9, 0, 0)
        )
        val obs = WeChatPageParser.parse(raw)
        assertNotNull(obs)
        assertEquals(1200L, obs!!.amountCents)
    }

    @Test
    fun promoPage_isRejected() {
        val raw = RawPage(
            PageParsers.PKG_ALIPAY,
            listOf("账单详情", "支付成功", "¥12.00", "收款方", "某商户", "领券", "优惠券"),
            capturedAt(2026, 11, 31, 9, 0, 0)
        )
        assertNull(AlipayPageParser.parse(raw))
    }

    @Test
    fun unsupportedPackage_isRejected() {
        val raw = RawPage("com.example.other", listOf("支付成功", "¥12.00", "交易单号", "1"), 0L)
        assertNull(PageParsers.parse(raw))
        assertFalse(PageParsers.isSupportedPackage("com.example.other"))
        assertTrue(PageParsers.isSupportedPackage(PageParsers.PKG_WECHAT))
        assertTrue(PageParsers.isSupportedPackage(PageParsers.PKG_ALIPAY))
    }

    // ------------------------------------------------------------------ 时间解析

    @Test
    fun timeTextParser_supportsCommonPageFormats() {
        val base = capturedAt(2026, 11, 31, 9, 0, 0)
        assertEquals(capturedAt(2026, 11, 30, 10, 21, 33), TimeTextParser.parse("支付时间 2026-12-30 10:21:33", base))
        assertEquals(capturedAt(2026, 11, 30, 10, 21, 0), TimeTextParser.parse("2026年12月30日 10:21", base))
        assertEquals(capturedAt(2026, 11, 30, 10, 21, 0), TimeTextParser.parse("12月30日 10:21", base))
        assertEquals(capturedAt(2026, 11, 31, 8, 5, 0), TimeTextParser.parse("08:05", base))
        assertNull(TimeTextParser.parse("没有时间信息", base))
        assertNull(TimeTextParser.parse("2026-02-30 10:21:33", base))
    }

    // ------------------------------------------------------------------ 去抖

    @Test
    fun pageThrottle_skipsSamePageWithinWindow() {
        assertFalse(PageThrottle.shouldProcess("", "a", 0L, 1000L))
        assertTrue(PageThrottle.shouldProcess("a", "", 0L, 1000L))
        assertTrue(PageThrottle.shouldProcess("a", "b", 1000L, 1100L))
        assertFalse(PageThrottle.shouldProcess("a", "a", 1000L, 1000L + PageThrottle.SAME_PAGE_MS - 1))
        assertTrue(PageThrottle.shouldProcess("a", "a", 1000L, 1000L + PageThrottle.SAME_PAGE_MS))
    }

    // ------------------------------------------------------------------ 权限检测与开关

    @Test
    fun accessibilityServiceEnabled_detectsSystemSetting() {
        val app = RuntimeEnvironment.getApplication() as App
        val cn = ComponentName(app, PayAccessibilityService::class.java).flattenToString()
        Settings.Secure.putString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, "")
        assertFalse(PermissionHelper.isAccessibilityServiceEnabled(app))

        Settings.Secure.putString(
            app.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            "com.other.app/.SomeService:$cn"
        )
        assertTrue(PermissionHelper.isAccessibilityServiceEnabled(app))
    }

    @Test
    fun pageCaptureSwitch_defaultsOnAndPersists() {
        val app = RuntimeEnvironment.getApplication() as App
        app.getSharedPreferences("autoledger_status", Context.MODE_PRIVATE).edit().clear().commit()
        assertTrue(Prefs.isPageCaptureEnabled())
        Prefs.setPageCaptureEnabled(false)
        assertFalse(Prefs.isPageCaptureEnabled())
        assertFalse(Prefs.isAccessibilityConnected())
        Prefs.setAccessibilityConnected(true)
        assertTrue(Prefs.isAccessibilityConnected())
    }
}
