package com.volt.autoscan.inspection

import com.volt.autoscan.data.DtcRecordEntity
import com.volt.autoscan.fuel.HealthArea
import com.volt.autoscan.fuel.HealthAssessment
import com.volt.autoscan.obd.DtcCatalog
import com.volt.autoscan.obd.DtcUrgency
import com.volt.autoscan.obd.SensorRecord
import com.volt.autoscan.obd.Reliability

enum class InspectionStatus(val label: String) {
    PASS("EVIDENCE OK"),
    ATTENTION("ATTENTION"),
    NOT_VERIFIED("NOT VERIFIED"),
}

data class InspectionItem(
    val title: String,
    val status: InspectionStatus,
    val evidence: String,
    val advice: String,
)

data class UsedCarInspectionReport(
    val items: List<InspectionItem>,
    val disclaimer: String,
) {
    val passCount: Int get() = items.count { it.status == InspectionStatus.PASS }
    val attentionCount: Int get() = items.count { it.status == InspectionStatus.ATTENTION }
    val notVerifiedCount: Int get() = items.count { it.status == InspectionStatus.NOT_VERIFIED }
}

/**
 * Evidence-labelled used-car inspection checklist. Only items backed by this session's OBD scan,
 * verified health categories or live sensor status can be PASS/ATTENTION; everything physical or
 * unsupported stays NOT VERIFIED. Never claims a vehicle is roadworthy or fault-free.
 */
object UsedCarInspection {
    const val DISCLAIMER = "Informational OBD evidence only — not a mechanical inspection or roadworthiness certificate. Physical items remain NOT VERIFIED."

    fun build(
        health: HealthAssessment?,
        latestScanAvailable: Boolean,
        dtcRecords: List<DtcRecordEntity>,
        sensors: List<SensorRecord>,
        fuelAvailable: Boolean,
        fuelReason: String? = null,
    ): UsedCarInspectionReport {
        val items = ArrayList<InspectionItem>()

        // 1. Trouble codes (most recent scan's records).
        if (!latestScanAvailable) {
            items += InspectionItem(
                "Trouble-code scan",
                InspectionStatus.NOT_VERIFIED,
                "No completed Mode 03/07/0A scan is stored for this vehicle.",
                "Run a diagnostic scan with the ignition on. Do not rely on the absence of a dash warning lamp.",
            )
        } else if (dtcRecords.isEmpty()) {
            items += InspectionItem(
                "Trouble-code scan",
                InspectionStatus.PASS,
                "The latest completed scan reported no stored, pending or permanent codes.",
                "Keep the scan report. Codes can reappear after a test drive or battery reconnect.",
            )
        } else {
            val urgent = dtcRecords.filter { DtcCatalog.describe(it.code).urgency == DtcUrgency.IMMEDIATE }
            val soon = dtcRecords.filter { DtcCatalog.describe(it.code).urgency == DtcUrgency.SOON }
            val unknown = dtcRecords.filter { DtcCatalog.describe(it.code).urgency == DtcUrgency.UNKNOWN && !it.known }
            val codes = dtcRecords.joinToString(", ") { "${it.code} (${it.status})" }
            items += InspectionItem(
                "Trouble-code scan",
                InspectionStatus.ATTENTION,
                "${dtcRecords.size} code(s) in the latest scan: $codes",
                when {
                    urgent.isNotEmpty() -> "Immediate urgency: ${urgent.joinToString(", ") { it.code }}. Stop safely and get professional diagnosis before buying or driving hard."
                    soon.isNotEmpty() -> "Inspect soon: ${soon.joinToString(", ") { it.code }}. Use freeze-frame data and a pre-purchase mechanic check."
                    unknown.isNotEmpty() -> "Unknown code(s) ${unknown.joinToString(", ") { it.code }} are not in the local catalogue and their meaning is not guessed. Do not assume they are minor; consult manufacturer service data and have a pre-purchase check."
                    else -> "Emissions/monitor codes only. Diagnose at a service; do not clear codes to hide them."
                },
            )
        }

        // 2. Category findings — only when health evidence is sufficient.
        fun categoryItem(title: String, area: HealthArea, passText: String, issueAdvice: String) {
            val h = health
            if (h == null || !h.verified) {
                items += InspectionItem(title, InspectionStatus.NOT_VERIFIED, "Not enough live evidence to assess this system.", issueAdvice)
                return
            }
            val cat = h.categories.firstOrNull { it.area == area }
            if (cat == null) {
                items += InspectionItem(title, InspectionStatus.NOT_VERIFIED, "Category was not assessed.", issueAdvice)
                return
            }
            val issues = cat.factors.filter { f ->
                !f.contains("within", ignoreCase = true) && !f.contains("No diagnostic trouble codes", ignoreCase = true) &&
                    !f.contains("working, 0 unreliable", ignoreCase = true)
            }
            if (cat.score >= 75 && issues.isEmpty()) {
                items += InspectionItem(title, InspectionStatus.PASS, passText, "Re-check at the next service interval.")
            } else {
                items += InspectionItem(
                    title, InspectionStatus.ATTENTION,
                    "Evidence score ${cat.score}/100: " + (issues.ifEmpty { cat.factors }).joinToString("; "),
                    issueAdvice,
                )
            }
        }
        categoryItem(
            "Engine & ignition evidence", HealthArea.ENGINE,
            "No engine/ignition code or misfire evidence in the current session.",
            "Have misfire, timing and mechanical items checked by a workshop.",
        )
        categoryItem(
            "Fuel system & trims", HealthArea.FUEL_SYSTEM,
            "Fuel trims are within the typical closed-loop range.",
            "Check intake leaks, fuel pressure and injectors; compare live trims during a test drive.",
        )
        categoryItem(
            "Cooling system", HealthArea.COOLING,
            "Coolant temperature is in the normal operating range with no cooling codes.",
            "Check coolant level when cold, leaks, thermostat and fan operation.",
        )
        categoryItem(
            "Charging system", HealthArea.CHARGING,
            "Charging voltage with the engine running is within the expected range.",
            "Have the battery and alternator load-tested.",
        )
        val unreliable = sensors.count { it.status == Reliability.UNRELIABLE }
        val working = sensors.count { it.status == Reliability.WORKING }
        if (working == 0 && unreliable == 0) {
            items += InspectionItem(
                "Sensor validation", InspectionStatus.NOT_VERIFIED,
                "No live-validated OBD sensors are available yet.",
                "Connect with the ignition on and let live data validate.",
            )
        } else if (unreliable > 0) {
            items += InspectionItem(
                "Sensor validation", InspectionStatus.ATTENTION,
                "$working sensor(s) working, $unreliable unreliable/rejected reading(s).",
                "Unreliable readings were excluded, not trusted. Investigate sensor/wiring faults before purchase.",
            )
        } else {
            items += InspectionItem(
                "Sensor validation", InspectionStatus.PASS,
                "$working live OBD sensor(s) passed validation; unsupported PIDs do not reduce this.",
                "Unsupported optional PIDs are not faults.",
            )
        }

        // 3. Fuel data honesty.
        if (fuelAvailable) {
            items += InspectionItem(
                "Fuel calculation availability", InspectionStatus.PASS,
                "At least one supported fuel-rate method (ECU 5E, MAF or speed-density) produced a value.",
                "Confirm fuel consumption over a full tank before relying on it.",
            )
        } else {
            items += InspectionItem(
                "Fuel calculation availability", InspectionStatus.NOT_VERIFIED,
                fuelReason ?: "No reliable fuel input was available (ECU 5E, MAF, MAP/IAT/RPM).",
                "Do not estimate fuel economy from incomplete data; verify during a road test.",
            )
        }

        // 4. Physical / history items always NOT VERIFIED by OBD alone.
        val physical = listOf(
            "Body, paint & accident history" to "Inspect panel gaps, paint match and structural repairs on a lift.",
            "Tyre tread, age & brakes" to "Measure tread depth, DOT dates, pad/rotor thickness and brake fluid.",
            "Oil leaks & fluids" to "Check engine/transmission leaks, oil condition, coolant and brake fluid.",
            "Suspension & steering" to "Inspect bushes, dampers, ball joints and play with the wheels raised.",
            "Service history & odometer" to "Verify stamped service records, odometer consistency and recall status.",
        )
        for ((title, advice) in physical) {
            items += InspectionItem(title, InspectionStatus.NOT_VERIFIED, "Not measurable through OBD-II by this app.", advice)
        }

        return UsedCarInspectionReport(items, DISCLAIMER)
    }
}
