package com.volt.autoscan.data

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

/**
 * Room schema v1 for VOLT AutoScan. All rows are local to the device.
 * Fuel/trip values are stored exactly as accumulated by the engines, with provenance labels.
 */
@Entity(tableName = "trips", indices = [Index("startedAtMs"), Index("endedAtMs")])
data class TripEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val durationSec: Double,
    val drivingSec: Double,
    val idleSec: Double,
    val unclassifiedSec: Double,
    val distanceKm: Double,
    val avgSpeedKph: Double?,
    val maxSpeedKph: Double,
    val fuelUsedL: Double,
    val idleFuelL: Double,
    val avgKmPerL: Double?,
    val estimatedCost: Double,
    val connectionInterruptions: Int,
    val fuelProvenance: String,
    val fuelMethod: String,
    val confidence: String,
    val fuelValidFraction: Double,
    val dataQualityNote: String,
    val createdAtMs: Long = System.currentTimeMillis(),
    /** False means this trip stays in History but is excluded from Totals after a deliberate reset. */
    val includedInTotals: Boolean = true,
)

/** Durable state of the unfinished Current Session so process death does not discard or split it. */
@Entity(tableName = "active_trip")
data class ActiveTripEntity(
    @PrimaryKey val id: Int = 1,
    val startedAtMs: Long,
    val updatedAtMs: Long,
    val drivingSec: Double,
    val idleSec: Double,
    val unclassifiedSec: Double,
    val distanceKm: Double,
    val fuelUsedL: Double,
    val idleFuelL: Double,
    val maxSpeedKph: Double,
    val estimatedCost: Double,
    val interruptions: Int,
    val validFuelSec: Double,
    val ecuSec: Double,
    val mafSec: Double,
    val sdSec: Double,
    val unavailableSec: Double,
    val ecuMethodSec: Double,
    val mafMethodSec: Double,
    val sdMethodSec: Double,
)

@Entity(tableName = "refuels", indices = [Index("timestampMs")])
data class RefuelEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampMs: Long,
    val litres: Double,
    val pricePerLitre: Double,
    val totalCost: Double,
    val odometerKm: Double? = null,
    val station: String? = null,
    val notes: String? = null,
    val fullTank: Boolean = true,
    val createdAtMs: Long = System.currentTimeMillis(),
)

@Entity(tableName = "dtc_scans", indices = [Index("timestampMs")])
data class DtcScanEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampMs: Long,
    val storedCount: Int,
    val pendingCount: Int,
    val permanentCount: Int,
    val freezeFrameAvailable: Boolean = false,
    val warnings: String = "",
    /** True for a user-confirmed manual Mode 04 event, never created automatically. */
    val clearEvent: Boolean = false,
)

@Entity(
    tableName = "dtc_records",
    foreignKeys = [
        ForeignKey(
            entity = DtcScanEntity::class, parentColumns = ["id"], childColumns = ["scanId"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [Index("scanId"), Index("code"), Index("timestampMs")],
)
data class DtcRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val scanId: Long,
    val timestampMs: Long,
    val code: String,
    val description: String,
    val category: String,
    val severity: String,
    val status: String,
    val known: Boolean,
    val likelyCauses: String = "",
    val nextChecks: String = "",
    val freezeFrame: String? = null,
)

data class DtcScanWithRecords(
    @Embedded val scan: DtcScanEntity,
    @Relation(parentColumn = "id", entityColumn = "scanId")
    val records: List<DtcRecordEntity>,
)

@Entity(tableName = "health_snapshots", indices = [Index("timestampMs")])
data class HealthSnapshotEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampMs: Long,
    val overall: Int,
    val confidence: String,
    val confidencePercent: Int,
    val criticalCount: Int,
    val summary: String,
    val categoriesJson: String,
    val criticalJson: String = "[]",
)

@Entity(tableName = "maintenance_items", indices = [Index("completed")])
data class MaintenanceItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val detail: String = "",
    val dueAtMs: Long? = null,
    val dueOdometerKm: Double? = null,
    val completed: Boolean = false,
    val completedAtMs: Long? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
)

@Entity(tableName = "alert_events", indices = [Index("timestampMs"), Index("key")])
data class AlertEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampMs: Long,
    val key: String,
    val title: String,
    val message: String,
    val severity: String,
    val acknowledged: Boolean = false,
)
