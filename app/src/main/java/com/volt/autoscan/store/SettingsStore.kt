package com.volt.autoscan.store

import android.content.Context
import com.volt.autoscan.AppSettings
import com.volt.autoscan.BackupSettings
import com.volt.autoscan.RailSide
import com.volt.autoscan.ThemeMode
import com.volt.autoscan.fuel.FuelBlend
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
        s = s.copy(
            lastAdapterAddress = prefs.getString(KEY_LAST_ADDRESS, null),
            lastAdapterName = prefs.getString(KEY_LAST_NAME, null),
            autoReconnect = prefs.getBoolean(KEY_AUTO_RECONNECT, false),
        )
        return s
    }

    private fun persist(s: AppSettings) {
        val editor = prefs.edit()
        for ((key, value) in BackupSettings.toMap(s)) editor.putString(key, value)
        editor.putString(KEY_LAST_ADDRESS, s.lastAdapterAddress)
        editor.putString(KEY_LAST_NAME, s.lastAdapterName)
        editor.putBoolean(KEY_AUTO_RECONNECT, s.autoReconnect)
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

    fun rememberAdapter(address: String, name: String) = update {
        it.copy(lastAdapterAddress = address, lastAdapterName = name, autoReconnect = true)
    }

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
    }
}
