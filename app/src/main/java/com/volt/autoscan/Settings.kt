package com.volt.autoscan

import com.volt.autoscan.fuel.FuelAssumptions
import com.volt.autoscan.fuel.FuelBlend
import com.volt.autoscan.telemetry.SettingsValidator

enum class ThemeMode(val label: String) {
    NIGHT("Night"), DAY("Day"), STEALTH("Stealth")
}

enum class RailSide(val label: String) {
    RIGHT("Right (default, RHD)"), LEFT("Left")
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
    val volumetricEfficiency: Double = VehicleProfiles.default.defaultVolumetricEfficiency,
    val calibrationFactor: Double = VehicleProfiles.default.defaultCalibrationFactor,
    val fuelPricePerLitre: Double = 0.0,
    val currencySymbol: String = "₹",
    val themeMode: ThemeMode = ThemeMode.NIGHT,
    val railSide: RailSide = RailSide.RIGHT,
    val gaugeMaxLph: Double = 30.0,
    val coolantWarnC: Double = 100.0,
    val coolantCriticalC: Double = 115.0,
    val voltageLowV: Double = 12.2,
    val voltageHighV: Double = 15.2,
    val rpmHigh: Double = 5500.0,
    val lastAdapterAddress: String? = null,
    val lastAdapterName: String? = null,
    val autoReconnect: Boolean = false,
) {
    fun fuelAssumptions(): FuelAssumptions = FuelAssumptions(
        displacementCc = displacementCc,
        cylinders = cylinders,
        fuelBlend = fuelBlend,
        volumetricEfficiency = volumetricEfficiency,
        calibrationFactor = calibrationFactor,
        fuelPricePerLitre = fuelPricePerLitre,
        currencySymbol = currencySymbol,
    )

    fun withVehicleEdits(
        vehicleName: String = this.vehicleName,
        displacementCc: Double = this.displacementCc,
        cylinders: Int = this.cylinders,
        fuelBlend: FuelBlend = this.fuelBlend,
        volumetricEfficiency: Double = this.volumetricEfficiency,
        calibrationFactor: Double = this.calibrationFactor,
    ): AppSettings = copy(
        vehicleName = vehicleName.trim().ifBlank { DEFAULT_VEHICLE_NAME },
        displacementCc = displacementCc,
        cylinders = cylinders,
        fuelBlend = fuelBlend,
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
    const val KEY_RAIL_SIDE = "rail_side"
    const val KEY_GAUGE_MAX = "gauge_max_lph"
    const val KEY_COOLANT_WARN = "alert_coolant_warn_c"
    const val KEY_COOLANT_CRIT = "alert_coolant_critical_c"
    const val KEY_VOLTAGE_LOW = "alert_voltage_low_v"
    const val KEY_VOLTAGE_HIGH = "alert_voltage_high_v"
    const val KEY_RPM_HIGH = "alert_rpm_high"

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
        KEY_RAIL_SIDE to s.railSide.name,
        KEY_GAUGE_MAX to s.gaugeMaxLph.toString(),
        KEY_COOLANT_WARN to s.coolantWarnC.toString(),
        KEY_COOLANT_CRIT to s.coolantCriticalC.toString(),
        KEY_VOLTAGE_LOW to s.voltageLowV.toString(),
        KEY_VOLTAGE_HIGH to s.voltageHighV.toString(),
        KEY_RPM_HIGH to s.rpmHigh.toString(),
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
        map[KEY_RAIL_SIDE]?.let { raw -> RailSide.entries.firstOrNull { it.name == raw }?.let { s = s.copy(railSide = it) } }
        map[KEY_GAUGE_MAX]?.toDoubleOrNull()?.let { if (SettingsValidator.validGaugeMax(it)) s = s.copy(gaugeMaxLph = it) }
        map[KEY_COOLANT_WARN]?.toDoubleOrNull()?.let { if (SettingsValidator.validCoolantWarn(it)) s = s.copy(coolantWarnC = it) }
        map[KEY_COOLANT_CRIT]?.toDoubleOrNull()?.let { if (SettingsValidator.validCoolantCritical(it)) s = s.copy(coolantCriticalC = it) }
        map[KEY_VOLTAGE_LOW]?.toDoubleOrNull()?.let { if (SettingsValidator.validVoltage(it)) s = s.copy(voltageLowV = it) }
        map[KEY_VOLTAGE_HIGH]?.toDoubleOrNull()?.let { if (SettingsValidator.validVoltage(it)) s = s.copy(voltageHighV = it) }
        map[KEY_RPM_HIGH]?.toDoubleOrNull()?.let { if (SettingsValidator.validRpmHigh(it)) s = s.copy(rpmHigh = it) }
        // Keep alert thresholds logically ordered.
        if (s.coolantCriticalC <= s.coolantWarnC) s = s.copy(coolantCriticalC = s.coolantWarnC + 5.0)
        if (s.voltageHighV <= s.voltageLowV) s = s.copy(voltageHighV = s.voltageLowV + 1.0)
        return s
    }
}
