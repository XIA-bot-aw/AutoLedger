package com.personal.autoledger.model

/** 交易类型：支出 / 收入 */
enum class TxType(val code: String, val label: String) {
    EXPENSE("EXPENSE", "支出"),
    INCOME("INCOME", "收入");

    companion object {
        fun fromCode(code: String?): TxType? = entries.firstOrNull { it.code == code }
    }
}

/** 数据来源：微信支付 / 支付宝 */
enum class TxSource(val code: String, val label: String) {
    WECHAT("WECHAT", "微信支付"),
    ALIPAY("ALIPAY", "支付宝"),
    BANK("BANK", "银行卡");

    companion object {
        fun fromCode(code: String?): TxSource? = entries.firstOrNull { it.code == code }
    }
}

/** 入账状态：已入账（计入统计）/ 待确认（不计入统计，等待补全或人工确认） */
enum class TxStatus(val code: String, val label: String) {
    CONFIRMED("CONFIRMED", "已入账"),
    PENDING("PENDING", "待确认");

    companion object {
        fun fromCode(code: String?): TxStatus? = entries.firstOrNull { it.code == code }
    }
}

/** 采集来源：通知监听 / 账单导入 / 人工补录；PAGE 仅用于兼容旧版页面采集留下的历史记录 */
enum class Origin(val code: String) {
    NOTIFY("NOTIFY"),
    PAGE("PAGE"),
    SYNC("SYNC"),
    MANUAL("MANUAL");

    companion object {
        fun fromCode(code: String?): Origin? = entries.firstOrNull { it.code == code }
    }
}

/** 分类体系（纯本地固定枚举，收入与支出分类互不混用） */
object Categories {
    const val FOOD = "餐饮美食"
    const val TRAFFIC = "交通出行"
    const val SHOPPING = "购物消费"
    const val UTILITIES = "生活缴费"
    const val ENTERTAINMENT = "娱乐休闲"
    const val HEALTH = "医疗健康"
    const val HOUSING = "住房物业"
    const val SALARY = "工资收入"
    const val OTHER_INCOME = "其他收入"
    const val DEFAULT = "其他"

    val EXPENSE: List<String> = listOf(FOOD, TRAFFIC, SHOPPING, UTILITIES, ENTERTAINMENT, HEALTH, HOUSING, DEFAULT)
    val INCOME: List<String> = listOf(SALARY, OTHER_INCOME)
    val ALL: List<String> = EXPENSE + INCOME

    fun forType(type: TxType): List<String> = if (type == TxType.INCOME) INCOME else EXPENSE

    fun isValidFor(type: TxType, category: String): Boolean = category in forType(type)
}

/** 收入与原消费的关联方式：空 = 普通收入；REFUND = 退款；AA_REPAY = AA 回款（两者都冲减原消费的净支出，不计入普通收入） */
object SettleKind {
    const val NONE = ""
    const val REFUND = "REFUND"
    const val AA_REPAY = "AA_REPAY"

    fun isSettlement(kind: String?): Boolean = kind == REFUND || kind == AA_REPAY

    fun label(kind: String?): String = when (kind) {
        REFUND -> "退款"
        AA_REPAY -> "AA 回款"
        else -> "普通收入"
    }
}

/** 预算方式：NORMAL 计入本月；SPREAD 本月均摊（占用本月预算，按剩余天数递延）；EXCLUDE 不计入本月预算 */
object BudgetMode {
    const val NORMAL = "NORMAL"
    const val SPREAD = "SPREAD"
    const val EXCLUDE = "EXCLUDE"
    val ALL: List<String> = listOf(NORMAL, SPREAD, EXCLUDE)

    fun isValid(mode: String?): Boolean = mode in ALL

    fun label(mode: String?): String = when (mode) {
        SPREAD -> "本月均摊"
        EXCLUDE -> "非本月预算"
        else -> "计入本月"
    }
}

/**
 * 标准交易对象。金额统一以「分」存储（Long），避免浮点误差；
 * 时间为 epoch 毫秒；timeInferred 标记时间是否取采集时刻（页面未给出交易时间时的降级处理）。
 * linkId / settleKind：收入记录关联原消费（退款、AA 回款），用于计算净支出；
 * aaPeople：支出记录的 AA 分摊人数（≥1，仅作分摊参考）；budgetMode：该笔支出对月度预算的占用方式。
 */
data class Transaction(
    val id: Long = 0L,
    val amountCents: Long,
    val type: TxType,
    val merchant: String,
    val txnTime: Long,
    val paymentMethod: String,
    val source: TxSource,
    val category: String,
    val remark: String,
    val status: TxStatus,
    val rawText: String = "",
    val origin: Origin = Origin.MANUAL,
    val timeInferred: Boolean = false,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val linkId: Long = 0L,
    val settleKind: String = SettleKind.NONE,
    val aaPeople: Int = 1,
    val budgetMode: String = BudgetMode.NORMAL
) {
    /** 是否为已关联原消费的退款 / AA 回款 */
    val isSettlement: Boolean get() = type == TxType.INCOME && linkId > 0 && SettleKind.isSettlement(settleKind)
}

/** 分类规则：priority = 1 用户自定义商户规则，priority = 2 内置关键词库 */
data class CategoryRule(
    val id: Long = 0L,
    val keyword: String,
    val category: String,
    val priority: Int
) {
    companion object {
        const val PRIORITY_USER = 1
        const val PRIORITY_BUILTIN = 2
    }
}

/** 采集模块输出的一次交易观察结果（尚未去重、分类、入库） */
data class Observation(
    val source: TxSource,
    val type: TxType,
    val amountCents: Long,
    val merchant: String,
    val paymentMethod: String,
    val txnTime: Long,
    val timeInferred: Boolean,
    val origin: Origin,
    val rawText: String,
    val observedAt: Long
)

/** 入库结果 */
data class IngestResult(
    val id: Long,
    val inserted: Boolean,
    val statusChanged: Boolean,
    val status: TxStatus,
    val category: String,
    val changed: Boolean
)

data class MonthSummary(
    val incomeCents: Long,
    val expenseCents: Long,
    val pendingCount: Int
) {
    val balanceCents: Long get() = incomeCents - expenseCents
}

data class CategoryStat(val category: String, val totalCents: Long)

/** 商家统计的一行：count 笔数，grossCents 原始支出合计，netCents 扣除关联退款/AA 回款后的净支出，avgCents 客单价 */
data class MerchantStat(
    val merchant: String,
    val count: Int,
    val grossCents: Long,
    val netCents: Long,
    val avgCents: Long
)

/** 月度预算状态：todayAvailableCents 为今日可花金额（剩余预算按本月剩余天数均分，向下取整到分） */
data class BudgetState(
    val budgetCents: Long,
    val spentCents: Long,
    val remainingCents: Long,
    val remainingDays: Int,
    val todayAvailableCents: Long,
    val usagePercent: Int,
    val monthTitle: String
)
