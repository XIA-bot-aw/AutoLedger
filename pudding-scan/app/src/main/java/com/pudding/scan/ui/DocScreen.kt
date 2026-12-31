package com.pudding.scan.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.TextSnippet
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.pudding.scan.AppViewModel
import com.pudding.scan.data.FilterType
import com.pudding.scan.data.ScanPage
import com.pudding.scan.export.Export
import com.pudding.scan.image.Filters
import com.pudding.scan.image.ImageUtils
import com.pudding.scan.ui.theme.LineColor
import com.pudding.scan.ui.theme.LocalBrandColor
import com.pudding.scan.ui.theme.TextHint
import com.pudding.scan.ui.theme.TextMain
import com.pudding.scan.ui.theme.TextSub
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun DocScreen(
    vm: AppViewModel,
    docId: String,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onOcr: () -> Unit
) {
    val context = LocalContext.current
    val brand = LocalBrandColor.current
    val docs by vm.docs.collectAsState()
    val doc = docs.firstOrNull { it.id == docId }
    val scope = rememberCoroutineScope()

    var showExport by remember { mutableStateOf(false) }
    var previewPage by remember { mutableStateOf<ScanPage?>(null) }
    var renameDialog by remember { mutableStateOf(false) }
    var actionPage by remember { mutableStateOf<ScanPage?>(null) }
    var exporting by remember { mutableStateOf("") }

    if (doc == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("文档不存在", color = TextSub)
        }
        return
    }

    Column(Modifier.fillMaxSize().background(com.pudding.scan.ui.theme.AppBg)) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(Color.White)
                .padding(top = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回", tint = TextMain)
            }
            Column(Modifier.weight(1f)) {
                Text(doc.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain, maxLines = 1)
                Text(
                    "共 ${doc.pageCount} 页 · " + SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.CHINA).format(Date(doc.createdAt)),
                    fontSize = 11.sp,
                    color = TextHint
                )
            }
            IconButton(onClick = onOcr) {
                Icon(Icons.Rounded.TextSnippet, "文字提取", tint = TextSub)
            }
            IconButton(onClick = { showExport = true }) {
                Icon(Icons.Rounded.MoreHoriz, "更多", tint = TextSub)
            }
        }

        if (doc.pages.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                EmptyView("还没有页面", "点击下方「继续添加」开始扫描")
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.weight(1f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                itemsIndexed(doc.pages) { index, page ->
                    Box(
                        Modifier
                            .aspectRatio(0.75f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White)
                            .combinedClickable(
                                onClick = { previewPage = page },
                                onLongClick = { actionPage = page }
                            )
                    ) {
                        AsyncImage(
                            model = page.file,
                            contentDescription = "第 ${index + 1} 页",
                            contentScale = ContentScale.FillHeight,
                            modifier = Modifier.fillMaxSize()
                        )
                        Box(
                            Modifier
                                .align(Alignment.BottomStart)
                                .padding(5.dp)
                                .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 6.dp, vertical = 1.dp)
                        ) {
                            Text("${index + 1}", color = Color.White, fontSize = 10.sp)
                        }
                        Box(
                            Modifier
                                .align(Alignment.TopEnd)
                                .padding(5.dp)
                                .background(brand.copy(alpha = 0.9f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        ) {
                            Text(page.filter.label, color = Color.White, fontSize = 9.sp)
                        }
                    }
                }
            }
        }

        // 底部操作
        Column(
            Modifier
                .fillMaxWidth()
                .background(Color.White)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(
                    Modifier
                        .weight(1f)
                        .height(46.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFFF2F2F3))
                        .clickable(onClick = onOcr),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text("文字提取", fontSize = 13.sp, color = TextMain, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.width(10.dp))
                Column(
                    Modifier
                        .weight(1f)
                        .height(46.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFFF2F2F3))
                        .clickable { showExport = true },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text("导出文档", fontSize = 13.sp, color = TextMain, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.width(10.dp))
                Box(
                    Modifier
                        .weight(1.2f)
                        .height(46.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(brand)
                        .clickable(onClick = onAdd),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Add, null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Text("继续添加", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }

    // 页面长按菜单
    val page = actionPage
    if (page != null) {
        AlertDialog(
            onDismissRequest = { actionPage = null },
            title = { Text("页面操作", fontSize = 16.sp) },
            text = {
                Column {
                    MenuRow("预览") { actionPage = null; previewPage = page }
                    MenuRow("修改滤镜") {
                        actionPage = null
                        scope.launch {
                            val raw = page.rawFile
                            if (raw != null && raw.exists()) {
                                val nextFilter = run {
                                    val idx = FilterType.entries.indexOf(page.filter)
                                    FilterType.entries[(idx + 1) % FilterType.entries.size]
                                }
                                val target = File(page.file.parentFile, "page_${System.currentTimeMillis()}.jpg")
                                withContext(Dispatchers.Default) {
                                    val bmp = ImageUtils.decode(raw, 2200)
                                    if (bmp != null) {
                                        val filtered = Filters.apply(bmp, nextFilter)
                                        ImageUtils.saveJpeg(filtered, target, 92)
                                    }
                                }
                                vm.repo.replacePageFile(docId, page.id, nextFilter, target)
                                page.file.delete()
                            }
                        }
                    }
                    MenuRow("上移") {
                        actionPage = null
                        val idx = doc.pages.indexOfFirst { it.id == page.id }
                        if (idx > 0) vm.repo.movePage(docId, idx, idx - 1)
                    }
                    MenuRow("下移") {
                        actionPage = null
                        val idx = doc.pages.indexOfFirst { it.id == page.id }
                        if (idx >= 0 && idx < doc.pages.size - 1) vm.repo.movePage(docId, idx, idx + 1)
                    }
                    MenuRow("删除", danger = true) {
                        actionPage = null
                        vm.repo.removePage(docId, page.id)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { actionPage = null }) { Text("关闭") } }
        )
    }

    // 单页预览
    val shown = previewPage
    if (shown != null) {
        androidx.compose.ui.window.Dialog(onDismissRequest = { previewPage = null }) {
            Column(
                Modifier
                    .fillMaxSize()
                    .background(Color(0xEE000000))
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { previewPage = null }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "关闭", tint = Color.White)
                    }
                    Text(
                        "第 ${doc.pages.indexOfFirst { it.id == shown.id } + 1} 页",
                        color = Color.White,
                        fontSize = 14.sp
                    )
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = {
                        val f = shown.file
                        val target = File(context.cacheDir, "share_${System.currentTimeMillis()}.jpg")
                        f.copyTo(target, overwrite = true)
                        Export.shareFile(context, target, "image/jpeg")
                    }) {
                        Icon(Icons.Rounded.FileDownload, "分享", tint = Color.White)
                    }
                }
                AsyncImage(
                    model = shown.file,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.weight(1f).fillMaxWidth()
                )
            }
        }
    }

    // 重命名
    if (renameDialog) {
        var name by remember { mutableStateOf(doc.name) }
        AlertDialog(
            onDismissRequest = { renameDialog = false },
            title = { Text("重命名文档") },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    if (name.isNotBlank()) vm.repo.rename(docId, name.trim())
                    renameDialog = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { renameDialog = false }) { Text("取消") } }
        )
    }

    if (showExport) {
        ModalBottomSheet(onDismissRequest = { showExport = false }) {
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 30.dp)) {
                Text("导出文档", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = TextMain)
                Spacer(Modifier.height(4.dp))
                Text("共 ${doc.pageCount} 页", fontSize = 12.sp, color = TextHint)
                Spacer(Modifier.height(14.dp))
                ExportRow(Icons.Rounded.PictureAsPdf, "PDF 导出", "生成 A4 尺寸 PDF，可直接打印或分享") {
                    showExport = false
                    exporting = "正在生成 PDF…"
                    scope.launch {
                        val out = File(context.cacheDir, "${doc.name}.pdf")
                        withContext(Dispatchers.IO) {
                            Export.exportPdf(context, doc.pages.map { it.file }, out)
                        }
                        Export.savePdfToDownloads(context, out, "${doc.name}.pdf")
                        exporting = ""
                        android.widget.Toast.makeText(context, "PDF 已保存到下载目录", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
                ExportRow(Icons.Rounded.FileDownload, "图片导出", "逐页保存为 JPG 到相册") {
                    showExport = false
                    exporting = "正在保存图片…"
                    scope.launch {
                        var count = 0
                        withContext(Dispatchers.IO) {
                            doc.pages.forEachIndexed { index, p ->
                                val ok = Export.saveImageToGallery(context, p.file, "${doc.name}_${index + 1}.jpg")
                                if (ok) count++
                            }
                        }
                        exporting = ""
                        android.widget.Toast.makeText(context, "已保存 $count 张图片", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
                ExportRow(Icons.Rounded.DocumentScanner, "长图导出", "所有页面拼成一张长图") {
                    showExport = false
                    exporting = "正在生成长图…"
                    scope.launch {
                        val out = File(context.cacheDir, "${doc.name}_long.jpg")
                        withContext(Dispatchers.IO) {
                            Export.exportLongImage(doc.pages.map { it.file }, out)
                        }
                        Export.saveImageToGallery(context, out, "${doc.name}_长图.jpg")
                        exporting = ""
                        android.widget.Toast.makeText(context, "长图已保存到相册", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
                ExportRow(Icons.Rounded.TextSnippet, "文字导出", "识别全部页面文字并分享") {
                    showExport = false
                    onOcr()
                }
                ExportRow(Icons.Rounded.Tune, "重命名 / 删除", "管理当前文档") {
                    showExport = false
                    renameDialog = true
                }
                Spacer(Modifier.height(8.dp))
                TextButton(
                    onClick = {
                        showExport = false
                        vm.repo.deleteDoc(docId)
                        onBack()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("删除文档", color = Color(0xFFE0453B), fontSize = 14.sp)
                }
            }
        }
    }

    if (exporting.isNotEmpty()) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.25f)), contentAlignment = Alignment.Center) {
            Column(
                Modifier.background(Color.White, RoundedCornerShape(14.dp)).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                androidx.compose.material3.CircularProgressIndicator(color = brand, modifier = Modifier.size(26.dp))
                Spacer(Modifier.height(10.dp))
                Text(exporting, fontSize = 13.sp, color = TextSub)
            }
        }
    }
}

@Composable
private fun MenuRow(text: String, danger: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text, color = if (danger) Color(0xFFE0453B) else TextMain, fontSize = 14.sp)
    }
}

@Composable
private fun ExportRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    val brand = LocalBrandColor.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(brand.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, tint = brand, modifier = Modifier.size(21.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, color = TextMain, fontWeight = FontWeight.Medium)
            Text(subtitle, fontSize = 11.sp, color = TextHint)
        }
    }
}
