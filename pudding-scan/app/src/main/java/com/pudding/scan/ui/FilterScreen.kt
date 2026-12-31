package com.pudding.scan.ui

import android.graphics.Bitmap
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pudding.scan.AppViewModel
import com.pudding.scan.data.FilterType
import com.pudding.scan.image.Filters
import com.pudding.scan.image.ImageUtils
import com.pudding.scan.image.Perspective
import com.pudding.scan.ui.theme.LocalBrandColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun FilterScreen(
    vm: AppViewModel,
    onClose: () -> Unit,
    onRetake: () -> Unit,
    onDone: () -> Unit
) {
    val brand = LocalBrandColor.current
    val draft = vm.currentDraft ?: return
    val quad = vm.currentQuad
    val scope = rememberCoroutineScope()

    var warped by remember(draft) { mutableStateOf<Bitmap?>(null) }
    var preview by remember(draft) { mutableStateOf<Bitmap?>(null) }
    var thumbs by remember(draft) { mutableStateOf<Map<FilterType, Bitmap>>(emptyMap()) }
    var selected by remember(draft) { mutableStateOf(vm.repo.find(vm.sessionDocId)?.pages?.lastOrNull()?.filter ?: FilterType.ENHANCE) }
    var applyAll by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(draft, quad) {
        val src = withContext(Dispatchers.IO) { ImageUtils.decode(draft, 2000) } ?: return@LaunchedEffect
        val warpedBmp = withContext(Dispatchers.Default) {
            if (quad != null) Perspective.warp(src, quad, 2000) else src
        }
        val small = withContext(Dispatchers.Default) { ImageUtils.scaleTo(warpedBmp, 900) }
        warped = warpedBmp
        preview = small
        val map = withContext(Dispatchers.Default) {
            val thumbSrc = ImageUtils.scaleTo(warpedBmp, 150)
            FilterType.entries.associateWith { Filters.apply(thumbSrc, it) }
        }
        thumbs = map
    }

    LaunchedEffect(selected, warped) {
        val src = warped ?: return@LaunchedEffect
        val small = ImageUtils.scaleTo(src, 900)
        val filtered = withContext(Dispatchers.Default) { Filters.apply(small, selected) }
        preview = filtered
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF141414))) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Rounded.Close, "关闭", tint = Color.White)
                }
                Spacer(Modifier.weight(1f))
                Text("选择滤镜", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.weight(1f))
                Box(Modifier.clickable(onClick = onRetake).padding(horizontal = 14.dp, vertical = 12.dp)) {
                    Text("重拍", color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp)
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp)) {
                val shown = preview
                if (shown != null) {
                    Image(
                        bitmap = shown.asImageBitmap(),
                        contentDescription = "滤镜预览",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp))
                    )
                } else {
                    CircularProgressIndicator(color = brand, modifier = Modifier.align(Alignment.Center).size(30.dp))
                }
            }

            Column(
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(top = 10.dp, bottom = 10.dp)
            ) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp)
                ) {
                    items(FilterType.entries) { type ->
                        val thumb = thumbs[type]
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.width(64.dp).clickable { selected = type }
                        ) {
                            Box(
                                Modifier
                                    .size(56.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF2A2A2A))
                            ) {
                                if (thumb != null) {
                                    Image(
                                        bitmap = thumb.asImageBitmap(),
                                        contentDescription = type.label,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                                if (selected == type) {
                                    Box(
                                        Modifier.fillMaxSize().background(brand.copy(alpha = 0.15f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Rounded.Check, null, tint = brand, modifier = Modifier.size(22.dp))
                                    }
                                }
                            }
                            Spacer(Modifier.height(5.dp))
                            Text(
                                type.label,
                                color = if (selected == type) brand else Color.White.copy(alpha = 0.8f),
                                fontSize = 11.sp,
                                fontWeight = if (selected == type) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        Modifier.weight(1f).clickable { applyAll = !applyAll },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier
                                .size(18.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(if (applyAll) brand else Color.White.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            if (applyAll) Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(14.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                        Text("应用到全部", color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp)
                    }
                    PrimaryButton(
                        if (saving) "处理中…" else "完成",
                        modifier = Modifier.width(132.dp),
                        enabled = warped != null && !saving
                    ) {
                        val src = warped ?: return@PrimaryButton
                        saving = true
                        scope.launch {
                            val docId = vm.currentDocId()
                            val pageIndex = (vm.repo.find(docId)?.pages?.size ?: 0) + 1
                            val target = vm.repo.newPageFile(docId, pageIndex)
                            val rawTarget = java.io.File(
                                vm.repo.docDir(docId),
                                "raw_${pageIndex}_${System.currentTimeMillis()}.jpg"
                            )
                            runCatching {
                                withContext(Dispatchers.Default) {
                                    val filtered = Filters.apply(src, selected)
                                    ImageUtils.saveJpeg(filtered, target, 92)
                                    if (filtered !== src) filtered.recycle()
                                    ImageUtils.saveJpeg(src, rawTarget, 88)
                                }
                            }
                            vm.repo.addPage(docId, target, selected, rawTarget)
                            if (applyAll) vm.repo.updateAllPageFilters(docId, selected)
                            vm.sessionHasPages = true
                            draft.delete()
                            saving = false
                            onDone()
                        }
                    }
                }
            }
        }
    }
}
