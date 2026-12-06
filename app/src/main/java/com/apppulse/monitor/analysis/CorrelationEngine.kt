package com.apppulse.monitor.analysis

import com.apppulse.monitor.data.MonitoredAppEntity
import com.apppulse.monitor.data.NetworkEventEntity
import com.apppulse.monitor.data.PermissionEventEntity
import com.apppulse.monitor.data.SystemMetricEntity
import com.apppulse.monitor.monitor.permission.PermissionOpMapper

enum class InsightSeverity { INFO, WARNING, CRITICAL }
enum class InsightCategory { HEATING, SLOWDOWN, BACKGROUND_TRAFFIC, PERMISSION_ACCESS }

data class CorrelationInsight(
    val severity: InsightSeverity,
    val category: InsightCategory,
    val appName: String,
    val packageName: String,
    val title: String,
    val detail: String,
    val timestampMs: Long
)

/**
 * Lightweight on-device correlation engine.
 * Answers:
 * 1) Why is the device heating up? (Thermal spike <-> High background traffic / sensor usage)
 * 2) Why is the device slowing down? (Slowdown score >= 60 or thermal throttling <-> Active offenders)
 * 3) Which app accessed sensitive permissions in the background?
 */
object CorrelationEngine {

    private const val WINDOW_MS = 45_000L

    fun analyze(
        apps: List<MonitoredAppEntity>,
        metrics: List<SystemMetricEntity>,
        networkEvents: List<NetworkEventEntity>,
        permissionEvents: List<PermissionEventEntity>
    ): List<CorrelationInsight> {
        val insights = mutableListOf<CorrelationInsight>()
        val appMap = apps.associateBy { it.uid }

        // 1. Heating / Thermal Throttling Correlation
        val hotWindows = metrics.filter { it.batteryTempC >= 39.5f || it.thermalStatus >= 2 }
        if (hotWindows.isNotEmpty()) {
            val peak = hotWindows.maxBy { it.batteryTempC }
            val netInWindow = networkEvents.filter {
                kotlin.math.abs(it.timestampMs - peak.timestampMs) <= WINDOW_MS
            }
            val topUid = netInWindow.groupBy { it.uid }.maxByOrNull { it.value.size }?.key
            val app = topUid?.let { appMap[it] }
            if (app != null) {
                val count = netInWindow.count { it.uid == app.uid }
                val bgCount = netInWindow.count { it.uid == app.uid && it.isBackground }
                insights.add(
                    CorrelationInsight(
                        severity = if (peak.batteryTempC >= 42f || peak.thermalStatus >= 3) InsightSeverity.CRITICAL else InsightSeverity.WARNING,
                        category = InsightCategory.HEATING,
                        appName = app.appName,
                        packageName = app.packageName,
                        title = "${app.appName}: તાપમાન વધવાનું સંભવિત કારણ (${String.format("%.1f", peak.batteryTempC)}°C)",
                        detail = "તાપમાન પીક દરમિયાન આ એપ દ્વારા $count નેટવર્ક/API કોલ્સ ($bgCount બેકગ્રાઉન્ડમાં) થયા હતા.",
                        timestampMs = peak.timestampMs
                    )
                )
            } else {
                insights.add(
                    CorrelationInsight(
                        severity = InsightSeverity.WARNING,
                        category = InsightCategory.HEATING,
                        appName = "System",
                        packageName = "android",
                        title = "ઉચ્ચ તાપમાન નોંધાયું (${String.format("%.1f", peak.batteryTempC)}°C)",
                        detail = "થર્મલ સ્ટેટસ ${thermalLabel(peak.thermalStatus)} પર પહોંચ્યું; ચાર્જિંગ અથવા અન્ય બિન-પસંદ કરેલી એપનું લોડ તપાસો.",
                        timestampMs = peak.timestampMs
                    )
                )
            }
        }

        // 2. Slowdown / Lag Correlation
        val slowWindows = metrics.filter { it.slowdownScore >= 55 }
        if (slowWindows.isNotEmpty()) {
            val worst = slowWindows.maxBy { it.slowdownScore }
            val netInWindow = networkEvents.filter {
                kotlin.math.abs(it.timestampMs - worst.timestampMs) <= WINDOW_MS
            }
            val topUid = netInWindow.groupBy { it.uid }.maxByOrNull { it.value.sumOf { e -> e.bytesTx + e.bytesRx } }?.key
            val app = topUid?.let { appMap[it] }
            insights.add(
                CorrelationInsight(
                    severity = if (worst.slowdownScore >= 75) InsightSeverity.CRITICAL else InsightSeverity.WARNING,
                    category = InsightCategory.SLOWDOWN,
                    appName = app?.appName ?: "System RAM/Thermal",
                    packageName = app?.packageName ?: "android",
                    title = "ફોન સ્લોડાઉન સ્કોર ${worst.slowdownScore}/100 (RAM ${worst.ramUsedPct}%)",
                    detail = if (app != null) {
                        "${app.appName} આ સમયે સૌથી વધુ બેકગ્રાઉન્ડ/ડેટા એક્ટિવિટી કરી રહી હતી."
                    } else {
                        "RAM વપરાશ ${worst.ramUsedPct}% અને થર્મલ થ્રોટલિંગને કારણે સ્લોડાઉન જોવા મળ્યું."
                    },
                    timestampMs = worst.timestampMs
                )
            )
        }

        // 3. Heavy Background Traffic Offenders
        val bgByUid = networkEvents.filter { it.isBackground }.groupBy { it.uid }
        bgByUid.entries
            .sortedByDescending { it.value.size }
            .take(3)
            .filter { it.value.size >= 10 }
            .forEach { (uid, list) ->
                val app = appMap[uid] ?: return@forEach
                val totalKb = list.sumOf { it.bytesTx + it.bytesRx } / 1024L
                insights.add(
                    CorrelationInsight(
                        severity = if (list.size >= 100) InsightSeverity.WARNING else InsightSeverity.INFO,
                        category = InsightCategory.BACKGROUND_TRAFFIC,
                        appName = app.appName,
                        packageName = app.packageName,
                        title = "${app.appName}: ${list.size} બેકગ્રાઉન્ડ API/નેટવર્ક કોલ્સ",
                        detail = "કુલ ${totalKb} KB બેકગ્રાઉન્ડ ડેટા ટ્રાન્સફર થયો.",
                        timestampMs = list.maxOf { it.timestampMs }
                    )
                )
            }

        // 4. Sensitive Background Permission Access
        permissionEvents
            .filter { it.isBackground }
            .groupBy { it.uid to it.opCode }
            .entries
            .take(5)
            .forEach { (key, list) ->
                val (uid, opCode) = key
                val app = appMap[uid]
                val permName = PermissionOpMapper.labelForCode(opCode)
                insights.add(
                    CorrelationInsight(
                        severity = InsightSeverity.WARNING,
                        category = InsightCategory.PERMISSION_ACCESS,
                        appName = app?.appName ?: "App #$uid",
                        packageName = app?.packageName ?: "uid:$uid",
                        title = "${app?.appName ?: "UID $uid"} એ બેકગ્રાઉન્ડમાં $permName એક્સેસ કર્યું",
                        detail = "કુલ ${list.size} વખત બેકગ્રાઉન્ડ પરમિશન એક્સેસ નોંધાયું.",
                        timestampMs = list.maxOf { it.timestampMs }
                    )
                )
            }

        return insights.sortedByDescending { it.severity.ordinal }
    }

    fun thermalLabel(status: Int): String = when (status) {
        0 -> "Normal"
        1 -> "Light"
        2 -> "Moderate"
        3 -> "Severe"
        4 -> "Critical"
        5 -> "Emergency"
        6 -> "Shutdown"
        else -> "Unknown"
    }
}
