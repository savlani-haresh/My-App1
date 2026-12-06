package com.apppulse.monitor.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Represents an installed application selected (or available) for monitoring.
 * Storing UID as primary key avoids repeating package name strings in every event row.
 */
@Entity(tableName = "monitored_apps")
data class MonitoredAppEntity(
    @PrimaryKey val uid: Int,
    val packageName: String,
    val appName: String,
    val isSelected: Boolean = false,
    val isSystemApp: Boolean = false
)

/**
 * Interned domain/hostname table to keep network event storage compact.
 */
@Entity(
    tableName = "domains",
    indices = [Index(value = ["hostname"], unique = true)]
)
data class DomainEntity(
    @PrimaryKey(autoGenerate = true) val domainId: Long = 0,
    val hostname: String
)

/**
 * Compact network & API call event.
 * Protocol codes: 6 = TCP, 17 = UDP, 0 = OTHER/STATS
 */
@Entity(
    tableName = "network_events",
    indices = [
        Index(value = ["timestampMs"]),
        Index(value = ["uid", "timestampMs"]),
        Index(value = ["domainId"])
    ],
    foreignKeys = [
        ForeignKey(
            entity = DomainEntity::class,
            parentColumns = ["domainId"],
            childColumns = ["domainId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class NetworkEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uid: Int,
    val domainId: Long,
    val timestampMs: Long,
    val bytesTx: Long,
    val bytesRx: Long,
    val protocol: Int,
    val port: Int,
    val isBackground: Boolean,
    val apiHint: String? = null // Short method/path for HTTP or "TLS-SNI"/"DNS"
)

/**
 * Permission / sensor access event captured via AppOpsManager & UsageStats.
 * opCode maps to compact integer constants in PermissionOpMapper.
 */
@Entity(
    tableName = "permission_events",
    indices = [
        Index(value = ["timestampMs"]),
        Index(value = ["uid", "timestampMs"])
    ]
)
data class PermissionEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uid: Int,
    val opCode: Int,
    val timestampMs: Long,
    val durationMs: Long = 0,
    val isBackground: Boolean,
    val isActive: Boolean
)

/**
 * Periodic lightweight snapshot of device temperature, thermal throttling, RAM pressure, and slowdowns.
 */
@Entity(
    tableName = "system_metrics",
    indices = [Index(value = ["timestampMs"])]
)
data class SystemMetricEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampMs: Long,
    val batteryTempC: Float,
    val thermalStatus: Int,      // PowerManager.THERMAL_STATUS_*
    val thermalHeadroom: Float,  // -1f if unsupported
    val ramUsedPct: Int,
    val currentMa: Int,          // Negative = discharging, Positive = charging
    val slowdownScore: Int       // 0..100 composite slowdown index
)

/**
 * Compressed hourly rollup for long-term historical analysis with minimal disk footprint.
 */
@Entity(
    tableName = "hourly_rollups",
    indices = [Index(value = ["hourEpoch", "uid"], unique = true)]
)
data class HourlyRollupEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uid: Int,
    val hourEpoch: Long,
    val totalTxBytes: Long,
    val totalRxBytes: Long,
    val apiCallCount: Int,
    val backgroundApiCount: Int,
    val permAccessCount: Int,
    val avgTempC: Float,
    val maxSlowdownScore: Int
)
