package com.personal.autoledger

import android.app.Application
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import com.personal.autoledger.data.DbHelper
import com.personal.autoledger.data.LedgerDao
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class App : Application() {
    lateinit var db: DbHelper
        private set
    lateinit var dao: LedgerDao
        private set

    /** 所有数据库读写都在这条单线程队列上串行执行，避免并发写入冲突 */
    val io: ExecutorService = Executors.newSingleThreadExecutor()
    val main: Handler = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        instance = this
        db = DbHelper(this)
        dao = LedgerDao(db)
        com.personal.autoledger.core.Notifier.ensureChannels(this)
        installCrashRecorder()
        com.personal.autoledger.core.RunLog.info("启动", "应用启动")
    }

    /**
     * 记录未捕获异常到运行日志，便于排查崩溃原因。
     * 只记录、不吞异常，记录完成后仍交给系统默认处理器结束进程。
     */
    private fun installCrashRecorder() {
        if (crashRecorderInstalled) return
        crashRecorderInstalled = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val writer = java.io.StringWriter()
                throwable.printStackTrace(java.io.PrintWriter(writer))
                val info = thread.name + " | " + writer.toString()
                com.personal.autoledger.core.RunLog.error("崩溃", info.lineSequence().firstOrNull().orEmpty())
            } catch (ignored: Throwable) {
                // 记录失败不影响系统默认的崩溃处理
            }
            if (previous != null) {
                previous.uncaughtException(thread, throwable)
            } else {
                android.os.Process.killProcess(android.os.Process.myPid())
                kotlin.system.exitProcess(10)
            }
        }
    }

    companion object {
        lateinit var instance: App
            private set
        private var crashRecorderInstalled = false
    }
}

/** 运行状态存储：监听连接状态、最近采集时间、首次引导标记 */
object Prefs {
    private const val NAME = "autoledger_status"
    private const val KEY_LISTENER_CONNECTED = "listener_connected"
    private const val KEY_LAST_WECHAT = "last_capture_wechat"
    private const val KEY_LAST_ALIPAY = "last_capture_alipay"
    private const val KEY_FIRST_LAUNCH = "first_launch_done"
    private const val KEY_CAPTURE_ENABLED = "capture_enabled"
    private const val KEY_PAGE_CAPTURE_ENABLED = "page_capture_enabled"
    private const val KEY_ACCESSIBILITY_CONNECTED = "accessibility_connected"
    private const val KEY_ACCESSIBILITY_LOST_AT = "accessibility_lost_at"
    private const val KEY_BUDGET_CENTS = "monthly_budget_cents"

    private fun sp(): SharedPreferences = App.instance.getSharedPreferences(NAME, android.content.Context.MODE_PRIVATE)

    fun isListenerConnected(): Boolean = sp().getBoolean(KEY_LISTENER_CONNECTED, false)

    fun setListenerConnected(connected: Boolean) {
        sp().edit().putBoolean(KEY_LISTENER_CONNECTED, connected).apply()
    }

    fun lastCapture(source: String): Long = sp().getLong(
        if (source == "WECHAT") KEY_LAST_WECHAT else KEY_LAST_ALIPAY, 0L
    )

    fun recordCapture(source: String, at: Long) {
        val key = if (source == "WECHAT") KEY_LAST_WECHAT else KEY_LAST_ALIPAY
        sp().edit().putLong(key, at).apply()
    }

    fun isFirstLaunchDone(): Boolean = sp().getBoolean(KEY_FIRST_LAUNCH, false)

    fun setFirstLaunchDone() {
        sp().edit().putBoolean(KEY_FIRST_LAUNCH, true).apply()
    }

    /** 自动记账开关：关闭后不再写入新账目（通知监听服务本身保持系统授权状态） */
    fun isCaptureEnabled(): Boolean = sp().getBoolean(KEY_CAPTURE_ENABLED, true)

    fun setCaptureEnabled(enabled: Boolean) {
        sp().edit().putBoolean(KEY_CAPTURE_ENABLED, enabled).apply()
    }

    /** 页面采集开关：无障碍服务读取微信 / 支付宝页面文本补充商户信息；默认开启，关闭后只保留通知监听 */
    fun isPageCaptureEnabled(): Boolean = sp().getBoolean(KEY_PAGE_CAPTURE_ENABLED, true)

    fun setPageCaptureEnabled(enabled: Boolean) {
        sp().edit().putBoolean(KEY_PAGE_CAPTURE_ENABLED, enabled).apply()
    }

    /** 无障碍服务当前是否已连接（由服务生命周期回调维护） */
    fun isAccessibilityConnected(): Boolean = sp().getBoolean(KEY_ACCESSIBILITY_CONNECTED, false)

    fun setAccessibilityConnected(connected: Boolean) {
        sp().edit().putBoolean(KEY_ACCESSIBILITY_CONNECTED, connected).apply()
    }

    /** 上次无障碍服务被系统解绑的时间（毫秒）；0 表示从未被解绑过 */
    fun getAccessibilityLostAt(): Long = sp().getLong(KEY_ACCESSIBILITY_LOST_AT, 0L)

    fun setAccessibilityLostAt(at: Long) {
        sp().edit().putLong(KEY_ACCESSIBILITY_LOST_AT, at).apply()
    }

    /** 月度预算（分）；0 表示未设置 */
    fun getBudgetCents(): Long = sp().getLong(KEY_BUDGET_CENTS, 0L)

    fun setBudgetCents(cents: Long) {
        sp().edit().putLong(KEY_BUDGET_CENTS, cents.coerceAtLeast(0L)).apply()
    }

}
