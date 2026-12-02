package com.garminanalysis.app.archive

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "meta")
data class MetaEntity(
    @PrimaryKey val key: String,
    val value: String,
)

@Entity(tableName = "kv")
data class KvEntity(
    @PrimaryKey val key: String,
    val value: String,
    @ColumnInfo(name = "updated_at") val updatedAt: String,
)

@Entity(tableName = "daily_summary")
data class DailySummaryEntity(
    @PrimaryKey val date: String,
    val steps: Double? = null,
    @ColumnInfo(name = "resting_hr") val restingHr: Double? = null,
    @ColumnInfo(name = "stress_avg") val stressAvg: Double? = null,
    @ColumnInfo(name = "body_battery_high") val bodyBatteryHigh: Double? = null,
    @ColumnInfo(name = "body_battery_low") val bodyBatteryLow: Double? = null,
    @ColumnInfo(name = "body_battery") val bodyBattery: Double? = null,
    val calories: Double? = null,
    @ColumnInfo(name = "raw_json") val rawJson: String? = null,
    @ColumnInfo(name = "updated_at") val updatedAt: String,
)

@Entity(tableName = "sleep")
data class SleepEntity(
    @PrimaryKey val date: String,
    @ColumnInfo(name = "sleep_score") val sleepScore: Double? = null,
    @ColumnInfo(name = "deep_s") val deepS: Double? = null,
    @ColumnInfo(name = "light_s") val lightS: Double? = null,
    @ColumnInfo(name = "rem_s") val remS: Double? = null,
    @ColumnInfo(name = "awake_s") val awakeS: Double? = null,
    @ColumnInfo(name = "sleep_seconds") val sleepSeconds: Double? = null,
    @ColumnInfo(name = "overnight_hrv") val overnightHrv: Double? = null,
    @ColumnInfo(name = "raw_json") val rawJson: String? = null,
    @ColumnInfo(name = "updated_at") val updatedAt: String,
)

@Entity(tableName = "hrv")
data class HrvEntity(
    @PrimaryKey val date: String,
    @ColumnInfo(name = "last_night_avg") val lastNightAvg: Double? = null,
    @ColumnInfo(name = "weekly_avg") val weeklyAvg: Double? = null,
    val status: String? = null,
    @ColumnInfo(name = "baseline_low") val baselineLow: Double? = null,
    @ColumnInfo(name = "baseline_high") val baselineHigh: Double? = null,
    @ColumnInfo(name = "raw_json") val rawJson: String? = null,
    @ColumnInfo(name = "updated_at") val updatedAt: String,
)

@Entity(
    tableName = "activities",
    indices = [Index(value = ["date"])],
)
data class ActivityEntity(
    @PrimaryKey @ColumnInfo(name = "activity_id") val activityId: String,
    @ColumnInfo(name = "start_time") val startTime: String? = null,
    val date: String? = null,
    val sport: String? = null,
    val name: String? = null,
    val duration: Double? = null,
    val distance: Double? = null,
    @ColumnInfo(name = "avg_hr") val avgHr: Double? = null,
    @ColumnInfo(name = "training_load") val trainingLoad: Double? = null,
    @ColumnInfo(name = "raw_json") val rawJson: String? = null,
    @ColumnInfo(name = "updated_at") val updatedAt: String,
)

@Entity(
    tableName = "activity_details",
    foreignKeys = [
        ForeignKey(
            entity = ActivityEntity::class,
            parentColumns = ["activity_id"],
            childColumns = ["activity_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ActivityDetailsEntity(
    @PrimaryKey @ColumnInfo(name = "activity_id") val activityId: String,
    @ColumnInfo(name = "splits_json") val splitsJson: String? = null,
    @ColumnInfo(name = "hr_zones_json") val hrZonesJson: String? = null,
    @ColumnInfo(name = "power_json") val powerJson: String? = null,
    @ColumnInfo(name = "raw_json") val rawJson: String? = null,
    @ColumnInfo(name = "updated_at") val updatedAt: String,
)

@Entity(
    tableName = "sync_log",
    indices = [Index(value = ["created_at"])],
)
data class SyncLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val endpoint: String,
    @ColumnInfo(name = "last_synced_date") val lastSyncedDate: String? = null,
    val status: String? = null,
    @ColumnInfo(name = "http_status") val httpStatus: Int? = null,
    val detail: String? = null,
    @ColumnInfo(name = "rate_429_count_window") val rate429CountWindow: Int? = 0,
    @ColumnInfo(name = "hard_halt_until") val hardHaltUntil: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: String,
)
