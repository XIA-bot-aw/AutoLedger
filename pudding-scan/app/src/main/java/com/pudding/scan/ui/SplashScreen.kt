package com.pudding.scan.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.Calculate
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Healing
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material.icons.rounded.TextSnippet
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush as GradientBrush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pudding.scan.ui.theme.AppBg
import com.pudding.scan.ui.theme.LocalBrandColor
import com.pudding.scan.ui.theme.TextHint
import com.pudding.scan.ui.theme.TextMain
import com.pudding.scan.ui.theme.TextSub
import kotlinx.coroutines.delay

@Composable
fun SplashScreen(onFinish: () -> Unit) {
    val brand = LocalBrandColor.current
    LaunchedEffect(Unit) {
        delay(1300)
        onFinish()
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(GradientBrush.verticalGradient(listOf(Color.White, brand.copy(alpha = 0.22f))))
            .clickable { onFinish() }
    ) {
        Column(
            Modifier.align(Alignment.Center).padding(bottom = 60.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                Modifier
                    .size(96.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(GradientBrush.linearGradient(listOf(brand, brand.copy(alpha = 0.72f)))),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Rounded.DocumentScanner,
                    null,
                    tint = Color.White,
                    modifier = Modifier.size(48.dp)
                )
            }
            Spacer(Modifier.height(20.dp))
            Text("布丁扫描", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = TextMain)
            Spacer(Modifier.height(8.dp))
            Text("高清扫描\n从现在开始", fontSize = 14.sp, color = TextSub, lineHeight = 22.sp)
        }
        Text(
            "本地离线 · 无广告",
            fontSize = 11.sp,
            color = TextHint,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 42.dp)
        )
    }
}

@Composable
fun MoreToolsScreen(onBack: () -> Unit, onTool: (String) -> Unit) {
    val brand = LocalBrandColor.current
    val tools = listOf(
        Triple("text", "文字提取", Icons.Rounded.TextSnippet),
        Triple("card", "证件扫描", Icons.Rounded.DocumentScanner),
        Triple("table", "表格识别", Icons.Rounded.TableChart),
        Triple("erase", "试卷擦除", Icons.Rounded.AutoFixHigh),
        Triple("ai_paint", "AI 绘画", Icons.Rounded.Brush),
        Triple("repair", "照片修复", Icons.Rounded.Healing),
        Triple("read", "文档阅读", Icons.Rounded.MenuBook),
        Triple("math", "口算批改", Icons.Rounded.Calculate),
        Triple("translate", "拍照翻译", Icons.Rounded.Translate)
    )
    Column(Modifier.fillMaxSize().background(AppBg)) {
        TopBar("全部工具", onBack = onBack)
        Column(Modifier.padding(16.dp)) {
            tools.chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { (id, label, icon) ->
                        Column(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.White)
                                .clickable { onTool(id) }
                                .padding(vertical = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                Modifier.size(44.dp).clip(RoundedCornerShape(14.dp))
                                    .background(brand.copy(alpha = 0.12f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(icon, null, tint = brand, modifier = Modifier.size(22.dp))
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(label, fontSize = 11.sp, color = TextMain)
                        }
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }
}
