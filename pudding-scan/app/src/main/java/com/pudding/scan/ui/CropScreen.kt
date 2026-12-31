package com.pudding.scan.ui

import android.graphics.Bitmap
import android.graphics.PointF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixNormal
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.RotateLeft
import androidx.compose.material.icons.rounded.RotateRight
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pudding.scan.AppViewModel
import com.pudding.scan.image.EdgeDetector
import com.pudding.scan.image.ImageUtils
import com.pudding.scan.image.Quad
import com.pudding.scan.ui.theme.LocalBrandColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

@Composable
fun CropScreen(
    vm: AppViewModel,
    onClose: () -> Unit,
    onNext: () -> Unit,
    onRetake: () -> Unit
) {
    val brand = LocalBrandColor.current
    val draft = vm.currentDraft ?: return
    var bitmap by remember(draft) { mutableStateOf<Bitmap?>(null) }
    var quad by remember(draft) { mutableStateOf<Quad?>(null) }
    var detecting by remember { mutableStateOf(true) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(draft) {
        val loaded = withContext(Dispatchers.IO) { ImageUtils.decode(draft, 1600) }
        bitmap = loaded
        if (loaded != null) {
            val auto = withContext(Dispatchers.Default) {
                runCatching { EdgeDetector.detect(loaded) }.getOrNull()
            }
            quad = auto ?: Quad.full()
        }
        detecting = false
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
                Text("裁剪旋转", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier.clickable(onClick = onRetake).padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Text("重拍", color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp)
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                CropCanvas(bitmap = bitmap, quad = quad, brand = brand, onQuadChange = { quad = it })
                if (detecting) {
                    CircularProgressIndicator(
                        color = brand,
                        modifier = Modifier.align(Alignment.Center).size(28.dp)
                    )
                }
                Text(
                    "拖动图片中的圆点调整切边范围",
                    color = Color.White.copy(alpha = 0.65f),
                    fontSize = 12.sp,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp)
                )
            }

            Column(
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    CropAction("左转", Icons.Rounded.RotateLeft) {
                        bitmap = bitmap?.let { ImageUtils.rotate(it, -90f) }
                        quad = quad?.let { rotateQuad(it, true) }
                    }
                    CropAction("右转", Icons.Rounded.RotateRight) {
                        bitmap = bitmap?.let { ImageUtils.rotate(it, 90f) }
                        quad = quad?.let { rotateQuad(it, false) }
                    }
                    CropAction("自动识别", Icons.Rounded.AutoFixNormal) {
                        val bmp = bitmap ?: return@CropAction
                        detecting = true
                        scope.launch {
                            val auto = withContext(Dispatchers.Default) {
                                runCatching { EdgeDetector.detect(bmp) }.getOrNull()
                            }
                            if (auto != null) quad = auto
                            detecting = false
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                PrimaryButton(
                    "下一步",
                    modifier = Modifier.fillMaxWidth(),
                    enabled = bitmap != null && quad != null
                ) {
                    vm.currentQuad = quad
                    onNext()
                }
            }
        }
    }
}

private fun rotateQuad(q: Quad, counterClockwise: Boolean): Quad {
    fun r(p: PointF): PointF =
        if (counterClockwise) PointF(p.y, 1f - p.x) else PointF(1f - p.y, p.x)
    return if (counterClockwise) {
        Quad(r(q.tr), r(q.br), r(q.bl), r(q.tl))
    } else {
        Quad(r(q.bl), r(q.tl), r(q.tr), r(q.br))
    }
}

@Composable
private fun CropAction(label: String, icon: ImageVector, onClick: () -> Unit) {
    val brand = LocalBrandColor.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(80.dp)
            .background(Color.White.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp)
    ) {
        Icon(icon, label, tint = brand, modifier = Modifier.size(20.dp))
        Spacer(Modifier.height(4.dp))
        Text(label, color = Color.White.copy(alpha = 0.9f), fontSize = 11.sp)
    }
}

@Composable
private fun CropCanvas(
    bitmap: Bitmap?,
    quad: Quad?,
    brand: Color,
    onQuadChange: (Quad) -> Unit
) {
    if (bitmap == null) return
    Box(Modifier.fillMaxSize()) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = "待裁剪图片",
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
        )

        val currentQuad = rememberUpdatedState(quad)
        var dragging by remember { mutableStateOf(-1) }
        var viewSize by remember { mutableStateOf(Offset.Zero) }

        fun fit(): FloatArray {
            val boxW = viewSize.x
            val boxH = viewSize.y
            if (boxW <= 0f || boxH <= 0f) return floatArrayOf(0f, 0f, 0f, 0f)
            val iw = bitmap.width.toFloat()
            val ih = bitmap.height.toFloat()
            val scale = minOf(boxW / iw, boxH / ih)
            val drawW = iw * scale
            val drawH = ih * scale
            return floatArrayOf((boxW - drawW) / 2f, (boxH - drawH) / 2f, drawW, drawH)
        }

        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(bitmap) {
                    viewSize = Offset(size.width.toFloat(), size.height.toFloat())
                    detectDragGestures(
                        onDragStart = { pos ->
                            val q = currentQuad.value ?: return@detectDragGestures
                            val f = fit()
                            var best = -1
                            var bestDist = 72f
                            q.asList().forEachIndexed { index, p ->
                                val dx = f[0] + p.x * f[2] - pos.x
                                val dy = f[1] + p.y * f[3] - pos.y
                                val d = kotlin.math.hypot(dx, dy)
                                if (d < bestDist) {
                                    bestDist = d
                                    best = index
                                }
                            }
                            dragging = best
                        },
                        onDragEnd = { dragging = -1 },
                        onDragCancel = { dragging = -1 },
                        onDrag = { change, delta ->
                            change.consume()
                            val q = currentQuad.value ?: return@detectDragGestures
                            val index = dragging
                            val f = fit()
                            if (index < 0 || f[2] <= 0f || f[3] <= 0f) return@detectDragGestures
                            val pts = q.asList().toMutableList()
                            val p = pts[index]
                            pts[index] = PointF(
                                (p.x + delta.x / f[2]).coerceIn(0f, 1f),
                                (p.y + delta.y / f[3]).coerceIn(0f, 1f)
                            )
                            val next = Quad(pts[0], pts[1], pts[2], pts[3])
                            if (abs(next.tl.x - next.tr.x) > 0.04f && abs(next.tl.y - next.bl.y) > 0.04f) {
                                onQuadChange(next)
                            }
                        }
                    )
                }
        ) {
            val q = currentQuad.value ?: return@Canvas
            val f = fit()
            if (f[2] <= 0f) return@Canvas
            val pts = q.asList().map { Offset(f[0] + it.x * f[2], f[1] + it.y * f[3]) }
            val path = Path().apply {
                moveTo(pts[0].x, pts[0].y)
                listOf(pts[1], pts[2], pts[3]).forEach { lineTo(it.x, it.y) }
                close()
            }
            drawPath(path, brand, style = Stroke(width = 5f))
            pts.forEach { p ->
                drawCircle(Color.White.copy(alpha = 0.92f), radius = 17f, center = p)
                drawCircle(brand, radius = 12f, center = p)
            }
        }
    }
}
