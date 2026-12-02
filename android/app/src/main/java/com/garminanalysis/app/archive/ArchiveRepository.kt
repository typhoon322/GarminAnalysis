package com.garminanalysis.app.archive

import android.content.Context
import com.garminanalysis.app.Clock
import com.garminanalysis.app.sync.GateStore
import com.garminanalysis.app.sync.RateGate
import org.json.JSONArray
import org.json.JSONObject

class ArchiveRepository(private val dao: ArchiveDao) : GateStore {
    fun rateGate(rng: java.util.Random = java.util.Random()): RateGate = RateGate(this, rng)

    fun isEmpty(): Boolean =
        dao.countDaily() == 0 && dao.countSleep() == 0 && dao.countActivities() == 0

    fun hasData(): Boolean = !isEmpty()

    override fun kvGet(key: String): String? = dao.getKv(key)

    override fun kvSet(key: String, value: String, at: String) {
        dao.upsertKv(KvEntity(key = key, value = value, updatedAt = at))
    }

    override fun kvDelete(key: String) {
        dao.deleteKv(key)
    }

    override fun appendSyncLog(
        endpoint: String,
        status: String,
        httpStatus: Int?,
        detail: String?,
        rate429CountWindow: Int,
        hardHaltUntil: String?,
        at: String,
    ) {
        dao.insertSyncLog(
            SyncLogEntity(
                endpoint = endpoint,
                status = status,
                httpStatus = httpStatus,
                detail = detail,
                rate429CountWindow = rate429CountWindow,
                hardHaltUntil = hardHaltUntil,
                createdAt = at,
            ),
        )
    }

    fun markMigrated() {
        dao.upsertMeta(MetaEntity(key = "legacy_bundle_migrated", value = "1"))
    }

    fun isLegacyMigrated(): Boolean = dao.getMeta("legacy_bundle_migrated") == "1"

    fun allDaily(): List<DailySummaryEntity> = dao.allDaily()
    fun allSleep(): List<SleepEntity> = dao.allSleep()
    fun allHrv(): List<HrvEntity> = dao.allHrv()
    fun allActivities(): List<ActivityEntity> = dao.allActivities()
    fun hardHaltUntil(): String? = kvGet(RateGate.KV_HARD_HALT_UNTIL)

    fun coverage(today: java.time.LocalDate = Clock.todaySh()): ArchiveCoverage {
        val dates = listOfNotNull(
            dao.minDailyDate(),
            dao.maxDailyDate(),
            dao.minSleepDate(),
            dao.maxSleepDate(),
            dao.minHrvDate(),
            dao.maxHrvDate(),
            dao.minActivityDate(),
            dao.maxActivityDate(),
        ).filter { it.length >= 10 }.map { it.take(10) }.sorted()
        val log = dao.latestSyncLog()
        return ArchiveCoverage.fromBounds(
            earliest = dates.firstOrNull(),
            latest = dates.lastOrNull(),
            dailyCount = dao.countDaily(),
            sleepCount = dao.countSleep(),
            hrvCount = dao.countHrv(),
            activityCount = dao.countActivities(),
            lastUpdatedAt = dao.maxUpdatedAt() ?: log?.createdAt,
            lastEvent = ArchiveCoverage.eventLabel(log?.endpoint) ?: log?.status,
            today = today,
        )
    }

    fun upsertDaily(row: DailySummaryEntity) = dao.upsertDaily(row)
    fun upsertSleep(row: SleepEntity) = dao.upsertSleep(row)
    fun upsertHrv(row: HrvEntity) = dao.upsertHrv(row)

    fun upsertActivity(row: ActivityEntity) {
        val canonical = ActivityNormalizer.fromEntity(row)
        val merged = ActivityNormalizer.merge(dao.getActivity(row.activityId), canonical, row.updatedAt)
        dao.upsertActivity(merged)
    }

    fun upsertCanonicalActivity(canonical: ActivityNormalizer.Canonical, at: String = Clock.isoSh()) {
        val merged = ActivityNormalizer.merge(dao.getActivity(canonical.activityId), canonical, at)
        dao.upsertActivity(merged)
    }

    fun upsertFromBundle(bundle: JSONObject, at: String = Clock.isoSh()) {
        val days = bundle.optJSONArray("days") ?: JSONArray()
        val dailyRows = mutableListOf<DailySummaryEntity>()
        val sleepRows = mutableListOf<SleepEntity>()
        val hrvRows = mutableListOf<HrvEntity>()
        for (i in 0 until days.length()) {
            val day = days.optJSONObject(i) ?: continue
            val date = day.optString("date").takeIf { it.length >= 10 } ?: continue
            dailyRows.add(
                DailySummaryEntity(
                    date = date,
                    steps = day.optDoubleOrNull("steps"),
                    restingHr = day.optDoubleOrNull("resting_hr"),
                    stressAvg = day.optDoubleOrNull("stress")
                        ?: day.optDoubleOrNull("stress_avg"),
                    bodyBatteryHigh = day.optDoubleOrNull("body_battery_high"),
                    bodyBatteryLow = day.optDoubleOrNull("body_battery_low"),
                    bodyBattery = day.optDoubleOrNull("body_battery"),
                    calories = day.optDoubleOrNull("calories"),
                    rawJson = day.toString(),
                    updatedAt = at,
                ),
            )
            if (day.has("sleep_score") || day.has("sleep_seconds") || day.has("deep_s")) {
                sleepRows.add(
                    SleepEntity(
                        date = date,
                        sleepScore = day.optDoubleOrNull("sleep_score"),
                        deepS = day.optDoubleOrNull("deep_s"),
                        lightS = day.optDoubleOrNull("light_s"),
                        remS = day.optDoubleOrNull("rem_s"),
                        awakeS = day.optDoubleOrNull("awake_s"),
                        sleepSeconds = day.optDoubleOrNull("sleep_seconds"),
                        overnightHrv = day.optDoubleOrNull("overnight_hrv"),
                        rawJson = day.toString(),
                        updatedAt = at,
                    ),
                )
            }
            if (day.has("hrv") || day.has("last_night_avg") || day.has("hrv_baseline_low")) {
                hrvRows.add(
                    HrvEntity(
                        date = date,
                        lastNightAvg = day.optDoubleOrNull("hrv") ?: day.optDoubleOrNull("last_night_avg"),
                        weeklyAvg = day.optDoubleOrNull("weekly_avg"),
                        status = day.optString("hrv_status").ifBlank { null },
                        baselineLow = day.optDoubleOrNull("hrv_baseline_low"),
                        baselineHigh = day.optDoubleOrNull("hrv_baseline_high"),
                        rawJson = day.toString(),
                        updatedAt = at,
                    ),
                )
            }
        }
        if (dailyRows.isNotEmpty()) dao.upsertDailyList(dailyRows)
        if (sleepRows.isNotEmpty()) dao.upsertSleepList(sleepRows)
        if (hrvRows.isNotEmpty()) dao.upsertHrvList(hrvRows)

        val activities = bundle.optJSONArray("activities") ?: JSONArray()
        for (i in 0 until activities.length()) {
            val a = activities.optJSONObject(i) ?: continue
            val canonical = ActivityNormalizer.fromAnyJson(a) ?: continue
            upsertCanonicalActivity(canonical, at)
        }
    }

    companion object {
        @Volatile
        private var repo: ArchiveRepository? = null

        fun get(context: Context): ArchiveRepository {
            return repo ?: synchronized(this) {
                repo ?: ArchiveRepository(ArchiveDatabase.get(context).dao()).also { repo = it }
            }
        }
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
