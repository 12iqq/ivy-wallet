package com.ivy.insights

import io.kotest.matchers.shouldBe
import org.junit.Test
import java.util.Locale

class AxisTest {

    private fun labels(low: Double, high: Double): List<String> = Axis.labels(Axis.scale(low, high), Locale.ENGLISH)

    @Test
    fun `round steps that cover the biggest month`() {
        Axis.scale(0.0, 26_500.0) shouldBe AxisScale(min = 0.0, max = 30_000.0, step = 10_000.0)
        Axis.scale(0.0, 11_000.0) shouldBe AxisScale(min = 0.0, max = 15_000.0, step = 5_000.0)
        Axis.scale(0.0, 990.0) shouldBe AxisScale(min = 0.0, max = 1_000.0, step = 250.0)
        // no steps smaller than 1
        Axis.scale(0.0, 1.5) shouldBe AxisScale(min = 0.0, max = 2.0, step = 1.0)
    }

    @Test
    fun `a balance that went below zero`() {
        val scale = Axis.scale(-2_000.0, 127_000.0)

        scale shouldBe AxisScale(min = -50_000.0, max = 150_000.0, step = 50_000.0)
        Axis.ticks(scale) shouldBe listOf(-50_000.0, 0.0, 50_000.0, 100_000.0, 150_000.0)
        Axis.labels(scale, Locale.ENGLISH) shouldBe listOf("-50K", "0", "50K", "100K", "150K")
    }

    @Test
    fun `nothing to show still gets an axis`() {
        val scale = Axis.scale(0.0, 0.0)

        scale shouldBe AxisScale(min = 0.0, max = 1.0, step = 1.0)
        Axis.ticks(scale) shouldBe listOf(0.0, 1.0)
        Axis.labels(scale, Locale.ENGLISH) shouldBe listOf("0", "1")
    }

    @Test
    fun `amounts in full, until they get long`() {
        labels(0.0, 990.0) shouldBe listOf("0", "250", "500", "750", "1,000")
        labels(0.0, 9_800.0) shouldBe listOf("0", "2,500", "5,000", "7,500", "10,000")
        labels(0.0, 11_000.0) shouldBe listOf("0", "5K", "10K", "15K")
        labels(0.0, 45_000.0) shouldBe listOf("0", "20K", "40K", "60K")
        labels(-900.0, 48_000.0) shouldBe listOf("-20K", "0", "20K", "40K", "60K")
        labels(0.0, 1_100_000.0) shouldBe listOf("0", "500K", "1M", "1.5M")
        labels(0.0, 4_900_000.0) shouldBe listOf("0", "2M", "4M", "6M")
        // owing more than there is
        labels(-48_000.0, 0.0) shouldBe listOf("-60K", "-40K", "-20K", "0")
        labels(-1_900_000.0, 0.0) shouldBe listOf("-2M", "-1.5M", "-1M", "-500K", "0")
    }
}
