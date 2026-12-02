package com.garminanalysis.app.ui.data

import com.garminanalysis.app.analysis.Analysis
import org.json.JSONArray
import org.json.JSONObject

enum class StatusLevel { GREEN, YELLOW, RED }

data class GlanceStatus(
    val level: StatusLevel,
    val headline: String,
    /** One-line coaching action in plain Chinese. */
    val action: String,
)

/** One home-screen card: human label, short verdict, optional why. */
data class PlainCard(
    val title: String,
    val verdict: String,
    val detail: String,
    val tone: StatusLevel,
)

data class GlanceMetrics(
    val sleep: String,
    val hrv: String,
    val hrvBand: String,
    val bodyBattery: String,
    val stress: String,
    val load: String,
    val tsb: String,
    val tsbTone: StatusLevel,
    val hrvTone: StatusLevel,
    val batteryTone: StatusLevel,
    val stressTone: StatusLevel,
    val sleepTone: StatusLevel,
    val cards: List<PlainCard>,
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
            StatusLevel.GREEN -> "今天状态不错"
        }
        val action = when (level) {
            StatusLevel.RED -> "建议休息或只做很轻松的活动"
            StatusLevel.YELLOW -> "可以练，但别加量、别上强度"
            StatusLevel.GREEN -> "可以按原计划训练"
        }
        return GlanceStatus(level, headline, action)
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

        val sleepScore = summary.optDoubleOrNull("sleep_score")
            ?: Analysis.toFloat(lastSeries(series, "sleep_score"))
        val sleepHours = summary.optDoubleOrNull("sleep_last_hours")
            ?: Analysis.toFloat(lastSeries(series, "sleep_hours"))
        val sleepShort = summary.optBoolean("sleep_short")
        val sleepTone = when {
            sleepShort -> StatusLevel.YELLOW
            sleepScore != null && sleepScore < 60 -> StatusLevel.YELLOW
            sleepScore != null && sleepScore < 75 -> StatusLevel.YELLOW
            else -> StatusLevel.GREEN
        }
        val sleepValue = when {
            sleepScore != null -> Analysis.fmtNum(sleepScore)
            sleepHours != null -> "${Analysis.fmtNum(sleepHours)} 小时"
            else -> "—"
        }

        val hrvLast = summary.optDoubleOrNull("hrv_last")
            ?: Analysis.toFloat(lastSeries(series, "hrv"))
        val bandLow = summary.optDoubleOrNull("hrv_band_low")
            ?: Analysis.toFloat(lastSeries(series, "hrv_low"))
        val bandHigh = summary.optDoubleOrNull("hrv_band_high")
            ?: Analysis.toFloat(lastSeries(series, "hrv_high"))
        val hrvTone = when {
            hrvLast == null || bandLow == null -> StatusLevel.GREEN
            hrvLast < bandLow -> StatusLevel.YELLOW
            bandHigh != null && hrvLast > bandHigh * 1.15 -> StatusLevel.YELLOW
            else -> StatusLevel.GREEN
        }
        val hrvText = Analysis.fmtNum(hrvLast)
        val hrvBand = when {
            bandLow != null && bandHigh != null ->
                "${Analysis.fmtNum(bandLow)}–${Analysis.fmtNum(bandHigh)}"
            else -> "—"
        }

        val battery = summary.optDoubleOrNull("body_battery")
            ?: Analysis.toFloat(lastSeries(series, "body_battery"))
        val batteryTone = when {
            battery == null -> StatusLevel.GREEN
            battery < Analysis.BATTERY_LOW -> StatusLevel.RED
            battery < 40 -> StatusLevel.YELLOW
            else -> StatusLevel.GREEN
        }

        val stress = summary.optDoubleOrNull("stress_7d")
            ?: Analysis.toFloat(lastSeries(series, "stress"))
        val stressTone = when {
            stress == null -> StatusLevel.GREEN
            stress >= 75 -> StatusLevel.RED
            stress >= Analysis.STRESS_ELEVATED -> StatusLevel.YELLOW
            else -> StatusLevel.GREEN
        }

        val recoveryTone = listOf(hrvTone, batteryTone).maxBy {
            when (it) {
                StatusLevel.RED -> 2
                StatusLevel.YELLOW -> 1
                StatusLevel.GREEN -> 0
            }
        }

        val cards = listOf(
            PlainCard(
                title = "睡眠",
                verdict = when (sleepTone) {
                    StatusLevel.GREEN -> "睡得还可以"
                    StatusLevel.YELLOW -> if (sleepShort) "睡得偏少" else "睡眠质量一般"
                    StatusLevel.RED -> "睡眠很差"
                },
                detail = buildString {
                    when {
                        sleepScore != null && sleepHours != null ->
                            append("昨晚评分 ${Analysis.fmtNum(sleepScore)}，大约睡了 ${Analysis.fmtNum(sleepHours)} 小时")
                        sleepScore != null -> append("昨晚评分 ${Analysis.fmtNum(sleepScore)}")
                        sleepHours != null -> append("昨晚大约睡了 ${Analysis.fmtNum(sleepHours)} 小时")
                        else -> append("还没有睡眠记录")
                    }
                },
                tone = sleepTone,
            ),
            PlainCard(
                title = "恢复",
                verdict = when (recoveryTone) {
                    StatusLevel.GREEN -> "身体恢复得不错"
                    StatusLevel.YELLOW -> "还没完全缓过来"
                    StatusLevel.RED -> "恢复明显不足"
                },
                detail = buildString {
                    val parts = mutableListOf<String>()
                    if (battery != null) {
                        parts += when (batteryTone) {
                            StatusLevel.GREEN -> "体力储备较充足"
                            StatusLevel.YELLOW -> "体力储备偏低"
                            StatusLevel.RED -> "体力储备很低"
                        }
                    }
                    if (hrvLast != null) {
                        parts += when (hrvTone) {
                            StatusLevel.GREEN -> "自主神经状态平稳"
                            StatusLevel.YELLOW -> "自主神经状态偏低"
                            StatusLevel.RED -> "自主神经状态很差"
                        }
                    }
                    if (parts.isEmpty()) append("还没有恢复相关记录")
                    else append(parts.joinToString("；"))
                },
                tone = recoveryTone,
            ),
            PlainCard(
                title = "压力",
                verdict = when (stressTone) {
                    StatusLevel.GREEN -> "最近压力不大"
                    StatusLevel.YELLOW -> "最近压力偏高"
                    StatusLevel.RED -> "最近压力很高"
                },
                detail = if (stress != null) {
                    "近几天平均压力约 ${Analysis.fmtNum(stress)}（佳明 0–100 分）"
                } else {
                    "还没有压力记录"
                },
                tone = stressTone,
            ),
            PlainCard(
                title = "训练余量",
                verdict = when (tsbTone) {
                    StatusLevel.GREEN -> "还有余力"
                    StatusLevel.YELLOW -> "略有些紧"
                    StatusLevel.RED -> "偏累，余量不足"
                },
                detail = buildString {
                    val load = Analysis.toFloat(summary.opt("acute_load"))
                    when {
                        tsb != null && load != null ->
                            append("近一周训练量约 ${Analysis.fmtNum(load)}，身体余量 ${Analysis.fmtNum(tsb)}")
                        tsb != null -> append("身体余量 ${Analysis.fmtNum(tsb)}")
                        load != null -> append("近一周训练量约 ${Analysis.fmtNum(load)}")
                        else -> append("还没有足够训练记录来判断")
                    }
                },
                tone = tsbTone,
            ),
        )

        return GlanceMetrics(
            sleep = sleepValue,
            hrv = hrvText,
            hrvBand = hrvBand,
            bodyBattery = Analysis.fmtNum(battery),
            stress = Analysis.fmtNum(stress),
            load = fmt(summary.opt("acute_load")),
            tsb = fmt(summary.opt("tsb")),
            tsbTone = tsbTone,
            hrvTone = hrvTone,
            batteryTone = batteryTone,
            stressTone = stressTone,
            sleepTone = sleepTone,
            cards = cards,
        )
    }

    private fun lastSeries(series: JSONObject, key: String): Any? {
        val arr = series.optJSONArray(key) ?: return null
        for (i in arr.length() - 1 downTo 0) {
            if (!arr.isNull(i)) return arr.opt(i)
        }
        return null
    }

    private fun fmt(value: Any?): String = Analysis.fmtNum(value)

    private fun JSONObject.optDoubleOrNull(key: String): Double? {
        if (!has(key) || isNull(key)) return null
        return Analysis.toFloat(opt(key))
    }

    private fun flagIds(flags: JSONArray): Set<String> {
        val out = mutableSetOf<String>()
        for (i in 0 until flags.length()) {
            val f = flags.optJSONObject(i) ?: continue
            val id = f.optString("id")
            if (id.isNotBlank()) out.add(id)
        }
        return out
    }

    private fun redHeadline(ids: Set<String>): String = when {
        "high_fatigue" in ids -> "今天偏累"
        "load_spike" in ids -> "最近练得太猛"
        else -> "今天宜减量"
    }

    private fun yellowHeadline(ids: Set<String>): String = when {
        "hrv_suppressed" in ids -> "恢复还差一点"
        "sleep_short" in ids -> "昨晚睡得不够"
        "rhr_elevated" in ids -> "身体略有紧绷"
        "acwr_high" in ids -> "近期加量有点快"
        "load_low" in ids -> "最近练得偏少"
        else -> "今天宜保守一点"
    }
}
