package com.garminanalysis.app.analysis

import com.garminanalysis.app.data.SampleData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnalysisRangeSliceTest {
    @Test
    fun series_dates_length_follows_range_key() {
        val bundle = SampleData.buildSampleBundle()
        val seven = Analysis.analyze(bundle, "7")
        val ninety = Analysis.analyze(bundle, "90")
        val dates7 = seven.getJSONObject("series").getJSONArray("dates")
        val dates90 = ninety.getJSONObject("series").getJSONArray("dates")
        assertEquals(7, dates7.length())
        // Sample has SAMPLE_DAYS (70) < 90, so 90-range uses full history.
        assertEquals(SampleData.SAMPLE_DAYS, dates90.length())
        assertTrue(dates90.length() > dates7.length())
        assertEquals(
            dates90.getString(dates90.length() - 1),
            dates7.getString(dates7.length() - 1),
        )
        assertTrue(dates7.getString(0) != dates90.getString(0))
    }
}
