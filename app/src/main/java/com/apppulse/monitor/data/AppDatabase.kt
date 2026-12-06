package com.apppulse.monitor.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        MonitoredAppEntity::class,
        DomainEntity::class,
        NetworkEventEntity::class,
        PermissionEventEntity::class,
        SystemMetricEntity::class,
        HourlyRollupEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun monitoredAppDao(): MonitoredAppDao
    abstract fun domainDao(): DomainDao
    abstract fun networkEventDao(): NetworkEventDao
    abstract fun permissionEventDao(): PermissionEventDao
    abstract fun systemMetricDao(): SystemMetricDao
    abstract fun hourlyRollupDao(): HourlyRollupDao

    companion object {
        private const val DB_NAME = "apppulse_monitor.db"

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    DB_NAME
                )
                    .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                    .build()
                    .also { INSTANCE = it }
            }
        }

        fun getDatabaseSizeBytes(context: Context): Long {
            val dbFile = context.getDatabasePath(DB_NAME)
            val walFile = context.getDatabasePath("$DB_NAME-wal")
            return (if (dbFile.exists()) dbFile.length() else 0L) +
                (if (walFile.exists()) walFile.length() else 0L)
        }
    }
}
