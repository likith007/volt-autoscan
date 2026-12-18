package com.volt.autoscan

import com.volt.autoscan.data.VehicleEntity
import com.volt.autoscan.fuel.FuelBlend

/**
 * Explicit mapping between the Room vehicle profile and the immutable settings snapshot used by
 * the fuel engine and UI. Vehicle-scoped values live in Room; theme/rail/adapter selection stay
 * global in [AppSettings]. Invalid enum names fall back to safe defaults instead of crashing.
 */
fun VehicleEntity.applyToSettings(base: AppSettings): AppSettings = base.copy(
    vehicleName = name.trim().ifBlank { AppSettings.DEFAULT_VEHICLE_NAME },
    displacementCc = displacementCc,
    cylinders = cylinders,
    fuelBlend = FuelBlend.entries.firstOrNull { it.name == fuelBlend } ?: FuelBlend.E10,
    volumetricEfficiency = volumetricEfficiency,
    calibrationFactor = calibrationFactor,
    fuelPricePerLitre = fuelPricePerLitre,
    currencySymbol = currencySymbol.trim().ifBlank { "₹" }.take(4),
    gaugeMaxLph = gaugeMaxLph,
    coolantWarnC = coolantWarnC,
    coolantCriticalC = coolantCriticalC,
    voltageLowV = voltageLowV,
    voltageHighV = voltageHighV,
    rpmHigh = rpmHigh,
)

/** Copies the vehicle-scoped fields from [settings] onto an existing vehicle row. */
fun AppSettings.applyToVehicle(base: VehicleEntity): VehicleEntity = base.copy(
    name = vehicleName.trim().ifBlank { AppSettings.DEFAULT_VEHICLE_NAME },
    displacementCc = displacementCc,
    cylinders = cylinders,
    fuelBlend = fuelBlend.name,
    volumetricEfficiency = volumetricEfficiency,
    calibrationFactor = calibrationFactor,
    fuelPricePerLitre = fuelPricePerLitre,
    currencySymbol = currencySymbol.trim().ifBlank { "₹" }.take(4),
    gaugeMaxLph = gaugeMaxLph,
    coolantWarnC = coolantWarnC,
    coolantCriticalC = coolantCriticalC,
    voltageLowV = voltageLowV,
    voltageHighV = voltageHighV,
    rpmHigh = rpmHigh,
)
