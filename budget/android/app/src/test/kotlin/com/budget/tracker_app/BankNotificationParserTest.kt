package com.budget.tracker_app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class BankNotificationParserTest {
    private val mb = "com.mbmobile"
    private val vp = "com.vnpay.vpbankonline"

    private fun check(pkg: String, title: String, text: String, type: String, amount: Double): ParsedBankNotification {
        val p = BankNotificationParser.parse(pkg, title, text)
        assertNotNull("not recognised: $text", p)
        assertEquals(text, type, p!!.transferType)
        assertEquals(text, amount, p.amount, 0.001)
        return p
    }

    @Test
    fun readsMbBankBalanceChange() {
        val p = check(
            mb, "Thông báo biến động số dư",
            "TK 03xxx567|GD: -55,000VND 29/12/26 14:32|SD: 1,234,567VND|ND: HIGHLANDS COFFEE FT26363123456789",
            "out", 55000.0
        )
        assertEquals("MBBank", p.gateway)
        assertEquals("FT26363123456789", p.referenceCode)
        assertEquals("HIGHLANDS COFFEE", p.title)
    }

    @Test
    fun readsIncomeAndVpBankFormats() {
        check(mb, "MB", "TK 03xxx567 GD: +2.500.000VND SD: 9.000.000VND ND: LUONG T12", "in", 2500000.0)
        check(vp, "VPBank NEO", "TK 1234xxx890 -120,000 VND luc 10:20 29-12-2026. SD: 3,000,000 VND. ND: GRAB", "out", 120000.0)
        check(vp, "VPBank", "Số dư TK 0123 thay đổi: +500,000 VND. Số dư hiện tại: 1,500,000 VND. Nội dung: tra no", "in", 500000.0)
        check(vp, "VPBank", "Số tiền GD: -45.000 VND\nSố dư khả dụng: 700.000 VND\nNội dung: BANH MI", "out", 45000.0)
    }

    /** Layout seen on a real phone: the amount is the title. */
    @Test
    fun readsVpBankNeoLayout() {
        val body = "Tài khoản: 01****99\nSố dư: 12,345,678 ₫"
        val bare = check(vp, "- 10,000 ₫", body, "out", 10000.0)
        assertEquals("", bare.content)
        assertEquals("Chuyển khoản VPBank", bare.title)
        val full = check(vp, "+ 10,000 ₫", "$body\nNội dung: NGUYEN VAN A chuyen tien", "in", 10000.0)
        assertEquals("NGUYEN VAN A chuyen tien", full.content)
    }

    @Test
    fun balanceIsNeverTheAmount() {
        check(mb, "MB", "Số dư hiện tại: +9,999,999 VND | GD: -30,000VND | ND: gui xe", "out", 30000.0)
    }

    @Test
    fun datesAccountNumbersAndPhonesAreNotAmounts() {
        check(vp, "VPBank", "Ngày 12-05-2026 TK xxx-1234 GD: -75,000VND SD: 80,000VND ND: +84901234567", "out", 75000.0)
        assertNull(BankNotificationParser.parse(mb, "MB", "Tài khoản xxx-1234 được cập nhật ngày 12-05-2026"))
        assertNull(BankNotificationParser.parse(mb, "MB", "Hỗ trợ tài khoản, gọi +84901234567"))
    }

    @Test
    fun ignoresOtpAndPromotions() {
        assertNull(BankNotificationParser.parse(mb, "MB", "Mã OTP 482910 cho giao dịch thanh toán 500,000 VND"))
        assertNull(BankNotificationParser.parse(vp, "VPBank", "Ưu đãi: nhận voucher 100,000 VND khi thanh toán"))
    }

    @Test
    fun keepsRealPaymentsWhoseMessageLooksLikeOtpOrPromo() {
        check(mb, "MB", "GD: -450,000VND |SD: 1,000,000VND|ND: HAIDILAO HOTPOT", "out", 450000.0)
        check(mb, "MB", "GD: -450,000VND |SD: 1,000,000VND|ND: mua voucher spa", "out", 450000.0)
        check(mb, "MB", "GD: -450,000VND ND: HAIDILAO HOTPOT", "out", 450000.0)
    }

    @Test
    fun unsignedAmountsUseTheNearestVerbAndSkipTheMessage() {
        check(vp, "VPBank", "Quý khách đã chuyển 500,000 VND. Nội dung: quà tặng sinh nhật", "out", 500000.0)
        check(vp, "VPBank", "Thanh toán 80,000 VND tại công ty ABC", "out", 80000.0)
        check(mb, "MB", "Bạn nhận được 300,000 VND từ NGUYEN VAN A", "in", 300000.0)
        // Decomposed Vietnamese, as some apps send it
        check(mb, "MB", java.text.Normalizer.normalize("Tài khoản được cộng 300,000 VNĐ", java.text.Normalizer.Form.NFD), "in", 300000.0)
    }

    @Test
    fun matchesTypedCategories() {
        val cats = listOf("Dining", "Transit", "Bills & Fees", "Quà tặng")
        fun m(t: String) = BankNotificationParser.matchTypedCategory(t, cats)
        assertEquals("Dining", m("dining"))
        assertEquals("Dining", m("Ăn uống"))
        assertEquals("Transit", m("grab"))
        assertEquals("Bills & Fees", m("fees"))
        assertEquals("Quà tặng", m("qua tang"))
        assertNull(m("xyz"))
        assertNull(m("  "))
    }
}
