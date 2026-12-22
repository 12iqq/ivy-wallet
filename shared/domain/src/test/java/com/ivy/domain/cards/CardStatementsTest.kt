package com.ivy.domain.cards

import com.ivy.base.legacy.SharedPrefs
import com.ivy.base.model.TransactionType
import com.ivy.data.db.dao.fake.FakeTransactionDao
import com.ivy.data.db.entity.TransactionEntity
import com.ivy.data.model.CardBillTerms
import com.ivy.data.model.CardCosts
import com.ivy.data.model.CardDues
import com.ivy.data.model.CardMovement
import com.ivy.data.model.CardStatement
import com.ivy.data.model.CreditCardDetails
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID

class CardStatementsTest {

    private val card = UUID.randomUUID()
    private val bank = UUID.randomUUID()
    private val details = CreditCardDetails(creditLimit = null, statementDay = 31, paymentDueDay = 25)

    private val transactions = FakeTransactionDao()
    private val prefs = mockk<SharedPrefs> { every { getString(SharedPrefs.CARD_BILL_TERMS, any()) } returns null }
    private var costs: CardCosts? = null
    private val statements = CardStatements(
        transactionDao = transactions,
        termsStore = CardBillTermsStore(prefs),
        costsSource = object : CardCostsSource {
            override fun of(cardId: UUID): CardCosts? = costs.takeIf { cardId == card }
        },
    )

    private val zone = ZoneId.of("Asia/Dubai")
    private val now = LocalDate.of(2026, 12, 22).atTime(LocalTime.NOON).atZone(zone)
    private val decemberDue = LocalDate.of(2026, 12, 25)
    private val januaryDue = LocalDate.of(2027, 1, 25)

    private fun at(day: Int, month: Int, time: LocalTime = LocalTime.NOON): Instant =
        LocalDate.of(2026, month, day).atTime(time).atZone(zone).toInstant()

    private fun purchase(amount: Double, at: Instant, title: String? = "Shop") = TransactionEntity(
        accountId = card,
        type = TransactionType.EXPENSE,
        amount = amount,
        title = title,
        dateTime = at,
    )

    private fun payment(amount: Double, at: Instant?) = TransactionEntity(
        accountId = bank,
        type = TransactionType.TRANSFER,
        // paid in another currency: what reached the card counts
        amount = amount / 2,
        toAccountId = card,
        toAmount = amount,
        dateTime = at,
    )

    private suspend fun dues(now: ZonedDateTime = this.now): CardDues = statements.of(card, details, now)

    @Test
    fun `December paid early is cleared, and purchases since are due in January`() = runTest {
        transactions.saveMany(
            listOf(
                purchase(750.50, at(20, 11)),
                payment(750.50, at(30, 11)),
                purchase(200.25, at(14, 12)),
                // somewhere else
                purchase(99.00, at(14, 12)).copy(accountId = bank),
            )
        )

        dues() shouldBe CardDues(
            statement = CardStatement.Paid(decemberDue),
            next = CardStatement.Due(200.25, januaryDue, terms = null),
        )
    }

    @Test
    fun `refunds and corrections, and nothing dated later than now`() = runTest {
        transactions.saveMany(
            listOf(
                purchase(750.50, at(20, 11)),
                // typed in as the card's balance: maybe on the statement
                purchase(20.00, at(2, 12), title = CardMovement.ADJUSTMENT_TITLE),
                purchase(200.25, at(14, 12)),
                purchase(50.25, at(15, 12)).copy(type = TransactionType.INCOME),
                purchase(80.00, at(28, 12)),
            )
        )

        dues() shouldBe CardDues(
            statement = CardStatement.Due(770.50, decemberDue, terms = null),
            next = CardStatement.Due(150.00, januaryDue, terms = null),
        )
    }

    @Test
    fun `the day counts where you are`() = runTest {
        // just before and after midnight in Dubai: both still 30 November in UTC
        transactions.save(purchase(10.00, at(30, 11, LocalTime.of(23, 59))))
        transactions.save(purchase(7.00, at(1, 12, LocalTime.of(0, 1))))

        dues() shouldBe CardDues(
            statement = CardStatement.Due(10.00, decemberDue, terms = null),
            next = CardStatement.Due(7.00, januaryDue, terms = null),
        )
    }

    @Test
    fun `the bank's statement text, waiting to be paid and then paid`() = runTest {
        costs = CardCosts(monthlyRatePercent = 3.0, lateFee = 200.0)
        // already the 25th in Dubai, not yet in UTC
        val due = at(25, 12, LocalTime.of(0, 30))
        val bill = payment(700.00, at = null).copy(dueDate = due)
        transactions.saveMany(listOf(purchase(750.50, at(20, 11)), bill))

        dues() shouldBe CardDues(
            statement = CardStatement.Due(
                left = 700.00,
                dueDate = decemberDue,
                terms = CardBillTerms(total = 700.00, minimum = null, lateFee = 200.0, monthlyRatePercent = 3.0),
            ),
            next = CardStatement.Due(
                left = 50.50,
                dueDate = januaryDue,
                terms = CardBillTerms(total = 50.50, minimum = null, lateFee = 200.0, monthlyRatePercent = 3.0),
            ),
        )

        transactions.save(bill.copy(dateTime = at(3, 12), dueDate = null, paidForDateTime = due))
        dues().statement shouldBe CardStatement.Paid(decemberDue)
    }

    @Test
    fun `what the statement text says it costs comes before what the bank publishes`() = runTest {
        costs = CardCosts(monthlyRatePercent = 3.0, lateFee = 200.0)
        val rule = UUID.randomUUID()
        every { prefs.getString(SharedPrefs.CARD_BILL_TERMS, any()) } returns "$rule|2026-12-25|700.0|35.0|230.0|3.5"
        transactions.save(payment(700.00, at = null).copy(dueDate = at(25, 12), recurringRuleId = rule))

        dues().toPay?.terms shouldBe
            CardBillTerms(total = 700.00, minimum = 35.00, lateFee = 230.0, monthlyRatePercent = 3.5)
    }

    @Test
    fun `payments count in the order they were made`() = runTest {
        transactions.saveMany(
            listOf(
                purchase(750.50, at(20, 11)),
                // not on the bank's statement yet
                purchase(18.00, at(30, 11)),
                // the statement, then some of the next one: newest first, like the database has them
                payment(10.00, at(20, 12)),
                payment(750.50, at(5, 12)),
            )
        )

        dues() shouldBe CardDues(
            statement = CardStatement.Paid(decemberDue),
            next = CardStatement.Due(8.00, januaryDue, terms = null),
        )
    }

    @Test
    fun `nothing on the card yet`() = runTest {
        dues() shouldBe CardDues(statement = null, next = null)
    }
}
