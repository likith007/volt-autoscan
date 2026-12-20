package com.volt.autoscan.data

import androidx.room.withTransaction
import com.volt.autoscan.data.CustomPidEntity
import com.volt.autoscan.data.backup.BackupDocument
import com.volt.autoscan.data.backup.BackupMergePlan
import com.volt.autoscan.data.backup.BackupPlanner
import com.volt.autoscan.data.backup.ExistingSnapshot
import com.volt.autoscan.data.backup.RestoreResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest

/**
 * Single access point for local persistence. The repository never talks to Bluetooth or UI; it
 * stores and returns plain Room entities so data operations stay testable and transactional.
 *
 * All public flows are scoped to the active vehicle and switch atomically when the active vehicle
 * changes. Backup/restore deliberately spans every vehicle so a full local backup preserves all
 * garage data.
 */
class VoltRepository(private val db: VoltDatabase) {
    private val vehicleDao = db.vehicleDao()
    private val appStateDao = db.appStateDao()
    private val tripDao = db.tripDao()
    private val activeDao = db.activeTripDao()
    private val refuelDao = db.refuelDao()
    private val dtcDao = db.dtcDao()
    private val healthDao = db.healthDao()
    private val maintenanceDao = db.maintenanceDao()
    private val alertDao = db.alertEventDao()
    private val customPidDao = db.customPidDao()

    private val _activeVehicleId = MutableStateFlow(1L)
    val activeVehicleId: StateFlow<Long> = _activeVehicleId.asStateFlow()

    val vehicles: Flow<List<VehicleEntity>> = vehicleDao.observeAll()
    val activeVehicle: Flow<VehicleEntity?> = combine(vehicleDao.observeAll(), _activeVehicleId) { list, activeId ->
        list.firstOrNull { it.id == activeId } ?: list.firstOrNull()
    }

    // ---- Vehicle-scoped flows for UI ---------------------------------------------------------
    @OptIn(ExperimentalCoroutinesApi::class)
    val trips: Flow<List<TripEntity>> = _activeVehicleId.flatMapLatest { tripDao.observeAll(it) }

    @OptIn(ExperimentalCoroutinesApi::class)
    val tripsIncludedInTotals: Flow<List<TripEntity>> = _activeVehicleId.flatMapLatest { tripDao.observeIncludedInTotals(it) }

    @OptIn(ExperimentalCoroutinesApi::class)
    val activeTrip: Flow<ActiveTripEntity?> = _activeVehicleId.flatMapLatest { activeDao.observe(it) }

    @OptIn(ExperimentalCoroutinesApi::class)
    val refuels: Flow<List<RefuelEntity>> = _activeVehicleId.flatMapLatest { refuelDao.observeAll(it) }

    @OptIn(ExperimentalCoroutinesApi::class)
    val dtcScans: Flow<List<DtcScanWithRecords>> = _activeVehicleId.flatMapLatest { dtcDao.observeScansWithRecords(it) }

    @OptIn(ExperimentalCoroutinesApi::class)
    val healthSnapshots: Flow<List<HealthSnapshotEntity>> = _activeVehicleId.flatMapLatest { healthDao.observeAll(it) }

    @OptIn(ExperimentalCoroutinesApi::class)
    val latestHealth: Flow<HealthSnapshotEntity?> = _activeVehicleId.flatMapLatest { healthDao.observeLatest(it) }

    @OptIn(ExperimentalCoroutinesApi::class)
    val maintenanceItems: Flow<List<MaintenanceItemEntity>> = _activeVehicleId.flatMapLatest { maintenanceDao.observeAll(it) }

    @OptIn(ExperimentalCoroutinesApi::class)
    val alertEvents: Flow<List<AlertEventEntity>> = _activeVehicleId.flatMapLatest { alertDao.observeRecent(it, 120) }

    @OptIn(ExperimentalCoroutinesApi::class)
    val customPids: Flow<List<CustomPidEntity>> = _activeVehicleId.flatMapLatest { customPidDao.observeForVehicle(it) }

    // ---- Vehicle garage ----------------------------------------------------------------------
    /**
     * Ensures a default vehicle and state row exist, restores the persisted active vehicle and
     * reconciles it with the vehicle table. Safe to call repeatedly.
     */
    suspend fun ensureInitialized(nowMs: Long = System.currentTimeMillis()): Long {
        val active = db.withTransaction {
            if (vehicleDao.count() == 0) {
                vehicleDao.insert(VehicleEntity(name = DEFAULT_VEHICLE_NAME, createdAtMs = nowMs, updatedAtMs = nowMs))
            }
            val all = vehicleDao.getAll()
            val stored = appStateDao.get()?.activeVehicleId
            val resolved = stored?.takeIf { id -> all.any { it.id == id } } ?: all.first().id
            appStateDao.upsert(AppStateEntity(activeVehicleId = resolved))
            resolved
        }
        _activeVehicleId.value = active
        return active
    }

    suspend fun getVehicles(): List<VehicleEntity> = vehicleDao.getAll()
    suspend fun getVehicle(id: Long): VehicleEntity? = vehicleDao.getById(id)
    suspend fun vehicleCount(): Int = vehicleDao.count()

    suspend fun addVehicle(vehicle: VehicleEntity): Long {
        ensureInitialized()
        return vehicleDao.insert(vehicle.copy(id = 0))
    }

    suspend fun updateVehicle(vehicle: VehicleEntity, nowMs: Long = System.currentTimeMillis()) {
        vehicleDao.update(vehicle.copy(updatedAtMs = nowMs))
    }

    /** Switches the active vehicle; returns false if the vehicle does not exist. */
    suspend fun setActiveVehicle(id: Long): Boolean {
        if (vehicleDao.getById(id) == null) return false
        appStateDao.upsert(AppStateEntity(activeVehicleId = id))
        _activeVehicleId.value = id
        return true
    }

    /**
     * Deletes a vehicle and all of its vehicle-scoped rows in one transaction. The last remaining
     * vehicle can never be deleted. If the active vehicle is deleted, the earliest remaining
     * vehicle becomes active. Returns false when the vehicle is missing or is the last one.
     */
    suspend fun deleteVehicle(id: Long): Boolean {
        ensureInitialized()
        val all = vehicleDao.getAll()
        val target = all.firstOrNull { it.id == id } ?: return false
        if (all.size <= 1) return false
        var nextActive = _activeVehicleId.value
        db.withTransaction {
            dtcDao.deleteRecordsForVehicle(target.id)
            dtcDao.deleteScansForVehicle(target.id)
            activeDao.clear(target.id)
            healthDao.deleteForVehicle(target.id)
            maintenanceDao.deleteForVehicle(target.id)
            alertDao.deleteForVehicle(target.id)
            customPidDao.deleteForVehicle(target.id)
            refuelDao.deleteForVehicle(target.id)
            tripDao.deleteForVehicle(target.id)
            vehicleDao.deleteById(target.id)
            if (nextActive == target.id) {
                nextActive = all.first { it.id != target.id }.id
                appStateDao.upsert(AppStateEntity(activeVehicleId = nextActive))
            }
        }
        if (_activeVehicleId.value != nextActive) _activeVehicleId.value = nextActive
        return true
    }

    // ---- Trips -------------------------------------------------------------------------------
    suspend fun addTrip(trip: TripEntity): Long =
        tripDao.insert(trip.copy(id = 0, vehicleId = _activeVehicleId.value))

    suspend fun addTrip(vehicleId: Long, trip: TripEntity): Long =
        tripDao.insert(trip.copy(id = 0, vehicleId = vehicleId))

    /** Atomically saves a finished trip and clears the matching active-trip row. */
    suspend fun completeActiveTrip(completed: TripEntity, vehicleId: Long = _activeVehicleId.value): Long =
        db.withTransaction {
            val id = tripDao.insert(completed.copy(id = 0, vehicleId = vehicleId))
            activeDao.clear(vehicleId)
            id
        }

    suspend fun getTrips(vehicleId: Long = _activeVehicleId.value): List<TripEntity> = tripDao.getAll(vehicleId)
    suspend fun deleteTrip(id: Long) = tripDao.deleteById(id)
    suspend fun resetTotals(): Int = tripDao.excludeAllFromTotals(_activeVehicleId.value)
    suspend fun resetTotals(vehicleId: Long): Int = tripDao.excludeAllFromTotals(vehicleId)

    suspend fun saveActiveTrip(state: ActiveTripEntity) =
        activeDao.upsert(state.copy(vehicleId = _activeVehicleId.value))

    suspend fun saveActiveTrip(vehicleId: Long, state: ActiveTripEntity) =
        activeDao.upsert(state.copy(vehicleId = vehicleId))

    suspend fun getActiveTrip(): ActiveTripEntity? = activeDao.get(_activeVehicleId.value)
    suspend fun getActiveTrip(vehicleId: Long): ActiveTripEntity? = activeDao.get(vehicleId)
    suspend fun clearActiveTrip() = activeDao.clear(_activeVehicleId.value)
    suspend fun clearActiveTrip(vehicleId: Long) = activeDao.clear(vehicleId)

    // ---- Refuelling --------------------------------------------------------------------------
    suspend fun addRefuel(refuel: RefuelEntity): Long =
        refuelDao.insert(refuel.copy(id = 0, vehicleId = _activeVehicleId.value))

    suspend fun getRefuels(vehicleId: Long = _activeVehicleId.value): List<RefuelEntity> = refuelDao.getAll(vehicleId)
    suspend fun updateRefuel(refuel: RefuelEntity) = refuelDao.update(refuel)
    suspend fun deleteRefuel(id: Long) = refuelDao.deleteById(id)

    // ---- Diagnostics -------------------------------------------------------------------------
    suspend fun recordDtcScan(scan: DtcScanEntity, records: List<DtcRecordEntity>): Long =
        recordDtcScan(_activeVehicleId.value, scan, records)

    suspend fun recordDtcScan(vehicleId: Long, scan: DtcScanEntity, records: List<DtcRecordEntity>): Long = db.withTransaction {
        val scanId = dtcDao.insertScan(scan.copy(id = 0, vehicleId = vehicleId))
        if (records.isNotEmpty()) {
            dtcDao.insertRecords(records.map { it.copy(id = 0, scanId = scanId) })
        }
        scanId
    }

    suspend fun getDtcScansWithRecords(vehicleId: Long = _activeVehicleId.value): List<DtcScanWithRecords> =
        dtcDao.getScansWithRecords(vehicleId)

    suspend fun getDtcRecords(vehicleId: Long = _activeVehicleId.value): List<DtcRecordEntity> = dtcDao.getAllRecords(vehicleId)
    suspend fun deleteDtcScan(scanId: Long) = db.withTransaction {
        dtcDao.deleteRecordsForScan(scanId)
        dtcDao.deleteScan(scanId)
    }

    // ---- Health ------------------------------------------------------------------------------
    suspend fun addHealthSnapshot(snapshot: HealthSnapshotEntity): Long =
        healthDao.insert(snapshot.copy(id = 0, vehicleId = _activeVehicleId.value))

    suspend fun addHealthSnapshot(vehicleId: Long, snapshot: HealthSnapshotEntity): Long =
        healthDao.insert(snapshot.copy(id = 0, vehicleId = vehicleId))

    suspend fun getHealthSnapshots(vehicleId: Long = _activeVehicleId.value): List<HealthSnapshotEntity> = healthDao.getAll(vehicleId)

    // ---- Maintenance -------------------------------------------------------------------------
    suspend fun addMaintenance(item: MaintenanceItemEntity): Long =
        maintenanceDao.insert(item.copy(id = 0, vehicleId = _activeVehicleId.value))

    suspend fun updateMaintenance(item: MaintenanceItemEntity) = maintenanceDao.update(item)
    suspend fun deleteMaintenance(id: Long) = maintenanceDao.deleteById(id)
    suspend fun getMaintenanceItems(vehicleId: Long = _activeVehicleId.value): List<MaintenanceItemEntity> = maintenanceDao.getAll(vehicleId)

    // ---- Alerts ------------------------------------------------------------------------------
    suspend fun addAlertEvent(event: AlertEventEntity): Long =
        alertDao.insert(event.copy(id = 0, vehicleId = _activeVehicleId.value))

    suspend fun addAlertEvent(vehicleId: Long, event: AlertEventEntity): Long =
        alertDao.insert(event.copy(id = 0, vehicleId = vehicleId))

    suspend fun acknowledgeAlert(id: Long) = alertDao.acknowledge(id)
    suspend fun acknowledgeAllAlerts() = alertDao.acknowledgeAll(_activeVehicleId.value)
    suspend fun clearAcknowledgedAlerts() = alertDao.deleteAcknowledged(_activeVehicleId.value)
    suspend fun getAlertEvents(vehicleId: Long = _activeVehicleId.value): List<AlertEventEntity> = alertDao.getAll(vehicleId)

    // ---- Custom manufacturer PIDs (user-entered, Mode 21/22 only) ---------------------------
    suspend fun getCustomPids(vehicleId: Long = _activeVehicleId.value): List<CustomPidEntity> = customPidDao.getForVehicle(vehicleId)

    suspend fun addCustomPid(pid: CustomPidEntity, nowMs: Long = System.currentTimeMillis()): Long =
        customPidDao.insert(
            pid.copy(
                id = 0,
                vehicleId = _activeVehicleId.value,
                provenance = "USER_ENTERED",
                createdAtMs = if (pid.createdAtMs > 0) pid.createdAtMs else nowMs,
                updatedAtMs = nowMs,
            )
        )

    suspend fun updateCustomPid(pid: CustomPidEntity, nowMs: Long = System.currentTimeMillis()) =
        customPidDao.update(
            pid.copy(
                vehicleId = _activeVehicleId.value,
                provenance = "USER_ENTERED",
                updatedAtMs = nowMs,
            )
        )

    suspend fun deleteCustomPid(id: Long) = customPidDao.deleteById(id)

    // ---- Backup / restore --------------------------------------------------------------------
    /** Builds the complete backup payload spanning every vehicle in one snapshot. */
    suspend fun exportBackup(
        appVersion: String,
        vehicleLabel: String,
        settings: Map<String, String>,
        exportedAtMs: Long = System.currentTimeMillis(),
    ): BackupDocument {
        ensureInitialized()
        val vehicles = vehicleDao.getAll().sortedBy { it.id }
        val trips = ArrayList<TripEntity>()
        val refuels = ArrayList<RefuelEntity>()
        val scans = ArrayList<com.volt.autoscan.data.backup.BackupScan>()
        val health = ArrayList<HealthSnapshotEntity>()
        val maintenance = ArrayList<MaintenanceItemEntity>()
        val alerts = ArrayList<AlertEventEntity>()
        val customPids = ArrayList<CustomPidEntity>()
        for (v in vehicles) {
            trips += tripDao.getAll(v.id)
            refuels += refuelDao.getAll(v.id)
            scans += dtcDao.getScansWithRecords(v.id).map {
                com.volt.autoscan.data.backup.BackupScan(it.scan, it.records)
            }
            health += healthDao.getAll(v.id)
            maintenance += maintenanceDao.getAll(v.id)
            alerts += alertDao.getAll(v.id)
            customPids += customPidDao.getForVehicle(v.id)
        }
        return BackupDocument(
            exportedAtMs = exportedAtMs,
            appVersion = appVersion,
            vehicleLabel = vehicleLabel,
            trips = trips,
            refuels = refuels,
            scans = scans,
            healthSnapshots = health,
            maintenance = maintenance,
            alertEvents = alerts,
            settings = settings,
            vehicles = vehicles,
            customPids = customPids,
        )
    }

    suspend fun buildExistingSnapshot(settings: Map<String, String>): ExistingSnapshot {
        ensureInitialized()
        val vehicles = vehicleDao.getAll()
        val trips = ArrayList<TripEntity>()
        val refuels = ArrayList<RefuelEntity>()
        val scans = ArrayList<DtcScanEntity>()
        val health = ArrayList<HealthSnapshotEntity>()
        val maintenance = ArrayList<MaintenanceItemEntity>()
        val alerts = ArrayList<AlertEventEntity>()
        val customPids = ArrayList<CustomPidEntity>()
        for (v in vehicles) {
            trips += tripDao.getAll(v.id)
            refuels += refuelDao.getAll(v.id)
            scans += dtcDao.getScansWithRecords(v.id).map { it.scan }
            health += healthDao.getAll(v.id)
            maintenance += maintenanceDao.getAll(v.id)
            alerts += alertDao.getAll(v.id)
            customPids += customPidDao.getForVehicle(v.id)
        }
        return ExistingSnapshot(
            trips = trips,
            refuels = refuels,
            scans = scans,
            healthSnapshots = health,
            maintenance = maintenance,
            alertEvents = alerts,
            settings = settings,
            vehicles = vehicles,
            customPids = customPids,
            activeVehicleId = _activeVehicleId.value,
        )
    }

    suspend fun planRestore(document: BackupDocument, currentSettings: Map<String, String>): BackupMergePlan {
        ensureInitialized()
        return BackupPlanner.plan(document, buildExistingSnapshot(currentSettings))
    }

    /**
     * Applies a previously previewed merge plan in one database transaction. New vehicles are
     * inserted first so rows referencing them are mapped to fresh IDs. Existing rows are never
     * modified or deleted. Settings are applied inside the same transaction via [applySettings];
     * if that callback throws, the database merge is rolled back as well.
     */
    suspend fun restore(
        plan: BackupMergePlan,
        applySettings: suspend (Map<String, String>) -> Unit = {},
        updateActiveVehicle: (suspend (VehicleEntity) -> VehicleEntity)? = null,
    ): RestoreResult {
        ensureInitialized()
        var tripsInserted = 0
        var refuelsInserted = 0
        var scansInserted = 0
        var recordsInserted = 0
        var healthInserted = 0
        var maintenanceInserted = 0
        var alertsInserted = 0
        var vehiclesInserted = 0
        var customPidsInserted = 0
        db.withTransaction {
            val existingVehicleIds = vehicleDao.getAll().mapTo(HashSet()) { it.id }
            val vehicleIdMap = HashMap<Long, Long>()
            for (planned in plan.newVehicles) {
                val newId = vehicleDao.insert(planned.vehicle.copy(id = 0))
                vehicleIdMap[-planned.sourceId] = newId
                vehiclesInserted++
            }
            fun resolveVehicleId(plannedId: Long): Long {
                val resolved = if (plannedId < 0) {
                    vehicleIdMap[plannedId] ?: throw IllegalStateException("Restore plan references a missing new vehicle")
                } else plannedId
                if (resolved !in existingVehicleIds && vehicleIdMap.values.none { it == resolved }) {
                    throw IllegalStateException("Restore plan references vehicle $resolved which does not exist")
                }
                return resolved
            }
            if (plan.trips.isNotEmpty()) {
                tripsInserted = tripDao.insertAll(plan.trips.map { it.copy(id = 0, vehicleId = resolveVehicleId(it.vehicleId)) }).size
            }
            if (plan.refuels.isNotEmpty()) {
                refuelsInserted = refuelDao.insertAll(plan.refuels.map { it.copy(id = 0, vehicleId = resolveVehicleId(it.vehicleId)) }).size
            }
            for (entry in plan.scans) {
                val newScanId = dtcDao.insertScan(entry.scan.copy(id = 0, vehicleId = resolveVehicleId(entry.scan.vehicleId)))
                scansInserted++
                if (entry.records.isNotEmpty()) {
                    recordsInserted += dtcDao.insertRecords(entry.records.map { it.copy(id = 0, scanId = newScanId) }).size
                }
            }
            if (plan.healthSnapshots.isNotEmpty()) {
                healthInserted = healthDao.insertAll(plan.healthSnapshots.map { it.copy(id = 0, vehicleId = resolveVehicleId(it.vehicleId)) }).size
            }
            if (plan.maintenance.isNotEmpty()) {
                maintenanceInserted = maintenanceDao.insertAll(plan.maintenance.map { it.copy(id = 0, vehicleId = resolveVehicleId(it.vehicleId)) }).size
            }
            if (plan.alertEvents.isNotEmpty()) {
                alertsInserted = alertDao.insertAll(plan.alertEvents.map { it.copy(id = 0, vehicleId = resolveVehicleId(it.vehicleId)) }).size
            }
            for (pid in plan.customPids) {
                customPidDao.insert(pid.copy(id = 0, vehicleId = resolveVehicleId(pid.vehicleId)))
                customPidsInserted++
            }
            // Apply settings inside the same transaction so a failure rolls back the new rows too.
            if (plan.settingsUpdates.isNotEmpty()) applySettings(plan.settingsUpdates)
            if (updateActiveVehicle != null) {
                // Transaction-safe sync of legacy vehicle-scoped settings into the active Room row;
                // callers must not issue nested repository calls here.
                val activeId = appStateDao.get()?.activeVehicleId ?: _activeVehicleId.value
                val current = vehicleDao.getById(activeId)
                if (current != null) vehicleDao.update(updateActiveVehicle(current))
            }
        }
        return RestoreResult(
            tripsInserted = tripsInserted, refuelsInserted = refuelsInserted, scansInserted = scansInserted,
            dtcRecordsInserted = recordsInserted, healthInserted = healthInserted,
            maintenanceInserted = maintenanceInserted, alertsInserted = alertsInserted,
            settingsApplied = plan.settingsUpdates.size,
            vehiclesInserted = vehiclesInserted,
            customPidsInserted = customPidsInserted,
        )
    }

    companion object {
        const val DEFAULT_VEHICLE_NAME = "2011 Hyundai i20 PB 1.2 Kappa MPI"
    }
}
