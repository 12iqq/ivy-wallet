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
        CardStatement.of(listOf(PlannedCardPayment(due, left = 548.52, paid = false, terms = null)), today) shouldBe
            CardStatement.Due(548.52, due, terms = null)
    }

    @Test
    fun `once paid, it stays paid until its due date, whatever is spent since`() {
        val paid = listOf(PlannedCardPayment(due, left = 0.0, paid = true, terms = null))

        CardStatement.of(paid, today) shouldBe CardStatement.Paid(due)
        CardStatement.of(paid, due) shouldBe CardStatement.Paid(due)
        // after the due date the card's due day says when the next one is due
        CardStatement.of(paid, due.plusDays(1)) shouldBe null
    }

    @Test
    fun `the next statement to pay comes before an earlier one that's paid`() {
        val payments = listOf(
            PlannedCardPayment(due, left = 0.0, paid = true, terms = null),
            PlannedCardPayment(due.plusMonths(1), left = 1_346.80, paid = false, terms = null),
        )

        CardStatement.of(payments, today) shouldBe CardStatement.Due(1_346.80, due.plusMonths(1), terms = null)
    }

    @Test
    fun `an unpaid statement past its due date is still due`() {
        val unpaid = listOf(PlannedCardPayment(due, left = 100.0, paid = false, terms = null))

        CardStatement.of(unpaid, due.plusDays(3)) shouldBe CardStatement.Due(100.0, due, terms = null)
    }

    @Test
    fun `what not paying, or paying only the minimum, would add`() {
        val terms = CardBillTerms(total = 2_526.51, minimum = 126.33, lateFee = 241.50, monthlyRatePercent = 3.69)
        val statement = CardStatement.Due(2_526.51, due, terms)

        // the late fee, and a month's interest on the statement
        MissedPayment.ifNotPaid(statement)!! shouldBe (241.50 + 2_526.51 * 0.0369 plusOrMinus 0.001)
        MissedPayment.ifMinimumPaid(statement)!! shouldBe (2_526.51 * 0.0369 plusOrMinus 0.001)
    }

    @Test
    fun `once the minimum is paid there's no late fee, only interest on the rest`() {
        val terms = CardBillTerms(total = 548.52, minimum = 100.0, lateFee = 131.25, monthlyRatePercent = 3.69)
        val statement = CardStatement.Due(left = 448.52, dueDate = due, terms = terms)

        MissedPayment.ifNotPaid(statement)!! shouldBe (448.52 * 0.0369 plusOrMinus 0.001)
        MissedPayment.ifMinimumPaid(statement) shouldBe null
    }

    @Test
    fun `with only the late fee known, or nothing`() {
        val feeOnly = CardBillTerms(total = 80.0, minimum = null, lateFee = 241.50, monthlyRatePercent = null)

        MissedPayment.ifNotPaid(CardStatement.Due(80.0, due, feeOnly)) shouldBe 241.50
        MissedPayment.ifMinimumPaid(CardStatement.Due(80.0, due, feeOnly)) shouldBe null
        MissedPayment.ifNotPaid(CardStatement.Due(80.0, due, terms = null)) shouldBe null
    }

    @Test
    fun `nothing planned`() {
        CardStatement.of(emptyList(), today) shouldBe null
    }
}
