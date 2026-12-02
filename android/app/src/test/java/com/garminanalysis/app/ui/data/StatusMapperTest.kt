package com.garminanalysis.app.ui.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusMapperTest {
    @Test
    fun green_when_no_flags() {
        val status = StatusMapper.fromFlagIds(emptySet(), flagCount = 0)
        assertEquals(StatusLevel.GREEN, status.level)
        assertEquals("今天状态不错", status.headline)
        assertTrue(status.action.contains("计划"))
    }

    @Test
    fun red_on_recovery_needed() {
        val status = StatusMapper.fromFlagIds(setOf("recovery_needed"))
        assertEquals(StatusLevel.RED, status.level)
        assertEquals("今天宜减量", status.headline)
    }

    @Test
    fun yellow_on_short_sleep() {
        val status = StatusMapper.fromFlagIds(setOf("sleep_short"))
        assertEquals(StatusLevel.YELLOW, status.level)
        assertEquals("昨晚睡得不够", status.headline)
    }

    @Test
    fun metrics_prefer_p0_recovery_fields() {
        val report = JSONObject()
            .put(
                "summary",
                JSONObject()
                    .put("sleep_score", 82)
                    .put("sleep_last_hours", 7.5)
                    .put("hrv_last", 54)
                    .put("hrv_band_low", 48)
                    .put("hrv_band_high", 66)
                    .put("body_battery", 71)
                    .put("stress_7d", 33)
                    .put("acute_load", 120)
                    .put("tsb", 8),
            )
            .put("series", JSONObject())
        val metrics = StatusMapper.metrics(report)
        assertEquals("82", metrics.sleep)
        assertEquals("54", metrics.hrv)
        assertEquals("71", metrics.bodyBattery)
        assertEquals("33", metrics.stress)
        assertEquals("120", metrics.load)
        assertEquals("8", metrics.tsb)
        assertEquals(StatusLevel.GREEN, metrics.hrvTone)
        assertEquals(StatusLevel.GREEN, metrics.batteryTone)
        assertEquals(StatusLevel.GREEN, metrics.stressTone)
        assertEquals(4, metrics.cards.size)
        assertTrue(metrics.cards[0].title == "睡眠")
        assertTrue(metrics.cards.none { it.title.contains("HRV") || it.title.contains("TSB") })
        assertTrue(metrics.cards[0].detail.contains("评分"))
    }

    @Test
    fun metrics_hrv_below_band_is_yellow() {
        val report = JSONObject()
            .put(
                "summary",
                JSONObject()
                    .put("hrv_last", 40)
                    .put("hrv_band_low", 48)
                    .put("hrv_band_high", 66)
                    .put("body_battery", 20)
                    .put("stress_7d", 60),
            )
        val metrics = StatusMapper.metrics(report)
        assertEquals(StatusLevel.YELLOW, metrics.hrvTone)
        assertEquals(StatusLevel.RED, metrics.batteryTone)
        assertEquals(StatusLevel.YELLOW, metrics.stressTone)
        assertTrue(metrics.hrv.contains("40"))
        assertEquals("恢复", metrics.cards[1].title)
        assertTrue(metrics.cards[1].verdict.contains("不足") || metrics.cards[1].verdict.contains("缓"))
    }

    @Test
    fun metrics_fall_back_to_series_for_p0() {
        val report = JSONObject()
            .put("summary", JSONObject())
            .put(
                "series",
                JSONObject()
                    .put("sleep_score", JSONArray().put(JSONObject.NULL).put(79))
                    .put("body_battery", JSONArray().put(55).put(62))
                    .put("stress", JSONArray().put(40).put(28))
                    .put("hrv", JSONArray().put(50).put(52))
                    .put("hrv_low", JSONArray().put(45).put(45))
                    .put("hrv_high", JSONArray().put(65).put(65)),
            )
        val metrics = StatusMapper.metrics(report)
        assertEquals("79", metrics.sleep)
        assertEquals("62", metrics.bodyBattery)
        assertEquals("28", metrics.stress)
        assertEquals("52", metrics.hrv)
    }
}
