package com.volt.autoscan.obdlink

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Version-aware permission helpers. Only what a feature actually needs is requested:
 *  - API 31+: BLUETOOTH_CONNECT to list/connect paired adapters; BLUETOOTH_SCAN for nearby discovery.
 *  - API 29–30: Bluetooth classic permissions are install-time; nearby discovery needs ACCESS_FINE_LOCATION.
 *  - API 33+: POST_NOTIFICATIONS for alerts and the monitoring notification (foreground service still runs).
 */
object BluetoothPermissions {
    fun hasConnect(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) granted(context, Manifest.permission.BLUETOOTH_CONNECT) else true

    fun hasScan(context: Context): Boolean = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> granted(context, Manifest.permission.BLUETOOTH_SCAN)
        // API 29–30 require location for nearby discovery; API 24–28 do not.
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> granted(context, Manifest.permission.ACCESS_FINE_LOCATION)
        else -> true
    }

    fun hasNotifications(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || granted(context, Manifest.permission.POST_NOTIFICATIONS)

    fun connectPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) arrayOf(Manifest.permission.BLUETOOTH_CONNECT) else emptyArray()

    fun scanPermissions(): Array<String> = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> arrayOf(
            Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT
        )
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        else -> emptyArray()
    }

    fun notificationPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) arrayOf(Manifest.permission.POST_NOTIFICATIONS) else emptyArray()

    /**
     * Android 17 (API 37) gates local-network sockets behind a runtime permission. The constant is
     * kept as a string so the app still compiles against older SDKs; runtime behaviour on API 37
     * has not been device-verified.
     */
    const val LOCAL_NETWORK_PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"
    private const val API_37 = 37

    fun hasLocalNetwork(context: Context): Boolean =
        Build.VERSION.SDK_INT < API_37 || granted(context, LOCAL_NETWORK_PERMISSION)

    fun localNetworkPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= API_37) arrayOf(LOCAL_NETWORK_PERMISSION) else emptyArray()

    fun missing(context: Context, permissions: Array<String>): Array<String> =
        permissions.filterNot { granted(context, it) }.toTypedArray()

    private fun granted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
