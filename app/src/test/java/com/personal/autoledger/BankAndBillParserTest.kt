package com.personal.autoledger

import com.personal.autoledger.model.Origin
import com.personal.autoledger.model.TxSource
import com.personal.autoledger.model.TxType
import com.personal.autoledger.parse.BankNotificationParser
import com.personal.autoledger.parse.NotificationParsers
import com.personal.autoledger.parse.RawNotification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/**
 * v1.2.x 纯逻辑测试：银行动账通知解析（14 家银行）。
 * 固定时区 Asia/Shanghai，不依赖 Robolectric。
 */
class BankAndBillParserTest {

    private val zone: TimeZone = TimeZone.getTimeZone("Asia/Shanghai")

    private fun at(year: Int, month0: Int, day: Int, hour: Int = 12, minute: Int = 0): Long {
        val cal = Calendar.getInstance(zone)
        cal.clear()
        cal.set(year, month0, day, hour, minute, 0)
        return cal.timeInMillis
    }

    private fun raw(
        pkg: String = "com.unknown",
        title: String = "",
        text: String,
        postTime: Long = 0L
    ) = RawNotification(pkg = pkg, title = title, text = text, bigText = "", postTime = postTime)

    // ---------------------------------------------------------------- 银行通知

    @Test
    fun bank_cmb_expense_parsesAmountMerchantCardTail() {
        val obs = BankNotificationParser.parse(
            raw(
                pkg = "cmb.pb",
                title = "招商银行",
                text = "您尾号1234的储蓄卡于12月27日在星巴克消费人民币35.50元，可用余额1,234.56元。",
                postTime = 1000L
            )
        )
        assertNotNull(obs)
        obs!!
        assertEquals(TxSource.BANK, obs.source)
        assertEquals(Origin.NOTIFY, obs.origin)
        assertEquals(TxType.EXPENSE, obs.type)
        assertEquals(3550L, obs.amountCents)
        assertEquals("星巴克", obs.merchant)
        assertEquals("招商银行储蓄卡(1234)", obs.paymentMethod)
        assertEquals(1000L, obs.txnTime)
        assertTrue(obs.timeInferred)
    }

    @Test
    fun bank_income_salary_withoutMerchant() {
        val obs = BankNotificationParser.parse(
            raw(
                pkg = "com.icbc",
                title = "工商银行",
                text = "您尾号5678的账户收入人民币8,000.00元（工资）"
            )
        )
        assertNotNull(obs)
        obs!!
        assertEquals(TxType.INCOME, obs.type)
        assertEquals(800000L, obs.amountCents)
        assertEquals("", obs.merchant)
        assertEquals("工商银行银行卡(5678)", obs.paymentMethod)
    }

    @Test
    fun bank_creditCard_isDistinguishedFromDebit() {
        val obs = BankNotificationParser.parse(
            raw(pkg = "com.cmb", title = "招商银行", text = "您尾号8899的信用卡消费人民币120.00元")
        )
        assertNotNull(obs)
        assertEquals("招商银行信用卡(8899)", obs!!.paymentMethod)
        assertEquals(12000L, obs.amountCents)
    }

    @Test
    fun bank_feeAndOtherAmounts_areExcluded() {
        // 手续费金额紧邻「手续费」被排除，只剩消费金额
        val obs = BankNotificationParser.parse(
            raw(pkg = "x", title = "", text = "建设银行：您的储蓄卡消费人民币35.50元，手续费人民币2.00元。")
        )
        assertNotNull(obs)
        assertEquals(3550L, obs!!.amountCents)
        assertEquals("建设银行储蓄卡", obs.paymentMethod)
    }

    @Test
    fun bank_multipleDistinctAmounts_ambiguousReturnsNull() {
        assertNull(
            BankNotificationParser.parse(
                raw(pkg = "x", title = "", text = "招商银行：消费人民币10.00元，另消费20.00元。")
            )
        )
    }

    @Test
    fun bank_ignoredWordsAndNoise_returnNull() {
        // 验证码
        assertNull(
            BankNotificationParser.parse(
                raw(pkg = "cmb.pb", title = "招商银行", text = "验证码123456，您正在进行支付操作，消费人民币10.00元")
            )
        )
        // 账单 / 还款提醒
        assertNull(
            BankNotificationParser.parse(
                raw(pkg = "cmb.pb", title = "招商银行", text = "您的信用卡账单已出，本期应还人民币1,000.00元，还款提醒")
            )
        )
        // 营销优惠
        assertNull(
            BankNotificationParser.parse(
                raw(pkg = "cmb.pb", title = "招商银行", text = "消费满100元立减，优惠活动进行中，领券消费人民币10.00元")
            )
        )
        // 既无支出也无收入方向词（仅余额）
        assertNull(
            BankNotificationParser.parse(
                raw(pkg = "cmb.pb", title = "招商银行", text = "您的账户余额人民币1,000.00元")
            )
        )
        // 非银行通知
        assertNull(
            BankNotificationParser.parse(raw(pkg = "com.tencent.mm", title = "微信", text = "消费人民币10.00元"))
        )
    }

    @Test
    fun bank_bothExpenseAndIncomeTriggers_returnsNull() {
        assertNull(
            BankNotificationParser.parse(
                raw(pkg = "x", title = "", text = "招商银行：账户消费人民币10.00元，同时收入人民币5.00元")
            )
        )
    }

    @Test
    fun bank_detectByPackageOnly_andUnknownBank() {
        val byPkg = BankNotificationParser.parse(
            raw(pkg = "cmb.pb", title = "动账通知", text = "您尾号1234的储蓄卡消费人民币35.50元")
        )
        assertNotNull(byPkg)
        assertTrue(byPkg!!.paymentMethod.startsWith("招商银行"))

        assertNull(
            BankNotificationParser.parse(
                raw(pkg = "com.some.lending.app", title = "动账通知", text = "您尾号1234的储蓄卡消费人民币35.50元")
            )
        )
        assertNull(BankNotificationParser.detectBank("unknown.pkg", "无相关文本"))
    }

    @Test
    fun bank_allFourteenBanks_parseWithSourceBank() {
        assertEquals(14, BankNotificationParser.BANKS.size)
        for (bank in BankNotificationParser.BANKS) {
            assertFalse(bank.packages.isEmpty())
            val obs = BankNotificationParser.parse(
                raw(
                    pkg = bank.packages.first(),
                    title = "动账提醒",
                    text = "${bank.name}：您的储蓄卡消费人民币12.30元，账户余额100.00元。"
                )
            )
            assertNotNull("解析失败: ${bank.name}", obs)
            obs!!
            assertEquals(TxSource.BANK, obs.source)
            assertEquals(TxType.EXPENSE, obs.type)
            assertEquals(1230L, obs.amountCents)
            assertEquals(bank.name + "储蓄卡", obs.paymentMethod)
        }
    }

    @Test
    fun bank_routedThroughNotificationParsers() {
        val obs = NotificationParsers.parse(
            raw(pkg = "com.icbc", title = "工商银行", text = "您尾号1234的储蓄卡支出人民币45.00元，交易对手：北京地铁。")
        )
        assertNotNull(obs)
        assertEquals(TxSource.BANK, obs!!.source)
        assertEquals(TxType.EXPENSE, obs.type)
        assertEquals(4500L, obs.amountCents)
        assertEquals("北京地铁", obs.merchant)
    }
}
