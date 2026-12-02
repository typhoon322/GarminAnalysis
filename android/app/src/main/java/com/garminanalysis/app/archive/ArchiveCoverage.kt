package com.garminanalysis.app.archive

import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

/**
 * Snapshot of what is actually in the local archive — for the home screen
 * so users can see freshness and whether long history (e.g. 90d) is present.
 */
data class ArchiveCoverage(
    val earliest: String?,
    val latest: String?,
    val dailyCount: Int,
    val sleepCount: Int,
    val hrvCount: Int,
    val activityCount: Int,
    val lastUpdatedAt: String?,
    val lastEvent: String?,
    val today: LocalDate,
) {
    val isEmpty: Boolean
        get() = earliest.isNullOrBlank() || latest.isNullOrBlank() ||
            (dailyCount == 0 && sleepCount == 0 && activityCount == 0)

    val spanDays: Int?
        get() {
            val a = earliest ?: return null
            val b = latest ?: return null
            return try {
                ChronoUnit.DAYS.between(LocalDate.parse(a), LocalDate.parse(b)).toInt() + 1
            } catch (_: Exception) {
                null
            }
        }

    fun coversLookbackDays(days: Int): Boolean {
        val a = earliest ?: return false
        return try {
            !LocalDate.parse(a).isAfter(today.minusDays(days.toLong() - 1))
        } catch (_: Exception) {
            false
        }
    }

    val lastUpdatedDisplay: String
        get() = formatStamp(lastUpdatedAt) ?: "—"

    val summaryLine: String
        get() {
            if (isEmpty) return "本地还没有归档数据"
            val span = spanDays?.let { " · 跨度 $it 天" } ?: ""
            return "$earliest → $latest$span · 日常 $dailyCount / 睡眠 $sleepCount / HRV $hrvCount / 活动 $activityCount"
        }

    val lookbackLine: String
        get() {
            if (isEmpty) return "历史：无"
            val covered90 = coversLookbackDays(90)
            val age = try {
                ChronoUnit.DAYS.between(LocalDate.parse(earliest!!), today).toInt()
            } catch (_: Exception) {
                null
            }
            return when {
                covered90 -> "近 90 天：已覆盖（最早 $earliest）"
                age != null -> "近 90 天：未满（最早 $earliest，距今 ${age} 天）"
                else -> "近 90 天：无法判断"
            }
        }

    companion object {
        private val DISPLAY: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

        fun fromBounds(
            earliest: String?,
            latest: String?,
            dailyCount: Int,
            sleepCount: Int,
            hrvCount: Int,
            activityCount: Int,
            lastUpdatedAt: String?,
            lastEvent: String?,
            today: LocalDate,
        ): ArchiveCoverage = ArchiveCoverage(
            earliest = earliest?.takeIf { it.length >= 10 }?.take(10),
            latest = latest?.takeIf { it.length >= 10 }?.take(10),
            dailyCount = dailyCount,
            sleepCount = sleepCount,
            hrvCount = hrvCount,
            activityCount = activityCount,
            lastUpdatedAt = lastUpdatedAt,
            lastEvent = lastEvent,
            today = today,
        )

        fun formatStamp(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            return try {
                OffsetDateTime.parse(raw).format(DISPLAY)
            } catch (_: DateTimeParseException) {
                raw.take(16).replace('T', ' ')
            }
        }

        fun eventLabel(endpoint: String?): String? = when {
            endpoint.isNullOrBlank() -> null
            endpoint.contains("gdpr", ignoreCase = true) -> "历史导入"
            endpoint.contains("sync", ignoreCase = true) -> "同步"
            else -> endpoint
        }
    }
}
