package com.garminanalysis.app.archive

import com.garminanalysis.app.Clock
import com.garminanalysis.app.analysis.Analysis
import org.json.JSONObject
import java.time.Instant

/**
 * Single canonical shape for activities from **API sync** and **GDPR ZIP**.
 *
 * Stored / emitted fields:
 * - activity_id, date (YYYY-MM-DD), start_time
 * - sport (typeKey-like), name
 * - duration_s (seconds), distance_m (meters)
 * - avg_hr, training_load
 */
object ActivityNormalizer {

    data class Canonical(
        val activityId: String,
        val date: String?,
        val startTime: String?,
        val sport: String?,
        val name: String?,
        val durationS: Double?,
        val distanceM: Double?,
        val avgHr: Double?,
        val trainingLoad: Double?,
        val rawJson: String?,
    ) {
        fun toEntity(at: String): ActivityEntity = ActivityEntity(
            activityId = activityId,
            startTime = startTime,
            date = date,
            sport = sport,
            name = name,
            duration = durationS,
            distance = distanceM,
            avgHr = avgHr,
            trainingLoad = trainingLoad,
            rawJson = rawJson,
            updatedAt = at,
        )

        fun toJson(): JSONObject = JSONObject().apply {
            put("activity_id", activityId)
            put("id", activityId)
            put("date", date)
            put("start_time", startTime)
            put("sport", sport)
            put("type", sport)
            put("name", name)
            if (durationS != null) {
                put("duration_s", durationS)
                put("duration", durationS)
            }
            if (distanceM != null) {
                put("distance_m", distanceM)
                put("distance", distanceM)
            }
            put("avg_hr", avgHr)
            put("training_load", trainingLoad)
        }

        fun displaySport(): String {
            val key = sport?.lowercase()?.trim().orEmpty()
            if (key.isEmpty()) return "活动"
            return Analysis.SPORT_ZH[key]
                ?: Analysis.SPORT_ZH[key.replace(' ', '_')]
                ?: name?.takeIf { it.isNotBlank() }
                ?: sport
                ?: "活动"
        }

        fun displayTitle(): String =
            name?.takeIf { it.isNotBlank() && it != sport } ?: displaySport()
    }

    fun fromAnyJson(obj: JSONObject): Canonical? {
        val id = firstString(
            obj,
            "activity_id", "activityId", "activityUUID", "Activity ID", "id",
        )?.trim()?.ifBlank { null } ?: return null

        val startTime = firstString(
            obj,
            "start_time", "startTimeLocal", "startTimeGMT", "Start Time", "beginTimestamp",
        )
        val date = firstDate(obj)
            ?: startTime?.let { extractDate(it) }

        val sport = normalizeSport(
            obj.opt("sport") ?: obj.opt("type") ?: obj.opt("activityType") ?: obj.opt("Activity Type"),
        )
        val name = firstString(obj, "name", "activityName", "Activity Name")

        val durationS = ActivityUnits.toSeconds(
            firstNumber(
                obj,
                "duration_s", "duration", "durationInSeconds", "Elapsed Duration", "movingDuration",
            ),
        )
        val distanceM = ActivityUnits.toMeters(
            firstNumber(obj, "distance_m", "distance", "distanceInMeters", "Distance"),
            durationS,
        )
        val avgHr = firstNumber(obj, "avg_hr", "averageHR", "avgHR", "averageHeartRate", "Average Heart Rate")
        val load = firstNumber(
            obj,
            "training_load", "activityTrainingLoad", "trainingLoad", "Training Load",
        )

        // Need at least a duration or distance or load to count as a real activity row.
        if (durationS == null && distanceM == null && load == null && avgHr == null) {
            return null
        }

        return Canonical(
            activityId = id,
            date = date,
            startTime = startTime,
            sport = sport,
            name = name,
            durationS = durationS,
            distanceM = distanceM,
            avgHr = avgHr,
            trainingLoad = load,
            rawJson = obj.toString(),
        )
    }

    fun fromEntity(a: ActivityEntity): Canonical {
        val date = a.date
            ?: a.startTime?.let { extractDate(it) }
            ?: recoverDateFromRaw(a.rawJson)
        return Canonical(
            activityId = a.activityId,
            date = date,
            startTime = a.startTime,
            sport = normalizeSport(a.sport),
            name = a.name,
            durationS = ActivityUnits.toSeconds(a.duration),
            distanceM = ActivityUnits.toMeters(a.distance, a.duration),
            avgHr = a.avgHr,
            trainingLoad = a.trainingLoad,
            rawJson = a.rawJson,
        )
    }

    /** Prefer non-null fields from [incoming], keep existing when incoming is blank. */
    fun merge(existing: ActivityEntity?, incoming: Canonical, at: String): ActivityEntity {
        if (existing == null) return incoming.toEntity(at)
        return ActivityEntity(
            activityId = incoming.activityId,
            startTime = incoming.startTime ?: existing.startTime,
            date = incoming.date ?: existing.date,
            sport = incoming.sport ?: existing.sport,
            name = incoming.name ?: existing.name,
            duration = incoming.durationS ?: existing.duration,
            distance = incoming.distanceM ?: existing.distance,
            avgHr = incoming.avgHr ?: existing.avgHr,
            trainingLoad = incoming.trainingLoad ?: existing.trainingLoad,
            rawJson = incoming.rawJson ?: existing.rawJson,
            updatedAt = at,
        )
    }

    fun normalizeSport(raw: Any?): String? {
        when (raw) {
            null, JSONObject.NULL -> return null
            is JSONObject -> {
                val key = raw.optString("typeKey").ifBlank {
                    raw.optString("typeId")
                }.ifBlank { null } ?: return null
                return sanitizeSportKey(key)
            }
            else -> {
                val text = raw.toString().trim()
                if (text.isEmpty() || text == "null") return null
                // Sometimes JSON object was stringified
                if (text.startsWith("{")) {
                    return try {
                        normalizeSport(JSONObject(text))
                    } catch (_: Exception) {
                        sanitizeSportKey(text)
                    }
                }
                return sanitizeSportKey(text)
            }
        }
    }

    private fun sanitizeSportKey(raw: String): String {
        var key = raw.trim().lowercase()
        key = key.removePrefix("activitytype_")
        key = key.replace('-', '_').replace(' ', '_')
        // Numeric type ids → leave as-is; Analysis map may miss them
        return key
    }

    private fun firstString(obj: JSONObject, vararg keys: String): String? {
        for (key in keys) {
            if (!obj.has(key) || obj.isNull(key)) continue
            val v = obj.opt(key) ?: continue
            val s = v.toString().trim()
            if (s.isNotEmpty() && s != "null") return s
        }
        // case-insensitive fallback
        val lower = keys.map { it.lowercase() }.toSet()
        val it = obj.keys()
        while (it.hasNext()) {
            val k = it.next()
            if (k.lowercase() in lower && !obj.isNull(k)) {
                val s = obj.opt(k)?.toString()?.trim().orEmpty()
                if (s.isNotEmpty() && s != "null") return s
            }
        }
        return null
    }

    private fun firstNumber(obj: JSONObject, vararg keys: String): Double? {
        for (key in keys) {
            if (!obj.has(key) || obj.isNull(key)) continue
            val n = toDouble(obj.opt(key))
            if (n != null) return n
        }
        val lower = keys.map { it.lowercase() }.toSet()
        val it = obj.keys()
        while (it.hasNext()) {
            val k = it.next()
            if (k.lowercase() in lower && !obj.isNull(k)) {
                val n = toDouble(obj.opt(k))
                if (n != null) return n
            }
        }
        return null
    }

    private fun toDouble(v: Any?): Double? = when (v) {
        null, JSONObject.NULL -> null
        is Number -> v.toDouble()
        is String -> v.trim().toDoubleOrNull()
        else -> v.toString().toDoubleOrNull()
    }

    private fun firstDate(obj: JSONObject): String? {
        val candidates = listOf(
            "date", "calendarDate", "summaryDate", "Calendar Date", "Day",
        )
        for (key in candidates) {
            extractDate(firstString(obj, key) ?: continue)?.let { return it }
        }
        return null
    }

    private fun recoverDateFromRaw(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        return try {
            val obj = JSONObject(raw)
            firstDate(obj)
                ?: firstString(
                    obj,
                    "start_time", "startTimeLocal", "startTimeGMT", "Start Time", "beginTimestamp",
                )?.let { extractDate(it) }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Normalize Garmin activity timestamps into YYYY-MM-DD (Asia/Shanghai).
     * Handles ISO local times, year-first dates, and Unix epoch seconds/millis
     * (common as `beginTimestamp` in GDPR summarizedActivities JSON).
     */
    fun extractDate(text: String): String? {
        val t = text.trim()
        if (t.isEmpty()) return null
        // 2024-06-15… or 2024-06-15T07:00:00
        if (t.length >= 10 && t[4] == '-' && t[7] == '-') return t.take(10)
        // Unix epoch seconds (10 digits) or millis (13+)
        if (t.length >= 10 && t.all { it.isDigit() }) {
            val n = t.toLongOrNull() ?: return null
            val ms = if (n >= 10_000_000_000L) n else n * 1000L
            return Instant.ofEpochMilli(ms).atZone(Clock.SHANGHAI).toLocalDate().toString()
        }
        Regex("""(\d{4})[/-](\d{1,2})[/-](\d{1,2})""").find(t)?.let { m ->
            return "%04d-%02d-%02d".format(
                m.groupValues[1].toInt(),
                m.groupValues[2].toInt(),
                m.groupValues[3].toInt(),
            )
        }
        // M/D/YYYY or D/M/YYYY (year last)
        Regex("""(\d{1,2})[/-](\d{1,2})[/-](\d{4})""").find(t)?.let { m ->
            val a = m.groupValues[1].toInt()
            val b = m.groupValues[2].toInt()
            val y = m.groupValues[3].toInt()
            val (month, day) = when {
                a > 12 -> b to a
                b > 12 -> a to b
                else -> a to b // ambiguous → M/D (Garmin Connect US-style)
            }
            if (month in 1..12 && day in 1..31) {
                return "%04d-%02d-%02d".format(y, month, day)
            }
        }
        return null
    }
}
