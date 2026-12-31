package com.personal.autoledger.core

import com.personal.autoledger.model.CategoryRule
import com.personal.autoledger.model.Transaction
import com.personal.autoledger.model.TxStatus
import com.personal.autoledger.model.TxType

/** 单个商户的汇总（未命中 / 待确认集中商户共用） */
data class MerchantCase(val merchant: String, val count: Int, val amountCents: Long)

/** 某个关键词的命中次数 */
data class KeywordHit(val keyword: String, val category: String, val source: MatchSource, val count: Int)

/** 规则给出的分类与记录实际分类不一致：说明规则该改，或人工分类该改 */
data class MismatchCase(
    val merchant: String,
    val keyword: String,
    val ruleCategory: String,
    val actualCategory: String,
    val count: Int
)

/**
 * 规则命中情况（口径：只统计已入账的**支出**记录——收入分类只有两类且与商户关键词关系不大，
 * 把退款 / 工资算进来会让「未命中商户」出现本该自动归类的商户）。
 * @property autoRate 命中率百分比（命中规则的支出笔数 / 已入账支出笔数）
 */
data class RuleCoverage(
    val total: Int,
    val userHits: Int,
    val builtinHits: Int,
    val misses: Int,
    val mismatches: Int,
    val autoRate: Int,
    val keywordHits: List<KeywordHit>,
    val missMerchants: List<MerchantCase>,
    val mismatchCases: List<MismatchCase>
) {
    val hits: Int get() = userHits + builtinHits
}

/**
 * 分类规则命中率复盘（纯函数，不读写数据库）。
 * 用与自动记账完全同源的 [CategoryEngine.explain] 重跑每一条已入账支出，
 * 因此结论可直接对照：命中什么词、给什么分类、和实际记录是否一致。
 */
object RuleCoverageCalculator {

    private const val MAX_MERCHANTS = 8
    private const val MAX_KEYWORDS = 8
    private const val MAX_MISMATCHES = 8

    fun analyze(
        transactions: List<Transaction>,
        userRules: List<CategoryRule>,
        builtinRules: List<CategoryRule>
    ): RuleCoverage {
        val confirmed = transactions.filter {
            it.status == TxStatus.CONFIRMED && it.amountCents > 0 && it.type == TxType.EXPENSE
        }
        var userHits = 0
        var builtinHits = 0
        var misses = 0

        val keywordCount = LinkedHashMap<String, Int>()
        val keywordInfo = HashMap<String, Pair<String, MatchSource>>()
        val missCount = LinkedHashMap<String, Int>()
        val missAmount = HashMap<String, Long>()
        val mismatchCount = LinkedHashMap<String, Int>()
        val mismatchInfo = HashMap<String, Triple<String, String, String>>()

        for (t in confirmed) {
            val merchant = t.merchant.trim().ifEmpty { "未识别商户" }
            val match = CategoryEngine.explain(merchant, t.type, userRules, builtinRules)
            if (match == null) {
                misses++
                missCount[merchant] = (missCount[merchant] ?: 0) + 1
                missAmount[merchant] = (missAmount[merchant] ?: 0L) + t.amountCents
                continue
            }
            when (match.source) {
                MatchSource.USER -> userHits++
                MatchSource.BUILTIN -> builtinHits++
            }
            val key = "${match.source}|${match.keyword}|${match.category}"
            keywordCount[key] = (keywordCount[key] ?: 0) + 1
            keywordInfo[key] = match.category to match.source
            if (match.category != t.category) {
                val mkey = "$merchant|${match.keyword}|${match.category}|${t.category}"
                mismatchCount[mkey] = (mismatchCount[mkey] ?: 0) + 1
                mismatchInfo[mkey] = Triple(match.keyword, match.category, t.category)
            }
        }

        val keywordHits = keywordCount.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(MAX_KEYWORDS)
            .map { (key, count) ->
                val info = keywordInfo.getValue(key)
                val keyword = key.split('|')[1]
                KeywordHit(keyword, info.first, info.second, count)
            }

        val missMerchants = missCount.entries
            .sortedWith(
                compareByDescending<Map.Entry<String, Int>> { it.value }
                    .thenByDescending { missAmount[it.key] ?: 0L }
                    .thenBy { it.key }
            )
            .take(MAX_MERCHANTS)
            .map { (merchant, count) -> MerchantCase(merchant, count, missAmount[merchant] ?: 0L) }

        val mismatchCases = mismatchCount.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(MAX_MISMATCHES)
            .map { (key, count) ->
                val info = mismatchInfo.getValue(key)
                MismatchCase(key.substringBefore('|'), info.first, info.second, info.third, count)
            }

        return RuleCoverage(
            total = confirmed.size,
            userHits = userHits,
            builtinHits = builtinHits,
            misses = misses,
            mismatches = mismatchCount.values.sum(),
            autoRate = StatsCalculator.percent((userHits + builtinHits).toLong(), confirmed.size.toLong()),
            keywordHits = keywordHits,
            missMerchants = missMerchants,
            mismatchCases = mismatchCases
        )
    }
}
