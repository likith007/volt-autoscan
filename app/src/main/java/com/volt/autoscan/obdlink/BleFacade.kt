package com.volt.autoscan.obdlink

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import com.volt.autoscan.obd.AdapterTarget
import com.volt.autoscan.obd.AndroidBleGattClient
import com.volt.autoscan.obd.BleGattTransport
import com.volt.autoscan.obd.ObdError
import com.volt.autoscan.obd.ObdErrorType
import com.volt.autoscan.obd.ObdException
import com.volt.autoscan.obd.ObdTransport

data class BleScanDevice(
    val address: String,
    val name: String,
    val rssi: Int,
)

/**
 * Android BLE facade. Scanning only lists nearby BLE devices for explicit user selection: it
 * never auto-connects and never infers adapter identity from the advertised name/manufacturer.
 * Scanning requires BLUETOOTH_SCAN (API 31+) or location (API 29–30) and Bluetooth enabled.
 */
class BleFacade(context: Context) {
    private val appContext = context.applicationContext
    private val bluetoothManager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val handler = Handler(Looper.getMainLooper())

    private var scanner: android.bluetooth.le.BluetoothLeScanner? = null
    private var scanCallback: ScanCallback? = null
    private var scanTimeout: Runnable? = null

    val adapter: BluetoothAdapter?
        get() = bluetoothManager?.adapter

    fun isSupported(): Boolean =
        appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) && adapter != null

    fun isEnabled(): Boolean = runCatching { adapter?.isEnabled == true }.getOrDefault(false)

    @SuppressLint("MissingPermission")
    fun transportFor(target: AdapterTarget.Ble): ObdTransport {
        val a = adapter ?: throw ObdException(
            ObdError(
                ObdErrorType.BLUETOOTH_UNAVAILABLE,
                "BLE is not supported on this device",
                stage = com.volt.autoscan.obd.ConnectionStage.ADAPTER_DISCOVERED,
            )
        )
        if (!BluetoothPermissions.hasConnect(appContext)) {
            throw ObdException(
                ObdError(
                    ObdErrorType.PERMISSION_DENIED,
                    "Nearby devices / Bluetooth Connect permission is required to connect a BLE adapter",
                    stage = com.volt.autoscan.obd.ConnectionStage.ADAPTER_DISCOVERED,
                )
            )
        }
        val enabled = try {
            a.isEnabled
        } catch (e: SecurityException) {
            throw ObdException(ObdError(ObdErrorType.PERMISSION_DENIED, "Bluetooth permission denied", e))
        }
        if (!enabled) {
            throw ObdException(
                ObdError(ObdErrorType.BLUETOOTH_UNAVAILABLE, "Bluetooth is turned off. Enable Bluetooth and try again.")
            )
        }
        val device = try {
            a.getRemoteDevice(target.address)
        } catch (e: IllegalArgumentException) {
            throw ObdException(ObdError(ObdErrorType.CONNECTION_FAILED, "Invalid BLE adapter address", e))
        }
        return BleGattTransport(
            client = AndroidBleGattClient(appContext, device),
            preferredProfileId = target.profileId,
        )
    }

    /**
     * Starts a bounded BLE scan. [onDevice] and [onError] are invoked on the main thread.
     * Returns false if scanning could not start (missing permission / Bluetooth off).
     */
    @SuppressLint("MissingPermission")
    fun startScan(onDevice: (BleScanDevice) -> Unit, onError: (String) -> Unit): Boolean {
        stopScan()
        if (!isSupported()) {
            onError("BLE is not supported on this device")
            return false
        }
        if (!isEnabled()) {
            onError("Bluetooth is turned off. Enable Bluetooth and retry.")
            return false
        }
        if (!BluetoothPermissions.hasScan(appContext)) {
            onError("Bluetooth scan permission is required to scan for BLE adapters")
            return false
        }
        val leScanner = try {
            adapter?.bluetoothLeScanner
        } catch (e: SecurityException) {
            onError("Bluetooth scan permission denied")
            return false
        } catch (e: Exception) {
            onError("BLE scanner unavailable: ${e.message ?: "unknown error"}")
            return false
        }
        if (leScanner == null) {
            onError("BLE scanner unavailable; Bluetooth may still be starting. Retry shortly.")
            return false
        }
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device ?: return
                val name = try {
                    device.name?.takeIf { it.isNotBlank() } ?: "Unnamed BLE device"
                } catch (e: SecurityException) {
                    "Unnamed BLE device"
                }
                val deviceInfo = BleScanDevice(device.address, name, result.rssi)
                handler.post { onDevice(deviceInfo) }
            }

            override fun onScanFailed(errorCode: Int) {
                handler.post {
                    stopScan()
                    onError("BLE scan failed (code $errorCode). Move closer, toggle Bluetooth and retry.")
                }
            }
        }
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        return try {
            // No ScanFilter: nearby BLE devices are listed and the user explicitly chooses one.
            leScanner.startScan(null, settings, cb)
            scanner = leScanner
            scanCallback = cb
            val timeout = Runnable { stopScan() }
            scanTimeout = timeout
            handler.postDelayed(timeout, SCAN_DURATION_MS)
            true
        } catch (e: SecurityException) {
            onError("Bluetooth scan permission denied")
            false
        } catch (e: Exception) {
            onError("BLE scan could not start: ${e.message ?: "unknown error"}")
            false
        }
    }

    fun stopScan() {
        scanTimeout?.let { handler.removeCallbacks(it) }
        scanTimeout = null
        val cb = scanCallback
        val sc = scanner
        scanCallback = null
        scanner = null
        if (cb != null && sc != null && BluetoothPermissions.hasScan(appContext)) {
            try {
                sc.stopScan(cb)
            } catch (_: SecurityException) {
            } catch (_: Exception) {
            }
        }
    }

    companion object {
        const val SCAN_DURATION_MS = 12_000L
    }
}
