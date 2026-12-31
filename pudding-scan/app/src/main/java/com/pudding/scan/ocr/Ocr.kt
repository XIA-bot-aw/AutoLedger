package com.pudding.scan.ocr

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class OcrLine(val text: String, val box: Rect, val confidence: Float)

data class OcrResult(val text: String, val lines: List<OcrLine>)

/** ML Kit 中文识别（离线内置模型） */
object Ocr {

    private val recognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    suspend fun recognize(bitmap: Bitmap): OcrResult = suspendCancellableCoroutine { cont ->
        val image = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(image)
            .addOnSuccessListener { result ->
                val lines = mutableListOf<OcrLine>()
                for (block in result.textBlocks) {
                    for (line in block.lines) {
                        val box = line.boundingBox ?: Rect()
                        lines.add(OcrLine(line.text, box, line.confidence ?: 0f))
                    }
                }
                cont.resume(OcrResult(text = result.text, lines = lines))
            }
            .addOnFailureListener { e ->
                if (cont.isActive) cont.resumeWithException(e)
            }
    }

    /** 把识别行按纵向位置聚合成表格 */
    fun toTable(lines: List<OcrLine>, rowTolerance: Int = 24): List<List<String>> {
        if (lines.isEmpty()) return emptyList()
        val sorted = lines.sortedBy { it.box.centerY() }
        val rows = mutableListOf<MutableList<OcrLine>>()
        for (line in sorted) {
            val last = rows.lastOrNull()
            val sameRow = last != null && kotlin.math.abs(last.first().box.centerY() - line.box.centerY()) <=
                maxOf(rowTolerance, (last.first().box.height() * 0.7f).toInt())
            if (sameRow) last.add(line) else rows.add(mutableListOf(line))
        }
        return rows.map { row -> row.sortedBy { it.box.left }.map { it.text.trim() } }
    }

    fun toCsv(rows: List<List<String>>): String {
        return rows.joinToString("\n") { row ->
            row.joinToString(",") { cell -> "\"" + cell.replace("\"", "\"\"") + "\"" }
        }
    }
}
