package com.apppulse.monitor.ui

import android.app.AppOpsManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Process
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.apppulse.monitor.analysis.CorrelationEngine
import com.apppulse.monitor.analysis.CorrelationInsight
import com.apppulse.monitor.data.AppDatabase
import com.apppulse.monitor.data.AppTrafficSummary
import com.apppulse.monitor.data.DataExporter
import com.apppulse.monitor.data.DomainBreakdown
import com.apppulse.monitor.data.MonitorPrefs
import com.apppulse.monitor.data.MonitoredAppEntity
import com.apppulse.monitor.data.PermissionSummaryRow
import com.apppulse.monitor.data.SystemMetricEntity
import com.apppulse.monitor.monitor.PulseMonitorService
import com.apppulse.monitor.monitor.network.LocalVpnMonitorService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MonitorViewModel(application: Application) : AndroidViewModel(application) {

    private val context = application.applicationContext
    private val db = AppDatabase.getInstance(context)
    private val prefs = MonitorPrefs(context)
    private val exporter = DataExporter(context, db)

    private val since24h: Long
        get() = System.currentTimeMillis() - 24 * 3_600_000L

    val isServiceRunning: StateFlow<Boolean> = PulseMonitorService.isRunning
    val isVpnRunning: StateFlow<Boolean> = LocalVpnMonitorService.isVpnRunning

    val allApps: StateFlow<List<MonitoredAppEntity>> = db.monitoredAppDao()
        .observeAllApps()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val selectedApps: StateFlow<List<MonitoredAppEntity>> = db.monitoredAppDao()
        .observeSelectedApps()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val latestMetric: StateFlow<SystemMetricEntity?> = db.systemMetricDao()
        .observeLatestMetric()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val recentMetrics: StateFlow<List<SystemMetricEntity>> = db.systemMetricDao()
        .observeMetricsSince(since24h)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val trafficSummaries: StateFlow<List<AppTrafficSummary>> = db.networkEventDao()
        .observeAppTrafficSummary(since24h)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentPermissions: StateFlow<List<PermissionSummaryRow>> = db.permissionEventDao()
        .observeRecentPermissions(since24h)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _insights = MutableStateFlow<List<CorrelationInsight>>(emptyList())
    val insights: StateFlow<List<CorrelationInsight>> = _insights

    private val _selectedAppDomains = MutableStateFlow<List<DomainBreakdown>>(emptyList())
    val selectedAppDomains: StateFlow<List<DomainBreakdown>> = _selectedAppDomains

    private val _dbSizeBytes = MutableStateFlow(AppDatabase.getDatabaseSizeBytes(context))
    val dbSizeBytes: StateFlow<Long> = _dbSizeBytes

    private val _samplingIntervalSec = MutableStateFlow(prefs.samplingIntervalSec)
    val samplingIntervalSec: StateFlow<Int> = _samplingIntervalSec

    private val _retentionDays = MutableStateFlow(prefs.retentionDays)
    val retentionDays: StateFlow<Int> = _retentionDays

    private val _vpnModeEnabled = MutableStateFlow(prefs.vpnModeEnabled)
    val vpnModeEnabled: StateFlow<Boolean> = _vpnModeEnabled

    init {
        refreshInstalledApps()
        refreshInsights()
    }

    fun refreshInstalledApps() {
        viewModelScope.launch(Dispatchers.IO) {
            val pm = context.packageManager
            val installed = pm.getInstalledApplications(PackageManager.GET_META_DATA)
            val existing = db.monitoredAppDao().getSelectedApps().associateBy { it.uid }

            val entities = installed
                .filter { it.packageName != context.packageName }
                .map { info ->
                    val isSys = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                    val label = pm.getApplicationLabel(info).toString()
                    MonitoredAppEntity(
                        uid = info.uid,
                        packageName = info.packageName,
                        appName = label,
                        isSelected = existing[info.uid]?.isSelected ?: false,
                        isSystemApp = isSys
                    )
                }
            db.monitoredAppDao().upsertApps(entities)
        }
    }

    fun toggleAppSelection(uid: Int, selected: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            db.monitoredAppDao().setAppSelected(uid, selected)
        }
    }

    fun loadDomainsForApp(uid: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            _selectedAppDomains.value = db.networkEventDao().getTopDomainsForApp(uid, since24h)
        }
    }

    fun refreshInsights() {
        viewModelScope.launch(Dispatchers.IO) {
            val apps = db.monitoredAppDao().getSelectedApps()
            val metrics = db.systemMetricDao().getMetricsSince(since24h)
            val net = db.networkEventDao().getRecentEvents(since24h, 1500)
            val perms = db.permissionEventDao().getEventsInRange(since24h, System.currentTimeMillis())
            _insights.value = CorrelationEngine.analyze(apps, metrics, net, perms)
            _dbSizeBytes.value = AppDatabase.getDatabaseSizeBytes(context)
        }
    }

    fun hasUsageStatsPermission(): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun openUsageStatsSettings() {
        val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun prepareVpnIntent(): Intent? = VpnService.prepare(context)

    fun startMonitoringServices() {
        val pulseIntent = Intent(context, PulseMonitorService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(pulseIntent)
        } else {
            context.startService(pulseIntent)
        }

        if (prefs.vpnModeEnabled && VpnService.prepare(context) == null) {
            val vpnIntent = Intent(context, LocalVpnMonitorService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(vpnIntent)
            } else {
                context.startService(vpnIntent)
            }
        }
    }

    fun stopMonitoringServices() {
        context.startService(Intent(context, PulseMonitorService::class.java).apply {
            action = PulseMonitorService.ACTION_STOP
        })
        context.startService(Intent(context, LocalVpnMonitorService::class.java).apply {
            action = LocalVpnMonitorService.ACTION_STOP
        })
    }

    fun updateSamplingInterval(seconds: Int) {
        prefs.samplingIntervalSec = seconds
        _samplingIntervalSec.value = prefs.samplingIntervalSec
    }

    fun updateRetentionDays(days: Int) {
        prefs.retentionDays = days
        _retentionDays.value = prefs.retentionDays
    }

    fun setVpnModeEnabled(enabled: Boolean) {
        prefs.vpnModeEnabled = enabled
        _vpnModeEnabled.value = enabled
    }

    fun exportJsonAndShare(onReady: (Intent) -> Unit) {
        viewModelScope.launch {
            val file: File = withContext(Dispatchers.IO) { exporter.exportJsonReport(24) }
            onReady(exporter.buildShareIntent(file, "application/json"))
        }
    }

    fun exportCsvAndShare(onReady: (Intent) -> Unit) {
        viewModelScope.launch {
            val file: File = withContext(Dispatchers.IO) { exporter.exportCsvMetrics(24) }
            onReady(exporter.buildShareIntent(file, "text/csv"))
        }
    }
}
