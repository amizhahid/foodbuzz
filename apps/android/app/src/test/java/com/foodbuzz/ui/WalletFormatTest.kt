package com.foodbuzz.ui

import com.foodbuzz.data.WalletTransaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure display rules for the Wallet screen. Balances themselves are
 * always server-derived; these only pin wording/sign conventions.
 */
class WalletFormatTest {
    @Test fun fundingUsesExactPoishaAndRejectsInvalidAmounts() {
        assertEquals(100, fundingPoisha("1"))
        assertEquals(105, fundingPoisha("1.05"))
        assertEquals(105, fundingPoisha("১.০৫"))
        assertEquals(null, fundingPoisha("৫০০০০.০১"))
        assertEquals("01700000001", "০১৭০০০০০০০১".asciiDigits())
        assertEquals(12340, fundingPoisha("123.4"))
        assertEquals(5000000, fundingPoisha("50000"))
        for (invalid in listOf("", "0.99", "1.005", "-1", "1e2", "50000.01", "999999999999")) {
            assertEquals(null, fundingPoisha(invalid))
        }
    }


    private fun txn(kind: String, amount: Int = 10000, status: String = "credited") = WalletTransaction(
        id = "t1",
        kind = kind,
        amountPoisha = amount,
        status = status,
        orderId = null,
        orderCode = "FB-TEST1",
        parentOrderId = null,
        reservationId = null,
        refundId = null,
        reason = null,
        balanceAfterPoisha = 0,
        createdAt = 1_700_000_000_000L,
    )

    @Test
    fun kindLabels() {
        assertEquals("Refund credited", walletKindLabel("refund_credit"))
        assertEquals("Refund to wallet", walletKindLabel("reversal"))
        assertEquals("Wallet adjustment", walletKindLabel("manual_adjustment"))
        assertEquals("Payment reserved", walletKindLabel("reservation"))
        assertEquals("Wallet payment", walletKindLabel("debit"))
        assertEquals("Reservation released", walletKindLabel("release"))
        assertEquals("Wallet transaction", walletKindLabel("something_else"))
    }

    @Test
    fun statusLabelsPassThroughKnownValues() {
        assertEquals("Credited", walletStatusLabel("credited"))
        assertEquals("Spent", walletStatusLabel("spent"))
        assertEquals("Pending", walletStatusLabel("pending"))
        assertEquals("Released", walletStatusLabel("released"))
    }

    @Test
    fun amountSignsFollowKind() {
        assertEquals("+৳100", walletAmountText(txn("refund_credit")))
        assertEquals("+৳100", walletAmountText(txn("reversal")))
        assertEquals("+৳100", walletAmountText(txn("release")))
        assertEquals("−৳100", walletAmountText(txn("debit")))
        assertEquals("−৳100", walletAmountText(txn("reservation")))
        assertEquals("+৳100", walletAmountText(txn("manual_adjustment", amount = 10000)))
        assertEquals("−৳100", walletAmountText(txn("manual_adjustment", amount = -10000)))
    }

    @Test
    fun creditClassification() {
        assertTrue(walletIsCredit(txn("refund_credit")))
        assertTrue(walletIsCredit(txn("reversal")))
        assertTrue(walletIsCredit(txn("release")))
        assertTrue(walletIsCredit(txn("manual_adjustment", amount = 500)))
        assertFalse(walletIsCredit(txn("manual_adjustment", amount = -500)))
        assertFalse(walletIsCredit(txn("debit")))
        assertFalse(walletIsCredit(txn("reservation")))
    }
}
