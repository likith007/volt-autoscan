package com.volt.autoscan.fuel

import com.volt.autoscan.obd.Provenance
import kotlin.math.max

data class FuelEstimate(val litresPerHour: Double?, val provenance: Provenance, val confidence: String, val note: String)

object FuelCalculator {
    /** MAF g/s -> L/h. AFR and density are configurable assumptions, not ECU facts. */
    fun fromMaf(mafGps: Double?, afr: Double, densityKgPerL: Double = 0.745): FuelEstimate {
        if (mafGps == null || mafGps <= 0 || afr <= 0 || densityKgPerL <= 0)
            return FuelEstimate(null, Provenance.UNAVAILABLE, "NONE", "MAF or fuel assumptions unavailable")
        val litresPerHour = (mafGps / afr / 1000.0 / densityKgPerL) * 3600.0
        return FuelEstimate(litresPerHour, Provenance.CALCULATED, "MEDIUM", "Calculated from MAF; AFR and fuel density are assumptions")
    }

    /** Four-stroke speed-density estimate. MAP in kPa, IAT in °C, displacement in litres. */
    fun fromMap(mapKpa: Double?, intakeC: Double?, rpm: Double?, displacementL: Double,
                ve: Double, afr: Double, densityKgPerL: Double = 0.745): FuelEstimate {
        if (mapKpa == null || intakeC == null || rpm == null || mapKpa !in 10.0..300.0 ||
            intakeC !in -40.0..150.0 || rpm !in 0.0..12000.0 || displacementL <= 0 ||
            ve !in 0.4..1.2 || afr <= 0 || densityKgPerL <= 0)
            return FuelEstimate(null, Provenance.UNAVAILABLE, "NONE", "Required MAP, IAT, RPM or configuration is invalid")
        if (rpm == 0.0) return FuelEstimate(0.0, Provenance.ESTIMATED, "LOW", "Engine speed is zero; no airflow estimated")
        val kelvin = intakeC + 273.15
        val airDensityKgM3 = (mapKpa * 1000.0) / (287.05 * kelvin)
        val intakeVolumeM3PerSec = (displacementL / 1000.0) * (rpm / 2.0 / 60.0) * ve
        val airMassKgPerSec = airDensityKgM3 * intakeVolumeM3PerSec
        val fuelLph = (airMassKgPerSec / afr / densityKgPerL) * 3600.0
        return FuelEstimate(fuelLph, Provenance.ESTIMATED, "LOW", "MAP speed-density estimate; VE, AFR and fuel density are assumptions")
    }

    fun economyKmPerL(speedKph: Double?, fuelLph: Double?): Double? {
        if (speedKph == null || fuelLph == null || speedKph <= 0 || fuelLph <= 0) return null
        return speedKph / fuelLph
    }
}
