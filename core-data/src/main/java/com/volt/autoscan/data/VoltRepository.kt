package com.volt.autoscan.data

import androidx.room.withTransaction
import com.volt.autoscan.data.backup.BackupDocument
import com.volt.autoscan.data.backup.BackupMergePlan
import com.volt.autoscan.data.backup.BackupPlanner
import com.volt.autoscan.data.backup.ExistingSnapshot
import com.volt.autoscan.data.backup.RestoreResult
import kotlinx.coroutines.flow.Flow

/**
 * Single access point for local persistence. The repository never talks to Bluetooth or UI; it
 * stores and returns plain Room entities so data operations stay testable and transactional.
 */
class VoltRepository(private val db: VoltDatabase) {
    private val tripDao = db.tripDao()
    private val activeDao = db.activeTripDao()
    private val refuelDao = db.refuelDao()
    private val dtcDao = db.dtcDao()
    private val healthDao = db.healthDao()
    private val maintenanceDao = db.maintenanceDao()
    private val alertDao = db.alertEventDao()

    // ---- Flows for UI ------------------------------------------------------------------------
    val trips: Flow<List<TripEntity>> = tripDao.observeAll()
    val tripsIncludedInTotals: Flow<List<TripEntity>> = tripDao.observeIncludedInTotals()
    val activeTrip: Flow<ActiveTripEntity?> = activeDao.observe()
    val refuels: Flow<List<RefuelEntity>> = refuelDao.observeAll()
    val dtcScans: Flow<List<DtcScanWithRecords>> = dtcDao.observeScansWithRecords()
    val healthSnapshots: Flow<List<HealthSnapshotEntity>> = healthDao.observeAll()
    val latestHealth: Flow<HealthSnapshotEntity?> = healthDao.observeLatest()
    val maintenanceItems: Flow<List<MaintenanceItemEntity>> = maintenanceDao.observeAll()
    val alertEvents: Flow<List<AlertEventEntity>> = alertDao.observeRecent(120)

    // ---- Trips -------------------------------------------------------------------------------
    suspend fun addTrip(trip: TripEntity): Long = tripDao.insert(trip.copy(id = 0))
    suspend fun getTrips(): List<TripEntity> = tripDao.getAll()
    suspend fun deleteTrip(id: Long) = tripDao.deleteById(id)
    suspend fun resetTotals(): Int = tripDao.excludeAllFromTotals()

    suspend fun saveActiveTrip(state: ActiveTripEntity) = activeDao.upsert(state.copy(id = 1))
    suspend fun getActiveTrip(): ActiveTripEntity? = activeDao.get()
    suspend fun clearActiveTrip() = activeDao.clear()

    // ---- Refuelling --------------------------------------------------------------------------
    suspend fun addRefuel(refuel: RefuelEntity): Long = refuelDao.insert(refuel.copy(id = 0))
    suspend fun getRefuels(): List<RefuelEntity> = refuelDao.getAll()
    suspend fun updateRefuel(refuel: RefuelEntity) = refuelDao.update(refuel)
    suspend fun deleteRefuel(id: Long) = refuelDao.deleteById(id)

    // ---- Diagnostics -------------------------------------------------------------------------
    suspend fun recordDtcScan(scan: DtcScanEntity, records: List<DtcRecordEntity>): Long = db.withTransaction {
        val scanId = dtcDao.insertScan(scan.copy(id = 0))
        if (records.isNotEmpty()) {
            dtcDao.insertRecords(records.map { it.copy(id = 0, scanId = scanId) })
        }
        scanId
    }

    suspend fun getDtcScansWithRecords(): List<DtcScanWithRecords> = dtcDao.getScansWithRecords()
    suspend fun getDtcRecords(): List<DtcRecordEntity> = dtcDao.getAllRecords()
    suspend fun deleteDtcScan(scanId: Long) = db.withTransaction {
        dtcDao.deleteRecordsForScan(scanId)
        dtcDao.deleteScan(scanId)
    }

    // ---- Health ------------------------------------------------------------------------------
    suspend fun addHealthSnapshot(snapshot: HealthSnapshotEntity): Long = healthDao.insert(snapshot.copy(id = 0))
    suspend fun getHealthSnapshots(): List<HealthSnapshotEntity> = healthDao.getAll()

    // ---- Maintenance -------------------------------------------------------------------------
    suspend fun addMaintenance(item: MaintenanceItemEntity): Long = maintenanceDao.insert(item.copy(id = 0))
    suspend fun updateMaintenance(item: MaintenanceItemEntity) = maintenanceDao.update(item)
    suspend fun deleteMaintenance(id: Long) = maintenanceDao.deleteById(id)
    suspend fun getMaintenanceItems(): List<MaintenanceItemEntity> = maintenanceDao.getAll()

    // ---- Alerts ------------------------------------------------------------------------------
    suspend fun addAlertEvent(event: AlertEventEntity): Long = alertDao.insert(event.copy(id = 0))
    suspend fun acknowledgeAlert(id: Long) = alertDao.acknowledge(id)
    suspend fun acknowledgeAllAlerts() = alertDao.acknowledgeAll()
    suspend fun clearAcknowledgedAlerts() = alertDao.deleteAcknowledged()
    suspend fun getAlertEvents(): List<AlertEventEntity> = alertDao.getAll()

    // ---- Backup / restore --------------------------------------------------------------------
    suspend fun buildExistingSnapshot(settings: Map<String, String>): ExistingSnapshot = ExistingSnapshot(
        trips = tripDao.getAll(),
        refuels = refuelDao.getAll(),
        scans = dtcDao.getScansWithRecords().map { it.scan },
        healthSnapshots = healthDao.getAll(),
        maintenance = maintenanceDao.getAll(),
        alertEvents = alertDao.getAll(),
        settings = settings,
    )

    suspend fun planRestore(document: BackupDocument, currentSettings: Map<String, String>): BackupMergePlan =
        BackupPlanner.plan(document, buildExistingSnapshot(currentSettings))

    /**
     * Applies a previously previewed merge plan. New DTC scans get fresh IDs and their records are
     * re-parented inside one transaction. Existing rows are never modified or deleted.
     */
    suspend fun restore(plan: BackupMergePlan, applySettings: (Map<String, String>) -> Unit = {}): RestoreResult {
        var tripsInserted = 0
        var refuelsInserted = 0
        var scansInserted = 0
        var recordsInserted = 0
        var healthInserted = 0
        var maintenanceInserted = 0
        var alertsInserted = 0
        db.withTransaction {
            if (plan.trips.isNotEmpty()) tripsInserted = tripDao.insertAll(plan.trips.map { it.copy(id = 0) }).size
            if (plan.refuels.isNotEmpty()) refuelsInserted = refuelDao.insertAll(plan.refuels.map { it.copy(id = 0) }).size
            for (entry in plan.scans) {
                val newScanId = dtcDao.insertScan(entry.scan.copy(id = 0))
                scansInserted++
                if (entry.records.isNotEmpty()) {
                    recordsInserted += dtcDao.insertRecords(entry.records.map { it.copy(id = 0, scanId = newScanId) }).size
                }
            }
            if (plan.healthSnapshots.isNotEmpty()) healthInserted = healthDao.insertAll(plan.healthSnapshots.map { it.copy(id = 0) }).size
            if (plan.maintenance.isNotEmpty()) maintenanceInserted = maintenanceDao.insertAll(plan.maintenance.map { it.copy(id = 0) }).size
            if (plan.alertEvents.isNotEmpty()) alertsInserted = alertDao.insertAll(plan.alertEvents.map { it.copy(id = 0) }).size
        }
        var settingsApplied = 0
        if (plan.settingsUpdates.isNotEmpty()) {
            applySettings(plan.settingsUpdates)
            settingsApplied = plan.settingsUpdates.size
        }
        return RestoreResult(
            tripsInserted = tripsInserted, refuelsInserted = refuelsInserted, scansInserted = scansInserted,
            dtcRecordsInserted = recordsInserted, healthInserted = healthInserted,
            maintenanceInserted = maintenanceInserted, alertsInserted = alertsInserted,
            settingsApplied = settingsApplied,
        )
    }
}
