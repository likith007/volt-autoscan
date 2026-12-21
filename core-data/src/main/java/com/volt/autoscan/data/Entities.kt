package com.volt.autoscan.data

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

/**
 * Room schema v3 for VOLT AutoScan. Every vehicle-scoped row references the vehicle it belongs to;
 * all flows and restore operations are isolated by [vehicleId]. All rows are local to the device.
 * Fuel/trip values are stored exactly as accumulated by the engines, with provenance labels.
 */
@Entity(tableName = "vehicles", indices = [Index("createdAtMs")])
data class VehicleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val profileId: String = "hyundai-i20-pb-2011-1.2-kappa-mpi",
    val displacementCc: Double = 1197.0,
    val cylinders: Int = 4,
    /** Petrol blend enum name (E0, E10, E20). For non-petrol fuel kinds this is ignored by calculations. */
    val fuelBlend: String = "E10",
    val volumetricEfficiency: Double = 0.82,
    val calibrationFactor: Double = 1.0,
    val fuelPricePerLitre: Double = 0.0,
    val currencySymbol: String = "₹",
    val gaugeMaxLph: Double = 30.0,
    val coolantWarnC: Double = 100.0,
    val coolantCriticalC: Double = 115.0,
    val voltageLowV: Double = 12.2,
    val voltageHighV: Double = 15.2,
    val rpmHigh: Double = 5500.0,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
    // v3: simplified vehicle identity / catalogue fields. Existing rows default safely.
    @ColumnInfo(defaultValue = "PETROL") val fuelKind: String = "PETROL",
    @ColumnInfo(defaultValue = "") val brand: String = "",
    @ColumnInfo(defaultValue = "") val model: String = "",
    @ColumnInfo(defaultValue = "0") val modelYear: Int = 0,
    @ColumnInfo(defaultValue = "") val catalogueVehicleId: String = "",
    @ColumnInfo(defaultValue = "") val catalogueSource: String = "",
    @ColumnInfo(defaultValue = "USER_ENTERED") val catalogueProvenance: String = "USER_ENTERED",
    @ColumnInfo(defaultValue = "0") val isCustom: Boolean = false,
    @ColumnInfo(defaultValue = "CATALOGUE") val displacementSource: String = "CATALOGUE",
    @ColumnInfo(defaultValue = "0.0") val catalogueDisplacementCc: Double = 0.0,
    // v6: optional user-verified safety limits and local garage photo. Null means unverified,
    // so no redline/critical warning is invented from a generic default.
    val verifiedRedlineRpm: Int? = null,
    val verifiedCoolantWarnC: Int? = null,
    val verifiedCoolantCriticalC: Int? = null,
    val localPhotoUri: String? = null,
)

/** Single-row table storing the selected vehicle so selection survives process death. */
@Entity(tableName = "app_state")
data class AppStateEntity(
    @PrimaryKey val id: Int = 1,
    val activeVehicleId: Long = 1L,
)

@Entity(
    tableName = "trips",
    indices = [
        Index("startedAtMs"), Index("endedAtMs"), Index("vehicleId"),
        Index(value = ["vehicleId", "startedAtMs"]), Index(value = ["vehicleId", "endedAtMs"]),
    ],
)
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
    @ColumnInfo(defaultValue = "1") val vehicleId: Long = 1L,
    /** COMPLETED or INTERRUPTED (recovered from incremental active-session state after app/service death). */
    @ColumnInfo(defaultValue = "COMPLETED") val tripStatus: String = "COMPLETED",
)

/** Durable state of the unfinished Current Session, one row per vehicle. */
@Entity(tableName = "active_trip")
data class ActiveTripEntity(
    @PrimaryKey val vehicleId: Long = 1L,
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

@Entity(tableName = "refuels", indices = [Index("timestampMs"), Index("vehicleId"), Index(value = ["vehicleId", "timestampMs"])])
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
    @ColumnInfo(defaultValue = "1") val vehicleId: Long = 1L,
)

@Entity(tableName = "dtc_scans", indices = [Index("timestampMs"), Index("vehicleId"), Index(value = ["vehicleId", "timestampMs"])])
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
    @ColumnInfo(defaultValue = "1") val vehicleId: Long = 1L,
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

@Entity(tableName = "health_snapshots", indices = [Index("timestampMs"), Index("vehicleId"), Index(value = ["vehicleId", "timestampMs"])])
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
    @ColumnInfo(defaultValue = "1") val vehicleId: Long = 1L,
)

@Entity(tableName = "maintenance_items", indices = [Index("completed"), Index("vehicleId")])
data class MaintenanceItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val detail: String = "",
    val dueAtMs: Long? = null,
    val dueOdometerKm: Double? = null,
    val completed: Boolean = false,
    val completedAtMs: Long? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = "1") val vehicleId: Long = 1L,
)

@Entity(tableName = "alert_events", indices = [Index("timestampMs"), Index("key"), Index("vehicleId")])
data class AlertEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampMs: Long,
    val key: String,
    val title: String,
    val message: String,
    val severity: String,
    val acknowledged: Boolean = false,
    @ColumnInfo(defaultValue = "1") val vehicleId: Long = 1L,
)

/** User-defined manufacturer-specific PID (Mode 21/22 only) stored per vehicle. */
@Entity(tableName = "custom_pids", indices = [Index("vehicleId")])
data class CustomPidEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(defaultValue = "1") val vehicleId: Long = 1L,
    val name: String,
    /** 21 or 22 */
    val mode: Int = 22,
    /** PID/parameter bytes as hex string, e.g. "F190" */
    val pid: String,
    /** Header/address as hex string, optional */
    val header: String = "",
    /** Formula using A,B,C,D response bytes, e.g. "A-40" */
    val formula: String = "A",
    val unit: String = "",
    val minValue: Double? = null,
    val maxValue: Double? = null,
    @ColumnInfo(defaultValue = "0") val enabled: Boolean = true,
    @ColumnInfo(defaultValue = "USER_ENTERED") val provenance: String = "USER_ENTERED",
    val notes: String = "",
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
)

/**
 * Schema v5 cache for the hybrid vehicle catalogue. [cacheKey] is either `catalogue_json`
 * (validated provider update, with [updatedAtMs]) or `recent_entries` (JSON array of stable
 * catalogue entry IDs). It is never exported in user backups.
 */
@Entity(tableName = "catalogue_cache")
data class CatalogueCacheEntity(
    @PrimaryKey val cacheKey: String,
    val payload: String,
    val updatedAtMs: Long,
)
