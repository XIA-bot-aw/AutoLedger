package com.personal.autoledger.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.personal.autoledger.Prefs
import com.personal.autoledger.core.Ingestor
import com.personal.autoledger.core.RunLog
import com.personal.autoledger.parse.NotificationParsers
import com.personal.autoledger.parse.RawNotification

/**
 * 通知监听服务：处理微信、支付宝的支付通知，以及已支持银行 App 的动账通知。
 * 从通知的标题/正文/大文本中解析交易，解析不通过的通知直接忽略，不生成任何记录。
 */
class PayNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        Prefs.setListenerConnected(true)
        RunLog.info("通知", "通知监听服务已连接")
        try {
            KeepAliveService.tryStart(this)
        } catch (t: Throwable) {
            Log.w(TAG, "尝试启动前台保活服务失败，已忽略", t)
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        Prefs.setListenerConnected(false)
        RunLog.warn("通知", "通知监听服务已断开")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        try {
            if (sbn == null) return
            val pkg = sbn.packageName ?: return
            // 自己发出的记账提醒通知无需解析
            if (pkg == this.packageName) return
            // 群组汇总通知只是子通知的摘要，跳过避免重复采集
            if (sbn.notification == null) return
            val n: Notification = sbn.notification
            if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
            val extras = n.extras ?: return
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
            val postTime = if (sbn.postTime > 0L) sbn.postTime else System.currentTimeMillis()
            val raw = RawNotification(pkg, title, text, bigText, postTime)
            val obs = NotificationParsers.parse(raw)
            if (obs == null) {
                if (isRelevantPackage(pkg)) {
                    RunLog.info("通知", "已忽略 ${pkgLabel(pkg)} 通知（未识别为支付或动账消息）")
                }
                return
            }
            RunLog.info(
                "通知",
                "识别到 ${obs.source.label} ${obs.type.label} ¥${formatCents(obs.amountCents)}" +
                    (if (obs.merchant.isNotBlank()) " 商户：${obs.merchant}" else "")
            )
            Ingestor.submit(obs)
        } catch (t: Throwable) {
            RunLog.warn("通知", "通知解析异常：" + (t.message ?: t.javaClass.simpleName))
            Log.w(TAG, "通知解析异常，已忽略", t)
        }
    }

    /** 只对可能产生账目的通知写「已忽略」日志，避免其它 App 通知刷屏 */
    private fun isRelevantPackage(pkg: String): Boolean =
        pkg == NotificationParsers.PKG_WECHAT ||
            pkg == NotificationParsers.PKG_ALIPAY ||
            com.personal.autoledger.parse.BankNotificationParser.BANKS.any { pkg in it.packages }

    private fun pkgLabel(pkg: String): String = when (pkg) {
        NotificationParsers.PKG_WECHAT -> "微信"
        NotificationParsers.PKG_ALIPAY -> "支付宝"
        else -> com.personal.autoledger.parse.BankNotificationParser.BANKS.firstOrNull { pkg in it.packages }?.name ?: pkg
    }

    private fun formatCents(cents: Long): String {
        val yuan = cents / 100
        val fen = cents % 100
        return if (fen == 0L) yuan.toString() else yuan.toString() + "." + fen.toString().padStart(2, '0')
    }

    companion object {
        private const val TAG = "PayNotificationListener"
    }
}
