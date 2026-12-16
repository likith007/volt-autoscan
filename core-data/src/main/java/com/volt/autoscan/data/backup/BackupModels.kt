package com.volt.autoscan.data.backup

import com.volt.autoscan.data.AlertEventEntity
import com.volt.autoscan.data.DtcRecordEntity
import com.volt.autoscan.data.DtcScanEntity
import com.volt.autoscan.data.HealthSnapshotEntity
import com.volt.autoscan.data.MaintenanceItemEntity
import com.volt.autoscan.data.RefuelEntity
import com.volt.autoscan.data.TripEntity

class BackupException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** A DTC scan together with its child records; scanId/id fields are ignored and regenerated on restore. */
data class BackupScan(
    val scan: DtcScanEntity,
    val records: List<DtcRecordEntity> = emptyList(),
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
) {
    val totalRows: Int get() = trips.size + refuels.size + scans.size + healthSnapshots.size + maintenance.size + alertEvents.size
}

data class ExistingSnapshot(
    val trips: List<TripEntity> = emptyList(),
    val refuels: List<RefuelEntity> = emptyList(),
    val scans: List<DtcScanEntity> = emptyList(),
    val healthSnapshots: List<HealthSnapshotEntity> = emptyList(),
    val maintenance: List<MaintenanceItemEntity> = emptyList(),
    val alertEvents: List<AlertEventEntity> = emptyList(),
    val settings: Map<String, String> = emptyMap(),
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
) {
    val newTotalRows: Int get() = newTrips + newRefuels + newScans + newDtcRecords + newHealthSnapshots + newMaintenance + newAlertEvents
    val hasChanges: Boolean get() = newTotalRows > 0 || settingsChanges > 0
}

/**
 * Non-destructive merge plan: only rows that do not already exist are inserted, existing rows are
 * never deleted or updated (except settings keys explicitly listed in settingsUpdates).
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
)
