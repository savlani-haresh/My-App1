package com.apppulse.monitor.monitor

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.apppulse.monitor.MainActivity
import com.apppulse.monitor.R
import com.apppulse.monitor.data.AppDatabase
import com.apppulse.monitor.data.BufferedEventWriter
import com.apppulse.monitor.data.MonitorPrefs
import com.apppulse.monitor.data.PendingNetworkEvent
import com.apppulse.monitor.monitor.permission.PermissionMonitor
import com.apppulse.monitor.monitor.system.SystemHealthMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Low-load ForegroundService coordinating:
 * 1) Event-driven Permission & Background Activity Monitor
 * 2) Periodic Thermal, Slowdown & RAM Health Sampler
 * 3) NetworkStatsManager UID delta fallback when VPN mode is off
 */
class PulseMonitorService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var samplerJob: Job? = null

    private lateinit var db: AppDatabase
    private lateinit var prefs: MonitorPrefs
    private lateinit var writer: BufferedEventWriter
    private lateinit var permissionMonitor: PermissionMonitor
    private lateinit var healthMonitor: SystemHealthMonitor
    private var networkStatsManager: NetworkStatsManager? = null

    private val lastUidBytes = ConcurrentHashMap<Int, Pair<Long, Long>>()

    override fun onCreate() {
        super.onCreate()
        db = AppDatabase.getInstance(applicationContext)
        prefs = MonitorPrefs(applicationContext)
        writer = BufferedEventWriter(db).apply { start() }
        permissionMonitor = PermissionMonitor(applicationContext, writer)
        healthMonitor = SystemHealthMonitor(applicationContext, writer)
        networkStatsManager = getSystemService(Context.NETWORK_STATS_SERVICE) as? NetworkStatsManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopMonitoring()
            stopSelf()
            return START_NOT_STICKY
        }

        startForeground(NOTIFICATION_ID, buildNotification())
        startMonitoring()
        return START_STICKY
    }

    private fun startMonitoring() {
        _isRunning.value = true
        prefs.monitoringActive = true
        permissionMonitor.start()
        healthMonitor.start()

        samplerJob?.cancel()
        samplerJob = scope.launch {
            while (isActive) {
                val selected = db.monitoredAppDao().getSelectedApps()
                permissionMonitor.updateSelectedUids(selected.map { it.uid }.toSet())

                healthMonitor.sampleAndRecord()

                if (!prefs.vpnModeEnabled && selected.isNotEmpty()) {
                    sampleNetworkStatsFallback(selected.map { it.uid to it.packageName })
                }

                delay(prefs.samplingIntervalSec * 1000L)
            }
        }
    }

    private fun sampleNetworkStatsFallback(selectedApps: List<Pair<Int, String>>) {
        val nsm = networkStatsManager ?: return
        val now = System.currentTimeMillis()
        val windowStart = now - 3_600_000L
        val bucket = NetworkStats.Bucket()

        for ((uid, pkg) in selectedApps) {
            var totalTx = 0L
            var totalRx = 0L
            for (transport in intArrayOf(ConnectivityManager.TYPE_WIFI, ConnectivityManager.TYPE_MOBILE)) {
                try {
                    val stats = nsm.queryDetailsForUid(transport, null, windowStart, now, uid)
                    while (stats.hasNextBucket()) {
                        stats.getNextBucket(bucket)
                        totalTx += bucket.txBytes
                        totalRx += bucket.rxBytes
                    }
                    stats.close()
                } catch (_: Exception) {
                }
            }
            val prev = lastUidBytes[uid]
            lastUidBytes[uid] = totalTx to totalRx
            if (prev != null) {
                val deltaTx = (totalTx - prev.first).coerceAtLeast(0L)
                val deltaRx = (totalRx - prev.second).coerceAtLeast(0L)
                if (deltaTx > 0L || deltaRx > 0L) {
                    writer.enqueueNetwork(
                        PendingNetworkEvent(
                            uid = uid,
                            hostname = "system-netstats",
                            timestampMs = now,
                            bytesTx = deltaTx,
                            bytesRx = deltaRx,
                            protocol = 0,
                            port = 0,
                            isBackground = permissionMonitor.isPackageInBackground(pkg),
                            apiHint = "NETSTATS"
                        )
                    )
                }
            }
        }
    }

    private fun stopMonitoring() {
        _isRunning.value = false
        prefs.monitoringActive = false
        samplerJob?.cancel()
        permissionMonitor.stop()
        healthMonitor.stop()
        scope.launch { writer.flushNow() }
    }

    override fun onDestroy() {
        stopMonitoring()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, getString(R.string.notification_channel_id))
            .setContentTitle("AppPulse Monitor Active")
            .setContentText("Low-load background performance & permission tracking")
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    companion object {
        const val ACTION_STOP = "com.apppulse.monitor.STOP_SERVICE"
        private const val NOTIFICATION_ID = 1001

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning
    }
}
