package com.garminanalysis.app.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.time.ZonedDateTime
import java.util.Random

class RateGateTest {
    private lateinit var store: MemoryGateStore
    private lateinit var gate: RateGate

    @Before
    fun setUp() {
        store = MemoryGateStore()
        gate = RateGate(store, rng = Random(0))
    }

    private fun t(hour: Int = 12, minute: Int = 0, day: Int = 26): ZonedDateTime =
        ZonedDateTime.of(2026, 11, day, hour, minute, 0, 0, com.garminanalysis.app.Clock.SHANGHAI)

    @Test
    fun n2_blocks_second_api_call_within_15_minutes() {
        assertEquals(900, RateGate.MIN_INTERVAL_SECONDS)
        val t0 = t(12, 0)
        assertTrue(gate.checkBeforeCall(t0).allowed)
        gate.recordApiCall(t0, endpoint = "daily_summary")

        val blocked = gate.checkBeforeCall(t0.plusSeconds(899))
        assertFalse(blocked.allowed)
        assertEquals("min_interval", blocked.reason)
        assertEquals(1, blocked.retryAfterSeconds)

        assertTrue(gate.checkBeforeCall(t0.plusSeconds(900)).allowed)
    }

    @Test
    fun n2_persists_across_new_gate_instance() {
        val t0 = t(12, 0)
        RateGate(store, rng = Random(0)).recordApiCall(t0, endpoint = "hrv")
        val blocked = RateGate(store, rng = Random(0)).checkBeforeCall(t0.plusMinutes(5))
        assertFalse(blocked.allowed)
        assertEquals("min_interval", blocked.reason)
        assertEquals(10 * 60, blocked.retryAfterSeconds)
    }

    @Test
    fun n3_first_429_schedules_backoff() {
        assertEquals(listOf(60, 120, 240, 480), RateGate.BACKOFF_SECONDS)
        val t0 = t(12, 0)
        gate.recordApiCall(t0, endpoint = "sleep")
        val decision = gate.record429(t0.plusSeconds(1), endpoint = "sleep")
        assertFalse(decision.allowed)
        assertEquals("backoff_429", decision.reason)
        assertFalse(decision.hardHalt)
        assertEquals(0, decision.backoffIndex)
        assertTrue(decision.retryAfterSeconds in 60..72)
    }

    @Test
    fun n3_second_429_within_10_minutes_writes_hard_halt_72h() {
        val t0 = t(12, 0)
        assertFalse(gate.record429(t0, endpoint = "activities").hardHalt)

        val t1 = t0.plusMinutes(5)
        val second = gate.record429(t1, endpoint = "activities")
        assertTrue(second.hardHalt)
        assertEquals("hard_halt", second.reason)
        assertEquals(
            t1.plusHours(72).toEpochSecond(),
            RateGate.parseIso(second.hardHaltUntil)!!.toEpochSecond(),
        )

        val restarted = RateGate(store, rng = Random(0))
        val blocked = restarted.checkBeforeCall(t1.plusHours(1))
        assertFalse(blocked.allowed)
        assertEquals("hard_halt", blocked.reason)
        assertTrue(blocked.hardHalt)

        try {
            restarted.requireAllowed(t1.plusHours(1))
            fail("expected RateGateException")
        } catch (e: RateGate.RateGateException) {
            assertTrue(e.message!!.contains("硬停止") || e.message!!.contains("HARD") || e.message!!.contains("人工"))
        }
        assertEquals(
            t1.plusHours(72).toEpochSecond(),
            RateGate.parseIso(store.get(RateGate.KV_HARD_HALT_UNTIL))!!.toEpochSecond(),
        )
    }

    @Test
    fun n3_second_429_outside_window_is_fresh_first_backoff() {
        val t0 = t(12, 0)
        gate.record429(t0, endpoint = "hrv")
        val again = gate.record429(t0.plusMinutes(11), endpoint = "hrv")
        assertFalse(again.hardHalt)
        assertEquals("backoff_429", again.reason)
        assertEquals(0, again.backoffIndex)
    }

    @Test
    fun success_clears_429_window_count() {
        val t0 = t(12, 0)
        gate.record429(t0, endpoint = "steps")
        gate.recordSuccess(t0.plusMinutes(16), endpoint = "steps")
        val again = gate.record429(t0.plusMinutes(17), endpoint = "steps")
        assertFalse(again.hardHalt)
        assertEquals(0, again.backoffIndex)
    }
}
