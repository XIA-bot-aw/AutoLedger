package com.pudding.scan.data

import java.io.File

/** 滤镜类型，对应扫描结果页的编辑能力 */
enum class FilterType(val label: String) {
    ORIGINAL("原图"),
    ENHANCE("增强"),
    MAGIC("增强+"),
    BW("黑白"),
    GRAY("灰度"),
    DESHADOW("去阴影"),
    INKSAVE("省墨");

    companion object {
        fun from(name: String?): FilterType = entries.firstOrNull { it.name == name } ?: ENHANCE
    }
}

data class ScanPage(
    val id: String,
    val file: File,
    val filter: FilterType = FilterType.ENHANCE,
    /** 未加滤镜的矫正图，切换滤镜时从它重新生成 */
    val rawFile: File? = null
)

data class ScanDoc(
    val id: String,
    val name: String,
    val createdAt: Long,
    val pages: List<ScanPage>,
    val ocrText: String = ""
) {
    val cover: File? get() = pages.firstOrNull()?.file
    val pageCount: Int get() = pages.size
}
