package com.garminanalysis.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartXTicksTest {
    @Test
    fun seven_days_marks_each_day() {
        val idx = ChartXAxis.tickIndices(7)
        assertEquals((0 until 7).toList(), idx)
    }

    @Test
    fun ninety_days_uses_coarser_step() {
        val idx = ChartXAxis.tickIndices(90)
        assertTrue("expected fewer ticks than days", idx.size < 20)
        assertTrue("expected more than ends-only", idx.size >= 4)
        assertEquals(0, idx.first())
        assertEquals(89, idx.last())
        // Interior steps are biweekly; the final stub to the last day may be shorter.
        val interiorGaps = idx.zipWithNext { a, b -> b - a }.dropLast(1)
        assertTrue(interiorGaps.isNotEmpty() && interiorGaps.all { it >= 7 })
    }

    @Test
    fun short_date_includes_year_when_asked() {
        assertEquals("3/1", ChartXAxis.shortDate("2024-03-01", includeYear = false))
        assertEquals("24/3/1", ChartXAxis.shortDate("2024-03-01", includeYear = true))
    }
}
