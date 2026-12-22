package com.ivy.data.model

import io.kotest.matchers.shouldBe
import org.junit.Test
import java.time.LocalDate

class CreditCardCycleTest {

    @Test
    fun `cycle started after this month's statement day`() {
        CreditCardCycle.cycleStart(LocalDate.of(2026, 10, 20), 15) shouldBe LocalDate.of(2026, 10, 16)
    }

    @Test
    fun `on the statement day the cycle is still the previous one`() {
        CreditCardCycle.cycleStart(LocalDate.of(2026, 10, 15), 15) shouldBe LocalDate.of(2026, 9, 16)
    }

    @Test
    fun `before the statement day the cycle started last month`() {
        CreditCardCycle.cycleStart(LocalDate.of(2026, 10, 3), 15) shouldBe LocalDate.of(2026, 9, 16)
    }

    @Test
    fun `statement day 31 clamps in short months`() {
        CreditCardCycle.cycleStart(LocalDate.of(2026, 3, 10), 31) shouldBe LocalDate.of(2026, 3, 1)
        CreditCardCycle.cycleStart(LocalDate.of(2026, 5, 1), 31) shouldBe LocalDate.of(2026, 5, 1)
    }

    @Test
    fun `cycle crosses the new year`() {
        CreditCardCycle.cycleStart(LocalDate.of(2027, 1, 2), 25) shouldBe LocalDate.of(2026, 12, 26)
    }

    @Test
    fun `the next day of the month is today or later`() {
        CreditCardCycle.nextDayOfMonth(LocalDate.of(2026, 10, 6), 25) shouldBe LocalDate.of(2026, 10, 25)
        CreditCardCycle.nextDayOfMonth(LocalDate.of(2026, 10, 25), 25) shouldBe LocalDate.of(2026, 10, 25)
        CreditCardCycle.nextDayOfMonth(LocalDate.of(2026, 10, 26), 25) shouldBe LocalDate.of(2026, 11, 25)
        CreditCardCycle.nextDayOfMonth(LocalDate.of(2026, 12, 28), 5) shouldBe LocalDate.of(2027, 1, 5)
    }

    @Test
    fun `day 31 clamps to short months`() {
        CreditCardCycle.nextDayOfMonth(LocalDate.of(2026, 2, 10), 31) shouldBe LocalDate.of(2026, 2, 28)
        CreditCardCycle.nextDayOfMonth(LocalDate.of(2026, 3, 31), 31) shouldBe LocalDate.of(2026, 3, 31)
        CreditCardCycle.nextDayOfMonth(LocalDate.of(2026, 4, 1), 31) shouldBe LocalDate.of(2026, 4, 30)
    }

    @Test
    fun `the next due date is a month later, on the due day`() {
        CreditCardCycle.nextDueDate(LocalDate.of(2026, 12, 25), 25) shouldBe LocalDate.of(2027, 1, 25)
        CreditCardCycle.nextDueDate(LocalDate.of(2027, 1, 30), 30) shouldBe LocalDate.of(2027, 2, 28)
        CreditCardCycle.nextDueDate(LocalDate.of(2027, 2, 28), 30) shouldBe LocalDate.of(2027, 3, 30)
        // the bank moved it off its usual day
        CreditCardCycle.nextDueDate(LocalDate.of(2026, 12, 23), 25) shouldBe LocalDate.of(2027, 1, 25)
        CreditCardCycle.nextDueDate(LocalDate.of(2026, 12, 30), 1) shouldBe LocalDate.of(2027, 2, 1)
        CreditCardCycle.nextDueDate(LocalDate.of(2027, 1, 2), 31) shouldBe LocalDate.of(2027, 1, 31)
    }
}
