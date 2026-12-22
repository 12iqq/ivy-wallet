package com.ivy.desktop.data

import com.ivy.data.model.CardDues
import com.ivy.data.model.CardStatement
import com.ivy.insights.FlowKind
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LedgerTest {

    private val zone: ZoneId = ZoneOffset.ofHours(4)
    private val now: Instant = at(2026, 10, 27)

    @Test
    fun `balances count income, spending and transfers up to now`() {
        val ledger = ledger(
            transactions = listOf(
                trn("t1", TransactionType.INCOME, 5000.0, at(2026, 10, 1)),
                trn("t2", TransactionType.EXPENSE, 120.0, at(2026, 10, 5)),
                trn("t3", TransactionType.TRANSFER, 1000.0, at(2026, 10, 10), toAccount = "card"),
                // dated in the future: not in the balance yet
                trn("t4", TransactionType.EXPENSE, 50.0, at(2026, 11, 2)),
                // a planned payment that isn't paid yet
                trn("t5", TransactionType.EXPENSE, 75.0, null),
                trn("t6", TransactionType.EXPENSE, 9.0, at(2026, 10, 6), deleted = true),
            )
        )

        val balances = ledger.accounts.associate { it.id.value to it.balance }
        assertEquals(3880.0, balances["bank"])
        assertEquals(1000.0, balances["card"])
        assertEquals(listOf("t4", "t3", "t2", "t1"), ledger.transactions.map { it.id.value })
        // reports count the future-dated one, like the phone
        assertEquals(
            listOf(FlowKind.Income, FlowKind.Expense, FlowKind.Expense),
            ledger.records.map { it.kind }.sorted(),
        )
        assertEquals(LocalDate.of(2026, 10, 10), ledger.balanceDeltas.first { it.amount == -1000.0 }.date)
    }

    @Test
    fun `a transfer can arrive as a different amount`() {
        val ledger = ledger(
            transactions = listOf(
                trn("t1", TransactionType.TRANSFER, 100.0, at(2026, 10, 3), toAccount = "card", toAmount = 99.5),
            )
        )
        assertEquals(99.5, ledger.accounts.single { it.id.value == "card" }.balance)
    }

    @Test
    fun `an account in another currency stays out of reports and the total`() {
        val ledger = ledger(
            accounts = listOf(account("bank"), account("usd", currency = "USD")),
            transactions = listOf(
                trn("t1", TransactionType.EXPENSE, 10.0, at(2026, 10, 3)),
                trn("t2", TransactionType.EXPENSE, 20.0, at(2026, 10, 3), account = "usd"),
            )
        )

        assertEquals(setOf("USD"), ledger.otherCurrencies)
        assertEquals(listOf(10.0), ledger.records.map { it.amount })
        assertEquals(listOf(-10.0), ledger.balanceDeltas.map { it.amount })
        assertEquals(-20.0, ledger.accounts.single { it.id.value == "usd" }.balance)
    }

    @Test
    fun `recurring charges get past expenses with a name, and the planned payments' names`() {
        val ledger = ledger(
            transactions = listOf(
                trn("t1", TransactionType.EXPENSE, 39.0, at(2026, 10, 12), title = "Streaming"),
                trn("t2", TransactionType.EXPENSE, 12.0, at(2026, 10, 13)),
                trn("t3", TransactionType.EXPENSE, 39.0, at(2026, 11, 12), title = "Streaming"),
            ),
            rules = listOf(
                BackupRule(RuleId("r1"), "  Rent ", TransactionType.EXPENSE, oneTime = false, isDeleted = null),
                BackupRule(RuleId("r2"), "Laptop", TransactionType.EXPENSE, oneTime = true, isDeleted = null),
            ),
        )

        assertEquals(listOf("Streaming"), ledger.charges.map { it.name })
        assertEquals(setOf("rent"), ledger.plannedNames)
    }

    @Test
    fun `a credit card paid before its due date is cleared, and what's bought since is due a month later`() {
        // now is 27 Oct: the last statement closed on 15 Oct and is due on 10 Nov
        val onStatement = spent(400.0, day = 3)
        val since = spent(60.0, day = 20)
        val payment = paid(400.0, day = 18)

        val next = CardStatement.Due(60.0, LocalDate.of(2026, 12, 10), terms = null)
        assertEquals(
            CardDues(CardStatement.Paid(LocalDate.of(2026, 11, 10)), next),
            cardDues(onStatement, since, payment),
        )
        assertEquals(400.0, (cardDues(onStatement, since)?.statement as? CardStatement.Due)?.left)
        // the bank's own statement, as the phone plans it
        val planned =
            payment.copy(dateTime = null, dueDate = at(2026, 11, 9).toEpochMilli(), amount = 100.0, toAmount = 380.0)
        assertEquals(
            CardStatement.Due(380.0, LocalDate.of(2026, 11, 9), terms = null),
            cardDues(onStatement, since, planned)?.statement,
        )
        val paid = payment.copy(paidForDateTime = at(2026, 11, 9).toEpochMilli(), amount = 380.0)
        assertEquals(CardStatement.Paid(LocalDate.of(2026, 11, 9)), cardDues(onStatement, since, paid)?.statement)
        // other accounts have nothing due
        assertNull(ledger(transactions = listOf(onStatement)).accounts.first().dues)
    }

    @Test
    fun `refunds, corrections and payments count on a card like they do on the phone`() {
        val due = LocalDate.of(2026, 11, 10)

        assertEquals(
            CardDues(
                CardStatement.Due(320.0, due, terms = null),
                CardStatement.Due(50.0, due.plusMonths(1), terms = null),
            ),
            cardDues(
                spent(400.0, day = 3),
                // sent in another currency: what reached the card counts
                paid(25.0, day = 18).copy(toAmount = 100.0),
                // the card's balance typed in: maybe on the statement
                spent(20.0, day = 19).copy(title = "Adjust balance"),
                spent(60.0, day = 20),
                spent(10.0, day = 21).copy(type = TransactionType.INCOME),
                // not there, and not yet
                spent(500.0, day = 2).copy(isDeleted = true),
                spent(75.0, day = 30),
            ),
        )
        // the statement without the purchase of its last day, then some of the next one; in any order
        assertEquals(
            CardStatement.Paid(due),
            cardDues(paid(5.0, day = 24), paid(400.0, day = 18), spent(18.0, day = 15), spent(400.0, day = 3))
                ?.statement,
        )
    }

    /** What's owed on a card with its statement on the 15th, due on the 10th */
    private fun cardDues(vararg transactions: BackupTransaction): CardDues? {
        val card = account("card").copy(accountType = "CREDIT_CARD", statementDay = 15, paymentDueDay = 10)
        return ledger(accounts = listOf(account("bank"), card), transactions = transactions.toList())
            .accounts.single { it.id.value == "card" }.dues
    }

    /** Something bought with the card on a [day] of October */
    private fun spent(amount: Double, day: Int): BackupTransaction =
        trn("$amount on $day", TransactionType.EXPENSE, amount, at(2026, 10, day), account = "card")

    private fun paid(amount: Double, day: Int): BackupTransaction =
        trn("$amount on $day", TransactionType.TRANSFER, amount, at(2026, 10, day), toAccount = "card")

    private fun ledger(
        accounts: List<BackupAccount> = listOf(account("bank"), account("card")),
        transactions: List<BackupTransaction>,
        rules: List<BackupRule> = emptyList(),
    ): Ledger = LedgerBuilder.build(
        Backup(
            accounts = accounts,
            categories = emptyList(),
            transactions = transactions,
            plannedPaymentRules = rules,
            settings = listOf(BackupSettings("AED")),
            tags = null,
            tagAssociations = null,
        ),
        zone,
        now,
    )

    private fun account(id: String, currency: String? = null): BackupAccount = BackupAccount(
        id = AccountId(id),
        name = id,
        currency = currency,
        color = null,
        orderNum = null,
        includeInBalance = null,
        accountType = null,
        creditLimit = null,
        statementDay = null,
        paymentDueDay = null,
        isDeleted = null,
    )

    @Suppress("LongParameterList")
    private fun trn(
        id: String,
        type: TransactionType,
        amount: Double,
        time: Instant?,
        account: String = "bank",
        toAccount: String? = null,
        toAmount: Double? = null,
        title: String? = null,
        deleted: Boolean = false,
    ): BackupTransaction = BackupTransaction(
        id = TransactionId(id),
        accountId = AccountId(account),
        type = type,
        amount = amount,
        toAccountId = toAccount?.let(::AccountId),
        toAmount = toAmount,
        title = title,
        description = null,
        bankDetails = null,
        dateTime = time?.toEpochMilli(),
        dueDate = null,
        paidForDateTime = null,
        categoryId = null,
        recurringRuleId = null,
        isDeleted = deleted,
    )

    private fun at(year: Int, month: Int, day: Int): Instant =
        LocalDate.of(year, month, day).atTime(12, 0).atZone(zone).toInstant()
}
