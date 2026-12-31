package com.pudding.scan.export

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.pudding.scan.image.ImageUtils
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max

object Export {

    /** A4 比例 PDF，扫描件满页铺满 */
    fun exportPdf(context: Context, pages: List<File>, out: File): File? {
        if (pages.isEmpty()) return null
        val document = PdfDocument()
        val pageWidth = 1240
        val pageHeight = 1754
        pages.forEachIndexed { index, file ->
            val bmp = ImageUtils.decode(file, 2200) ?: return@forEachIndexed
            val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, index + 1).create()
            val page = document.startPage(pageInfo)
            val canvas = page.canvas
            canvas.drawColor(Color.WHITE)
            val scale = minOf(pageWidth.toFloat() / bmp.width, pageHeight.toFloat() / bmp.height)
            val dw = bmp.width * scale
            val dh = bmp.height * scale
            val left = (pageWidth - dw) / 2f
            val top = (pageHeight - dh) / 2f
            canvas.drawBitmap(bmp, null, Rect(left.toInt(), top.toInt(), (left + dw).toInt(), (top + dh).toInt()), Paint(Paint.FILTER_BITMAP_FLAG))
            document.finishPage(page)
            bmp.recycle()
        }
        out.parentFile?.mkdirs()
        FileOutputStream(out).use { document.writeTo(it) }
        document.close()
        return out
    }

    /** 长图：所有页面纵向拼接 */
    fun exportLongImage(pages: List<File>, out: File, maxWidth: Int = 1240): File? {
        if (pages.isEmpty()) return null
        val bitmaps = pages.mapNotNull { ImageUtils.decode(it, maxWidth) }
        if (bitmaps.isEmpty()) return null
        val width = bitmaps.maxOf { it.width }
        val gap = 24
        val height = bitmaps.sumOf { (it.height * width / it.width) } + gap * (bitmaps.size + 1)
        val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        canvas.drawColor(Color.WHITE)
        var y = gap.toFloat()
        bitmaps.forEach { bmp ->
            val h = bmp.height * width / bmp.width
            canvas.drawBitmap(bmp, null, Rect(0, y.toInt(), width, (y + h).toInt()), Paint(Paint.FILTER_BITMAP_FLAG))
            y += h + gap
        }
        ImageUtils.saveJpeg(result, out, 92)
        result.recycle()
        bitmaps.forEach { it.recycle() }
        return out
    }

    /** 保存到相册（Pictures/布丁扫描） */
    fun saveImageToGallery(context: Context, file: File, displayName: String): Boolean {
        return runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/布丁扫描")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
            resolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { it.copyTo(out) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            true
        }.getOrDefault(false)
    }

    fun savePdfToDownloads(context: Context, file: File, displayName: String): Uri? {
        return runCatching {
            val resolver = context.contentResolver
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                    put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
                resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
                uri
            } else {
                @Suppress("DEPRECATION")
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                dir.mkdirs()
                val target = File(dir, displayName)
                file.copyTo(target, overwrite = true)
                Uri.fromFile(target)
            }
        }.getOrNull()
    }

    fun shareFile(context: Context, file: File, mime: String, title: String = "分享") {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, title))
    }

    fun shareText(context: Context, text: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(intent, "分享文字"))
    }

    fun mergeToA4(context: Context, pages: List<File>, out: File): File? {
        val bitmaps = pages.mapNotNull { BitmapFactory.decodeFile(it.absolutePath) }
        if (bitmaps.isEmpty()) return null
        val width = 1654
        val height = 2339
        val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        canvas.drawColor(Color.WHITE)
        val margin = width * 0.06f
        val slotH = (height - margin * 4) / max(1, bitmaps.size)
        var y = margin
        bitmaps.forEach { bmp ->
            val maxW = width - margin * 2
            val maxH = slotH
            val scale = minOf(maxW / bmp.width, maxH / bmp.height)
            val dw = bmp.width * scale
            val dh = bmp.height * scale
            val left = (width - dw) / 2f
            canvas.drawBitmap(bmp, null, Rect(left.toInt(), y.toInt(), (left + dw).toInt(), (y + dh).toInt()), Paint(Paint.FILTER_BITMAP_FLAG))
            y += dh + margin
        }
        ImageUtils.saveJpeg(result, out, 95)
        result.recycle()
        bitmaps.forEach { it.recycle() }
        return out
    }
}
