package com.personal.autoledger.core

import android.content.Context
import android.util.Log
import com.personal.autoledger.Prefs

/**
 * 无障碍被系统解绑后的统一处理。
 * 系统不允许应用自行开启无障碍，所以这里只做三件事：记录断开时间、写运行日志、
 * 推一条可点击的提醒，让用户尽快知道页面采集已失效并能一键回到设置页。
 */
object AccessibilityGuard {

    private const val TAG = "AccessibilityGuard"

    /** @return 恒为 true：告诉系统「若稍后要重新绑定，请优先用本服务」 */
    fun onUnbound(context: Context?): Boolean {
        Prefs.setAccessibilityConnected(false)
        Prefs.setAccessibilityLostAt(System.currentTimeMillis())
        RunLog.warn(
            "无障碍",
            "无障碍服务被系统解绑：页面采集已停止，需要重新开启（部分系统的省电策略会反复关闭）"
        )
        if (context != null) {
            try {
                Notifier.notifyAccessibilityLost(context)
            } catch (t: Throwable) {
                Log.w(TAG, "推送无障碍断开提醒失败，已忽略", t)
            }
        }
        return true
    }
}
