package com.garminanalysis.app.archive

import com.garminanalysis.app.analysis.Analysis
import org.json.JSONObject

object Briefing {
    fun generate(report: JSONObject): String {
        val summary = report.optJSONObject("summary") ?: JSONObject()
        val flags = report.optJSONArray("flags")
        val flagTitles = buildList {
            if (flags != null) {
                for (i in 0 until flags.length()) {
                    val t = flags.optJSONObject(i)?.optString("title").orEmpty()
                    if (t.isNotBlank()) add(t)
                }
            }
        }
        val sleep = Analysis.fmtNum(summary.opt("sleep_hours") ?: summary.opt("sleep_score"))
        val hrv = Analysis.fmtNum(summary.opt("hrv") ?: summary.opt("hrv_last"))
        val tsb = Analysis.fmtNum(summary.opt("tsb"))
        val acwr = Analysis.fmtAcwr(summary.opt("acwr"))
        val recovery = when {
            flagTitles.any { "恢复" in it || "疲劳" in it } -> "今天宜减量恢复"
            flagTitles.isNotEmpty() -> "有提示，安排轻松课"
            else -> "恢复尚可，可按计划练"
        }
        return buildString {
            appendLine("【今日简报】$recovery")
            appendLine("睡眠 $sleep · HRV $hrv · TSB $tsb · ACWR $acwr")
            if (flagTitles.isNotEmpty()) {
                appendLine("关注：" + flagTitles.take(3).joinToString("；"))
            }
        }.trim()
    }
}
