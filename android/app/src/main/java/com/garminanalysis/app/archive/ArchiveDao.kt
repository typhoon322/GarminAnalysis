package com.garminanalysis.app.archive

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface ArchiveDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertKv(row: KvEntity)

    @Query("SELECT value FROM kv WHERE `key` = :key LIMIT 1")
    fun getKv(key: String): String?

    @Query("DELETE FROM kv WHERE `key` = :key")
    fun deleteKv(key: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertMeta(row: MetaEntity)

    @Query("SELECT value FROM meta WHERE `key` = :key LIMIT 1")
    fun getMeta(key: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertDaily(row: DailySummaryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertDailyList(rows: List<DailySummaryEntity>)

    @Query("SELECT * FROM daily_summary ORDER BY date ASC")
    fun allDaily(): List<DailySummaryEntity>

    @Query("SELECT * FROM daily_summary WHERE date BETWEEN :start AND :end ORDER BY date ASC")
    fun dailyBetween(start: String, end: String): List<DailySummaryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertSleep(row: SleepEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertSleepList(rows: List<SleepEntity>)

    @Query("SELECT * FROM sleep ORDER BY date ASC")
    fun allSleep(): List<SleepEntity>

    @Query("SELECT * FROM sleep WHERE date BETWEEN :start AND :end ORDER BY date ASC")
    fun sleepBetween(start: String, end: String): List<SleepEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertHrv(row: HrvEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertHrvList(rows: List<HrvEntity>)

    @Query("SELECT * FROM hrv ORDER BY date ASC")
    fun allHrv(): List<HrvEntity>

    @Query("SELECT * FROM hrv WHERE date BETWEEN :start AND :end ORDER BY date ASC")
    fun hrvBetween(start: String, end: String): List<HrvEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertActivity(row: ActivityEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertActivities(rows: List<ActivityEntity>)

    @Query("SELECT * FROM activities WHERE activity_id = :id LIMIT 1")
    fun getActivity(id: String): ActivityEntity?

    @Query("SELECT * FROM activities ORDER BY date ASC, start_time ASC")
    fun allActivities(): List<ActivityEntity>

    @Query("SELECT * FROM activities WHERE date BETWEEN :start AND :end ORDER BY date ASC")
    fun activitiesBetween(start: String, end: String): List<ActivityEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertActivityDetails(row: ActivityDetailsEntity)

    @Insert
    fun insertSyncLog(row: SyncLogEntity): Long

    @Query("SELECT COUNT(*) FROM daily_summary")
    fun countDaily(): Int

    @Query("SELECT COUNT(*) FROM sleep")
    fun countSleep(): Int

    @Query("SELECT COUNT(*) FROM hrv")
    fun countHrv(): Int

    @Query("SELECT COUNT(*) FROM activities")
    fun countActivities(): Int

    @Query("SELECT MIN(date) FROM daily_summary")
    fun minDailyDate(): String?

    @Query("SELECT MAX(date) FROM daily_summary")
    fun maxDailyDate(): String?

    @Query("SELECT MIN(date) FROM sleep")
    fun minSleepDate(): String?

    @Query("SELECT MAX(date) FROM sleep")
    fun maxSleepDate(): String?

    @Query("SELECT MIN(date) FROM hrv")
    fun minHrvDate(): String?

    @Query("SELECT MAX(date) FROM hrv")
    fun maxHrvDate(): String?

    @Query("SELECT MIN(date) FROM activities")
    fun minActivityDate(): String?

    @Query("SELECT MAX(date) FROM activities")
    fun maxActivityDate(): String?

    @Query(
        """
        SELECT MAX(u) FROM (
          SELECT MAX(updated_at) AS u FROM daily_summary
          UNION ALL SELECT MAX(updated_at) FROM sleep
          UNION ALL SELECT MAX(updated_at) FROM hrv
          UNION ALL SELECT MAX(updated_at) FROM activities
        )
        """,
    )
    fun maxUpdatedAt(): String?

    @Query("SELECT * FROM sync_log ORDER BY id DESC LIMIT 1")
    fun latestSyncLog(): SyncLogEntity?
}
