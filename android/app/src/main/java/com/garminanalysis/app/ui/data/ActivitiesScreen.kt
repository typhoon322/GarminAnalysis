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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.garminanalysis.app.AppViewModel
import com.garminanalysis.app.analysis.Analysis
import com.garminanalysis.app.archive.ActivityCategories
import com.garminanalysis.app.archive.ActivityNormalizer
import com.garminanalysis.app.archive.ActivityUnits
import com.garminanalysis.app.ui.theme.Forest
import com.garminanalysis.app.ui.theme.MistAlt
import com.garminanalysis.app.ui.theme.Teal

private const val MAX_DISPLAY = 300

@Composable
fun ActivitiesScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scroll = rememberScrollState()
    val allActs = remember(vm.recentActivities) {
        vm.recentActivities.mapNotNull { ActivityNormalizer.fromAnyJson(it) }
    }
    val years = remember(allActs) {
        allActs.mapNotNull { it.date?.take(4)?.takeIf { y -> y.length == 4 } }
            .distinct()
            .sortedDescending()
    }
    var yearFilter by rememberSaveable(years) { mutableStateOf("全部") }

    val yearFiltered = remember(allActs, yearFilter) {
        if (yearFilter == "全部") allActs
        else allActs.filter { it.date?.startsWith(yearFilter) == true }
    }

    val presentCategories = remember(yearFiltered) {
        ActivityCategories.ORDER.filter { id ->
            yearFiltered.any { ActivityCategories.bucketOf(it) == id }
        }
    }

    var categoryFilter by remember { mutableStateOf<ActivityCategories.Id?>(null) }

    val filtered = remember(yearFiltered, categoryFilter) {
        if (categoryFilter == null) yearFiltered
        else yearFiltered.filter { ActivityCategories.bucketOf(it) == categoryFilter }
    }

    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
            Text(
                "活动",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = Forest,
            )
        }

        Text(
            "同步与 ZIP 导入已统一为同一格式：时长（时分）、距离（公里）。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (years.isNotEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = yearFilter == "全部",
                    onClick = { yearFilter = "全部" },
                    label = { Text("全部 (${allActs.size})") },
                )
                years.forEach { y ->
                    val count = allActs.count { it.date?.startsWith(y) == true }
                    FilterChip(
                        selected = yearFilter == y,
                        onClick = { yearFilter = y },
                        label = { Text("$y ($count)") },
                    )
                }
            }
        }

        if (presentCategories.isNotEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = categoryFilter == null,
                    onClick = { categoryFilter = null },
                    label = { Text("全部 (${yearFiltered.size})") },
                )
                presentCategories.forEach { id ->
                    val count = yearFiltered.count { ActivityCategories.bucketOf(it) == id }
                    FilterChip(
                        selected = categoryFilter == id,
                        onClick = { categoryFilter = id },
                        label = { Text("${ActivityCategories.labelZh(id)} ($count)") },
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            Text(
                if (allActs.isEmpty()) {
                    "本地还没有活动。请到设置导入历史 ZIP，或点「更新数据」同步。"
                } else {
                    "没有符合筛选条件的活动"
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            val displayCount = minOf(filtered.size, MAX_DISPLAY)
            if (filtered.size > MAX_DISPLAY) {
                Text(
                    "显示 $displayCount / ${filtered.size} 条",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            var shown = 0
            val sections = if (categoryFilter != null) {
                listOf(categoryFilter!!)
            } else {
                ActivityCategories.ORDER.filter { id ->
                    filtered.any { ActivityCategories.bucketOf(it) == id }
                }
            }

            sections.forEach { sectionId ->
                val inSection = filtered.filter { ActivityCategories.bucketOf(it) == sectionId }
                if (inSection.isEmpty()) return@forEach
                if (shown >= MAX_DISPLAY) return@forEach

                Text(
                    "${ActivityCategories.labelZh(sectionId)} · ${inSection.size}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Teal,
                    modifier = Modifier.padding(top = 4.dp),
                )

                inSection.forEach { act ->
                    if (shown >= MAX_DISPLAY) return@forEach
                    ActivityListCard(act)
                    shown++
                }
            }
        }

        Spacer(Modifier.height(48.dp))
    }
}

@Composable
internal fun ActivityListCard(act: ActivityNormalizer.Canonical) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MistAlt.copy(alpha = 0.75f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                act.date ?: "日期未知",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                act.displaySport(),
                style = MaterialTheme.typography.labelLarge,
                color = Teal,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Text(
            act.displayTitle(),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = Forest,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            ActivityMetricChip("时长", ActivityUnits.formatDuration(act.durationS))
            ActivityMetricChip("距离", ActivityUnits.formatDistanceKm(act.distanceM))
            ActivityMetricChip(
                "负荷",
                if (act.trainingLoad != null) Analysis.fmtNum(act.trainingLoad) else "—",
            )
            ActivityMetricChip(
                "均心",
                if (act.avgHr != null) "${Analysis.fmtNum(act.avgHr)} bpm" else "—",
            )
        }
    }
}

@Composable
private fun ActivityMetricChip(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}