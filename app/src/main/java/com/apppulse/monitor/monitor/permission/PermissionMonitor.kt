package com.apppulse.monitor.monitor.permission

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import com.apppulse.monitor.data.BufferedEventWriter
import com.apppulse.monitor.data.PermissionEventEntity
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Event-driven, zero-polling permission & background state monitor.
 * Uses AppOpsManager.startWatchingActive (API 30+) and caches foreground package
 * via UsageStatsManager for 2 seconds to keep CPU overhead near zero.
 */
class PermissionMonitor(
    private val context: Context,
    private val writer: BufferedEventWriter
) {
    private val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
    private val usageStats = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
    private val executor = Executors.newSingleThreadExecutor()

    private val activeStartTimes = ConcurrentHashMap<String, Long>()
    @Volatile
    private var selectedUids: Set<Int> = emptySet()

    @Volatile
    private var lastFgPackage: String? = null
    @Volatile
    private var lastFgCheckMs: Long = 0L

    private var activeListener: AppOpsManager.OnOpActiveChangedListener? = null

    fun updateSelectedUids(uids: Set<Int>) {
        selectedUids = uids
    }

    fun start() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && activeListener == null) {
            val listener = AppOpsManager.OnOpActiveChangedListener { op, uid, packageName, active ->
                val tracked = selectedUids
                if (tracked.isNotEmpty() && uid !in tracked) return@OnOpActiveChangedListener

                val opCode = PermissionOpMapper.toCode(op)
                if (opCode == 0) return@OnOpActiveChangedListener

                val now = System.currentTimeMillis()
                val key = "$uid:$opCode"
                val isBg = isPackageInBackground(packageName)

                if (active) {
                    activeStartTimes[key] = now
                    writer.enqueuePermission(
                        PermissionEventEntity(
                            uid = uid,
                            opCode = opCode,
                            timestampMs = now,
                            durationMs = 0L,
                            isBackground = isBg,
                            isActive = true
                        )
                    )
                } else {
                    val startMs = activeStartTimes.remove(key) ?: now
                    val duration = (now - startMs).coerceAtLeast(0L)
                    writer.enqueuePermission(
                        PermissionEventEntity(
                            uid = uid,
                            opCode = opCode,
                            timestampMs = now,
                            durationMs = duration,
                            isBackground = isBg,
                            isActive = false
                        )
                    )
                }
            }
            activeListener = listener
            try {
                appOps.startWatchingActive(
                    PermissionOpMapper.WATCHED_OP_STRINGS,
                    executor,
                    listener
                )
            } catch (_: SecurityException) {
                // Gracefully degrade if restricted on OEM ROMs without crashing
            }
        }
    }

    fun stop() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            activeListener?.let {
                try {
                    appOps.stopWatchingActive(it)
                } catch (_: Exception) {
                }
            }
            activeListener = null
        }
        activeStartTimes.clear()
    }

    /**
     * Checks whether [packageName] is currently in the background using UsageStatsManager,
     * cached for 2000ms to avoid repeated Binder IPC calls.
     */
    fun isPackageInBackground(packageName: String): Boolean {
        val fg = getForegroundPackageCached() ?: return false
        return fg != packageName
    }

    fun getForegroundPackageCached(): String? {
        val now = System.currentTimeMillis()
        if (now - lastFgCheckMs < 2_000L) {
            return lastFgPackage
        }
        val usm = usageStats ?: return lastFgPackage
        return try {
            val events = usm.queryEvents(now - 60_000L, now)
            val event = UsageEvents.Event()
            var latestPkg = lastFgPackage
            var latestTime = 0L
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED && event.timeStamp >= latestTime) {
                    latestTime = event.timeStamp
                    latestPkg = event.packageName
                }
            }
            lastFgPackage = latestPkg
            lastFgCheckMs = now
            latestPkg
        } catch (_: Exception) {
            lastFgPackage
        }
    }
}
