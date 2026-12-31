package com.pudding.scan.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.pudding.scan.AppViewModel
import com.pudding.scan.image.EdgeDetector
import com.pudding.scan.image.Quad
import com.pudding.scan.ui.theme.LocalBrandColor
import com.pudding.scan.ui.theme.TextHint
import java.io.File
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

@Composable
fun CameraScreen(
    vm: AppViewModel,
    onClose: () -> Unit,
    onNext: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val brand = LocalBrandColor.current
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted: Boolean -> hasPermission = granted }

    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var lensFacing by remember { mutableIntStateOf(CameraSelector.LENS_FACING_BACK) }
    var flashOn by remember { mutableStateOf(false) }
    var detected by remember { mutableStateOf<Quad?>(null) }
    var cameraError by remember { mutableStateOf(false) }
    var pageCount by remember { mutableIntStateOf(0) }
    var lastThumb by remember { mutableStateOf<File?>(null) }
    var busy by remember { mutableStateOf(false) }
    val analyzerExecutor = remember { Executors.newSingleThreadExecutor() }

    DisposableEffect(Unit) {
        onDispose { analyzerExecutor.shutdown() }
    }

    LaunchedEffect(hasPermission, lensFacing) {
        if (!hasPermission) return@LaunchedEffect
        val provider = context.cameraProvider()
        val preview = Preview.Builder().build().also {
            it.setSurfaceProvider(previewView.surfaceProvider)
        }
        val capture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .build()
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setTargetResolution(Size(480, 640))
            .build()
        var lastDetect = 0L
        analysis.setAnalyzer(analyzerExecutor) { proxy: ImageProxy ->
            try {
                val now = System.currentTimeMillis()
                if (now - lastDetect > 320) {
                    lastDetect = now
                    val quad = detectFromProxy(proxy)
                    if (quad != null && quad.isValid()) detected = quad
                }
            } catch (_: Throwable) {
            } finally {
                proxy.close()
            }
        }
        runCatching {
            provider.unbindAll()
            val selector = CameraSelector.Builder().requireLensFacing(lensFacing).build()
            camera = provider.bindToLifecycle(lifecycleOwner, selector, preview, capture, analysis)
            imageCapture = capture
            cameraError = false
        }.onFailure { cameraError = true }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(9)
    ) { uris ->
        if (uris.isNotEmpty()) {
            val files = uris.mapNotNull { uri -> copyToDraft(context, uri, vm) }
            if (files.isNotEmpty()) {
                vm.currentDraft = files.first()
                vm.currentQuad = null
                files.drop(1).forEach { vm.enqueueImport(it) }
                onNext()
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (hasPermission) {
            AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
        } else {
            Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("需要相机权限才能拍摄文档", color = Color.White, fontSize = 14.sp)
                Spacer(Modifier.height(12.dp))
                Text(
                    "点击授权",
                    color = Color.White,
                    fontSize = 14.sp,
                    modifier = Modifier
                        .background(brand, RoundedCornerShape(20.dp))
                        .clickable { permissionLauncher.launch(Manifest.permission.CAMERA) }
                        .padding(horizontal = 24.dp, vertical = 10.dp)
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    "从相册导入",
                    color = Color.White.copy(alpha = 0.8f),
                    fontSize = 13.sp,
                    modifier = Modifier.clickable {
                        galleryLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                )
            }
        }

        if (cameraError) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .align(Alignment.Center)
                    .padding(horizontal = 30.dp)
                    .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "相机不可用，可从相册导入图片继续扫描",
                    color = Color.White,
                    fontSize = 13.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        }

        // 取景框 / 自动识别结果
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val quad = detected
            if (quad != null) {
                val pts = quad.asList().map { Offset(it.x * w, it.y * h) }
                val path = Path().apply {
                    moveTo(pts[0].x, pts[0].y)
                    lineTo(pts[1].x, pts[1].y)
                    lineTo(pts[2].x, pts[2].y)
                    lineTo(pts[3].x, pts[3].y)
                    close()
                }
                drawPath(path, brand.copy(alpha = 0.85f), style = Stroke(width = 5f, cap = StrokeCap.Round))
                pts.forEach { p ->
                    drawCircle(Color.White, radius = 11f, center = p)
                    drawCircle(brand, radius = 7f, center = p)
                }
            } else {
                val inset = w * 0.08f
                val left = inset
                val right = w - inset
                val top = h * 0.18f
                val bottom = h * 0.72f
                val len = w * 0.11f
                val stroke = 6f
                val c = Color.White.copy(alpha = 0.85f)
                fun corner(x: Float, y: Float, dx: Float, dy: Float) {
                    drawLine(c, Offset(x, y), Offset(x + dx * len, y), stroke)
                    drawLine(c, Offset(x, y), Offset(x, y + dy * len), stroke)
                }
                corner(left, top, 1f, 1f)
                corner(right, top, -1f, 1f)
                corner(left, bottom, 1f, -1f)
                corner(right, bottom, -1f, -1f)
            }
        }

        // 顶部操作
        Row(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.Rounded.Close, "关闭", tint = Color.White)
            }
            Box(
                Modifier
                    .background(Color.White.copy(alpha = 0.18f), RoundedCornerShape(20.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text("自动识别中", color = Color.White, fontSize = 12.sp)
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = {
                flashOn = !flashOn
                camera?.cameraControl?.enableTorch(flashOn)
            }) {
                Icon(if (flashOn) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff, "闪光灯", tint = Color.White)
            }
        }

        // 底部操作
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (pageCount > 0) {
                Text(
                    "可继续拍摄 · 已拍 $pageCount 张",
                    color = Color.White.copy(alpha = 0.9f),
                    fontSize = 12.sp,
                    modifier = Modifier
                        .background(Color.Black.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                )
                Spacer(Modifier.height(12.dp))
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 34.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // 相册
                Box(
                    Modifier
                        .size(46.dp)
                        .background(Color.White.copy(alpha = 0.16f), RoundedCornerShape(12.dp))
                        .clickable {
                            galleryLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.PhotoLibrary, "相册导入", tint = Color.White, modifier = Modifier.size(22.dp))
                }

                // 快门
                Box(
                    Modifier
                        .size(74.dp)
                        .border(4.dp, Color.White, CircleShape)
                        .padding(7.dp)
                        .background(if (busy) Color.Gray else Color.White, CircleShape)
                        .clickable(enabled = !busy) {
                            val capture = imageCapture ?: return@clickable
                            busy = true
                            val file = vm.repo.newDraftFile()
                            val options = ImageCapture.OutputFileOptions.Builder(file).build()
                            capture.takePicture(
                                options,
                                ContextCompat.getMainExecutor(context),
                                object : ImageCapture.OnImageSavedCallback {
                                    override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                                        busy = false
                                        pageCount++
                                        lastThumb = file
                                        vm.currentDraft = file
                                        vm.currentQuad = null
                                        onNext()
                                    }

                                    override fun onError(exception: ImageCaptureException) {
                                        busy = false
                                    }
                                }
                            )
                        }
                )

                // 翻转
                Box(
                    Modifier
                        .size(46.dp)
                        .background(Color.White.copy(alpha = 0.16f), RoundedCornerShape(12.dp))
                        .clickable {
                            lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK)
                                CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Cameraswitch, "切换摄像头", tint = Color.White, modifier = Modifier.size(22.dp))
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                if (detected != null) "已自动识别文档边界" else "将文档放入取景框内",
                color = TextHint,
                fontSize = 11.sp
            )
        }
    }
}

private suspend fun Context.cameraProvider(): ProcessCameraProvider = suspendCoroutine { cont ->
    val future = ProcessCameraProvider.getInstance(this)
    future.addListener({
        cont.resume(future.get())
    }, ContextCompat.getMainExecutor(this))
}

private fun detectFromProxy(proxy: ImageProxy): Quad? {
    val plane = proxy.planes.firstOrNull() ?: return null
    val buffer = plane.buffer
    val w = proxy.width
    val h = proxy.height
    val rowStride = plane.rowStride
    val pixelStride = plane.pixelStride
    if (w <= 0 || h <= 0) return null
    val gray = IntArray(w * h)
    for (y in 0 until h) {
        val rowStart = y * rowStride
        for (x in 0 until w) {
            val idx = rowStart + x * pixelStride
            gray[y * w + x] = if (idx < buffer.limit()) (buffer.get(idx).toInt() and 0xFF) else 0
        }
    }
    return EdgeDetector.detectGray(gray, w, h)
}

private fun copyToDraft(context: Context, uri: android.net.Uri, vm: AppViewModel): File? {
    return runCatching {
        val target = vm.repo.newDraftFile()
        context.contentResolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        }
        // 校验是否可解码
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(target.absolutePath, opts)
        if (opts.outWidth <= 0) null else target
    }.getOrNull()
}
