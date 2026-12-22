package com.ivy.data.model

import androidx.compose.runtime.Immutable
import java.time.LocalDate
import kotlin.math.abs

/** What changed the amount owed on a credit card, on [date]. */
data class CardMovement(
    val date: LocalDate,
    /** What it added to the amount owed: negative for a payment or a refund. */
    val owed: Double,
    val kind: Kind,
) {
    enum class Kind {
        /** A purchase, a refund, cash taken out. */
        Spending,

        /** Money sent to the card. */
        Payment,

        /** The amount owed typed in (see [ADJUSTMENT_TITLE]): when it was spent isn't known. */
        Adjustment,
    }

    companion object {
        /** The title of the transaction that a balance typed in on an account is saved as. */
        const val ADJUSTMENT_TITLE = "Adjust balance"
    }
}

/**
 * What's owed on a credit card, by when: its last [statement], and what's been spent since, which is
 * due with the [next] one. Once a statement is paid, using the card doesn't make anything due before
 * the next one is.
 */
@Immutable
data class CardDues(
    /** Null when it isn't known: no statement text, and nothing on the card before its last statement day. */
    val statement: CardStatement?,
    /** What's owed beside [statement]. Null when nothing is, or when it isn't known by when. */
    val next: CardStatement.Due?,
) {
    /** The payment to make next: what's left of the statement, else what's been spent since. */
    val toPay: CardStatement.Due? get() = statement as? CardStatement.Due ?: next

    /** The last statement day, and when that statement is due. */
    private data class Cycle(val closing: LocalDate, val dueDate: LocalDate)

    companion object {
        private const val TOLERANCE = 0.005

        /** A purchase or a refund can reach the bank a few days later, after the statement of its day. */
        private const val LATE_DAYS = 3L
        private const val MAX_LATE = 10

        /**
         * The statement is the bank's own when its text planned a payment into the card (see
         * [CardStatement.planned]), else what the card owed on its last statement day less what's
         * been paid since. Without a statement day, everything owed is due on the next due day.
         *
         * @param movements everything on the card up to now, oldest first
         * @param costs of the card's bank, for a statement worked out here
         */
        fun of(
            details: CreditCardDetails?,
            movements: List<CardMovement>,
            planned: List<PlannedCardPayment>,
            costs: CardCosts?,
            today: LocalDate,
        ): CardDues {
            val cycle = details?.let { cycle(it, today) }
            val statement = CardStatement.planned(
                // what an older one left unpaid is on the last statement too
                payments = planned.filter { cycle == null || it.dueDate.isAfter(cycle.closing) },
                paidSince = cycle?.closing ?: today,
            ) ?: cycle?.let { closed(it, movements, costs) }

            val left = (statement as? CardStatement.Due)?.left ?: 0.0
            val lastDue = listOfNotNull(statement?.dueDate, cycle?.dueDate).maxOrNull()
            return CardDues(
                statement = statement,
                next = nextDueDate(lastDue, details?.paymentDueDay, today)
                    ?.let { due(movements.sumOf { move -> move.owed } - left, it, costs) },
            )
        }

        private fun cycle(details: CreditCardDetails, today: LocalDate): Cycle? {
            val closing = details.statementDay?.let { CreditCardCycle.cycleStart(today, it).minusDays(1) }
            // the first due day after it
            val dueDate = details.paymentDueDay?.let { day ->
                closing?.let { CreditCardCycle.nextDayOfMonth(it.plusDays(1), day) }
            }
            return if (closing != null && dueDate != null) Cycle(closing, dueDate) else null
        }

        private fun nextDueDate(lastDue: LocalDate?, dueDay: Int?, today: LocalDate): LocalDate? =
            if (lastDue != null) {
                generateSequence(lastDue) { CreditCardCycle.nextDueDate(it, dueDay ?: lastDue.dayOfMonth) }
                    .drop(1)
                    .first { !it.isBefore(today) }
            } else {
                dueDay?.let { CreditCardCycle.nextDayOfMonth(today, it) }
            }

        /** The statement of a [cycle] from what the card owed when it closed, and what's come in since. */
        private fun closed(cycle: Cycle, movements: List<CardMovement>, costs: CardCosts?): CardStatement? {
            val (before, since) = movements.partition { !it.date.isAfter(cycle.closing) }
            val payments = since.filter { it.kind == CardMovement.Kind.Payment }.map { -it.owed }
            // typed in after it closed: it may be on the statement, so it's counted there unless that's paid
            val (added, removed) = since
                .filter { it.kind == CardMovement.Kind.Adjustment && !it.date.isAfter(cycle.dueDate) }
                .partition { it.owed > 0 }
            val billed = (before + removed).sumOf { it.owed }
            val total = billed + added.sumOf { it.owed }
            // a refund isn't a payment of the statement, but there's never more left than what's owed
            val left = minOf(total - payments.sum(), movements.sumOf { it.owed })
            val paid = CardStatement.Paid(cycle.dueDate)
            return when {
                before.isEmpty() && added.isEmpty() -> null
                before.isNotEmpty() && isPaid(billed, late(before, cycle), payments) -> paid
                else -> due(left, cycle.dueDate, costs, total) ?: paid
            }
        }

        /** The purchases and refunds of a cycle's last days. */
        private fun late(before: List<CardMovement>, cycle: Cycle): List<Double> = before
            .filter { it.kind == CardMovement.Kind.Spending }
            .filter { it.date.isAfter(cycle.closing.minusDays(LATE_DAYS)) }
            .map { it.owed }
            .takeLast(MAX_LATE)

        /**
         * Whether the [payments] cover what was [billed]. The bank's statement can be without some of
         * the [late] ones, so paying exactly what's left without them covers it too.
         */
        private fun isPaid(billed: Double, late: List<Double>, payments: List<Double>): Boolean {
            val totals = late.fold(listOf(billed)) { totals, amount -> totals + totals.map { it - amount } }
            return billed < TOLERANCE || payments.runningReduce(Double::plus).any { paid ->
                paid > billed || totals.any { abs(it - paid) < TOLERANCE }
            }
        }

        private fun due(
            left: Double,
            dueDate: LocalDate,
            costs: CardCosts?,
            total: Double = left,
        ): CardStatement.Due? = CardStatement.Due(
            left = left,
            dueDate = dueDate,
            terms = costs?.let { CardBillTerms(total, minimum = null, it.lateFee, it.monthlyRatePercent) },
        ).takeIf { left > TOLERANCE }
    }
}
