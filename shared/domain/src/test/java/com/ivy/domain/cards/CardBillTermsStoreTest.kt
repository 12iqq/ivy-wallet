package com.ivy.domain.cards

import com.ivy.base.legacy.SharedPrefs
import com.ivy.data.model.CardBillTerms
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import org.junit.Test
import java.time.LocalDate
import java.util.UUID

class CardBillTermsStoreTest {

    private var saved: String? = null
    private val prefs = mockk<SharedPrefs> {
        every { getString(SharedPrefs.CARD_BILL_TERMS, any()) } answers { saved }
        val written = slot<String>()
        every { putString(SharedPrefs.CARD_BILL_TERMS, capture(written)) } answers { saved = written.captured }
    }
    private val store = CardBillTermsStore(prefs)
    private val today = LocalDate.of(2026, 11, 4)

    @Test
    fun `terms are kept by the bill's planned payment`() {
        val adcb = UUID.randomUUID()
        val eib = UUID.randomUUID()
        val adcbTerms = CardBillTerms(total = 3_180.40, minimum = 159.02, lateFee = 241.50, monthlyRatePercent = 3.69)
        val eibTerms = CardBillTerms(total = 640.25, minimum = null, lateFee = 131.25, monthlyRatePercent = null)

        store.save(adcb, LocalDate.of(2026, 11, 30), adcbTerms, today)
        store.save(eib, LocalDate.of(2026, 11, 25), eibTerms, today)

        store.find(adcb) shouldBe adcbTerms
        store.find(eib) shouldBe eibTerms
        store.find(UUID.randomUUID()) shouldBe null
    }

    @Test
    fun `saving again replaces them, and old bills' terms go`() {
        val old = UUID.randomUUID()
        val bill = UUID.randomUUID()
        store.save(old, LocalDate.of(2026, 6, 1), CardBillTerms(10.0, null, null, null), today)
        store.save(bill, LocalDate.of(2026, 11, 25), CardBillTerms(10.0, null, null, null), today)

        store.save(bill, LocalDate.of(2026, 11, 25), CardBillTerms(20.0, null, null, null), today)

        store.find(bill)?.total shouldBe 20.0
        store.find(old) shouldBe null
    }
}
