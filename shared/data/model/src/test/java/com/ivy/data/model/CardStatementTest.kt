package com.ivy.data.model

import io.kotest.matchers.shouldBe
import org.junit.Test
import java.time.LocalDate

class CardStatementTest {

    private val today = LocalDate.of(2026, 11, 4)
    private val due = LocalDate.of(2026, 11, 25)

    @Test
    fun `a statement still to pay is due`() {
        CardStatement.of(listOf(PlannedCardPayment(due, left = 640.25, paid = false)), today) shouldBe
            CardStatement.Due(640.25, due)
    }

    @Test
    fun `once paid, it stays paid until its due date, whatever is spent since`() {
        val paid = listOf(PlannedCardPayment(due, left = 0.0, paid = true))

        CardStatement.of(paid, today) shouldBe CardStatement.Paid(due)
        CardStatement.of(paid, due) shouldBe CardStatement.Paid(due)
        // after the due date the card's due day says when the next one is due
        CardStatement.of(paid, due.plusDays(1)) shouldBe null
    }

    @Test
    fun `the next statement to pay comes before an earlier one that's paid`() {
        val payments = listOf(
            PlannedCardPayment(due, left = 0.0, paid = true),
            PlannedCardPayment(due.plusMonths(1), left = 1_400.00, paid = false),
        )

        CardStatement.of(payments, today) shouldBe CardStatement.Due(1_400.00, due.plusMonths(1))
    }

    @Test
    fun `an unpaid statement past its due date is still due`() {
        CardStatement.of(listOf(PlannedCardPayment(due, left = 100.0, paid = false)), due.plusDays(3)) shouldBe
            CardStatement.Due(100.0, due)
    }

    @Test
    fun `nothing planned`() {
        CardStatement.of(emptyList(), today) shouldBe null
    }
}
