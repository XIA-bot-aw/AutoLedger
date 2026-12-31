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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.Calculate
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Healing
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material.icons.rounded.TextSnippet
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush as GradientBrush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pudding.scan.ui.theme.LocalBrandColor
import com.pudding.scan.ui.theme.TextHint
import com.pudding.scan.ui.theme.TextMain
import com.pudding.scan.ui.theme.TextSub

private data class FeatureCard(
    val id: String,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val tint: Color
)

private data class ToolItem(val id: String, val label: String, val icon: ImageVector, val tint: Color)

@Composable
fun HomeScreen(
    onScan: () -> Unit,
    onTool: (String) -> Unit,
    onOpenDoc: () -> Unit
) {
    val brand = LocalBrandColor.current
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            Header(brand)
            Banner(brand, onScan)
            Spacer(Modifier.height(16.dp))

            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FeatureTile(
                    FeatureCard("doc", "文档扫描", "文档、发票、合同扫描", Icons.Rounded.DocumentScanner, brand),
                    Modifier.weight(1f)
                ) { onScan() }
                FeatureTile(
                    FeatureCard("text", "文字提取", "书刊、截图提取文字", Icons.Rounded.TextSnippet, Color(0xFF5B8DEF)),
                    Modifier.weight(1f)
                ) { onTool("text") }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FeatureTile(
                    FeatureCard("card", "证件扫描", "身份证、户口本电子版生成", Icons.Rounded.Badge, Color(0xFF19CDBD)),
                    Modifier.weight(1f)
                ) { onTool("card") }
                FeatureTile(
                    FeatureCard("table", "表格识别", "课程表、清单表转Excel", Icons.Rounded.TableChart, Color(0xFFFD5F10)),
                    Modifier.weight(1f)
                ) { onTool("table") }
            }

            Spacer(Modifier.height(10.dp))
            SectionHeader("AI 工具箱", "更多 ›") { onTool("more") }
            ToolGrid(brand, onTool)
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun Header(brand: Color) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(34.dp).clip(RoundedCornerShape(10.dp))
                .background(GradientBrush.linearGradient(listOf(brand, brand.copy(alpha = 0.7f)))),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.DocumentScanner, null, tint = Color.White, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.size(10.dp))
        Text("布丁扫描", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = TextMain)
        Spacer(Modifier.weight(1f))
        Box(
            Modifier.size(34.dp).clip(CircleShape).background(Color.White),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.Image, "相册", tint = TextSub, modifier = Modifier.size(19.dp))
        }
    }
}

@Composable
private fun Banner(brand: Color, onScan: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .height(150.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(GradientBrush.linearGradient(listOf(brand, brand.copy(alpha = 0.72f))))
            .clickable(onClick = onScan)
    ) {
        Column(Modifier.padding(start = 22.dp, top = 26.dp)) {
            Text("高清扫描", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Text("从现在开始", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Spacer(Modifier.height(8.dp))
            Text("文档 / 证件 / 表格 一键电子化", fontSize = 12.sp, color = Color.White.copy(alpha = 0.9f))
        }
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(18.dp)
                .size(66.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.22f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.WbSunny, null, tint = Color.White, modifier = Modifier.size(32.dp))
        }
        // 装饰小圆点
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(top = 22.dp, end = 30.dp)
                .size(14.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.3f))
        )
    }
}

@Composable
private fun FeatureTile(card: FeatureCard, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .height(124.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Color.White)
            .clickable(onClick = onClick)
            .padding(14.dp)
    ) {
        Column {
            Text(card.title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TextMain)
            Spacer(Modifier.height(4.dp))
            Text(card.subtitle, fontSize = 10.sp, color = TextHint, lineHeight = 14.sp)
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(11.dp))
                    .background(card.tint.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(card.icon, null, tint = card.tint, modifier = Modifier.size(20.dp))
            }
        }
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .size(20.dp)
                .clip(CircleShape)
                .background(card.tint.copy(alpha = 0.10f))
        )
    }
}

@Composable
private fun ToolGrid(brand: Color, onTool: (String) -> Unit) {
    val tools = listOf(
        ToolItem("ai_paint", "AI绘画", Icons.Rounded.Brush, Color(0xFFFD5F10)),
        ToolItem("read", "文档阅读", Icons.Rounded.MenuBook, Color(0xFF5B8DEF)),
        ToolItem("erase", "试卷擦除", Icons.Rounded.AutoFixHigh, Color(0xFF19CDBD)),
        ToolItem("math", "口算批改", Icons.Rounded.Calculate, Color(0xFF9B6BFF)),
        ToolItem("translate", "拍照翻译", Icons.Rounded.Translate, Color(0xFFFABB06)),
        ToolItem("repair", "照片修复", Icons.Rounded.Healing, Color(0xFF3BC46B))
    )
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Color.White)
            .padding(vertical = 14.dp)
    ) {
        tools.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { tool ->
                    Column(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onTool(tool.id) }
                            .padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            Modifier.size(46.dp).clip(RoundedCornerShape(16.dp))
                                .background(tool.tint.copy(alpha = 0.12f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(tool.icon, null, tint = tool.tint, modifier = Modifier.size(24.dp))
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(tool.label, fontSize = 12.sp, color = TextMain)
                    }
                }
            }
        }
    }
}
