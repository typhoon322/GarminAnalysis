package com.garminanalysis.app.archive

import kotlin.math.roundToInt

/**
 * Normalize and format activity duration / distance from mixed Garmin exports.
 *
 * Canonical storage: duration in **seconds**, distance in **meters**.
 */
object ActivityUnits {
    private const val MAX_ACTIVITY_SECONDS = 48 * 3600.0

    /** Accept seconds or milliseconds; reject absurd values. */
    fun toSeconds(raw: Double?): Double? {
        if (raw == null || raw <= 0) return null
        var seconds = raw
        // ms (e.g. 3_600_000) or large ms for short sessions (e.g. 600_000)
        if (seconds > MAX_ACTIVITY_SECONDS) seconds /= 1000.0
        if (seconds <= 0 || seconds > MAX_ACTIVITY_SECONDS) return null
        return seconds
    }

    /**
     * Accept meters; if the value is impossibly large for one activity, treat as mm/cm.
     * When [durationSeconds] is known, impossible speeds also trigger unit repair.
     */
    fun toMeters(raw: Double?, durationSeconds: Double? = null): Double? {
        if (raw == null || raw < 0) return null
        var meters = raw
        // > 1000 km in one session is almost always mm
        if (meters > 1_000_000) meters /= 1000.0
        val seconds = toSeconds(durationSeconds) ?: durationSeconds
        if (seconds != null && seconds > 60 && meters > 0) {
            fun speedOk(m: Double) = m / seconds <= 30.0 // 108 km/h ceiling for sports
            if (!speedOk(meters)) {
                when {
                    speedOk(meters / 100.0) -> meters /= 100.0 // centimeters
                    speedOk(meters / 1000.0) -> meters /= 1000.0 // millimeters
                }
            }
        }
        if (meters > 1_000_000) return null
        return meters
    }

    fun formatDuration(seconds: Double?): String {
        val s = toSeconds(seconds) ?: return "—"
        val totalMin = (s / 60.0).roundToInt().coerceAtLeast(1)
        val h = totalMin / 60
        val m = totalMin % 60
        return when {
            h > 0 && m > 0 -> "${h}小时${m}分"
            h > 0 -> "${h}小时"
            else -> "${m}分钟"
        }
    }

    fun formatDistanceKm(meters: Double?): String {
        val m = toMeters(meters) ?: return "—"
        if (m < 1) return "—"
        val km = m / 1000.0
        return if (km >= 100) "${km.roundToInt()} 公里" else "%.1f 公里".format(km)
    }
}
