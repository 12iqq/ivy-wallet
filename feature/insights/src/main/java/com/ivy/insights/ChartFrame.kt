package com.ivy.insights

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.ivy.design.l0_system.UI
import com.ivy.design.l0_system.style
import kotlinx.collections.immutable.ImmutableList
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

private val ChartHeight = 168.dp
private val AmountGap = 8.dp
private val LabelGap = 8.dp
private val BarGap = 2.dp
private val BarCorner = 4.dp

/** However few bars there are, a bar stays a bar */
private val MaxBarWidth = 24.dp
private const val BarShare = 0.7f
private const val Half = 0.5f

/** What a chart shows at one day, month or bill, in words. */
@Immutable
data class ChartReading(
    val title: String,
    val rows: ImmutableList<ReadingRow>,
)

/** A line of a [ChartReading]: a name and an amount, after a dot in the color they have on the chart. */
@Immutable
data class ReadingRow(
    val label: String,
    val value: String,
    /** Null for what isn't drawn, like a total or a difference. */
    val color: Color?,
)

/**
 * Where the [count] values of a chart go in its [area], what's left beside the amounts and above the
 * labels: each in the middle of its own slot for [bars], otherwise points from one edge to the other.
 */
internal class Plot(
    val area: Rect,
    private val scale: AxisScale,
    private val count: Int,
    private val bars: Boolean,
) {
    /** From one value to the next. */
    val step: Float = if (bars) area.width / count else area.width / (count - 1).coerceAtLeast(1)
    private val first: Float = if (bars) area.left + step * Half else area.left

    fun x(index: Int): Float = first + step * index

    fun y(value: Double): Float = area.bottom - ((value - scale.min) / (scale.max - scale.min)).toFloat() * area.height

    /** The value closest to a finger at [x]. */
    fun indexAt(x: Float): Int = ((x - first) / step).roundToInt().coerceIn(0, count - 1)
}

/**
 * What every chart has: the amounts on the left with a line across each, the days or months below, and
 * above it the [readings] in words of the one picked, [start] at first. Tap the chart or slide a finger
 * along it to pick another; up and down still scrolls the page.
 *
 * @param labels one for each reading, empty for the ones without
 */
@Composable
internal fun ChartFrame(
    scale: AxisScale,
    labels: ImmutableList<String>,
    readings: ImmutableList<ChartReading>,
    bars: Boolean,
    modifier: Modifier = Modifier,
    start: Int = readings.lastIndex,
    draw: DrawScope.(plot: Plot, picked: Int) -> Unit,
) {
    var picked by remember(readings) { mutableIntStateOf(start.coerceIn(0, readings.lastIndex)) }
    val measurer = rememberTextMeasurer()
    val gray = UI.colors.gray
    val amountStyle = UI.typo.nC.style(color = gray, fontWeight = FontWeight.SemiBold)
    val labelStyle = UI.typo.c.style(color = gray, fontWeight = FontWeight.SemiBold)
    val amounts = remember(scale, measurer, amountStyle) {
        Axis.labels(scale, Locale.getDefault()).map { measurer.measure(it, amountStyle) }
    }
    val names = remember(labels, measurer, labelStyle) { labels.map { measurer.measure(it, labelStyle) } }
    val lineColor = UI.colors.medium
    val strong = UI.colors.pureInverse

    fun Density.plot(width: Float, height: Float) = Plot(
        area = Rect(
            left = amounts.maxOf { it.size.width } + AmountGap.toPx(),
            // the top amount is centered on its line
            top = amounts.first().size.height * Half,
            right = width,
            bottom = height - names.maxOf { it.size.height } - LabelGap.toPx(),
        ),
        scale = scale,
        count = readings.size,
        bars = bars,
    )

    Column(modifier = modifier) {
        Reading(readings[picked])
        Spacer(Modifier.height(16.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(ChartHeight)
                .pointerInput(readings, amounts) {
                    detectTapGestures { picked = plot(size.width.toFloat(), size.height.toFloat()).indexAt(it.x) }
                }
                .pointerInput(readings, amounts) {
                    detectHorizontalDragGestures { change, _ ->
                        picked = plot(size.width.toFloat(), size.height.toFloat()).indexAt(change.position.x)
                    }
                }
        ) {
            val plot = plot(size.width, size.height)
            drawAmounts(amounts, Axis.ticks(scale), plot, lineColor)
            if (bars) drawBand(plot, picked, lineColor) else drawPointer(plot, picked, gray)
            draw(plot, picked)
            drawNames(names, plot, picked, strong)
        }
    }
}

@Composable
private fun Reading(reading: ChartReading) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(UI.colors.medium, UI.shapes.r4)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(text = reading.title, style = UI.typo.c.style(fontWeight = FontWeight.ExtraBold))
        reading.rows.forEach { row ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .background(row.color ?: Color.Transparent, UI.shapes.rFull)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    modifier = Modifier.weight(1f),
                    text = row.label,
                    style = UI.typo.c.style(color = UI.colors.gray, fontWeight = FontWeight.Bold)
                )
                Text(text = row.value, style = UI.typo.nC.style(fontWeight = FontWeight.ExtraBold))
            }
        }
    }
}

/** The amounts on the left, each with a thin line across. */
private fun DrawScope.drawAmounts(amounts: List<TextLayoutResult>, ticks: List<Double>, plot: Plot, lineColor: Color) {
    amounts.forEachIndexed { index, text ->
        val y = plot.y(ticks[index])
        drawLine(lineColor, Offset(plot.area.left, y), Offset(plot.area.right, y), strokeWidth = 1.dp.toPx())
        drawText(
            textLayoutResult = text,
            topLeft = Offset(plot.area.left - AmountGap.toPx() - text.size.width, y - text.size.height * Half)
        )
    }
}

/** The days or months below the plot: as many as fit side by side, counted from the last one. */
private fun DrawScope.drawNames(names: List<TextLayoutResult>, plot: Plot, picked: Int, pickedColor: Color) {
    val shown = names.indices.filter { names[it].size.width > 0 }
    if (shown.isEmpty()) return
    val room = if (shown.size > 1) plot.x(shown[1]) - plot.x(shown[0]) else plot.area.width
    val widest = shown.maxOf { names[it].size.width } + LabelGap.toPx()
    val every = ceil(widest / room).toInt().coerceAtLeast(1)
    shown.asReversed().filterIndexed { position, _ -> position % every == 0 }.forEach { index ->
        val name = names[index]
        val x = (plot.x(index) - name.size.width * Half).coerceIn(0f, size.width - name.size.width)
        drawText(
            textLayoutResult = name,
            color = if (index == picked) pickedColor else Color.Unspecified,
            topLeft = Offset(x, size.height - name.size.height)
        )
    }
}

/** Behind the bars picked. */
private fun DrawScope.drawBand(plot: Plot, picked: Int, color: Color) {
    drawRoundRect(
        color = color,
        topLeft = Offset(plot.x(picked) - plot.step * Half, plot.area.top),
        size = Size(plot.step, plot.area.height),
        cornerRadius = CornerRadius(BarCorner.toPx())
    )
}

/** Down through the points picked. */
private fun DrawScope.drawPointer(plot: Plot, picked: Int, color: Color) {
    val x = plot.x(picked)
    drawLine(color, Offset(x, plot.area.top), Offset(x, plot.area.bottom), strokeWidth = 1.dp.toPx())
}

/** The bars of one slot side by side, or the parts of one bar on top of each other when [stacked]. */
internal fun DrawScope.drawBars(
    plot: Plot,
    index: Int,
    values: List<Double>,
    colors: List<Color>,
    stacked: Boolean = false,
) {
    val sideBySide = if (stacked) 1 else values.size
    val gap = BarGap.toPx()
    val width = ((plot.step * BarShare - gap * (sideBySide - 1)) / sideBySide).coerceAtMost(MaxBarWidth.toPx())
    val left = plot.x(index) - (width * sideBySide + gap * (sideBySide - 1)) * Half
    var below = 0.0
    values.forEachIndexed { position, value ->
        val x = if (stacked) left else left + (width + gap) * position
        val bottom = plot.y(below) - if (below > 0) gap else 0f
        val top = plot.y(below + value)
        // only the end of a bar is round, not where the next part goes on
        val round = !stacked || values.drop(position + 1).all { it <= 0 }
        if (top < bottom) drawBar(colors[position % colors.size], Rect(x, top, x + width, bottom), round)
        if (stacked) below += value
    }
}

private fun DrawScope.drawBar(color: Color, rect: Rect, roundTop: Boolean) {
    val corner = if (roundTop) CornerRadius(minOf(BarCorner.toPx(), rect.height)) else CornerRadius.Zero
    drawPath(Path().apply { addRoundRect(RoundRect(rect, topLeft = corner, topRight = corner)) }, color)
}

/** [values] from the left edge on, joined up, with a dot on the one [picked]. */
internal fun DrawScope.drawValues(
    plot: Plot,
    values: List<Double>,
    color: Color,
    picked: Int,
    dotRing: Color,
    dashed: Boolean = false,
) {
    val path = Path()
    values.forEachIndexed { index, value ->
        if (index == 0) path.moveTo(plot.x(index), plot.y(value)) else path.lineTo(plot.x(index), plot.y(value))
    }
    drawPath(
        path = path,
        color = color,
        style = Stroke(
            width = 2.dp.toPx(),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
            pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())) else null
        )
    )
    values.getOrNull(picked)?.let { value ->
        val center = Offset(plot.x(picked), plot.y(value))
        drawCircle(dotRing, radius = 6.dp.toPx(), center = center)
        drawCircle(color, radius = 4.dp.toPx(), center = center)
    }
}
