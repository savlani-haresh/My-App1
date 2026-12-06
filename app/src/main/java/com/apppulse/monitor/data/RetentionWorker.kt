package com.apppulse.monitor.data

import android.content.Context
import androidx.room.withTransaction
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Periodically rolls up raw events older than 7 days into HourlyRollupEntity
 * and prunes raw rows older than [retentionDays] to keep SQLite footprint minimal.
 */
class RetentionWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val db = AppDatabase.getInstance(applicationContext)
        val prefs = MonitorPrefs(applicationContext)
        val now = System.currentTimeMillis()
        val rollupCutoff = now - TimeUnit.DAYS.toMillis(7)
        val deleteCutoff = now - TimeUnit.DAYS.toMillis(prefs.retentionDays.toLong())

        db.withTransaction {
            val oldNet = db.networkEventDao().getEventsInRange(0L, rollupCutoff)
            val oldPerm = db.permissionEventDao().getEventsInRange(0L, rollupCutoff)
            val oldMetrics = db.systemMetricDao().getMetricsSince(0L).filter { it.timestampMs < rollupCutoff }

            if (oldNet.isNotEmpty() || oldPerm.isNotEmpty()) {
                val metricByHour = oldMetrics.groupBy { it.timestampMs / HOUR_MS }
                val netByHourUid = oldNet.groupBy { (it.timestampMs / HOUR_MS) to it.uid }
                val permByHourUid = oldPerm.groupBy { (it.timestampMs / HOUR_MS) to it.uid }

                val keys = (netByHourUid.keys + permByHourUid.keys).distinct()
                val rollups = keys.map { (hour, uid) ->
                    val nets = netByHourUid[hour to uid].orEmpty()
                    val perms = permByHourUid[hour to uid].orEmpty()
                    val metrics = metricByHour[hour].orEmpty()
                    val avgTemp = if (metrics.isNotEmpty()) {
                        metrics.map { it.batteryTempC }.average().toFloat()
                    } else 0f
                    val maxSlowdown = metrics.maxOfOrNull { it.slowdownScore } ?: 0

                    HourlyRollupEntity(
                        uid = uid,
                        hourEpoch = hour,
                        totalTxBytes = nets.sumOf { it.bytesTx },
                        totalRxBytes = nets.sumOf { it.bytesRx },
                        apiCallCount = nets.size,
                        backgroundApiCount = nets.count { it.isBackground },
                        permAccessCount = perms.size,
                        avgTempC = avgTemp,
                        maxSlowdownScore = maxSlowdown
                    )
                }
                if (rollups.isNotEmpty()) {
                    db.hourlyRollupDao().upsertAll(rollups)
                }
            }

            db.networkEventDao().deleteOlderThan(deleteCutoff)
            db.permissionEventDao().deleteOlderThan(deleteCutoff)
            db.systemMetricDao().deleteOlderThan(deleteCutoff)
        }

        // Checkpoint WAL to reclaim space
        db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").close()
        return Result.success()
    }

    companion object {
        private const val HOUR_MS = 3_600_000L
        private const val WORK_NAME = "apppulse_retention_rollup"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<RetentionWorker>(24, TimeUnit.HOURS)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
