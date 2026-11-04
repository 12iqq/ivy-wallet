package com.ivy.data.model

import androidx.compose.runtime.Immutable
import java.time.LocalDate

/**
 * A payment planned into a credit card for its statement, from the bank's statement text or
 * planned by hand: [left] still to pay by [dueDate], or [paid].
 */
data class PlannedCardPayment(
    val dueDate: LocalDate,
    val left: Double,
    val paid: Boolean,
    val terms: CardBillTerms?,
)

/**
 * What a card's statement says beside the amount, with the card's rate: enough to estimate what
 * missing the payment would cost (see [MissedPayment]).
 */
data class CardBillTerms(
    val total: Double,
    val minimum: Double?,
    /** Charged when not even the minimum is paid by the due date. */
    val lateFee: Double?,
    /** Interest (an Islamic card's profit) a month on a statement not paid in full, in percent. */
    val monthlyRatePercent: Double?,
)

/** Where a credit card's statement stands, from the payments planned into the card (see [of]). */
@Immutable
sealed interface CardStatement {
    /** [left] of the statement is still to be paid by [dueDate] (which may have passed). */
    data class Due(val left: Double, val dueDate: LocalDate, val terms: CardBillTerms?) : CardStatement

    /** The statement due on [dueDate] is paid: what's spent since goes on the next one. */
    data class Paid(val dueDate: LocalDate) : CardStatement

    companion object {
        /**
         * The earliest payment still to make, else the latest one paid for a due date that
         * hasn't passed. Null when there's neither: then the card's due day is all there is.
         */
        fun of(payments: List<PlannedCardPayment>, today: LocalDate): CardStatement? =
            payments.filter { !it.paid && it.left > 0.0 }
                .minByOrNull { it.dueDate }
                ?.let { Due(it.left, it.dueDate, it.terms) }
                ?: payments.filter { it.paid && !it.dueDate.isBefore(today) }
                    .maxByOrNull { it.dueDate }
                    ?.let { Paid(it.dueDate) }
    }
}

/** About what missing a [CardStatement.Due] would add, from its [CardBillTerms]. */
object MissedPayment {
    private const val PERCENT = 100.0
    private const val TOLERANCE = 0.005

    /**
     * If nothing more is paid: the late fee unless the minimum is paid, and a month's interest on
     * what's left, which banks charge from each purchase's date when a statement isn't paid in
     * full. Null when neither is known.
     */
    fun ifNotPaid(due: CardStatement.Due): Double? {
        val fee = due.terms?.lateFee?.takeUnless { minimumPaid(due) }
        val interest = interest(due)
        return if (fee == null && interest == null) null else (fee ?: 0.0) + (interest ?: 0.0)
    }

    /** With only the minimum paid: a month's interest. Null once the minimum is paid. */
    fun ifMinimumPaid(due: CardStatement.Due): Double? =
        interest(due)?.takeIf { due.terms?.minimum != null && !minimumPaid(due) }

    private fun interest(due: CardStatement.Due): Double? =
        due.terms?.monthlyRatePercent?.let { due.left * it / PERCENT }

    private fun minimumPaid(due: CardStatement.Due): Boolean {
        val paid = due.terms?.let { it.total - due.left } ?: 0.0
        val minimum = due.terms?.minimum ?: return paid > TOLERANCE
        return paid > minimum - TOLERANCE
    }
}
