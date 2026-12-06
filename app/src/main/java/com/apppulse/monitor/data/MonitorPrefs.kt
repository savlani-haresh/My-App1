package com.apppulse.monitor.data

import android.content.Context

class MonitorPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("apppulse_prefs", Context.MODE_PRIVATE)

    var samplingIntervalSec: Int
        get() = prefs.getInt(KEY_SAMPLING_SEC, 15)
        set(value) = prefs.edit().putInt(KEY_SAMPLING_SEC, value.coerceIn(5, 60)).apply()

    var retentionDays: Int
        get() = prefs.getInt(KEY_RETENTION_DAYS, 14)
        set(value) = prefs.edit().putInt(KEY_RETENTION_DAYS, value.coerceIn(3, 60)).apply()

    var vpnModeEnabled: Boolean
        get() = prefs.getBoolean(KEY_VPN_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_VPN_ENABLED, value).apply()

    var monitoringActive: Boolean
        get() = prefs.getBoolean(KEY_MONITORING_ACTIVE, false)
        set(value) = prefs.edit().putBoolean(KEY_MONITORING_ACTIVE, value).apply()

    companion object {
        private const val KEY_SAMPLING_SEC = "sampling_sec"
        private const val KEY_RETENTION_DAYS = "retention_days"
        private const val KEY_VPN_ENABLED = "vpn_enabled"
        private const val KEY_MONITORING_ACTIVE = "monitoring_active"
    }
}
