package com.garminanalysis.app.ui.data

import org.junit.Assert.assertEquals
import org.junit.Test

class StatusMapperTest {
    @Test
    fun green_when_no_flags() {
        val status = StatusMapper.fromFlagIds(emptySet(), flagCount = 0)
        assertEquals(StatusLevel.GREEN, status.level)
        assertEquals("恢复良好，可按计划练", status.headline)
    }

    @Test
    fun red_on_recovery_needed() {
        val status = StatusMapper.fromFlagIds(setOf("recovery_needed"))
        assertEquals(StatusLevel.RED, status.level)
        assertEquals("偏累，今天宜减量", status.headline)
    }

    @Test
    fun yellow_on_short_sleep() {
        val status = StatusMapper.fromFlagIds(setOf("sleep_short"))
        assertEquals(StatusLevel.YELLOW, status.level)
    }
}
