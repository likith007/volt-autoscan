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

class BackupException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** A DTC scan together with its child records; scanId/id fields are ignored and regenerated on restore. */
data class BackupScan(
    val scan: DtcScanEntity,
    val records: List<DtcRecordEntity> = emptyList(),
)

/** A vehicle from a backup. [sourceId] is the file-local ID referenced by rows in the same backup. */
data class PlannedVehicle(
    val sourceId: Long,
    val vehicle: VehicleEntity,
)

data class BackupDocument(
    val schemaVersion: Int = BackupCodec.SCHEMA_VERSION,
    val exportedAtMs: Long,
    val appVersion: String = "",
    val vehicleLabel: String = "",
    val trips: List<TripEntity> = emptyList(),
    val refuels: List<RefuelEntity> = emptyList(),
    val scans: List<BackupScan> = emptyList(),
    val healthSnapshots: List<HealthSnapshotEntity> = emptyList(),
    val maintenance: List<MaintenanceItemEntity> = emptyList(),
    val alertEvents: List<AlertEventEntity> = emptyList(),
    val settings: Map<String, String> = emptyMap(),
    /** Schema v2+ vehicle profiles. Schema v1 backups have no vehicle list and merge into the active vehicle. */
    val vehicles: List<VehicleEntity> = emptyList(),
    /** Optional v3 extension: verified manufacturer PIDs. Older v1/v2 backups simply omit this array. */
    val customPids: List<CustomPidEntity> = emptyList(),
) {
    val totalRows: Int get() = trips.size + refuels.size + scans.size + healthSnapshots.size + maintenance.size + alertEvents.size + customPids.size
}

data class ExistingSnapshot(
    val trips: List<TripEntity> = emptyList(),
    val refuels: List<RefuelEntity> = emptyList(),
    val scans: List<DtcScanEntity> = emptyList(),
    val healthSnapshots: List<HealthSnapshotEntity> = emptyList(),
    val maintenance: List<MaintenanceItemEntity> = emptyList(),
    val alertEvents: List<AlertEventEntity> = emptyList(),
    val settings: Map<String, String> = emptyMap(),
    /** Target device vehicles (schema v2). Empty means a single implicit vehicle for legacy unit tests. */
    val vehicles: List<VehicleEntity> = emptyList(),
    val customPids: List<CustomPidEntity> = emptyList(),
    val activeVehicleId: Long = 1L,
)

data class BackupPreview(
    val sourceExportedAtMs: Long,
    val sourceAppVersion: String,
    val sourceVehicleLabel: String,
    val newTrips: Int,
    val newRefuels: Int,
    val newScans: Int,
    val newDtcRecords: Int,
    val newHealthSnapshots: Int,
    val newMaintenance: Int,
    val newAlertEvents: Int,
    val settingsChanges: Int,
    val duplicatesSkipped: Int,
    val newVehicles: Int = 0,
    val newCustomPids: Int = 0,
) {
    val newTotalRows: Int get() = newTrips + newRefuels + newScans + newDtcRecords + newHealthSnapshots + newMaintenance + newAlertEvents + newVehicles + newCustomPids
    val hasChanges: Boolean get() = newTotalRows > 0 || settingsChanges > 0
}

/**
 * Non-destructive merge plan: only rows/vehicles that do not already exist are inserted, existing
 * rows are never deleted or updated (except settings keys explicitly listed in settingsUpdates).
 * Rows for newly planned vehicles use a negative vehicleId placeholder mapped to the new Room ID
 * when [VoltRepository.restore] applies the plan.
 */
data class BackupMergePlan(
    val preview: BackupPreview,
    val trips: List<TripEntity>,
    val refuels: List<RefuelEntity>,
    val scans: List<BackupScan>,
    val healthSnapshots: List<HealthSnapshotEntity>,
    val maintenance: List<MaintenanceItemEntity>,
    val alertEvents: List<AlertEventEntity>,
    val settingsUpdates: Map<String, String>,
    val newVehicles: List<PlannedVehicle> = emptyList(),
    val customPids: List<CustomPidEntity> = emptyList(),
    /** True for schema v1 backups whose implicit single-vehicle settings map the active vehicle. */
    val legacyBackup: Boolean = false,
)

data class RestoreResult(
    val tripsInserted: Int,
    val refuelsInserted: Int,
    val scansInserted: Int,
    val dtcRecordsInserted: Int,
    val healthInserted: Int,
    val maintenanceInserted: Int,
    val alertsInserted: Int,
    val settingsApplied: Int,
    val vehiclesInserted: Int = 0,
    val customPidsInserted: Int = 0,
)
