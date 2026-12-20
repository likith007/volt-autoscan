package com.volt.autoscan.fuel

/** How a fuel number was obtained. Never present an estimate as an ECU measurement. */
enum class FuelProvenance(val code: String) {
    ECU_MEASURED("ECU"),
    CALCULATED("MAF"),
    ESTIMATED("MAP-EST"),
    MANUAL("MANUAL"),
    UNAVAILABLE("N/A")
}

enum class Confidence(val label: String) { HIGH("High"), MEDIUM("Medium"), LOW("Low"), NONE("None") }

enum class FuelMethod(val label: String) {
    ECU_FUEL_RATE("ECU fuel rate (PID 5E)"),
    MAF("MAF airflow calculation"),
    SPEED_DENSITY("MAP speed-density estimate"),
    NONE("Unavailable")
}

/** Vehicle-level fuel identity, deliberately separate from the petrol ethanol blend. */
enum class FuelKind(val label: String) {
    PETROL("Petrol"), DIESEL("Diesel"), CNG("CNG"), LPG("LPG"),
    HYBRID("Hybrid"), ELECTRIC("Electric"), OTHER("Other / unspecified")
}

enum class FuelBlend(val label: String, val stoichAfr: Double, val densityKgPerL: Double, val ethanolPercent: Int) {
    // Density is a linear petrol (0.745 kg/L) / ethanol (0.789 kg/L) blend by volume.
    // Stoichiometric AFR assumptions: E0 14.7, E10 14.1, E20 13.6.
    E0("E0 petrol", 14.7, 0.745, 0),
    E10("E10", 14.1, 0.7494, 10),
    E20("E20", 13.6, 0.7538, 20)
}

enum class LoopStatus { CLOSED_LOOP, OPEN_LOOP, UNKNOWN }

data class FuelAssumptions(
    val displacementCc: Double = 1197.0,
    val cylinders: Int = 4,
    /** Petrol-only identity. Non-petrol kinds never borrow petrol AFR/density assumptions. */
    val fuelKind: FuelKind = FuelKind.PETROL,
    val fuelBlend: FuelBlend = FuelBlend.E10,
    val afrOverride: Double? = null,
    val fuelDensityKgPerL: Double? = null,
    val volumetricEfficiency: Double = 0.82,
    /** Multiplicative consumption calibration for calculated/estimated methods only (never ECU PID 5E). 1.0 = uncalibrated. */
    val calibrationFactor: Double = 1.0,
    val fuelPricePerLitre: Double = 0.0,
    val currencySymbol: String = "₹",
    /** Usable tank capacity for range estimates; presentation-only, never used to invent fuel flow. */
    val tankCapacityL: Double = 45.0
) {
    /** Bounded override; invalid or non-finite values are ignored instead of corrupting every calculation. */
    val effectiveAfrOverride: Double? get() = afrOverride?.takeIf { it.isFinite() && it in 5.0..25.0 }
    val effectiveDensityOverride: Double? get() = fuelDensityKgPerL?.takeIf { it.isFinite() && it in 0.5..1.2 }
    val stoichAfr: Double get() = effectiveAfrOverride ?: fuelBlend.stoichAfr
    val fuelDensity: Double get() = effectiveDensityOverride ?: fuelBlend.densityKgPerL
    val effectiveCalibration: Double get() = calibrationFactor.takeIf { it.isFinite() && it in 0.8..1.2 } ?: 1.0
    val effectiveTankCapacityL: Double get() = tankCapacityL.takeIf { it.isFinite() && it in 20.0..150.0 } ?: 45.0
}

/** All values are optional. Callers must pass null for unsupported, invalid or stale sensors, never zero as a substitute. */
data class FuelInputs(
    val rpm: Double? = null,
    val speedKph: Double? = null,
    val mafGps: Double? = null,
    val mapKpa: Double? = null,
    val intakeTempC: Double? = null,
    val fuelRateLph: Double? = null,
    val measuredLambda: Double? = null,
    val coolantC: Double? = null,
    val stftPercent: Double? = null,
    val ltftPercent: Double? = null,
    val engineLoadPercent: Double? = null,
    val absoluteThrottlePercent: Double? = null,
    val relativeThrottlePercent: Double? = null,
    val engineRuntimeSec: Double? = null,
    val loopStatus: LoopStatus = LoopStatus.UNKNOWN,
    val staleSensorKeys: Set<String> = emptySet()
)

data class FuelResult(
    val litresPerHour: Double?,
    val provenance: FuelProvenance,
    val confidence: Confidence,
    val method: FuelMethod,
    val assumptionsUsed: List<String> = emptyList(),
    val notes: List<String> = emptyList(),
    val fuelCut: Boolean = false,
    val idle: Boolean = false,
    val stoichAfr: Double? = null,
    val effectiveAfr: Double? = null,
    val volumetricEfficiency: Double? = null
) {
    val available: Boolean get() = litresPerHour != null && provenance != FuelProvenance.UNAVAILABLE
    val displayValue: String get() = litresPerHour?.let { java.lang.String.format(java.util.Locale.US, "%.2f", it) } ?: "--"
}

object FuelCalculator {
    const val R_DRY_AIR = 287.05
    const val PETROL_KG_PER_L = 0.745

    /**
     * Hierarchy: verified ECU fuel rate (PID 5E) > MAF airflow > MAP speed-density > unavailable.
     * Never fabricates a value when inputs are missing or invalid.
     */
    fun calculate(inputs: FuelInputs, assumptions: FuelAssumptions): FuelResult {
        val base = persistAssumptions(assumptions)
        if (assumptions.fuelKind != FuelKind.PETROL) {
            // A diesel/CNG/LPG/hybrid/electric vehicle must not inherit petrol AFR or density.
            // No validated type-specific model is bundled yet, so report unavailable honestly.
            return unavailable(
                assumptions, base,
                "No validated ${assumptions.fuelKind.label.lowercase()} fuel-rate model is bundled; petrol AFR/density assumptions are not applied.",
            )
        }
        // 1. ECU fuel rate. Only use when plausible; if engine speed is known to be zero, a large flow is rejected.
        val rate = inputs.fuelRateLph
        if (rate != null && rate in 0.0..200.0 && (inputs.rpm == null || inputs.rpm > 100.0 || rate <= 0.5)) {
            val idle = (inputs.rpm == null || inputs.rpm > 300) && inputs.speedKph != null && inputs.speedKph <= 2.0
            return FuelResult(
                litresPerHour = rate,
                provenance = FuelProvenance.ECU_MEASURED,
                confidence = Confidence.HIGH,
                method = FuelMethod.ECU_FUEL_RATE,
                assumptionsUsed = emptyList(),
                notes = listOf("Direct ECU calculation from PID 0x5E; no fuel trims or AFR assumptions applied."),
                idle = idle && rate > 0.0,
                stoichAfr = assumptions.stoichAfr,
                volumetricEfficiency = assumptions.volumetricEfficiency
            )
        }

        val dfco = isDecelerationFuelCut(inputs)

        // 2. MAF-based calculation. Airflow already includes ECU volumetric corrections; never apply fuel trims again.
        val maf = inputs.mafGps
        if (maf != null && maf in 0.0..500.0) {
            if (dfco) return fuelCutResult(FuelMethod.MAF, Confidence.MEDIUM, inputs, assumptions, base)
            val lambda = validLambda(inputs.measuredLambda)
            val coldFactor = if (lambda != null) 1.0 else coldStartEnrichment(inputs)
            val effectiveAfr = (lambda?.times(assumptions.stoichAfr))
                ?: (assumptions.stoichAfr / coldFactor.coerceAtLeast(0.5))
            val lph = (maf / effectiveAfr / 1000.0 / assumptions.fuelDensity) * 3600.0 * assumptions.effectiveCalibration
            if (!lph.isFinite() || lph < 0.0 || lph > 200.0) {
                return unavailable(assumptions, base, "MAF calculation produced an implausible fuel flow")
            }
            val warm = (inputs.coolantC ?: 0.0) >= 60.0 || inputs.loopStatus == LoopStatus.CLOSED_LOOP
            val confidence = when {
                lambda != null && inputs.loopStatus != LoopStatus.OPEN_LOOP && warm -> Confidence.HIGH
                coldFactor > 1.0 || !warm -> Confidence.LOW
                else -> Confidence.MEDIUM
            }
            val used = base + buildList {
                if (lambda != null) add("Measured lambda × stoichiometric AFR (${fmt(assumptions.stoichAfr)}:1)")
                else add("Stoichiometric AFR ${fmt(assumptions.stoichAfr)}:1 (${assumptions.fuelBlend.label})")
                if (coldFactor > 1.0) add("Cold-start/open-loop enrichment ×${fmt(coldFactor)}")
                add("Fuel density ${fmt(assumptions.fuelDensity)} kg/L")
            }
            val notes = buildList {
                add("Calculated from MAF. Fuel trims are not applied again because measured airflow already reflects ECU corrections.")
                if (lambda == null) add("No verified lambda signal; fixed AFR assumption used.")
                if (coldFactor > 1.0) add("Cold-start enrichment estimated; confidence reduced.")
            }
            return result(lph, FuelProvenance.CALCULATED, confidence, FuelMethod.MAF, inputs, assumptions, used, notes, false, effectiveAfr = effectiveAfr)
        }

        // 3. MAP speed-density estimate.
        val map = inputs.mapKpa
        val iat = inputs.intakeTempC
        val rpm = inputs.rpm
        if (map != null && iat != null && rpm != null &&
            map in 10.0..300.0 && iat in -40.0..150.0 && rpm in 0.0..12000.0 &&
            assumptions.displacementCc > 0.0 && assumptions.volumetricEfficiency in 0.4..1.2
        ) {
            if (dfco) return fuelCutResult(FuelMethod.SPEED_DENSITY, Confidence.MEDIUM, inputs, assumptions, base)
            if (rpm == 0.0) {
                // Engine not rotating, no airflow. This is still an estimate, not a measurement.
                return result(0.0, FuelProvenance.ESTIMATED, Confidence.MEDIUM, FuelMethod.SPEED_DENSITY, inputs, assumptions,
                    base + "Engine speed 0 rpm: zero estimated fuel flow", listOf("Throttle/ignition state not verified; zero is physically expected at 0 rpm."), false)
            }
            val lambda = validLambda(inputs.measuredLambda)
            val coldFactor = if (lambda != null) 1.0 else coldStartEnrichment(inputs)
            // Apply valid 0106/0107 trims to the estimated airflow exactly once. A measured lambda
            // already reflects combustion but not the airflow estimate, so trims remain useful.
            val totalTrim = if (inputs.stftPercent != null || inputs.ltftPercent != null) {
                ((inputs.stftPercent ?: 0.0) + (inputs.ltftPercent ?: 0.0)).coerceIn(-50.0, 50.0)
            } else 0.0
            val trimFactor = 1.0 + totalTrim / 100.0
            val effectiveAfr = (lambda?.times(assumptions.stoichAfr)) ?: assumptions.stoichAfr
            val kelvin = iat + 273.15
            val airDensityKgM3 = (map * 1000.0) / (R_DRY_AIR * kelvin)
            val volumeM3PerSec = (assumptions.displacementCc / 1000.0 / 1000.0) * (rpm / 2.0 / 60.0) * assumptions.volumetricEfficiency
            val airKgPerSec = airDensityKgM3 * volumeM3PerSec
            val fuelLph = (airKgPerSec * coldFactor * trimFactor / effectiveAfr / assumptions.fuelDensity) * 3600.0 * assumptions.effectiveCalibration
            if (!fuelLph.isFinite() || fuelLph < 0.0 || fuelLph > 200.0) {
                return unavailable(assumptions, base, "Speed-density calculation produced an implausible fuel flow")
            }
            val warm = (inputs.coolantC ?: 0.0) >= 60.0 && inputs.loopStatus == LoopStatus.CLOSED_LOOP
            val haveTrim = inputs.stftPercent != null || inputs.ltftPercent != null
            val confidence = when {
                lambda == null && coldFactor > 1.0 -> Confidence.LOW
                warm && (lambda != null || haveTrim) && totalTrim == 0.0 -> Confidence.MEDIUM
                else -> Confidence.LOW
            }
            val used = base + buildList {
                add("Volumetric efficiency ${(assumptions.volumetricEfficiency * 100).toInt()}%")
                if (lambda != null) add("Measured lambda × stoichiometric AFR (${fmt(assumptions.stoichAfr)}:1)")
                else add("Stoichiometric AFR ${fmt(assumptions.stoichAfr)}:1 (${assumptions.fuelBlend.label})")
                if (coldFactor > 1.0) add("Cold-start/open-loop enrichment ×${fmt(coldFactor)}")
                if (totalTrim != 0.0) add("Closed-loop fuel trim correction ${fmt(totalTrim)}% (applied once to estimated airflow)")
                add("Fuel density ${fmt(assumptions.fuelDensity)} kg/L")
            }
            val notes = buildList {
                add("Speed-density estimate from MAP, intake air temperature, RPM and displacement.")
                if (lambda == null) add("No verified lambda signal; fixed AFR assumption used.")
                if (totalTrim != 0.0) add("Fuel trims correct estimated airflow; they are never combined with MAF or ECU fuel-rate data.")
                if (inputs.loopStatus == LoopStatus.OPEN_LOOP) add("Open-loop operation reported; trims from valid PID 0106/0107 are still applied once to estimated airflow.")
            }
            return result(fuelLph, FuelProvenance.ESTIMATED, confidence, FuelMethod.SPEED_DENSITY, inputs, assumptions, used, notes, false, effectiveAfr = effectiveAfr)
        }

        return unavailable(assumptions, base, missingReason(inputs, assumptions))
    }

    /** Fuel cut is only inferred under conservative warm, closed-throttle, moving conditions. */
    fun isDecelerationFuelCut(inputs: FuelInputs): Boolean {
        val rpm = inputs.rpm ?: return false
        val speed = inputs.speedKph ?: return false
        if (rpm < 1100.0 || speed < 20.0) return false
        if (inputs.coolantC != null && inputs.coolantC < 50.0) return false
        val rel = inputs.relativeThrottlePercent
        val abs = inputs.absoluteThrottlePercent
        val load = inputs.engineLoadPercent
        return if (rel != null) {
            rel <= 2.0 && (load == null || load <= 8.0)
        } else {
            load != null && load <= 5.0 && (abs == null || abs <= 5.0)
        }
    }

    /** Cold-start enrichment factor; closed loop with a lambda signal does not use it. */
    fun coldStartEnrichment(inputs: FuelInputs): Double {
        if (inputs.loopStatus == LoopStatus.CLOSED_LOOP) return 1.0
        val coolant = inputs.coolantC ?: return 1.0
        if (coolant >= 50.0) return 1.0
        val severity = ((50.0 - coolant) / 50.0).coerceIn(0.0, 1.0)
        return 1.0 + 0.25 * severity
    }

    fun validLambda(lambda: Double?): Double? = lambda?.takeIf { it in 0.65..1.50 }

    /** Returns null when stationary or when fuel flow is missing/non-positive; never infinity. */
    fun kmPerLitre(speedKph: Double?, litresPerHour: Double?): Double? {
        if (speedKph == null || litresPerHour == null) return null
        if (speedKph < 1.0 || litresPerHour <= 0.0) return null
        return (speedKph / litresPerHour).takeIf { it.isFinite() && it in 0.0..50.0 }
    }

    fun lPer100Km(speedKph: Double?, litresPerHour: Double?): Double? =
        kmPerLitre(speedKph, litresPerHour)?.takeIf { it > 0.0 }?.let { 100.0 / it }

    fun rangeNote(inputs: FuelInputs, assumptions: FuelAssumptions): String =
        "Expected ranges: MAP 10–300 kPa, IAT -40–150 °C, RPM 0–12000, MAF 0–500 g/s, VE 40–120%, AFR > 0."

    /**
     * Estimated remaining range. Uses live PID 0x2F fuel level and the live/trip average economy;
     * when no live economy is available, falls back to the trip's distance/fuel, or derives fuel
     * used from the trip cost and fuel price. Missing inputs never fabricate a range.
     */
    fun remainingRangeKm(
        fuelLevelPercent: Double?,
        tankCapacityL: Double,
        liveKmPerL: Double?,
        tripDistanceKm: Double? = null,
        tripFuelUsedL: Double? = null,
        tripCost: Double? = null,
        fuelPricePerLitre: Double? = null,
    ): Double? {
        val pct = fuelLevelPercent?.takeIf { it.isFinite() && it in 0.0..100.0 } ?: return null
        val capacity = FuelAssumptions(tankCapacityL = tankCapacityL).effectiveTankCapacityL
        val liveAvg = liveKmPerL?.takeIf { it.isFinite() && it in 0.0..50.0 && it > 0.0 }
        val tripAvg = run {
            val d = tripDistanceKm?.takeIf { it.isFinite() && it > 0.01 }
            val directFuel = tripFuelUsedL?.takeIf { it.isFinite() && it > 0.0001 }
            val fuel = directFuel ?: run {
                val cost = tripCost?.takeIf { it.isFinite() && it > 0.0 }
                val price = fuelPricePerLitre?.takeIf { it.isFinite() && it > 0.0 }
                if (cost != null && price != null) cost / price else null
            }
            if (d != null && fuel != null) (d / fuel).takeIf { it.isFinite() && it > 0.0 } else null
        }
        val avg = liveAvg ?: tripAvg ?: return null
        return ((pct / 100.0) * capacity * avg).takeIf { it.isFinite() && it >= 0.0 }?.coerceAtMost(5000.0)
    }

    private fun missingReason(inputs: FuelInputs, a: FuelAssumptions): String {
        if (inputs.mafGps != null && inputs.mafGps !in 0.0..500.0) return "MAF reading is outside the valid range (0–500 g/s)"
        if (inputs.fuelRateLph != null && inputs.fuelRateLph !in 0.0..200.0) return "ECU fuel-rate reading is outside the valid range"
        return "Insufficient reliable inputs for ECU fuel rate, MAF or speed-density calculation"
    }

    private fun fuelCutResult(method: FuelMethod, confidence: Confidence, inputs: FuelInputs, a: FuelAssumptions, base: List<String>): FuelResult {
        val used = base + listOf("Deceleration fuel cut inferred: speed ≥ 20 km/h, RPM ≥ 1100, closed throttle and low load")
        val notes = listOf(
            "Fuel cut is inferred from ECU speed, RPM, throttle and load signals, not directly reported by the ECU.",
            "Displayed as 0.0 L/h. Actual cut-off behaviour varies by vehicle calibration."
        )
        return result(0.0, FuelProvenance.ESTIMATED, confidence, method, inputs, a, used, notes, true)
    }

    private fun result(lph: Double, prov: FuelProvenance, conf: Confidence, method: FuelMethod, inputs: FuelInputs, a: FuelAssumptions, used: List<String>, notes: List<String>, fuelCut: Boolean, effectiveAfr: Double? = null): FuelResult {
        val idle = !fuelCut && inputs.rpm != null && inputs.rpm > 300.0 && inputs.speedKph != null && inputs.speedKph <= 2.0
        val stale = if (inputs.staleSensorKeys.isNotEmpty()) notes + ("Stale/ignored sensors: " + inputs.staleSensorKeys.sorted().joinToString(", ")) else notes
        return FuelResult(
            litresPerHour = lph, provenance = prov, confidence = if (inputs.staleSensorKeys.isEmpty()) conf else downgrade(conf),
            method = method, assumptionsUsed = used, notes = stale, fuelCut = fuelCut, idle = idle,
            stoichAfr = a.stoichAfr, effectiveAfr = effectiveAfr, volumetricEfficiency = a.volumetricEfficiency
        )
    }

    private fun unavailable(a: FuelAssumptions, base: List<String>, reason: String): FuelResult = FuelResult(
        litresPerHour = null, provenance = FuelProvenance.UNAVAILABLE, confidence = Confidence.NONE, method = FuelMethod.NONE,
        assumptionsUsed = base, notes = listOf(reason), stoichAfr = a.stoichAfr, volumetricEfficiency = a.volumetricEfficiency
    )

    private fun persistAssumptions(a: FuelAssumptions): List<String> {
        val out = mutableListOf<String>()
        a.effectiveAfrOverride?.let { out += "Custom AFR override ${fmt(it)}:1" }
        a.effectiveDensityOverride?.let { out += "Custom fuel density ${fmt(it)} kg/L" }
        if (a.displacementCc > 0) out += "Displacement ${fmt(a.displacementCc)} cc, ${a.cylinders} cylinders, four-stroke"
        if (a.effectiveCalibration != 1.0) out += "Consumption calibration ×${fmt(a.effectiveCalibration)} (calculated/estimated methods only; not applied to ECU PID 5E)"
        return out
    }

    private fun downgrade(c: Confidence): Confidence = when (c) {
        Confidence.HIGH -> Confidence.MEDIUM
        Confidence.MEDIUM -> Confidence.LOW
        else -> Confidence.LOW
    }

    private fun fmt(v: Double): String = java.lang.String.format(java.util.Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')
}

/** Presentation-only exponential smoothing. Never feed this back into trip accumulation, alerts or stored data. */
class DisplaySmoother(private val alpha: Double = 0.25, private val maxGapMs: Long = 2500L) {
    private var value: Double? = null
    private var lastMs: Long = 0L

    fun push(raw: Double?, nowMs: Long): Double? {
        if (raw == null || !raw.isFinite()) { value = null; lastMs = 0L; return null }
        val previous = value
        value = if (previous == null || nowMs - lastMs > maxGapMs || nowMs < lastMs) raw else alpha * raw + (1.0 - alpha) * previous
        lastMs = nowMs
        return value
    }

    fun reset() { value = null; lastMs = 0L }
}
