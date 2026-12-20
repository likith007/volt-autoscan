package com.volt.autoscan.insights

import com.volt.autoscan.data.AlertEventEntity
import com.volt.autoscan.data.DtcScanWithRecords
import com.volt.autoscan.data.HealthSnapshotEntity
import com.volt.autoscan.data.MaintenanceItemEntity
import com.volt.autoscan.data.RefuelEntity
import com.volt.autoscan.data.TripEntity

/** Pure, local-only aggregates derived from already-persisted rows. No estimates are invented. */
data class TripInsights(
    val tripsCounted: Int = 0,
    val totalDistanceKm: Double = 0.0,
    val totalFuelL: Double = 0.0,
    val totalCost: Double = 0.0,
    val averageKmPerL: Double? = null,
    val bestTripKmPerL: Double? = null,
    val worstTripKmPerL: Double? = null,
    val lastTripAtMs: Long? = null,
)

data class RefuelInsights(
    val count: Int = 0,
    val totalLitres: Double = 0.0,
    val totalCost: Double = 0.0,
    val averagePricePerLitre: Double? = null,
    val lastRefuelAtMs: Long? = null,
)

data class DiagnosticsInsights(
    val scanCount: Int = 0,
    val storedCodes: Int = 0,
    val pendingCodes: Int = 0,
    val permanentCodes: Int = 0,
    val latestScanAtMs: Long? = null,
    val latestStored: Int = 0,
    val latestPending: Int = 0,
    val latestPermanent: Int = 0,
    val latestClearEvent: Boolean = false,
)

data class HealthInsights(
    val snapshotCount: Int = 0,
    val latestScore: Int? = null,
    val latestSummary: String = "",
    val latestAtMs: Long? = null,
    val latestCriticalCount: Int = 0,
    val lowestScore: Int? = null,
    val highestScore: Int? = null,
)

data class MaintenanceInsights(
    val total: Int = 0,
    val open: Int = 0,
    val completed: Int = 0,
    val overdueOpen: Int = 0,
)

data class AlertInsights(
    val recorded: Int = 0,
    val unacknowledged: Int = 0,
)

data class InsightsSummary(
    val trips: TripInsights = TripInsights(),
    val refuels: RefuelInsights = RefuelInsights(),
    val diagnostics: DiagnosticsInsights = DiagnosticsInsights(),
    val health: HealthInsights = HealthInsights(),
    val maintenance: MaintenanceInsights = MaintenanceInsights(),
    val alerts: AlertInsights = AlertInsights(),
)

/**
 * Aggregates persisted rows conservatively:
 *  - totals only include trips still flagged includedInTotals (Reset Totals exclusion is respected);
 *  - average km/L is distance-weighted from summed distance and fuel, never a mean of means;
 *  - unavailable averages stay null so the UI shows "--" rather than a fabricated number.
 */
object InsightsAggregator {
    fun summarize(
        trips: List<TripEntity>,
        refuels: List<RefuelEntity>,
        scans: List<DtcScanWithRecords>,
        healthSnapshots: List<HealthSnapshotEntity>,
        maintenance: List<MaintenanceItemEntity>,
        alerts: List<AlertEventEntity>,
        nowMs: Long,
    ): InsightsSummary {
        val counted = trips.filter { it.includedInTotals }
        val distance = counted.sumOf { it.distanceKm.coerceAtLeast(0.0) }
        val fuel = counted.sumOf { it.fuelUsedL.coerceAtLeast(0.0) }
        val cost = counted.sumOf { it.estimatedCost.coerceAtLeast(0.0) }
        val tripAverages = counted.mapNotNull { trip ->
            val avg = trip.avgKmPerL
            if (avg != null && avg.isFinite() && avg > 0.0 && trip.distanceKm > 0.5 && trip.fuelUsedL > 0.0) avg else null
        }
        val tripInsights = TripInsights(
            tripsCounted = counted.size,
            totalDistanceKm = distance,
            totalFuelL = fuel,
            totalCost = cost,
            averageKmPerL = if (distance > 0.0 && fuel > 0.0) distance / fuel else null,
            bestTripKmPerL = tripAverages.maxOrNull(),
            worstTripKmPerL = tripAverages.minOrNull(),
            lastTripAtMs = counted.maxOfOrNull { it.endedAtMs },
        )

        val refuelLitres = refuels.sumOf { it.litres.coerceAtLeast(0.0) }
        val refuelCost = refuels.sumOf { it.totalCost.coerceAtLeast(0.0) }
        val refuelInsights = RefuelInsights(
            count = refuels.size,
            totalLitres = refuelLitres,
            totalCost = refuelCost,
            averagePricePerLitre = if (refuelLitres > 0.0 && refuelCost > 0.0) refuelCost / refuelLitres else null,
            lastRefuelAtMs = refuels.maxOfOrNull { it.timestampMs },
        )

        val latestScan = scans.maxByOrNull { it.scan.timestampMs }
        val diagnostics = DiagnosticsInsights(
            scanCount = scans.size,
            storedCodes = scans.sumOf { it.scan.storedCount.coerceAtLeast(0) },
            pendingCodes = scans.sumOf { it.scan.pendingCount.coerceAtLeast(0) },
            permanentCodes = scans.sumOf { it.scan.permanentCount.coerceAtLeast(0) },
            latestScanAtMs = latestScan?.scan?.timestampMs,
            latestStored = latestScan?.scan?.storedCount ?: 0,
            latestPending = latestScan?.scan?.pendingCount ?: 0,
            latestPermanent = latestScan?.scan?.permanentCount ?: 0,
            latestClearEvent = latestScan?.scan?.clearEvent ?: false,
        )

        val latestHealth = healthSnapshots.maxByOrNull { it.timestampMs }
        val scores = healthSnapshots.map { it.overall }
        val health = HealthInsights(
            snapshotCount = healthSnapshots.size,
            latestScore = latestHealth?.overall,
            latestSummary = latestHealth?.summary.orEmpty(),
            latestAtMs = latestHealth?.timestampMs,
            latestCriticalCount = latestHealth?.criticalCount ?: 0,
            lowestScore = scores.minOrNull(),
            highestScore = scores.maxOrNull(),
        )

        val maintenanceInsights = MaintenanceInsights(
            total = maintenance.size,
            open = maintenance.count { !it.completed },
            completed = maintenance.count { it.completed },
            overdueOpen = maintenance.count { !it.completed && it.dueAtMs != null && it.dueAtMs in 1 until nowMs },
        )

        return InsightsSummary(
            trips = tripInsights,
            refuels = refuelInsights,
            diagnostics = diagnostics,
            health = health,
            maintenance = maintenanceInsights,
            alerts = AlertInsights(
                recorded = alerts.size,
                unacknowledged = alerts.count { !it.acknowledged },
            ),
        )
    }
}
