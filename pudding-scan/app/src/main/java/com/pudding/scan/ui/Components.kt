package com.pudding.scan.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pudding.scan.ui.theme.LineColor
import com.pudding.scan.ui.theme.LocalBrandColor
import com.pudding.scan.ui.theme.TextHint
import com.pudding.scan.ui.theme.TextMain
import com.pudding.scan.ui.theme.TextSub

@Composable
fun BrandGradient(): Brush {
    val brand = LocalBrandColor.current
    return Brush.linearGradient(listOf(brand, brand.copy(alpha = 0.78f)))
}

@Composable
fun TopBar(
    title: String,
    onBack: (() -> Unit)? = null,
    background: Color = Color.White,
    titleColor: Color = TextMain,
    actions: @Composable RowScope.() -> Unit = {}
) {
    Column(Modifier.fillMaxWidth().background(background).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = titleColor)
                }
            } else {
                Spacer(Modifier.size(12.dp))
            }
            Text(
                title,
                modifier = Modifier.weight(1f),
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = titleColor
            )
            actions()
            Spacer(Modifier.size(6.dp))
        }
    }
}

@Composable
fun PrimaryButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val brand = LocalBrandColor.current
    Box(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (enabled) brand else brand.copy(alpha = 0.4f))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun GhostButton(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = TextMain,
    background: Color = Color(0xFFF2F2F3),
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .height(40.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(background)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = color, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun SectionHeader(title: String, trailing: String? = null, onTrailing: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = TextMain, modifier = Modifier.weight(1f))
        if (trailing != null) {
            Text(
                trailing,
                fontSize = 12.sp,
                color = TextSub,
                modifier = Modifier.clickable(enabled = onTrailing != null) { onTrailing?.invoke() }
            )
        }
    }
}

@Composable
fun EmptyView(text: String, hint: String? = null) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 80.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("🗂", fontSize = 44.sp)
        Spacer(Modifier.height(12.dp))
        Text(text, color = TextSub, fontSize = 14.sp)
        if (hint != null) {
            Spacer(Modifier.height(6.dp))
            Text(hint, color = TextHint, fontSize = 12.sp, textAlign = TextAlign.Center)
        }
    }
}

data class NavItem(val label: String, val icon: ImageVector)

@Composable
fun BottomNav(current: Int, onSelect: (Int) -> Unit) {
    val items = listOf(
        NavItem("首页", Icons.Rounded.Home),
        NavItem("文件", Icons.Rounded.FolderOpen),
        NavItem("我的", Icons.Rounded.Person)
    )
    val brand = LocalBrandColor.current
    Column(Modifier.fillMaxWidth().background(Color.White)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(LineColor.copy(alpha = 0.6f)))
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            items.forEachIndexed { index, item ->
                Column(
                    Modifier.weight(1f).clickable { onSelect(index) },
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        item.icon,
                        contentDescription = item.label,
                        tint = if (index == current) brand else TextHint,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        item.label,
                        fontSize = 10.sp,
                        color = if (index == current) brand else TextHint,
                        fontWeight = if (index == current) FontWeight.SemiBold else FontWeight.Normal
                    )
                }
            }
        }
    }
}
