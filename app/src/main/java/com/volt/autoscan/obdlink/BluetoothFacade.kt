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

    /**
     * True while the adapter is starting or stopping. Some Android head-unit ROMs report
     * isEnabled() == true while stuck in a BLE turning-on state, with no bonded devices visible.
     */
    fun isTransitioning(): Boolean {
        val a = adapter ?: return false
        val state = try { a.state } catch (e: SecurityException) { return false }
        return isTransitionalState(state)
    }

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

    companion object {
        // BluetoothAdapter STATE_TURNING_ON/OFF and BLE_TURNING_ON/OFF values. The BLE_* constants
        // exist as hidden/framework values on older releases (e.g. API 29 head units), so compare
        // the stable numeric values rather than touching version-specific fields.
        private const val STATE_TURNING_ON = 11
        private const val STATE_TURNING_OFF = 13
        private const val STATE_BLE_TURNING_ON = 14
        private const val STATE_BLE_TURNING_OFF = 16

        fun isTransitionalState(state: Int): Boolean =
            state == STATE_TURNING_ON || state == STATE_TURNING_OFF ||
                state == STATE_BLE_TURNING_ON || state == STATE_BLE_TURNING_OFF
    }
}
