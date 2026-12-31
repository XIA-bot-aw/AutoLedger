package com.personal.autoledger.core

import com.personal.autoledger.model.Categories
import com.personal.autoledger.model.CategoryRule
import com.personal.autoledger.model.Observation
import com.personal.autoledger.model.TxStatus

/**
 * 入库结果预演（纯函数，无 IO）：与 LedgerDao.ingest 的入账规则保持一致——
 * 金额 > 0 且商户非空且命中分类 → 已入账，否则待确认（分类暂记「其他」）。
 * 仅用于「解析自检」展示，不写数据库、不影响真实采集。
 */
object IngestPreview {

    data class Prediction(val category: String, val status: TxStatus, val reason: String)

    fun predict(
        obs: Observation,
        userRules: List<CategoryRule>,
        builtinRules: List<CategoryRule>
    ): Prediction {
        val hit = CategoryEngine.classify(obs.merchant, obs.type, userRules, builtinRules)
        val status = if (hit != null && obs.merchant.isNotBlank()) TxStatus.CONFIRMED else TxStatus.PENDING
        val reason = when {
            obs.merchant.isBlank() && hit == null -> "商户为空且未命中分类"
            hit == null -> "商户「${obs.merchant}」未命中任何分类规则"
            obs.merchant.isBlank() -> "商户为空"
            else -> "命中分类「$hit」"
        }
        return Prediction(hit ?: Categories.DEFAULT, status, reason)
    }
}
