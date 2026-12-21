package com.volt.autoscan.store

import android.content.Context
import android.content.SharedPreferences
import com.volt.autoscan.AccentChoice
import com.volt.autoscan.AppSettings
import com.volt.autoscan.BackupSettings
import com.volt.autoscan.DashboardStyle
import com.volt.autoscan.RailSide
import com.volt.autoscan.ThemeMode
import com.volt.autoscan.applyToSettings
import com.volt.autoscan.data.VehicleEntity
import com.volt.autoscan.obd.AdapterTarget
import com.volt.autoscan.obd.BleProfileRegistry
import com.volt.autoscan.obd.TransportKind
import com.volt.autoscan.obd.UsbSerialChipsetId
import com.volt.autoscan.rememberingTarget
import com.volt.autoscan.telemetry.SettingsValidator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * SharedPreferences-backed settings store exposing a StateFlow. Vehicle-scoped fields are a cache
 * of the active Room vehicle; [syncVehicle] is the only supported way to replace them. Global
 * theme/rail/adapter selection is persisted here. Values are validated on write and corrupt
 * preference entries fall back to defaults instead of crashing startup.
 */
class SettingsStore internal constructor(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    )

    private val lock = Any()
    private val _settings = MutableStateFlow(loadDefensively())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _activeVehicle = MutableStateFlow<VehicleEntity?>(null)
    val activeVehicle: StateFlow<VehicleEntity?> = _activeVehicle.asStateFlow()

    private fun loadDefensively(): AppSettings = runCatching { load() }.getOrElse { AppSettings() }

    private fun load(): AppSettings {
        val base = AppSettings()
        val map = BackupSettings.toMap(base).toMutableMap()
        for (key in map.keys) {
            val value = safeString(key) ?: continue
            map[key] = value
        }
        var s = BackupSettings.applyMap(base, map)
        val storedProfile = safeString(KEY_LAST_BLE_PROFILE)
        val storedChipset = safeString(KEY_LAST_USB_CHIPSET)
        val storedTransport = safeString(KEY_LAST_TRANSPORT)
        s = s.copy(
            lastAdapterAddress = safeString(KEY_LAST_ADDRESS),
            lastAdapterName = safeString(KEY_LAST_NAME),
            autoReconnect = safeBoolean(KEY_AUTO_RECONNECT, false),
            lastTransportKind = TransportKind.entries.firstOrNull { it.name == storedTransport }
                ?: TransportKind.BLUETOOTH_CLASSIC,
            lastBleProfileId = storedProfile?.takeIf {
                it == BleProfileRegistry.AUTO_PROFILE_ID || BleProfileRegistry.profileById(it) != null
            } ?: BleProfileRegistry.AUTO_PROFILE_ID,
            lastWifiHost = safeString(KEY_LAST_WIFI_HOST),
            lastWifiPort = safeInt(KEY_LAST_WIFI_PORT, AdapterTarget.DEFAULT_PORT),
            lastWifiTimeoutMs = safeInt(KEY_LAST_WIFI_TIMEOUT_MS, AdapterTarget.DEFAULT_TIMEOUT_MS),
            lastUsbDeviceName = safeString(KEY_LAST_USB_DEVICE_NAME),
            lastUsbVendorId = safeInt(KEY_LAST_USB_VENDOR_ID, -1).takeIf { it in 0..0xFFFF },
            lastUsbProductId = safeInt(KEY_LAST_USB_PRODUCT_ID, -1).takeIf { it in 0..0xFFFF },
            lastUsbChipset = UsbSerialChipsetId.entries.firstOrNull { it.name == storedChipset },
            lastUsbBaudRate = safeInt(KEY_LAST_USB_BAUD, AdapterTarget.DEFAULT_USB_BAUD),
        )
        return s
    }

    private fun safeString(key: String): String? = runCatching { prefs.getString(key, null) }.getOrNull()
    private fun safeBoolean(key: String, default: Boolean): Boolean = runCatching { prefs.getBoolean(key, default) }.getOrDefault(default)
    private fun safeInt(key: String, default: Int): Int = runCatching { prefs.getInt(key, default) }.getOrDefault(default)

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
        // commit() keeps the on-disk copy in step with the in-memory value; the preference file is tiny.
        runCatching { editor.commit() }
    }

    private fun update(transform: (AppSettings) -> AppSettings): Boolean = synchronized(lock) {
        val current = _settings.value
        val next = transform(current)
        if (next == current) return@synchronized false
        persist(next)
        _settings.value = next
        true
    }

    /** Replaces vehicle-scoped fields from the authoritative Room row without touching globals. */
    fun syncVehicle(vehicle: VehicleEntity?) {
        synchronized(lock) {
            _activeVehicle.value = vehicle
            if (vehicle == null) return
            val next = vehicle.applyToSettings(_settings.value)
            if (next != _settings.value) {
                persist(next)
                _settings.value = next
            }
        }
    }

    /** True when v1 vehicle settings exist in prefs and have not yet been imported into Room. */
    fun needsLegacyVehicleMigration(): Boolean =
        !legacyMigrationDone() && hasStoredVehiclePrefs()

    fun legacyMigrationDone(): Boolean =
        runCatching { prefs.getBoolean(KEY_LEGACY_VEHICLE_MIGRATED, false) }.getOrDefault(false)

    fun markLegacyVehicleMigrated() {
        runCatching { prefs.edit().putBoolean(KEY_LEGACY_VEHICLE_MIGRATED, true).commit() }
    }

    /** True when this install has v1 vehicle settings in SharedPreferences that should seed Room. */
    fun hasStoredVehiclePrefs(): Boolean =
        BackupSettings.toMap(AppSettings()).keys.any { key -> safeString(key) != null }

    fun setThemeMode(mode: ThemeMode): Boolean = update { it.copy(themeMode = mode) }

    fun setAccentChoice(accent: AccentChoice): Boolean = update { it.copy(accentChoice = accent) }

    fun setRailSide(side: RailSide): Boolean = update { it.copy(railSide = side) }

    fun setDashboardStyle(style: DashboardStyle): Boolean = update { it.copy(dashboardStyle = style) }

    fun setDemoMode(enabled: Boolean): Boolean = update { it.copy(demoMode = enabled) }

    fun setAlertSound(chime: Boolean, muted: Boolean): Boolean = update { it.copy(alertChime = chime, alertMuted = muted) }

    fun setTankCapacity(litres: Double): Boolean = update {
        if (!SettingsValidator.validTankCapacity(litres)) it else it.copy(tankCapacityL = litres)
    }

    fun setEconomyScaleMax(kmPerL: Double): Boolean = update {
        if (!SettingsValidator.validEconomyScale(kmPerL)) it else it.copy(economyScaleMaxKmPerL = kmPerL)
    }

    fun setVehicle(s: AppSettings): Boolean = update { current ->
        val valid = SettingsValidator.validDisplacement(s.displacementCc) &&
            SettingsValidator.validCylinders(s.cylinders) &&
            SettingsValidator.validVe(s.volumetricEfficiency) &&
            SettingsValidator.validCalibration(s.calibrationFactor) &&
            s.vehicleName.isNotBlank()
        if (!valid) current else current.withVehicleEdits(
            vehicleName = s.vehicleName,
            displacementCc = s.displacementCc,
            cylinders = s.cylinders,
            fuelBlend = s.fuelBlend,
            fuelKind = s.fuelKind,
            brand = s.brand,
            model = s.model,
            modelYear = s.modelYear,
            catalogueVehicleId = s.catalogueVehicleId,
            catalogueSource = s.catalogueSource,
            catalogueProvenance = s.catalogueProvenance,
            isCustomVehicle = s.isCustomVehicle,
            displacementSource = s.displacementSource,
            catalogueDisplacementCc = s.catalogueDisplacementCc,
            volumetricEfficiency = s.volumetricEfficiency,
            calibrationFactor = s.calibrationFactor,
        )
    }

    fun setFuelPrice(price: Double, currency: String): Boolean = update {
        if (!SettingsValidator.validPrice(price)) it
        else it.copy(fuelPricePerLitre = price, currencySymbol = currency.trim().ifBlank { "₹" }.take(4))
    }

    fun setGaugeAndAlerts(
        gaugeMaxLph: Double = _settings.value.gaugeMaxLph,
        coolantWarnC: Double = _settings.value.coolantWarnC,
        coolantCriticalC: Double = _settings.value.coolantCriticalC,
        voltageLowV: Double = _settings.value.voltageLowV,
        voltageHighV: Double = _settings.value.voltageHighV,
        rpmHigh: Double = _settings.value.rpmHigh,
    ): Boolean = update {
        val valid = SettingsValidator.validGaugeMax(gaugeMaxLph) &&
            SettingsValidator.validCoolantWarn(coolantWarnC) &&
            SettingsValidator.validCoolantCritical(coolantCriticalC) &&
            SettingsValidator.validVoltage(voltageLowV) &&
            SettingsValidator.validVoltage(voltageHighV) &&
            SettingsValidator.validRpmHigh(rpmHigh) &&
            coolantCriticalC > coolantWarnC && voltageHighV > voltageLowV
        if (!valid) {
            it
        } else {
            it.copy(
                gaugeMaxLph = gaugeMaxLph, coolantWarnC = coolantWarnC,
                coolantCriticalC = coolantCriticalC,
                voltageLowV = voltageLowV, voltageHighV = voltageHighV,
                rpmHigh = rpmHigh,
            )
        }
    }

    /** Bluetooth Classic compatibility helper; stores the same target data as [rememberTarget]. */
    fun rememberAdapter(address: String, name: String) =
        rememberTarget(AdapterTarget.BluetoothClassic(address, name))

    /** Remembers the selected target (and enables launch reconnect) without altering backup data. */
    fun rememberTarget(target: AdapterTarget): Boolean = update { current -> current.rememberingTarget(target) }

    fun clearAutoReconnect(): Boolean = update { it.copy(autoReconnect = false) }

    fun backupMap(): Map<String, String> = BackupSettings.toMap(_settings.value)

    /**
     * Applies a restored settings map. When [applyVehicleFields] is false only global display
     * settings (theme and rail side) are accepted; schema v2 vehicle profiles live in Room and are
     * never overwritten by restore. Returns every effective key whose value changed.
     */
    fun applyBackupMap(map: Map<String, String>, applyVehicleFields: Boolean = true): Map<String, String> {
        var changed: Map<String, String> = emptyMap()
        val effectiveMap = if (applyVehicleFields) map else map.filterKeys { it in BackupSettings.globalKeys }
        synchronized(lock) {
            val current = _settings.value
            val before = BackupSettings.toMap(current)
            val next = BackupSettings.applyMap(current, effectiveMap)
            val after = BackupSettings.toMap(next)
            changed = after.filter { (k, v) -> before[k] != v }
            if (next != current) {
                persist(next)
                _settings.value = next
            }
        }
        return changed
    }

    /**
     * Restores a previously captured immutable snapshot. Used to roll back an in-memory/prefs
     * settings update when the enclosing database restore transaction fails to commit.
     */
    fun restoreSnapshot(snapshot: AppSettings) {
        synchronized(lock) {
            if (_settings.value == snapshot) return
            persist(snapshot)
            _settings.value = snapshot
        }
    }

    companion object {
        private const val PREFS_NAME = "volt_settings"
        private const val KEY_LEGACY_VEHICLE_MIGRATED = "vehicle_legacy_prefs_imported"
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
