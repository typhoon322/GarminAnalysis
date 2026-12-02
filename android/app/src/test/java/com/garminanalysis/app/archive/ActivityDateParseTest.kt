package com.garminanalysis.app.archive

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class ActivityDateParseTest {
    @Test
    fun parses_start_time_local_space() {
        val c = ActivityNormalizer.fromAnyJson(
            JSONObject()
                .put("activityId", "1")
                .put("startTimeLocal", "2024-06-15 07:00:00")
                .put("duration", 3600),
        )
        assertNotNull(c)
        assertEquals("2024-06-15", c!!.date)
    }

    @Test
    fun parses_start_time_iso_t() {
        val c = ActivityNormalizer.fromAnyJson(
            JSONObject()
                .put("activityId", "2")
                .put("startTimeLocal", "2025-01-03T18:30:45.0")
                .put("durationInSeconds", 1800),
        )
        assertEquals("2025-01-03", c!!.date)
    }

    @Test
    fun parses_begin_timestamp_millis() {
        // 2024-06-15 00:00:00 UTC+8 ≈ 1718380800000? Use known: 2024-01-15 00:00:00+08
        val ms = 1705248000000L // 2024-01-15 00:00:00 Asia/Shanghai
        val c = ActivityNormalizer.fromAnyJson(
            JSONObject()
                .put("activityId", "3")
                .put("beginTimestamp", ms)
                .put("duration", 600),
        )
        assertEquals("2024-01-15", c!!.date)
    }

    @Test
    fun from_entity_recovers_date_from_start_time() {
        val entity = ActivityEntity(
            activityId = "9",
            startTime = "2024-11-02 06:15:00",
            date = null,
            duration = 1200.0,
            updatedAt = "t",
        )
        val c = ActivityNormalizer.fromEntity(entity)
        assertEquals("2024-11-02", c.date)
    }

    @Test
    fun csv_style_start_time_column() {
        val c = ActivityNormalizer.fromAnyJson(
            JSONObject()
                .put("Activity ID", "88")
                .put("Start Time", "2023-08-20 09:10:11")
                .put("Elapsed Duration", "01:00:00")
                .put("Distance", 10000),
        )
        // Elapsed Duration as HH:MM:SS may not parse as seconds — still want date
        assertEquals("2023-08-20", c?.date)
    }
}
