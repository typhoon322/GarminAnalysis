package com.garminanalysis.app.ui.data

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.garminanalysis.app.AppViewModel
import com.garminanalysis.app.analysis.Analysis
import com.garminanalysis.app.ui.components.LineChart
import com.garminanalysis.app.ui.theme.Alert
import com.garminanalysis.app.ui.theme.Forest
import com.garminanalysis.app.ui.theme.Info
import com.garminanalysis.app.ui.theme.Teal
import com.garminanalysis.app.ui.theme.Warning
import org.json.JSONArray
import org.json.JSONObject

@Composable
fun DataScreen(vm: AppViewModel, modifier: Modifier = Modifier) {
    val report = vm.report
    val summary = report.optJSONObject("summary") ?: JSONObject()
    val series = report.optJSONObject("series") ?: JSONObject()
    val flags = report.optJSONArray("flags") ?: JSONArray()
    val suggestions = report.optJSONArray("suggestions") ?: JSONArray()
    val ranges = report.optJSONArray("available_ranges").takeUnless { it == null || it.length() == 0 }
        ?: JSONArray().apply {
            listOf("today" to "今天", "7" to "近 7 天", "30" to "近 30 天", "90" to "近 90 天")
                .forEach { (key, label) -> put(JSONObject().put("key", key).put("label", label)) }
        }
    val sample = report.optBoolean("sample")
    val status = StatusMapper.fromReport(report)
    val metrics = StatusMapper.metrics(report)
    val statusColor = when (status.level) {
        StatusLevel.GREEN -> Forest
        StatusLevel.YELLOW -> Warning
        StatusLevel.RED -> Alert
    }
    val tsbColor = when (metrics.tsbTone) {
        StatusLevel.GREEN -> Forest
        StatusLevel.YELLOW -> Warning
        StatusLevel.RED -> Alert
    }
    var showDetail by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(statusColor.copy(alpha = 0.18f))
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                status.headline,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = statusColor,
                modifier = Modifier.weight(1f),
            )
            Text(
                if (sample) "示例" else "已同步",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            BigMetric("睡眠", metrics.sleep)
            BigMetric("HRV", metrics.hrv)
            BigMetric("近7日负荷", metrics.load)
            BigMetric("TSB", metrics.tsb, tsbColor)
        }

        Button(
            onClick = { vm.sync() },
            enabled = !vm.syncBusy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (vm.syncBusy) "同步中…" else "同步")
        }
        when {
            vm.hardHaltMessage != null -> Text(vm.hardHaltMessage!!, color = Alert)
            vm.syncState.optBoolean("rate_limited") ->
                Text(vm.syncState.optString("message"), color = Warning)
            vm.gateMessage != null -> Text(vm.gateMessage!!, color = Warning)
        }

        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (i in 0 until ranges.length()) {
                val item = ranges.optJSONObject(i) ?: continue
                val key = item.optString("key")
                FilterChip(
                    selected = vm.rangeKey == key,
                    onClick = { vm.setRange(key) },
                    label = { Text(item.optString("label")) },
                )
            }
        }

        TextButton(onClick = { showDetail = !showDetail }) {
            Text(if (showDetail) "收起详情" else "详情")
        }

        if (showDetail) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("负荷摘要", style = MaterialTheme.typography.titleMedium, color = Forest)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    SmallMetric("CTL", summary.opt("ctl"))
                    SmallMetric("ATL", summary.opt("atl"))
                    SmallMetric("ACWR", summary.opt("acwr"))
                    SmallMetric("TSB", summary.opt("tsb"))
                }
                if (flags.length() > 0) {
                    Text("警报", style = MaterialTheme.typography.titleMedium, color = Forest)
                    for (i in 0 until flags.length()) {
                        val f = flags.optJSONObject(i) ?: continue
                        val color = when (f.optString("level")) {
                            "alert" -> Alert
                            "warning" -> Warning
                            else -> Info
                        }
                        Text(f.optString("title"), color = color, style = MaterialTheme.typography.titleSmall)
                    }
                } else {
                    Text(
                        "当前没有触发警报",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (suggestions.length() > 0) {
                    Text("建议", style = MaterialTheme.typography.titleMedium, color = Forest)
                    for (i in 0 until minOf(suggestions.length(), 3)) {
                        val line = suggestions.optString(i)
                        if (line.isNotBlank()) Text("· ${line.take(80)}")
                    }
                }
                if (vm.alerts.isNotEmpty()) {
                    Text("规则警报", style = MaterialTheme.typography.titleMedium, color = Forest)
                    vm.alerts.forEach { Text("· $it", color = Warning) }
                }
                if (vm.briefingText != null) {
                    Text("晨报", style = MaterialTheme.typography.titleMedium, color = Forest)
                    Text(vm.briefingText!!)
                }
                TextButton(onClick = { vm.generateBriefing() }) { Text("生成今日简报") }

                LineChart(
                    title = "负荷 / CTL / ATL / TSB",
                    series = listOf(
                        "load" to jsonArrayOrEmpty(series, "load"),
                        "ctl" to jsonArrayOrEmpty(series, "ctl"),
                        "atl" to jsonArrayOrEmpty(series, "atl"),
                        "tsb" to jsonArrayOrEmpty(series, "tsb"),
                    ),
                    colors = listOf(Color(0xFF607D8B), Forest, Teal, Warning),
                )
                LineChart(
                    title = "静息心率 / HRV / 睡眠",
                    series = listOf(
                        "rhr" to jsonArrayOrEmpty(series, "rhr"),
                        "hrv" to jsonArrayOrEmpty(series, "hrv"),
                        "sleep" to jsonArrayOrEmpty(series, "sleep_hours"),
                    ),
                    colors = listOf(Alert, Teal, Forest),
                )
                DashboardPanels(report)
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

private fun jsonArrayOrEmpty(obj: JSONObject, key: String): JSONArray {
    val raw = obj.opt(key)
    return when (raw) {
        is JSONArray -> raw
        else -> JSONArray()
    }
}

@Composable
private fun BigMetric(label: String, value: String, valueColor: Color = Forest) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = valueColor)
    }
}

@Composable
private fun SmallMetric(label: String, value: Any?) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            when {
                value == null || value == JSONObject.NULL -> "—"
                value is Number -> Analysis.fmtNum(value)
                value is String && value.isNotBlank() -> value
                else -> Analysis.fmtNum(value)
            },
            style = MaterialTheme.typography.titleMedium,
            color = Forest,
        )
    }
}

@Composable
private fun DashboardPanels(report: JSONObject) {
    val series = report.optJSONObject("series") ?: JSONObject()
    Text("仪表盘", style = MaterialTheme.typography.titleLarge, color = Forest)
    LineChart(
        title = "恢复：HRV / 睡眠 / 静息心率",
        series = listOf(
            "hrv" to jsonArrayOrEmpty(series, "hrv"),
            "sleep" to jsonArrayOrEmpty(series, "sleep_hours"),
            "rhr" to jsonArrayOrEmpty(series, "rhr"),
        ),
        colors = listOf(Teal, Forest, Alert),
    )
    LineChart(
        title = "训练负荷与 ACWR",
        series = listOf(
            "load" to jsonArrayOrEmpty(series, "load"),
            "acwr" to jsonArrayOrEmpty(series, "acwr"),
        ),
        colors = listOf(Color(0xFF607D8B), Warning),
    )
}
