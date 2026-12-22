package com.ivy.data.model

import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.shouldBe
import org.junit.Test
import java.time.LocalDate

class CardStatementTest {

    private val today = LocalDate.of(2026, 11, 4)
    private val due = LocalDate.of(2026, 11, 25)

    @Test
    fun `a statement still to pay is due`() {
        val payment = PlannedCardPayment(due, left = 640.25, paid = false, terms = null)

        CardStatement.planned(listOf(payment), today) shouldBe CardStatement.Due(640.25, due, terms = null)
    }

    @Test
    fun `once paid, it stays paid until its due date, whatever is spent since`() {
        val paid = listOf(PlannedCardPayment(due, left = 0.0, paid = true, terms = null))

        CardStatement.planned(paid, today) shouldBe CardStatement.Paid(due)
        CardStatement.planned(paid, due) shouldBe CardStatement.Paid(due)
        // after the due date the card's due day says when the next one is due
        CardStatement.planned(paid, due.plusDays(1)) shouldBe null
    }

    @Test
    fun `the next statement to pay comes before an earlier one that's paid`() {
        val payments = listOf(
            PlannedCardPayment(due, left = 0.0, paid = true, terms = null),
            PlannedCardPayment(due.plusMonths(1), left = 1_400.00, paid = false, terms = null),
        )

        CardStatement.planned(payments, today) shouldBe CardStatement.Due(1_400.00, due.plusMonths(1), terms = null)
    }

    @Test
    fun `an unpaid statement past its due date is still due`() {
        val unpaid = listOf(PlannedCardPayment(due, left = 100.0, paid = false, terms = null))

        CardStatement.planned(unpaid, due.plusDays(3)) shouldBe CardStatement.Due(100.0, due, terms = null)
    }

    @Test
    fun `with several planned it's the first one to pay, else the last one paid`() {
        val months = listOf(due.plusMonths(1), due, due.plusMonths(2))
        val unpaid = months.map { PlannedCardPayment(it, left = 100.0, paid = false, terms = null) }
        val paid = months.map { PlannedCardPayment(it, left = 0.0, paid = true, terms = null) }

        CardStatement.planned(paid + unpaid, today) shouldBe CardStatement.Due(100.0, due, terms = null)
        CardStatement.planned(paid, today) shouldBe CardStatement.Paid(due.plusMonths(2))
        // nothing to pay isn't a statement to pay
        CardStatement.planned(unpaid.map { it.copy(left = 0.0) }, today) shouldBe null
    }

    @Test
    fun `what missing the payment would add`() {
        val terms = CardBillTerms(total = 3_180.40, minimum = 159.02, lateFee = 241.50, monthlyRatePercent = 3.69)

        // the late fee, and a month's interest on the statement
        val missed = MissedPayment.of(CardStatement.Due(3_180.40, due, terms))!!
        missed.lateFee shouldBe 241.50
        missed.interest!! shouldBe (3_180.40 * 0.0369 plusOrMinus 0.001)
        missed.total shouldBe (241.50 + 3_180.40 * 0.0369 plusOrMinus 0.001)
    }

    @Test
    fun `once the minimum is paid there's no late fee, only interest on the rest`() {
        val terms = CardBillTerms(total = 640.25, minimum = 100.0, lateFee = 131.25, monthlyRatePercent = 3.69)

        val missed = MissedPayment.of(CardStatement.Due(left = 540.25, dueDate = due, terms = terms))!!
        missed.lateFee shouldBe null
        missed.total shouldBe (540.25 * 0.0369 plusOrMinus 0.001)
        // less than the minimum isn't enough
        MissedPayment.of(CardStatement.Due(left = 600.25, dueDate = due, terms = terms))!!.lateFee shouldBe 131.25
    }

    @Test
    fun `with only the late fee known, or nothing`() {
        val feeOnly = CardBillTerms(total = 80.0, minimum = null, lateFee = 241.50, monthlyRatePercent = null)

        MissedPayment.of(CardStatement.Due(80.0, due, feeOnly)) shouldBe MissedPayment(241.50, interest = null)
        MissedPayment.of(CardStatement.Due(80.0, due, terms = null)) shouldBe null
    }

    @Test
    fun `nothing planned`() {
        CardStatement.planned(emptyList(), today) shouldBe null
    }
}
