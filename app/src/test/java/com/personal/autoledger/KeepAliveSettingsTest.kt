package com.personal.autoledger

import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.personal.autoledger.ui.MainActivity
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
 * 移除无障碍功能后的设置页与保活指引测试：
 * - 首次引导只提通知使用权，不再出现无障碍；
 * - 设置页只有通知监听状态，后台保活指引与电池优化直请求仍可用；
 * - 首页运行状态只含通知监听、微信、支付宝。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeepAliveSettingsTest {

    private lateinit var app: App

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication() as App
        app.getSharedPreferences("autoledger_status", Context.MODE_PRIVATE).edit().clear().commit()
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

    private fun addBatteryRequestResolve() {
        shadowOf(app.packageManager).addResolveInfoForIntent(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + app.packageName)),
            ResolveInfo().apply {
                activityInfo = ActivityInfo().apply {
                    packageName = "com.android.settings"
                    name = "IgnoreBatteryOptimization"
                }
            }
        )
    }

    @Test
    fun onboarding_mentionsOnlyNotificationPermission() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = controller.get()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull(dialog)
        val decor = dialog!!.window?.decorView
        assertTrue(viewContainsText(decor, "欢迎使用自动记账"))
        assertTrue(viewContainsText(decor, "通知使用权"))
        assertFalse("引导不应再出现无障碍", viewContainsText(decor, "无障碍"))

        // 正向按钮跳转通知使用权设置
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val intent = shadowOf(a).nextStartedActivity
        assertNotNull(intent)
        assertEquals("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS", intent.action)
    }

    @Test
    fun settings_hasNoAccessibilityEntry_andKeepAliveGuideWorks() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = controller.get()
        ShadowDialog.getLatestDialog()?.dismiss()
        a.findViewById<View>(R.id.tab_settings).performClick()
        idleUntil { a.findViewById<TextView>(R.id.set_nls_status).text.toString() != "状态检测中" }

        // 无障碍入口与诊断文本已从布局移除
        val pkg = a.packageName
        assertEquals(0, a.resources.getIdentifier("btn_acc", "id", pkg))
        assertEquals(0, a.resources.getIdentifier("set_acc_status", "id", pkg))
        assertEquals(0, a.resources.getIdentifier("set_diag_summary", "id", pkg))
        assertTrue(a.findViewById<TextView>(R.id.set_nls_status).text.toString().contains("未开启"))
        assertTrue(a.findViewById<View>(R.id.set_logs) != null)

        // 后台保活指引弹窗
        a.findViewById<View>(R.id.btn_keepalive).performClick()
        val guide = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull(guide)
        assertTrue(guide!!.isShowing)
        val decor = guide.window?.decorView
        assertTrue(viewContainsText(decor, "后台保活指引"))
        assertTrue(viewContainsText(decor, "通知监听"))
        assertTrue(viewContainsText(decor, "覆盖安装"))
        assertTrue(viewContainsText(decor, "强行停止"))
        assertFalse("保活指引不应再出现无障碍", viewContainsText(decor, "无障碍"))

        // 弹窗正向按钮 → 尝试打开自启动 / 后台管理页面（找不到时退回应用详情）
        shadowOf(app.packageManager).addActivityIfNotPresent(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
        )
        guide.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        // AlertDialog 按钮回调通过 Handler 派发，需要先让主线程消息队列跑完
        shadowOf(Looper.getMainLooper()).idle()
        val autoStartIntent = shadowOf(a).nextStartedActivity
        assertNotNull("应跳转到自启动或应用详情设置页", autoStartIntent)
    }

    @Test
    fun batteryRequest_andHomeStatus_doNotReferenceAccessibility() {
        addBatteryRequestResolve()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = controller.get()
        ShadowDialog.getLatestDialog()?.dismiss()

        // 首页运行状态只含通知监听与两个平台
        a.findViewById<View>(R.id.tab_home).performClick()
        idleUntil { a.findViewById<TextView>(R.id.home_status_summary).text.contains("通知监听") }
        val status = a.findViewById<TextView>(R.id.home_status_summary).text.toString()
        assertTrue("首页状态应含通知监听：$status", status.contains("通知监听"))
        assertFalse("首页状态不应含无障碍：$status", status.contains("无障碍"))

        // 设置页：未加入电池优化白名单时点击「去设置」直接请求忽略电池优化
        a.findViewById<View>(R.id.tab_settings).performClick()
        idleUntil { a.findViewById<TextView>(R.id.set_nls_status).text.toString() != "状态检测中" }
        a.findViewById<View>(R.id.btn_batt).performClick()
        val battIntent = shadowOf(a).nextStartedActivity
        assertNotNull(battIntent)
        assertEquals(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, battIntent.action)
    }
}
