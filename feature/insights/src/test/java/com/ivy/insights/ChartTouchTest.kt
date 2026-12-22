package com.ivy.insights

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.kotest.matchers.shouldBe
import org.junit.Test

class ChartTouchTest {

    private val area = Rect(left = 40f, top = 10f, right = 340f, bottom = 110f)
    private val scale = AxisScale(min = -50.0, max = 150.0, step = 50.0)

    @Test
    fun `points go from edge to edge, and a finger picks the closest`() {
        val plot = Plot(area, scale, count = 31, bars = false)

        plot.x(0) shouldBe 40f
        plot.x(30) shouldBe 340f
        plot.indexAt(40f) shouldBe 0
        plot.indexAt(44f) shouldBe 0
        plot.indexAt(46f) shouldBe 1
        plot.indexAt(192f) shouldBe 15
        // over the amounts on the left, and past the right edge
        plot.indexAt(3f) shouldBe 0
        plot.indexAt(900f) shouldBe 30
    }

    @Test
    fun `each bar has its own slot, and a finger anywhere in it picks it`() {
        val plot = Plot(area, scale, count = 12, bars = true)

        plot.step shouldBe 25f
        plot.x(0) shouldBe 52.5f
        plot.indexAt(41f) shouldBe 0
        plot.indexAt(64f) shouldBe 0
        plot.indexAt(66f) shouldBe 1
        plot.indexAt(339f) shouldBe 11
        plot.indexAt(-20f) shouldBe 0
    }

    @Test
    fun `amounts go up from the bottom, below zero too`() {
        val plot = Plot(area, scale, count = 12, bars = false)

        plot.y(-50.0) shouldBe 110f
        plot.y(0.0) shouldBe 85f
        plot.y(150.0) shouldBe 10f
    }

    @Test
    fun `a single value`() {
        val point = Plot(area, scale, count = 1, bars = false)
        point.x(0) shouldBe 40f
        point.indexAt(200f) shouldBe 0

        val bar = Plot(area, scale, count = 1, bars = true)
        bar.x(0) shouldBe 190f
        bar.indexAt(330f) shouldBe 0
    }

    @Test
    fun `tapping the donut picks the slice under the finger, from the top clockwise`() {
        val shares = listOf(0.5, 0.25, 0.25)
        fun tap(x: Float, y: Float): Int? = sliceAt(Offset(x, y), size = 200f, shares = shares)

        // just right of the top, the right, just right of the bottom
        tap(105f, 10f) shouldBe 0
        tap(190f, 100f) shouldBe 0
        tap(105f, 190f) shouldBe 0
        // just left of the bottom, the left, just left of the top
        tap(95f, 190f) shouldBe 1
        tap(10f, 105f) shouldBe 1
        tap(10f, 95f) shouldBe 2
        tap(95f, 10f) shouldBe 2
    }

    @Test
    fun `tapping the middle of the donut or beside it picks no slice`() {
        val shares = listOf(0.5, 0.25, 0.25)

        sliceAt(Offset(100f, 100f), size = 200f, shares = shares) shouldBe null
        sliceAt(Offset(130f, 100f), size = 200f, shares = shares) shouldBe null
        sliceAt(Offset(2f, 2f), size = 200f, shares = shares) shouldBe null
        sliceAt(Offset(190f, 100f), size = 200f, shares = emptyList()) shouldBe null
    }
}
