package com.garminanalysis.app.ui.data

import org.json.JSONArray
import org.json.JSONObject

enum class StatusLevel { GREEN, YELLOW, RED }

data class GlanceStatus(
    val level: StatusLevel,
    val headline: String,
)

data class GlanceMetrics(
    val sleep: String,
    val hrv: String,
    val load: String,
    val tsb: String,
    val tsbTone: StatusLevel,
)

object StatusMapper {
    private val RED_FLAGS = setOf("recovery_needed", "high_fatigue", "load_spike")
    private val YELLOW_FLAGS = setOf(
        "sleep_short", "hrv_suppressed", "rhr_elevated", "load_low", "acwr_high",
    )

    fun fromReport(report: JSONObject): GlanceStatus {
        val flags = report.optJSONArray("flags") ?: JSONArray()
        return fromFlagIds(flagIds(flags), flagCount = flags.length())
    }

    fun fromFlagIds(ids: Set<String>, flagCount: Int = ids.size): GlanceStatus {
        val level = when {
            ids.any { it in RED_FLAGS } -> StatusLevel.RED
            ids.any { it in YELLOW_FLAGS } || flagCount > 0 -> StatusLevel.YELLOW
            else -> StatusLevel.GREEN
        }
        val headline = when (level) {
            StatusLevel.RED -> redHeadline(ids)
            StatusLevel.YELLOW -> yellowHeadline(ids)
            StatusLevel.GREEN -> "恢复良好，可按计划练"
        }
        return GlanceStatus(level, headline)
    }

    fun metrics(report: JSONObject): GlanceMetrics {
        val summary = report.optJSONObject("summary") ?: JSONObject()
        val series = report.optJSONObject("series") ?: JSONObject()
        val tsb = summary.optDoubleOrNull("tsb")
        val tsbTone = when {
            tsb == null -> StatusLevel.GREEN
            tsb >= 5 -> StatusLevel.GREEN
            tsb >= -10 -> StatusLevel.YELLOW
            else -> StatusLevel.RED
        }
        val sleepVal = summary.opt("sleep_score")
            ?: summary.opt("sleep_hours")
            ?: lastSeries(series, "sleep_hours")
        val sleep = when (sleepVal) {
            null, JSONObject.NULL -> "—"
            else -> {
                val raw = fmt(sleepVal)
                if (summary.has("sleep_score") && !summary.isNull("sleep_score")) raw else "${raw}h"
            }
        }
        return GlanceMetrics(
            sleep = sleep,
            hrv = fmt(summary.opt("hrv") ?: summary.opt("hrv_last") ?: lastSeries(series, "hrv")),
            load = fmt(summary.opt("acute_load")),
            tsb = fmt(summary.opt("tsb")),
            tsbTone = tsbTone,
        )
    }

    private fun lastSeries(series: JSONObject, key: String): Any? {
        val arr = series.optJSONArray(key) ?: return null
        for (i in arr.length() - 1 downTo 0) {
            if (!arr.isNull(i)) return arr.opt(i)
        }
        return null
    }

    private fun flagIds(flags: JSONArray): Set<String> {
        val out = mutableSetOf<String>()
        for (i in 0 until flags.length()) {
            val f = flags.optJSONObject(i) ?: continue
            val id = f.optString("id").ifBlank { f.optString("title") }
            if (id.isNotBlank()) out.add(id)
        }
        return out
    }

    private fun redHeadline(ids: Set<String>): String = when {
        "recovery_needed" in ids -> "偏累，今天宜减量"
        "high_fatigue" in ids -> "疲劳偏高，先恢复"
        "load_spike" in ids -> "负荷跳升，注意控制"
        else -> "需要减量或休息"
    }

    private fun yellowHeadline(ids: Set<String>): String = when {
        "sleep_short" in ids -> "睡眠偏短，留意恢复"
        "hrv_suppressed" in ids -> "HRV 偏低，轻练为宜"
        "rhr_elevated" in ids -> "静息心率偏高"
        "load_low" in ids -> "负荷偏低，可小幅加量"
        else -> "状态一般，谨慎安排"
    }

    private fun fmt(value: Any?): String {
        if (value == null || value == JSONObject.NULL) return "—"
        return when (value) {
            is Number -> {
                val d = value.toDouble()
                if (d == d.toLong().toDouble()) d.toLong().toString()
                else "%.1f".format(d)
            }
            is String -> value.ifBlank { "—" }
            else -> value.toString()
        }
    }

    private fun JSONObject.optDoubleOrNull(key: String): Double? {
        if (!has(key) || isNull(key)) return null
        return when (val v = opt(key)) {
            is Number -> v.toDouble()
            is String -> v.toDoubleOrNull()
            else -> null
        }
    }
}
