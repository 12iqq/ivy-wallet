package com.ivy.insights

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ivy.design.l0_system.UI
import com.ivy.design.l0_system.style
import com.ivy.legacy.utils.format
import com.ivy.ui.R
import com.ivy.wallet.ui.theme.Green
import com.ivy.wallet.ui.theme.Ivy
import com.ivy.wallet.ui.theme.Red
import com.ivy.wallet.ui.theme.toComposeColor
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.atan2

/**
 * Category donut. Tap a slice to select its category, or the middle to select none. When one is
 * selected the other slices fade.
 */
@Composable
fun CategoryDonut(
    slices: ImmutableList<CategorySlice>,
    selectedKey: String?,
    centerLabel: String,
    centerValue: String,
    onSelect: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val gray = UI.colors.gray
    val track = UI.colors.medium
    Box(modifier = modifier.size(DonutSize.dp), contentAlignment = Alignment.Center) {
        Canvas(
            modifier = Modifier
                .size(DonutSize.dp)
                .pointerInput(slices) {
                    detectTapGestures { tap ->
                        onSelect(sliceAt(tap, size.width.toFloat(), slices.map { it.share })?.let { slices[it].key })
                    }
                }
        ) {
            val stroke = size.minDimension * DonutStrokeFraction
            val inset = stroke / 2
            val arcSize = Size(size.width - stroke, size.height - stroke)
            if (slices.isEmpty()) {
                drawArc(track, 0f, FullCircle, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
            }
            var start = StartAngle
            slices.forEach { slice ->
                val sweep = (slice.share * FullCircle).toFloat()
                val base = slice.color?.toComposeColor() ?: gray
                val faded = selectedKey != null && selectedKey != slice.key
                drawArc(
                    color = if (faded) base.copy(alpha = FadedAlpha) else base,
                    startAngle = start + SliceGap / 2,
                    sweepAngle = (sweep - SliceGap).coerceAtLeast(MinSweep),
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke),
                )
                start += sweep
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = centerLabel,
                maxLines = 1,
                style = UI.typo.c.style(color = UI.colors.gray, fontWeight = FontWeight.Bold)
            )
            Text(
                text = centerValue,
                style = UI.typo.nB1.style(fontWeight = FontWeight.ExtraBold)
            )
        }
    }
}

/** The slice of a donut [size] wide under a finger, from the [shares] around it. Null in the middle and beside it. */
internal fun sliceAt(tap: Offset, size: Float, shares: List<Double>): Int? {
    val fromCenter = tap - Offset(size / 2, size / 2)
    val distance = fromCenter.getDistance() / size
    // a finger is wider than the ring, so it counts a little inside it too
    if (distance > RingOutside || distance < RingInside) return null
    val angle = Math.toDegrees(atan2(fromCenter.y, fromCenter.x).toDouble())
    var left = (angle - StartAngle + FullCircle) % FullCircle / FullCircle
    return shares.indexOfFirst { share ->
        left -= share
        left < 0
    }.takeIf { it >= 0 }
}

/**
 * Spending (or income) adding up through [month], with the month before as a dashed line: whether
 * it's running ahead or behind.
 */
@Composable
fun PaceChart(
    month: YearMonth,
    current: ImmutableList<Double>,
    previous: ImmutableList<Double>,
    color: Color,
    currency: String,
    modifier: Modifier = Modifier,
) {
    val previousColor = UI.colors.gray
    val surface = UI.colors.pure
    val name = month.name()
    val nameBefore = month.minusMonths(1).name()
    val readings = List(month.lengthOfMonth()) { day ->
        val now = current.getOrNull(day)
        // a shorter month is over by then
        val before = previous.getOrNull(day) ?: previous.lastOrNull()
        val more = if (now != null && before != null) now - before else null
        ChartReading(
            title = stringResource(R.string.up_to_day, day + 1),
            rows = persistentListOf(
                ReadingRow(name, now?.money(currency) ?: NoValue, color),
                ReadingRow(nameBefore, before?.money(currency) ?: NoValue, previousColor),
                ReadingRow(
                    label = when {
                        more == null || more == 0.0 -> stringResource(R.string.difference)
                        more < 0 -> stringResource(R.string.less_than, nameBefore)
                        else -> stringResource(R.string.more_than, nameBefore)
                    },
                    value = more?.let { abs(it).money(currency) } ?: NoValue,
                    color = null
                ),
            )
        )
    }.toImmutableList()
    ChartFrame(
        scale = remember(current, previous) { Axis.scale(0.0, (current + previous).maxOrNull() ?: 0.0) },
        labels = readings.indices.map { day ->
            (day + 1).takeIf { it == 1 || it % LabeledDays == 0 }?.toString().orEmpty()
        }.toImmutableList(),
        readings = readings,
        bars = false,
        start = current.lastIndex,
        modifier = modifier,
    ) { plot, picked ->
        drawValues(plot, previous, previousColor, picked, dotRing = surface, dashed = true)
        drawValues(plot, current, color, picked, dotRing = surface)
    }
}

/** What was spent (or received, as [label] says) in each month of [year]. */
@Composable
fun YearBars(
    year: Int,
    values: ImmutableList<Double>,
    label: String,
    color: Color,
    currency: String,
    modifier: Modifier = Modifier,
) {
    if (values.isEmpty()) return
    val months = values.indices.map { YearMonth.of(year, it + 1) }
    ChartFrame(
        scale = remember(values) { Axis.scale(0.0, values.max()) },
        labels = shortNames(months),
        readings = months.mapIndexed { index, month ->
            ChartReading(
                title = month.fullName(),
                rows = persistentListOf(ReadingRow(label, values[index].money(currency), color))
            )
        }.toImmutableList(),
        bars = true,
        // the months to come are still empty
        start = values.indexOfLast { it > 0 },
        modifier = modifier,
    ) { plot, _ ->
        values.forEachIndexed { index, value -> drawBars(plot, index, listOf(value), listOf(color)) }
    }
}

/** What came in (green) next to what went out (red) in each month. */
@Composable
fun IncomeSpendingBars(months: ImmutableList<MonthTotals>, currency: String, modifier: Modifier = Modifier) {
    if (months.isEmpty()) return
    ChartFrame(
        scale = remember(months) { Axis.scale(0.0, months.maxOf { maxOf(it.income, it.expense) }) },
        labels = shortNames(months.map { it.month }),
        readings = months.map {
            ChartReading(
                title = it.month.fullName(),
                rows = persistentListOf(
                    ReadingRow(stringResource(R.string.income), it.income.money(currency), Green),
                    ReadingRow(stringResource(R.string.expenses), it.expense.money(currency), Red),
                    ReadingRow(stringResource(R.string.left_over), (it.income - it.expense).money(currency), null),
                )
            )
        }.toImmutableList(),
        bars = true,
        modifier = modifier,
    ) { plot, _ ->
        months.forEachIndexed { index, month ->
            drawBars(plot, index, listOf(month.income, month.expense), listOf(Green, Red))
        }
    }
}

/** A bar split into parts drawn bottom-up, e.g. a utility bill: electricity, water, gas, the rest. */
@Immutable
data class StackedBar(val month: YearMonth, val parts: ImmutableList<Double>)

/** Stacked bars, oldest left; [colors] and [names] follow the order of the parts. */
@Composable
fun StackedBars(
    bars: ImmutableList<StackedBar>,
    colors: ImmutableList<Color>,
    names: ImmutableList<String>,
    currency: String,
    modifier: Modifier = Modifier,
) {
    if (bars.isEmpty()) return
    val total = stringResource(R.string.report_total)
    ChartFrame(
        scale = remember(bars) { Axis.scale(0.0, bars.maxOf { it.parts.sum() }) },
        labels = shortNames(bars.map { it.month }),
        readings = bars.map { bar ->
            val parts = bar.parts.mapIndexed { index, part ->
                ReadingRow(names[index], part.money(currency), colors[index])
            }
            ChartReading(
                title = bar.month.fullName(),
                rows = (parts + ReadingRow(total, bar.parts.sum().money(currency), null)).toImmutableList()
            )
        }.toImmutableList(),
        bars = true,
        modifier = modifier,
    ) { plot, _ ->
        bars.forEachIndexed { index, bar -> drawBars(plot, index, bar.parts, colors, stacked = true) }
    }
}

/** Total balance at the end of each month, up to today. */
@Composable
fun NetWorthLine(points: ImmutableList<NetWorthPoint>, currency: String, modifier: Modifier = Modifier) {
    if (points.isEmpty()) return
    val surface = UI.colors.pure
    val values = points.map { it.value }
    ChartFrame(
        scale = remember(points) { Axis.scale(values.min(), values.max()) },
        labels = shortNames(points.map { it.month }),
        readings = points.mapIndexed { index, point ->
            val before = points.getOrNull(index - 1)
            ChartReading(
                title = if (index == points.lastIndex) {
                    stringResource(R.string.today)
                } else {
                    stringResource(R.string.end_of, point.month.fullName())
                },
                rows = persistentListOf(
                    ReadingRow(stringResource(R.string.total_balance), point.value.money(currency), Ivy),
                    ReadingRow(
                        label = stringResource(R.string.change_in_month),
                        value = before?.let { point.value - it.value }
                            ?.let { change -> (if (change > 0) "+" else "") + change.money(currency) }
                            ?: NoValue,
                        color = null
                    ),
                )
            )
        }.toImmutableList(),
        bars = false,
        modifier = modifier,
    ) { plot, picked ->
        drawValues(plot, values, Ivy, picked, dotRing = surface)
    }
}

@Composable
fun ShareBar(fraction: Float, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(6.dp)
            .background(UI.colors.medium, UI.shapes.rFull)
    ) {
        if (fraction > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction.coerceIn(0f, 1f))
                    .fillMaxHeight()
                    .background(color, UI.shapes.rFull)
            )
        }
    }
}

/** Jan, Feb, Mar */
private fun shortNames(months: List<YearMonth>): ImmutableList<String> =
    months.map { it.format(DateTimeFormatter.ofPattern("LLL")) }.toImmutableList()

/** January */
private fun YearMonth.name(): String = format(DateTimeFormatter.ofPattern("LLLL"))

/** January 2027 */
private fun YearMonth.fullName(): String = "${name()} $year"

private fun Double.money(currency: String): String = "${format(currency)} $currency"

private const val NoValue = "–"

/** Every fifth day has its number below the chart */
private const val LabeledDays = 5
private const val DonutSize = 180
private const val DonutStrokeFraction = 0.16f

/** How far from the middle a tap counts as on the ring, in shares of the donut's width */
private const val RingInside = 0.26f
private const val RingOutside = 0.5f
private const val FullCircle = 360f
private const val StartAngle = -90f
private const val SliceGap = 2f
private const val MinSweep = 0.5f
private const val FadedAlpha = 0.25f
