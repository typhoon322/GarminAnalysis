package com.garminanalysis.app.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivityUnitsTest {
    @Test
    fun seconds_pass_through() {
        assertEquals(3600.0, ActivityUnits.toSeconds(3600.0)!!, 0.01)
        assertEquals("1小时", ActivityUnits.formatDuration(3600.0))
        assertEquals("1小时30分", ActivityUnits.formatDuration(90 * 60.0))
        assertEquals("10分钟", ActivityUnits.formatDuration(600.0))
    }

    @Test
    fun milliseconds_converted() {
        assertEquals(600.0, ActivityUnits.toSeconds(600_000.0)!!, 0.01) // 10 min in ms
        assertEquals(3600.0, ActivityUnits.toSeconds(3_600_000.0)!!, 0.01)
        assertTrue(ActivityUnits.formatDuration(600_000.0).contains("10"))
    }

    @Test
    fun absurd_duration_rejected() {
        assertNull(ActivityUnits.toSeconds(0.0))
        assertNull(ActivityUnits.toSeconds(-1.0))
    }

    @Test
    fun distance_meters_and_mm() {
        assertEquals(10_000.0, ActivityUnits.toMeters(10_000.0)!!, 0.01)
        assertEquals("10.0 公里", ActivityUnits.formatDistanceKm(10_000.0))
        // 10 km stored as mm
        assertEquals(10_000.0, ActivityUnits.toMeters(10_000_000.0)!!, 0.01)
        assertEquals("10.0 公里", ActivityUnits.formatDistanceKm(10_000_000.0))
        // 5 km wrongly stored as 500_000 (cm) with a 30-min duration
        assertEquals(5_000.0, ActivityUnits.toMeters(500_000.0, 30 * 60.0)!!, 0.01)
    }

    @Test
    fun does_not_show_raw_huge_minutes() {
        val text = ActivityUnits.formatDuration(852_000.0) // ms for 14.2 min if wrongly treated
        // 852000 as ms → 852 s → ~14 min; as seconds would be rejected (>48h)
        assertTrue(text.contains("分钟") || text.contains("小时"))
        assertTrue(!text.contains("14200"))
    }
}
