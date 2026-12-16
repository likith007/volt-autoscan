package com.volt.autoscan.data.backup

import com.volt.autoscan.data.AlertEventEntity
import com.volt.autoscan.data.DtcRecordEntity
import com.volt.autoscan.data.DtcScanEntity
import com.volt.autoscan.data.HealthSnapshotEntity
import com.volt.autoscan.data.MaintenanceItemEntity
import com.volt.autoscan.data.RefuelEntity
import com.volt.autoscan.data.TripEntity

/**
 * Pure merge planner used by the restore preview and by tests. Import is additive: duplicates already
 * present on the device are skipped and nothing existing is deleted or overwritten except matching
 * settings keys, which are listed explicitly as settingsUpdates.
 */
object BackupPlanner {
    private data class TripKey(val startedAtMs: Long, val endedAtMs: Long, val distanceKm: Double, val fuelUsedL: Double)
    private data class RefuelKey(val timestampMs: Long, val litres: Double, val totalCost: Double, val odometerKm: Double?, val station: String?)
    private data class ScanKey(val timestampMs: Long, val stored: Int, val pending: Int, val permanent: Int, val clear: Boolean)
    private data class HealthKey(val timestampMs: Long, val overall: Int, val confidencePercent: Int, val criticalCount: Int)
    private data class MaintenanceKey(val title: String, val createdAtMs: Long)
    private data class AlertKey(val timestampMs: Long, val key: String, val title: String, val message: String)

    private fun tripKey(t: TripEntity) = TripKey(t.startedAtMs, t.endedAtMs, t.distanceKm, t.fuelUsedL)
    private fun refuelKey(r: RefuelEntity) = RefuelKey(r.timestampMs, r.litres, r.totalCost, r.odometerKm, r.station)
    private fun scanKey(s: DtcScanEntity) = ScanKey(s.timestampMs, s.storedCount, s.pendingCount, s.permanentCount, s.clearEvent)
    private fun healthKey(h: HealthSnapshotEntity) = HealthKey(h.timestampMs, h.overall, h.confidencePercent, h.criticalCount)
    private fun maintenanceKey(m: MaintenanceItemEntity) = MaintenanceKey(m.title, m.createdAtMs)
    private fun alertKey(a: AlertEventEntity) = AlertKey(a.timestampMs, a.key, a.title, a.message)

    fun plan(document: BackupDocument, existing: ExistingSnapshot): BackupMergePlan {
        var duplicates = 0

        val existingTrips = existing.trips.mapTo(HashSet()) { tripKey(it) }
        val newTrips = ArrayList<TripEntity>()
        for (t in document.trips) {
            if (existingTrips.add(tripKey(t))) newTrips.add(t.copy(id = 0)) else duplicates++
        }

        val existingRefuels = existing.refuels.mapTo(HashSet()) { refuelKey(it) }
        val newRefuels = ArrayList<RefuelEntity>()
        for (r in document.refuels) {
            if (existingRefuels.add(refuelKey(r))) newRefuels.add(r.copy(id = 0)) else duplicates++
        }

        val existingScans = existing.scans.mapTo(HashSet()) { scanKey(it) }
        val newScans = ArrayList<BackupScan>()
        for (s in document.scans) {
            if (existingScans.add(scanKey(s.scan))) {
                // Strip all local IDs; the repository assigns a new scanId when inserting children.
                val cleanScan = s.scan.copy(id = 0)
                val cleanRecords = s.records.map { it.copy(id = 0, scanId = 0) }
                newScans.add(BackupScan(cleanScan, cleanRecords))
            } else duplicates++
        }

        val existingHealth = existing.healthSnapshots.mapTo(HashSet()) { healthKey(it) }
        val newHealth = ArrayList<HealthSnapshotEntity>()
        for (h in document.healthSnapshots) {
            if (existingHealth.add(healthKey(h))) newHealth.add(h.copy(id = 0)) else duplicates++
        }

        val existingMaintenance = existing.maintenance.mapTo(HashSet()) { maintenanceKey(it) }
        val newMaintenance = ArrayList<MaintenanceItemEntity>()
        for (m in document.maintenance) {
            if (existingMaintenance.add(maintenanceKey(m))) newMaintenance.add(m.copy(id = 0)) else duplicates++
        }

        val existingAlerts = existing.alertEvents.mapTo(HashSet()) { alertKey(it) }
        val newAlerts = ArrayList<AlertEventEntity>()
        for (a in document.alertEvents) {
            if (existingAlerts.add(alertKey(a))) newAlerts.add(a.copy(id = 0)) else duplicates++
        }

        val settingsUpdates = LinkedHashMap<String, String>()
        for ((k, v) in document.settings.toSortedMap()) {
            if (existing.settings[k] != v) settingsUpdates[k] = v
        }

        val newRecords = newScans.sumOf { it.records.size }
        val preview = BackupPreview(
            sourceExportedAtMs = document.exportedAtMs,
            sourceAppVersion = document.appVersion,
            sourceVehicleLabel = document.vehicleLabel,
            newTrips = newTrips.size,
            newRefuels = newRefuels.size,
            newScans = newScans.size,
            newDtcRecords = newRecords,
            newHealthSnapshots = newHealth.size,
            newMaintenance = newMaintenance.size,
            newAlertEvents = newAlerts.size,
            settingsChanges = settingsUpdates.size,
            duplicatesSkipped = duplicates,
        )
        return BackupMergePlan(
            preview = preview,
            trips = newTrips, refuels = newRefuels, scans = newScans, healthSnapshots = newHealth,
            maintenance = newMaintenance, alertEvents = newAlerts, settingsUpdates = settingsUpdates,
        )
    }
}
