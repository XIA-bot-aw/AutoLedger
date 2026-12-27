package com.personal.autoledger

import android.app.AlertDialog
import android.content.Context
import android.os.Looper
import android.view.View
import android.widget.TextView
import com.personal.autoledger.core.CsvImporter
import com.personal.autoledger.core.RunLog
import com.personal.autoledger.model.Categories
import com.personal.autoledger.model.Origin
import com.personal.autoledger.model.TxSource
import com.personal.autoledger.model.TxStatus
import com.personal.autoledger.model.TxType
import com.personal.autoledger.ui.LogsActivity
import com.personal.autoledger.ui.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowDialog
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.Calendar
import java.util.TimeZone

/** 账单导入解析（微信 / 支付宝官方账单 + 应用备份）纯逻辑测试，固定时区 Asia/Shanghai */
class BillImportTest {

    private val zone: TimeZone = TimeZone.getTimeZone("Asia/Shanghai")

    private fun at(year: Int, month0: Int, day: Int, hour: Int = 12, minute: Int = 0): Long {
        val cal = Calendar.getInstance(zone)
        cal.clear()
        cal.set(year, month0, day, hour, minute, 0)
        return cal.timeInMillis
    }

    private val wechatCsv = listOf(
        "交易时间,交易类型,交易对方,商品,收/支,金额(元),支付方式,当前状态,交易单号,商户单号,备注",
        "2026-12-20 09:15:00,商户消费,星巴克咖啡,拿铁,支出,￥35.50,零钱,支付成功,1001,2001,",
        "2026-12-20 12:00:00,转账,张三,/,收入,\"1,000.00\",零钱,已收钱,1002,,\"还款\"",
        "2026-12-20 13:00:00,零钱提现,/,/,/,/,零钱,提现成功,1003,,",
        "2026-12-20 14:00:00,商户消费,失败商户,商品,支出,10.00,零钱,交易关闭,1004,,",
        "2026-12-20 15:00:00,商户消费,麦当劳,套餐,支出,25.00,零钱,支付成功,1005,,"
    ).joinToString("\r\n")

    @Test
    fun wechatBill_gbkBytesAutoDetectedAndParsed() {
        val bytes = wechatCsv.toByteArray(Charset.forName("GBK"))
        val result = CsvImporter.parseBytes(bytes, zone)
        assertEquals(CsvImporter.FORMAT_WECHAT, result.format)
        assertEquals(TxSource.WECHAT, result.detectedSource)
        assertEquals(0, result.skipped)
        assertEquals(3, result.rows.size)

        val coffee = result.rows[0]
        assertEquals(TxType.EXPENSE, coffee.type)
        assertEquals(3550L, coffee.amountCents)
        assertEquals("星巴克咖啡", coffee.merchant)
        assertEquals(at(2026, 11, 20, 9, 15), coffee.txnTime)
        assertEquals("零钱", coffee.paymentMethod)
        assertEquals(TxSource.WECHAT, coffee.source)
        assertEquals(Origin.SYNC, coffee.origin)
        assertEquals(TxStatus.CONFIRMED, coffee.status)
        assertEquals(Categories.DEFAULT, coffee.category)

        val salary = result.rows[1]
        assertEquals(TxType.INCOME, salary.type)
        assertEquals(100000L, salary.amountCents)
        assertEquals("张三", salary.merchant)
        assertEquals("还款", salary.remark)
        assertEquals(Categories.OTHER_INCOME, salary.category)

        // 不计收支（/）与交易关闭的行被忽略，既不入账也不计异常
        val mcd = result.rows[2]
        assertEquals("麦当劳", mcd.merchant)
        assertEquals(2500L, mcd.amountCents)
    }

    @Test
    fun wechatBill_utf8BomDecoded() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val bytes = bom + wechatCsv.toByteArray(Charsets.UTF_8)
        val result = CsvImporter.parseBytes(bytes, zone)
        assertEquals(CsvImporter.FORMAT_WECHAT, result.format)
        assertEquals(3, result.rows.size)
    }

    @Test
    fun alipayBill_withPreambleFooterAndNeutralRow() {
        val csv = listOf(
            "支付宝交易记录明细查询",
            "账号:[example@example.com]",
            "---------------------------------交易记录明细列表------------------------------------",
            "交易时间,交易分类,交易对方,对方账号,商品说明,收/支,金额,收/付款方式,交易状态,交易订单号,商家订单号,备注",
            "2026-12-21 08:30:00,交通出行,北京地铁,*,地铁乘车,支出,4.00,招商银行储蓄卡(1234),交易成功,2026122101,,",
            "2026-12-21 09:00:00,转账红包,李四,*,转账,不计收支,50.00,余额,交易成功,2026122102,,",
            "2026-12-21 10:00:00,餐饮美食,瑞幸咖啡,*,咖啡,支出,18.00,余额,交易成功,2026122103,,",
            "2026-12-21 11:00:00,日用百货,失败商户,*,订单,支出,9.90,余额,交易关闭,2026122104,,",
            "------------------------------------------------------------------------------------",
            "导出信息共 4 条记录"
        ).joinToString("\n")
        val result = CsvImporter.parseBytes(csv.toByteArray(Charsets.UTF_8), zone)
        assertEquals(CsvImporter.FORMAT_ALIPAY, result.format)
        assertEquals(TxSource.ALIPAY, result.detectedSource)
        // 文件头尾说明行与交易关闭行都不计入 skipped
        assertEquals(0, result.skipped)
        assertEquals(2, result.rows.size)

        val metro = result.rows[0]
        assertEquals(400L, metro.amountCents)
        assertEquals("北京地铁", metro.merchant)
        assertEquals("招商银行储蓄卡(1234)", metro.paymentMethod)
        assertEquals(at(2026, 11, 21, 8, 30), metro.txnTime)
        assertEquals(TxSource.ALIPAY, metro.source)

        val coffee = result.rows[1]
        assertEquals(1800L, coffee.amountCents)
        assertEquals("瑞幸咖啡", coffee.merchant)
        assertEquals("余额", coffee.paymentMethod)
    }

    @Test
    fun alipayLegacyHeader_detectedWithFullWidthParenthesesAmount() {
        val csv = listOf(
            "支付宝交易记录明细查询",
            "交易号,商家订单号,交易创建时间,付款时间,最近修改时间,交易来源地,类型,交易对方,商品名称,金额（元）,收/支,交易状态,服务费（元）,成功退款（元）,备注,资金状态",
            "2026122201,SH001,2026-12-22 14:20:00,2026-12-22 14:20:05,2026-12-22 14:20:05,支付宝网站,即时到账交易,淘宝商家,日用品,88.00,支出,交易成功,0.00,0.00,,已支出"
        ).joinToString("\n")
        val result = CsvImporter.parseBytes(csv.toByteArray(Charsets.UTF_8), zone)
        assertEquals(CsvImporter.FORMAT_ALIPAY, result.format)
        assertEquals(1, result.rows.size)
        val row = result.rows[0]
        assertEquals(8800L, row.amountCents)
        assertEquals("淘宝商家", row.merchant)
        assertEquals(at(2026, 11, 22, 14, 20), row.txnTime)
    }

    @Test
    fun backupCsv_stillDetectedAsBackup() {
        val csv = "交易时间,类型,金额(元),商户,分类,支付方式,来源,状态,备注\r\n" +
            "2026-12-20 09:15:00,支出,23.50,美团,餐饮美食,零钱,微信支付,已入账,午餐\r\n"
        val result = CsvImporter.parseBytes(csv.toByteArray(Charsets.UTF_8), zone)
        assertEquals(CsvImporter.FORMAT_BACKUP, result.format)
        assertEquals(1, result.rows.size)
        val row = result.rows[0]
        assertEquals(2350L, row.amountCents)
        assertEquals("美团", row.merchant)
        assertEquals(Categories.FOOD, row.category)
    }

    @Test
    fun malformedOfficialRow_countedAsSkipped() {
        val csv = listOf(
            "交易时间,交易类型,交易对方,商品,收/支,金额(元),支付方式,当前状态,交易单号,商户单号,备注",
            "2026-12-20 09:15:00,商户消费,星巴克,拿铁,支出,abc,零钱,支付成功,1001,,",
            "2026-12-20 10:00:00,商户消费,麦当劳,套餐,支出,20.00,零钱,支付成功,1002,,"
        ).joinToString("\n")
        val result = CsvImporter.parseBytes(csv.toByteArray(Charsets.UTF_8), zone)
        assertEquals(1, result.rows.size)
        assertEquals(1, result.skipped)
    }

    @Test
    fun unknownFile_returnsEmptyWithoutCrashing() {
        val result = CsvImporter.parseBytes("随便一个文件\n没有表头".toByteArray(Charsets.UTF_8), zone)
        assertTrue(result.rows.isEmpty())
        assertEquals("", result.format)
        assertNull(result.detectedSource)
        val empty = CsvImporter.parseBytes(ByteArray(0), zone)
        assertTrue(empty.rows.isEmpty())
    }

    @Test
    fun decode_handlesUtf16Bom() {
        val text = "交易时间,测试"
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0xFF.toByte(), 0xFE.toByte()))
        out.write(text.toByteArray(Charsets.UTF_16LE))
        assertEquals(text, CsvImporter.decode(out.toByteArray()))
    }
}

/** 运行日志存储与界面测试（Robolectric） */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RunLogAndLogsUiTest {

    private lateinit var app: App

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication() as App
        RunLog.clear()
    }

    private fun idleUntil(timeoutMs: Long = 3000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(20)
        }
    }

    @Test
    fun runLog_keepsNewestEntriesAndSanitizesLines() {
        val base = 1_700_000_000_000L
        for (i in 0 until RunLog.MAX_ENTRIES + 5) {
            RunLog.log("测试", "第 $i 条", base + i)
        }
        assertEquals(RunLog.MAX_ENTRIES, RunLog.count())
        val all = RunLog.snapshot()
        assertEquals(RunLog.MAX_ENTRIES, all.size)
        assertTrue(all.first().contains("第 5 条"))
        assertTrue(all.last().contains("第 ${RunLog.MAX_ENTRIES + 4} 条"))
        assertTrue(all.none { it.contains("第 4 条") })

        RunLog.info("换\n行", "第一行\n第二行")
        val last = RunLog.snapshot().last()
        assertTrue("单条日志不应包含换行符：$last", last.endsWith("] 第一行 第二行"))
        assertTrue(last.contains("[换 行]"))

        RunLog.clear()
        assertEquals(0, RunLog.count())
        assertEquals("", RunLog.text())
    }

    @Test
    fun logsActivity_showsCopyAndClearEntries() {
        RunLog.info("启动", "应用启动")
        RunLog.info("导入", "微信账单导入完成：新增 2 条")
        val c = Robolectric.buildActivity(LogsActivity::class.java).setup()
        val a = c.get()
        assertEquals("共 2 条", a.findViewById<TextView>(R.id.logs_count).text.toString())
        val content = a.findViewById<TextView>(R.id.logs_text).text.toString()
        assertTrue(content.contains("[启动] 应用启动"))
        assertTrue(content.contains("[导入] 微信账单导入完成：新增 2 条"))
        assertEquals(View.VISIBLE, a.findViewById<View>(R.id.logs_scroll).visibility)
        assertEquals(View.GONE, a.findViewById<View>(R.id.logs_empty).visibility)

        // 复制到剪贴板
        a.findViewById<View>(R.id.logs_copy).performClick()
        val cm = a.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val clipped = cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
        assertTrue(clipped.contains("[启动] 应用启动"))

        // 清空日志：先确认再清空
        a.findViewById<View>(R.id.logs_clear).performClick()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertEquals("点击清空需先确认，未确认前日志保留", 2, RunLog.count())
        dialog!!.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        idleUntil { RunLog.count() == 0 }
        assertEquals(0, RunLog.count())
        assertEquals("共 0 条", a.findViewById<TextView>(R.id.logs_count).text.toString())
        assertEquals(View.VISIBLE, a.findViewById<View>(R.id.logs_empty).visibility)
        assertEquals(View.GONE, a.findViewById<View>(R.id.logs_scroll).visibility)
    }

    @Test
    fun settings_logsRow_opensLogsActivity() {
        val c = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = c.get()
        ShadowDialog.getLatestDialog()?.dismiss()
        a.findViewById<View>(R.id.tab_settings).performClick()
        idleUntil { a.findViewById<TextView>(R.id.set_nls_status).text.toString() != "状态检测中" }
        a.findViewById<View>(R.id.set_logs).performClick()
        val started = shadowOf(a).nextStartedActivity
        assertEquals(LogsActivity::class.java.name, started.component?.className)
    }
}
