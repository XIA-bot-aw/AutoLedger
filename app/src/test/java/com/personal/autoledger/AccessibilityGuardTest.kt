package com.personal.autoledger

import android.app.AlertDialog
import android.content.ComponentName
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.TextView
import com.personal.autoledger.core.AccessibilityGuard
import com.personal.autoledger.core.Notifier
import com.personal.autoledger.service.PayNotificationListener
import com.personal.autoledger.ui.MainActivity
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
import org.robolectric.shadows.ShadowAlertDialog

/**
 * 无障碍被系统解绑后的「发现 → 提醒 → 一键恢复」链路测试：
 * 解绑要记录时间并告诉系统希望重新绑定、首页 banner 与设置页状态要如实提示、
 * 常驻通知文案要反映页面采集已断开、点击状态文字要给出原因与对策。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AccessibilityGuardTest {

    private lateinit var app: App

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication() as App
        Prefs.setCaptureEnabled(true)
        Prefs.setPageCaptureEnabled(true)
        Prefs.setAccessibilityConnected(false)
        Prefs.setAccessibilityLostAt(0L)
        Prefs.setFirstLaunchDone()
        // 通知使用权模拟为「已开启」，避免首页优先提示通知监听
        Settings.Secure.putString(
            app.contentResolver,
            "enabled_notification_listeners",
            ComponentName(app, PayNotificationListener::class.java).flattenToString()
        )
        // 无障碍保持「未开启」：Secure 中不写入本应用的服务
        Settings.Secure.putString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, "")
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

    @Test
    fun unbindRecordsLostTimeAndKeepsRebindHint() {
        val handled = AccessibilityGuard.onUnbound(app)

        assertTrue("解绑处理要返回 true，让系统在可能时优先重新绑定本服务", handled)
        assertEquals(false, Prefs.isAccessibilityConnected())
        assertTrue("解绑时间要落库，设置页据此显示「被系统关闭于 X」", Prefs.getAccessibilityLostAt() > 0L)
    }

    @Test
    fun homeAndSettingsWarnWhenAccessibilityTurnedOff() {
        Prefs.setAccessibilityLostAt(System.currentTimeMillis())
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()

        // 首页顶部提示：提示的是无障碍而不是通知使用权
        val banner = activity.findViewById<TextView>(R.id.home_perm_banner)
        idleUntil { banner.visibility == View.VISIBLE }
        assertEquals(View.VISIBLE, banner.visibility)
        assertTrue(
            "无障碍被系统关闭时首页必须提示，而不是只提示通知使用权",
            banner.text.toString().contains("无障碍服务已被系统关闭")
        )

        // 用户主动关掉页面采集后不再提示
        Prefs.setPageCaptureEnabled(false)
        activity.findViewById<View>(R.id.tab_transactions).performClick()
        activity.findViewById<View>(R.id.tab_home).performClick()
        idleUntil { banner.visibility == View.GONE }
        assertEquals("用户主动关掉页面采集时不应反复提示无障碍", View.GONE, banner.visibility)
        Prefs.setPageCaptureEnabled(true)

        // 设置页状态显示被系统关闭，点击弹出原因与对策
        activity.findViewById<View>(R.id.tab_settings).performClick()
        val status = activity.findViewById<TextView>(R.id.set_a11y_status)
        idleUntil { status.text.toString().contains("被系统关闭") }
        assertTrue(status.text.toString().contains("被系统关闭"))
        assertTrue(status.text.toString().contains("点击查看原因"))

        status.performClick()
        val dialog: AlertDialog? = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull(dialog)
        assertTrue(dialog!!.isShowing)
        val shadow = shadowOf(dialog)
        assertEquals("无障碍为什么总被系统关闭", shadow.title)
        assertTrue(shadow.message.toString().contains("电池优化"))
        assertTrue(shadow.message.toString().contains("更新"))

        controller.pause().stop().destroy()
    }

    @Test
    fun serviceNotificationReflectsBrokenPageCapture() {
        val brokenText = Notifier.serviceNotificationText(app)
        assertTrue("无障碍断开时常驻通知要如实说明页面采集已断开", brokenText.contains("页面采集已断开"))

        Prefs.setPageCaptureEnabled(false)
        val offText = Notifier.serviceNotificationText(app)
        assertTrue(offText.contains("仅本机离线采集"))
    }
}
