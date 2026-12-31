package com.personal.autoledger.core

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import com.personal.autoledger.service.PayAccessibilityService
import com.personal.autoledger.service.PayNotificationListener

/** 权限与系统设置状态检查、跳转 */
object PermissionHelper {
    private const val TAG = "PermissionHelper"

    /** 通知使用权是否已开启 */
    fun isNotificationListenerEnabled(context: Context): Boolean {
        val expected = ComponentName(context, PayNotificationListener::class.java)
        val enabled = Settings.Secure.getString(
            context.contentResolver, "enabled_notification_listeners"
        ) ?: return false
        return enabled.split(':').any {
            val cn = ComponentName.unflattenFromString(it.trim()) ?: return@any false
            cn == expected
        }
    }

    /** 无障碍服务是否已开启 */
    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        val expected = ComponentName(context, PayAccessibilityService::class.java)
        val enabled = Settings.Secure.getString(
            context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.split(':').any {
            val cn = ComponentName.unflattenFromString(it.trim()) ?: return@any false
            cn == expected
        }
    }

    /** 是否已加入电池优化白名单 */
    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(PowerManager::class.java) ?: return false
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    /** Android 13+ 通知显示权限 */
    fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    fun openNotificationListenerSettings(context: Context) {
        startSafely(context, Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"), "通知使用权设置")
    }

    fun openAccessibilitySettings(context: Context) {
        startSafely(context, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), "无障碍设置")
    }

    fun openBatteryOptimizationSettings(context: Context) {
        startSafely(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), "电池优化设置")
    }

    /** 直接弹出系统「是否允许忽略电池优化」对话框；个别系统不支持时回退到电池优化列表页 */
    fun requestIgnoreBatteryOptimization(context: Context) {
        try {
            val intent = Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:" + context.packageName)
            )
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Log.w(TAG, "无法直接请求忽略电池优化，回退到列表页", e)
            openBatteryOptimizationSettings(context)
        }
    }

    /**
     * 打开厂商的自启动 / 后台管理页面（小米、华为、荣耀、OPPO、一加、vivo、魅族等）；
     * 当前系统没有这些页面时退回应用详情页。页面不存在会抛异常，逐个尝试即可。
     */
    fun openAutoStartSettings(context: Context) {
        for (cn in AUTO_START_COMPONENTS) {
            try {
                context.startActivity(Intent().setComponent(cn).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (e: Exception) {
                // 当前系统没有该入口，继续尝试下一个
            }
        }
        openAppDetailsSettings(context)
    }

    private val AUTO_START_COMPONENTS = listOf(
        // 小米 / 红米
        ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
        // 华为
        ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
        // 荣耀
        ComponentName("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
        // OPPO / 一加 / 真我
        ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
        ComponentName("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"),
        // vivo / iQOO
        ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
        ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
        // 魅族
        ComponentName("com.meizu.safe", "com.meizu.safe.permission.SmartBGActivity")
    )

    fun openAppDetailsSettings(context: Context) {
        startSafely(
            context,
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
            "应用详情"
        )
    }

    private fun startSafely(context: Context, intent: Intent, what: String) {
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Log.w(TAG, "无法打开$what 页面，跳转应用详情", e)
            try {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (ignored: Exception) {
                Log.w(TAG, "无法打开应用详情页面", ignored)
            }
        }
    }
}
