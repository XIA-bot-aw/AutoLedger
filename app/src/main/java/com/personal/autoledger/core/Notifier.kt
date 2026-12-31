package com.personal.autoledger.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.personal.autoledger.App
import com.personal.autoledger.Prefs
import com.personal.autoledger.R
import com.personal.autoledger.model.IngestResult
import com.personal.autoledger.model.Observation
import com.personal.autoledger.model.TxStatus
import com.personal.autoledger.parse.Money
import com.personal.autoledger.ui.MainActivity
import com.personal.autoledger.ui.PendingActivity

/** 本地通知：记账结果提示 + 前台保活常驻通知 */
object Notifier {
    const val CHANNEL_EVENTS = "ledger_events"
    const val CHANNEL_SERVICE = "ledger_service"
    const val SERVICE_NOTIFICATION_ID = 1001
    const val A11Y_LOST_NOTIFICATION_ID = 1002
    private const val EVENT_ID_OFFSET = 2000

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_EVENTS, "记账提醒", NotificationManager.IMPORTANCE_LOW).apply {
                description = "采集到交易或出现待确认记录时提示"
                setShowBadge(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_SERVICE, "后台运行", NotificationManager.IMPORTANCE_MIN).apply {
                description = "自动记账后台服务常驻通知"
                setShowBadge(false)
            }
        )
    }

    fun notifyRecord(sourceLabel: String, result: IngestResult, obs: Observation) {
        val ctx = App.instance
        if (!PermissionHelper.hasNotificationPermission(ctx)) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        ensureChannels(ctx)
        val amount = "¥" + Money.formatYuan(obs.amountCents)
        val confirmed = result.status == TxStatus.CONFIRMED
        val title = if (confirmed) "已自动记账" else "有新的待确认记录"
        val text = if (confirmed) {
            "${obs.type.label} $amount · ${result.category} · $sourceLabel"
        } else {
            "${obs.type.label} $amount（信息不完整或未匹配分类）· $sourceLabel"
        }
        val intent = if (confirmed) {
            Intent(ctx, MainActivity::class.java)
        } else {
            Intent(ctx, PendingActivity::class.java)
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(
            ctx, result.id.toInt(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(ctx, CHANNEL_EVENTS)
            .setSmallIcon(R.drawable.ic_stat_ledger)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        try {
            nm.notify(result.id.toInt() + EVENT_ID_OFFSET, notification)
        } catch (e: SecurityException) {
            // 通知权限被系统收回时静默忽略，不影响记账数据本身
        }
    }

    /** 常驻通知的正文：无障碍被系统关闭时直接反映真实状态 */
    fun serviceNotificationText(ctx: Context): String {
        val pageOn = Prefs.isPageCaptureEnabled()
        val a11yOn = PermissionHelper.isAccessibilityServiceEnabled(ctx)
        return if (pageOn && !a11yOn) {
            "页面采集已断开（无障碍被系统关闭），点此重新开启"
        } else {
            "仅本机离线采集微信支付与支付宝交易"
        }
    }

    /** 前台保活服务的常驻通知：无障碍被系统关闭时直接反映真实状态 */
    fun buildServiceNotification(ctx: Context): Notification {
        ensureChannels(ctx)
        val pi = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(ctx, CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_stat_ledger)
            .setContentTitle("自动记账运行中")
            .setContentText(serviceNotificationText(ctx))
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    /**
     * 无障碍被系统解绑时发一条提醒（点击直达无障碍设置）。
     * 系统不会允许应用自行开启无障碍，这条通知只负责让用户尽快知道并一键回到设置页。
     */
    fun notifyAccessibilityLost(ctx: Context) {
        if (!Prefs.isCaptureEnabled() || !Prefs.isPageCaptureEnabled()) return
        if (!PermissionHelper.hasNotificationPermission(ctx)) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        ensureChannels(ctx)
        val pi = PendingIntent.getActivity(
            ctx, A11Y_LOST_NOTIFICATION_ID,
            Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(ctx, CHANNEL_EVENTS)
            .setSmallIcon(R.drawable.ic_stat_ledger)
            .setContentTitle("页面采集已断开")
            .setContentText("无障碍服务被系统关闭，商户名与支付方式会缺失，点此重新开启")
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        try {
            nm.notify(A11Y_LOST_NOTIFICATION_ID, notification)
        } catch (t: Throwable) {
            // 通知权限被回收或系统限制时静默失败，不影响采集本身
        }
    }

    fun isAtLeastTiramisu(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
}
