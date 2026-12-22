package com.ivy.autocapture.parser

import java.time.LocalDate

/** A credit card's statement: what it owes and when that's due. */
@Suppress("DataClassTypedIDs")
data class CardBill(
    val bankId: String,
    /** Last digits of the card, when the text names them. */
    val last4: String?,
    val currency: String,
    val totalDue: Double,
    val minimumDue: Double?,
    val dueDate: LocalDate,
    /** When the text says what missing the minimum costs. */
    val lateFee: Double?,
)

/**
 * How banks word a credit card's statement text. Every bank's texts are read with all of these,
 * so a new bank's statement only needs its wording added to the right list, with a test in
 * CardBillParserTest that uses the bank's text, and [VERSION] raised.
 */
internal object StatementWordings {
    /** Raised with each new wording: the app then reads the statements of the last weeks again, once. */
    const val VERSION = 2

    /** What's owed in full, just before the amount. */
    val total = listOf(
        // ADCB: "Total due to avoid fin. charges: AED1,234.56"; "Total amount due AED 1,234.56"
        """total\s+(?:amount\s+)?due""",
        // Emirates Islamic: "Amount to be paid to avoid charges: AED 640.25"
        """amount\s+to\s+be\s+paid""",
    )

    /** The minimum payment, just before the amount. */
    val minimum = listOf(
        // ADCB: "Pay min. AED100.00"; Emirates Islamic: "Minimum Amount Due: AED 100.00"
        """min(?:imum)?\.?\s+(?:amount\s+)?(?:due\s*)?(?:of\s+)?""",
    )

    /** The late payment fee, where {amount} is. */
    val lateFee = listOf(
        // ADCB: "Pay min. AED100.00 by due date to avoid AED241.50 late fees."
        """avoid\s+{amount}\s+late\s+(?:payment\s+)?fees?""",
    )

    /** Just before the due date. */
    val dueDate = listOf(
        // ADCB: "Due date Oct 30 2026"; Emirates Islamic: "Due Date: 25/11/2026"; "due on September 3, 2026"
        """due\s+(?:date|by|on)\b\s*(?:is\s+)?""",
    )

    /** The card's last digits: "Cr.Card XXX1234", "Credit Card ending 5678", "Card XX9012", "card ending *234". */
    val last4 = listOf(
        """card\b\s*(?:no\.?\s*)?(?:ending\s*(?:with|in)?\s*)?[X*•]*\s?(\d{4}|(?<=[X*•])\d{3})\b""",
    )
}

/**
 * Reads a credit card's statement text, from any bank, with [StatementWordings]. Needs the total
 * due and the due date. Some banks name the card by its first digits instead ("Card Starting:
 * 512345"); then the card is the bank's only credit card (see CardBillPlanner).
 */
@Suppress("MagicNumber", "ReturnCount")
object CardBillParser {
    private const val AMOUNT = """([A-Za-z]{3})\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)"""

    private val total = StatementWordings.total.map { Regex("""(?i)\b$it\b[^:\d]{0,40}:?\s*$AMOUNT""") }
    private val minimum = StatementWordings.minimum.map { Regex("""(?i)\b$it:?\s*$AMOUNT""") }
    private val lateFee = StatementWordings.lateFee.map { Regex("""(?i)\b""" + it.replace("{amount}", AMOUNT)) }
    private val dueAt = StatementWordings.dueDate.map { Regex("""(?i)\b$it:?\s*""") }
    private val card = StatementWordings.last4.map { Regex("""(?i)\b$it""") }

    private val monthDayYear = Regex("""^([A-Za-z]{3,9})\.?\s+(\d{1,2}),?\s+(\d{4})\b""")
    private val dayMonthYear = Regex("""^(\d{1,2})[\s\-/]([A-Za-z]{3,9})[\s\-/,]+(\d{4}|\d{2})\b""")
    private val numeric = Regex("""^(\d{1,2})[/\-.](\d{1,2})[/\-.](\d{4})\b""")
    private val iso = Regex("""^(\d{4})-(\d{2})-(\d{2})\b""")
    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    fun parse(bankId: String, body: String): CardBill? {
        val text = body.replace(Regex("\\s+"), " ").trim()
        if (!text.contains("card", ignoreCase = true)) return null
        val (currency, totalDue) = firstMatch(total, text)?.let(::amount) ?: return null
        val dueDate = dueDate(text) ?: return null
        if (totalDue <= 0.0) return null
        return CardBill(
            bankId = bankId,
            last4 = firstMatch(card, text)?.groupValues?.get(1),
            currency = currency,
            totalDue = totalDue,
            minimumDue = firstMatch(minimum, text)?.let(::amount)?.second,
            dueDate = dueDate,
            lateFee = firstMatch(lateFee, text)?.let(::amount)?.second,
        )
    }

    /** The match that comes first in [text], whichever wording it is. */
    private fun firstMatch(wordings: List<Regex>, text: String): MatchResult? =
        wordings.mapNotNull { it.find(text) }.minByOrNull { it.range.first }

    private fun amount(match: MatchResult): Pair<String, Double>? {
        val value = match.groupValues[2].replace(",", "").toDoubleOrNull() ?: return null
        return match.groupValues[1].uppercase() to value
    }

    private fun dueDate(text: String): LocalDate? = dueAt.asSequence()
        .flatMap { it.findAll(text) }
        .sortedBy { it.range.first }
        .firstNotNullOfOrNull { date(text.substring(it.range.last + 1)) }

    private fun date(text: String): LocalDate? =
        monthDayYear.find(text)?.let {
            of(year = it.groupValues[3], month = month(it.groupValues[1]), day = it.groupValues[2])
        }
            ?: dayMonthYear.find(text)?.let {
                of(year = it.groupValues[3], month = month(it.groupValues[2]), day = it.groupValues[1])
            }
            // banks here write the day first
            ?: numeric.find(text)?.let {
                of(year = it.groupValues[3], month = it.groupValues[2].toIntOrNull(), day = it.groupValues[1])
            }
            ?: iso.find(text)?.let {
                of(year = it.groupValues[1], month = it.groupValues[2].toIntOrNull(), day = it.groupValues[3])
            }

    private fun month(name: String): Int? = months.indexOf(name.take(3).lowercase()).takeIf { it >= 0 }?.plus(1)

    private fun of(year: String, month: Int?, day: String): LocalDate? {
        val y = year.toIntOrNull()?.let { if (it < 100) 2000 + it else it } ?: return null
        return runCatching { LocalDate.of(y, month ?: return null, day.toInt()) }.getOrNull()
    }
}
