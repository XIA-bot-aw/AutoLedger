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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.pudding.scan.AppViewModel
import com.pudding.scan.data.ScanDoc
import com.pudding.scan.export.Export
import com.pudding.scan.ui.theme.LocalBrandColor
import com.pudding.scan.ui.theme.TextHint
import com.pudding.scan.ui.theme.TextMain
import com.pudding.scan.ui.theme.TextSub
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun FilesScreen(vm: AppViewModel, onOpen: (String) -> Unit, onScan: () -> Unit) {
    val docs by vm.docs.collectAsState()
    val brand = LocalBrandColor.current
    var deleteTarget by remember { mutableStateOf<ScanDoc?>(null) }

    Column(Modifier.fillMaxSize().background(com.pudding.scan.ui.theme.AppBg)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("我的文件", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextMain)
                Text("${docs.size} 个文档", fontSize = 11.sp, color = TextHint)
            }
            Box(
                Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(brand)
                    .clickable(onClick = onScan),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.Add, "新建扫描", tint = Color.White, modifier = Modifier.size(20.dp))
            }
        }

        if (docs.isEmpty()) {
            EmptyView("还没有扫描文档", "点击右上角 + 开始第一次扫描")
        } else {
            LazyColumn(
                Modifier.weight(1f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(docs, key = { it.id }) { doc ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White)
                            .clickable { onOpen(doc.id) }
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier
                                .size(56.dp, 72.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFFF2F2F3))
                        ) {
                            if (doc.cover != null) {
                                AsyncImage(
                                    model = doc.cover,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(
                                    Icons.Rounded.Description,
                                    null,
                                    tint = TextHint,
                                    modifier = Modifier.align(Alignment.Center)
                                )
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(doc.name, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextMain, maxLines = 1)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "${doc.pageCount} 页 · " + SimpleDateFormat("MM/dd HH:mm", Locale.CHINA).format(Date(doc.createdAt)),
                                fontSize = 11.sp,
                                color = TextHint
                            )
                            if (doc.ocrText.isNotBlank()) {
                                Text("已提取文字", fontSize = 10.sp, color = brand)
                            }
                        }
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { deleteTarget = doc },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.Delete, "删除", tint = TextSub, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                item { Spacer(Modifier.height(12.dp)) }
            }
        }
    }

    val target = deleteTarget
    if (target != null) {
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除文档") },
            text = { Text("确定删除「${target.name}」吗？删除后无法恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    vm.repo.deleteDoc(target.id)
                    deleteTarget = null
                }) { Text("删除", color = Color(0xFFE0453B)) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("取消") } }
        )
    }
}

@Composable
fun MineScreen(vm: AppViewModel) {
    val brand = LocalBrandColor.current
    var about by remember { mutableStateOf(false) }
    var privacy by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .background(com.pudding.scan.ui.theme.AppBg)
            .verticalScroll(rememberScrollState())
    ) {
        Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(brand),
                contentAlignment = Alignment.Center
            ) {
                Text("布", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(12.dp))
            Column {
                Text("布丁扫描", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = TextMain)
                Text("本地离线版 · v1.0.0", fontSize = 11.sp, color = TextHint)
            }
        }

        Text(
            "主题色",
            fontSize = 13.sp,
            color = TextHint,
            modifier = Modifier.padding(start = 20.dp, bottom = 10.dp)
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            com.pudding.scan.ui.theme.BrandTheme.entries.forEach { theme ->
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.clickable { vm.brand = theme }
                ) {
                    Box(
                        Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(theme.color),
                        contentAlignment = Alignment.Center
                    ) {
                        if (vm.brand == theme) {
                            Text("✓", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(theme.label, fontSize = 10.sp, color = TextSub)
                }
            }
        }

        Spacer(Modifier.height(18.dp))
        Column(
            Modifier
                .padding(horizontal = 16.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Color.White)
        ) {
            MineRow("关于布丁扫描") { about = true }
            MineRow("安全与隐私") { privacy = true }
            MineRow("存储位置", "应用私有目录 / 相册") {}
            MineRow("版本", "1.0.0") {}
        }

        Spacer(Modifier.height(16.dp))
        Text(
            "本应用为「布丁扫描」的界面与交互复刻练习作品，\n扫描、滤镜、OCR、PDF 导出均在本地离线完成。",
            fontSize = 11.sp,
            color = TextHint,
            lineHeight = 18.sp,
            modifier = Modifier.padding(horizontal = 24.dp)
        )
        Spacer(Modifier.height(24.dp))
    }

    if (about) {
        AlertDialog(
            onDismissRequest = { about = false },
            title = { Text("关于") },
            text = {
                Text(
                    "布丁扫描（复刻版）\n\n" +
                        "· 相机拍摄 / 相册导入\n" +
                        "· 自动边界识别 + 四点透视矫正\n" +
                        "· 7 种扫描滤镜\n" +
                        "· 离线中文 OCR 文字提取\n" +
                        "· PDF / 长图 / 图片 / 文字导出\n" +
                        "· 证件扫描、表格识别、试卷擦除等工具",
                    fontSize = 13.sp,
                    lineHeight = 20.sp
                )
            },
            confirmButton = { TextButton(onClick = { about = false }) { Text("好") } }
        )
    }
    if (privacy) {
        AlertDialog(
            onDismissRequest = { privacy = false },
            title = { Text("安全与隐私") },
            text = {
                Text(
                    "所有扫描件存储在本机应用私有目录，不会上传服务器；" +
                        "文字识别使用 ML Kit 离线模型；导出的 PDF 与图片写入系统下载目录/相册，" +
                        "可通过系统分享面板发送给其他应用。",
                    fontSize = 13.sp,
                    lineHeight = 20.sp
                )
            },
            confirmButton = { TextButton(onClick = { privacy = false }) { Text("好") } }
        )
    }
}

@Composable
private fun MineRow(title: String, value: String? = null, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, fontSize = 14.sp, color = TextMain, modifier = Modifier.weight(1f))
        if (value != null) Text(value, fontSize = 12.sp, color = TextHint)
        Text(" ›", fontSize = 14.sp, color = TextHint)
    }
}
