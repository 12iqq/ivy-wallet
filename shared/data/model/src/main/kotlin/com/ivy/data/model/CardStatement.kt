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
 * missing the payment would cost (see [CardStatement.Due.ifNotPaid]).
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
    data class Due(val left: Double, val dueDate: LocalDate, val terms: CardBillTerms?) : CardStatement {
        /**
         * About how much more you'd owe if nothing more is paid: the late fee unless the minimum
         * is paid, and a month's interest on what's left, which the bank charges from each
         * purchase's date when a statement isn't paid in full. Null when neither is known.
         */
        fun ifNotPaid(): Double? {
            val fee = terms?.lateFee?.takeUnless { minimumPaid() }
            val interest = interest()
            return if (fee == null && interest == null) null else (fee ?: 0.0) + (interest ?: 0.0)
        }

        /** About how much more with only the minimum paid: a month's interest. Null once it's paid. */
        fun ifMinimumPaid(): Double? = interest()?.takeIf { terms?.minimum != null && !minimumPaid() }

        private fun interest(): Double? = terms?.monthlyRatePercent?.let { left * it / PERCENT }

        private fun minimumPaid(): Boolean {
            val paid = terms?.let { it.total - left } ?: 0.0
            val minimum = terms?.minimum ?: return paid > TOLERANCE
            return paid > minimum - TOLERANCE
        }
    }

    /** The statement due on [dueDate] is paid: what's spent since goes on the next one. */
    data class Paid(val dueDate: LocalDate) : CardStatement

    companion object {
        private const val PERCENT = 100.0
        private const val TOLERANCE = 0.005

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
