package com.apppulse.monitor.monitor.system

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import com.apppulse.monitor.data.BufferedEventWriter
import com.apppulse.monitor.data.SystemMetricEntity
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Low-load system health monitor capturing:
 * - Battery temperature (°C) and current draw (mA)
 * - OS thermal throttling status & thermal headroom (API 29+/30+)
 * - RAM pressure (%)
 * - Main-thread responsiveness latency to compute a 0..100 Slowdown Score
 */
class SystemHealthMonitor(
    private val context: Context,
    private val writer: BufferedEventWriter
) {
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var currentThermalStatus: Int = 0

    private var thermalListener: PowerManager.OnThermalStatusChangedListener? = null

    fun start() {
        if (thermalListener == null) {
            currentThermalStatus = powerManager.currentThermalStatus
            val listener = PowerManager.OnThermalStatusChangedListener { status ->
                currentThermalStatus = status
                // Immediately record a snapshot when thermal throttling escalates
                if (status >= PowerManager.THERMAL_STATUS_MODERATE) {
                    sampleAndRecord()
                }
            }
            thermalListener = listener
            powerManager.addThermalStatusChangedListener(listener)
        }
    }

    fun stop() {
        thermalListener?.let {
            powerManager.removeThermalStatusChangedListener(it)
        }
        thermalListener = null
    }

    fun sampleAndRecord(): SystemMetricEntity {
        val now = System.currentTimeMillis()
        val tempC = readBatteryTempC()
        val currentMa = readCurrentMa()
        val thermalStatus = powerManager.currentThermalStatus
        val headroom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                powerManager.getThermalHeadroom(10)
            } catch (_: Exception) {
                -1f
            }
        } else {
            -1f
        }

        val ramUsedPct = readRamUsedPct()
        val uiLatencyMs = if (powerManager.isInteractive) measureMainThreadLatencyMs() else 0L
        val slowdownScore = computeSlowdownScore(thermalStatus, tempC, ramUsedPct, uiLatencyMs)

        val metric = SystemMetricEntity(
            timestampMs = now,
            batteryTempC = tempC,
            thermalStatus = thermalStatus,
            thermalHeadroom = headroom,
            ramUsedPct = ramUsedPct,
            currentMa = currentMa,
            slowdownScore = slowdownScore
        )
        writer.enqueueMetric(metric)
        return metric
    }

    private fun readBatteryTempC(): Float {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val tenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        return tenths / 10f
    }

    private fun readCurrentMa(): Int {
        val microAmps = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        return if (microAmps == Int.MIN_VALUE) 0 else microAmps / 1000
    }

    private fun readRamUsedPct(): Int {
        val memInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memInfo)
        if (memInfo.totalMem <= 0L) return 0
        val used = memInfo.totalMem - memInfo.availMem
        return ((used * 100L) / memInfo.totalMem).toInt().coerceIn(0, 100)
    }

    private fun measureMainThreadLatencyMs(): Long {
        if (Looper.myLooper() == Looper.getMainLooper()) return 0L
        val latch = CountDownLatch(1)
        val t0 = SystemClock.elapsedRealtime()
        mainHandler.post { latch.countDown() }
        latch.await(250, TimeUnit.MILLISECONDS)
        return (SystemClock.elapsedRealtime() - t0).coerceAtLeast(0L)
    }

    private fun computeSlowdownScore(
        thermalStatus: Int,
        tempC: Float,
        ramUsedPct: Int,
        uiLatencyMs: Long
    ): Int {
        val thermalPts = when {
            thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE -> 45
            thermalStatus == PowerManager.THERMAL_STATUS_MODERATE -> 30
            thermalStatus == PowerManager.THERMAL_STATUS_LIGHT -> 15
            tempC >= 41.0f -> 25
            tempC >= 38.5f -> 10
            else -> 0
        }
        val ramPts = when {
            ramUsedPct >= 90 -> 30
            ramUsedPct >= 82 -> 20
            ramUsedPct >= 75 -> 10
            else -> 0
        }
        val latencyPts = when {
            uiLatencyMs >= 100 -> 25
            uiLatencyMs >= 45 -> 15
            uiLatencyMs >= 20 -> 5
            else -> 0
        }
        return (thermalPts + ramPts + latencyPts).coerceIn(0, 100)
    }
}
