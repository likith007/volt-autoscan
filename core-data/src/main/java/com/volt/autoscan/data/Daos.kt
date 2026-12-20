package com.volt.autoscan.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface VehicleDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(vehicle: VehicleEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(vehicles: List<VehicleEntity>): List<Long>

    @Update
    suspend fun update(vehicle: VehicleEntity)

    @Query("DELETE FROM vehicles WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT * FROM vehicles ORDER BY createdAtMs ASC, id ASC")
    fun observeAll(): Flow<List<VehicleEntity>>

    @Query("SELECT * FROM vehicles ORDER BY createdAtMs ASC, id ASC")
    suspend fun getAll(): List<VehicleEntity>

    @Query("SELECT * FROM vehicles WHERE id = :id")
    suspend fun getById(id: Long): VehicleEntity?

    @Query("SELECT COUNT(*) FROM vehicles")
    suspend fun count(): Int

    @Query("SELECT MIN(id) FROM vehicles")
    suspend fun minId(): Long?
}

@Dao
interface AppStateDao {
    @Query("SELECT * FROM app_state WHERE id = 1")
    fun observe(): Flow<AppStateEntity?>

    @Query("SELECT * FROM app_state WHERE id = 1")
    suspend fun get(): AppStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(state: AppStateEntity)
}

@Dao
interface TripDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(trip: TripEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(trips: List<TripEntity>): List<Long>

    @Query("SELECT * FROM trips WHERE vehicleId = :vehicleId ORDER BY endedAtMs DESC, id DESC")
    fun observeAll(vehicleId: Long): Flow<List<TripEntity>>

    @Query("SELECT * FROM trips WHERE vehicleId = :vehicleId ORDER BY endedAtMs DESC, id DESC")
    suspend fun getAll(vehicleId: Long): List<TripEntity>

    @Query("SELECT * FROM trips WHERE vehicleId = :vehicleId AND includedInTotals = 1 ORDER BY endedAtMs DESC, id DESC")
    fun observeIncludedInTotals(vehicleId: Long): Flow<List<TripEntity>>

    @Query("SELECT * FROM trips WHERE id = :id")
    suspend fun getById(id: Long): TripEntity?

    @Query("DELETE FROM trips WHERE id = :id")
    suspend fun deleteById(id: Long)

    /** Deliberate "Reset Totals": history rows remain, excluded from future total sums. */
    @Query("UPDATE trips SET includedInTotals = 0 WHERE vehicleId = :vehicleId AND includedInTotals = 1")
    suspend fun excludeAllFromTotals(vehicleId: Long): Int

    @Query("SELECT COUNT(*) FROM trips WHERE vehicleId = :vehicleId")
    suspend fun count(vehicleId: Long): Int

    @Query("DELETE FROM trips WHERE vehicleId = :vehicleId")
    suspend fun deleteForVehicle(vehicleId: Long)
}

@Dao
interface ActiveTripDao {
    @Query("SELECT * FROM active_trip WHERE vehicleId = :vehicleId")
    fun observe(vehicleId: Long): Flow<ActiveTripEntity?>

    @Query("SELECT * FROM active_trip WHERE vehicleId = :vehicleId")
    suspend fun get(vehicleId: Long): ActiveTripEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(state: ActiveTripEntity)

    @Query("DELETE FROM active_trip WHERE vehicleId = :vehicleId")
    suspend fun clear(vehicleId: Long)
}

@Dao
interface RefuelDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(refuel: RefuelEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(refuels: List<RefuelEntity>): List<Long>

    @Update
    suspend fun update(refuel: RefuelEntity)

    @Query("DELETE FROM refuels WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT * FROM refuels WHERE vehicleId = :vehicleId ORDER BY timestampMs DESC, id DESC")
    fun observeAll(vehicleId: Long): Flow<List<RefuelEntity>>

    @Query("SELECT * FROM refuels WHERE vehicleId = :vehicleId ORDER BY timestampMs DESC, id DESC")
    suspend fun getAll(vehicleId: Long): List<RefuelEntity>

    @Query("DELETE FROM refuels WHERE vehicleId = :vehicleId")
    suspend fun deleteForVehicle(vehicleId: Long)
}

@Dao
interface DtcDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertScan(scan: DtcScanEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertRecords(records: List<DtcRecordEntity>): List<Long>

    @Transaction
    @Query("SELECT * FROM dtc_scans WHERE vehicleId = :vehicleId ORDER BY timestampMs DESC, id DESC")
    fun observeScansWithRecords(vehicleId: Long): Flow<List<DtcScanWithRecords>>

    @Transaction
    @Query("SELECT * FROM dtc_scans WHERE vehicleId = :vehicleId ORDER BY timestampMs DESC, id DESC")
    suspend fun getScansWithRecords(vehicleId: Long): List<DtcScanWithRecords>

    @Transaction
    @Query("SELECT * FROM dtc_scans WHERE id = :scanId")
    suspend fun getScanWithRecords(scanId: Long): DtcScanWithRecords?

    @Query("SELECT * FROM dtc_records WHERE scanId IN (SELECT id FROM dtc_scans WHERE vehicleId = :vehicleId) ORDER BY timestampMs DESC, id DESC")
    fun observeAllRecords(vehicleId: Long): Flow<List<DtcRecordEntity>>

    @Query("SELECT * FROM dtc_records WHERE scanId IN (SELECT id FROM dtc_scans WHERE vehicleId = :vehicleId) ORDER BY timestampMs DESC, id DESC")
    suspend fun getAllRecords(vehicleId: Long): List<DtcRecordEntity>

    @Query("DELETE FROM dtc_records WHERE scanId = :scanId")
    suspend fun deleteRecordsForScan(scanId: Long)

    @Query("DELETE FROM dtc_scans WHERE id = :scanId")
    suspend fun deleteScan(scanId: Long)

    @Query("DELETE FROM dtc_records WHERE scanId IN (SELECT id FROM dtc_scans WHERE vehicleId = :vehicleId)")
    suspend fun deleteRecordsForVehicle(vehicleId: Long)

    @Query("DELETE FROM dtc_scans WHERE vehicleId = :vehicleId")
    suspend fun deleteScansForVehicle(vehicleId: Long)
}

@Dao
interface HealthDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(snapshot: HealthSnapshotEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(items: List<HealthSnapshotEntity>): List<Long>

    @Query("SELECT * FROM health_snapshots WHERE vehicleId = :vehicleId ORDER BY timestampMs DESC, id DESC")
    fun observeAll(vehicleId: Long): Flow<List<HealthSnapshotEntity>>

    @Query("SELECT * FROM health_snapshots WHERE vehicleId = :vehicleId ORDER BY timestampMs DESC, id DESC")
    suspend fun getAll(vehicleId: Long): List<HealthSnapshotEntity>

    @Query("SELECT * FROM health_snapshots WHERE vehicleId = :vehicleId ORDER BY timestampMs DESC, id DESC LIMIT 1")
    fun observeLatest(vehicleId: Long): Flow<HealthSnapshotEntity?>

    @Query("DELETE FROM health_snapshots WHERE vehicleId = :vehicleId")
    suspend fun deleteForVehicle(vehicleId: Long)
}

@Dao
interface MaintenanceDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(item: MaintenanceItemEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(items: List<MaintenanceItemEntity>): List<Long>

    @Update
    suspend fun update(item: MaintenanceItemEntity)

    @Query("DELETE FROM maintenance_items WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT * FROM maintenance_items WHERE vehicleId = :vehicleId ORDER BY completed ASC, dueAtMs ASC, id DESC")
    fun observeAll(vehicleId: Long): Flow<List<MaintenanceItemEntity>>

    @Query("SELECT * FROM maintenance_items WHERE vehicleId = :vehicleId ORDER BY id ASC")
    suspend fun getAll(vehicleId: Long): List<MaintenanceItemEntity>

    @Query("DELETE FROM maintenance_items WHERE vehicleId = :vehicleId")
    suspend fun deleteForVehicle(vehicleId: Long)
}

@Dao
interface AlertEventDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(event: AlertEventEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(events: List<AlertEventEntity>): List<Long>

    @Query("SELECT * FROM alert_events WHERE vehicleId = :vehicleId ORDER BY timestampMs DESC, id DESC LIMIT :limit")
    fun observeRecent(vehicleId: Long, limit: Int = 100): Flow<List<AlertEventEntity>>

    @Query("SELECT * FROM alert_events WHERE vehicleId = :vehicleId ORDER BY timestampMs ASC, id ASC")
    suspend fun getAll(vehicleId: Long): List<AlertEventEntity>

    @Query("UPDATE alert_events SET acknowledged = 1 WHERE id = :id")
    suspend fun acknowledge(id: Long)

    @Query("UPDATE alert_events SET acknowledged = 1 WHERE vehicleId = :vehicleId")
    suspend fun acknowledgeAll(vehicleId: Long)

    @Query("DELETE FROM alert_events WHERE vehicleId = :vehicleId AND acknowledged = 1")
    suspend fun deleteAcknowledged(vehicleId: Long)

    @Query("DELETE FROM alert_events WHERE vehicleId = :vehicleId")
    suspend fun deleteForVehicle(vehicleId: Long)
}

@Dao
interface CustomPidDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(pid: CustomPidEntity): Long

    @Update
    suspend fun update(pid: CustomPidEntity)

    @Query("DELETE FROM custom_pids WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT * FROM custom_pids WHERE vehicleId = :vehicleId ORDER BY name ASC, id ASC")
    fun observeForVehicle(vehicleId: Long): Flow<List<CustomPidEntity>>

    @Query("SELECT * FROM custom_pids WHERE vehicleId = :vehicleId ORDER BY name ASC, id ASC")
    suspend fun getForVehicle(vehicleId: Long): List<CustomPidEntity>

    @Query("DELETE FROM custom_pids WHERE vehicleId = :vehicleId")
    suspend fun deleteForVehicle(vehicleId: Long)
}

/**
 * Room-backed cache for the hybrid vehicle catalogue: verified updated catalogue JSON and the
 * user's recent catalogue selections. Not user history; excluded from backup files.
 */
@Dao
interface CatalogueCacheDao {
    @Query("SELECT payload FROM catalogue_cache WHERE cacheKey = :key")
    suspend fun get(key: String): String?

    @Query("SELECT updatedAtMs FROM catalogue_cache WHERE cacheKey = :key")
    suspend fun updatedAt(key: String): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: CatalogueCacheEntity)

    @Query("DELETE FROM catalogue_cache WHERE cacheKey = :key")
    suspend fun delete(key: String)

    @Query("DELETE FROM catalogue_cache")
    suspend fun clear()
}

