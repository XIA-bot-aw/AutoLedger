package com.personal.autoledger.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.personal.autoledger.Prefs
import com.personal.autoledger.core.Notifier
import com.personal.autoledger.core.PermissionHelper

/**
 * 前台保活服务：在通知栏显示常驻通知，尽量降低系统回收进程的概率。
 * 注意：不同厂商 ROM 的后台策略差异很大，本服务只能提高存活概率，不能保证任何系统下永久后台运行。
 * 若通知使用权未开启，服务没有存在意义，直接退出。
 */
class KeepAliveService : Service() {
    override fun onCreate() {
        super.onCreate()
        Notifier.ensureChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val listener = PermissionHelper.isNotificationListenerEnabled(this) ||
            PermissionHelper.isAccessibilityServiceEnabled(this)
        if (!listener) {
            stopSelf()
            return START_NOT_STICKY
        }
        return try {
            val notification = Notifier.buildServiceNotification(this)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    Notifier.SERVICE_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(Notifier.SERVICE_NOTIFICATION_ID, notification)
            }
            START_STICKY
        } catch (t: Throwable) {
            // Android 12+ 后台启动前台服务可能被系统拒绝，此时安静退出，不影响通知监听服务本身
            Log.w(TAG, "启动前台服务失败，已退出", t)
            stopSelf()
            START_NOT_STICKY
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "KeepAliveService"

        /**
         * 通知监听服务被系统重新绑定后尝试拉起前台保活服务，降低进程再次被回收的概率。
         * Android 12+ 限制后台启动前台服务，被拒绝时安静忽略，不影响通知监听本身。
         */
        fun tryStart(context: Context) {
            if (!Prefs.isCaptureEnabled()) return
            if (!PermissionHelper.isNotificationListenerEnabled(context) &&
                !PermissionHelper.isAccessibilityServiceEnabled(context)
            ) return
            try {
                context.startForegroundService(Intent(context, KeepAliveService::class.java))
            } catch (t: Throwable) {
                Log.w(TAG, "尝试启动前台保活服务被系统拒绝，已忽略", t)
            }
        }
    }
}
