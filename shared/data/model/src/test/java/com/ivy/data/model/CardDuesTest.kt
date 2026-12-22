package com.ivy.data.model

import com.ivy.data.model.CardMovement.Kind.Adjustment
import com.ivy.data.model.CardMovement.Kind.Payment
import com.ivy.data.model.CardMovement.Kind.Spending
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.shouldBe
import org.junit.Test
import java.time.LocalDate

/** A card with statements on the last day of the month, due on the 25th of the next. */
class CardDuesTest {

    private val details = CreditCardDetails(creditLimit = 5_000.0, statementDay = 31, paymentDueDay = 25)
    private val decemberDue = LocalDate.of(2026, 12, 25)
    private val januaryDue = LocalDate.of(2027, 1, 25)

    private val november = listOf(spent(5, 11, 500.00), spent(20, 11, 250.50))
    private val december = listOf(spent(4, 12, 120.00), spent(14, 12, 80.25))

    private fun spent(day: Int, month: Int, amount: Double) =
        CardMovement(LocalDate.of(2026, month, day), amount, Spending)

    private fun paid(day: Int, month: Int, amount: Double) =
        CardMovement(LocalDate.of(2026, month, day), -amount, Payment)

    private fun refund(day: Int, month: Int, amount: Double) = spent(day, month, -amount)

    private fun typedIn(day: Int, month: Int, amount: Double) =
        CardMovement(LocalDate.of(2026, month, day), amount, Adjustment)

    private fun planned(dueDate: LocalDate, left: Double) =
        PlannedCardPayment(dueDate, left, paid = left == 0.0, terms = null)

    private fun dues(
        movements: List<CardMovement>,
        today: LocalDate = LocalDate.of(2026, 12, 22),
        planned: List<PlannedCardPayment> = emptyList(),
        details: CreditCardDetails? = this.details,
        costs: CardCosts? = null,
    ) = CardDues.of(details, movements.sortedBy { it.date }, planned, costs, today)

    private fun due(left: Double, dueDate: LocalDate) = CardStatement.Due(left, dueDate, terms = null)

    @Test
    fun `paid before the statement day, December is cleared and purchases since are due in January`() {
        val dues = dues(november + paid(30, 11, 750.50) + december)

        dues shouldBe CardDues(CardStatement.Paid(decemberDue), due(200.25, januaryDue))
        dues.toPay shouldBe due(200.25, januaryDue)
    }

    @Test
    fun `paid after the statement day, at once or in parts`() {
        val cleared = CardDues(CardStatement.Paid(decemberDue), due(200.25, januaryDue))

        dues(november + paid(1, 12, 750.50) + december) shouldBe cleared
        dues(november + paid(1, 12, 500.00) + paid(20, 12, 250.50) + december) shouldBe cleared
    }

    @Test
    fun `it stays cleared past the due date, until the next statement day has passed`() {
        val movements = november + paid(1, 12, 750.50) + december

        dues(movements, LocalDate.of(2026, 12, 31)).statement shouldBe CardStatement.Paid(decemberDue)
        // then what was spent since is on January's statement
        dues(movements, LocalDate.of(2027, 1, 1)) shouldBe CardDues(due(200.25, januaryDue), next = null)
    }

    @Test
    fun `not paid, only what was owed on the statement day is due`() {
        dues(november + december) shouldBe CardDues(due(750.50, decemberDue), due(200.25, januaryDue))
        dues(november + december).toPay shouldBe due(750.50, decemberDue)
        // some of it paid
        dues(november + paid(10, 12, 500.00) + december) shouldBe
            CardDues(due(250.50, decemberDue), due(200.25, januaryDue))
        // still due after the due date
        dues(november + december, LocalDate.of(2026, 12, 28)).statement shouldBe due(750.50, decemberDue)
    }

    @Test
    fun `paying more than the statement takes it off the next one`() {
        dues(november + paid(1, 12, 800.50) + december) shouldBe
            CardDues(CardStatement.Paid(decemberDue), due(150.25, januaryDue))
        // everything paid: nothing is due
        dues(november + paid(20, 12, 950.75) + december) shouldBe
            CardDues(CardStatement.Paid(decemberDue), next = null)
    }

    @Test
    fun `the bank's own statement comes first`() {
        // its total can be without a purchase that reached it later
        dues(november + december, planned = listOf(planned(decemberDue, left = 700.00))) shouldBe
            CardDues(due(700.00, decemberDue), due(250.75, januaryDue))

        val settled = listOf(planned(decemberDue, left = 0.0))
        val cleared = CardDues(CardStatement.Paid(decemberDue), due(250.75, januaryDue))
        dues(november + paid(1, 12, 700.00) + december, planned = settled) shouldBe cleared
        dues(november + paid(1, 12, 700.00) + december, LocalDate.of(2026, 12, 28), settled) shouldBe cleared
    }

    @Test
    fun `the bank's next statement can come on the statement day itself`() {
        dues(
            november + paid(1, 12, 750.50) + december,
            today = LocalDate.of(2026, 12, 31),
            planned = listOf(planned(decemberDue, left = 0.0), planned(januaryDue, left = 200.25)),
        ) shouldBe CardDues(due(200.25, januaryDue), next = null)
    }

    @Test
    fun `a payment planned for an older statement isn't this one's`() {
        val old = listOf(planned(LocalDate.of(2026, 11, 25), left = 90.00))

        dues(november + paid(30, 11, 750.50) + december, planned = old).statement shouldBe
            CardStatement.Paid(decemberDue)
    }

    @Test
    fun `a purchase of the last days can be missing from the bank's statement`() {
        val late = november + spent(28, 11, 45.75) + spent(30, 11, 18.00) + december

        // exactly what's left without one or both of them
        dues(late + paid(5, 12, 750.50)).statement shouldBe CardStatement.Paid(decemberDue)
        dues(late + paid(5, 12, 768.50)) shouldBe CardDues(CardStatement.Paid(decemberDue), due(246.00, januaryDue))
        // then some of the next one
        dues(late + paid(5, 12, 750.50) + paid(20, 12, 30.00)) shouldBe
            CardDues(CardStatement.Paid(decemberDue), due(234.00, januaryDue))
        // any other amount is a part of it
        dues(late + paid(5, 12, 760.00)).statement shouldBe due(54.25, decemberDue)
        // and nothing paid is nothing paid
        dues(late).statement shouldBe due(814.25, decemberDue)
        // the bank has had time for the one of 27 November
        dues(late + spent(27, 11, 33.00) + paid(5, 12, 814.25)).statement shouldBe due(33.00, decemberDue)
    }

    @Test
    fun `so can a refund`() {
        val late = november + spent(29, 11, 45.75) + refund(30, 11, 20.00) + december

        dues(late + paid(5, 12, 750.50)) shouldBe CardDues(CardStatement.Paid(decemberDue), due(226.00, januaryDue))
    }

    @Test
    fun `a refund lowers what's owed, not the statement`() {
        dues(november + december + refund(18, 12, 120.00)) shouldBe
            CardDues(due(750.50, decemberDue), due(80.25, januaryDue))
        // but there's never more due than what's owed
        dues(november + refund(18, 12, 120.00)) shouldBe CardDues(due(630.50, decemberDue), next = null)
    }

    @Test
    fun `an amount owed typed in since may be on the statement`() {
        // a card added to Ivy with an amount owed, then used
        dues(listOf(typedIn(10, 12, 900.00), spent(14, 12, 80.25))) shouldBe
            CardDues(due(900.00, decemberDue), due(80.25, januaryDue))
        dues(listOf(typedIn(10, 12, 900.00), spent(14, 12, 80.25), paid(20, 12, 900.00))) shouldBe
            CardDues(CardStatement.Paid(decemberDue), due(80.25, januaryDue))
        // a correction upwards counts there too, unless the statement is paid
        dues(november + december + typedIn(21, 12, 12.00)).statement shouldBe due(762.50, decemberDue)
        listOf(paid(30, 11, 750.50), paid(1, 12, 750.50)).forEach { payment ->
            dues(november + payment + december + typedIn(21, 12, 12.00)) shouldBe
                CardDues(CardStatement.Paid(decemberDue), due(212.25, januaryDue))
        }
        dues(november + paid(1, 12, 755.50) + december + typedIn(21, 12, 12.00)) shouldBe
            CardDues(CardStatement.Paid(decemberDue), due(207.25, januaryDue))
        // set to nothing owed instead of adding the payment
        dues(november + typedIn(2, 12, -750.50) + december).statement shouldBe CardStatement.Paid(decemberDue)
    }

    @Test
    fun `an amount owed typed in after the due date can't have been due then`() {
        dues(listOf(typedIn(27, 12, 900.00)), today = LocalDate.of(2026, 12, 28)) shouldBe
            CardDues(statement = null, next = due(900.00, januaryDue))
    }

    @Test
    fun `a new card's purchases are due with its first statement`() {
        dues(december) shouldBe CardDues(statement = null, next = due(200.25, januaryDue))
        dues(emptyList()) shouldBe CardDues(statement = null, next = null)
    }

    @Test
    fun `without a statement day everything owed is due on the due day`() {
        val dueDayOnly = details.copy(statementDay = null)

        dues(november + december, details = dueDayOnly) shouldBe
            CardDues(statement = null, next = due(950.75, decemberDue))
        // the bank's statement still says what's due, or that it's paid
        dues(november + december, planned = listOf(planned(decemberDue, 750.50)), details = dueDayOnly) shouldBe
            CardDues(due(750.50, decemberDue), due(200.25, januaryDue))
        dues(
            november + paid(1, 12, 750.50) + december,
            planned = listOf(planned(decemberDue, left = 0.0)),
            details = dueDayOnly,
        ) shouldBe CardDues(CardStatement.Paid(decemberDue), due(200.25, januaryDue))
        // that one still not paid when the next is due
        dues(
            november + december,
            today = januaryDue,
            planned = listOf(planned(decemberDue, 750.50)),
            details = dueDayOnly,
        ) shouldBe CardDues(due(750.50, decemberDue), due(200.25, januaryDue))
        // without its due day either, only the bank's statement does
        dues(november + december, details = null) shouldBe CardDues(statement = null, next = null)
    }

    @Test
    fun `a due day before the statement day is in the month after`() {
        val card = CreditCardDetails(creditLimit = null, statementDay = 20, paymentDueDay = 10)
        val movements = listOf(spent(15, 11, 300.00), spent(1, 12, 60.00), spent(21, 12, 40.00))

        // the statement of 20 November is due on 10 December, then the one of 20 December on 10 January
        dues(movements, LocalDate.of(2026, 12, 5), details = card) shouldBe CardDues(
            due(300.00, LocalDate.of(2026, 12, 10)),
            due(100.00, LocalDate.of(2027, 1, 10)),
        )
        dues(movements, LocalDate.of(2026, 12, 21), details = card) shouldBe CardDues(
            due(360.00, LocalDate.of(2027, 1, 10)),
            due(40.00, LocalDate.of(2027, 2, 10)),
        )
    }

    @Test
    fun `what missing a payment would add, with the bank's costs`() {
        val costs = CardCosts(monthlyRatePercent = 3.0, lateFee = 200.0)
        val dues = dues(november + december, costs = costs)

        MissedPayment.of(dues.toPay!!)!!.total shouldBe (200.0 + 750.50 * 0.03 plusOrMinus 0.001)
        // some of it paid: no late fee
        val started = MissedPayment.of(
            dues(november + paid(10, 12, 500.00) + december, costs = costs).toPay!!
        )!!
        started.lateFee shouldBe null
        started.total shouldBe (250.50 * 0.03 plusOrMinus 0.001)
        // cleared: it's about the next one
        val cleared = MissedPayment.of(
            dues(november + paid(10, 12, 750.50) + december, costs = costs).toPay!!
        )!!
        cleared.total shouldBe (200.0 + 200.25 * 0.03 plusOrMinus 0.001)
    }
}
