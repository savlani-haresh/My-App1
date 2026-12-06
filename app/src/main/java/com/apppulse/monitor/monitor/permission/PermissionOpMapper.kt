package com.apppulse.monitor.monitor.permission

import android.app.AppOpsManager

object PermissionOpMapper {
    const val OP_CAMERA = 1
    const val OP_MICROPHONE = 2
    const val OP_FINE_LOCATION = 3
    const val OP_COARSE_LOCATION = 4
    const val OP_CONTACTS = 5
    const val OP_CALL_LOG = 6
    const val OP_OVERLAY = 7
    const val OP_SENSORS = 8

    val WATCHED_OP_STRINGS = arrayOf(
        AppOpsManager.OPSTR_CAMERA,
        AppOpsManager.OPSTR_RECORD_AUDIO,
        AppOpsManager.OPSTR_FINE_LOCATION,
        AppOpsManager.OPSTR_COARSE_LOCATION,
        AppOpsManager.OPSTR_READ_CONTACTS,
        AppOpsManager.OPSTR_READ_CALL_LOG,
        AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW,
        AppOpsManager.OPSTR_BODY_SENSORS
    )

    fun toCode(opStr: String): Int = when (opStr) {
        AppOpsManager.OPSTR_CAMERA -> OP_CAMERA
        AppOpsManager.OPSTR_RECORD_AUDIO -> OP_MICROPHONE
        AppOpsManager.OPSTR_FINE_LOCATION -> OP_FINE_LOCATION
        AppOpsManager.OPSTR_COARSE_LOCATION -> OP_COARSE_LOCATION
        AppOpsManager.OPSTR_READ_CONTACTS -> OP_CONTACTS
        AppOpsManager.OPSTR_READ_CALL_LOG -> OP_CALL_LOG
        AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW -> OP_OVERLAY
        AppOpsManager.OPSTR_BODY_SENSORS -> OP_SENSORS
        else -> 0
    }

    fun labelForCode(code: Int): String = when (code) {
        OP_CAMERA -> "Camera"
        OP_MICROPHONE -> "Microphone"
        OP_FINE_LOCATION -> "Precise Location"
        OP_COARSE_LOCATION -> "Approx Location"
        OP_CONTACTS -> "Contacts"
        OP_CALL_LOG -> "Call Log"
        OP_OVERLAY -> "Screen Overlay"
        OP_SENSORS -> "Body Sensors"
        else -> "Other ($code)"
    }
}
