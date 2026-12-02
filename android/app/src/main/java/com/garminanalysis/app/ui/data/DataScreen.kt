package com.garminanalysis.app.ui.data

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.garminanalysis.app.AppViewModel
import com.garminanalysis.app.archive.ArchiveCoverage
import com.garminanalysis.app.ui.theme.Alert
import com.garminanalysis.app.ui.theme.Forest
import com.garminanalysis.app.ui.theme.MistAlt
import com.garminanalysis.app.ui.theme.Teal
import com.garminanalysis.app.ui.theme.Warning

/**
 * Glance home: plain-Chinese status only. Numbers/jargon live in [DetailScreen].
 */
@Composable
fun DataScreen(
    vm: AppViewModel,
    modifier: Modifier = Modifier,
    onOpenActivities: () -> Unit = {},
) {
    val report = vm.report
    val sample = report.optBoolean("sample")
    val coverage = vm.archiveCoverage
    val status = StatusMapper.fromReport(report)
    val metrics = StatusMapper.metrics(report)
    val statusColor = when (status.level) {
        StatusLevel.GREEN -> Forest
        StatusLevel.YELLOW -> Warning
        StatusLevel.RED -> Alert
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(statusColor.copy(alpha = 0.16f))
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                "今天怎么安排",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                status.headline,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold,
                color = statusColor,
            )
            Text(
                status.action,
                style = MaterialTheme.typography.titleMedium,
                color = statusColor,
            )
            Text(
                when {
                    sample && coverage.isEmpty -> "当前是示例，导入或同步后会换成你的数据"
                    coverage.isEmpty -> "还没有本地数据"
                    coverage.latest != null -> "依据截至 ${coverage.latest} 的本地记录"
                    else -> "依据本地归档"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "身体感觉",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = Forest,
            )
            metrics.cards.forEach { card ->
                PlainFeelingRow(card)
            }
        }

        PlainFreshnessCard(
            coverage = coverage,
            sample = sample,
            lastSyncAt = vm.syncState.optString("last_sync_at").ifBlank { null },
        )

        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(MistAlt.copy(alpha = 0.85f))
                .clickable(onClick = onOpenActivities)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "查看活动记录",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Forest,
                )
                val n = coverage.activityCount
                Text(
                    if (n > 0) "共 $n 条，按跑步 / 骑行 / 滑雪等分类浏览" else "导入或同步后可在这里浏览",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text("›", style = MaterialTheme.typography.titleLarge, color = Teal)
        }

        Button(
            onClick = { vm.sync() },
            enabled = !vm.syncBusy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (vm.syncBusy) "正在更新…" else "更新数据")
        }
        when {
            vm.hardHaltMessage != null -> Text(vm.hardHaltMessage!!, color = Alert)
            vm.syncState.optBoolean("rate_limited") ->
                Text(vm.syncState.optString("message"), color = Warning)
            vm.gateMessage != null -> Text(vm.gateMessage!!, color = Warning)
        }

        Text(
            "数字、曲线和训练指标请到「详情」页查看。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(48.dp))
    }
}

@Composable
private fun PlainFeelingRow(card: PlainCard) {
    val tone = when (card.tone) {
        StatusLevel.GREEN -> Forest
        StatusLevel.YELLOW -> Warning
        StatusLevel.RED -> Alert
    }
    val badge = when (card.tone) {
        StatusLevel.GREEN -> "良好"
        StatusLevel.YELLOW -> "留意"
        StatusLevel.RED -> "谨慎"
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MistAlt.copy(alpha = 0.85f))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(card.title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(badge, style = MaterialTheme.typography.labelMedium, color = tone, fontWeight = FontWeight.SemiBold)
        }
        Text(
            card.verdict,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = tone,
        )
        Text(
            card.detail,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PlainFreshnessCard(
    coverage: ArchiveCoverage,
    sample: Boolean,
    lastSyncAt: String?,
) {
    val syncDisplay = ArchiveCoverage.formatStamp(lastSyncAt)
    val lookbackOk = coverage.coversLookbackDays(90)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MistAlt.copy(alpha = 0.55f))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            "数据是否靠谱",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = Forest,
        )
        if (sample && coverage.isEmpty) {
            Text(
                "现在看到的是演示内容，还不代表你的真实记录。",
                style = MaterialTheme.typography.bodyMedium,
            )
            return
        }
        if (coverage.isEmpty) {
            Text("本地还没有归档。可在设置里导入历史导出，或点上面的「更新数据」。", style = MaterialTheme.typography.bodyMedium)
            return
        }
        Text(
            "最新记录到 ${coverage.latest}，从 ${coverage.earliest} 开始。",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            if (lookbackOk) {
                "近 90 天的历史已经齐了。"
            } else {
                "近 90 天还不完整（最早只有到 ${coverage.earliest}）。想看更久，请到设置导入完整历史。"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = if (lookbackOk) Forest else Warning,
        )
        Text(
            buildString {
                append("本地最近写入：${coverage.lastUpdatedDisplay}")
                coverage.lastEvent?.let { append("（$it）") }
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (syncDisplay != null) {
            Text(
                "上次从佳明更新：$syncDisplay",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            "共有日常 ${coverage.dailyCount} 天、睡眠 ${coverage.sleepCount} 天、活动 ${coverage.activityCount} 条。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
