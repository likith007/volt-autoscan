package com.volt.autoscan.fuel

import kotlin.math.abs
import kotlin.math.roundToInt

enum class FaultSeverity(val label: String) { CRITICAL("Critical"), HIGH("High"), MEDIUM("Medium"), LOW("Low"), INFO("Info"), UNKNOWN("Unknown") }

enum class HealthArea(val label: String) {
    ENGINE("Engine"), FUEL_SYSTEM("Fuel system"), COOLING("Cooling system"), CHARGING("Charging system"),
    SENSOR_RELIABILITY("Sensor reliability"), UNCLASSIFIED("Unclassified codes")
}

data class HealthDtc(
    val code: String,
    val title: String,
    val severity: FaultSeverity,
    val area: HealthArea,
    val known: Boolean,
    val status: String = "STORED"
)

data class HealthInputs(
    val engineRunning: Boolean? = null,
    val dtcs: List<HealthDtc> = emptyList(),
    val dtcScanAvailable: Boolean = false,
    val coolantC: Double? = null,
    val voltageV: Double? = null,
    val stftPercent: Double? = null,
    val ltftPercent: Double? = null,
    val rpmAvailable: Boolean = false,
    val speedAvailable: Boolean = false,
    val coolantSensorAdvertised: Boolean = false,
    val voltageSensorAdvertised: Boolean = false,
    val fuelDataAvailable: Boolean = false,
    val sensorsWorking: Int = 0,
    val sensorsUnreliable: Int = 0,
    val sensorsUnsupported: Int = 0,
    val sensorsNotTested: Int = 0
)

data class HealthCategory(val area: HealthArea, val score: Int, val weight: Int, val factors: List<String>, val missing: List<String>)

/** How much evidence backs an assessment. Only SUFFICIENT may be presented as a numeric score. */
enum class HealthEvidence(val label: String) {
    INSUFFICIENT("NOT VERIFIED"),
    PARTIAL("PARTIAL"),
    SUFFICIENT("VERIFIED")
}

data class HealthAssessment(
    val overall: Int,
    val confidence: Confidence,
    val confidencePercent: Int,
    val categories: List<HealthCategory>,
    val criticalFaults: List<String>,
    val missingInformation: List<String>,
    val notes: List<String>,
    val informationalOnly: Boolean = true,
    val evidence: HealthEvidence = HealthEvidence.INSUFFICIENT
) {
    val disclaimer: String get() = "Informational assessment only — not a certified mechanical inspection."

    /** A numeric 0–100 score is only meaningful with a completed DTC scan and live evidence. */
    val verified: Boolean get() = evidence == HealthEvidence.SUFFICIENT

    /** Never show a fabricated number: unverified assessments display as "--". */
    val displayOverall: String get() = if (verified) overall.toString() else "--"

    val evidenceLabel: String get() = if (verified) evidence.label else "NOT VERIFIED"
}

/**
 * Transparent 0–100 vehicle health assessment. Optional unsupported sensors never reduce the score.
 * Missing critical information lowers confidence; critical faults are always listed and cap the overall score.
 */
object HealthCalculator {
    private val weights = mapOf(
        HealthArea.ENGINE to 30, HealthArea.FUEL_SYSTEM to 20, HealthArea.COOLING to 15,
        HealthArea.CHARGING to 15, HealthArea.SENSOR_RELIABILITY to 20
    )

    fun assess(inputs: HealthInputs): HealthAssessment {
        val scores = weights.keys.associateWith { 100 }.toMutableMap()
        val factors = weights.keys.associateWith { mutableListOf<String>() }.toMutableMap()
        val missing = linkedSetOf<String>()
        val critical = mutableListOf<String>()
        var unclassifiedPenalty = 0
        val notes = mutableListOf<String>()

        // --- DTCs -------------------------------------------------------------------------------
        if (inputs.dtcScanAvailable) {
            if (inputs.dtcs.isEmpty()) {
                weights.keys.forEach { factors.getValue(it) += "No diagnostic trouble codes reported in the last scan" }
            }
            for (d in inputs.dtcs) {
                val penalty = when (d.severity) {
                    FaultSeverity.CRITICAL -> 60
                    FaultSeverity.HIGH -> 30
                    FaultSeverity.MEDIUM -> 15
                    FaultSeverity.LOW -> 6
                    FaultSeverity.INFO -> 0
                    FaultSeverity.UNKNOWN -> 0
                }
                val label = "${d.status.lowercase().replaceFirstChar { it.uppercase() }} ${d.code}" + if (d.known) ": ${d.title}" else " (description unknown in local database)"
                if (d.severity == FaultSeverity.CRITICAL || d.severity == FaultSeverity.HIGH || d.severity == FaultSeverity.UNKNOWN) {
                    if (d.severity == FaultSeverity.CRITICAL) critical += label
                }
                if (d.area == HealthArea.UNCLASSIFIED || d.area == HealthArea.SENSOR_RELIABILITY) {
                    unclassifiedPenalty += if (d.severity == FaultSeverity.UNKNOWN) 8 else penalty
                    notes += "Code $label is not attributed to a specific health category; it lowers the overall score and confidence."
                } else {
                    scores[d.area] = (scores.getValue(d.area) - penalty).coerceAtLeast(0)
                    if (penalty > 0) factors.getValue(d.area) += label
                }
            }
        } else {
            missing += "Diagnostic trouble code scan has not been run in this session"
        }

        // --- Coolant / cooling -----------------------------------------------------------------
        val engineOn = inputs.engineRunning == true
        if (inputs.coolantC != null) {
            val c = inputs.coolantC
            when {
                c >= 105.0 -> { scores[HealthArea.COOLING] = (scores.getValue(HealthArea.COOLING) - 65).coerceAtLeast(0); factors.getValue(HealthArea.COOLING) += "Coolant temperature ${fmt(c)} °C is in the overheating range"; critical += "Engine coolant temperature ${fmt(c)} °C (critical threshold ≥ 105 °C)" }
                c >= 100.0 -> { scores[HealthArea.COOLING] = (scores.getValue(HealthArea.COOLING) - 10).coerceAtLeast(0); factors.getValue(HealthArea.COOLING) += "Coolant temperature ${fmt(c)} °C is elevated" }
                c < -20.0 -> factors.getValue(HealthArea.COOLING) += "Coolant sensor reading ${fmt(c)} °C is implausible or extremely cold"
                else -> factors.getValue(HealthArea.COOLING) += "Coolant temperature ${fmt(c)} °C is within the normal operating range"
            }
        } else {
            missing += "Live coolant temperature is unavailable"
        }
        if (!inputs.coolantSensorAdvertised) missing += "Coolant temperature PID is not advertised by the ECU"

        // --- Charging ---------------------------------------------------------------------------
        val v = inputs.voltageV
        if (v != null) {
            if (engineOn) {
                when {
                    v < 11.8 -> { scores[HealthArea.CHARGING] = (scores.getValue(HealthArea.CHARGING) - 55).coerceAtLeast(0); factors.getValue(HealthArea.CHARGING) += "Control module voltage ${fmt(v)} V is critically low while the engine is running"; critical += "Charging voltage ${fmt(v)} V with engine running (below 11.8 V)" }
                    v < 12.2 -> { scores[HealthArea.CHARGING] = (scores.getValue(HealthArea.CHARGING) - 30).coerceAtLeast(0); factors.getValue(HealthArea.CHARGING) += "Control module voltage ${fmt(v)} V is low with the engine running" }
                    v < 12.9 -> { scores[HealthArea.CHARGING] = (scores.getValue(HealthArea.CHARGING) - 12).coerceAtLeast(0); factors.getValue(HealthArea.CHARGING) += "Control module voltage ${fmt(v)} V is below typical charging range" }
                    v < 13.2 -> { scores[HealthArea.CHARGING] = (scores.getValue(HealthArea.CHARGING) - 3).coerceAtLeast(0); factors.getValue(HealthArea.CHARGING) += "Control module voltage ${fmt(v)} V is slightly low (some vehicles use smart charging)" }
                    v > 16.0 -> { scores[HealthArea.CHARGING] = (scores.getValue(HealthArea.CHARGING) - 60).coerceAtLeast(0); factors.getValue(HealthArea.CHARGING) += "Control module voltage ${fmt(v)} V is critically high"; critical += "Charging voltage ${fmt(v)} V (above 16.0 V)" }
                    v > 15.2 -> { scores[HealthArea.CHARGING] = (scores.getValue(HealthArea.CHARGING) - 30).coerceAtLeast(0); factors.getValue(HealthArea.CHARGING) += "Control module voltage ${fmt(v)} V is high" }
                    v > 14.9 -> { scores[HealthArea.CHARGING] = (scores.getValue(HealthArea.CHARGING) - 10).coerceAtLeast(0); factors.getValue(HealthArea.CHARGING) += "Control module voltage ${fmt(v)} V is slightly high" }
                    else -> factors.getValue(HealthArea.CHARGING) += "Control module voltage ${fmt(v)} V is within the expected charging range"
                }
            } else {
                factors.getValue(HealthArea.CHARGING) += "Control module voltage ${fmt(v)} V recorded with engine not confirmed running; charging output not assessed"
                missing += "Charging assessment needs confirmed engine-running voltage"
            }
        } else {
            missing += "Live control module voltage is unavailable"
        }
        if (!inputs.voltageSensorAdvertised) missing += "Control module voltage PID is not advertised by the ECU"

        // --- Fuel system ------------------------------------------------------------------------
        if (engineOn) {
            val stft = inputs.stftPercent
            val ltft = inputs.ltftPercent
            if (stft == null && ltft == null) {
                missing += "Live short/long-term fuel trims are unavailable"
            } else {
                val combined = (stft ?: 0.0) + (ltft ?: 0.0)
                val worst = maxOf(abs(combined), abs(ltft ?: 0.0) + 8.0, abs(stft ?: 0.0) + 4.0)
                val text = buildString {
                    append("Fuel trims: ")
                    if (stft != null) append("STFT ${signed(stft)}%")
                    if (stft != null && ltft != null) append(", ")
                    if (ltft != null) append("LTFT ${signed(ltft)}%")
                }
                when {
                    worst > 35.0 -> { scores[HealthArea.FUEL_SYSTEM] = (scores.getValue(HealthArea.FUEL_SYSTEM) - 35).coerceAtLeast(0); factors.getValue(HealthArea.FUEL_SYSTEM) += "$text — large correction; possible unmetered air, fuel pressure or injector issue" }
                    worst > 25.0 -> { scores[HealthArea.FUEL_SYSTEM] = (scores.getValue(HealthArea.FUEL_SYSTEM) - 20).coerceAtLeast(0); factors.getValue(HealthArea.FUEL_SYSTEM) += "$text — correction is unusually large" }
                    worst > 15.0 -> { scores[HealthArea.FUEL_SYSTEM] = (scores.getValue(HealthArea.FUEL_SYSTEM) - 8).coerceAtLeast(0); factors.getValue(HealthArea.FUEL_SYSTEM) += "$text — correction is above the typical ±10% band" }
                    else -> factors.getValue(HealthArea.FUEL_SYSTEM) += "$text — within the typical closed-loop range"
                }
            }
        } else {
            missing += "Fuel-trim assessment needs confirmed engine-running data"
        }
        if (!inputs.fuelDataAvailable) missing += "Live fuel-flow data is unavailable (ECU PID 5E, MAF or speed-density inputs missing)"

        // --- Sensors ----------------------------------------------------------------------------
        val tested = inputs.sensorsWorking + inputs.sensorsUnreliable
        if (tested > 0) {
            val unreliablePct = inputs.sensorsUnreliable * 100.0 / tested
            val penalty = (unreliablePct * 1.2).roundToInt().coerceIn(0, 80)
            scores[HealthArea.SENSOR_RELIABILITY] = 100 - penalty
            factors.getValue(HealthArea.SENSOR_RELIABILITY) += "${inputs.sensorsWorking} working, ${inputs.sensorsUnreliable} unreliable of $tested tested OBD sensors"
            if (inputs.sensorsUnreliable > 0) factors.getValue(HealthArea.SENSOR_RELIABILITY) += "${inputs.sensorsUnreliable} sensor(s) advertised or returned data that failed validation/repeated polling"
            if (inputs.sensorsUnsupported > 0) notes += "${inputs.sensorsUnsupported} optional standard PID(s) are unsupported by this ECU; unsupported sensors do not reduce the score."
        } else {
            factors.getValue(HealthArea.SENSOR_RELIABILITY) += "No validated sensors yet"
            missing += "No validated sensor inventory available"
        }
        if (inputs.sensorsNotTested > 0) missing += "${inputs.sensorsNotTested} sensor(s) are still awaiting validation"
        if (!inputs.rpmAvailable) missing += "Engine RPM is unavailable"
        if (!inputs.speedAvailable) missing += "Vehicle speed is unavailable"

        // --- Confidence -------------------------------------------------------------------------
        var confidence = 100
        if (!inputs.dtcScanAvailable) confidence -= 30
        else {
            val unknownCodes = inputs.dtcs.count { !it.known }
            confidence -= unknownCodes * 8
            if (inputs.dtcs.isNotEmpty()) confidence -= 5
        }
        if (!inputs.rpmAvailable) confidence -= 12
        if (!inputs.speedAvailable) confidence -= 8
        if (inputs.coolantC == null) confidence -= 12
        if (engineOn) {
            if (inputs.voltageV == null) confidence -= 10
            if (inputs.stftPercent == null && inputs.ltftPercent == null) confidence -= 8
        } else confidence -= 8
        if (!inputs.fuelDataAvailable) confidence -= 4
        if (tested == 0) confidence -= 10
        if (inputs.sensorsNotTested > 0) confidence -= 4
        confidence = confidence.coerceIn(0, 100)
        val anyData = inputs.dtcScanAvailable || inputs.coolantC != null || inputs.voltageV != null || tested > 0
        val conf = when {
            !anyData || confidence < 20 -> Confidence.NONE
            confidence >= 75 -> Confidence.HIGH
            confidence >= 45 -> Confidence.MEDIUM
            else -> Confidence.LOW
        }

        // Evidence gate: a score is only defensible with a completed DTC scan plus at least
        // three of four independent live evidence categories (coolant, charging voltage with a
        // confirmed running engine, fuel trims, validated sensor inventory). Anything less is
        // presented as NOT VERIFIED rather than a misleading 100/100.
        val liveSignals = listOf(
            inputs.coolantC != null,
            inputs.voltageV != null && engineOn,
            inputs.stftPercent != null || inputs.ltftPercent != null,
            tested > 0,
        ).count { it }
        val evidence = when {
            !inputs.dtcScanAvailable -> HealthEvidence.INSUFFICIENT
            liveSignals >= 3 && confidence >= 45 -> HealthEvidence.SUFFICIENT
            liveSignals >= 2 -> HealthEvidence.PARTIAL
            else -> HealthEvidence.INSUFFICIENT
        }
        if (evidence != HealthEvidence.SUFFICIENT) {
            notes += "Health score is not verified: " + when {
                !inputs.dtcScanAvailable -> "run a diagnostic trouble code scan first."
                liveSignals < 2 -> "not enough independent live signals were available."
                else -> "confidence is too low to present a score."
            }
        }

        // --- Overall ----------------------------------------------------------------------------
        var weighted = 0.0
        var totalWeight = 0
        val categories = weights.entries.map { (area, w) ->
            val categoryScore = scores.getValue(area).coerceIn(0, 100)
            weighted += categoryScore * w
            totalWeight += w
            HealthCategory(area, categoryScore, w, factors.getValue(area).toList(), missing.filter { false })
        }
        var overall = (weighted / totalWeight).roundToInt() - unclassifiedPenalty
        if (critical.isNotEmpty()) overall = minOf(overall, 40)
        overall = overall.coerceIn(0, 100)

        if (critical.isNotEmpty()) notes += "One or more critical findings are present. The overall score is capped so these are never hidden."
        if (missing.isNotEmpty()) notes += "Missing information reduces confidence, not the score."
        return HealthAssessment(overall, conf, confidence, categories, critical.toList(), missing.toList(), notes.toList(), evidence = evidence)
    }

    private fun fmt(v: Double): String = java.lang.String.format(java.util.Locale.US, "%.1f", v)
    private fun signed(v: Double): String = java.lang.String.format(java.util.Locale.US, "%+.1f", v)
}
