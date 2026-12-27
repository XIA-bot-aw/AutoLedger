package com.personal.autoledger

import com.personal.autoledger.parse.FieldCleaner
import com.personal.autoledger.parse.Money
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MoneyTest {
    @Test fun parsesCommonCurrencyFormats() {
        assertEquals(2500L, Money.parseToCents("¥25.00"))
        assertEquals(2500L, Money.parseToCents("￥25"))
        assertEquals(2500L, Money.parseToCents("25.00元"))
        assertEquals(2500L, Money.parseToCents("已支付¥25.00".substringAfter("¥").let { "¥$it" }))
        assertEquals(123456L, Money.parseToCents("1,234.56"))
        assertEquals(1250L, Money.parseToCents("-12.5"))
        assertEquals(1250L, Money.parseToCents("+12.50"))
        assertEquals(1L, Money.parseToCents("0.01"))
        assertEquals(99999999999L, Money.parseToCents("999999999.99"))
    }

    @Test fun rejectsInvalidAmounts() {
        assertNull(Money.parseToCents(null))
        assertNull(Money.parseToCents(""))
        assertNull(Money.parseToCents("0"))
        assertNull(Money.parseToCents("0.00"))
        assertNull(Money.parseToCents("12.345"))
        assertNull(Money.parseToCents("abc"))
        assertNull(Money.parseToCents("1000000000"))
        assertNull(Money.parseToCents("12.3.4"))
    }

    @Test fun formatsCents() {
        assertEquals("25.00", Money.formatYuan(2500))
        assertEquals("0.05", Money.formatYuan(5))
        assertEquals("1000.00", Money.formatYuan(100000))
    }

    @Test fun detectsSign() {
        assertTrue(Money.hasNegativeSign("-25.00"))
        assertTrue(Money.hasNegativeSign(" -25.00"))
        assertTrue(Money.hasNegativeSign("¥-25.00"))
        assertTrue(Money.hasNegativeSign("−25.00"))
        assertFalse(Money.hasNegativeSign("25.00"))
        assertTrue(Money.hasPositiveSign("+25.00"))
        assertEquals(2500L, Money.parseToCents("¥-25.00"))
        assertEquals(2500L, Money.parseToCents("−25.00"))
    }
}

class FieldCleanerTest {
    @Test fun cleansMerchant() {
        assertEquals("星巴克咖啡(国贸店)", FieldCleaner.cleanMerchant("  星巴克咖啡(国贸店)  "))
        assertEquals("星巴克咖啡", FieldCleaner.cleanMerchant("：星巴克咖啡："))
        assertEquals("星巴克 咖啡", FieldCleaner.cleanMerchant("星巴克   咖啡"))
        assertEquals("", FieldCleaner.cleanMerchant("商户"))
        assertEquals("", FieldCleaner.cleanMerchant("   "))
        assertEquals("", FieldCleaner.cleanMerchant(null))
    }

    @Test fun compatibility() {
        assertTrue(FieldCleaner.merchantsCompatible("", "星巴克"))
        assertTrue(FieldCleaner.merchantsCompatible("星巴克", "星巴克咖啡(国贸店)"))
        assertFalse(FieldCleaner.merchantsCompatible("星巴克", "麦当劳"))
    }

    @Test fun normalizeKeyword() {
        assertEquals("starbucks咖啡", FieldCleaner.normalizeKeyword(" Starbucks 咖啡 "))
    }
}
