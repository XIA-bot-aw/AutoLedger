package com.pudding.scan.ui

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pudding.scan.AppViewModel
import com.pudding.scan.data.FilterType
import com.pudding.scan.export.Export
import com.pudding.scan.image.Filters
import com.pudding.scan.image.ImageUtils
import com.pudding.scan.ocr.Ocr
import com.pudding.scan.ocr.OcrLine
import com.pudding.scan.ui.theme.AppBg
import com.pudding.scan.ui.theme.CardBg
import com.pudding.scan.ui.theme.LineColor
import com.pudding.scan.ui.theme.LocalBrandColor
import com.pudding.scan.ui.theme.TextHint
import com.pudding.scan.ui.theme.TextMain
import com.pudding.scan.ui.theme.TextSub
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private val toolTitles = mapOf(
    "text" to "文字提取",
    "card" to "证件扫描",
    "table" to "表格识别",
    "erase" to "试卷擦除",
    "ai_paint" to "AI 绘画",
    "repair" to "照片修复",
    "read" to "文档阅读",
    "math" to "口算批改",
    "translate" to "拍照翻译",
    "more" to "全部工具"
)

@Composable
fun ToolScreen(vm: AppViewModel, tool: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val brand = LocalBrandColor.current
    val title = toolTitles[tool] ?: "工具箱"
    val needsTwo = tool == "card"
    val unsupported = tool == "math" || tool == "translate"

    var picked by remember { mutableStateOf<List<File>>(emptyList()) }
    var resultBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var ocrText by remember { mutableStateOf("") }
    var tableRows by remember { mutableStateOf<List<List<String>>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf("") }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(2)
    ) { uris ->
        val files = uris.mapNotNull { uri ->
            runCatching {
                val f = File(context.cacheDir, "tool_${System.currentTimeMillis()}_${(0..999).random()}.jpg")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    f.outputStream().use { out -> input.copyTo(out) }
                }
                f
            }.getOrNull()
        }
        if (files.isNotEmpty()) picked = files
    }

    LaunchedEffect(picked, tool) {
        if (picked.isEmpty()) return@LaunchedEffect
        busy = true
        resultBitmap = null
        ocrText = ""
        tableRows = emptyList()
        when (tool) {
            "text", "read", "table" -> {
                val lines = mutableListOf<OcrLine>()
                val texts = StringBuilder()
                withContext(Dispatchers.Default) {
                    picked.forEach { file ->
                        val bmp = ImageUtils.decode(file, 1800)
                        if (bmp != null) {
                            runCatching { Ocr.recognize(bmp) }.getOrNull()?.let { r ->
                                lines.addAll(r.lines)
                                if (texts.isNotEmpty()) texts.append("\n")
                                texts.append(r.text)
                            }
                            bmp.recycle()
                        }
                    }
                }
                ocrText = texts.toString()
                if (tool == "table") tableRows = Ocr.toTable(lines)
            }
            "card" -> {
                resultBitmap = withContext(Dispatchers.Default) {
                    val out = File(context.cacheDir, "card_${System.currentTimeMillis()}.jpg")
                    Export.mergeToA4(context, picked, out)
                    ImageUtils.decode(out, 1600)
                }
            }
            "erase" -> {
                resultBitmap = withContext(Dispatchers.Default) {
                    ImageUtils.decode(picked.first(), 2000)?.let { Filters.apply(it, FilterType.BW) }
                }
                hint = "已抹除浅色笔迹，仅保留深色印刷内容"
            }
            "ai_paint" -> {
                resultBitmap = withContext(Dispatchers.Default) {
                    ImageUtils.decode(picked.first(), 1800)?.let { Filters.comic(it) }
                }
                hint = "本地漫画化滤镜（离线效果）"
            }
            "repair" -> {
                resultBitmap = withContext(Dispatchers.Default) {
                    ImageUtils.decode(picked.first(), 2000)?.let { Filters.apply(it, FilterType.MAGIC) }
                }
                hint = "自动白平衡 + 锐化增强"
            }
        }
        busy = false
    }

    fun saveResult() {
        val bmp = resultBitmap ?: return
        val file = File(context.cacheDir, "tool_out_${System.currentTimeMillis()}.jpg")
        ImageUtils.saveJpeg(bmp, file, 94)
        val ok = Export.saveImageToGallery(context, file, "布丁扫描_${title}_${System.currentTimeMillis()}.jpg")
        android.widget.Toast.makeText(context, if (ok) "已保存到相册" else "保存失败", android.widget.Toast.LENGTH_SHORT).show()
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
                Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                Text("本地离线处理", fontSize = 11.sp, color = TextHint)
            }
        }

        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)
        ) {
            if (unsupported) {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CardBg).padding(20.dp)
                ) {
                    Text("该功能依赖云端服务", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = TextMain)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (tool == "math") "「口算批改」需要接入题目识别与批改云端接口，复刻版本未包含，界面与入口保持一致。"
                        else "「拍照翻译」需要接入机器翻译接口，复刻版本未包含，可先用「文字提取」拿到原文再自行翻译。",
                        fontSize = 13.sp,
                        color = TextSub,
                        lineHeight = 21.sp
                    )
                    Spacer(Modifier.height(12.dp))
                    GhostButton("回到文字提取", Modifier.fillMaxWidth()) { }
                }
                return@Column
            }

            if (picked.isEmpty()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(if (needsTwo) 180.dp else 240.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(CardBg)
                        .clickable {
                            picker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier.size(56.dp).clip(RoundedCornerShape(18.dp)).background(brand.copy(alpha = 0.12f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.AddPhotoAlternate, null, tint = brand, modifier = Modifier.size(28.dp))
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            if (needsTwo) "选择身份证人像面 + 国徽面" else "从相册选择图片",
                            fontSize = 13.sp,
                            color = TextSub
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            if (needsTwo) "自动合成 A4 打印版式" else "支持 JPG / PNG",
                            fontSize = 11.sp,
                            color = TextHint
                        )
                    }
                }
            } else {
                val shown = resultBitmap
                if (shown != null) {
                    Image(
                        bitmap = shown.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(340.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White)
                    )
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        picked.forEach { file ->
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(if (needsTwo) 110.dp else 200.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(CardBg)
                            ) {
                                coil.compose.AsyncImage(
                                    model = file,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }
                }

                if (busy) {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 14.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(color = brand, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("处理中…", fontSize = 12.sp, color = TextSub)
                    }
                }

                if (hint.isNotBlank() && !busy) {
                    Text(hint, fontSize = 11.sp, color = TextHint, modifier = Modifier.padding(top = 8.dp))
                }

                if (ocrText.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))
                    SelectionContainer {
                        Text(
                            ocrText,
                            fontSize = 13.sp,
                            lineHeight = 21.sp,
                            color = TextMain,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(CardBg)
                                .padding(14.dp)
                        )
                    }
                }

                if (tableRows.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Text("识别结果（${tableRows.size} 行）", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                    Spacer(Modifier.height(8.dp))
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(CardBg)
                    ) {
                        tableRows.take(30).forEachIndexed { index, row ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .background(if (index % 2 == 0) Color.White.copy(alpha = 0.6f) else Color.Transparent)
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                row.take(4).forEach { cell ->
                                    Text(cell, fontSize = 11.sp, color = TextMain, modifier = Modifier.weight(1f))
                                }
                            }
                            if (index < tableRows.size - 1) {
                                Box(Modifier.fillMaxWidth().height(0.5.dp).background(LineColor))
                            }
                        }
                    }
                }
            }
        }

        if (picked.isNotEmpty() && !unsupported) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Color.White)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GhostButton(
                    "重选",
                    Modifier.weight(1f),
                    onClick = {
                        picked = emptyList()
                        resultBitmap = null
                        ocrText = ""
                        tableRows = emptyList()
                    }
                )
                Spacer(Modifier.width(10.dp))
                if (ocrText.isNotBlank()) {
                    GhostButton("分享文字", Modifier.weight(1f)) { Export.shareText(context, ocrText) }
                    Spacer(Modifier.width(10.dp))
                }
                if (tableRows.isNotEmpty()) {
                    GhostButton("分享 CSV", Modifier.weight(1f)) { Export.shareText(context, Ocr.toCsv(tableRows)) }
                    Spacer(Modifier.width(10.dp))
                }
                if (resultBitmap != null) {
                    Box(
                        Modifier
                            .weight(1.2f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(brand)
                            .clickable { saveResult() },
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Download, null, tint = Color.White, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("保存", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                if (resultBitmap == null && ocrText.isBlank() && tableRows.isEmpty()) {
                    Text("等待处理…", fontSize = 12.sp, color = TextHint)
                }
            }
        }
    }
}
