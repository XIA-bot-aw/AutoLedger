package com.pudding.scan.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pudding.scan.AppViewModel
import com.pudding.scan.export.Export
import com.pudding.scan.image.ImageUtils
import com.pudding.scan.ocr.Ocr
import com.pudding.scan.ui.theme.AppBg
import com.pudding.scan.ui.theme.LocalBrandColor
import com.pudding.scan.ui.theme.TextHint
import com.pudding.scan.ui.theme.TextMain
import com.pudding.scan.ui.theme.TextSub
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun OcrScreen(vm: AppViewModel, docId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val brand = LocalBrandColor.current
    val clipboard = LocalClipboardManager.current
    val docs by vm.docs.collectAsState()
    val doc = docs.firstOrNull { it.id == docId }
    var text by remember { mutableStateOf(doc?.ocrText ?: "") }
    var running by remember { mutableStateOf(doc?.ocrText.isNullOrBlank()) }
    var progress by remember { mutableIntStateOf(0) }
    var total by remember { mutableIntStateOf(doc?.pageCount ?: 0) }

    LaunchedEffect(docId, doc?.id, doc?.pageCount) {
        if (!text.isNullOrBlank() || doc == null) {
            running = false
            return@LaunchedEffect
        }
        running = true
        total = doc.pageCount
        val builder = StringBuilder()
        doc.pages.forEachIndexed { index, page ->
            progress = index + 1
            val result = withContext(Dispatchers.Default) {
                runCatching {
                    val bmp = ImageUtils.decode(page.file, 1600)
                    if (bmp == null) "" else {
                        val r = Ocr.recognize(bmp)
                        bmp.recycle()
                        r.text
                    }
                }.getOrDefault("")
            }
            if (result.isNotBlank()) {
                if (builder.isNotEmpty()) builder.append("\n\n")
                builder.append("—— 第 ${index + 1} 页 ——\n").append(result)
            }
        }
        text = builder.toString()
        if (text.isNotBlank()) vm.repo.saveOcrText(docId, text)
        running = false
    }

    Column(Modifier.fillMaxSize().background(AppBg)) {
        Row(
            Modifier.fillMaxWidth().background(Color.White).padding(top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回", tint = TextMain)
            }
            Column(Modifier.weight(1f)) {
                Text("文字提取", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                Text("${doc?.pageCount ?: 0} 页 · 离线中文识别", fontSize = 11.sp, color = TextHint)
            }
            IconButton(onClick = { clipboard.setText(AnnotatedString(text)) }) {
                Icon(Icons.Rounded.ContentCopy, "复制", tint = TextSub)
            }
            IconButton(onClick = { Export.shareText(context, text) }) {
                Icon(Icons.Rounded.Share, "分享", tint = TextSub)
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (running) {
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator(color = brand, modifier = Modifier.size(30.dp))
                    Spacer(Modifier.height(12.dp))
                    Text("正在识别 $progress / $total", fontSize = 13.sp, color = TextSub)
                }
            } else if (text.isBlank()) {
                EmptyView("未识别到文字", "请返回重新拍摄，尽量保证光线充足、文字清晰")
            } else {
                SelectionContainer {
                    Text(
                        text,
                        fontSize = 14.sp,
                        color = TextMain,
                        lineHeight = 22.sp,
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(18.dp)
                    )
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().background(Color.White).navigationBarsPadding().padding(16.dp)
        ) {
            GhostButton("复制文字", Modifier.weight(1f), onClick = { clipboard.setText(AnnotatedString(text)) })
            Spacer(Modifier.size(12.dp))
            GhostButton("分享", Modifier.weight(1f)) { Export.shareText(context, text) }
            Spacer(Modifier.size(12.dp))
            GhostButton("保存到文档", Modifier.weight(1.4f)) {
                vm.repo.saveOcrText(docId, text)
                android.widget.Toast.makeText(context, "已保存", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }
}
