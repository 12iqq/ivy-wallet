package com.ivy.legacy.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ivy.data.model.CardDues
import com.ivy.data.model.CardStatement
import com.ivy.data.model.MissedPayment
import com.ivy.design.l0_system.UI
import com.ivy.design.l0_system.style
import com.ivy.legacy.utils.format
import com.ivy.ui.R
import com.ivy.wallet.ui.theme.Green
import com.ivy.wallet.ui.theme.Red
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

private const val SoonDays = 3L
private const val BadgeAlpha = 0.12f

/**
 * A credit card's [dues] in a line: what's to pay and by when, or the month that's cleared and when
 * new purchases are due. Below it, quietly, what missing a statement's payment would cost.
 */
@Composable
fun CardDuesLine(
    dues: CardDues,
    currency: String,
    modifier: Modifier = Modifier,
    today: LocalDate = LocalDate.now(),
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        val statement = dues.statement
        if (statement is CardStatement.Paid) {
            val next = dues.next
            Headline(
                text = if (next != null) {
                    stringResource(R.string.card_cleared_next, monthOf(statement), dayMonth(next.dueDate))
                } else {
                    stringResource(R.string.card_cleared, monthOf(statement))
                },
                color = Green,
            )
        } else {
            dues.toPay?.let { ToPay(it, currency, today) }
        }
        if (statement is CardStatement.Due) {
            MissedPayment.of(statement)?.let {
                Detail(stringResource(R.string.card_missed, amount(it.total, currency)))
            }
        }
    }
}

/**
 * The note on a credit card's own page: its last bill, cleared or to pay by when, and the next one so
 * far. Below the one to pay first, quietly, what missing it would cost. Nothing when nothing is due.
 */
@Composable
fun CardDuesNote(
    dues: CardDues,
    currency: String,
    modifier: Modifier = Modifier,
    today: LocalDate = LocalDate.now(),
) {
    val bills = listOfNotNull(
        dues.statement?.let { it to R.string.card_bill },
        dues.next?.let { it to R.string.card_bill_so_far },
    )
    if (bills.isEmpty()) return
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(UI.colors.pure, UI.shapes.r4)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        bills.forEach { (bill, title) ->
            Bill(
                title = stringResource(title, monthOf(bill)),
                bill = bill,
                missed = dues.toPay?.takeIf { it == bill }?.let(MissedPayment::of),
                currency = currency,
                today = today,
            )
        }
    }
}

@Composable
private fun Bill(title: String, bill: CardStatement, missed: MissedPayment?, currency: String, today: LocalDate) {
    val due = bill as? CardStatement.Due
    val color = when {
        due == null -> Green
        isSoon(due, today) -> Red
        else -> UI.colors.pureInverse
    }
    Row(verticalAlignment = if (due == null) Alignment.CenterVertically else Alignment.Top) {
        Icon(
            modifier = Modifier
                .size(32.dp)
                .background(color.copy(alpha = BadgeAlpha), UI.shapes.rFull)
                .padding(4.dp),
            painter = painterResource(if (due == null) R.drawable.ic_check else R.drawable.ic_calendar),
            contentDescription = null,
            tint = color,
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row {
                Text(
                    modifier = Modifier.weight(1f),
                    text = title,
                    style = UI.typo.b2.style(fontWeight = FontWeight.Bold),
                )
                Text(
                    text = due?.let { amount(it.left, currency) } ?: stringResource(R.string.card_bill_cleared),
                    maxLines = 1,
                    style = (if (due == null) UI.typo.b2 else UI.typo.nB2)
                        .style(color = color, fontWeight = FontWeight.Bold),
                )
            }
            if (due != null) DueDate(due.dueDate, today, color)
            if (missed != null) Missed(missed, currency)
        }
    }
}

@Composable
private fun Missed(missed: MissedPayment, currency: String) {
    Detail(stringResource(R.string.card_missed, amount(missed.total, currency)))
    val fee = missed.lateFee
    val interest = missed.interest
    if (fee != null && interest != null) {
        Detail(stringResource(R.string.card_missed_parts, fee.format(currency), interest.format(currency)))
    }
}

/** "Due 25 Dec · in 3 days" */
@Composable
private fun DueDate(dueDate: LocalDate, today: LocalDate, color: Color) {
    val days = ChronoUnit.DAYS.between(today, dueDate).toInt()
    Detail(
        text = when {
            days < 0 -> stringResource(R.string.was_due_on, dayMonth(dueDate))
            days == 0 -> stringResource(R.string.due_today)
            days == 1 -> stringResource(R.string.due_tomorrow)
            else -> stringResource(R.string.due_on_in_days, dayMonth(dueDate), days)
        },
        color = color,
    )
}

/** "1,234.50 AED due 25 Dec · in 3 days" */
@Composable
private fun ToPay(due: CardStatement.Due, currency: String, today: LocalDate) {
    val days = ChronoUnit.DAYS.between(today, due.dueDate).toInt()
    val left = amount(due.left, currency)
    Headline(
        text = when {
            days < 0 -> stringResource(R.string.statement_overdue, left, dayMonth(due.dueDate))
            days == 0 -> stringResource(R.string.statement_due_today, left)
            days == 1 -> stringResource(R.string.statement_due_tomorrow, left)
            else -> stringResource(R.string.statement_due_in_days, left, dayMonth(due.dueDate), days)
        },
        color = if (isSoon(due, today)) Red else UI.colors.pureInverse,
    )
}

@Composable
private fun Headline(text: String, color: Color) {
    Text(text = text, style = UI.typo.c.style(color = color, fontWeight = FontWeight.Bold))
}

@Composable
private fun Detail(text: String, color: Color = UI.colors.gray) {
    Text(text = text, style = UI.typo.c.style(color = color))
}

/** Due in a few days, or late already: shown in red. */
private fun isSoon(due: CardStatement.Due, today: LocalDate): Boolean = !due.dueDate.isAfter(today.plusDays(SoonDays))

/** The month a statement is due in: the statement due on 25 December is December's. */
private fun monthOf(statement: CardStatement): String =
    statement.dueDate.format(DateTimeFormatter.ofPattern("LLLL"))

private fun dayMonth(date: LocalDate): String = date.format(DateTimeFormatter.ofPattern("d MMM"))

private fun amount(value: Double, currency: String): String = "${value.format(currency)} $currency"
