package com.personal.autoledger.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.personal.autoledger.App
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

    /** 前台保活服务的常驻通知 */
    fun buildServiceNotification(ctx: Context): Notification {
        ensureChannels(ctx)
        val pi = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(ctx, CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_stat_ledger)
            .setContentTitle("自动记账运行中")
            .setContentText("仅本机离线采集微信支付与支付宝交易")
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    fun isAtLeastTiramisu(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
}
