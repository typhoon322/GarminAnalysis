package com.garminanalysis.app.ui.data

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import com.garminanalysis.app.archive.ArchiveCoverage
import com.garminanalysis.app.ui.components.LineChart
import com.garminanalysis.app.ui.components.SectionPanel
import com.garminanalysis.app.ui.theme.Alert
import com.garminanalysis.app.ui.theme.Forest
import com.garminanalysis.app.ui.theme.Info
import com.garminanalysis.app.ui.theme.MistAlt
import com.garminanalysis.app.ui.theme.Teal
import com.garminanalysis.app.ui.theme.Warning
import org.json.JSONArray
import org.json.JSONObject

/**
 * Full technical detail: every archived dimension, charts, activities, glossary.
 */
@Composable
fun DetailScreen(
    vm: AppViewModel,
    modifier: Modifier = Modifier,
    onOpenActivities: () -> Unit = {},
) {
    val report = vm.report
    val summary = report.optJSONObject("summary") ?: JSONObject()
    val series = report.optJSONObject("series") ?: JSONObject()
    val flags = report.optJSONArray("flags") ?: JSONArray()
    val suggestions = report.optJSONArray("suggestions") ?: JSONArray()
    val notes = report.optJSONArray("notes") ?: JSONArray()
    val ranges = report.optJSONArray("available_ranges").takeUnless { it == null || it.length() == 0 }
        ?: JSONArray().apply {
            listOf("today" to "今天", "7" to "近 7 天", "30" to "近 30 天", "90" to "近 90 天", "all" to "全部")
                .forEach { (key, label) -> put(JSONObject().put("key", key).put("label", label)) }
        }
    val coverage = vm.archiveCoverage
    val dateLabels = jsonStringList(series, "dates")
    val window = report.optJSONObject("window")
    val metrics = StatusMapper.metrics(report)

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("详情", style = MaterialTheme.typography.headlineMedium, color = Forest)
        Text(
            "这里展示本地归档里能算出来的全部维度。缩写含义见各卡片说明。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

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
        if (window != null) {
            val start = window.optString("start")
            val end = window.optString("end")
            val days = window.optInt("days")
            Text(
                if (start.isNotBlank() && end.isNotBlank()) {
                    "横轴窗口：$start ～ $end（$days 天，共 ${dateLabels.size} 个点）"
                } else {
                    "横轴窗口：${dateLabels.size} 个点"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        SectionPanel(title = "归档覆盖", accent = Forest) {
            if (coverage.isEmpty) {
                Text("本地暂无归档数据", style = MaterialTheme.typography.bodyMedium)
            } else {
                LabeledValue("最早日期", coverage.earliest ?: "—")
                LabeledValue("最新日期", coverage.latest ?: "—")
                LabeledValue("跨度", coverage.spanDays?.let { "$it 天" } ?: "—")
                LabeledValue("日常天数", coverage.dailyCount.toString())
                LabeledValue("睡眠天数", coverage.sleepCount.toString())
                LabeledValue("HRV 天数", coverage.hrvCount.toString())
                LabeledValue("活动条数", coverage.activityCount.toString())
                LabeledValue("本地写入", coverage.lastUpdatedDisplay)
                LabeledValue("最近事件", coverage.lastEvent ?: "—")
                LabeledValue(
                    "近 90 天",
                    if (coverage.coversLookbackDays(90)) "已覆盖" else "未满",
                )
                val sync = ArchiveCoverage.formatStamp(
                    vm.syncState.optString("last_sync_at").ifBlank { null },
                )
                LabeledValue("上次同步", sync ?: "—")
                if (window != null) {
                    LabeledValue(
                        "当前视图",
                        "${window.optString("start")} → ${window.optString("end")} · ${window.optInt("days")} 天",
                    )
                    LabeledValue("全库历史天数", window.optInt("history_days").toString())
                }
            }
        }

        SectionPanel(title = "恢复与睡眠", accent = Teal) {
            Glossary("身体电量", "当天剩余体力估计，越高越有余力。")
            Glossary("压力", "佳明全日压力均值，大致 0–25 休息、26–50 低、51+ 中高。")
            Glossary("HRV", "心率变异性（毫秒）。相对个人基线更重要，低于基线带常表示恢复不足。")
            Glossary("睡眠分数", "佳明综合睡眠评分 0–100。")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Dim("身体电量", summary.opt("body_battery"))
                Dim("压力(近7日)", summary.opt("stress_7d"))
                Dim("睡眠分数", summary.opt("sleep_score"))
                Dim("HRV 昨夜", summary.opt("hrv_last"))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Dim("HRV 基线下限", summary.opt("hrv_band_low"))
                Dim("HRV 基线上限", summary.opt("hrv_band_high"))
                Dim("HRV 近3次", summary.opt("hrv_3d"))
                Dim("HRV 个人中位", summary.opt("hrv_baseline"))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Dim("昨夜睡眠(h)", summary.opt("sleep_last_hours"))
                Dim("近7日睡眠(h)", summary.opt("sleep_7d_hours"))
                Dim("静息心率7日", summary.opt("rhr_7d"))
                Dim("静息基线", summary.opt("rhr_baseline"))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Dim("深睡(h)", summary.opt("deep_last_h"))
                Dim("浅睡(h)", summary.opt("light_last_h"))
                Dim("REM(h)", summary.opt("rem_last_h"))
                Dim("清醒(h)", summary.opt("awake_last_h"))
            }
            if (metrics.hrvBand != "—") {
                Text("HRV 基线带 ${metrics.hrvBand}", style = MaterialTheme.typography.bodySmall)
            }
            LineChart(
                title = "身体电量 / 压力",
                series = listOf(
                    "身体电量" to jsonArrayOrEmpty(series, "body_battery"),
                    "压力" to jsonArrayOrEmpty(series, "stress"),
                ),
                colors = listOf(Teal, Warning),
                xLabels = dateLabels,
            )
            LineChart(
                title = "睡眠分数",
                series = listOf("睡眠分数" to jsonArrayOrEmpty(series, "sleep_score")),
                colors = listOf(Forest),
                xLabels = dateLabels,
            )
            LineChart(
                title = "HRV 与基线带",
                series = listOf(
                    "HRV" to jsonArrayOrEmpty(series, "hrv"),
                    "基线下限" to jsonArrayOrEmpty(series, "hrv_low"),
                    "基线上限" to jsonArrayOrEmpty(series, "hrv_high"),
                ),
                colors = listOf(Teal, Color(0xFF90A4AE), Color(0xFF90A4AE)),
                xLabels = dateLabels,
            )
            LineChart(
                title = "睡眠阶段（小时）",
                series = listOf(
                    "深睡" to jsonArrayOrEmpty(series, "deep_h"),
                    "浅睡" to jsonArrayOrEmpty(series, "light_h"),
                    "REM" to jsonArrayOrEmpty(series, "rem_h"),
                    "清醒" to jsonArrayOrEmpty(series, "awake_h"),
                ),
                colors = listOf(Forest, Teal, Info, Warning),
                xLabels = dateLabels,
            )
            LineChart(
                title = "静息心率 / HRV / 睡眠时长",
                series = listOf(
                    "静息心率" to jsonArrayOrEmpty(series, "rhr"),
                    "HRV" to jsonArrayOrEmpty(series, "hrv"),
                    "睡眠时长" to jsonArrayOrEmpty(series, "sleep_hours"),
                ),
                colors = listOf(Alert, Teal, Forest),
                xLabels = dateLabels,
            )
        }

        SectionPanel(title = "训练负荷", accent = Forest) {
            Glossary("日负荷", "当天训练刺激；优先用佳明活动训练负荷，否则用心率/时长估算。")
            Glossary("CTL", "慢性负荷（长期体能），约 42 天衰减。")
            Glossary("ATL", "急性负荷（短期疲劳），约 7 天衰减。")
            Glossary("TSB", "余量 ≈ 前一天 CTL − 前一天 ATL；越高越新鲜，越低越累。")
            Glossary("ACWR", "急慢性负荷比（近7日均值 / 近28日均值）；约 0.8–1.3 较稳。")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Dim("CTL", summary.opt("ctl"))
                Dim("ATL", summary.opt("atl"))
                Dim("TSB", summary.opt("tsb"))
                Dim("ACWR", summary.opt("acwr"))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Dim("近7日负荷", summary.opt("acute_load"))
                Dim("近28日负荷", summary.opt("chronic_load"))
                Dim("本周负荷合计", summary.opt("weekly_load"))
                Dim("视图内负荷", summary.opt("range_load"))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Dim("本周时长(h)", summary.opt("weekly_hours"))
                Dim("上周时长(h)", summary.opt("previous_weekly_hours"))
                Dim("本周距离(km)", summary.opt("weekly_km"))
                Dim("视图时长(h)", summary.opt("range_hours"))
            }
            LabeledValue("负荷口径", summary.optString("load_method_label").ifBlank { "—" })
            LineChart(
                title = "日负荷 / CTL / ATL / TSB",
                series = listOf(
                    "日负荷" to jsonArrayOrEmpty(series, "load"),
                    "CTL" to jsonArrayOrEmpty(series, "ctl"),
                    "ATL" to jsonArrayOrEmpty(series, "atl"),
                    "TSB" to jsonArrayOrEmpty(series, "tsb"),
                ),
                colors = listOf(Color(0xFF607D8B), Forest, Teal, Warning),
                xLabels = dateLabels,
            )
            LineChart(
                title = "急慢性负荷比 (ACWR)",
                series = listOf("ACWR" to jsonArrayOrEmpty(series, "acwr")),
                colors = listOf(Warning),
                xLabels = dateLabels,
            )
        }

        SectionPanel(title = "活动记录", accent = Info) {
            Text(
                "同步与 ZIP 导入已统一为同一格式：时长（时分）、距离（公里）。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val count = vm.archiveCoverage.activityCount
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(MistAlt.copy(alpha = 0.75f))
                    .clickable(onClick = onOpenActivities)
                    .padding(horizontal = 12.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (count > 0) "活动记录 · $count 次" else "活动记录",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Forest,
                )
                Text("›", style = MaterialTheme.typography.titleLarge, color = Teal)
            }
            if (count == 0) {
                Text(
                    "本地还没有活动。请到设置导入历史 ZIP，或点「更新数据」同步。",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }

        SectionPanel(title = "警报与建议", accent = Warning) {
            if (flags.length() == 0 && suggestions.length() == 0 && vm.alerts.isEmpty()) {
                Text("当前没有警报", style = MaterialTheme.typography.bodyMedium)
            }
            for (i in 0 until flags.length()) {
                val f = flags.optJSONObject(i) ?: continue
                val color = when (f.optString("level")) {
                    "alert" -> Alert
                    "warning" -> Warning
                    else -> Info
                }
                Text(f.optString("title"), color = color, style = MaterialTheme.typography.titleSmall)
                val detail = f.optString("detail").ifBlank { f.optString("body") }
                if (detail.isNotBlank()) {
                    Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            for (i in 0 until suggestions.length()) {
                val line = suggestions.optString(i)
                if (line.isNotBlank()) Text("· $line", style = MaterialTheme.typography.bodyMedium)
            }
            vm.alerts.forEach { Text("· $it", color = Warning, style = MaterialTheme.typography.bodyMedium) }
        }

        SectionPanel(title = "今日简报", accent = Teal) {
            TextButton(onClick = { vm.generateBriefing() }) {
                Text(if (vm.briefingText == null) "生成今日简报" else "重新生成简报")
            }
            if (vm.briefingText != null) {
                Text(vm.briefingText!!, style = MaterialTheme.typography.bodyMedium)
            } else {
                Text("生成后显示晨报摘要。", style = MaterialTheme.typography.bodySmall)
            }
        }

        if (notes.length() > 0) {
            SectionPanel(title = "计算说明", accent = Color(0xFF607D8B)) {
                for (i in 0 until notes.length()) {
                    val line = notes.optString(i)
                    if (line.isNotBlank()) {
                        Text("· $line", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        Spacer(Modifier.height(48.dp))
    }
}

@Composable
private fun Glossary(term: String, meaning: String) {
    Text(
        "$term：$meaning",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 2.dp),
    )
}

@Composable
private fun LabeledValue(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun Dim(label: String, value: Any?) {
    Column(Modifier.padding(end = 4.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            when {
                value == null || value == JSONObject.NULL -> "—"
                value is Number -> Analysis.fmtNum(value)
                value is String && value.isNotBlank() -> value
                else -> Analysis.fmtNum(value)
            },
            style = MaterialTheme.typography.titleSmall,
            color = Forest,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

private fun jsonArrayOrEmpty(obj: JSONObject, key: String): JSONArray {
    val raw = obj.opt(key)
    return when (raw) {
        is JSONArray -> raw
        else -> JSONArray()
    }
}

private fun jsonStringList(obj: JSONObject, key: String): List<String> {
    val arr = jsonArrayOrEmpty(obj, key)
    return (0 until arr.length()).map { arr.optString(it) }
}
