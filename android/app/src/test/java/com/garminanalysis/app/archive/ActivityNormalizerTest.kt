package com.garminanalysis.app.archive

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivityNormalizerTest {
    @Test
    fun sync_shape_and_zip_shape_become_identical() {
        val fromSync = ActivityNormalizer.fromAnyJson(
            JSONObject()
                .put("id", "1001")
                .put("date", "2025-06-01")
                .put("type", "running")
                .put("name", "轻松跑")
                .put("duration_s", 3600)
                .put("distance_m", 10000)
                .put("avg_hr", 140)
                .put("training_load", 55),
        )
        val fromZip = ActivityNormalizer.fromAnyJson(
            JSONObject()
                .put("activityId", "1001")
                .put("calendarDate", "2025-06-01")
                .put("activityType", JSONObject().put("typeKey", "running"))
                .put("activityName", "轻松跑")
                .put("duration", 3_600_000) // ms
                .put("distance", 10000)
                .put("averageHR", 140)
                .put("activityTrainingLoad", 55),
        )
        assertNotNull(fromSync)
        assertNotNull(fromZip)
        assertEquals(fromSync!!.durationS!!, fromZip!!.durationS!!, 0.01)
        assertEquals(fromSync.distanceM!!, fromZip.distanceM!!, 0.01)
        assertEquals("running", fromSync.sport)
        assertEquals("running", fromZip.sport)
        assertEquals("轻松跑", fromSync.displayTitle())
        assertEquals("跑步", fromZip.displaySport())
        val syncJson = fromSync.toJson()
        val zipJson = fromZip.toJson()
        assertTrue(syncJson.has("duration_s") && zipJson.has("duration_s"))
        assertTrue(syncJson.has("distance_m") && zipJson.has("distance_m"))
        assertEquals(syncJson.getString("sport"), zipJson.getString("sport"))
    }

    @Test
    fun merge_keeps_existing_when_incoming_null() {
        val existing = ActivityEntity(
            activityId = "1",
            date = "2024-01-01",
            sport = "cycling",
            name = "周末骑行",
            duration = 7200.0,
            distance = 45000.0,
            trainingLoad = 80.0,
            updatedAt = "t0",
        )
        val incoming = ActivityNormalizer.fromAnyJson(
            JSONObject().put("id", "1").put("date", "2024-01-01").put("duration_s", 7300),
        )!!
        val merged = ActivityNormalizer.merge(existing, incoming, "t1")
        assertEquals(7300.0, merged.duration!!, 0.01)
        assertEquals(45000.0, merged.distance!!, 0.01)
        assertEquals("cycling", merged.sport)
        assertEquals("周末骑行", merged.name)
        assertEquals(80.0, merged.trainingLoad!!, 0.01)
    }
}
