package com.volt.autoscan.obdlink

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import com.volt.autoscan.obd.BluetoothSppTransport
import com.volt.autoscan.obd.ObdError
import com.volt.autoscan.obd.ObdErrorType
import com.volt.autoscan.obd.ObdException
import com.volt.autoscan.obd.ObdTransport

/** Thin Android Bluetooth classic facade. All privileged calls are guarded and require permission checks by callers. */
class BluetoothFacade(context: Context) {
    private val appContext = context.applicationContext

    val adapter: BluetoothAdapter?
        get() = (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    fun isSupported(): Boolean = adapter != null

    fun isEnabled(): Boolean = runCatching { adapter?.isEnabled == true }.getOrDefault(false)

    /** Bonded (already paired) adapters. Returns empty list if permission is missing or Bluetooth is off. */
    @SuppressLint("MissingPermission")
    fun bondedDevices(): List<Pair<String, String>> {
        val a = adapter ?: return emptyList()
        return try {
            a.bondedDevices.orEmpty().map { device ->
                val name = device.name?.takeIf { it.isNotBlank() } ?: "Unnamed adapter"
                device.address to name
            }.sortedBy { it.second.lowercase() }
        } catch (e: SecurityException) {
            emptyList()
        }
    }

    fun transportFor(address: String): ObdTransport {
        val a = adapter ?: throw ObdException(
            ObdError(ObdErrorType.BLUETOOTH_UNAVAILABLE, "Bluetooth is not available on this device")
        )
        val enabled = try { a.isEnabled } catch (e: SecurityException) {
            throw ObdException(ObdError(ObdErrorType.PERMISSION_DENIED, "Bluetooth permission denied", e))
        }
        if (!enabled) {
            throw ObdException(ObdError(ObdErrorType.BLUETOOTH_UNAVAILABLE, "Bluetooth is turned off. Enable Bluetooth and try again."))
        }
        val device = try {
            a.getRemoteDevice(address)
        } catch (e: IllegalArgumentException) {
            throw ObdException(ObdError(ObdErrorType.CONNECTION_FAILED, "Invalid Bluetooth adapter address", e))
        }
        return BluetoothSppTransport(device, a)
    }
}
