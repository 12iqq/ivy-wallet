package com.ivy.desktop.reports

import com.ivy.data.model.CardDues
import com.ivy.data.model.CardStatement
import com.ivy.insights.ReportPeriod
import com.ivy.insights.recurring.Cadence
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Period
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.YearMonth
import java.util.Locale
import kotlin.math.roundToInt

/** Amounts and dates the way the phone app writes them. */
object Format {
    private val dayMonth = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
    private val dayMonthYear = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    private val monthYear = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
    private val shortMonth = DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH)
    private val longMonth = DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH)
    private val time = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
    private const val PERCENT = 100
    private const val NOON = 12

    /** 1,234.56 AED */
    fun money(amount: Double, currency: String): String = "${amount(amount)} $currency"

    fun amount(amount: Double): String = String.format(Locale.ENGLISH, "%,.2f", amount)

    /** 42% */
    fun percent(share: Double): String = "${(share * PERCENT).roundToInt()}%"

    /** 27 Oct, with the year when it isn't this year */
    fun day(date: LocalDate, today: LocalDate): String =
        date.format(if (date.year == today.year) dayMonth else dayMonthYear)

    /** 27 Oct 2026, 14:05 */
    fun dateTime(dateTime: LocalDateTime): String = "${dateTime.format(dayMonthYear)}, ${dateTime.format(time)}"

    /** October 2026, 2026, or Since March 2021 */
    fun period(period: ReportPeriod, span: Span): String = when (span) {
        Span.Month -> period.start.format(monthYear)
        Span.Year -> period.start.year.toString()
        Span.AllTime -> "Since ${period.start.format(monthYear)}"
    }

    /** in October 2026, in 2026, or since March 2021 */
    fun during(period: ReportPeriod, span: Span): String = when (span) {
        Span.AllTime -> "since ${period.start.format(monthYear)}"
        else -> "in ${period(period, span)}"
    }

    /** Monday */
    fun weekday(day: DayOfWeek): String = day.getDisplayName(TextStyle.FULL, Locale.ENGLISH)

    /** 8 AM, 12 PM, 9 PM */
    fun hour(hour: Int): String = when {
        hour == 0 -> "12 AM"
        hour < NOON -> "$hour AM"
        hour == NOON -> "12 PM"
        else -> "${hour - NOON} PM"
    }

    /** 4 years and 7 months, 3 months, or 12 days */
    fun duration(from: LocalDate, to: LocalDate): String {
        val between = Period.between(from, to)
        val years = plural(between.years, "year")
        val months = plural(between.months, "month")
        return when {
            between.years > 0 && between.months > 0 -> "$years and $months"
            between.years > 0 -> years
            between.months > 0 -> months
            else -> plural(between.days + 1, "day")
        }
    }

    /** 1 month, 2 months */
    fun plural(count: Int, thing: String): String = if (count == 1) "1 $thing" else "$count ${thing}s"

    /** Oct */
    fun month(date: LocalDate): String = date.format(shortMonth)

    /** October 2026 */
    fun month(month: YearMonth): String = month.format(monthYear)

    /**
     * What's to be paid on a credit card and when, like the phone's note: "October cleared · new purchases are due
     * 28 Nov", or "1,250.00 AED due 28 Oct · 300.00 AED more due 28 Nov". Null when there's nothing to say.
     */
    fun dues(dues: CardDues, currency: String, today: LocalDate): String? {
        val next = dues.next
        return when (val statement = dues.statement) {
            null -> next?.let { due(it, currency, today) }
            is CardStatement.Due -> listOfNotNull(
                due(statement, currency, today),
                next?.let { "${money(it.left, currency)} more due ${day(it.dueDate, today)}" },
            ).joinToString(" · ")

            is CardStatement.Paid -> listOfNotNull(
                "${statement.dueDate.format(longMonth)} cleared",
                next?.let { "new purchases are due ${day(it.dueDate, today)}" },
            ).joinToString(" · ")
        }
    }

    private fun due(due: CardStatement.Due, currency: String, today: LocalDate): String {
        val verb = if (due.dueDate.isBefore(today)) "was due" else "due"
        return "${money(due.left, currency)} $verb ${day(due.dueDate, today)}"
    }

    /** How often a recurring charge comes */
    fun cadence(cadence: Cadence): String = when (cadence) {
        Cadence.Weekly -> "Weekly"
        Cadence.Monthly -> "Monthly"
        Cadence.Quarterly -> "Every 3 months"
        Cadence.Yearly -> "Yearly"
    }
}
