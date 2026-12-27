package com.personal.autoledger

import com.personal.autoledger.model.Origin
import com.personal.autoledger.model.TxSource
import com.personal.autoledger.model.TxType
import com.personal.autoledger.parse.NotificationParsers
import com.personal.autoledger.parse.RawNotification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class NotificationParsersTest {

    private fun wx(title: String, text: String, big: String = "", at: Long = 1_000_000L) =
        RawNotification(NotificationParsers.PKG_WECHAT, title, text, big, at)

    private fun ali(title: String, text: String, big: String = "", at: Long = 1_000_000L) =
        RawNotification(NotificationParsers.PKG_ALIPAY, title, text, big, at)

    @Test fun wechatExpenseNotification() {
        val obs = NotificationParsers.parse(wx("微信支付", "已支付¥25.00"))
        assertNotNull(obs)
        assertEquals(TxSource.WECHAT, obs!!.source)
        assertEquals(TxType.EXPENSE, obs.type)
        assertEquals(2500L, obs.amountCents)
        assertEquals(Origin.NOTIFY, obs.origin)
        assertTrue(obs.timeInferred)
        assertEquals(1_000_000L, obs.txnTime)
    }

    @Test fun wechatExpenseWithYuanSuffixAndComma() {
        val obs = NotificationParsers.parse(wx("微信支付", "已支付1,234.50元"))
        assertNotNull(obs)
        assertEquals(123450L, obs!!.amountCents)
    }

    @Test fun wechatIncomeNotification() {
        val obs = NotificationParsers.parse(wx("微信支付", "收款到账¥100.00"))
        assertNotNull(obs)
        assertEquals(TxType.INCOME, obs!!.type)
        assertEquals(10000L, obs.amountCents)
    }

    @Test fun wechatRejectsPromotion() {
        assertNull(NotificationParsers.parse(wx("微信支付", "优惠券已到账，最高减10元")))
        assertNull(NotificationParsers.parse(wx("微信支付", "立减金已到账¥5.00")))
    }

    @Test fun wechatRejectsChatMessage() {
        // 标题不是微信支付，正文只是聊天内容
        assertNull(NotificationParsers.parse(wx("张三", "已支付¥25.00")))
    }

    @Test fun wechatRejectsWithoutAmount() {
        assertNull(NotificationParsers.parse(wx("微信支付", "支付成功")))
    }

    @Test fun wechatRejectsAmbiguousBothDirections() {
        assertNull(NotificationParsers.parse(wx("微信支付", "已支付¥25.00，收款到账¥25.00")))
    }

    @Test fun wechatNotifiesMerchantWhenLabelPresent() {
        val obs = NotificationParsers.parse(wx("微信支付", "已支付¥25.00，收款方：星巴克咖啡"))
        assertNotNull(obs)
        assertEquals(2500L, obs!!.amountCents)
        assertEquals("星巴克咖啡", obs.merchant)
    }

    @Test fun alipayPaymentNotification() {
        val obs = NotificationParsers.parse(ali("支付宝", "你已成功向星巴克付款12.00元"))
        assertNotNull(obs)
        assertEquals(TxSource.ALIPAY, obs!!.source)
        assertEquals(TxType.EXPENSE, obs.type)
        assertEquals(1200L, obs.amountCents)
    }

    @Test fun alipayIncomeNotification() {
        val obs = NotificationParsers.parse(ali("支付宝", "你已成功收款5.00元"))
        assertNotNull(obs)
        assertEquals(TxType.INCOME, obs!!.type)
        assertEquals(500L, obs.amountCents)
    }

    @Test fun alipayRejectsFailureAndPromotion() {
        assertNull(NotificationParsers.parse(ali("支付宝", "付款失败，请重试")))
        assertNull(NotificationParsers.parse(ali("支付宝", "红包已到账5.00元")))
        assertNull(NotificationParsers.parse(ali("支付宝", "待付款¥25.00")))
    }

    @Test fun ignoresOtherPackages() {
        val raw = RawNotification("com.tencent.mobileqq", "微信支付", "已支付¥25.00", "", 1L)
        assertNull(NotificationParsers.parse(raw))
    }
}
