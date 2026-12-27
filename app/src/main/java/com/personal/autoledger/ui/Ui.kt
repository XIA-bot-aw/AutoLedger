package com.personal.autoledger.ui

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import com.personal.autoledger.R
import com.personal.autoledger.model.Categories
import com.personal.autoledger.model.TxSource

/**
 * 主题与窗口控制：
 *  - 主题模式（跟随系统 / 浅色 / 深色）保存在本地 SharedPreferences；
 *  - Activity 在 attachBaseContext 时用配置覆盖 uiMode，让 values / values-night 资源按用户选择解析；
 *  - 统一处理沉浸式状态栏 / 导航栏与系统栏图标明暗。
 */
object ThemeController {
    const val MODE_SYSTEM = 0
    const val MODE_LIGHT = 1
    const val MODE_DARK = 2

    private const val NAME = "autoledger_ui"
    private const val KEY_THEME = "theme_mode"

    fun mode(context: Context): Int =
        context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)
            .getInt(KEY_THEME, MODE_SYSTEM)

    fun setMode(context: Context, mode: Int) {
        context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE).edit()
            .putInt(KEY_THEME, mode.coerceIn(MODE_SYSTEM, MODE_DARK)).apply()
    }

    /** 在 Activity.attachBaseContext 中调用，按用户偏好覆盖深色模式 */
    fun wrap(base: Context): Context {
        val mode = mode(base)
        if (mode == MODE_SYSTEM) return base
        val config = Configuration(base.resources.configuration)
        val want = if (mode == MODE_DARK) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or want
        return base.createConfigurationContext(config)
    }

    fun isNight(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /** 在 setContentView 之前调用：内容延伸到系统栏背后，并按明暗主题设置系统栏图标颜色 */
    fun applyWindow(activity: Activity) {
        val window = activity.window
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        val light = !isNight(activity)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // JVM 单元测试（Robolectric）中窗口 Decor 尚未挂载时取不到 InsetsController，真实设备不受影响
            val bars = try {
                window.insetsController
            } catch (e: RuntimeException) {
                null
            } ?: return
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            bars.setSystemBarsAppearance(if (light) mask else 0, mask)
        } else {
            @Suppress("DEPRECATION")
            var flags = window.decorView.systemUiVisibility
            val lightFlags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            flags = if (light) flags or lightFlags else flags and lightFlags.inv()
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = flags
        }
    }
}

/** 尺寸、颜色、系统栏 inset 处理与分类视觉映射 */
object Ui {

    fun dp(context: Context, value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics)

    fun sp(context: Context, value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, context.resources.displayMetrics)

    fun withAlpha(color: Int, alpha: Float): Int {
        val a = (alpha * 255f + 0.5f).toInt().coerceIn(0, 255)
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }

    /**
     * 给视图追加系统栏内边距（保留布局里原有的 padding）。
     * 在 edge-to-edge 窗口下避免内容被状态栏 / 导航栏 / 刘海遮挡。
     */
    fun applyInsets(view: View, top: Boolean = true, bottom: Boolean = true) {
        val baseLeft = view.paddingLeft
        val baseTop = view.paddingTop
        val baseRight = view.paddingRight
        val baseBottom = view.paddingBottom
        view.setOnApplyWindowInsetsListener { v, insets ->
            val left = systemInsetLeft(insets)
            val right = systemInsetRight(insets)
            val topInset = if (top) systemInsetTop(insets) else 0
            val bottomInset = if (bottom) systemInsetBottom(insets) else 0
            v.setPadding(baseLeft + left, baseTop + topInset, baseRight + right, baseBottom + bottomInset)
            insets
        }
        view.requestApplyInsets()
    }

    private fun systemInsetTop(insets: WindowInsets): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) insets.getInsets(WindowInsets.Type.systemBars()).top
        else @Suppress("DEPRECATION") insets.systemWindowInsetTop

    private fun systemInsetBottom(insets: WindowInsets): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) insets.getInsets(WindowInsets.Type.systemBars()).bottom
        else @Suppress("DEPRECATION") insets.systemWindowInsetBottom

    private fun systemInsetLeft(insets: WindowInsets): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) insets.getInsets(WindowInsets.Type.systemBars()).left
        else @Suppress("DEPRECATION") insets.systemWindowInsetLeft

    private fun systemInsetRight(insets: WindowInsets): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) insets.getInsets(WindowInsets.Type.systemBars()).right
        else @Suppress("DEPRECATION") insets.systemWindowInsetRight
}

/** 分类与来源的统一视觉映射：头像字、颜色、图表配色 */
object CategoryStyle {
    private val CATEGORY_COLORS = intArrayOf(
        R.color.cat_1, R.color.cat_2, R.color.cat_3, R.color.cat_4, R.color.cat_5,
        R.color.cat_6, R.color.cat_7, R.color.cat_8, R.color.cat_9, R.color.cat_10
    )

    fun colorRes(category: String): Int = when (category) {
        Categories.FOOD -> R.color.cat_1
        Categories.TRAFFIC -> R.color.cat_2
        Categories.SHOPPING -> R.color.cat_3
        Categories.UTILITIES -> R.color.cat_4
        Categories.ENTERTAINMENT -> R.color.cat_5
        Categories.HEALTH -> R.color.cat_6
        Categories.HOUSING -> R.color.cat_7
        Categories.SALARY -> R.color.cat_8
        Categories.OTHER_INCOME -> R.color.cat_9
        else -> R.color.cat_10
    }

    fun color(context: Context, category: String): Int = context.getColor(colorRes(category))

    /** 分类头像里的单字标识，避免依赖大量图标资源 */
    fun glyph(category: String): String = when (category) {
        Categories.FOOD -> "餐"
        Categories.TRAFFIC -> "行"
        Categories.SHOPPING -> "购"
        Categories.UTILITIES -> "缴"
        Categories.ENTERTAINMENT -> "娱"
        Categories.HEALTH -> "医"
        Categories.HOUSING -> "住"
        Categories.SALARY -> "薪"
        Categories.OTHER_INCOME -> "入"
        else -> "其"
    }

    fun paletteColor(context: Context, index: Int): Int =
        context.getColor(CATEGORY_COLORS[index.mod(CATEGORY_COLORS.size)])

    fun sourceColorRes(source: TxSource): Int = when (source) {
        TxSource.WECHAT -> R.color.wechat
        TxSource.ALIPAY -> R.color.alipay
        TxSource.BANK -> R.color.primary
    }

    fun sourceSoftRes(source: TxSource): Int = when (source) {
        TxSource.WECHAT -> R.color.wechat_soft
        TxSource.ALIPAY -> R.color.alipay_soft
        TxSource.BANK -> R.color.primary_soft
    }

    fun sourceShort(source: TxSource): String = when (source) {
        TxSource.WECHAT -> "微信"
        TxSource.ALIPAY -> "支付宝"
        TxSource.BANK -> "银行卡"
    }
}
