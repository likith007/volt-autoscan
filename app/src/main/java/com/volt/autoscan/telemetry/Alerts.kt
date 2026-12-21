package com.volt.autoscan.telemetry

import com.volt.autoscan.fuel.FuelInputs
import com.volt.autoscan.fuel.FuelProvenance
import com.volt.autoscan.fuel.FuelResult
import com.volt.autoscan.fuel.LoopStatus
import java.util.Locale

enum class AlertLevel(val label: String) {
    WARNING("Warning"), CRITICAL("Critical")
}

/**
 * Passive alert limits. Coolant and RPM limits are vehicle-specific and optional: null (the
 * default) means unverified, so no redline or overheating alarm is invented from generic
 * assumptions. Only a value the user has verified for the active vehicle enables those alarms.
 */
data class AlertThresholds(
    val coolantWarnC: Double? = null,
    val coolantCriticalC: Double? = null,
    val voltageLowV: Double = 11.8,
    val voltageHighV: Double = 15.2,
    val rpmHigh: Double? = null,
)

data class ActiveAlert(
    val key: String,
    val title: String,
    val message: String,
    val level: AlertLevel,
)

/** Passive, read-only driving alerts derived from validated live telemetry and the last DTC scan. */
object AlertEvaluator {
    fun evaluate(
        usable: UsableTelemetry,
        thresholds: AlertThresholds,
        engineRunning: Boolean?,
        latestScanRecords: List<com.volt.autoscan.data.DtcRecordEntity> = emptyList(),
    ): List<ActiveAlert> {
        val out = ArrayList<ActiveAlert>()
        fun f(v: Double, decimals: Int = 1) = String.format(Locale.US, "%.${decimals}f", v)

        usable.value(TelemetryMapper.PID_COOLANT)?.let { c ->
            val warn = thresholds.coolantWarnC
            val crit = thresholds.coolantCriticalC
            when {
                crit != null && c >= crit -> out.add(
                    ActiveAlert(
                        key = "coolant_critical", title = "Coolant overheating",
                        message = "Coolant ${f(c)} °C (verified critical threshold ${f(crit, 0)} °C). Stop safely as soon as traffic allows and switch off the engine.",
                        level = AlertLevel.CRITICAL,
                    )
                )
                warn != null && c >= warn -> out.add(
                    ActiveAlert(
                        key = "coolant_high", title = "Coolant temperature high",
                        message = "Coolant ${f(c)} °C (verified warning threshold ${f(warn, 0)} °C). Monitor closely and reduce load.",
                        level = AlertLevel.WARNING,
                    )
                )
            }
        }

        if (engineRunning == true) {
            usable.value(TelemetryMapper.PID_VOLTAGE)?.let { v ->
                when {
                    v < thresholds.voltageLowV -> out.add(
                        ActiveAlert(
                            key = "voltage_low", title = "Battery voltage critical",
                            message = "Battery/charging voltage ${f(v)} V while running (below ${f(thresholds.voltageLowV)} V). Stop safely where possible and check belt, terminals and alternator.",
                            level = AlertLevel.CRITICAL,
                        )
                    )
                    v > thresholds.voltageHighV -> out.add(
                        ActiveAlert(
                            key = "voltage_high", title = "Charging voltage high",
                            message = "Charging voltage ${f(v)} V while running (above ${f(thresholds.voltageHighV)} V). Have the voltage regulator checked.",
                            level = AlertLevel.WARNING,
                        )
                    )
                }
            }
        }

        val rpmLimit = thresholds.rpmHigh
        usable.value(TelemetryMapper.PID_RPM)?.let { rpm ->
            if (rpmLimit != null && rpm > rpmLimit) {
                out.add(
                    ActiveAlert(
                        key = "rpm_high", title = "Engine speed high",
                        message = "Engine speed ${f(rpm, 0)} rpm is above the verified redline ${f(rpmLimit, 0)} rpm.",
                        level = AlertLevel.WARNING,
                    )
                )
            }
        }

        for (rec in latestScanRecords) {
            if (rec.known && rec.severity.trim().uppercase(Locale.US) == "CRITICAL") {
                out.add(
                    ActiveAlert(
                        key = "dtc_${rec.code}", title = "Critical code ${rec.code}",
                        message = "${rec.description} (${rec.status}). Prompt professional diagnosis recommended.",
                        level = AlertLevel.CRITICAL,
                    )
                )
            }
        }
        return out.sortedByDescending { it.level }
    }
}

/**
 * Edge-triggered alert tracker with a hold window so flickering readings do not spam events.
 * Returns only alerts that became newly active; [update] never suppresses display of active alerts.
 */
class AlertTracker(private val holdMs: Long = 10_000L) {
    private val lastSeenMs = HashMap<String, Long>()

    fun update(alerts: List<ActiveAlert>, nowMs: Long): List<ActiveAlert> {
        val seen = alerts.map { it.key }.toSet()
        val newly = alerts.filter { !lastSeenMs.containsKey(it.key) }
        for (a in alerts) lastSeenMs[a.key] = nowMs
        val expired = lastSeenMs.filter { (k, t) -> k !in seen && nowMs - t >= holdMs }.keys
        expired.forEach { lastSeenMs.remove(it) }
        return newly
    }

    fun activeKeys(): Set<String> = lastSeenMs.keys.toSet()

    fun reset() = lastSeenMs.clear()
}

/** Presentation helpers that never invent numbers. */
object DisplayFormat {
    fun fuelValue(result: FuelResult, smoothedLph: Double?): String {
        val v = smoothedLph ?: result.litresPerHour ?: return "--"
        if (!v.isFinite()) return "--"
        return String.format(Locale.US, "%.2f", v)
    }

    fun provenanceLabel(result: FuelResult): String = when (result.provenance) {
        FuelProvenance.ECU_MEASURED -> "ECU MEASURED"
        FuelProvenance.CALCULATED -> "CALCULATED"
        FuelProvenance.ESTIMATED -> "ESTIMATED"
        FuelProvenance.MANUAL -> "MANUAL"
        FuelProvenance.UNAVAILABLE -> "UNAVAILABLE"
    }

    fun confidenceLabel(result: FuelResult): String = "${result.confidence.label.uppercase(Locale.US)} CONFIDENCE"

    fun fuelMethodNote(result: FuelResult): String = when (result.method) {
        com.volt.autoscan.fuel.FuelMethod.ECU_FUEL_RATE -> "Direct ECU PID 0x5E fuel rate"
        com.volt.autoscan.fuel.FuelMethod.MAF -> "MAF airflow → fuel, fixed AFR/lambda"
        com.volt.autoscan.fuel.FuelMethod.SPEED_DENSITY -> "MAP speed-density estimate (assumptions used)"
        com.volt.autoscan.fuel.FuelMethod.NONE -> "Waiting for ECU fuel rate, MAF or MAP/IAT"
    }

    fun kmPerL(value: Double?): String = value?.takeIf { it.isFinite() }?.let { String.format(Locale.US, "%.1f", it) } ?: "--"
    fun lPer100(value: Double?): String = value?.takeIf { it.isFinite() }?.let { String.format(Locale.US, "%.1f", it) } ?: "--"
    fun fixed(value: Double?, decimals: Int): String =
        if (value == null || !value.isFinite()) "--" else String.format(Locale.US, "%.${decimals.coerceIn(0, 3)}f", value)

    fun duration(seconds: Double): String {
        if (!seconds.isFinite() || seconds < 0) return "--"
        val total = seconds.toLong()
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
    }
}

/** Kept here for unit tests of fuel-input precedence independent of Android. */
object FuelMappingCheck {
    fun map(usable: UsableTelemetry): FuelInputs = TelemetryMapper.toFuelInputs(usable)
    fun loop(status: Double?): LoopStatus = TelemetryMapper.loopStatus(status)
}
