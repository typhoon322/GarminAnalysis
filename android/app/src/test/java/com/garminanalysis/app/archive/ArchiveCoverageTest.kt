package com.garminanalysis.app.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ArchiveCoverageTest {
    @Test
    fun formats_coverage_and_flags_90d() {
        val today = LocalDate.of(2026, 12, 2)
        val meta = ArchiveCoverage.fromBounds(
            earliest = "2026-09-01",
            latest = "2026-12-01",
            dailyCount = 90,
            sleepCount = 88,
            hrvCount = 85,
            activityCount = 40,
            lastUpdatedAt = "2026-12-02T15:30:00+08:00",
            lastEvent = "gdpr-import",
            today = today,
        )
        assertEquals("2026-09-01", meta.earliest)
        assertEquals("2026-12-01", meta.latest)
        assertTrue(meta.coversLookbackDays(90))
        assertFalse(meta.coversLookbackDays(120))
        assertEquals("2026-12-02 15:30", meta.lastUpdatedDisplay)
        assertTrue(meta.summaryLine.contains("90"))
        assertTrue(meta.summaryLine.contains("2026-09-01"))
    }

    @Test
    fun empty_when_no_dates() {
        val meta = ArchiveCoverage.fromBounds(
            earliest = null,
            latest = null,
            dailyCount = 0,
            sleepCount = 0,
            hrvCount = 0,
            activityCount = 0,
            lastUpdatedAt = null,
            lastEvent = null,
            today = LocalDate.of(2026, 12, 2),
        )
        assertTrue(meta.isEmpty)
        assertFalse(meta.coversLookbackDays(90))
    }
}
