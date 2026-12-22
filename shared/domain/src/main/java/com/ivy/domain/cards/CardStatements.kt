package com.ivy.domain.cards

import com.ivy.base.model.TransactionType
import com.ivy.data.db.dao.read.TransactionDao
import com.ivy.data.db.entity.TransactionEntity
import com.ivy.data.model.CardBillTerms
import com.ivy.data.model.CardCosts
import com.ivy.data.model.CardDues
import com.ivy.data.model.CardMovement
import com.ivy.data.model.CreditCardDetails
import com.ivy.data.model.PlannedCardPayment
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID
import javax.inject.Inject

/**
 * What's owed on a credit card and by when ([CardDues]), from everything on the card and the payments
 * planned into it: the bank's statement text becomes one (auto-add's CardBillPlanner), or you plan one
 * yourself.
 */
class CardStatements @Inject constructor(
    private val transactionDao: TransactionDao,
    private val termsStore: CardBillTermsStore,
    private val costsSource: CardCostsSource,
) {
    suspend fun of(
        cardId: UUID,
        details: CreditCardDetails?,
        now: ZonedDateTime = ZonedDateTime.now(),
    ): CardDues {
        val payments = transactionDao.findAllTransfersToAccount(cardId)
        val costs = costsSource.of(cardId)
        return CardDues.of(
            details = details,
            movements = (transactionDao.findAllByAccount(cardId) + payments)
                .mapNotNull { transaction -> transaction.dateTime?.let { it to transaction } }
                .filter { (at, _) -> !at.isAfter(now.toInstant()) }
                .sortedBy { (at, _) -> at }
                .map { (at, transaction) -> movement(cardId, transaction, at, now.zone) },
            planned = payments.mapNotNull { planned(it, costs, now.zone) },
            costs = costs,
            today = now.toLocalDate(),
        )
    }

    private fun movement(cardId: UUID, transaction: TransactionEntity, at: Instant, zone: ZoneId): CardMovement {
        val isPayment = transaction.toAccountId == cardId
        return CardMovement(
            date = at.atZone(zone).toLocalDate(),
            owed = when {
                isPayment -> -(transaction.toAmount ?: transaction.amount)
                transaction.type == TransactionType.INCOME -> -transaction.amount
                else -> transaction.amount
            },
            kind = when {
                isPayment -> CardMovement.Kind.Payment
                transaction.title == CardMovement.ADJUSTMENT_TITLE -> CardMovement.Kind.Adjustment
                else -> CardMovement.Kind.Spending
            },
        )
    }

    private fun planned(transaction: TransactionEntity, costs: CardCosts?, zone: ZoneId): PlannedCardPayment? {
        val due = transaction.dueDate
        val paidFor = transaction.paidForDateTime
        return when {
            // still waiting under Upcoming
            transaction.dateTime == null && due != null -> {
                val left = transaction.toAmount ?: transaction.amount
                PlannedCardPayment(
                    dueDate = due.atZone(zone).toLocalDate(),
                    left = left,
                    paid = false,
                    terms = transaction.recurringRuleId?.let(termsStore::find)
                        ?: costs?.let { CardBillTerms(left, minimum = null, it.lateFee, it.monthlyRatePercent) },
                )
            }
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
