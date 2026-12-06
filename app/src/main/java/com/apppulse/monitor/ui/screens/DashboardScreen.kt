package com.apppulse.monitor.ui.screens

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.apppulse.monitor.analysis.CorrelationEngine
import com.apppulse.monitor.analysis.CorrelationInsight
import com.apppulse.monitor.analysis.InsightSeverity
import com.apppulse.monitor.data.SystemMetricEntity

@Composable
fun DashboardScreen(
    isServiceRunning: Boolean,
    isVpnRunning: Boolean,
    selectedAppCount: Int,
    hasUsageAccess: Boolean,
    latestMetric: SystemMetricEntity?,
    insights: List<CorrelationInsight>,
    dbSizeBytes: Long,
    onToggleMonitoring: () -> Unit,
    onGrantUsageAccess: () -> Unit,
    onRefreshInsights: () -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = if (isServiceRunning) "મોનિટરિંગ ચાલુ છે" else "મોનિટરિંગ બંધ છે",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "પસંદ કરેલ એપ્સ: $selectedAppCount • VPN: ${if (isVpnRunning) "Active" else "Standby"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                            )
                        }
                        Button(
                            onClick = onToggleMonitoring,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isServiceRunning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                            )
                        ) {
                            Icon(
                                imageVector = if (isServiceRunning) Icons.Default.Stop else Icons.Default.PlayArrow,
                                contentDescription = null
                            )
                            Text(text = if (isServiceRunning) " રોકો" else " શરૂ કરો")
                        }
                    }

                    if (!hasUsageAccess) {
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = onGrantUsageAccess,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Warning, contentDescription = null)
                            Text(" Usage Access આપો (Background/Foreground તપાસ માટે)")
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(
                    modifier = Modifier.weight(1f),
                    label = "તાપમાન",
                    value = latestMetric?.let { "${String.format("%.1f", it.batteryTempC)}°C" } ?: "--°C",
                    sub = latestMetric?.let { CorrelationEngine.thermalLabel(it.thermalStatus) } ?: "Waiting"
                )
                MetricTile(
                    modifier = Modifier.weight(1f),
                    label = "સ્લોડાઉન સ્કોર",
                    value = latestMetric?.let { "${it.slowdownScore}/100" } ?: "--",
                    sub = latestMetric?.let { "RAM ${it.ramUsedPct}%" } ?: "RAM --%"
                )
                MetricTile(
                    modifier = Modifier.weight(1f),
                    label = "ડેટાબેઝ સાઇઝ",
                    value = "${dbSizeBytes / 1024} KB",
                    sub = "WAL Compressed"
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "તાપમાન અને સ્લોડાઉન વિશ્લેષણ",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                IconButton(onClick = onRefreshInsights) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                }
            }
        }

        if (insights.isEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "હજુ સુધી કોઈ અસામાન્ય હીટિંગ, સ્લોડાઉન કે બેકગ્રાઉન્ડ પ્રવૃત્તિ નોંધાઈ નથી. એપ્સ પસંદ કરીને મોનિટરિંગ શરૂ કરો.",
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        } else {
            items(insights) { insight ->
                val container = when (insight.severity) {
                    InsightSeverity.CRITICAL -> MaterialTheme.colorScheme.error.copy(alpha = 0.16f)
                    InsightSeverity.WARNING -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f)
                    InsightSeverity.INFO -> MaterialTheme.colorScheme.surface
                }
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = container)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = insight.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = insight.detail,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricTile(
    modifier: Modifier = Modifier,
    label: String,
    value: String,
    sub: String
) {
    Card(modifier = modifier) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = sub,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}
