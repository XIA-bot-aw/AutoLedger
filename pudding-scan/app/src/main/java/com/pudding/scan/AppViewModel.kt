package com.pudding.scan

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import com.pudding.scan.data.DocRepository
import com.pudding.scan.data.FilterType
import com.pudding.scan.image.Quad
import com.pudding.scan.ui.theme.BrandTheme
import java.io.File

class AppViewModel(app: Application) : AndroidViewModel(app) {

    val repo = DocRepository(app)
    val docs = repo.docs

    /** 主题色（对应原 App 的四套皮肤） */
    var brand by mutableStateOf(BrandTheme.Amber)

    /** 当前扫描会话对应的文档 */
    var sessionDocId by mutableStateOf<String?>(null)

    /** 当前待裁剪的临时图片 */
    var currentDraft by mutableStateOf<File?>(null)

    /** 用户在裁剪页确认的四角 */
    var currentQuad by mutableStateOf<Quad?>(null)

    /** 相册批量导入时排队等待裁剪的图片 */
    private val pending = ArrayDeque<File>()

    /** 本次会话是否已处理过页面（用于判断是否需要回滚空文档） */
    var sessionHasPages by mutableStateOf(false)

    fun beginScan(): String {
        val existing = sessionDocId
        if (existing != null && repo.find(existing) != null) return existing
        val doc = repo.createDoc()
        sessionDocId = doc.id
        sessionHasPages = false
        return doc.id
    }

    fun currentDocId(): String = sessionDocId ?: beginScan()

    /** 在已有文档上继续添加页面 */
    fun beginScanFor(docId: String) {
        sessionDocId = docId
        sessionHasPages = false
    }

    /** 一轮扫描结束（保留文档） */
    fun endSession() {
        currentDraft = null
        currentQuad = null
        pending.clear()
        sessionDocId = null
        sessionHasPages = false
    }

    fun enqueueImport(file: File) {
        pending.addLast(file)
    }

    fun takeNextPending(): File? = pending.removeFirstOrNull()

    fun hasPending(): Boolean = pending.isNotEmpty()

    fun clearSession() {
        currentDraft = null
        currentQuad = null
        pending.clear()
        sessionDocId = null
        sessionHasPages = false
    }

    /** 取消整个扫描会话：没有产出页面时删掉空文档 */
    fun cancelSession() {
        val id = sessionDocId
        if (id != null) {
            val doc = repo.find(id)
            if (doc == null || doc.pages.isEmpty()) repo.deleteDoc(id)
        }
        clearSession()
    }

    fun applyFilterToAll(docId: String, filter: FilterType) {
        repo.updateAllPageFilters(docId, filter)
    }
}
