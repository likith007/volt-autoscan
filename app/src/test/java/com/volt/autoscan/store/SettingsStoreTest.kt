package com.volt.autoscan.store

import android.content.SharedPreferences
import com.volt.autoscan.AccentChoice
import com.volt.autoscan.AppSettings
import com.volt.autoscan.BackupSettings
import com.volt.autoscan.DashboardStyle
import com.volt.autoscan.RailSide
import com.volt.autoscan.ThemeMode
import com.volt.autoscan.data.VehicleEntity
import com.volt.autoscan.fuel.FuelBlend
import com.volt.autoscan.obd.AdapterTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Deterministic in-memory SharedPreferences; no Android framework or Robolectric needed. */
private class FakeSharedPreferences : SharedPreferences {
    private val values = LinkedHashMap<String, Any>()

    override fun getAll(): MutableMap<String, *> = LinkedHashMap(values)
    override fun getString(key: String, defValue: String?): String? = values[key] as? String ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
        (values[key] as? Set<String>)?.toMutableSet() ?: defValues
    override fun getInt(key: String, defValue: Int): Int = values[key] as? Int ?: defValue
    override fun getLong(key: String, defValue: Long): Long = values[key] as? Long ?: defValue
    override fun getFloat(key: String, defValue: Float): Float = values[key] as? Float ?: defValue
    override fun getBoolean(key: String, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue
    override fun contains(key: String): Boolean = values.containsKey(key)
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val updates = LinkedHashMap<String, Any?>()
        private val removals = HashSet<String>()
        private var clearFirst = false

        private fun put(key: String, value: Any?): SharedPreferences.Editor {
            removals.remove(key)
            if (value == null) updates.remove(key) else updates[key] = value
            return this
        }

        override fun putString(key: String, value: String?): SharedPreferences.Editor = put(key, value)
        override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor =
            put(key, values?.toSet())
        override fun putInt(key: String, value: Int): SharedPreferences.Editor = put(key, value)
        override fun putLong(key: String, value: Long): SharedPreferences.Editor = put(key, value)
        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = put(key, value)
        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = put(key, value)
        override fun remove(key: String): SharedPreferences.Editor {
            updates.remove(key)
            removals.add(key)
            return this
        }
        override fun clear(): SharedPreferences.Editor {
            updates.clear()
            removals.clear()
            clearFirst = true
            return this
        }
        override fun commit(): Boolean {
            synchronized(values) {
                if (clearFirst) values.clear()
                for (k in removals) values.remove(k)
                for ((k, v) in updates) if (v != null) values[k] = v
            }
            return true
        }
        override fun apply() { commit() }
    }
}

class SettingsStoreTest {

    @Test fun defaultsAndLegacyMigrationFlagAreDeterministic() {
        val prefs = FakeSharedPreferences()
        val store = SettingsStore(prefs)
        assertEquals(AppSettings(), store.settings.value)
        assertNull(store.activeVehicle.value)
        assertFalse(store.hasStoredVehiclePrefs())
        assertFalse(store.needsLegacyVehicleMigration())

        // Simulate a v1 install with persisted vehicle settings.
        val legacy = FakeSharedPreferences()
        legacy.edit()
            .putString(BackupSettings.KEY_VEHICLE_NAME, "Old i20")
            .putString(BackupSettings.KEY_THEME, "DAY")
            .commit()
        val migrated = SettingsStore(legacy)
        assertEquals("Old i20", migrated.settings.value.vehicleName)
        assertEquals(ThemeMode.DAY, migrated.settings.value.themeMode)
        assertTrue(migrated.hasStoredVehiclePrefs())
        assertTrue(migrated.needsLegacyVehicleMigration())
        migrated.markLegacyVehicleMigrated()
        assertFalse(migrated.needsLegacyVehicleMigration())
        // A new process sees the one-time marker and will not overwrite later Room edits.
        assertFalse(SettingsStore(legacy).needsLegacyVehicleMigration())
        assertTrue(migrated.legacyMigrationDone())
    }

    @Test fun syncVehicleReplacesOnlyVehicleFieldsAndKeepsGlobalsAndAdapterTarget() {
        val prefs = FakeSharedPreferences()
        val store = SettingsStore(prefs)
        store.setThemeMode(ThemeMode.DAY)
        store.setRailSide(RailSide.LEFT)
        rememberTargetPreserved(store)

        val vehicle = VehicleEntity(
            id = 2, name = "Scooter", displacementCc = 150.0, cylinders = 1, fuelBlend = "E20",
            volumetricEfficiency = 0.70, calibrationFactor = 1.10, fuelPricePerLitre = 105.5,
            currencySymbol = "$", gaugeMaxLph = 12.0, coolantWarnC = 95.0, coolantCriticalC = 110.0,
            voltageLowV = 12.0, voltageHighV = 15.0, rpmHigh = 6000.0,
        )
        store.syncVehicle(vehicle)
        val s = store.settings.value
        assertEquals(vehicle, store.activeVehicle.value)
        assertEquals("Scooter", s.vehicleName)
        assertEquals(150.0, s.displacementCc, 0.0)
        assertEquals(1, s.cylinders)
        assertEquals(FuelBlend.E20, s.fuelBlend)
        assertEquals(0.70, s.volumetricEfficiency, 0.0)
        assertEquals(1.10, s.calibrationFactor, 0.0)
        assertEquals(105.5, s.fuelPricePerLitre, 0.0)
        assertEquals("$", s.currencySymbol)
        assertEquals(12.0, s.gaugeMaxLph, 0.0)
        assertEquals(95.0, s.coolantWarnC, 0.0)
        assertEquals(110.0, s.coolantCriticalC, 0.0)
        assertEquals(12.0, s.voltageLowV, 0.0)
        assertEquals(15.0, s.voltageHighV, 0.0)
        assertEquals(6000.0, s.rpmHigh, 0.0)
        // Globals and remembered adapter target live outside the vehicle row.
        assertEquals(ThemeMode.DAY, s.themeMode)
        assertEquals(RailSide.LEFT, s.railSide)
        assertEquals("AA:BB:CC:DD:EE:01", s.lastAdapterAddress)
        assertEquals("BLE ELM", s.lastAdapterName)
        assertTrue(s.autoReconnect)
        // Persisted for the next process.
        val reloaded = SettingsStore(prefs).settings.value
        assertEquals(vehicle.name, reloaded.vehicleName)
        assertEquals(ThemeMode.DAY, reloaded.themeMode)
        assertEquals(RailSide.LEFT, reloaded.railSide)

        // Clearing the active vehicle leaves the cached vehicle fields and globals untouched.
        store.syncVehicle(null)
        assertNull(store.activeVehicle.value)
        assertEquals(s, store.settings.value)
        // Unknown blend names fall back to the default instead of crashing.
        store.syncVehicle(vehicle.copy(fuelBlend = "E85"))
        assertEquals(FuelBlend.E10, store.settings.value.fuelBlend)
    }

    private fun rememberTargetPreserved(store: SettingsStore) {
        store.rememberTarget(AdapterTarget.Ble("AA:BB:CC:DD:EE:01", "BLE ELM", "ffe0-ffe1"))
    }

    @Test fun schemaV2BackupMapAppliesOnlyGlobalDisplaySettings() {
        val desired = AppSettings(
            vehicleName = "Restored car", displacementCc = 2000.0, cylinders = 6, fuelBlend = FuelBlend.E20,
            volumetricEfficiency = 0.90, calibrationFactor = 1.20, fuelPricePerLitre = 100.0,
            currencySymbol = "€", themeMode = ThemeMode.DAY, accentChoice = AccentChoice.SAPPHIRE, railSide = RailSide.LEFT,
            gaugeMaxLph = 40.0, coolantWarnC = 90.0, coolantCriticalC = 105.0,
            voltageLowV = 11.0, voltageHighV = 16.0, rpmHigh = 6500.0,
        )
        val prefs = FakeSharedPreferences()
        val store = SettingsStore(prefs)
        val map = BackupSettings.toMap(desired)

        val changed = store.applyBackupMap(map, applyVehicleFields = false)
        assertEquals(setOf(BackupSettings.KEY_THEME, BackupSettings.KEY_ACCENT, BackupSettings.KEY_RAIL_SIDE), changed.keys)
        assertEquals(ThemeMode.DAY, store.settings.value.themeMode)
        assertEquals(AccentChoice.SAPPHIRE, store.settings.value.accentChoice)
        assertEquals(RailSide.LEFT, store.settings.value.railSide)
        // Vehicle profile, fuel assumptions and thresholds are never overwritten by a v2 restore.
        assertEquals(AppSettings().vehicleName, store.settings.value.vehicleName)
        assertEquals(AppSettings().displacementCc, store.settings.value.displacementCc, 0.0)
        assertEquals(AppSettings().fuelBlend, store.settings.value.fuelBlend)
        assertEquals(AppSettings().fuelPricePerLitre, store.settings.value.fuelPricePerLitre, 0.0)
        assertEquals(AppSettings().currencySymbol, store.settings.value.currencySymbol)
        assertEquals(AppSettings().gaugeMaxLph, store.settings.value.gaugeMaxLph, 0.0)
        assertEquals(AppSettings().coolantWarnC, store.settings.value.coolantWarnC, 0.0)
        assertEquals(AppSettings().rpmHigh, store.settings.value.rpmHigh, 0.0)
        assertEquals(ThemeMode.DAY, SettingsStore(prefs).settings.value.themeMode)
        // Re-applying same values reports no changes.
        assertTrue(store.applyBackupMap(map, applyVehicleFields = false).isEmpty())
    }

    @Test fun legacyV1BackupMapAppliesFullVehicleAndDisplaySettings() {
        val desired = AppSettings(
            vehicleName = "Restored car", displacementCc = 2000.0, cylinders = 6, fuelBlend = FuelBlend.E20,
            volumetricEfficiency = 0.90, calibrationFactor = 1.20, fuelPricePerLitre = 100.0,
            currencySymbol = "€", themeMode = ThemeMode.DAY, accentChoice = AccentChoice.SAPPHIRE, railSide = RailSide.LEFT,
            gaugeMaxLph = 40.0, coolantWarnC = 90.0, coolantCriticalC = 108.0,
            voltageLowV = 11.0, voltageHighV = 16.0, rpmHigh = 6500.0,
            dashboardStyle = DashboardStyle.MINIMAL_NUMBERS, demoMode = true, alertChime = false,
            alertMuted = true, tankCapacityL = 52.0, economyScaleMaxKmPerL = 40.0,
        )
        val prefs = FakeSharedPreferences()
        val store = SettingsStore(prefs)
        val changed = store.applyBackupMap(BackupSettings.toMap(desired), applyVehicleFields = true)
        assertEquals(BackupSettings.toMap(desired).keys, changed.keys)
        val s = store.settings.value
        assertEquals(desired.vehicleName, s.vehicleName)
        assertEquals(desired.displacementCc, s.displacementCc, 0.0)
        assertEquals(desired.cylinders, s.cylinders)
        assertEquals(desired.fuelBlend, s.fuelBlend)
        assertEquals(desired.volumetricEfficiency, s.volumetricEfficiency, 0.0)
        assertEquals(desired.calibrationFactor, s.calibrationFactor, 0.0)
        assertEquals(desired.fuelPricePerLitre, s.fuelPricePerLitre, 0.0)
        assertEquals(desired.currencySymbol, s.currencySymbol)
        assertEquals(desired.themeMode, s.themeMode)
        assertEquals(desired.accentChoice, s.accentChoice)
        assertEquals(desired.railSide, s.railSide)
        assertEquals(desired.gaugeMaxLph, s.gaugeMaxLph, 0.0)
        assertEquals(desired.coolantWarnC, s.coolantWarnC, 0.0)
        assertEquals(desired.coolantCriticalC, s.coolantCriticalC, 0.0)
        assertEquals(desired.voltageLowV, s.voltageLowV, 0.0)
        assertEquals(desired.voltageHighV, s.voltageHighV, 0.0)
        assertEquals(desired.rpmHigh, s.rpmHigh, 0.0)
        assertEquals(desired.dashboardStyle, s.dashboardStyle)
        assertEquals(desired.demoMode, s.demoMode)
        assertEquals(desired.alertChime, s.alertChime)
        assertEquals(desired.alertMuted, s.alertMuted)
        assertEquals(desired.tankCapacityL, s.tankCapacityL, 0.0)
        assertEquals(desired.economyScaleMaxKmPerL, s.economyScaleMaxKmPerL, 0.0)
        // Invalid values in a map are ignored rather than corrupting stored settings.
        val ignored = store.applyBackupMap(mapOf(
            BackupSettings.KEY_DISPLACEMENT to "1",
            BackupSettings.KEY_THEME to "NEON",
            BackupSettings.KEY_RPM_HIGH to "NaN",
        ), applyVehicleFields = false)
        assertTrue(ignored.isEmpty())
        assertEquals(desired.displacementCc, store.settings.value.displacementCc, 0.0)
        assertEquals(desired.themeMode, store.settings.value.themeMode)
    }

    @Test fun restoreSnapshotRollsBackSettingsAndPersistedPrefs() {
        val prefs = FakeSharedPreferences()
        val store = SettingsStore(prefs)
        val before = store.settings.value
        store.applyBackupMap(mapOf(
            BackupSettings.KEY_VEHICLE_NAME to "Changed",
            BackupSettings.KEY_THEME to "DAY",
            BackupSettings.KEY_RAIL_SIDE to "LEFT",
        ))
        assertTrue(store.settings.value != before)
        store.restoreSnapshot(before)
        assertEquals(before, store.settings.value)
        assertEquals(before, SettingsStore(prefs).settings.value)
    }
}
