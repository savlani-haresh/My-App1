package com.apppulse.monitor.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

data class AppTrafficSummary(
    val uid: Int,
    val packageName: String,
    val appName: String,
    val totalTx: Long,
    val totalRx: Long,
    val totalCalls: Int,
    val backgroundCalls: Int
)

data class DomainBreakdown(
    val hostname: String,
    val callCount: Int,
    val backgroundCount: Int,
    val totalBytes: Long,
    val lastSeenMs: Long
)

data class PermissionSummaryRow(
    val uid: Int,
    val packageName: String,
    val appName: String,
    val opCode: Int,
    val timestampMs: Long,
    val durationMs: Long,
    val isBackground: Boolean
)

@Dao
interface MonitoredAppDao {
    @Query("SELECT * FROM monitored_apps ORDER BY isSelected DESC, appName ASC")
    fun observeAllApps(): Flow<List<MonitoredAppEntity>>

    @Query("SELECT * FROM monitored_apps WHERE isSelected = 1")
    suspend fun getSelectedApps(): List<MonitoredAppEntity>

    @Query("SELECT * FROM monitored_apps WHERE isSelected = 1")
    fun observeSelectedApps(): Flow<List<MonitoredAppEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertApps(apps: List<MonitoredAppEntity>)

    @Query("UPDATE monitored_apps SET isSelected = :selected WHERE uid = :uid")
    suspend fun setAppSelected(uid: Int, selected: Boolean)

    @Query("SELECT * FROM monitored_apps WHERE uid = :uid LIMIT 1")
    suspend fun getByUid(uid: Int): MonitoredAppEntity?
}

@Dao
interface DomainDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(domain: DomainEntity): Long

    @Query("SELECT domainId FROM domains WHERE hostname = :hostname LIMIT 1")
    suspend fun getIdByHostname(hostname: String): Long?

    @Transaction
    suspend fun getOrCreateDomainId(hostname: String): Long {
        val existing = getIdByHostname(hostname)
        if (existing != null) return existing
        val inserted = insertIgnore(DomainEntity(hostname = hostname))
        return if (inserted != -1L) inserted else (getIdByHostname(hostname) ?: 1L)
    }
}

@Dao
interface NetworkEventDao {
    @Insert
    suspend fun insertAll(events: List<NetworkEventEntity>)

    @Query(
        """
        SELECT m.uid, m.packageName, m.appName,
               COALESCE(SUM(n.bytesTx), 0) AS totalTx,
               COALESCE(SUM(n.bytesRx), 0) AS totalRx,
               COUNT(n.id) AS totalCalls,
               COALESCE(SUM(CASE WHEN n.isBackground = 1 THEN 1 ELSE 0 END), 0) AS backgroundCalls
        FROM monitored_apps m
        LEFT JOIN network_events n ON m.uid = n.uid AND n.timestampMs >= :sinceMs
        WHERE m.isSelected = 1
        GROUP BY m.uid
        ORDER BY totalCalls DESC, (totalTx + totalRx) DESC
        """
    )
    fun observeAppTrafficSummary(sinceMs: Long): Flow<List<AppTrafficSummary>>

    @Query(
        """
        SELECT d.hostname,
               COUNT(n.id) AS callCount,
               SUM(CASE WHEN n.isBackground = 1 THEN 1 ELSE 0 END) AS backgroundCount,
               SUM(n.bytesTx + n.bytesRx) AS totalBytes,
               MAX(n.timestampMs) AS lastSeenMs
        FROM network_events n
        INNER JOIN domains d ON n.domainId = d.domainId
        WHERE n.uid = :uid AND n.timestampMs >= :sinceMs
        GROUP BY d.domainId
        ORDER BY callCount DESC
        LIMIT 50
        """
    )
    suspend fun getTopDomainsForApp(uid: Int, sinceMs: Long): List<DomainBreakdown>

    @Query("SELECT * FROM network_events WHERE timestampMs BETWEEN :startMs AND :endMs")
    suspend fun getEventsInRange(startMs: Long, endMs: Long): List<NetworkEventEntity>

    @Query("SELECT * FROM network_events WHERE timestampMs >= :sinceMs ORDER BY timestampMs DESC LIMIT :limit")
    suspend fun getRecentEvents(sinceMs: Long, limit: Int = 500): List<NetworkEventEntity>

    @Query("DELETE FROM network_events WHERE timestampMs < :cutoffMs")
    suspend fun deleteOlderThan(cutoffMs: Long): Int
}

@Dao
interface PermissionEventDao {
    @Insert
    suspend fun insertAll(events: List<PermissionEventEntity>)

    @Query(
        """
        SELECT p.uid, COALESCE(m.packageName, 'uid:' || p.uid) AS packageName,
               COALESCE(m.appName, 'App #' || p.uid) AS appName,
               p.opCode, p.timestampMs, p.durationMs, p.isBackground
        FROM permission_events p
        LEFT JOIN monitored_apps m ON p.uid = m.uid
        WHERE p.timestampMs >= :sinceMs
        ORDER BY p.timestampMs DESC
        LIMIT :limit
        """
    )
    fun observeRecentPermissions(sinceMs: Long, limit: Int = 150): Flow<List<PermissionSummaryRow>>

    @Query("SELECT * FROM permission_events WHERE timestampMs BETWEEN :startMs AND :endMs")
    suspend fun getEventsInRange(startMs: Long, endMs: Long): List<PermissionEventEntity>

    @Query("DELETE FROM permission_events WHERE timestampMs < :cutoffMs")
    suspend fun deleteOlderThan(cutoffMs: Long): Int
}

@Dao
interface SystemMetricDao {
    @Insert
    suspend fun insertAll(metrics: List<SystemMetricEntity>)

    @Query("SELECT * FROM system_metrics ORDER BY timestampMs DESC LIMIT 1")
    fun observeLatestMetric(): Flow<SystemMetricEntity?>

    @Query("SELECT * FROM system_metrics WHERE timestampMs >= :sinceMs ORDER BY timestampMs ASC")
    fun observeMetricsSince(sinceMs: Long): Flow<List<SystemMetricEntity>>

    @Query("SELECT * FROM system_metrics WHERE timestampMs >= :sinceMs ORDER BY timestampMs ASC")
    suspend fun getMetricsSince(sinceMs: Long): List<SystemMetricEntity>

    @Query("DELETE FROM system_metrics WHERE timestampMs < :cutoffMs")
    suspend fun deleteOlderThan(cutoffMs: Long): Int
}

@Dao
interface HourlyRollupDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rollups: List<HourlyRollupEntity>)

    @Query("SELECT * FROM hourly_rollups WHERE hourEpoch >= :sinceHour ORDER BY hourEpoch DESC")
    suspend fun getRollupsSince(sinceHour: Long): List<HourlyRollupEntity>
}
