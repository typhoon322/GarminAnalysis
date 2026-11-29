package com.garminanalysis.app.archive

import com.garminanalysis.app.Clock
import org.json.JSONArray
import org.json.JSONObject

/** Build an Analysis-compatible bundle JSONObject from Room rows. */
object BundleAssembler {
    fun fromArchive(repo: ArchiveRepository): JSONObject? {
        if (repo.isEmpty()) return null
        return assemble(
            daily = repo.allDaily(),
            sleep = repo.allSleep(),
            hrv = repo.allHrv(),
            activities = repo.allActivities(),
        )
    }

    fun assemble(
        daily: List<DailySummaryEntity>,
        sleep: List<SleepEntity>,
        hrv: List<HrvEntity>,
        activities: List<ActivityEntity>,
    ): JSONObject {
        val sleepByDate = sleep.associateBy { it.date }
        val hrvByDate = hrv.associateBy { it.date }
        val dailyByDate = daily.associateBy { it.date }
        val dates = linkedSetOf<String>()
        daily.forEach { dates.add(it.date) }
        sleep.forEach { dates.add(it.date) }
        hrv.forEach { dates.add(it.date) }
        activities.mapNotNull { it.date }.forEach { dates.add(it) }

        val days = JSONArray()
        for (date in dates.sorted()) {
            val d = dailyByDate[date]
            val s = sleepByDate[date]
            val h = hrvByDate[date]
            val obj = JSONObject().put("date", date)
            d?.steps?.let { obj.put("steps", it) }
            d?.restingHr?.let { obj.put("resting_hr", it) }
            d?.stressAvg?.let { obj.put("stress_avg", it) }
            d?.bodyBatteryHigh?.let { obj.put("body_battery_high", it) }
            d?.bodyBatteryLow?.let { obj.put("body_battery_low", it) }
            d?.bodyBattery?.let { obj.put("body_battery", it) }
            d?.calories?.let { obj.put("calories", it) }
            s?.sleepScore?.let { obj.put("sleep_score", it) }
            s?.deepS?.let { obj.put("deep_s", it) }
            s?.lightS?.let { obj.put("light_s", it) }
            s?.remS?.let { obj.put("rem_s", it) }
            s?.awakeS?.let { obj.put("awake_s", it) }
            s?.sleepSeconds?.let { obj.put("sleep_seconds", it) }
            s?.sleepSeconds?.div(3600.0)?.let { obj.put("sleep_hours", it) }
            (h?.lastNightAvg ?: s?.overnightHrv)?.let { obj.put("hrv", it) }
            h?.weeklyAvg?.let { obj.put("weekly_avg", it) }
            h?.status?.let { obj.put("hrv_status", it) }
            days.put(obj)
        }

        val acts = JSONArray()
        for (a in activities) {
            acts.put(
                JSONObject()
                    .put("activity_id", a.activityId)
                    .put("start_time", a.startTime)
                    .put("date", a.date)
                    .put("sport", a.sport)
                    .put("name", a.name)
                    .put("duration", a.duration)
                    .put("distance", a.distance)
                    .put("avg_hr", a.avgHr)
                    .put("training_load", a.trainingLoad),
            )
        }

        return JSONObject()
            .put("sample", false)
            .put("fetched_at", Clock.isoSh())
            .put("days", days)
            .put("activities", acts)
            .put("profile", JSONObject())
            .put("warnings", JSONArray())
    }
}
