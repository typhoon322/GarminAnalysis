package com.garminanalysis.app.sync

import com.garminanalysis.app.Clock
import java.time.ZonedDateTime
import java.time.format.DateTimeParseException
import java.util.Random
import kotlin.math.max

/**
 * Garmin API rate gate: 15-minute floor + 429 backoff + HARD HALT (persisted).
 * Mirrors Python [app.rate_gate.RateGate] / guide Constraint B.
 */
class RateGate(
    private val store: GateStore,
    private val rng: Random = Random(),
) {
    class RateGateException(message: String) : Exception(message)

    data class GateDecision(
        val allowed: Boolean,
        val reason: String = "",
        val retryAfterSeconds: Int = 0,
        val hardHalt: Boolean = false,
        val hardHaltUntil: String? = null,
        val backoffIndex: Int? = null,
        val message: String = "",
    )

    companion object {
        const val MIN_INTERVAL_SECONDS = 15 * 60
        val BACKOFF_SECONDS = listOf(60, 120, 240, 480)
        const val SECOND_429_WINDOW_SECONDS = 10 * 60
        const val HARD_HALT_HOURS = 72
        const val JITTER_FRACTION = 0.20

        const val KV_LAST_API_CALL_AT = "rate.last_api_call_at"
        const val KV_429_COUNT = "rate.429_count_window"
        const val KV_429_WINDOW_START = "rate.429_window_start"
        const val KV_BACKOFF_UNTIL = "rate.backoff_until"
        const val KV_BACKOFF_INDEX = "rate.backoff_index"
        const val KV_HARD_HALT_UNTIL = "rate.hard_halt_until"

        fun parseIso(value: String?): ZonedDateTime? {
            if (value.isNullOrBlank()) return null
            return try {
                ZonedDateTime.parse(value.trim()).withZoneSameInstant(Clock.SHANGHAI)
            } catch (_: DateTimeParseException) {
                try {
                    java.time.OffsetDateTime.parse(value.trim()).atZoneSameInstant(Clock.SHANGHAI)
                } catch (_: DateTimeParseException) {
                    null
                }
            }
        }

        fun iso(moment: ZonedDateTime): String =
            moment.withZoneSameInstant(Clock.SHANGHAI).toOffsetDateTime().toString()
    }

    fun checkBeforeCall(now: ZonedDateTime = Clock.nowSh()): GateDecision {
        val haltUntil = parseIso(store.kvGet(KV_HARD_HALT_UNTIL))
        if (haltUntil != null && now.isBefore(haltUntil)) {
            val remaining = max(1, java.time.Duration.between(now, haltUntil).seconds).toInt()
            return GateDecision(
                allowed = false,
                reason = "hard_halt",
                retryAfterSeconds = remaining,
                hardHalt = true,
                hardHaltUntil = iso(haltUntil),
                message = "佳明 API 硬停止中（HARD HALT），需人工介入。解除时间约 ${iso(haltUntil)}。" +
                    "在此之前不要自动重试，否则可能触发账户锁定。",
            )
        }

        val backoffUntil = parseIso(store.kvGet(KV_BACKOFF_UNTIL))
        if (backoffUntil != null && now.isBefore(backoffUntil)) {
            val remaining = max(1, java.time.Duration.between(now, backoffUntil).seconds).toInt()
            val idx = store.kvGet(KV_BACKOFF_INDEX)?.toIntOrNull()
            return GateDecision(
                allowed = false,
                reason = "backoff_429",
                retryAfterSeconds = remaining,
                backoffIndex = idx,
                message = "处于 429 退避中，约 $remaining 秒后再试。",
            )
        }

        val last = parseIso(store.kvGet(KV_LAST_API_CALL_AT))
        if (last != null) {
            val elapsed = java.time.Duration.between(last, now).seconds
            if (elapsed < MIN_INTERVAL_SECONDS) {
                val remaining = max(1, MIN_INTERVAL_SECONDS - elapsed).toInt()
                return GateDecision(
                    allowed = false,
                    reason = "min_interval",
                    retryAfterSeconds = remaining,
                    message = "同步过于频繁。佳明 API 最小间隔 ${MIN_INTERVAL_SECONDS / 60} 分钟，" +
                        "请再等待约 ${max(1, (remaining + 59) / 60)} 分钟。",
                )
            }
        }
        return GateDecision(allowed = true, reason = "ok")
    }

    fun requireAllowed(now: ZonedDateTime = Clock.nowSh()): GateDecision {
        val decision = checkBeforeCall(now)
        if (!decision.allowed) {
            throw RateGateException(decision.message.ifBlank { decision.reason })
        }
        return decision
    }

    fun recordApiCall(
        now: ZonedDateTime = Clock.nowSh(),
        endpoint: String = "garmin",
        status: String = "called",
        httpStatus: Int? = null,
    ) {
        val stamp = iso(now)
        store.kvSet(KV_LAST_API_CALL_AT, stamp, stamp)
        store.appendSyncLog(
            endpoint = endpoint,
            status = status,
            httpStatus = httpStatus,
            rate429CountWindow = count429(),
            hardHaltUntil = store.kvGet(KV_HARD_HALT_UNTIL),
            at = stamp,
        )
    }

    fun recordSuccess(now: ZonedDateTime = Clock.nowSh(), endpoint: String = "garmin") {
        val stamp = iso(now)
        store.kvSet(KV_LAST_API_CALL_AT, stamp, stamp)
        store.kvDelete(KV_429_COUNT)
        store.kvDelete(KV_429_WINDOW_START)
        store.kvDelete(KV_BACKOFF_UNTIL)
        store.kvDelete(KV_BACKOFF_INDEX)
        store.appendSyncLog(
            endpoint = endpoint,
            status = "ok",
            httpStatus = 200,
            rate429CountWindow = 0,
            at = stamp,
        )
    }

    fun record429(
        now: ZonedDateTime = Clock.nowSh(),
        endpoint: String = "garmin",
        retryAfterHeader: Double? = null,
    ): GateDecision {
        val stamp = iso(now)
        var count = count429()
        val windowStart = parseIso(store.kvGet(KV_429_WINDOW_START))

        if (count >= 1 && windowStart != null) {
            val age = java.time.Duration.between(windowStart, now).seconds
            if (age <= SECOND_429_WINDOW_SECONDS) {
                val haltUntil = now.plusHours(HARD_HALT_HOURS.toLong())
                val haltIso = iso(haltUntil)
                store.kvSet(KV_HARD_HALT_UNTIL, haltIso, stamp)
                store.kvSet(KV_429_COUNT, (count + 1).toString(), stamp)
                store.kvDelete(KV_BACKOFF_UNTIL)
                store.appendSyncLog(
                    endpoint = endpoint,
                    status = "hard_halt",
                    httpStatus = 429,
                    detail = "second 429 within 10 minutes",
                    rate429CountWindow = count + 1,
                    hardHaltUntil = haltIso,
                    at = stamp,
                )
                return GateDecision(
                    allowed = false,
                    reason = "hard_halt",
                    retryAfterSeconds = HARD_HALT_HOURS * 3600,
                    hardHalt = true,
                    hardHaltUntil = haltIso,
                    message = "10 分钟内第二次 429：已 HARD HALT 72 小时。" +
                        "需人工介入，最早 ${iso(haltUntil)} 后再试。",
                )
            }
        }

        if (windowStart == null ||
            java.time.Duration.between(windowStart, now).seconds > SECOND_429_WINDOW_SECONDS
        ) {
            count = 0
            store.kvSet(KV_429_WINDOW_START, stamp, stamp)
        }

        val newCount = count + 1
        store.kvSet(KV_429_COUNT, newCount.toString(), stamp)
        val idx = (newCount - 1).coerceIn(0, BACKOFF_SECONDS.lastIndex)
        var base = BACKOFF_SECONDS[idx].toDouble()
        if (retryAfterHeader != null && retryAfterHeader > 0) {
            base = max(base, retryAfterHeader)
        }
        val delay = withJitter(base)
        val until = now.plusSeconds(delay.toLong())
        val untilIso = iso(until)
        store.kvSet(KV_BACKOFF_UNTIL, untilIso, stamp)
        store.kvSet(KV_BACKOFF_INDEX, idx.toString(), stamp)
        store.kvSet(KV_LAST_API_CALL_AT, stamp, stamp)
        store.appendSyncLog(
            endpoint = endpoint,
            status = "backoff_429",
            httpStatus = 429,
            detail = "backoff_index=$idx delay=${delay}s",
            rate429CountWindow = newCount,
            at = stamp,
        )
        return GateDecision(
            allowed = false,
            reason = "backoff_429",
            retryAfterSeconds = delay.toInt(),
            hardHalt = false,
            backoffIndex = idx,
            message = "收到 429，退避约 ${delay.toInt()} 秒（第 ${idx + 1}/${BACKOFF_SECONDS.size} 档）。",
        )
    }

    fun clearHardHalt(now: ZonedDateTime = Clock.nowSh()) {
        val stamp = iso(now)
        store.kvDelete(KV_HARD_HALT_UNTIL)
        store.kvDelete(KV_429_COUNT)
        store.kvDelete(KV_429_WINDOW_START)
        store.kvDelete(KV_BACKOFF_UNTIL)
        store.kvDelete(KV_BACKOFF_INDEX)
        store.appendSyncLog(
            endpoint = "gate",
            status = "hard_halt_cleared",
            detail = "manual clear",
            at = stamp,
        )
    }

    private fun count429(): Int = store.kvGet(KV_429_COUNT)?.toIntOrNull() ?: 0

    private fun withJitter(base: Double): Double =
        base * (1.0 + rng.nextDouble() * JITTER_FRACTION)
}
