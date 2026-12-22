package com.ivy.desktop.reports

import org.junit.Test
import java.time.YearMonth
import kotlin.test.assertEquals

class FormatTest {

    @Test
    fun `a whole month`() {
        assertEquals("July 2026", Format.month(YearMonth.of(2026, 7)))
    }
}
