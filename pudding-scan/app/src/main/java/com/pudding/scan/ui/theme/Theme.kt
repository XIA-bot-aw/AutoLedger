package com.pudding.scan.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

/** 布丁扫描品牌色板，对应 APK 内 theme_0 ~ theme_3 */
enum class BrandTheme(val label: String, val color: Color) {
    Amber("布丁黄", Color(0xFFFABB06)),
    Orange("活力橙", Color(0xFFFD5F10)),
    Teal("薄荷绿", Color(0xFF19CDBD)),
    Blue("科技蓝", Color(0xFF415FFF)),
}

val LocalBrandColor = staticCompositionLocalOf { BrandTheme.Amber.color }

val AppBg = Color(0xFFF5F5F6)
val CardBg = Color.White
val TextMain = Color(0xFF333333)
val TextSub = Color(0xFF9A9A9A)
val TextHint = Color(0xFFB2B2B2)
val LineColor = Color(0xFFDFE0E8)

private val PuddingTypography = Typography(
    titleLarge = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, color = TextMain),
    titleMedium = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = TextMain),
    bodyLarge = TextStyle(fontSize = 15.sp, color = TextMain),
    bodyMedium = TextStyle(fontSize = 13.sp, color = TextMain),
    labelSmall = TextStyle(fontSize = 11.sp, color = TextHint),
)

@Composable
fun PuddingTheme(brand: BrandTheme = BrandTheme.Amber, content: @Composable () -> Unit) {
    val scheme = lightColorScheme(
        primary = brand.color,
        onPrimary = Color.White,
        secondary = brand.color,
        background = AppBg,
        onBackground = TextMain,
        surface = CardBg,
        onSurface = TextMain,
        surfaceVariant = Color(0xFFEFF0F2),
    )
    val view = LocalView.current
    if (!view.isInEditMode) {
        val window = (view.context as? Activity)?.window
        if (window != null) {
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = true
        }
    }
    CompositionLocalProvider(LocalBrandColor provides brand.color) {
        MaterialTheme(
            colorScheme = scheme,
            typography = PuddingTypography,
            content = content
        )
    }
}
