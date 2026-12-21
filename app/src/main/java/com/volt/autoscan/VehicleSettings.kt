package com.volt.autoscan

import com.volt.autoscan.data.VehicleEntity
import com.volt.autoscan.fuel.FuelBlend

/** Maps the authoritative Room vehicle row into the in-memory settings cache and back. */
fun VehicleEntity.applyToSettings(base: AppSettings): AppSettings = base.copy(
    vehicleName = name.trim().ifBlank { AppSettings.DEFAULT_VEHICLE_NAME },
    displacementCc = displacementCc,
    cylinders = cylinders,
    fuelBlend = FuelBlend.entries.firstOrNull { it.name == fuelBlend } ?: FuelBlend.E10,
    fuelKind = VehicleFuelKind.from(fuelKind),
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
    // Keep the stored catalogue identity exact. A blank brand/model/year is a valid manual or
    // pre-catalogue vehicle and must never be rewritten to the legacy sample i20 identity during
    // a Room -> settings sync (the editor remains the only place identity is entered/changed).
    brand = brand.trim(),
    model = model.trim(),
    modelYear = if (modelYear in 1900..2100) modelYear else 0,
    catalogueVehicleId = catalogueVehicleId,
    catalogueSource = catalogueSource,
    catalogueProvenance = catalogueProvenance,
    isCustomVehicle = isCustom,
    displacementSource = displacementSource,
    catalogueDisplacementCc = catalogueDisplacementCc,
    verifiedRedlineRpm = verifiedRedlineRpm,
    verifiedCoolantWarnC = verifiedCoolantWarnC,
    verifiedCoolantCriticalC = verifiedCoolantCriticalC,
    localPhotoUri = localPhotoUri,
)

fun AppSettings.applyToVehicle(base: VehicleEntity): VehicleEntity = base.copy(
    name = vehicleName.trim().ifBlank { AppSettings.DEFAULT_VEHICLE_NAME },
    displacementCc = displacementCc,
    cylinders = cylinders,
    fuelBlend = fuelBlend.name,
    fuelKind = fuelKind.name,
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
    brand = brand,
    model = model,
    modelYear = modelYear,
    catalogueVehicleId = catalogueVehicleId,
    catalogueSource = catalogueSource,
    catalogueProvenance = catalogueProvenance,
    isCustom = isCustomVehicle,
    displacementSource = displacementSource,
    catalogueDisplacementCc = catalogueDisplacementCc,
    verifiedRedlineRpm = verifiedRedlineRpm,
    verifiedCoolantWarnC = verifiedCoolantWarnC,
    verifiedCoolantCriticalC = verifiedCoolantCriticalC,
    localPhotoUri = localPhotoUri,
)
