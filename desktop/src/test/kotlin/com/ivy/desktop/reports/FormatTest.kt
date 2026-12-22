package com.ivy.desktop.reports

import com.ivy.data.model.CardDues
import com.ivy.data.model.CardStatement
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FormatTest {

    private val today = LocalDate.of(2026, 10, 27)

    @Test
    fun `a whole month`() {
        assertEquals("July 2026", Format.month(YearMonth.of(2026, 7)))
    }

    @Test
    fun `what's to be paid on a credit card`() {
        fun due(left: Double, month: Int, day: Int): CardStatement.Due =
            CardStatement.Due(left, LocalDate.of(2026, month, day), terms = null)
        fun text(statement: CardStatement?, next: CardStatement.Due?): String? =
            Format.dues(CardDues(statement, next), "AED", today)
        val paid = CardStatement.Paid(LocalDate.of(2026, 10, 28))

        assertEquals("October cleared", text(paid, null))
        assertEquals("October cleared · new purchases are due 28 Nov", text(paid, due(300.0, 11, 28)))
        assertEquals("1,250.00 AED due 28 Oct", text(due(1250.0, 10, 28), null))
        assertEquals(
            "1,250.00 AED due 28 Oct · 300.00 AED more due 28 Nov",
            text(due(1250.0, 10, 28), due(300.0, 11, 28)),
        )
        assertEquals("1,250.00 AED due 27 Oct", text(due(1250.0, 10, 27), null))
        assertEquals("1,250.00 AED was due 26 Oct", text(due(1250.0, 10, 26), null))
        assertEquals("300.00 AED due 28 Nov", text(null, due(300.0, 11, 28)))
        assertNull(text(null, null))
    }
}
