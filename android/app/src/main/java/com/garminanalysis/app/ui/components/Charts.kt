package com.garminanalysis.app.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.patrykandpatrick.vico.compose.axis.horizontal.rememberBottomAxis
import com.patrykandpatrick.vico.compose.axis.vertical.rememberStartAxis
import com.patrykandpatrick.vico.compose.chart.Chart
import com.patrykandpatrick.vico.compose.chart.line.lineChart
import com.patrykandpatrick.vico.compose.chart.scroll.rememberChartScrollSpec
import com.patrykandpatrick.vico.core.chart.line.LineChart
import com.patrykandpatrick.vico.core.entry.entryModelOf
import com.patrykandpatrick.vico.core.entry.entryOf
import org.json.JSONArray

/** Multi-series line chart via Vico from JSONArray numeric series. */
@Composable
fun LineChart(
    title: String,
    series: List<Pair<String, JSONArray>>,
    colors: List<Color>,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        if (title.isNotBlank()) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }

        val prepared = remember(series.map { it.first to it.second.toString() }) {
            series.mapIndexedNotNull { index, (_, arr) ->
                val points = ArrayList<com.patrykandpatrick.vico.core.entry.FloatEntry>(arr.length())
                for (i in 0 until arr.length()) {
                    if (!arr.isNull(i)) {
                        val y = arr.optDouble(i, Double.NaN)
                        if (!y.isNaN()) points.add(entryOf(x = i.toFloat(), y = y.toFloat()))
                    }
                }
                if (points.isEmpty()) null
                else points to colors.getOrElse(index) { Color.Gray }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(180.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (prepared.isEmpty()) {
                Text(
                    "暂无曲线数据",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                val model = remember(prepared) {
                    entryModelOf(*prepared.map { it.first }.toTypedArray())
                }
                val lineSpecs = remember(prepared) {
                    prepared.map { (_, color) ->
                        LineChart.LineSpec(lineColor = color.toArgb())
                    }
                }
                Chart(
                    chart = lineChart(lines = lineSpecs),
                    model = model,
                    startAxis = rememberStartAxis(),
                    bottomAxis = rememberBottomAxis(),
                    chartScrollSpec = rememberChartScrollSpec(isScrollEnabled = false),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp),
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
) {
    LineChart(
        title = title,
        series = listOf("" to values),
        colors = listOf(color),
        modifier = modifier,
    )
}
