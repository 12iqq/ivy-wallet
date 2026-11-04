package com.ivy.domain.cards

import com.ivy.data.db.dao.read.TransactionDao
import com.ivy.data.db.entity.TransactionEntity
import com.ivy.data.model.CardStatement
import com.ivy.data.model.PlannedCardPayment
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import javax.inject.Inject

/**
 * Where a credit card's statement stands, from the payments planned into the card: the bank's
 * statement text becomes one (auto-add's CardBillPlanner), or you plan one yourself.
 */
class CardStatements @Inject constructor(
    private val transactionDao: TransactionDao,
    private val termsStore: CardBillTermsStore,
) {
    suspend fun of(cardId: UUID, today: LocalDate = LocalDate.now()): CardStatement? {
        val zone = ZoneId.systemDefault()
        val planned = transactionDao.findAllTransfersToAccount(cardId).mapNotNull { planned(it, zone) }
        return CardStatement.of(planned, today)
    }

    private fun planned(transaction: TransactionEntity, zone: ZoneId): PlannedCardPayment? {
        val due = transaction.dueDate
        val paidFor = transaction.paidForDateTime
        return when {
            // still waiting under Upcoming
            transaction.dateTime == null && due != null -> PlannedCardPayment(
                dueDate = due.atZone(zone).toLocalDate(),
                left = transaction.toAmount ?: transaction.amount,
                paid = false,
                terms = transaction.recurringRuleId?.let(termsStore::find),
            )
            // paid, for the day it was due
            transaction.dateTime != null && paidFor != null -> PlannedCardPayment(
                dueDate = paidFor.atZone(zone).toLocalDate(),
                left = 0.0,
                paid = true,
                terms = null,
            )

            else -> null
        }
    }
}
