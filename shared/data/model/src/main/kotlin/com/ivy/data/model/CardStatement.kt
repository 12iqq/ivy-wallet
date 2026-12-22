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

/** What a bank's cards cost when a statement isn't paid, from its published key facts. */
data class CardCosts(
    /** Interest (an Islamic card's profit) a month, in percent. */
    val monthlyRatePercent: Double,
    /** For not paying even the minimum by the due date, VAT included. */
    val lateFee: Double,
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

/** Where a credit card's statement stands: the bank's own (see [planned]), or worked out by [CardDues]. */
@Immutable
sealed interface CardStatement {
    val dueDate: LocalDate

    /** [left] of the statement is still to be paid by [dueDate] (which may have passed). */
    data class Due(
        val left: Double,
        override val dueDate: LocalDate,
        val terms: CardBillTerms?,
    ) : CardStatement

    /** The statement due on [dueDate] is paid: what's spent since goes on the next one. */
    data class Paid(override val dueDate: LocalDate) : CardStatement

    companion object {
        /**
         * From the payments planned into the card: the earliest one still to make, else the latest
         * one paid for a statement due on [paidSince] or later. Null when there's neither.
         */
        fun planned(payments: List<PlannedCardPayment>, paidSince: LocalDate): CardStatement? =
            payments.filter { !it.paid && it.left > 0.0 }
                .minByOrNull { it.dueDate }
                ?.let { Due(it.left, it.dueDate, it.terms) }
                ?: payments.filter { it.paid && !it.dueDate.isBefore(paidSince) }
                    .maxByOrNull { it.dueDate }
                    ?.let { Paid(it.dueDate) }
    }
}

/** About what missing a [CardStatement.Due] would add, from its [CardBillTerms]: an estimate. */
@Immutable
data class MissedPayment(
    /** Null when the minimum is paid, or the fee isn't known. */
    val lateFee: Double?,
    /** A month's, on what's left: banks charge it from each purchase's date. Null when not known. */
    val interest: Double?,
) {
    val total: Double get() = (lateFee ?: 0.0) + (interest ?: 0.0)

    companion object {
        private const val PERCENT = 100.0
        private const val TOLERANCE = 0.005

        /** If nothing more is paid. Null when neither the fee nor the rate is known. */
        fun of(due: CardStatement.Due): MissedPayment? {
            val terms = due.terms ?: return null
            val missed = MissedPayment(
                lateFee = terms.lateFee?.takeUnless { minimumPaid(due.left, terms) },
                interest = terms.monthlyRatePercent?.let { due.left * it / PERCENT },
            )
            return missed.takeIf { it.lateFee != null || it.interest != null }
        }

        private fun minimumPaid(left: Double, terms: CardBillTerms): Boolean {
            val paid = terms.total - left
            return if (terms.minimum != null) paid > terms.minimum - TOLERANCE else paid > TOLERANCE
        }
    }
}
