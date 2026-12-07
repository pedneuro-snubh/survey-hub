package org.surveyhub.core.ble

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager

/**
 * Runtime permissions both apps need (Android 12+). Each app asks once at
 * start and starts its Bluetooth service only when all are granted. Kiosk
 * fleets can pre-grant them with `adb shell pm grant` (see docs/DEVICES.md).
 */
object BlePermissions {
    val ALL = arrayOf(
        Manifest.permission.BLUETOOTH_SCAN,
        Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.BLUETOOTH_ADVERTISE,
        Manifest.permission.POST_NOTIFICATIONS,
    )

    const val REQUEST_CODE = 41

    /** Bluetooth permissions still missing (notifications are optional). */
    fun missing(activity: Activity): List<String> =
        ALL.filter { activity.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }

    fun bluetoothGranted(activity: Activity): Boolean =
        missing(activity).none { it != Manifest.permission.POST_NOTIFICATIONS }

    /** Ask for whatever is missing; returns true if Bluetooth is already usable. */
    fun ensure(activity: Activity): Boolean {
        val missing = missing(activity)
        if (missing.isNotEmpty()) activity.requestPermissions(missing.toTypedArray(), REQUEST_CODE)
        return bluetoothGranted(activity)
    }
}
