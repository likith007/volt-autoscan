package com.volt.autoscan.data.report

import com.volt.autoscan.data.DtcScanWithRecords
import com.volt.autoscan.data.HealthSnapshotEntity
import com.volt.autoscan.data.MaintenanceItemEntity
import com.volt.autoscan.data.RefuelEntity
import com.volt.autoscan.data.TripEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Snapshot of local data included in a CSV/PDF report. Contains no cloud identifiers. */
data class ReportData(
    val generatedAtMs: Long,
    val vehicleLabel: String,
    val appVersion: String,
    val trips: List<TripEntity> = emptyList(),
    val refuels: List<RefuelEntity> = emptyList(),
    val scans: List<DtcScanWithRecords> = emptyList(),
    val health: List<HealthSnapshotEntity> = emptyList(),
    val maintenance: List<MaintenanceItemEntity> = emptyList(),
) {
    val totalTrips: Int get() = trips.size
    val totalDistanceKm: Double get() = trips.sumOf { it.distanceKm }
    val totalDrivingSec: Double get() = trips.sumOf { it.drivingSec }
    val totalIdleSec: Double get() = trips.sumOf { it.idleSec }
    val totalFuelUsedL: Double get() = trips.sumOf { it.fuelUsedL }
    val totalTripCost: Double get() = trips.sumOf { it.estimatedCost }
    val refuelTotalLitres: Double get() = refuels.sumOf { it.litres }
    val refuelTotalCost: Double get() = refuels.sumOf { it.totalCost }
    val totalDtcRecords: Int get() = scans.sumOf { it.records.size }
    val latestHealth: HealthSnapshotEntity? get() = health.maxByOrNull { it.timestampMs }
    val includedTrips: List<TripEntity> get() = trips.filter { it.includedInTotals }
    val totalsDistanceKm: Double get() = includedTrips.sumOf { it.distanceKm }
    val totalsFuelUsedL: Double get() = includedTrips.sumOf { it.fuelUsedL }
    val totalsFuelCost: Double get() = includedTrips.sumOf { it.estimatedCost }
}

/** Deterministic UTC formatting used by both CSV and PDF so reports are reproducible. */
object ReportFormat {
    fun timestamp(ms: Long, withSeconds: Boolean = false): String {
        val fmt = SimpleDateFormat(if (withSeconds) "yyyy-MM-dd HH:mm:ss 'UTC'" else "yyyy-MM-dd HH:mm 'UTC'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date(ms))
    }

    fun num(value: Double?, decimals: Int = 2): String {
        if (value == null || !value.isFinite()) return "--"
        return String.format(Locale.US, "%.${decimals.coerceIn(0, 4)}f", value)
    }

    fun int(value: Int?): String = value?.toString() ?: "--"

    fun minutes(seconds: Double): String = num(seconds / 60.0, 1)
}

object ReportBuilder {
    fun build(
        generatedAtMs: Long,
        vehicleLabel: String,
        appVersion: String,
        trips: List<TripEntity>,
        refuels: List<RefuelEntity>,
        scans: List<DtcScanWithRecords>,
        health: List<HealthSnapshotEntity>,
        maintenance: List<MaintenanceItemEntity>,
    ): ReportData = ReportData(
        generatedAtMs = generatedAtMs,
        vehicleLabel = vehicleLabel.ifBlank { "Vehicle not configured" },
        appVersion = appVersion,
        trips = trips.sortedByDescending { it.endedAtMs },
        refuels = refuels.sortedByDescending { it.timestampMs },
        scans = scans.sortedByDescending { it.scan.timestampMs },
        health = health.sortedByDescending { it.timestampMs },
        maintenance = maintenance,
    )
}
