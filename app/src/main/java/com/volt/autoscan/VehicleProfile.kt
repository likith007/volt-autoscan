package com.volt.autoscan

import com.volt.autoscan.fuel.FuelBlend

/** A supplied/verified vehicle identification fact (not an engineering assumption). */
data class VehicleFact(val label: String, val value: String)

/** An explicit calculation or alerting assumption that the user can tune. */
data class VehicleAssumption(val label: String, val value: String, val note: String)

/**
 * Separates the vehicle's identity/factory data from values that VOLT AutoScan only assumes.
 * Assumptions are never presented as measured or manufacturer-published constants.
 */
data class VehicleProfile(
    val id: String,
    val displayName: String,
    val facts: List<VehicleFact>,
    val assumptions: List<VehicleAssumption>,
    val defaultDisplacementCc: Double,
    val defaultCylinders: Int,
    val defaultFuelBlend: FuelBlend,
    val defaultVolumetricEfficiency: Double,
    val defaultCalibrationFactor: Double,
) {
    fun fuelAssumptions(
        displacementCc: Double = defaultDisplacementCc,
        cylinders: Int = defaultCylinders,
        fuelBlend: FuelBlend = defaultFuelBlend,
        volumetricEfficiency: Double = defaultVolumetricEfficiency,
        calibrationFactor: Double = defaultCalibrationFactor,
    ) = com.volt.autoscan.fuel.FuelAssumptions(
        displacementCc = displacementCc,
        cylinders = cylinders,
        fuelBlend = fuelBlend,
        volumetricEfficiency = volumetricEfficiency,
        calibrationFactor = calibrationFactor,
    )
}

object VehicleProfiles {
    /**
     * Default profile for the target car: 2011 Hyundai i20 PB 1.2 Kappa MPI.
     * Facts below are the supplied vehicle identification; every derived number is listed under
     * assumptions with its caveat and remains editable once safely parked.
     */
    val HyundaiI20PB2011 = VehicleProfile(
        id = "hyundai-i20-pb-2011-1.2-kappa-mpi",
        displayName = "2011 Hyundai i20 PB 1.2 Kappa MPI",
        facts = listOf(
            VehicleFact("Model / generation", "Hyundai i20 (PB), 2011"),
            VehicleFact("Engine", "1.2 Kappa MPI, 4-stroke petrol"),
            VehicleFact("Displacement", "1197 cc"),
            VehicleFact("Cylinders", "4"),
            VehicleFact("Fuel system", "Multi-point injection (petrol)"),
        ),
        assumptions = listOf(
            VehicleAssumption(
                "Default fuel blend", "E10 (stoich AFR 14.1:1, density 0.7494 kg/L)",
                "Typical petrol blend, not a vehicle-specific measurement. Select E0 or E20 to match the fuel actually used.",
            ),
            VehicleAssumption(
                "Volumetric efficiency", "82% (suggested starting range 80–85%)",
                "Speed-density starting estimate for a naturally aspirated engine; tune against real fuel consumption.",
            ),
            VehicleAssumption(
                "Calibration factor", "1.00",
                "Neutral default applied to MAF and speed-density only; never applied to ECU PID 5E.",
            ),
            VehicleAssumption(
                "Gauge maximum", "30 L/h",
                "Display scaling assumption only; does not affect calculated fuel.",
            ),
            VehicleAssumption(
                "Passive alert thresholds", "Coolant 100/115 °C · voltage 12.2/15.2 V · RPM 5500",
                "Conservative generic defaults, not Hyundai service limits. Adjust only while parked.",
            ),
        ),
        defaultDisplacementCc = 1197.0,
        defaultCylinders = 4,
        defaultFuelBlend = FuelBlend.E10,
        defaultVolumetricEfficiency = 0.82,
        defaultCalibrationFactor = 1.0,
    )

    val default: VehicleProfile get() = HyundaiI20PB2011
}
