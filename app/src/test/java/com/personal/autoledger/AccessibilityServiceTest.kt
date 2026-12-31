package com.personal.autoledger

import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import com.personal.autoledger.core.PermissionHelper
import com.personal.autoledger.core.RunLog
import com.personal.autoledger.model.TxSource
import com.personal.autoledger.model.TxType
import com.personal.autoledger.parse.AlipayPageParser
import com.personal.autoledger.parse.PageFields
import com.personal.autoledger.parse.PageParsers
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
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

/**
 * 无障碍服务的可测部分与页面解析边界：
 * - 服务连接 / 解绑 / 销毁时无障碍连接状态与日志；
 * - 无关事件（空事件、非微信支付宝包名、非窗口变化类型）被直接忽略；
 * - 页面采集开关关闭后事件不再进入解析；
 * - 微信 / 支付宝页面解析的补充边界与时间格式。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AccessibilityServiceTest {

    @Before
    fun setUp() {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"))
        RunLog.clear()
    }

    private fun at(y: Int, m0: Int, d: Int, h: Int, min: Int, s: Int): Long {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai"))
        cal.clear()
        cal.set(y, m0, d, h, min, s)
        return cal.timeInMillis
    }

    /** onServiceConnected 是 protected 方法，测试通过反射触发系统回调 */
    private fun connect(service: PayAccessibilityService) {
        val m = android.accessibilityservice.AccessibilityService::class.java
            .getDeclaredMethod("onServiceConnected")
        m.isAccessible = true
        m.invoke(service)
    }

    // ------------------------------------------------------------------ 服务生命周期

    @Test
    fun serviceConnectedAndUnbound_updatesConnectionStateAndLogs() {
        val app = RuntimeEnvironment.getApplication() as App
        app.getSharedPreferences("autoledger_status", 0).edit().clear().commit()
        Prefs.setAccessibilityConnected(false)

        val service = Robolectric.buildService(PayAccessibilityService::class.java).create().get()
        connect(service)
        assertTrue("连接后应标记无障碍已连接", Prefs.isAccessibilityConnected())
        assertTrue(RunLog.text().contains("无障碍服务已连接"))

        service.onUnbind(Intent())
        assertFalse("解绑后应清除无障碍连接状态", Prefs.isAccessibilityConnected())
        assertTrue(RunLog.text().contains("无障碍服务被系统解绑"))
    }

    @Test
    fun serviceDestroyed_clearsConnectionState() {
        val app = RuntimeEnvironment.getApplication() as App
        app.getSharedPreferences("autoledger_status", 0).edit().clear().commit()
        val controller = Robolectric.buildService(PayAccessibilityService::class.java).create()
        val service = controller.get()
        connect(service)
        assertTrue(Prefs.isAccessibilityConnected())
        service.onDestroy()
        assertFalse(Prefs.isAccessibilityConnected())
    }

    // ------------------------------------------------------------------ 事件过滤

    @Test
    fun irrelevantEvents_areIgnoredWithoutLoggingPageActivity() {
        val service = Robolectric.buildService(PayAccessibilityService::class.java).create().get()
        val before = RunLog.count()

        service.onAccessibilityEvent(null)

        val otherPkg = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
        otherPkg.packageName = "com.example.chat"
        service.onAccessibilityEvent(otherPkg)

        val otherType = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_VIEW_CLICKED)
        otherType.packageName = PageParsers.PKG_WECHAT
        service.onAccessibilityEvent(otherType)

        assertEquals("无关事件不应产生任何页面日志", before, RunLog.count())
        assertFalse(RunLog.text().contains("识别到"))
    }

    @Test
    fun pageCaptureSwitchOff_ignoresSupportedPackageEvents() {
        val service = Robolectric.buildService(PayAccessibilityService::class.java).create().get()
        Prefs.setPageCaptureEnabled(false)
        try {
            val before = RunLog.count()
            val ev = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
            ev.packageName = PageParsers.PKG_WECHAT
            service.onAccessibilityEvent(ev)
            assertEquals("页面采集关闭后不应处理微信页面事件", before, RunLog.count())
        } finally {
            Prefs.setPageCaptureEnabled(true)
        }
    }

    // ------------------------------------------------------------------ 解析补充边界

    @Test
    fun alipayIncomePage_isIncome() {
        val obs = AlipayPageParser.parse(
            RawPage(
                PageParsers.PKG_ALIPAY,
                listOf("账单详情", "收款成功", "¥50.00", "付款方", "张三", "交易单号", "2026123000001"),
                at(2026, 11, 31, 9, 0, 0)
            )
        )
        assertNotNull(obs)
        assertEquals(TxSource.ALIPAY, obs!!.source)
        assertEquals(TxType.INCOME, obs.type)
        assertEquals(5000L, obs.amountCents)
        assertEquals("", obs.merchant)
    }

    @Test
    fun bothDirectionTriggers_isRejected() {
        val obs = WeChatPageParser.parse(
            RawPage(
                PageParsers.PKG_WECHAT,
                listOf("账单详情", "支付成功", "收款到账", "¥20.00", "支付方式", "零钱", "交易单号", "1"),
                at(2026, 11, 31, 9, 0, 0)
            )
        )
        assertNull("同时命中支出与收入触发词时方向不明，应放弃", obs)
    }

    @Test
    fun alipayRefundPage_isRejected() {
        assertNull(
            AlipayPageParser.parse(
                RawPage(
                    PageParsers.PKG_ALIPAY,
                    listOf("账单详情", "支付成功", "退款", "¥20.00", "收款方", "某商户", "支付方式", "余额"),
                    at(2026, 11, 31, 9, 0, 0)
                )
            )
        )
    }

    @Test
    fun merchantLabelPriority_prefersFullMerchantName() {
        val obs = WeChatPageParser.parse(
            RawPage(
                PageParsers.PKG_WECHAT,
                listOf(
                    "账单详情", "支付成功", "商品", "拿铁", "商户全称", "星巴克企业管理（中国）有限公司",
                    "支付方式", "零钱", "交易单号", "1", "¥30.00"
                ),
                at(2026, 11, 31, 9, 0, 0)
            )
        )
        assertNotNull(obs)
        assertEquals("星巴克企业管理（中国）有限公司", obs!!.merchant)
    }

    @Test
    fun amountOnNextLineAfterLabel_isParsed() {
        val obs = WeChatPageParser.parse(
            RawPage(
                PageParsers.PKG_WECHAT,
                listOf("账单详情", "支付成功", "实付金额", "¥12.50", "商户全称", "便利店", "支付方式", "零钱"),
                at(2026, 11, 31, 9, 0, 0)
            )
        )
        assertNotNull(obs)
        assertEquals(1250L, obs!!.amountCents)
    }

    @Test
    fun singleLineOrEmptyPage_isRejected() {
        assertNull(WeChatPageParser.parse(RawPage(PageParsers.PKG_WECHAT, listOf("支付成功"), 0L)))
        assertNull(WeChatPageParser.parse(RawPage(PageParsers.PKG_WECHAT, emptyList(), 0L)))
    }

    @Test
    fun duplicatedLines_doNotCauseAmountAmbiguity() {
        val obs = WeChatPageParser.parse(
            RawPage(
                PageParsers.PKG_WECHAT,
                listOf("账单详情", "支付成功", "¥12.00", "¥12.00", "商户全称", "某商户", "支付方式", "零钱"),
                at(2026, 11, 31, 9, 0, 0)
            )
        )
        assertNotNull(obs)
        assertEquals(1200L, obs!!.amountCents)
    }

    @Test
    fun merchantPrefixForms_requireColonOrSpace() {
        // 带冒号 / 空格的「标签 + 值」可以取到
        assertEquals("某商户", PageFields.valueAfterLabel(listOf("商户：某商户"), listOf("商户")))
        assertEquals("某商户", PageFields.valueAfterLabel(listOf("商户 某商户"), listOf("商户")))
        // 「商户全称」是另一个标签，不应被「商户」前缀误切
        assertEquals("某公司", PageFields.valueAfterLabel(listOf("商户全称", "某公司"), listOf("商户全称")))
        assertNull(PageFields.valueAfterLabel(listOf("商户"), listOf("商户")))
    }

    @Test
    fun paymentMethod_fallsBackToKeywordWhenNoLabel() {
        assertEquals(
            "余额宝",
            PageFields.extractPaymentMethod(listOf("支付成功", "使用余额宝付款", "¥10.00"), listOf("支付方式"))
        )
        assertEquals("", PageFields.extractPaymentMethod(listOf("支付成功", "¥10.00"), listOf("支付方式")))
    }

    // ------------------------------------------------------------------ 更多时间与包名校验

    @Test
    fun timeTextParser_moreFormatsAndInvalidValues() {
        val base = at(2026, 11, 31, 9, 0, 0)
        assertEquals(at(2026, 11, 30, 10, 21, 0), TimeTextParser.parse("2026/12/30 10:21", base))
        assertEquals(at(2026, 11, 30, 10, 21, 0), TimeTextParser.parse("12-30 10:21", base))
        assertEquals(at(2026, 11, 30, 10, 21, 5), TimeTextParser.parse("2026-12-30 10:21:05", base))
        assertNull(TimeTextParser.parse("25:00", base))
        assertNull(TimeTextParser.parse("2月30日 10:00", base))
    }

    @Test
    fun supportedPackage_nullOrBankIsRejected() {
        assertFalse(PageParsers.isSupportedPackage(null))
        assertFalse(PageParsers.isSupportedPackage(""))
        assertFalse(PageParsers.isSupportedPackage("com.android.bankabc"))
        assertNull(PageParsers.parse(RawPage("", listOf("支付成功", "¥1.00", "交易单号", "1"), 0L)))
    }

    @Test
    fun accessibilityEnabled_withOtherServicesOnly_isFalse() {
        val app = RuntimeEnvironment.getApplication() as App
        PermissionHelper.openAccessibilitySettings(app) // 仅确认接口可调用，不抛异常
        android.provider.Settings.Secure.putString(
            app.contentResolver,
            android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            "com.other/.Svc"
        )
        assertFalse(PermissionHelper.isAccessibilityServiceEnabled(app))
    }
}
