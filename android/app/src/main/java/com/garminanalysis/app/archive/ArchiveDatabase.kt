package com.garminanalysis.app.archive

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import java.io.File

@Database(
    entities = [
        MetaEntity::class,
        KvEntity::class,
        DailySummaryEntity::class,
        SleepEntity::class,
        HrvEntity::class,
        ActivityEntity::class,
        ActivityDetailsEntity::class,
        SyncLogEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class ArchiveDatabase : RoomDatabase() {
    abstract fun dao(): ArchiveDao

    companion object {
        const val SCHEMA_VERSION = 2
        const val DB_NAME = "archive.sqlite3"

        @Volatile
        private var instance: ArchiveDatabase? = null

        fun get(context: Context): ArchiveDatabase {
            return instance ?: synchronized(this) {
                instance ?: build(context.applicationContext).also { instance = it }
            }
        }

        fun build(context: Context, name: String = DB_NAME): ArchiveDatabase {
            val file = File(context.filesDir, name)
            return Room.databaseBuilder(context, ArchiveDatabase::class.java, file.absolutePath)
                .fallbackToDestructiveMigration()
                .allowMainThreadQueries()
                .build()
        }

        fun buildInMemory(context: Context): ArchiveDatabase =
            Room.inMemoryDatabaseBuilder(context, ArchiveDatabase::class.java)
                .allowMainThreadQueries()
                .build()
    }
}
