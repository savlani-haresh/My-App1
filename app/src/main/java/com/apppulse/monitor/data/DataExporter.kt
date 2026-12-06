package com.apppulse.monitor.data

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.apppulse.monitor.analysis.CorrelationEngine
import com.apppulse.monitor.monitor.permission.PermissionOpMapper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DataExporter(private val context: Context, private val db: AppDatabase) {

    private val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US)

    suspend fun exportJsonReport(hoursBack: Int = 24): File {
        val sinceMs = System.currentTimeMillis() - hoursBack * 3_600_000L
        val apps = db.monitoredAppDao().getSelectedApps()
        val metrics = db.systemMetricDao().getMetricsSince(sinceMs)
        val netEvents = db.networkEventDao().getRecentEvents(sinceMs, limit = 2000)
        val permEvents = db.permissionEventDao().getEventsInRange(sinceMs, System.currentTimeMillis())
        val insights = CorrelationEngine.analyze(apps, metrics, netEvents, permEvents)

        val root = JSONObject().apply {
            put("generatedAt", isoFormat.format(Date()))
            put("windowHours", hoursBack)
            put("databaseSizeBytes", AppDatabase.getDatabaseSizeBytes(context))

            put("systemSummary", JSONObject().apply {
                put("sampleCount", metrics.size)
                put("peakBatteryTempC", metrics.maxOfOrNull { it.batteryTempC } ?: 0f)
                put("avgBatteryTempC", if (metrics.isNotEmpty()) metrics.map { it.batteryTempC }.average() else 0.0)
                put("peakSlowdownScore", metrics.maxOfOrNull { it.slowdownScore } ?: 0)
                put("maxRamUsedPct", metrics.maxOfOrNull { it.ramUsedPct } ?: 0)
            })

            put("causeEffectInsights", JSONArray().apply {
                insights.forEach { insight ->
                    put(JSONObject().apply {
                        put("severity", insight.severity.name)
                        put("category", insight.category.name)
                        put("appName", insight.appName)
                        put("packageName", insight.packageName)
                        put("summary", insight.title)
                        put("detail", insight.detail)
                        put("timestamp", isoFormat.format(Date(insight.timestampMs)))
                    })
                }
            })

            put("monitoredApps", JSONArray().apply {
                apps.forEach { app ->
                    val appNet = netEvents.filter { it.uid == app.uid }
                    val appPerm = permEvents.filter { it.uid == app.uid }
                    val domains = db.networkEventDao().getTopDomainsForApp(app.uid, sinceMs)
                    put(JSONObject().apply {
                        put("uid", app.uid)
                        put("packageName", app.packageName)
                        put("appName", app.appName)
                        put("totalCalls", appNet.size)
                        put("backgroundCalls", appNet.count { it.isBackground })
                        put("bytesTx", appNet.sumOf { it.bytesTx })
                        put("bytesRx", appNet.sumOf { it.bytesRx })
                        put("permissionEvents", appPerm.size)
                        put("topDomains", JSONArray().apply {
                            domains.take(15).forEach { d ->
                                put(JSONObject().apply {
                                    put("hostname", d.hostname)
                                    put("calls", d.callCount)
                                    put("backgroundCalls", d.backgroundCount)
                                    put("bytes", d.totalBytes)
                                })
                            }
                        })
                    })
                }
            })

            put("permissionTimeline", JSONArray().apply {
                val appMap = apps.associateBy { it.uid }
                permEvents.take(500).forEach { p ->
                    put(JSONObject().apply {
                        put("timestamp", isoFormat.format(Date(p.timestampMs)))
                        put("packageName", appMap[p.uid]?.packageName ?: "uid:${p.uid}")
                        put("permission", PermissionOpMapper.labelForCode(p.opCode))
                        put("isBackground", p.isBackground)
                        put("durationMs", p.durationMs)
                    })
                }
            })
        }

        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(exportDir, "apppulse_report_${System.currentTimeMillis()}.json")
        file.writeText(root.toString(2))
        return file
    }

    suspend fun exportCsvMetrics(hoursBack: Int = 24): File {
        val sinceMs = System.currentTimeMillis() - hoursBack * 3_600_000L
        val metrics = db.systemMetricDao().getMetricsSince(sinceMs)
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(exportDir, "apppulse_metrics_${System.currentTimeMillis()}.csv")
        file.bufferedWriter().use { out ->
            out.appendLine("timestamp_iso,epoch_ms,battery_temp_c,thermal_status,thermal_headroom,ram_used_pct,current_ma,slowdown_score")
            metrics.forEach { m ->
                out.appendLine(
                    "${isoFormat.format(Date(m.timestampMs))},${m.timestampMs},${m.batteryTempC},${m.thermalStatus},${m.thermalHeadroom},${m.ramUsedPct},${m.currentMa},${m.slowdownScore}"
                )
            }
        }
        return file
    }

    fun buildShareIntent(file: File, mimeType: String): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        return Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
