package com.apppulse.monitor.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.apppulse.monitor.data.AppTrafficSummary
import com.apppulse.monitor.data.DomainBreakdown
import com.apppulse.monitor.data.PermissionSummaryRow
import com.apppulse.monitor.monitor.permission.PermissionOpMapper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AnalysisScreen(
    trafficSummaries: List<AppTrafficSummary>,
    selectedAppDomains: List<DomainBreakdown>,
    recentPermissions: List<PermissionSummaryRow>,
    onSelectAppForDomains: (Int) -> Unit
) {
    var tabIndex by remember { mutableIntStateOf(0) }
    var inspectedAppName by remember { mutableStateOf<String?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = tabIndex) {
            Tab(selected = tabIndex == 0, onClick = { tabIndex = 0 }, text = { Text("નેટવર્ક / API") })
            Tab(selected = tabIndex == 1, onClick = { tabIndex = 1 }, text = { Text("પરમિશન એક્સેસ") })
        }

        if (tabIndex == 0) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (trafficSummaries.isEmpty()) {
                    item {
                        Text(
                            text = "હજુ સુધી કોઈ નેટવર્ક ડેટા રેકોર્ડ થયો નથી.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                } else {
                    items(trafficSummaries, key = { it.uid }) { row ->
                        val totalKb = (row.totalTx + row.totalRx) / 1024L
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    inspectedAppName = row.appName
                                    onSelectAppForDomains(row.uid)
                                }
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Text(
                                    text = row.appName,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = row.packageName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Calls: ${row.totalCalls} (BG: ${row.backgroundCalls})", style = MaterialTheme.typography.labelMedium)
                                    Text("${totalKb} KB", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
            }
        } else {
            val timeFmt = remember { SimpleDateFormat("dd MMM HH:mm:ss", Locale.getDefault()) }
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (recentPermissions.isEmpty()) {
                    item {
                        Text(
                            text = "હજુ સુધી કોઈ પરમિશન એક્સેસ ઇવેન્ટ રેકોર્ડ થયો નથી.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                } else {
                    items(recentPermissions) { perm ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "${perm.appName} • ${PermissionOpMapper.labelForCode(perm.opCode)}",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = if (perm.isBackground) "BACKGROUND" else "FOREGROUND",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (perm.isBackground) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary
                                    )
                                }
                                Text(
                                    text = "${timeFmt.format(Date(perm.timestampMs))} • અવધિ: ${perm.durationMs / 1000}s",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (inspectedAppName != null) {
        AlertDialog(
            onDismissRequest = { inspectedAppName = null },
            title = { Text("$inspectedAppName — API / Domains") },
            text = {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (selectedAppDomains.isEmpty()) {
                        item { Text("કોઈ ડોમેન વિગત ઉપલબ્ધ નથી.") }
                    } else {
                        items(selectedAppDomains) { dom ->
                            Column {
                                Text(dom.hostname, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "Calls: ${dom.callCount} (BG: ${dom.backgroundCount}) • ${dom.totalBytes / 1024} KB",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { inspectedAppName = null }) {
                    Text("બંધ કરો")
                }
            }
        )
    }
}
