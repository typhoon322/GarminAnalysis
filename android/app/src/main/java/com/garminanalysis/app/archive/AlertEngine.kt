package com.garminanalysis.app.archive

import org.json.JSONObject

object AlertEngine {
    fun evaluate(report: JSONObject, lastSyncAt: String?, nowEpochDayGap: Long? = null): List<String> {
        val out = mutableListOf<String>()
        val summary = report.optJSONObject("summary") ?: JSONObject()
        val flags = report.optJSONArray("flags")
        val ids = mutableSetOf<String>()
        if (flags != null) {
            for (i in 0 until flags.length()) {
                flags.optJSONObject(i)?.optString("id")?.takeIf { it.isNotBlank() }?.let { ids.add(it) }
            }
        }
        val acwr = summary.optDoubleOrNull("acwr")
        if (acwr != null && acwr > 1.5 && ("hrv_suppressed" in ids || "recovery_needed" in ids)) {
            out.add("过度训练风险：ACWR>1.5 且恢复信号异常，建议降低强度")
        }
        val battery = summary.optDoubleOrNull("body_battery")
        val sleepScore = summary.optDoubleOrNull("sleep_score")
        val sleepHours = summary.optDoubleOrNull("sleep_hours")
        if ((battery != null && battery < 40) ||
            (sleepScore != null && sleepScore < 60) ||
            (sleepHours != null && sleepHours < 6)
        ) {
            if ("sleep_short" in ids || "recovery_needed" in ids || battery != null) {
                out.add("恢复窗口：夜间充电/睡眠偏低，优先恢复")
            }
        }
        if (lastSyncAt.isNullOrBlank()) {
            out.add("数据缺失：尚未成功同步，请检查同步管道")
        } else if (nowEpochDayGap != null && nowEpochDayGap > 2) {
            out.add("数据缺失：距上次成功同步已超过 48 小时")
        }
        return out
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
