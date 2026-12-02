package com.garminanalysis.app.archive

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BundleAssemblerP0Test {
    @Test
    fun maps_stress_and_hrv_baseline_and_sleep_stages() {
        val bundle = BundleAssembler.assemble(
            daily = listOf(
                DailySummaryEntity(
                    date = "2026-11-28",
                    stressAvg = 34.0,
                    bodyBattery = 72.0,
                    updatedAt = "t",
                ),
            ),
            sleep = listOf(
                SleepEntity(
                    date = "2026-11-28",
                    sleepScore = 81.0,
                    deepS = 4800.0,
                    lightS = 14400.0,
                    remS = 5400.0,
                    awakeS = 1200.0,
                    sleepSeconds = 25800.0,
                    updatedAt = "t",
                ),
            ),
            hrv = listOf(
                HrvEntity(
                    date = "2026-11-28",
                    lastNightAvg = 55.0,
                    weeklyAvg = 58.0,
                    status = "BALANCED",
                    baselineLow = 48.0,
                    baselineHigh = 66.0,
                    updatedAt = "t",
                ),
            ),
            activities = emptyList(),
        )
        val day = bundle.getJSONArray("days").getJSONObject(0)
        assertEquals(34.0, day.getDouble("stress"), 0.01)
        assertEquals(72.0, day.getDouble("body_battery"), 0.01)
        assertEquals(81.0, day.getDouble("sleep_score"), 0.01)
        assertEquals(4800.0, day.getDouble("deep_s"), 0.01)
        assertEquals(55.0, day.getDouble("hrv"), 0.01)
        assertEquals(48.0, day.getDouble("hrv_baseline_low"), 0.01)
        assertEquals(66.0, day.getDouble("hrv_baseline_high"), 0.01)
        assertTrue(day.has("hrv_status"))
    }
}
