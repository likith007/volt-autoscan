package com.volt.autoscan.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface TripDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(trip: TripEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(trips: List<TripEntity>): List<Long>

    @Query("SELECT * FROM trips ORDER BY endedAtMs DESC, id DESC")
    fun observeAll(): Flow<List<TripEntity>>

    @Query("SELECT * FROM trips ORDER BY endedAtMs DESC, id DESC")
    suspend fun getAll(): List<TripEntity>

    @Query("SELECT * FROM trips WHERE includedInTotals = 1 ORDER BY endedAtMs DESC, id DESC")
    fun observeIncludedInTotals(): Flow<List<TripEntity>>

    @Query("SELECT * FROM trips WHERE id = :id")
    suspend fun getById(id: Long): TripEntity?

    @Query("DELETE FROM trips WHERE id = :id")
    suspend fun deleteById(id: Long)

    /** Deliberate "Reset Totals": history rows remain, excluded from future total sums. */
    @Query("UPDATE trips SET includedInTotals = 0 WHERE includedInTotals = 1")
    suspend fun excludeAllFromTotals(): Int

    @Query("SELECT COUNT(*) FROM trips")
    suspend fun count(): Int
}

@Dao
interface ActiveTripDao {
    @Query("SELECT * FROM active_trip WHERE id = 1")
    fun observe(): Flow<ActiveTripEntity?>

    @Query("SELECT * FROM active_trip WHERE id = 1")
    suspend fun get(): ActiveTripEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(state: ActiveTripEntity)

    @Query("DELETE FROM active_trip")
    suspend fun clear()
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

    @Query("SELECT * FROM refuels ORDER BY timestampMs DESC, id DESC")
    fun observeAll(): Flow<List<RefuelEntity>>

    @Query("SELECT * FROM refuels ORDER BY timestampMs DESC, id DESC")
    suspend fun getAll(): List<RefuelEntity>
}

@Dao
interface DtcDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertScan(scan: DtcScanEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertRecords(records: List<DtcRecordEntity>): List<Long>

    @Transaction
    @Query("SELECT * FROM dtc_scans ORDER BY timestampMs DESC, id DESC")
    fun observeScansWithRecords(): Flow<List<DtcScanWithRecords>>

    @Transaction
    @Query("SELECT * FROM dtc_scans ORDER BY timestampMs DESC, id DESC")
    suspend fun getScansWithRecords(): List<DtcScanWithRecords>

    @Transaction
    @Query("SELECT * FROM dtc_scans WHERE id = :scanId")
    suspend fun getScanWithRecords(scanId: Long): DtcScanWithRecords?

    @Query("SELECT * FROM dtc_records ORDER BY timestampMs DESC, id DESC")
    fun observeAllRecords(): Flow<List<DtcRecordEntity>>

    @Query("SELECT * FROM dtc_records ORDER BY timestampMs DESC, id DESC")
    suspend fun getAllRecords(): List<DtcRecordEntity>

    @Query("DELETE FROM dtc_records WHERE scanId = :scanId")
    suspend fun deleteRecordsForScan(scanId: Long)

    @Query("DELETE FROM dtc_scans WHERE id = :scanId")
    suspend fun deleteScan(scanId: Long)
}

@Dao
interface HealthDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(snapshot: HealthSnapshotEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(items: List<HealthSnapshotEntity>): List<Long>

    @Query("SELECT * FROM health_snapshots ORDER BY timestampMs DESC, id DESC")
    fun observeAll(): Flow<List<HealthSnapshotEntity>>

    @Query("SELECT * FROM health_snapshots ORDER BY timestampMs DESC, id DESC")
    suspend fun getAll(): List<HealthSnapshotEntity>

    @Query("SELECT * FROM health_snapshots ORDER BY timestampMs DESC, id DESC LIMIT 1")
    fun observeLatest(): Flow<HealthSnapshotEntity?>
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

    @Query("SELECT * FROM maintenance_items ORDER BY completed ASC, dueAtMs ASC, id DESC")
    fun observeAll(): Flow<List<MaintenanceItemEntity>>

    @Query("SELECT * FROM maintenance_items ORDER BY id ASC")
    suspend fun getAll(): List<MaintenanceItemEntity>
}

@Dao
interface AlertEventDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(event: AlertEventEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(events: List<AlertEventEntity>): List<Long>

    @Query("SELECT * FROM alert_events ORDER BY timestampMs DESC, id DESC LIMIT :limit")
    fun observeRecent(limit: Int = 100): Flow<List<AlertEventEntity>>

    @Query("SELECT * FROM alert_events ORDER BY timestampMs ASC, id ASC")
    suspend fun getAll(): List<AlertEventEntity>

    @Query("UPDATE alert_events SET acknowledged = 1 WHERE id = :id")
    suspend fun acknowledge(id: Long)

    @Query("UPDATE alert_events SET acknowledged = 1")
    suspend fun acknowledgeAll()

    @Query("DELETE FROM alert_events WHERE acknowledged = 1")
    suspend fun deleteAcknowledged()
}
