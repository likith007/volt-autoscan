package com.volt.autoscan.insights

import com.volt.autoscan.data.AlertEventEntity
import com.volt.autoscan.data.DtcScanEntity
import com.volt.autoscan.data.DtcScanWithRecords
import com.volt.autoscan.data.HealthSnapshotEntity
import com.volt.autoscan.data.MaintenanceItemEntity
import com.volt.autoscan.data.RefuelEntity
import com.volt.autoscan.data.TripEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Pure JVM tests for local persisted-data aggregation; no fabricated values on empty data. */
class InsightsAggregatorTest {
    private fun trip(
        id: Long,
        distanceKm: Double,
        fuelL: Double,
        avgKmPerL: Double?,
        cost: Double = 0.0,
        endedAtMs: Long = id * 1000,
        included: Boolean = true,
    ) = TripEntity(
        id = id,
        startedAtMs = endedAtMs - 500,
        endedAtMs = endedAtMs,
        durationSec = 500.0,
        drivingSec = 400.0,
        idleSec = 50.0,
        unclassifiedSec = 50.0,
        distanceKm = distanceKm,
        avgSpeedKph = 30.0,
        maxSpeedKph = 60.0,
        fuelUsedL = fuelL,
        idleFuelL = 0.1,
        avgKmPerL = avgKmPerL,
        estimatedCost = cost,
        connectionInterruptions = 0,
        fuelProvenance = "CALCULATED",
        fuelMethod = "MAF",
        confidence = "HIGH",
        fuelValidFraction = 1.0,
        dataQualityNote = "",
        includedInTotals = included,
    )

    private fun scan(id: Long, timestampMs: Long, stored: Int, pending: Int, permanent: Int, clear: Boolean = false) =
        DtcScanWithRecords(
            scan = DtcScanEntity(
                id = id,
                timestampMs = timestampMs,
                storedCount = stored,
                pendingCount = pending,
                permanentCount = permanent,
                clearEvent = clear,
            ),
            records = emptyList(),
        )

    @Test fun emptyDataProducesNoFabricatedAveragesOrTotals() {
        val summary = InsightsAggregator.summarize(
            trips = emptyList(),
            refuels = emptyList(),
            scans = emptyList(),
            healthSnapshots = emptyList(),
            maintenance = emptyList(),
            alerts = emptyList(),
            nowMs = 10_000,
        )
        assertEquals(0, summary.trips.tripsCounted)
        assertEquals(0.0, summary.trips.totalDistanceKm, 0.0)
        assertNull(summary.trips.averageKmPerL)
        assertNull(summary.trips.bestTripKmPerL)
        assertNull(summary.trips.worstTripKmPerL)
        assertNull(summary.trips.lastTripAtMs)
        assertEquals(0, summary.refuels.count)
        assertNull(summary.refuels.averagePricePerLitre)
        assertNull(summary.refuels.lastRefuelAtMs)
        assertEquals(0, summary.diagnostics.scanCount)
        assertNull(summary.diagnostics.latestScanAtMs)
        assertEquals(0, summary.health.snapshotCount)
        assertNull(summary.health.latestScore)
        assertNull(summary.health.lowestScore)
        assertEquals(0, summary.maintenance.total)
        assertEquals(0, summary.alerts.recorded)
    }

    @Test fun tripsAreDistanceWeightedAndRespectResetExclusion() {
        val summary = InsightsAggregator.summarize(
            trips = listOf(
                trip(1, distanceKm = 100.0, fuelL = 10.0, avgKmPerL = 10.0, cost = 500.0, endedAtMs = 2000),
                trip(2, distanceKm = 300.0, fuelL = 10.0, avgKmPerL = 30.0, cost = 900.0, endedAtMs = 5000),
                // Tiny-distance outlier is excluded from best/worst averages.
                trip(3, distanceKm = 0.2, fuelL = 0.1, avgKmPerL = 2.0, cost = 10.0, endedAtMs = 6000),
                // Deliberately reset trip remains stored but not counted in totals.
                trip(4, distanceKm = 999.0, fuelL = 1.0, avgKmPerL = 999.0, cost = 9999.0, endedAtMs = 9000, included = false),
            ),
            refuels = emptyList(),
            scans = emptyList(),
            healthSnapshots = emptyList(),
            maintenance = emptyList(),
            alerts = emptyList(),
            nowMs = 10_000,
        )
        val t = summary.trips
        assertEquals(3, t.tripsCounted)
        assertEquals(400.2, t.totalDistanceKm, 1e-9)
        assertEquals(20.1, t.totalFuelL, 1e-9)
        assertEquals(400.2 / 20.1, t.averageKmPerL!!, 1e-9)
        assertEquals(1410.0, t.totalCost, 1e-9)
        assertEquals(30.0, t.bestTripKmPerL!!, 1e-9)
        assertEquals(10.0, t.worstTripKmPerL!!, 1e-9)
        assertEquals(6000L, t.lastTripAtMs)
    }

    @Test fun zeroFuelOrDistanceLeavesAverageUnavailable() {
        val noFuel = InsightsAggregator.summarize(
            trips = listOf(trip(1, distanceKm = 5.0, fuelL = 0.0, avgKmPerL = null)),
            refuels = emptyList(), scans = emptyList(), healthSnapshots = emptyList(),
            maintenance = emptyList(), alerts = emptyList(), nowMs = 10_000,
        )
        assertNull(noFuel.trips.averageKmPerL)
        assertNull(noFuel.trips.bestTripKmPerL)

        val noDistance = InsightsAggregator.summarize(
            trips = listOf(trip(1, distanceKm = 0.0, fuelL = 2.0, avgKmPerL = null)),
            refuels = emptyList(), scans = emptyList(), healthSnapshots = emptyList(),
            maintenance = emptyList(), alerts = emptyList(), nowMs = 10_000,
        )
        assertNull(noDistance.trips.averageKmPerL)
        assertNull(noDistance.trips.worstTripKmPerL)
    }

    @Test fun refuelsDiagnosticsHealthMaintenanceAndAlertsAggregateConservatively() {
        val summary = InsightsAggregator.summarize(
            trips = emptyList(),
            refuels = listOf(
                RefuelEntity(id = 1, timestampMs = 1000, litres = 30.0, pricePerLitre = 100.0, totalCost = 3000.0),
                RefuelEntity(id = 2, timestampMs = 4000, litres = 20.0, pricePerLitre = 110.0, totalCost = 2200.0),
            ),
            scans = listOf(
                scan(1, 1000, stored = 2, pending = 1, permanent = 0),
                scan(2, 3000, stored = 1, pending = 0, permanent = 1, clear = true),
            ),
            healthSnapshots = listOf(
                HealthSnapshotEntity(
                    id = 1, timestampMs = 1000, overall = 80, confidence = "HIGH",
                    confidencePercent = 90, criticalCount = 1, summary = "Older", categoriesJson = "[]",
                ),
                HealthSnapshotEntity(
                    id = 2, timestampMs = 2000, overall = 92, confidence = "HIGH",
                    confidencePercent = 95, criticalCount = 0, summary = "Latest", categoriesJson = "[]",
                ),
            ),
            maintenance = listOf(
                MaintenanceItemEntity(id = 1, title = "Oil", dueAtMs = 500, completed = false),
                MaintenanceItemEntity(id = 2, title = "Filter", dueAtMs = 500, completed = true),
                MaintenanceItemEntity(id = 3, title = "Brakes", dueAtMs = 20_000, completed = false),
                MaintenanceItemEntity(id = 4, title = "No due date", dueAtMs = null, completed = false),
                MaintenanceItemEntity(id = 5, title = "Tiny timestamp", dueAtMs = 0, completed = false),
            ),
            alerts = listOf(
                AlertEventEntity(id = 1, timestampMs = 1, key = "a", title = "A", message = "m", severity = "WARN", acknowledged = true),
                AlertEventEntity(id = 2, timestampMs = 2, key = "b", title = "B", message = "m", severity = "WARN", acknowledged = false),
            ),
            nowMs = 10_000,
        )

        assertEquals(2, summary.refuels.count)
        assertEquals(50.0, summary.refuels.totalLitres, 1e-9)
        assertEquals(5200.0, summary.refuels.totalCost, 1e-9)
        assertEquals(104.0, summary.refuels.averagePricePerLitre!!, 1e-9)
        assertEquals(4000L, summary.refuels.lastRefuelAtMs)

        assertEquals(2, summary.diagnostics.scanCount)
        assertEquals(3, summary.diagnostics.storedCodes)
        assertEquals(1, summary.diagnostics.pendingCodes)
        assertEquals(1, summary.diagnostics.permanentCodes)
        assertEquals(3000L, summary.diagnostics.latestScanAtMs)
        assertEquals(1, summary.diagnostics.latestStored)
        assertEquals(true, summary.diagnostics.latestClearEvent)

        assertEquals(2, summary.health.snapshotCount)
        assertEquals(92, summary.health.latestScore)
        assertEquals("Latest", summary.health.latestSummary)
        assertEquals(2000L, summary.health.latestAtMs)
        assertEquals(80, summary.health.lowestScore)
        assertEquals(92, summary.health.highestScore)

        assertEquals(5, summary.maintenance.total)
        assertEquals(4, summary.maintenance.open)
        assertEquals(1, summary.maintenance.completed)
        // Only open items with a positive due timestamp before now count as overdue.
        assertEquals(1, summary.maintenance.overdueOpen)

        assertEquals(2, summary.alerts.recorded)
        assertEquals(1, summary.alerts.unacknowledged)
    }
}
