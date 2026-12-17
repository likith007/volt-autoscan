package com.volt.autoscan.store

import android.content.Context
import com.volt.autoscan.AppSettings
import com.volt.autoscan.BackupSettings
import com.volt.autoscan.RailSide
import com.volt.autoscan.ThemeMode
import com.volt.autoscan.fuel.FuelBlend
import com.volt.autoscan.rememberingTarget
import com.volt.autoscan.obd.AdapterTarget
import com.volt.autoscan.obd.BleProfileRegistry
import com.volt.autoscan.obd.TransportKind
import com.volt.autoscan.obd.UsbSerialChipsetId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** SharedPreferences-backed settings store exposing a StateFlow. Values are validated on write. */
class SettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private fun load(): AppSettings {
        val base = AppSettings()
        val map = BackupSettings.toMap(base).toMutableMap()
        // Read only keys we recognise; each stored value is validated by BackupSettings.applyMap.
        for (key in map.keys) {
            val value = prefs.getString(key, null) ?: continue
            map[key] = value
        }
        var s = BackupSettings.applyMap(base, map)
        val storedProfile = prefs.getString(KEY_LAST_BLE_PROFILE, null)
        val storedChipset = prefs.getString(KEY_LAST_USB_CHIPSET, null)
        val storedTransport = prefs.getString(KEY_LAST_TRANSPORT, null)
        s = s.copy(
            lastAdapterAddress = prefs.getString(KEY_LAST_ADDRESS, null),
            lastAdapterName = prefs.getString(KEY_LAST_NAME, null),
            autoReconnect = prefs.getBoolean(KEY_AUTO_RECONNECT, false),
            lastTransportKind = TransportKind.entries.firstOrNull { it.name == storedTransport }
                ?: TransportKind.BLUETOOTH_CLASSIC,
            lastBleProfileId = storedProfile?.takeIf {
                it == BleProfileRegistry.AUTO_PROFILE_ID || BleProfileRegistry.profileById(it) != null
            } ?: BleProfileRegistry.AUTO_PROFILE_ID,
            lastWifiHost = prefs.getString(KEY_LAST_WIFI_HOST, null),
            lastWifiPort = prefs.getInt(KEY_LAST_WIFI_PORT, AdapterTarget.DEFAULT_PORT),
            lastWifiTimeoutMs = prefs.getInt(KEY_LAST_WIFI_TIMEOUT_MS, AdapterTarget.DEFAULT_TIMEOUT_MS),
            lastUsbDeviceName = prefs.getString(KEY_LAST_USB_DEVICE_NAME, null),
            lastUsbVendorId = prefs.getInt(KEY_LAST_USB_VENDOR_ID, -1).takeIf { it in 0..0xFFFF },
            lastUsbProductId = prefs.getInt(KEY_LAST_USB_PRODUCT_ID, -1).takeIf { it in 0..0xFFFF },
            lastUsbChipset = UsbSerialChipsetId.entries.firstOrNull { it.name == storedChipset },
            lastUsbBaudRate = prefs.getInt(KEY_LAST_USB_BAUD, AdapterTarget.DEFAULT_USB_BAUD),
        )
        return s
    }

    private fun persist(s: AppSettings) {
        val editor = prefs.edit()
        for ((key, value) in BackupSettings.toMap(s)) editor.putString(key, value)
        editor.putString(KEY_LAST_ADDRESS, s.lastAdapterAddress)
        editor.putString(KEY_LAST_NAME, s.lastAdapterName)
        editor.putBoolean(KEY_AUTO_RECONNECT, s.autoReconnect)
        editor.putString(KEY_LAST_TRANSPORT, s.lastTransportKind.name)
        editor.putString(KEY_LAST_BLE_PROFILE, s.lastBleProfileId)
        editor.putString(KEY_LAST_WIFI_HOST, s.lastWifiHost)
        editor.putInt(KEY_LAST_WIFI_PORT, s.lastWifiPort)
        editor.putInt(KEY_LAST_WIFI_TIMEOUT_MS, s.lastWifiTimeoutMs)
        editor.putString(KEY_LAST_USB_DEVICE_NAME, s.lastUsbDeviceName)
        s.lastUsbVendorId?.let { editor.putInt(KEY_LAST_USB_VENDOR_ID, it) } ?: editor.remove(KEY_LAST_USB_VENDOR_ID)
        s.lastUsbProductId?.let { editor.putInt(KEY_LAST_USB_PRODUCT_ID, it) } ?: editor.remove(KEY_LAST_USB_PRODUCT_ID)
        editor.putString(KEY_LAST_USB_CHIPSET, s.lastUsbChipset?.name)
        editor.putInt(KEY_LAST_USB_BAUD, s.lastUsbBaudRate)
        editor.apply()
    }

    private fun update(transform: (AppSettings) -> AppSettings) {
        synchronized(this) {
            val next = transform(_settings.value)
            persist(next)
            _settings.value = next
        }
    }

    fun setThemeMode(mode: ThemeMode) = update { it.copy(themeMode = mode) }
    fun setRailSide(side: RailSide) = update { it.copy(railSide = side) }
    fun setVehicle(s: AppSettings) = update {
        it.withVehicleEdits(
            vehicleName = s.vehicleName, displacementCc = s.displacementCc, cylinders = s.cylinders,
            fuelBlend = s.fuelBlend, volumetricEfficiency = s.volumetricEfficiency, calibrationFactor = s.calibrationFactor,
        )
    }
    fun setFuelPrice(price: Double, currency: String) = update { it.copy(fuelPricePerLitre = price, currencySymbol = currency.trim().ifBlank { "₹" }.take(4)) }
    fun setGaugeAndAlerts(
        gaugeMaxLph: Double = _settings.value.gaugeMaxLph,
        coolantWarnC: Double = _settings.value.coolantWarnC,
        coolantCriticalC: Double = _settings.value.coolantCriticalC,
        voltageLowV: Double = _settings.value.voltageLowV,
        voltageHighV: Double = _settings.value.voltageHighV,
        rpmHigh: Double = _settings.value.rpmHigh,
    ) = update {
        it.copy(
            gaugeMaxLph = gaugeMaxLph, coolantWarnC = coolantWarnC,
            coolantCriticalC = coolantCriticalC.coerceAtLeast(coolantWarnC + 1.0),
            voltageLowV = voltageLowV, voltageHighV = voltageHighV.coerceAtLeast(voltageLowV + 0.5),
            rpmHigh = rpmHigh,
        )
    }

    /** Bluetooth Classic compatibility helper; stores the same target data as [rememberTarget]. */
    fun rememberAdapter(address: String, name: String) =
        rememberTarget(AdapterTarget.BluetoothClassic(address, name))

    /** Remembers the selected target (and enables launch reconnect) without altering backup data. */
    fun rememberTarget(target: AdapterTarget) = update { current -> current.rememberingTarget(target) }

    fun clearAutoReconnect() = update { it.copy(autoReconnect = false) }

    fun backupMap(): Map<String, String> = BackupSettings.toMap(_settings.value)

    /** Applies a restored settings map. Returns the keys whose effective values changed. */
    fun applyBackupMap(map: Map<String, String>): Map<String, String> {
        var changed = emptyMap<String, String>()
        update { current ->
            val before = BackupSettings.toMap(current)
            val next = BackupSettings.applyMap(current, map)
            val after = BackupSettings.toMap(next)
            changed = after.filter { (k, v) -> map.containsKey(k) && before[k] != v }
            next
        }
        return changed
    }

    companion object {
        private const val PREFS_NAME = "volt_settings"
        private const val KEY_LAST_ADDRESS = "adapter_last_address"
        private const val KEY_LAST_NAME = "adapter_last_name"
        private const val KEY_AUTO_RECONNECT = "adapter_auto_reconnect"
        private const val KEY_LAST_TRANSPORT = "adapter_target_transport"
        private const val KEY_LAST_BLE_PROFILE = "adapter_target_ble_profile"
        private const val KEY_LAST_WIFI_HOST = "adapter_target_wifi_host"
        private const val KEY_LAST_WIFI_PORT = "adapter_target_wifi_port"
        private const val KEY_LAST_WIFI_TIMEOUT_MS = "adapter_target_wifi_timeout_ms"
        private const val KEY_LAST_USB_DEVICE_NAME = "adapter_target_usb_device_name"
        private const val KEY_LAST_USB_VENDOR_ID = "adapter_target_usb_vendor_id"
        private const val KEY_LAST_USB_PRODUCT_ID = "adapter_target_usb_product_id"
        private const val KEY_LAST_USB_CHIPSET = "adapter_target_usb_chipset"
        private const val KEY_LAST_USB_BAUD = "adapter_target_usb_baud"
    }
}
