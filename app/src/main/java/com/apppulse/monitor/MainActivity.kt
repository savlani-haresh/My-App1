package com.apppulse.monitor

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.apppulse.monitor.ui.MonitorViewModel
import com.apppulse.monitor.ui.screens.AnalysisScreen
import com.apppulse.monitor.ui.screens.AppSelectorScreen
import com.apppulse.monitor.ui.screens.DashboardScreen
import com.apppulse.monitor.ui.screens.SettingsExportScreen
import com.apppulse.monitor.ui.theme.AppPulseTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MonitorViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AppPulseTheme {
                AppPulseRoot(viewModel = viewModel, activity = this)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppPulseRoot(viewModel: MonitorViewModel, activity: Activity) {
    var navIndex by remember { mutableIntStateOf(0) }

    val isServiceRunning by viewModel.isServiceRunning.collectAsState()
    val isVpnRunning by viewModel.isVpnRunning.collectAsState()
    val allApps by viewModel.allApps.collectAsState()
    val selectedApps by viewModel.selectedApps.collectAsState()
    val latestMetric by viewModel.latestMetric.collectAsState()
    val insights by viewModel.insights.collectAsState()
    val trafficSummaries by viewModel.trafficSummaries.collectAsState()
    val selectedAppDomains by viewModel.selectedAppDomains.collectAsState()
    val recentPermissions by viewModel.recentPermissions.collectAsState()
    val dbSizeBytes by viewModel.dbSizeBytes.collectAsState()
    val samplingIntervalSec by viewModel.samplingIntervalSec.collectAsState()
    val retentionDays by viewModel.retentionDays.collectAsState()
    val vpnModeEnabled by viewModel.vpnModeEnabled.collectAsState()

    val vpnLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.startMonitoringServices()
        }
    }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        val vpnIntent = viewModel.prepareVpnIntent()
        if (vpnModeEnabled && vpnIntent != null) {
            vpnLauncher.launch(vpnIntent)
        } else {
            viewModel.startMonitoringServices()
        }
    }

    val onToggleMonitoring = {
        if (isServiceRunning) {
            viewModel.stopMonitoringServices()
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                val vpnIntent = viewModel.prepareVpnIntent()
                if (vpnModeEnabled && vpnIntent != null) {
                    vpnLauncher.launch(vpnIntent)
                } else {
                    viewModel.startMonitoringServices()
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("AppPulse Monitor (Non-Root)") })
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = navIndex == 0,
                    onClick = { navIndex = 0 },
                    icon = { Icon(Icons.Default.Dashboard, contentDescription = null) },
                    label = { Text("ડેશબોર્ડ") }
                )
                NavigationBarItem(
                    selected = navIndex == 1,
                    onClick = { navIndex = 1 },
                    icon = { Icon(Icons.Default.Apps, contentDescription = null) },
                    label = { Text("એપ્સ") }
                )
                NavigationBarItem(
                    selected = navIndex == 2,
                    onClick = { navIndex = 2 },
                    icon = { Icon(Icons.Default.Analytics, contentDescription = null) },
                    label = { Text("એનાલિસિસ") }
                )
                NavigationBarItem(
                    selected = navIndex == 3,
                    onClick = { navIndex = 3 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                    label = { Text("એક્સપોર્ટ") }
                )
            }
        }
    ) { innerPadding ->
        androidx.compose.foundation.layout.Box(modifier = Modifier.padding(innerPadding)) {
            when (navIndex) {
                0 -> DashboardScreen(
                    isServiceRunning = isServiceRunning,
                    isVpnRunning = isVpnRunning,
                    selectedAppCount = selectedApps.size,
                    hasUsageAccess = viewModel.hasUsageStatsPermission(),
                    latestMetric = latestMetric,
                    insights = insights,
                    dbSizeBytes = dbSizeBytes,
                    onToggleMonitoring = onToggleMonitoring,
                    onGrantUsageAccess = { viewModel.openUsageStatsSettings() },
                    onRefreshInsights = { viewModel.refreshInsights() }
                )
                1 -> AppSelectorScreen(
                    apps = allApps,
                    onToggleApp = { uid, checked -> viewModel.toggleAppSelection(uid, checked) }
                )
                2 -> AnalysisScreen(
                    trafficSummaries = trafficSummaries,
                    selectedAppDomains = selectedAppDomains,
                    recentPermissions = recentPermissions,
                    onSelectAppForDomains = { uid -> viewModel.loadDomainsForApp(uid) }
                )
                3 -> SettingsExportScreen(
                    samplingIntervalSec = samplingIntervalSec,
                    retentionDays = retentionDays,
                    vpnModeEnabled = vpnModeEnabled,
                    dbSizeBytes = dbSizeBytes,
                    onSamplingChange = { viewModel.updateSamplingInterval(it) },
                    onRetentionChange = { viewModel.updateRetentionDays(it) },
                    onVpnModeChange = { viewModel.setVpnModeEnabled(it) },
                    onExportJson = {
                        viewModel.exportJsonAndShare { shareIntent ->
                            activity.startActivity(Intent.createChooser(shareIntent, "Share JSON Report"))
                        }
                    },
                    onExportCsv = {
                        viewModel.exportCsvAndShare { shareIntent ->
                            activity.startActivity(Intent.createChooser(shareIntent, "Share CSV Metrics"))
                        }
                    }
                )
            }
        }
    }
}
