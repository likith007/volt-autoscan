package com.volt.autoscan.data.backup

import com.volt.autoscan.data.AlertEventEntity
import com.volt.autoscan.data.CustomPidEntity
import com.volt.autoscan.data.DtcRecordEntity
import com.volt.autoscan.data.DtcScanEntity
import com.volt.autoscan.data.HealthSnapshotEntity
import com.volt.autoscan.data.MaintenanceItemEntity
import com.volt.autoscan.data.RefuelEntity
import com.volt.autoscan.data.TripEntity
import com.volt.autoscan.data.VehicleEntity

/**
 * Pure merge planner used by the restore preview and by tests. Import is additive: duplicates already
 * present on the device are skipped and nothing existing is deleted or overwritten except matching
 * settings keys, which are listed explicitly as settingsUpdates.
 *
 * Schema v1 backups (no vehicles list) merge into the currently active vehicle, preserving legacy
 * single-vehicle restore semantics. Schema v2 backups map every incoming vehicle to an existing
 * vehicle with the same identity or schedule a new vehicle; rows are duplicate-checked per target
 * vehicle so data from different vehicles is never mixed or wrongly skipped.
 */
object BackupPlanner {
    private data class VehicleKey(
        val name: String, val profileId: String, val displacementCc: Double, val cylinders: Int, val fuelBlend: String,
    )
    private data class TripKey(val startedAtMs: Long, val endedAtMs: Long, val distanceKm: Double, val fuelUsedL: Double)
    private data class RefuelKey(val timestampMs: Long, val litres: Double, val totalCost: Double, val odometerKm: Double?, val station: String?)
    private data class ScanKey(val timestampMs: Long, val stored: Int, val pending: Int, val permanent: Int, val clear: Boolean)
    private data class HealthKey(val timestampMs: Long, val overall: Int, val confidencePercent: Int, val criticalCount: Int)
    private data class MaintenanceKey(val title: String, val createdAtMs: Long)
    private data class AlertKey(val timestampMs: Long, val key: String, val title: String, val message: String)
    private data class CustomPidKey(val name: String, val mode: Int, val pid: String, val formula: String, val header: String)

    private fun vehicleKey(v: VehicleEntity) = VehicleKey(v.name.trim(), v.profileId, v.displacementCc, v.cylinders, v.fuelBlend)
    private fun tripKey(t: TripEntity) = TripKey(t.startedAtMs, t.endedAtMs, t.distanceKm, t.fuelUsedL)
    private fun refuelKey(r: RefuelEntity) = RefuelKey(r.timestampMs, r.litres, r.totalCost, r.odometerKm, r.station)
    private fun scanKey(s: DtcScanEntity) = ScanKey(s.timestampMs, s.storedCount, s.pendingCount, s.permanentCount, s.clearEvent)
    private fun healthKey(h: HealthSnapshotEntity) = HealthKey(h.timestampMs, h.overall, h.confidencePercent, h.criticalCount)
    private fun maintenanceKey(m: MaintenanceItemEntity) = MaintenanceKey(m.title, m.createdAtMs)
    private fun alertKey(a: AlertEventEntity) = AlertKey(a.timestampMs, a.key, a.title, a.message)
    private fun customPidKey(p: CustomPidEntity) = CustomPidKey(p.name.trim(), p.mode, p.pid.trim().uppercase(), p.formula.trim(), p.header.trim().uppercase())

    fun plan(document: BackupDocument, existing: ExistingSnapshot): BackupMergePlan {
        var duplicates = 0
        val legacyBackup = document.vehicles.isEmpty()
        val sourceToTarget = HashMap<Long, Long>()
        val newVehicles = ArrayList<PlannedVehicle>()

        if (legacyBackup) {
            // Legacy backups have implicit vehicleId=1 and merge into the active vehicle.
            sourceToTarget[1L] = existing.activeVehicleId
        } else {
            val existingByKey = HashMap<VehicleKey, Long>()
            for (v in existing.vehicles.sortedBy { it.id }) existingByKey.putIfAbsent(vehicleKey(v), v.id)
            val plannedByKey = HashMap<VehicleKey, Long>()
            for (v in document.vehicles) {
                val key = vehicleKey(v)
                val existingId = existingByKey[key]
                if (existingId != null) {
                    sourceToTarget[v.id] = existingId
                } else {
                    val alreadyPlanned = plannedByKey[key]
                    if (alreadyPlanned != null) {
                        sourceToTarget[v.id] = alreadyPlanned
                    } else {
                        // Negative vehicleId marks a newly planned vehicle; restore maps it to the real Room id.
                        val placeholder = -v.id
                        plannedByKey[key] = placeholder
                        sourceToTarget[v.id] = placeholder
                        newVehicles.add(PlannedVehicle(sourceId = v.id, vehicle = v.copy(id = 0)))
                    }
                }
            }
        }

        fun targetFor(sourceVehicleId: Long): Long =
            sourceToTarget[sourceVehicleId]
                ?: if (legacyBackup) existing.activeVehicleId
                else throw BackupException("Backup row references unlisted vehicle id $sourceVehicleId")

        val existingTripsByVehicle = HashMap<Long, MutableSet<TripKey>>()
        val newTrips = ArrayList<TripEntity>()
        for (t in document.trips) {
            val target = targetFor(t.vehicleId)
            val set = existingTripsByVehicle.getOrPut(target) {
                existing.trips.filter { it.vehicleId == target }.mapTo(HashSet()) { tripKey(it) }
            }
            if (set.add(tripKey(t))) newTrips.add(t.copy(id = 0, vehicleId = target)) else duplicates++
        }

        val existingRefuelsByVehicle = HashMap<Long, MutableSet<RefuelKey>>()
        val newRefuels = ArrayList<RefuelEntity>()
        for (r in document.refuels) {
            val target = targetFor(r.vehicleId)
            val set = existingRefuelsByVehicle.getOrPut(target) {
                existing.refuels.filter { it.vehicleId == target }.mapTo(HashSet()) { refuelKey(it) }
            }
            if (set.add(refuelKey(r))) newRefuels.add(r.copy(id = 0, vehicleId = target)) else duplicates++
        }

        val existingScansByVehicle = HashMap<Long, MutableSet<ScanKey>>()
        val newScans = ArrayList<BackupScan>()
        for (s in document.scans) {
            val target = targetFor(s.scan.vehicleId)
            val set = existingScansByVehicle.getOrPut(target) {
                existing.scans.filter { it.vehicleId == target }.mapTo(HashSet()) { scanKey(it) }
            }
            if (set.add(scanKey(s.scan))) {
                // Strip all local IDs; the repository assigns a new scanId when inserting children.
                val cleanScan = s.scan.copy(id = 0, vehicleId = target)
                val cleanRecords = s.records.map { it.copy(id = 0, scanId = 0) }
                newScans.add(BackupScan(cleanScan, cleanRecords))
            } else duplicates++
        }

        val existingHealthByVehicle = HashMap<Long, MutableSet<HealthKey>>()
        val newHealth = ArrayList<HealthSnapshotEntity>()
        for (h in document.healthSnapshots) {
            val target = targetFor(h.vehicleId)
            val set = existingHealthByVehicle.getOrPut(target) {
                existing.healthSnapshots.filter { it.vehicleId == target }.mapTo(HashSet()) { healthKey(it) }
            }
            if (set.add(healthKey(h))) newHealth.add(h.copy(id = 0, vehicleId = target)) else duplicates++
        }

        val existingMaintenanceByVehicle = HashMap<Long, MutableSet<MaintenanceKey>>()
        val newMaintenance = ArrayList<MaintenanceItemEntity>()
        for (m in document.maintenance) {
            val target = targetFor(m.vehicleId)
            val set = existingMaintenanceByVehicle.getOrPut(target) {
                existing.maintenance.filter { it.vehicleId == target }.mapTo(HashSet()) { maintenanceKey(it) }
            }
            if (set.add(maintenanceKey(m))) newMaintenance.add(m.copy(id = 0, vehicleId = target)) else duplicates++
        }

        val existingAlertsByVehicle = HashMap<Long, MutableSet<AlertKey>>()
        val newAlerts = ArrayList<AlertEventEntity>()
        for (a in document.alertEvents) {
            val target = targetFor(a.vehicleId)
            val set = existingAlertsByVehicle.getOrPut(target) {
                existing.alertEvents.filter { it.vehicleId == target }.mapTo(HashSet()) { alertKey(it) }
            }
            if (set.add(alertKey(a))) newAlerts.add(a.copy(id = 0, vehicleId = target)) else duplicates++
        }

        val existingPidsByVehicle = HashMap<Long, MutableSet<CustomPidKey>>()
        val newCustomPids = ArrayList<CustomPidEntity>()
        for (p in document.customPids) {
            val target = targetFor(p.vehicleId)
            val set = existingPidsByVehicle.getOrPut(target) {
                existing.customPids.filter { it.vehicleId == target }.mapTo(HashSet()) { customPidKey(it) }
            }
            if (set.add(customPidKey(p))) newCustomPids.add(p.copy(id = 0, vehicleId = target)) else duplicates++
        }

        // Schema v2 backups carry each vehicle profile in `vehicles`; existing vehicle profiles
        // are never overwritten by restore, so only global display settings are applied from the
        // top-level settings map. Schema v1 backups have no vehicle list, so their settings map
        // (including single-vehicle fields) keeps legacy restore semantics for the active vehicle.
        val globalOnly = setOf("theme", "accent_choice", "rail_side")
        val settingsUpdates = LinkedHashMap<String, String>()
        for ((k, v) in document.settings.toSortedMap()) {
            if (!legacyBackup && k !in globalOnly) continue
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
            newCustomPids = newCustomPids.size,
            settingsChanges = settingsUpdates.size,
            duplicatesSkipped = duplicates,
            newVehicles = newVehicles.size,
        )
        return BackupMergePlan(
            preview = preview,
            trips = newTrips, refuels = newRefuels, scans = newScans, healthSnapshots = newHealth,
            maintenance = newMaintenance, alertEvents = newAlerts, settingsUpdates = settingsUpdates,
            newVehicles = newVehicles, customPids = newCustomPids, legacyBackup = legacyBackup,
        )
    }
}
