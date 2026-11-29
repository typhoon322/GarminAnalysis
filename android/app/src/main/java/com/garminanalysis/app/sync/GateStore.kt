package com.garminanalysis.app.sync

/** Persistent key-value + sync_log append used by [RateGate]. */
interface GateStore {
    fun kvGet(key: String): String?
    fun kvSet(key: String, value: String, at: String)
    fun kvDelete(key: String)
    fun appendSyncLog(
        endpoint: String,
        status: String,
        httpStatus: Int? = null,
        detail: String? = null,
        rate429CountWindow: Int = 0,
        hardHaltUntil: String? = null,
        at: String,
    )
}

/** In-memory store for JVM unit tests. */
class MemoryGateStore : GateStore {
    private val kv = linkedMapOf<String, String>()
    val logs = mutableListOf<Map<String, Any?>>()

    override fun kvGet(key: String): String? = kv[key]

    override fun kvSet(key: String, value: String, at: String) {
        kv[key] = value
    }

    override fun kvDelete(key: String) {
        kv.remove(key)
    }

    fun get(key: String): String? = kvGet(key)

    override fun appendSyncLog(
        endpoint: String,
        status: String,
        httpStatus: Int?,
        detail: String?,
        rate429CountWindow: Int,
        hardHaltUntil: String?,
        at: String,
    ) {
        logs.add(
            mapOf(
                "endpoint" to endpoint,
                "status" to status,
                "http_status" to httpStatus,
                "detail" to detail,
                "rate_429_count_window" to rate429CountWindow,
                "hard_halt_until" to hardHaltUntil,
                "created_at" to at,
            ),
        )
    }
}
