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
)

/** Where a credit card's statement stands, from the payments planned into the card (see [of]). */
@Immutable
sealed interface CardStatement {
    /** [left] of the statement is still to be paid by [dueDate] (which may have passed). */
    data class Due(val left: Double, val dueDate: LocalDate) : CardStatement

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
                ?.let { Due(it.left, it.dueDate) }
                ?: payments.filter { it.paid && !it.dueDate.isBefore(today) }
                    .maxByOrNull { it.dueDate }
                    ?.let { Paid(it.dueDate) }
    }
}
