package com.apppulse.monitor.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
fun SettingsExportScreen(
    samplingIntervalSec: Int,
    retentionDays: Int,
    vpnModeEnabled: Boolean,
    dbSizeBytes: Long,
    onSamplingChange: (Int) -> Unit,
    onRetentionChange: (Int) -> Unit,
    onVpnModeChange: (Boolean) -> Unit,
    onExportJson: () -> Unit,
    onExportCsv: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "સ્ટ્રક્ચર્ડ રિપોર્ટ એક્સપોર્ટ",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "વર્તમાન ડેટાબેઝ સાઇઝ: ${dbSizeBytes / 1024} KB (WAL Compressed)",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(onClick = onExportJson, modifier = Modifier.weight(1f)) {
                        Text("JSON રિપોર્ટ")
                    }
                    OutlinedButton(onClick = onExportCsv, modifier = Modifier.weight(1f)) {
                        Text("CSV મેટ્રિક્સ")
                    }
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "લોડ અને સ્ટોરેજ કંટ્રોલ",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("લોકલ VPN API ઇન્સ્પેક્શન (No Root)", fontWeight = FontWeight.Medium)
                        Text(
                            "બંધ રાખવાથી ફક્ત NetworkStats દ્વારા અલ્ટ્રા-લો-લોડ મોનિટરિંગ થશે",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                        )
                    }
                    Switch(checked = vpnModeEnabled, onCheckedChange = onVpnModeChange)
                }

                Spacer(modifier = Modifier.height(12.dp))
                Text("સેમ્પલિંગ અંતરાલ: $samplingIntervalSec સેકન્ડ (વધુ સેકન્ડ = ઓછો બેટરી લોડ)")
                Slider(
                    value = samplingIntervalSec.toFloat(),
                    onValueChange = { onSamplingChange(it.roundToInt()) },
                    valueRange = 5f..60f
                )

                Spacer(modifier = Modifier.height(8.dp))
                Text("રો લોગ રીટેન્શન: $retentionDays દિવસ (ત્યારબાદ આપમેળે રોલઅપ અને ડિલીટ)")
                Slider(
                    value = retentionDays.toFloat(),
                    onValueChange = { onRetentionChange(it.roundToInt()) },
                    valueRange = 3f..30f
                )
            }
        }
    }
}
