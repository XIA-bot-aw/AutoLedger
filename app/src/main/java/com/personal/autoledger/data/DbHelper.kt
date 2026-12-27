package com.personal.autoledger.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.personal.autoledger.core.CategoryEngine
import com.personal.autoledger.model.CategoryRule

/**
 * SQLite 数据库：transactions（交易流水）+ rules（分类规则 / 关键词库）+ merchant_alias（商家合并别名）。
 * 使用 Android 系统自带 SQLiteOpenHelper，不引入 Room 或任何第三方库。
 * v2：交易表新增结算关联 / AA 人数 / 预算方式字段，并新增商家别名表；升级时用 ALTER TABLE 保留全部旧数据。
 */
class DbHelper(
    context: Context,
    private val dbName: String = DB_NAME
) : SQLiteOpenHelper(context.applicationContext, dbName, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(CREATE_TRANSACTIONS)
        db.execSQL(CREATE_RULES)
        db.execSQL(CREATE_ALIAS)
        db.execSQL(CREATE_INDEX_TIME)
        db.execSQL(CREATE_INDEX_MATCH)
        db.execSQL(CREATE_INDEX_RULES_UNIQUE)
        seedBuiltinRules(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            // v1 → v2：增量加列与建表，不重建表，旧账目全部保留
            db.execSQL("ALTER TABLE $TABLE_TXN ADD COLUMN link_id INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE $TABLE_TXN ADD COLUMN settle_kind TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE $TABLE_TXN ADD COLUMN aa_people INTEGER NOT NULL DEFAULT 1")
            db.execSQL("ALTER TABLE $TABLE_TXN ADD COLUMN budget_mode TEXT NOT NULL DEFAULT 'NORMAL'")
            db.execSQL(CREATE_ALIAS)
        }
    }

    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // 仅本地个人数据：降级时重建空库（正常情况下不会发生降级安装）
        db.execSQL("DROP TABLE IF EXISTS transactions")
        db.execSQL("DROP TABLE IF EXISTS rules")
        db.execSQL("DROP TABLE IF EXISTS merchant_alias")
        onCreate(db)
    }

    private fun seedBuiltinRules(db: SQLiteDatabase) {
        val now = System.currentTimeMillis()
        var order = 0
        for ((keyword, category) in CategoryEngine.BUILTIN) {
            val cv = ContentValues().apply {
                put("keyword", keyword)
                put("category", category)
                put("priority", CategoryRule.PRIORITY_BUILTIN)
                put("created_at", now + order)
            }
            db.insertWithOnConflict("rules", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
            order++
        }
    }

    companion object {
        const val DB_NAME = "autoledger.db"
        const val DB_VERSION = 2
        const val TABLE_TXN = "transactions"
        const val TABLE_RULES = "rules"
        const val TABLE_ALIAS = "merchant_alias"

        const val SQL_CREATE_TRANSACTIONS = """
            CREATE TABLE transactions (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                amount_cents INTEGER NOT NULL CHECK(amount_cents > 0),
                type TEXT NOT NULL,
                merchant TEXT NOT NULL DEFAULT '',
                txn_time INTEGER NOT NULL,
                payment_method TEXT NOT NULL DEFAULT '',
                source TEXT NOT NULL,
                category TEXT NOT NULL DEFAULT '其他',
                remark TEXT NOT NULL DEFAULT '',
                status TEXT NOT NULL,
                raw_text TEXT NOT NULL DEFAULT '',
                origin TEXT NOT NULL DEFAULT 'MANUAL',
                time_inferred INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                link_id INTEGER NOT NULL DEFAULT 0,
                settle_kind TEXT NOT NULL DEFAULT '',
                aa_people INTEGER NOT NULL DEFAULT 1,
                budget_mode TEXT NOT NULL DEFAULT 'NORMAL'
            )
        """
        private const val CREATE_TRANSACTIONS = SQL_CREATE_TRANSACTIONS
        private const val CREATE_RULES = """
            CREATE TABLE rules (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                keyword TEXT NOT NULL,
                category TEXT NOT NULL,
                priority INTEGER NOT NULL,
                created_at INTEGER NOT NULL
            )
        """
        private const val CREATE_ALIAS = """
            CREATE TABLE IF NOT EXISTS merchant_alias (
                alias TEXT PRIMARY KEY,
                canonical TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
        """
        private const val CREATE_INDEX_TIME = "CREATE INDEX idx_txn_time ON transactions(txn_time DESC)"
        private const val CREATE_INDEX_MATCH =
            "CREATE INDEX idx_txn_match ON transactions(source, type, amount_cents, txn_time)"
        private const val CREATE_INDEX_RULES_UNIQUE =
            "CREATE UNIQUE INDEX idx_rules_unique ON rules(keyword COLLATE NOCASE, priority)"
    }
}
