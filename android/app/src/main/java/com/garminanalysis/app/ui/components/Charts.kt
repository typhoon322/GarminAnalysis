package com.garminanalysis.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/**
 * Multi-series line chart with Y/X axes, non-overlapping tick labels, grid, and legend.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LineChart(
    title: String,
    series: List<Pair<String, JSONArray>>,
    colors: List<Color>,
    modifier: Modifier = Modifier,
    xLabels: List<String> = emptyList(),
) {
    val axisColor = MaterialTheme.colorScheme.onSurfaceVariant
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    Column(modifier = modifier.fillMaxWidth()) {
        if (title.isNotBlank()) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
        val legendItems = series.mapIndexedNotNull { index, (name, arr) ->
            if (name.isBlank()) return@mapIndexedNotNull null
            if ((0 until arr.length()).none { !arr.isNull(it) }) return@mapIndexedNotNull null
            name to colors.getOrElse(index) { Color.Gray }
        }
        if (legendItems.isNotEmpty()) {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                legendItems.forEach { (name, color) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Canvas(Modifier.size(8.dp)) { drawCircle(color) }
                        Text(
                            name,
                            style = MaterialTheme.typography.labelSmall,
                            color = axisColor,
                            modifier = Modifier.padding(start = 4.dp),
                        )
                    }
                }
            }
        }
        val hasPoints = series.any { (_, arr) ->
            (0 until arr.length()).any { !arr.isNull(it) }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(228.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (!hasPoints) {
                Text(
                    "暂无曲线数据",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                val density = LocalDensity.current
                val labelSizePx = with(density) { 9.sp.toPx() }
                LineChartCanvas(
                    series = series,
                    colors = colors,
                    xLabels = xLabels,
                    axisColor = axisColor,
                    gridColor = gridColor,
                    labelSizePx = labelSizePx,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(228.dp),
                )
            }
        }
    }
}

@Composable
fun LineChart(
    values: JSONArray,
    color: Color,
    modifier: Modifier = Modifier,
    title: String = "",
    xLabels: List<String> = emptyList(),
) {
    LineChart(
        title = title,
        series = listOf("" to values),
        colors = listOf(color),
        modifier = modifier,
        xLabels = xLabels,
    )
}

private data class XTick(val index: Int, val label: String, val x: Float, val align: android.graphics.Paint.Align)

@Composable
private fun LineChartCanvas(
    series: List<Pair<String, JSONArray>>,
    colors: List<Color>,
    xLabels: List<String>,
    axisColor: Color,
    gridColor: Color,
    labelSizePx: Float,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        fun valuesOf(arr: JSONArray): List<Float?> =
            (0 until arr.length()).map {
                if (arr.isNull(it)) null else arr.optDouble(it).toFloat()
            }

        val all = series.flatMap { valuesOf(it.second) }.filterNotNull()
        if (all.isEmpty()) return@Canvas

        val rawMin = all.minOrNull()!!
        val rawMax = all.maxOrNull()!!
        val yTickValues = niceTicks(rawMin, rawMax)
        val minV = yTickValues.first()
        val maxV = yTickValues.last()
        val span = (maxV - minV).takeIf { it > 1e-6f } ?: 1f

        val paint = android.graphics.Paint().apply {
            isAntiAlias = true
            textSize = labelSizePx
            color = axisColor.toArgb()
        }

        val yLabels = yTickValues.map { formatTick(it) }
        val maxYLabelW = yLabels.maxOf { paint.measureText(it) }
        val leftPad = (maxYLabelW + 10f).coerceIn(36f, 56f)
        val rightPad = 8f
        val topPad = 10f
        val bottomPad = 26f
        val plotW = size.width - leftPad - rightPad
        val plotH = size.height - topPad - bottomPad
        if (plotW <= 0f || plotH <= 0f) return@Canvas

        val pointCount = series.maxOf { it.second.length() }.coerceAtLeast(1)
        val xDenom = (pointCount - 1).coerceAtLeast(1)

        // Horizontal grid + Y labels (values sit on nice step marks)
        paint.textAlign = android.graphics.Paint.Align.RIGHT
        yTickValues.forEachIndexed { t, value ->
            val y = topPad + plotH * (1f - (value - minV) / span)
            drawLine(
                color = gridColor,
                start = Offset(leftPad, y),
                end = Offset(leftPad + plotW, y),
                strokeWidth = 1f,
            )
            drawContext.canvas.nativeCanvas.drawText(
                yLabels[t],
                leftPad - 6f,
                y + labelSizePx * 0.35f,
                paint,
            )
        }

        val xTicks = pickXTicks(
            pointCount = pointCount,
            xLabels = xLabels,
            leftPad = leftPad,
            plotW = plotW,
            xDenom = xDenom,
            measure = { paint.measureText(it) },
        )

        for (tick in xTicks) {
            drawLine(
                color = gridColor,
                start = Offset(tick.x, topPad),
                end = Offset(tick.x, topPad + plotH),
                strokeWidth = 1f,
            )
            paint.textAlign = tick.align
            drawContext.canvas.nativeCanvas.drawText(
                tick.label,
                tick.x,
                size.height - 5f,
                paint,
            )
        }

        // Axes
        drawLine(
            color = axisColor,
            start = Offset(leftPad, topPad),
            end = Offset(leftPad, topPad + plotH),
            strokeWidth = 1.5f,
        )
        drawLine(
            color = axisColor,
            start = Offset(leftPad, topPad + plotH),
            end = Offset(leftPad + plotW, topPad + plotH),
            strokeWidth = 1.5f,
        )

        series.forEachIndexed seriesLoop@{ idx, (_, arr) ->
            val vals = valuesOf(arr)
            if (vals.isEmpty()) return@seriesLoop
            val color = colors.getOrElse(idx) { Color.Gray }
            val path = Path()
            var started = false
            val n = vals.size.coerceAtLeast(1)
            vals.forEachIndexed pointLoop@{ i, v ->
                if (v == null) {
                    started = false
                    return@pointLoop
                }
                val x = leftPad + plotW * i / (n - 1).coerceAtLeast(1)
                val y = topPad + plotH * (1f - (v - minV) / span)
                if (!started) {
                    path.moveTo(x, y)
                    started = true
                } else {
                    path.lineTo(x, y)
                }
            }
            drawPath(path, color = color, style = Stroke(width = 2.5f, cap = StrokeCap.Round))
        }
    }
}

/**
 * Calendar-step candidates (daily / weekly / …), then drop overlaps.
 * Short ranges get denser ticks so 7d vs 90d read as different time scales.
 */
private fun pickXTicks(
    pointCount: Int,
    xLabels: List<String>,
    leftPad: Float,
    plotW: Float,
    xDenom: Int,
    measure: (String) -> Float,
): List<XTick> {
    val includeYear = ChartXAxis.spanCrossesYear(xLabels) || pointCount > 100
    fun labelAt(i: Int): String = when {
        i < xLabels.size && xLabels[i].isNotBlank() ->
            ChartXAxis.shortDate(xLabels[i], includeYear = includeYear)
        else -> (i + 1).toString()
    }

    fun xAt(i: Int) = leftPad + plotW * i / xDenom

    if (pointCount <= 1) {
        return listOf(
            XTick(0, labelAt(0), xAt(0), android.graphics.Paint.Align.LEFT),
        )
    }

    val candidates = ChartXAxis.tickIndices(pointCount)

    data class Box(val tick: XTick, val left: Float, val right: Float)

    fun makeBox(i: Int, align: android.graphics.Paint.Align): Box {
        val label = labelAt(i)
        val x = xAt(i)
        val w = measure(label)
        val left = when (align) {
            android.graphics.Paint.Align.LEFT -> x
            android.graphics.Paint.Align.RIGHT -> x - w
            else -> x - w / 2f
        }
        return Box(XTick(i, label, x, align), left, left + w)
    }

    val gap = 10f
    val first = makeBox(candidates.first(), android.graphics.Paint.Align.LEFT)
    val last = makeBox(candidates.last(), android.graphics.Paint.Align.RIGHT)

    if (candidates.size == 2 || first.right + gap > last.left) {
        return if (first.right + gap <= last.left) {
            listOf(first.tick, last.tick)
        } else {
            listOf(first.tick, last.tick).let { ends ->
                if (measure(first.tick.label) + measure(last.tick.label) + gap > plotW) {
                    listOf(first.tick)
                } else {
                    ends
                }
            }
        }
    }

    val chosen = mutableListOf(first)
    val middles = candidates.drop(1).dropLast(1)
    for (i in middles) {
        val box = makeBox(i, android.graphics.Paint.Align.CENTER)
        val prev = chosen.last()
        if (box.left >= prev.right + gap && box.right + gap <= last.left) {
            chosen += box
        }
    }
    chosen += last
    return chosen.map { it.tick }
}

private fun formatTick(value: Float): String {
    val nearest = kotlin.math.round(value)
    if (kotlin.math.abs(value - nearest) < 1e-3f) return nearest.toInt().toString()
    val abs = kotlin.math.abs(value)
    return when {
        abs >= 10 -> "%.0f".format(value)
        abs >= 1 -> "%.1f".format(value)
        else -> "%.2f".format(value)
    }
}

/**
 * Build Y ticks on a conventional 1/2/5×10^n ladder (e.g. 0, 20, 40, 60),
 * so labels are regular integers when the scale allows.
 */
private fun niceTicks(rawMin: Float, rawMax: Float, targetCount: Int = 4): List<Float> {
    if (!rawMin.isFinite() || !rawMax.isFinite()) return listOf(0f, 1f)
    var lo = rawMin
    var hi = rawMax
    if (lo == hi) {
        val pad = if (lo == 0f) 1f else kotlin.math.abs(lo) * 0.1f.coerceAtLeast(1f)
        lo -= pad
        hi += pad
    }
    val range = (hi - lo).coerceAtLeast(1e-6f)
    val step = niceStep(range / (targetCount - 1).coerceAtLeast(1).toFloat())
    var start = floor(lo / step) * step
    var end = ceil(hi / step) * step
    // Prefer including 0 when data crosses or sits near zero
    if (lo >= 0f && start < 0f) start = 0f
    if (hi <= 0f && end > 0f) end = 0f

    val ticks = ArrayList<Float>(targetCount + 2)
    var v = start
    var guard = 0
    while (v <= end + step * 0.01f && guard < 12) {
        ticks += snapTick(v, step)
        v += step
        guard++
    }
    if (ticks.size < 2) {
        ticks.clear()
        ticks += snapTick(start, step)
        ticks += snapTick(start + step, step)
    }
    return ticks
}

private fun snapTick(value: Float, step: Float): Float {
    val nearest = kotlin.math.round(value / step) * step
    return if (kotlin.math.abs(nearest) < step * 1e-4f) 0f else nearest
}

/** Classic chart step: 1, 2, 5 × 10^n. */
private fun niceStep(rough: Float): Float {
    val r = if (rough <= 0f || !rough.isFinite()) 1f else rough
    val exp = floor(log10(r.toDouble())).toInt()
    val pow10 = 10f.pow(exp)
    val base = r / pow10
    val niceBase = when {
        base <= 1f -> 1f
        base <= 2f -> 2f
        base <= 5f -> 5f
        else -> 10f
    }
    return niceBase * pow10
}
