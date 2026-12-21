package com.volt.autoscan

import com.volt.autoscan.fuel.FuelAssumptions
import com.volt.autoscan.fuel.FuelBlend
import com.volt.autoscan.obd.AdapterTarget
import com.volt.autoscan.obd.BleProfileRegistry
import com.volt.autoscan.obd.TransportKind
import com.volt.autoscan.obd.UsbSerialChipsetId
import com.volt.autoscan.obd.WifiEndpoint
import com.volt.autoscan.telemetry.SettingsValidator

enum class ThemeMode(val label: String) {
    NIGHT("Night"), DAY("Day"), STEALTH("Stealth")
}

enum class RailSide(val label: String) {
    RIGHT("Right (default, RHD)"), LEFT("Left")
}

/** Royal Obsidian accent choice. Royal Champagne Gold is the default; Electric Sapphire is the alternative. */
enum class AccentChoice(val label: String) {
    GOLD("Royal Champagne Gold"), SAPPHIRE("Electric Sapphire")
}

/** DRIVE dashboard presentation. Royal micro-meters is the default; Minimal shows tabular numbers only. */
enum class DashboardStyle(val label: String) {
    ROYAL_MICRO_METERS("Royal Micro-Meters"), MINIMAL_NUMBERS("Minimal Numbers")
}

/**
 * Immutable user settings. Verified automotive defaults target the default vehicle:
 * 2011 Hyundai i20 PB 1.2 Kappa MPI, 1197 cc, 4 cylinders, petrol, VE 80–85%.
 */
data class AppSettings(
    val vehicleName: String = DEFAULT_VEHICLE_NAME,
    val displacementCc: Double = VehicleProfiles.default.defaultDisplacementCc,
    val cylinders: Int = VehicleProfiles.default.defaultCylinders,
    val fuelBlend: FuelBlend = VehicleProfiles.default.defaultFuelBlend,
    /** Catalogue-level fuel identity, independent of the petrol blend used by 2.0 calculations. */
    val fuelKind: VehicleFuelKind = VehicleFuelKind.PETROL,
    /** 2.1 simplified catalogue identity. Stored per vehicle; blank brand/model/year is valid for manual entries. */
    val brand: String = "Hyundai",
    val model: String = "i20 (PB)",
    val modelYear: Int = 2011,
    val catalogueVehicleId: String = "hyundai-i20-pb-2011-petrol-1197",
    val catalogueSource: String = "VOLT bundled catalogue v1",
    val catalogueProvenance: String = "THIRD_PARTY",
    val isCustomVehicle: Boolean = false,
    val displacementSource: String = "CATALOGUE",
    val catalogueDisplacementCc: Double = 1197.0,
    val volumetricEfficiency: Double = VehicleProfiles.default.defaultVolumetricEfficiency,
    val calibrationFactor: Double = VehicleProfiles.default.defaultCalibrationFactor,
    val fuelPricePerLitre: Double = 0.0,
    val currencySymbol: String = "₹",
    val tankCapacityL: Double = 45.0,
    val themeMode: ThemeMode = ThemeMode.NIGHT,
    val accentChoice: AccentChoice = AccentChoice.GOLD,
    val railSide: RailSide = RailSide.RIGHT,
    val dashboardStyle: DashboardStyle = DashboardStyle.ROYAL_MICRO_METERS,
    /** Isolated demonstration state: no Room writes and no vehicle data are used while active. */
    val demoMode: Boolean = false,
    val alertChime: Boolean = true,
    val alertMuted: Boolean = false,
    /** Hero fuel-economy scale maximum in km/L (default 50). Display scaling only. */
    val economyScaleMaxKmPerL: Double = 50.0,
    val gaugeMaxLph: Double = 30.0,
    val coolantWarnC: Double = 100.0,
    val coolantCriticalC: Double = 105.0,
    val voltageLowV: Double = 11.8,
    val voltageHighV: Double = 15.2,
    val rpmHigh: Double = 5500.0,
    val lastAdapterAddress: String? = null,
    val lastAdapterName: String? = null,
    val autoReconnect: Boolean = false,
    // Selected adapter target (not included in backup files). Kept separate from lastAdapterAddress
    // so existing Bluetooth Classic reconnect behaviour and backups stay compatible.
    val lastTransportKind: TransportKind = TransportKind.BLUETOOTH_CLASSIC,
    val lastBleProfileId: String = BleProfileRegistry.AUTO_PROFILE_ID,
    val lastWifiHost: String? = null,
    val lastWifiPort: Int = AdapterTarget.DEFAULT_PORT,
    val lastWifiTimeoutMs: Int = AdapterTarget.DEFAULT_TIMEOUT_MS,
    val lastUsbDeviceName: String? = null,
    val lastUsbVendorId: Int? = null,
    val lastUsbProductId: Int? = null,
    val lastUsbChipset: UsbSerialChipsetId? = null,
    val lastUsbBaudRate: Int = AdapterTarget.DEFAULT_USB_BAUD,
    /** Optional user-verified limits synced from the active vehicle. Null = unknown/unverified. */
    val verifiedRedlineRpm: Int? = null,
    val verifiedCoolantWarnC: Int? = null,
    val verifiedCoolantCriticalC: Int? = null,
    val localPhotoUri: String? = null,
) {
    fun fuelAssumptions(): FuelAssumptions = FuelAssumptions(
        displacementCc = displacementCc,
        cylinders = cylinders,
        fuelKind = fuelKind.toCoreFuelKind(),
        fuelBlend = fuelBlend,
        volumetricEfficiency = volumetricEfficiency,
        calibrationFactor = calibrationFactor,
        fuelPricePerLitre = fuelPricePerLitre,
        currencySymbol = currencySymbol,
        tankCapacityL = tankCapacityL,
    )

    fun withVehicleEdits(
        vehicleName: String = this.vehicleName,
        displacementCc: Double = this.displacementCc,
        cylinders: Int = this.cylinders,
        fuelBlend: FuelBlend = this.fuelBlend,
        fuelKind: VehicleFuelKind = this.fuelKind,
        brand: String = this.brand,
        model: String = this.model,
        modelYear: Int = this.modelYear,
        catalogueVehicleId: String = this.catalogueVehicleId,
        catalogueSource: String = this.catalogueSource,
        catalogueProvenance: String = this.catalogueProvenance,
        isCustomVehicle: Boolean = this.isCustomVehicle,
        displacementSource: String = this.displacementSource,
        catalogueDisplacementCc: Double = this.catalogueDisplacementCc,
        volumetricEfficiency: Double = this.volumetricEfficiency,
        calibrationFactor: Double = this.calibrationFactor,
    ): AppSettings = copy(
        vehicleName = vehicleName.trim().ifBlank { DEFAULT_VEHICLE_NAME },
        displacementCc = displacementCc,
        cylinders = cylinders,
        fuelBlend = fuelBlend,
        fuelKind = fuelKind,
        brand = brand,
        model = model,
        modelYear = modelYear,
        catalogueVehicleId = catalogueVehicleId,
        catalogueSource = catalogueSource,
        catalogueProvenance = catalogueProvenance,
        isCustomVehicle = isCustomVehicle,
        displacementSource = displacementSource,
        catalogueDisplacementCc = catalogueDisplacementCc,
        volumetricEfficiency = volumetricEfficiency,
        calibrationFactor = calibrationFactor,
    )

    companion object {
        const val DEFAULT_VEHICLE_NAME = "2011 Hyundai i20 PB 1.2 Kappa MPI"
    }
}

/** Whitelisted settings serialization for backup files (v1). Unknown keys are ignored on restore. */
object BackupSettings {
    const val KEY_VEHICLE_NAME = "vehicle_name"
    const val KEY_DISPLACEMENT = "displacement_cc"
    const val KEY_CYLINDERS = "cylinders"
    const val KEY_FUEL_BLEND = "fuel_blend"
    const val KEY_VE = "volumetric_efficiency"
    const val KEY_CALIBRATION = "calibration_factor"
    const val KEY_FUEL_PRICE = "fuel_price_per_litre"
    const val KEY_CURRENCY = "currency_symbol"
    const val KEY_THEME = "theme"
    const val KEY_ACCENT = "accent_choice"
    const val KEY_RAIL_SIDE = "rail_side"
    const val KEY_GAUGE_MAX = "gauge_max_lph"
    const val KEY_COOLANT_WARN = "alert_coolant_warn_c"
    const val KEY_COOLANT_CRIT = "alert_coolant_critical_c"
    const val KEY_VOLTAGE_LOW = "alert_voltage_low_v"
    const val KEY_VOLTAGE_HIGH = "alert_voltage_high_v"
    const val KEY_RPM_HIGH = "alert_rpm_high"
    const val KEY_DASHBOARD_STYLE = "dashboard_style"
    const val KEY_DEMO_MODE = "demo_mode"
    const val KEY_ALERT_CHIME = "alert_chime"
    const val KEY_ALERT_MUTED = "alert_muted"
    const val KEY_TANK_CAPACITY = "tank_capacity_l"
    const val KEY_ECONOMY_SCALE_MAX = "economy_scale_max_km_per_l"

    val globalKeys: Set<String> = setOf(
        KEY_THEME, KEY_ACCENT, KEY_RAIL_SIDE, KEY_DASHBOARD_STYLE, KEY_DEMO_MODE,
        KEY_ALERT_CHIME, KEY_ALERT_MUTED, KEY_TANK_CAPACITY, KEY_ECONOMY_SCALE_MAX,
    )

    fun toMap(s: AppSettings): Map<String, String> = mapOf(
        KEY_VEHICLE_NAME to s.vehicleName,
        KEY_DISPLACEMENT to s.displacementCc.toString(),
        KEY_CYLINDERS to s.cylinders.toString(),
        KEY_FUEL_BLEND to s.fuelBlend.name,
        KEY_VE to s.volumetricEfficiency.toString(),
        KEY_CALIBRATION to s.calibrationFactor.toString(),
        KEY_FUEL_PRICE to s.fuelPricePerLitre.toString(),
        KEY_CURRENCY to s.currencySymbol,
        KEY_THEME to s.themeMode.name,
        KEY_ACCENT to s.accentChoice.name,
        KEY_RAIL_SIDE to s.railSide.name,
        KEY_GAUGE_MAX to s.gaugeMaxLph.toString(),
        KEY_COOLANT_WARN to s.coolantWarnC.toString(),
        KEY_COOLANT_CRIT to s.coolantCriticalC.toString(),
        KEY_VOLTAGE_LOW to s.voltageLowV.toString(),
        KEY_VOLTAGE_HIGH to s.voltageHighV.toString(),
        KEY_RPM_HIGH to s.rpmHigh.toString(),
        KEY_DASHBOARD_STYLE to s.dashboardStyle.name,
        KEY_DEMO_MODE to s.demoMode.toString(),
        KEY_ALERT_CHIME to s.alertChime.toString(),
        KEY_ALERT_MUTED to s.alertMuted.toString(),
        KEY_TANK_CAPACITY to s.tankCapacityL.toString(),
        KEY_ECONOMY_SCALE_MAX to s.economyScaleMaxKmPerL.toString(),
    )

    /** Applies only valid, in-range values; malformed entries are ignored rather than corrupting settings. */
    fun applyMap(base: AppSettings, map: Map<String, String>): AppSettings {
        var s = base
        map[KEY_VEHICLE_NAME]?.trim()?.takeIf { it.isNotEmpty() }?.let { s = s.copy(vehicleName = it.take(80)) }
        map[KEY_DISPLACEMENT]?.toDoubleOrNull()?.let { if (SettingsValidator.validDisplacement(it)) s = s.copy(displacementCc = it) }
        map[KEY_CYLINDERS]?.toIntOrNull()?.let { if (SettingsValidator.validCylinders(it)) s = s.copy(cylinders = it) }
        map[KEY_FUEL_BLEND]?.let { raw -> FuelBlend.entries.firstOrNull { it.name == raw }?.let { s = s.copy(fuelBlend = it) } }
        map[KEY_VE]?.toDoubleOrNull()?.let { if (SettingsValidator.validVe(it)) s = s.copy(volumetricEfficiency = it) }
        map[KEY_CALIBRATION]?.toDoubleOrNull()?.let { if (SettingsValidator.validCalibration(it)) s = s.copy(calibrationFactor = it) }
        map[KEY_FUEL_PRICE]?.toDoubleOrNull()?.let { if (SettingsValidator.validPrice(it)) s = s.copy(fuelPricePerLitre = it) }
        map[KEY_CURRENCY]?.trim()?.takeIf { it.isNotEmpty() }?.let { s = s.copy(currencySymbol = it.take(4)) }
        map[KEY_THEME]?.let { raw -> ThemeMode.entries.firstOrNull { it.name == raw }?.let { s = s.copy(themeMode = it) } }
        map[KEY_ACCENT]?.let { raw -> AccentChoice.entries.firstOrNull { it.name == raw }?.let { s = s.copy(accentChoice = it) } }
        map[KEY_RAIL_SIDE]?.let { raw -> RailSide.entries.firstOrNull { it.name == raw }?.let { s = s.copy(railSide = it) } }
        map[KEY_GAUGE_MAX]?.toDoubleOrNull()?.let { if (SettingsValidator.validGaugeMax(it)) s = s.copy(gaugeMaxLph = it) }
        map[KEY_COOLANT_WARN]?.toDoubleOrNull()?.let { if (SettingsValidator.validCoolantWarn(it)) s = s.copy(coolantWarnC = it) }
        map[KEY_COOLANT_CRIT]?.toDoubleOrNull()?.let { if (SettingsValidator.validCoolantCritical(it)) s = s.copy(coolantCriticalC = it) }
        map[KEY_VOLTAGE_LOW]?.toDoubleOrNull()?.let { if (SettingsValidator.validVoltage(it)) s = s.copy(voltageLowV = it) }
        map[KEY_VOLTAGE_HIGH]?.toDoubleOrNull()?.let { if (SettingsValidator.validVoltage(it)) s = s.copy(voltageHighV = it) }
        map[KEY_RPM_HIGH]?.toDoubleOrNull()?.let { if (SettingsValidator.validRpmHigh(it)) s = s.copy(rpmHigh = it) }
        map[KEY_DASHBOARD_STYLE]?.let { raw -> DashboardStyle.entries.firstOrNull { it.name == raw }?.let { s = s.copy(dashboardStyle = it) } }
        map[KEY_DEMO_MODE]?.trim()?.lowercase()?.let { if (it == "true" || it == "false") s = s.copy(demoMode = it == "true") }
        map[KEY_ALERT_CHIME]?.trim()?.lowercase()?.let { if (it == "true" || it == "false") s = s.copy(alertChime = it == "true") }
        map[KEY_ALERT_MUTED]?.trim()?.lowercase()?.let { if (it == "true" || it == "false") s = s.copy(alertMuted = it == "true") }
        map[KEY_TANK_CAPACITY]?.toDoubleOrNull()?.let { if (SettingsValidator.validTankCapacity(it)) s = s.copy(tankCapacityL = it) }
        map[KEY_ECONOMY_SCALE_MAX]?.toDoubleOrNull()?.let { if (SettingsValidator.validEconomyScale(it)) s = s.copy(economyScaleMaxKmPerL = it) }
        // Keep alert thresholds logically ordered without pushing repaired values out of range.
        if (s.coolantCriticalC <= s.coolantWarnC) {
            val repairedCritical = (s.coolantWarnC + 5.0).coerceAtMost(150.0)
            s = if (repairedCritical > s.coolantWarnC) {
                s.copy(coolantCriticalC = repairedCritical)
            } else {
                s.copy(coolantWarnC = (s.coolantCriticalC - 5.0).coerceAtLeast(60.0))
            }
        }
        if (s.voltageHighV <= s.voltageLowV) {
            s = if (s.voltageLowV < 20.0) {
                s.copy(voltageHighV = (s.voltageLowV + 1.0).coerceAtMost(20.0))
            } else {
                // Both values are already at the upper bound; repair to a valid ordered pair.
                s.copy(voltageLowV = 19.0, voltageHighV = 20.0)
            }
        }
        return s
    }
}


/**
 * Reconstructs the last persisted adapter target for launch reconnect. Returns null when the
 * stored target is incomplete, unsupported or fails current validation (for example a non-local
 * Wi-Fi host); nothing is auto-connected in that case.
 */
fun AppSettings.lastAdapterTarget(): AdapterTarget? = when (lastTransportKind) {
    TransportKind.BLUETOOTH_CLASSIC -> {
        val address = lastAdapterAddress?.trim().orEmpty()
        if (address.isEmpty()) null else AdapterTarget.BluetoothClassic(address, lastAdapterName?.trim().orEmpty().ifBlank { address })
    }
    TransportKind.BLUETOOTH_LE -> {
        val address = lastAdapterAddress?.trim().orEmpty()
        if (address.isEmpty()) {
            null
        } else {
            val profileId = lastBleProfileId.takeIf { it == BleProfileRegistry.AUTO_PROFILE_ID || BleProfileRegistry.profileById(it) != null }
                ?: BleProfileRegistry.AUTO_PROFILE_ID
            AdapterTarget.Ble(address, lastAdapterName?.trim().orEmpty().ifBlank { address }, profileId)
        }
    }
    TransportKind.WIFI_TCP -> {
        val host = lastWifiHost?.trim().orEmpty()
        if (host.isEmpty()) {
            null
        } else {
            WifiEndpoint.parse(host, lastWifiPort.toString(), lastWifiTimeoutMs.toString()).getOrNull()?.toTarget()
        }
    }
    TransportKind.USB_SERIAL -> {
        val deviceName = lastUsbDeviceName?.trim().orEmpty()
        val vid = lastUsbVendorId
        val pid = lastUsbProductId
        val chipset = lastUsbChipset
        if (deviceName.isEmpty() || vid == null || pid == null || chipset == null ||
            vid !in 0..0xFFFF || pid !in 0..0xFFFF || chipset == UsbSerialChipsetId.UNKNOWN ||
            lastUsbBaudRate !in 1200..3_500_000
        ) {
            null
        } else {
            AdapterTarget.UsbSerial(deviceName, vid, pid, chipset, lastUsbBaudRate)
        }
    }
}


/** Pure persistence mapping for the selected target; adapter target fields stay out of backups. */
fun AppSettings.rememberingTarget(target: AdapterTarget): AppSettings = copy(
    lastTransportKind = target.kind,
    autoReconnect = true,
).let { base ->
    when (target) {
        is AdapterTarget.BluetoothClassic -> base.copy(
            lastAdapterAddress = target.address.trim(),
            lastAdapterName = target.name.trim(),
        )
        is AdapterTarget.Ble -> base.copy(
            lastAdapterAddress = target.address.trim(),
            lastAdapterName = target.name.trim(),
            lastBleProfileId = target.profileId,
        )
        is AdapterTarget.WifiTcp -> base.copy(
            lastWifiHost = target.host.trim(),
            lastWifiPort = target.port,
            lastWifiTimeoutMs = target.connectTimeoutMs,
        )
        is AdapterTarget.UsbSerial -> base.copy(
            lastUsbDeviceName = target.deviceName.trim(),
            lastUsbVendorId = target.vendorId,
            lastUsbProductId = target.productId,
            lastUsbChipset = target.chipset,
            lastUsbBaudRate = target.baudRate,
        )
    }
}
