package com.personal.autoledger.data

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.personal.autoledger.core.CategoryEngine
import com.personal.autoledger.core.DedupePolicy
import com.personal.autoledger.core.MergePolicy
import com.personal.autoledger.model.BudgetMode
import com.personal.autoledger.model.Categories
import com.personal.autoledger.model.CategoryRule
import com.personal.autoledger.model.CategoryStat
import com.personal.autoledger.model.IngestResult
import com.personal.autoledger.model.MonthSummary
import com.personal.autoledger.model.Observation
import com.personal.autoledger.model.Origin
import com.personal.autoledger.model.SettleKind
import com.personal.autoledger.model.Transaction
import com.personal.autoledger.model.TxSource
import com.personal.autoledger.model.TxStatus
import com.personal.autoledger.model.TxType
import com.personal.autoledger.parse.FieldCleaner

/**
 * 交易与规则的数据访问层。
 * 所有写操作都在 SQLite 事务中完成，保证「去重合并 + 分类 + 入库」的原子性；
 * 写方法统一在 writeLock 上同步，避免服务线程与界面线程相互覆盖。
 */
class LedgerDao(private val helper: DbHelper) {

    private val writeLock = Any()

    private fun db(): SQLiteDatabase = helper.writableDatabase

    // ---------------------------------------------------------------- 采集入库

    /**
     * 处理一次采集观察：去重 → 合并或新增 → 分类 → 入库，全程单事务。
     * 任何异常都会回滚整个事务，不会留下半截或错误账目。
     */
    fun ingest(obs: Observation): IngestResult = synchronized(writeLock) {
        if (obs.amountCents <= 0) throw IllegalArgumentException("金额必须大于 0")
        val database = db()
        database.beginTransaction()
        try {
            val window = DedupePolicy.windowFor(obs)
            val candidates = queryMatchCandidates(database, obs, obs.txnTime - window, obs.txnTime + window)
            val match = DedupePolicy.choose(candidates, obs)
            val rules = loadRules(database)
            val classifier: (String) -> String? = { merchant ->
                CategoryEngine.classify(merchant, obs.type, rules.first, rules.second)
            }
            val result: IngestResult
            if (match != null) {
                val merged = MergePolicy.merge(match, obs, classifier)
                val changed = merged != match
                if (changed) {
                    val cv = ContentValues().apply {
                        put("merchant", merged.merchant)
                        put("payment_method", merged.paymentMethod)
                        put("txn_time", merged.txnTime)
                        put("time_inferred", if (merged.timeInferred) 1 else 0)
                        put("category", merged.category)
                        put("status", merged.status.code)
                        put("remark", merged.remark)
                        put("raw_text", merged.rawText)
                        put("updated_at", obs.observedAt)
                    }
                    database.update(DbHelper.TABLE_TXN, cv, "id = ?", arrayOf(match.id.toString()))
                }
                result = IngestResult(
                    id = match.id,
                    inserted = false,
                    statusChanged = match.status != merged.status,
                    status = merged.status,
                    category = merged.category,
                    changed = changed
                )
            } else {
                val category = classifier(obs.merchant)
                val status = if (category != null && obs.merchant.isNotBlank()) TxStatus.CONFIRMED else TxStatus.PENDING
                val remark = if (obs.timeInferred) "交易时间取采集时刻" else ""
                val entity = Transaction(
                    amountCents = obs.amountCents,
                    type = obs.type,
                    merchant = obs.merchant,
                    txnTime = obs.txnTime,
                    paymentMethod = obs.paymentMethod,
                    source = obs.source,
                    category = category ?: Categories.DEFAULT,
                    remark = remark,
                    status = status,
                    rawText = obs.rawText,
                    origin = obs.origin,
                    timeInferred = obs.timeInferred,
                    createdAt = obs.observedAt,
                    updatedAt = obs.observedAt
                )
                val id = database.insertOrThrow(DbHelper.TABLE_TXN, null, toValues(entity))
                result = IngestResult(
                    id = id,
                    inserted = true,
                    statusChanged = status == TxStatus.CONFIRMED,
                    status = status,
                    category = entity.category,
                    changed = true
                )
            }
            database.setTransactionSuccessful()
            result
        } finally {
            database.endTransaction()
        }
    }

    private fun queryMatchCandidates(
        database: SQLiteDatabase,
        obs: Observation,
        from: Long,
        to: Long
    ): List<Transaction> {
        val list = ArrayList<Transaction>()
        // 银行卡通知同属 BANK 来源：必须同一张卡（支付方式）才视为同一笔候选，避免不同银行卡同额误合并
        database.rawQuery(
            "SELECT $COLUMNS FROM ${DbHelper.TABLE_TXN} WHERE source = ? AND type = ? AND amount_cents = ? " +
                "AND txn_time BETWEEN ? AND ? AND (source != ? OR payment_method = ?)",
            arrayOf(
                obs.source.code, obs.type.code, obs.amountCents.toString(), from.toString(), to.toString(),
                TxSource.BANK.code, obs.paymentMethod
            )
        ).use { c ->
            while (c.moveToNext()) list.add(readTransaction(c))
        }
        return list
    }

    // ---------------------------------------------------------------- 查询

    fun getById(id: Long): Transaction? {
        db().rawQuery("SELECT $COLUMNS FROM ${DbHelper.TABLE_TXN} WHERE id = ?", arrayOf(id.toString())).use { c ->
            return if (c.moveToFirst()) readTransaction(c) else null
        }
    }

    /** 流水列表：按交易时间倒序，可按类型、分类筛选 */
    fun queryTransactions(type: TxType? = null, category: String? = null): List<Transaction> {
        val where = ArrayList<String>()
        val args = ArrayList<String>()
        if (type != null) {
            where.add("type = ?")
            args.add(type.code)
        }
        if (category != null) {
            where.add("category = ?")
            args.add(category)
        }
        val clause = if (where.isEmpty()) "" else "WHERE " + where.joinToString(" AND ")
        val list = ArrayList<Transaction>()
        db().rawQuery(
            "SELECT $COLUMNS FROM ${DbHelper.TABLE_TXN} $clause ORDER BY txn_time DESC, id DESC",
            args.toTypedArray()
        ).use { c ->
            while (c.moveToNext()) list.add(readTransaction(c))
        }
        return list
    }

    fun queryPending(): List<Transaction> {
        val list = ArrayList<Transaction>()
        db().rawQuery(
            "SELECT $COLUMNS FROM ${DbHelper.TABLE_TXN} WHERE status = ? ORDER BY txn_time DESC, id DESC",
            arrayOf(TxStatus.PENDING.code)
        ).use { c ->
            while (c.moveToNext()) list.add(readTransaction(c))
        }
        return list
    }

    fun queryAll(): List<Transaction> = queryTransactions()

    /**
     * 账单页组合筛选：类型、分类、时间区间 [startMs, endMs)、关键词（商户 / 分类 / 支付方式 / 备注）。
     * 所有条件都可为空；结果按交易时间倒序。
     */
    fun queryTransactionsFiltered(
        type: TxType? = null,
        category: String? = null,
        startMs: Long? = null,
        endMs: Long? = null,
        keyword: String? = null
    ): List<Transaction> {
        val where = ArrayList<String>()
        val args = ArrayList<String>()
        if (type != null) {
            where.add("type = ?")
            args.add(type.code)
        }
        if (category != null) {
            where.add("category = ?")
            args.add(category)
        }
        if (startMs != null) {
            where.add("txn_time >= ?")
            args.add(startMs.toString())
        }
        if (endMs != null) {
            where.add("txn_time < ?")
            args.add(endMs.toString())
        }
        val kw = keyword?.trim().orEmpty()
        if (kw.isNotEmpty()) {
            // 转义 LIKE 通配符，避免用户输入的 % _ 被当作模式
            val escaped = kw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
            val pattern = "%$escaped%"
            where.add("(merchant LIKE ? ESCAPE '\\' OR category LIKE ? ESCAPE '\\' OR payment_method LIKE ? ESCAPE '\\' OR remark LIKE ? ESCAPE '\\')")
            repeat(4) { args.add(pattern) }
        }
        val clause = if (where.isEmpty()) "" else "WHERE " + where.joinToString(" AND ")
        val list = ArrayList<Transaction>()
        db().rawQuery(
            "SELECT $COLUMNS FROM ${DbHelper.TABLE_TXN} $clause ORDER BY txn_time DESC, id DESC",
            args.toTypedArray()
        ).use { c ->
            while (c.moveToNext()) list.add(readTransaction(c))
        }
        return list
    }

    /** 最近 N 条记录（含待确认），按交易时间倒序 */
    fun recentTransactions(limit: Int): List<Transaction> {
        if (limit <= 0) return emptyList()
        val list = ArrayList<Transaction>()
        db().rawQuery(
            "SELECT $COLUMNS FROM ${DbHelper.TABLE_TXN} ORDER BY txn_time DESC, id DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) list.add(readTransaction(c))
        }
        return list
    }

    /** 指定区间内已入账的全部交易（按时间正序），用于统计页图表聚合 */
    fun confirmedBetween(startMs: Long, endMs: Long): List<Transaction> {
        val list = ArrayList<Transaction>()
        db().rawQuery(
            "SELECT $COLUMNS FROM ${DbHelper.TABLE_TXN} WHERE status = ? AND txn_time >= ? AND txn_time < ? ORDER BY txn_time ASC, id ASC",
            arrayOf(TxStatus.CONFIRMED.code, startMs.toString(), endMs.toString())
        ).use { c ->
            while (c.moveToNext()) list.add(readTransaction(c))
        }
        return list
    }

    fun transactionCount(): Int {
        db().rawQuery("SELECT COUNT(*) FROM ${DbHelper.TABLE_TXN}", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun userRuleCount(): Int {
        db().rawQuery(
            "SELECT COUNT(*) FROM ${DbHelper.TABLE_RULES} WHERE priority = ?",
            arrayOf(CategoryRule.PRIORITY_USER.toString())
        ).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun pendingCount(): Int {
        db().rawQuery("SELECT COUNT(*) FROM ${DbHelper.TABLE_TXN} WHERE status = ?", arrayOf(TxStatus.PENDING.code)).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    /**
     * 月度统计（只统计已入账记录）：
     * - 收入 = 普通收入，不含已关联原消费的退款 / AA 回款；
     * - 支出 = 净支出 = 当月支出 − 当月关联退款 / AA 回款；
     * - 待确认笔数为全部未确认数量。
     */
    fun monthSummary(startMs: Long, endMs: Long): MonthSummary {
        var income = 0L
        var expense = 0L
        db().rawQuery(
            "SELECT " +
                "COALESCE(SUM(CASE WHEN type = ? AND (link_id = 0 OR settle_kind = '') THEN amount_cents ELSE 0 END), 0), " +
                "COALESCE(SUM(CASE WHEN type = ? THEN amount_cents " +
                "WHEN type = ? AND link_id > 0 AND settle_kind IN (?, ?) THEN -amount_cents ELSE 0 END), 0) " +
                "FROM ${DbHelper.TABLE_TXN} WHERE status = ? AND txn_time >= ? AND txn_time < ?",
            arrayOf(
                TxType.INCOME.code, TxType.EXPENSE.code, TxType.INCOME.code,
                SettleKind.REFUND, SettleKind.AA_REPAY,
                TxStatus.CONFIRMED.code, startMs.toString(), endMs.toString()
            )
        ).use { c ->
            if (c.moveToFirst()) {
                income = c.getLong(0)
                expense = c.getLong(1)
            }
        }
        return MonthSummary(income, expense, pendingCount())
    }

    /**
     * 指定区间内已入账支出按分类汇总（净支出口径）：关联退款 / AA 回款冲减原消费所属分类；
     * 若原消费已被删除，该笔关联回款不再计入分类统计（无法归属到任何分类）。
     * 金额从高到低，净额 ≤ 0 的分类不展示。
     */
    fun categoryStats(startMs: Long, endMs: Long): List<CategoryStat> {
        val list = ArrayList<CategoryStat>()
        val sql = "SELECT cat, SUM(amt) AS total FROM (" +
            "SELECT category AS cat, amount_cents AS amt FROM ${DbHelper.TABLE_TXN} " +
            "WHERE status = ? AND type = ? AND txn_time >= ? AND txn_time < ? " +
            "UNION ALL " +
            "SELECT o.category AS cat, -t.amount_cents AS amt FROM ${DbHelper.TABLE_TXN} t " +
            "JOIN ${DbHelper.TABLE_TXN} o ON o.id = t.link_id " +
            "WHERE t.status = ? AND t.type = ? AND t.link_id > 0 AND t.settle_kind IN (?, ?) " +
            "AND t.txn_time >= ? AND t.txn_time < ?" +
            ") GROUP BY cat HAVING SUM(amt) > 0 ORDER BY total DESC, cat ASC"
        db().rawQuery(
            sql,
            arrayOf(
                TxStatus.CONFIRMED.code, TxType.EXPENSE.code, startMs.toString(), endMs.toString(),
                TxStatus.CONFIRMED.code, TxType.INCOME.code, SettleKind.REFUND, SettleKind.AA_REPAY,
                startMs.toString(), endMs.toString()
            )
        ).use { c ->
            while (c.moveToNext()) list.add(CategoryStat(c.getString(0), c.getLong(1)))
        }
        return list
    }

    // ---------------------------------------------------------------- 修改与删除

    /** 仅修改分类；saveRule=true 时把「商户 → 分类」保存为用户自定义规则 */
    fun updateCategory(id: Long, category: String, saveRule: Boolean): Boolean = synchronized(writeLock) {
        val txn = getById(id) ?: return false
        if (!Categories.isValidFor(txn.type, category)) return false
        val database = db()
        database.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("category", category)
                put("updated_at", System.currentTimeMillis())
            }
            database.update(DbHelper.TABLE_TXN, cv, "id = ?", arrayOf(id.toString()))
            if (saveRule) upsertUserRule(database, txn.merchant, category)
            database.setTransactionSuccessful()
            true
        } finally {
            database.endTransaction()
        }
    }

    /**
     * 详情页保存（流水页）。只更新编辑字段，不改变入账状态：
     * 待确认记录必须在「待确认」页点击「确认入账」后才会转为已入账。
     * @return 保存后的状态；校验失败返回 null
     */
    fun updateTransaction(
        id: Long,
        merchant: String,
        amountCents: Long,
        category: String,
        paymentMethod: String,
        remark: String,
        saveRule: Boolean
    ): TxStatus? = synchronized(writeLock) {
        if (amountCents <= 0) return null
        val existing = getById(id) ?: return null
        if (!Categories.isValidFor(existing.type, category)) return null
        if (existing.isSettlement) {
            // 关联到原消费的退款 / AA 回款：合计不能超过原消费金额
            val original = getById(existing.linkId) ?: return null
            val others = linkedSettlements(existing.linkId).filter { it.id != existing.id }.sumOf { it.amountCents }
            if (amountCents + others > original.amountCents) return null
        }
        val cleanMerchant = FieldCleaner.cleanMerchant(merchant)
        val cleanMethod = FieldCleaner.cleanPaymentMethod(paymentMethod)
        val status = existing.status
        val database = db()
        database.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("merchant", cleanMerchant)
                put("amount_cents", amountCents)
                put("category", category)
                put("payment_method", cleanMethod)
                put("remark", remark.trim().take(200))
                put("status", status.code)
                put("updated_at", System.currentTimeMillis())
            }
            database.update(DbHelper.TABLE_TXN, cv, "id = ?", arrayOf(id.toString()))
            if (saveRule) upsertUserRule(database, cleanMerchant, category)
            database.setTransactionSuccessful()
            status
        } finally {
            database.endTransaction()
        }
    }

    /**
     * 待确认页「确认入账」：写入人工校正后的金额/商户/时间/分类与支付方式，状态改为已入账。
     * @return 是否成功（金额、商户、分类任一非法即失败）
     */
    fun confirmPending(
        id: Long,
        merchant: String,
        amountCents: Long,
        txnTime: Long,
        category: String,
        paymentMethod: String,
        remark: String,
        saveRule: Boolean
    ): Boolean = synchronized(writeLock) {
        if (amountCents <= 0) return false
        val existing = getById(id) ?: return false
        val cleanMerchant = FieldCleaner.cleanMerchant(merchant)
        if (cleanMerchant.isBlank()) return false
        if (!Categories.isValidFor(existing.type, category)) return false
        val database = db()
        database.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("merchant", cleanMerchant)
                put("amount_cents", amountCents)
                put("txn_time", txnTime)
                put("time_inferred", 0)
                put("category", category)
                put("payment_method", FieldCleaner.cleanPaymentMethod(paymentMethod))
                put("remark", remark.trim().take(200))
                put("status", TxStatus.CONFIRMED.code)
                put("updated_at", System.currentTimeMillis())
            }
            database.update(DbHelper.TABLE_TXN, cv, "id = ?", arrayOf(id.toString()))
            if (saveRule) upsertUserRule(database, cleanMerchant, category)
            database.setTransactionSuccessful()
            true
        } finally {
            database.endTransaction()
        }
    }

    fun deleteTransaction(id: Long): Boolean = synchronized(writeLock) {
        db().delete(DbHelper.TABLE_TXN, "id = ?", arrayOf(id.toString())) > 0
    }

    // ---------------------------------------------------------------- 待确认批量处理

    /**
     * 批量确认入账：按记录现有字段直接转为已入账，不修改金额、商户、时间与分类。
     * 金额 ≤ 0、商户为空或分类与类型不匹配的记录无法自动确认，计入 skipped 由用户逐条编辑。
     * 全部记录在同一个事务内完成，不会出现「部分入账」的中间状态。
     */
    fun confirmPendingBatch(ids: List<Long>, saveRule: Boolean = false): BatchResult = synchronized(writeLock) {
        if (ids.isEmpty()) return BatchResult(0, 0)
        val database = db()
        val now = System.currentTimeMillis()
        database.beginTransaction()
        try {
            var ok = 0
            var skipped = 0
            for (id in ids) {
                val txn = getById(id)
                val merchant = FieldCleaner.cleanMerchant(txn?.merchant.orEmpty())
                if (txn == null || txn.status != TxStatus.PENDING || txn.amountCents <= 0 ||
                    merchant.isEmpty() || !Categories.isValidFor(txn.type, txn.category)
                ) {
                    skipped++
                    continue
                }
                val cv = ContentValues().apply {
                    put("merchant", merchant)
                    put("status", TxStatus.CONFIRMED.code)
                    put("updated_at", now)
                }
                if (database.update(DbHelper.TABLE_TXN, cv, "id = ?", arrayOf(id.toString())) > 0) {
                    if (saveRule) upsertUserRule(database, merchant, txn.category)
                    ok++
                } else {
                    skipped++
                }
            }
            database.setTransactionSuccessful()
            BatchResult(ok, skipped)
        } finally {
            database.endTransaction()
        }
    }

    /**
     * 批量改分类：只改分类，不动金额与入账状态。
     * 分类与记录类型不匹配（例如给收入记录设「餐饮美食」）的记录跳过。
     * @param saveRule 为每条记录的非空商户写入「商户 → 分类」用户规则，下次采集自动归类
     */
    fun updateCategoryBatch(
        ids: List<Long>,
        category: String,
        saveRule: Boolean = false
    ): BatchResult = synchronized(writeLock) {
        if (ids.isEmpty()) return BatchResult(0, 0)
        if (category !in Categories.ALL) return BatchResult(0, ids.size)
        val database = db()
        val now = System.currentTimeMillis()
        database.beginTransaction()
        try {
            var ok = 0
            var skipped = 0
            for (id in ids) {
                val txn = getById(id)
                if (txn == null || !Categories.isValidFor(txn.type, category)) {
                    skipped++
                    continue
                }
                val cv = ContentValues().apply {
                    put("category", category)
                    put("updated_at", now)
                }
                if (database.update(DbHelper.TABLE_TXN, cv, "id = ?", arrayOf(id.toString())) > 0) {
                    if (saveRule) upsertUserRule(database, FieldCleaner.cleanMerchant(txn.merchant), category)
                    ok++
                } else {
                    skipped++
                }
            }
            database.setTransactionSuccessful()
            BatchResult(ok, skipped)
        } finally {
            database.endTransaction()
        }
    }

    /**
     * 从选中的记录一键生成「商户 → 分类」用户规则（优先级最高）。
     * 同一商户（忽略大小写与首尾空白）只生成一条规则，取最先出现的分类；
     * 商户为空或分类不在分类体系内的记录跳过。
     */
    fun generateRulesBatch(ids: List<Long>): BatchResult = synchronized(writeLock) {
        if (ids.isEmpty()) return BatchResult(0, 0)
        val database = db()
        database.beginTransaction()
        try {
            val handled = HashSet<String>()
            var ok = 0
            var skipped = 0
            for (id in ids) {
                val txn = getById(id)
                val merchant = FieldCleaner.cleanMerchant(txn?.merchant.orEmpty())
                if (merchant.isEmpty() || txn == null || txn.category !in Categories.ALL) {
                    skipped++
                    continue
                }
                val key = merchant.lowercase()
                if (!handled.add(key)) continue
                upsertUserRule(database, merchant, txn.category)
                ok++
            }
            database.setTransactionSuccessful()
            BatchResult(ok, skipped)
        } finally {
            database.endTransaction()
        }
    }

    /** 批量删除记录（含已入账与待确认）；返回实际删除条数 */
    fun deleteTransactions(ids: List<Long>): Int = synchronized(writeLock) {
        if (ids.isEmpty()) return 0
        val database = db()
        database.beginTransaction()
        try {
            var deleted = 0
            for (id in ids) {
                deleted += database.delete(DbHelper.TABLE_TXN, "id = ?", arrayOf(id.toString()))
            }
            database.setTransactionSuccessful()
            deleted
        } finally {
            database.endTransaction()
        }
    }

    /** 某商户是否已有用户自定义规则（供「一键生成规则」去重提示） */
    fun hasUserRule(keyword: String): Boolean {
        val kw = keyword.trim()
        if (kw.isEmpty()) return false
        db().rawQuery(
            "SELECT COUNT(*) FROM ${DbHelper.TABLE_RULES} WHERE priority = ? AND keyword = ?",
            arrayOf(CategoryRule.PRIORITY_USER.toString(), kw)
        ).use { c ->
            return if (c.moveToFirst()) c.getInt(0) > 0 else false
        }
    }

    /** 清空全部交易记录与商家合并别名（不影响分类规则与关键词库）；返回删除条数 */
    fun clearAllTransactions(): Int = synchronized(writeLock) {
        val deleted = db().delete(DbHelper.TABLE_TXN, null, null)
        db().delete(DbHelper.TABLE_ALIAS, null, null)
        deleted
    }

    /**
     * 从 CSV 备份恢复：在单个事务中批量插入，任何一条失败则整体回滚，避免恢复出半截数据。
     * 跳过金额非法或分类与类型不匹配的记录（不猜测），返回成功写入条数；失败抛出异常由调用方提示。
     */
    fun importTransactions(rows: List<Transaction>): Int = synchronized(writeLock) {
        if (rows.isEmpty()) return 0
        val database = db()
        database.beginTransaction()
        try {
            var inserted = 0
            for (raw in rows) {
                if (raw.amountCents <= 0) continue
                if (!Categories.isValidFor(raw.type, raw.category)) continue
                val entity = raw.copy(
                    merchant = FieldCleaner.cleanMerchant(raw.merchant),
                    paymentMethod = FieldCleaner.cleanPaymentMethod(raw.paymentMethod),
                    remark = raw.remark.trim().take(200)
                )
                val id = database.insertOrThrow(DbHelper.TABLE_TXN, null, toValues(entity))
                if (id != -1L) inserted++
            }
            database.setTransactionSuccessful()
            inserted
        } finally {
            database.endTransaction()
        }
    }

    // ---------------------------------------------------------------- 手动记账、结算关联与预算

    /**
     * 手动记一笔（来源固定 MANUAL，状态为已入账）。金额、分类、时间由调用方校验；
     * 返回新记录 id，失败返回 -1。
     */
    fun addManualTransaction(txn: Transaction): Long = synchronized(writeLock) {
        if (txn.amountCents <= 0) return -1
        if (!Categories.isValidFor(txn.type, txn.category)) return -1
        val now = System.currentTimeMillis()
        val entity = txn.copy(
            merchant = FieldCleaner.cleanMerchant(txn.merchant).ifBlank { "未填写商户" },
            paymentMethod = FieldCleaner.cleanPaymentMethod(txn.paymentMethod),
            remark = txn.remark.trim().take(200),
            status = TxStatus.CONFIRMED,
            origin = Origin.MANUAL,
            timeInferred = false,
            linkId = 0,
            settleKind = SettleKind.NONE,
            aaPeople = 1,
            budgetMode = BudgetMode.NORMAL,
            rawText = "",
            createdAt = now,
            updatedAt = now
        )
        db().insertOrThrow(DbHelper.TABLE_TXN, null, toValues(entity))
    }

    /**
     * 疑似重复检测（手动记账保存前提示）：同类型、同金额、交易时间相差不超过 windowMs 的其他记录。
     * @param excludeId 编辑场景排除自身；新建传 0
     */
    fun findPotentialDuplicates(
        type: TxType,
        amountCents: Long,
        txnTime: Long,
        windowMs: Long = 3 * 60 * 1000L,
        excludeId: Long = 0L
    ): List<Transaction> {
        val list = ArrayList<Transaction>()
        db().rawQuery(
            "SELECT $COLUMNS FROM ${DbHelper.TABLE_TXN} WHERE type = ? AND amount_cents = ? " +
                "AND txn_time >= ? AND txn_time <= ? AND id != ? ORDER BY ABS(txn_time - ?) ASC, id ASC",
            arrayOf(
                type.code, amountCents.toString(), (txnTime - windowMs).toString(),
                (txnTime + windowMs).toString(), excludeId.toString(), txnTime.toString()
            )
        ).use { c ->
            while (c.moveToNext()) list.add(readTransaction(c))
        }
        return list
    }

    /** 原消费当前已关联的退款 / AA 回款列表 */
    fun linkedSettlements(expenseId: Long): List<Transaction> {
        if (expenseId <= 0) return emptyList()
        val list = ArrayList<Transaction>()
        db().rawQuery(
            "SELECT $COLUMNS FROM ${DbHelper.TABLE_TXN} WHERE link_id = ? AND type = ? AND settle_kind IN (?, ?) ORDER BY txn_time ASC, id ASC",
            arrayOf(expenseId.toString(), TxType.INCOME.code, SettleKind.REFUND, SettleKind.AA_REPAY)
        ).use { c ->
            while (c.moveToNext()) list.add(readTransaction(c))
        }
        return list
    }

    /**
     * 把一笔已入账收入关联到一笔已入账支出（退款或 AA 回款）：
     * 两者状态都必须是已入账；同一笔支出累计关联金额不能超过支出金额；一笔收入只能关联一笔支出。
     */
    fun linkSettlement(incomeId: Long, expenseId: Long, kind: String): Boolean = synchronized(writeLock) {
        if (!SettleKind.isSettlement(kind)) return false
        val income = getById(incomeId) ?: return false
        val expense = getById(expenseId) ?: return false
        if (income.type != TxType.INCOME || income.status != TxStatus.CONFIRMED) return false
        if (expense.type != TxType.EXPENSE || expense.status != TxStatus.CONFIRMED) return false
        if (income.linkId != 0L) return false
        val existing = linkedSettlements(expenseId).filter { it.id != incomeId }.sumOf { it.amountCents }
        if (existing + income.amountCents > expense.amountCents) return false
        val cv = ContentValues().apply {
            put("link_id", expenseId)
            put("settle_kind", kind)
            put("updated_at", System.currentTimeMillis())
        }
        db().update(DbHelper.TABLE_TXN, cv, "id = ?", arrayOf(incomeId.toString())) > 0
    }

    /** 取消收入记录的结算关联，恢复为普通收入 */
    fun unlinkSettlement(incomeId: Long): Boolean = synchronized(writeLock) {
        val cv = ContentValues().apply {
            put("link_id", 0L)
            put("settle_kind", SettleKind.NONE)
            put("updated_at", System.currentTimeMillis())
        }
        db().update(DbHelper.TABLE_TXN, cv, "id = ? AND type = ?", arrayOf(incomeId.toString(), TxType.INCOME.code)) > 0
    }

    /** 设置支出记录对月度预算的占用方式；删除 / 取消关联收入不适用，返回 false */
    fun setBudgetMode(id: Long, mode: String): Boolean = synchronized(writeLock) {
        if (!BudgetMode.isValid(mode)) return false
        val txn = getById(id) ?: return false
        if (txn.type != TxType.EXPENSE) return false
        val cv = ContentValues().apply {
            put("budget_mode", mode)
            put("updated_at", System.currentTimeMillis())
        }
        db().update(DbHelper.TABLE_TXN, cv, "id = ?", arrayOf(id.toString())) > 0
    }

    /** 设置支出记录的 AA 分摊人数（1..20，1 表示不拆分） */
    fun setAaPeople(id: Long, people: Int): Boolean = synchronized(writeLock) {
        if (people !in 1..20) return false
        val txn = getById(id) ?: return false
        if (txn.type != TxType.EXPENSE) return false
        val cv = ContentValues().apply {
            put("aa_people", people)
            put("updated_at", System.currentTimeMillis())
        }
        db().update(DbHelper.TABLE_TXN, cv, "id = ?", arrayOf(id.toString())) > 0
    }

    /** 全部商家合并别名（alias → canonical） */
    fun getMerchantAliases(): Map<String, String> {
        val map = HashMap<String, String>()
        db().rawQuery("SELECT alias, canonical FROM ${DbHelper.TABLE_ALIAS}", null).use { c ->
            while (c.moveToNext()) map[c.getString(0)] = c.getString(1)
        }
        return map
    }

    /**
     * 把 source 商家合并到 target（source → target）：只影响商家统计与后续展示口径，
     * 不修改任何账单的原始商户名与分类；同时把原先指向 source 的别名链一并改为指向 target。
     */
    fun mergeMerchant(source: String, target: String): Boolean = synchronized(writeLock) {
        val from = source.trim()
        val to = target.trim()
        if (from.isEmpty() || to.isEmpty() || from == to) return false
        val database = db()
        val now = System.currentTimeMillis()
        database.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("alias", from)
                put("canonical", to)
                put("created_at", now)
            }
            database.insertWithOnConflict(DbHelper.TABLE_ALIAS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            database.execSQL(
                "UPDATE ${DbHelper.TABLE_ALIAS} SET canonical = ? WHERE canonical = ?",
                arrayOf(to, from)
            )
            database.setTransactionSuccessful()
            true
        } finally {
            database.endTransaction()
        }
    }

    // ---------------------------------------------------------------- 规则

    fun getRules(priority: Int): List<CategoryRule> {
        val list = ArrayList<CategoryRule>()
        db().rawQuery(
            "SELECT id, keyword, category, priority FROM ${DbHelper.TABLE_RULES} WHERE priority = ? ORDER BY category ASC, keyword ASC",
            arrayOf(priority.toString())
        ).use { c ->
            while (c.moveToNext()) {
                list.add(CategoryRule(c.getLong(0), c.getString(1), c.getString(2), c.getInt(3)))
            }
        }
        return list
    }

    /**
     * 新增/覆盖规则。同一优先级下关键词（忽略大小写）相同则覆盖其分类。
     * @return 是否成功（关键词为空或分类不在分类体系内则失败）
     */
    fun addRule(keyword: String, category: String, priority: Int): Boolean = synchronized(writeLock) {
        val kw = keyword.trim().take(30)
        if (kw.isEmpty()) return false
        if (category !in Categories.ALL) return false
        if (priority != CategoryRule.PRIORITY_USER && priority != CategoryRule.PRIORITY_BUILTIN) return false
        val cv = ContentValues().apply {
            put("keyword", kw)
            put("category", category)
            put("priority", priority)
            put("created_at", System.currentTimeMillis())
        }
        db().insertWithOnConflict(DbHelper.TABLE_RULES, null, cv, SQLiteDatabase.CONFLICT_REPLACE) != -1L
    }

    fun deleteRule(id: Long): Boolean = synchronized(writeLock) {
        db().delete(DbHelper.TABLE_RULES, "id = ?", arrayOf(id.toString())) > 0
    }

    private fun upsertUserRule(database: SQLiteDatabase, merchant: String, category: String) {
        val kw = merchant.trim().take(30)
        if (kw.isEmpty() || category !in Categories.ALL) return
        val cv = ContentValues().apply {
            put("keyword", kw)
            put("category", category)
            put("priority", CategoryRule.PRIORITY_USER)
            put("created_at", System.currentTimeMillis())
        }
        database.insertWithOnConflict(DbHelper.TABLE_RULES, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** 一次性读取用户规则与内置规则，供分类使用 */
    private fun loadRules(database: SQLiteDatabase): Pair<List<CategoryRule>, List<CategoryRule>> {
        val user = ArrayList<CategoryRule>()
        val builtin = ArrayList<CategoryRule>()
        database.rawQuery(
            "SELECT id, keyword, category, priority FROM ${DbHelper.TABLE_RULES} ORDER BY id ASC", null
        ).use { c ->
            while (c.moveToNext()) {
                val rule = CategoryRule(c.getLong(0), c.getString(1), c.getString(2), c.getInt(3))
                if (rule.priority == CategoryRule.PRIORITY_USER) user.add(rule) else builtin.add(rule)
            }
        }
        return user to builtin
    }

    // ---------------------------------------------------------------- 映射

    private fun toValues(t: Transaction): ContentValues = ContentValues().apply {
        put("amount_cents", t.amountCents)
        put("type", t.type.code)
        put("merchant", t.merchant)
        put("txn_time", t.txnTime)
        put("payment_method", t.paymentMethod)
        put("source", t.source.code)
        put("category", t.category)
        put("remark", t.remark)
        put("status", t.status.code)
        put("raw_text", t.rawText)
        put("origin", t.origin.code)
        put("time_inferred", if (t.timeInferred) 1 else 0)
        put("created_at", t.createdAt)
        put("updated_at", t.updatedAt)
        put("link_id", t.linkId)
        put("settle_kind", if (SettleKind.isSettlement(t.settleKind)) t.settleKind else SettleKind.NONE)
        put("aa_people", t.aaPeople.coerceIn(1, 20))
        put("budget_mode", if (BudgetMode.isValid(t.budgetMode)) t.budgetMode else BudgetMode.NORMAL)
    }

    private fun readTransaction(c: Cursor): Transaction = Transaction(
        id = c.getLong(0),
        amountCents = c.getLong(1),
        type = TxType.fromCode(c.getString(2)) ?: TxType.EXPENSE,
        merchant = c.getString(3),
        txnTime = c.getLong(4),
        paymentMethod = c.getString(5),
        source = TxSource.fromCode(c.getString(6)) ?: TxSource.WECHAT,
        category = c.getString(7),
        remark = c.getString(8),
        status = TxStatus.fromCode(c.getString(9)) ?: TxStatus.PENDING,
        rawText = c.getString(10),
        origin = Origin.fromCode(c.getString(11)) ?: Origin.MANUAL,
        timeInferred = c.getInt(12) != 0,
        createdAt = c.getLong(13),
        updatedAt = c.getLong(14),
        linkId = c.getLong(15),
        settleKind = c.getString(16),
        aaPeople = c.getInt(17),
        budgetMode = c.getString(18)
    )

    companion object {
        private const val COLUMNS =
            "id, amount_cents, type, merchant, txn_time, payment_method, source, category, remark, status, raw_text, origin, time_inferred, created_at, updated_at, link_id, settle_kind, aa_people, budget_mode"
    }
}

/** 批量处理结果：成功处理与因校验不通过被跳过的条数 */
data class BatchResult(val ok: Int, val skipped: Int) {
    val total: Int get() = ok + skipped
}
