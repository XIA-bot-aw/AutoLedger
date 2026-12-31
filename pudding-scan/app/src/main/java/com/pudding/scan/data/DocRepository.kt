package com.pudding.scan.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * 文档仓库：所有扫描件以「文档」为单位落盘在 files/docs/<docId>/ 下，
 * 页面图片 + index.json 索引，App 冷启动后可完整恢复。
 */
class DocRepository(private val context: Context) {

    private val root: File = File(context.filesDir, "docs").apply { mkdirs() }
    private val indexFile = File(root, "index.json")

    private val _docs = MutableStateFlow<List<ScanDoc>>(emptyList())
    val docs: StateFlow<List<ScanDoc>> = _docs

    init {
        load()
    }

    fun docDir(docId: String): File = File(root, docId).apply { mkdirs() }

    fun newPageFile(docId: String, index: Int): File =
        File(docDir(docId), "page_${index}_${System.currentTimeMillis()}.jpg")

    fun draftDir(): File = File(context.cacheDir, "drafts").apply { mkdirs() }

    fun newDraftFile(): File = File(draftDir(), "draft_${System.currentTimeMillis()}_${(0..9999).random()}.jpg")

    fun createDoc(name: String? = null): ScanDoc {
        val doc = ScanDoc(
            id = UUID.randomUUID().toString().take(8),
            name = name ?: "扫描件_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.CHINA).format(Date()),
            createdAt = System.currentTimeMillis(),
            pages = emptyList()
        )
        docDir(doc.id)
        _docs.value = listOf(doc) + _docs.value
        persist()
        return doc
    }

    fun find(docId: String?): ScanDoc? = _docs.value.firstOrNull { it.id == docId }

    fun addPage(docId: String, file: File, filter: FilterType, rawFile: File? = null) {
        update(docId) { doc ->
            doc.copy(
                pages = doc.pages + ScanPage(
                    id = UUID.randomUUID().toString().take(8),
                    file = file,
                    filter = filter,
                    rawFile = rawFile
                )
            )
        }
    }

    fun updatePageFilter(docId: String, pageId: String, filter: FilterType) {
        update(docId) { doc ->
            doc.copy(pages = doc.pages.map { if (it.id == pageId) it.copy(filter = filter) else it })
        }
    }

    fun updateAllPageFilters(docId: String, filter: FilterType) {
        update(docId) { doc -> doc.copy(pages = doc.pages.map { it.copy(filter = filter) }) }
    }

    fun removePage(docId: String, pageId: String) {
        update(docId) { doc ->
            val page = doc.pages.firstOrNull { it.id == pageId }
            page?.file?.delete()
            page?.rawFile?.delete()
            doc.copy(pages = doc.pages.filterNot { it.id == pageId })
        }
    }

    /** 从原图重新渲染某一页的滤镜 */
    fun replacePageFile(docId: String, pageId: String, filter: FilterType, newFile: File) {
        update(docId) { doc ->
            doc.copy(pages = doc.pages.map { if (it.id == pageId) it.copy(file = newFile, filter = filter) else it })
        }
    }

    fun movePage(docId: String, from: Int, to: Int) {
        update(docId) { doc ->
            val list = doc.pages.toMutableList()
            if (from in list.indices && to in list.indices) {
                val item = list.removeAt(from)
                list.add(to, item)
            }
            doc.copy(pages = list)
        }
    }

    fun rename(docId: String, name: String) {
        update(docId) { it.copy(name = name) }
    }

    fun saveOcrText(docId: String, text: String) {
        update(docId) { it.copy(ocrText = text) }
    }

    fun deleteDoc(docId: String) {
        docDir(docId).deleteRecursively()
        _docs.value = _docs.value.filterNot { it.id == docId }
        persist()
    }

    fun duplicatePages(docId: String): List<ScanPage> = find(docId)?.pages ?: emptyList()

    private fun update(docId: String, block: (ScanDoc) -> ScanDoc) {
        _docs.value = _docs.value.map { if (it.id == docId) block(it) else it }
        persist()
    }

    private fun persist() {
        val arr = JSONArray()
        _docs.value.forEach { doc ->
            val pages = JSONArray()
            doc.pages.forEach { page ->
                pages.put(
                    JSONObject()
                        .put("id", page.id)
                        .put("file", page.file.name)
                        .put("raw", page.rawFile?.name ?: "")
                        .put("filter", page.filter.name)
                )
            }
            arr.put(
                JSONObject()
                    .put("id", doc.id)
                    .put("name", doc.name)
                    .put("createdAt", doc.createdAt)
                    .put("pages", pages)
                    .put("ocrText", doc.ocrText)
            )
        }
        indexFile.writeText(JSONObject().put("docs", arr).toString())
    }

    private fun load() {
        if (!indexFile.exists()) return
        val list = mutableListOf<ScanDoc>()
        runCatching {
            val arr = JSONObject(indexFile.readText()).optJSONArray("docs") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val docId = o.getString("id")
                val pages = mutableListOf<ScanPage>()
                val pa = o.optJSONArray("pages") ?: JSONArray()
                for (j in 0 until pa.length()) {
                    val p = pa.getJSONObject(j)
                    val f = File(docDir(docId), p.getString("file"))
                    val rawName = p.optString("raw")
                    val raw = if (rawName.isNotEmpty()) File(docDir(docId), rawName).takeIf { it.exists() } else null
                    if (f.exists()) {
                        pages.add(
                            ScanPage(
                                p.getString("id"),
                                f,
                                FilterType.from(p.optString("filter")),
                                raw
                            )
                        )
                    }
                }
                list.add(
                    ScanDoc(
                        id = docId,
                        name = o.getString("name"),
                        createdAt = o.optLong("createdAt"),
                        pages = pages,
                        ocrText = o.optString("ocrText")
                    )
                )
            }
        }
        _docs.value = list.sortedByDescending { it.createdAt }
    }
}
