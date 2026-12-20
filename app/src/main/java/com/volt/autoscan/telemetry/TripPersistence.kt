package com.volt.autoscan.telemetry

import com.volt.autoscan.data.ActiveTripEntity
import com.volt.autoscan.data.HealthSnapshotEntity
import com.volt.autoscan.data.TripEntity
import com.volt.autoscan.fuel.CompletedTrip
import com.volt.autoscan.fuel.HealthAssessment
import com.volt.autoscan.fuel.TripState

object TripPersistence {
    fun TripState.toEntity(vehicleId: Long = 1L): ActiveTripEntity = ActiveTripEntity(
        vehicleId = vehicleId,
        startedAtMs = startedAtMs, updatedAtMs = updatedAtMs,
        drivingSec = drivingSec, idleSec = idleSec, unclassifiedSec = unclassifiedSec,
        distanceKm = distanceKm, fuelUsedL = fuelUsedL, idleFuelL = idleFuelL,
        maxSpeedKph = maxSpeedKph, estimatedCost = estimatedCost, interruptions = interruptions,
        validFuelSec = validFuelSec, ecuSec = ecuSec, mafSec = mafSec, sdSec = sdSec,
        unavailableSec = unavailableSec, ecuMethodSec = ecuMethodSec, mafMethodSec = mafMethodSec,
        sdMethodSec = sdMethodSec,
    )

    fun ActiveTripEntity.toTripState(): TripState = TripState(
        startedAtMs = startedAtMs, updatedAtMs = updatedAtMs,
        drivingSec = drivingSec, idleSec = idleSec, unclassifiedSec = unclassifiedSec,
        distanceKm = distanceKm, fuelUsedL = fuelUsedL, idleFuelL = idleFuelL,
        maxSpeedKph = maxSpeedKph, estimatedCost = estimatedCost, interruptions = interruptions,
        validFuelSec = validFuelSec, ecuSec = ecuSec, mafSec = mafSec, sdSec = sdSec,
        unavailableSec = unavailableSec, ecuMethodSec = ecuMethodSec, mafMethodSec = mafMethodSec,
        sdMethodSec = sdMethodSec,
    )

    fun CompletedTrip.toEntity(createdAtMs: Long): TripEntity = TripEntity(
        startedAtMs = startedAtMs, endedAtMs = endedAtMs, durationSec = durationSec,
        drivingSec = drivingSec, idleSec = idleSec, unclassifiedSec = unclassifiedSec,
        distanceKm = distanceKm, avgSpeedKph = avgSpeedKph, maxSpeedKph = maxSpeedKph,
        fuelUsedL = fuelUsedL, idleFuelL = idleFuelL, avgKmPerL = avgKmPerL,
        estimatedCost = estimatedCost, connectionInterruptions = connectionInterruptions,
        fuelProvenance = fuelProvenance.name, fuelMethod = fuelMethod.name, confidence = confidence.name,
        fuelValidFraction = fuelValidFraction, dataQualityNote = dataQualityNote,
        createdAtMs = createdAtMs, includedInTotals = true, tripStatus = status.name,
    )
}

object HealthSnapshots {
    fun jsonEscape(s: String): String {
        val sb = StringBuilder(s.length + 8)
        for (ch in s) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) sb.append(String.format(java.util.Locale.US, "\\u%04x", ch.code)) else sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun categoriesJson(a: HealthAssessment): String = a.categories.joinToString(prefix = "[", postfix = "]") { c ->
        val factors = c.factors.joinToString(prefix = "[", postfix = "]") { "\"${jsonEscape(it)}\"" }
        val missing = c.missing.joinToString(prefix = "[", postfix = "]") { "\"${jsonEscape(it)}\"" }
        "{\"area\":\"${c.area.name}\",\"label\":\"${jsonEscape(c.area.label)}\",\"score\":${c.score},\"weight\":${c.weight},\"factors\":$factors,\"missing\":$missing}"
    }

    fun criticalJson(a: HealthAssessment): String =
        a.criticalFaults.joinToString(prefix = "[", postfix = "]") { "\"${jsonEscape(it)}\"" }

    fun summary(a: HealthAssessment): String {
        val head = when {
            a.criticalFaults.isNotEmpty() -> "${a.criticalFaults.size} critical finding(s)"
            a.overall >= 85 -> "No critical findings; overall condition looks good"
            a.overall >= 60 -> "No critical findings; some items need attention"
            else -> "Several findings need attention"
        }
        val missing = if (a.missingInformation.isNotEmpty()) "; ${a.missingInformation.size} information gap(s) lower confidence" else ""
        return "$head$missing."
    }

    fun from(a: HealthAssessment, timestampMs: Long): HealthSnapshotEntity = HealthSnapshotEntity(
        timestampMs = timestampMs,
        overall = a.overall,
        confidence = a.confidence.name,
        confidencePercent = a.confidencePercent,
        criticalCount = a.criticalFaults.size,
        summary = summary(a),
        categoriesJson = categoriesJson(a),
        criticalJson = criticalJson(a),
    )
}
