package com.volt.autoscan.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        TripEntity::class,
        ActiveTripEntity::class,
        RefuelEntity::class,
        DtcScanEntity::class,
        DtcRecordEntity::class,
        HealthSnapshotEntity::class,
        MaintenanceItemEntity::class,
        AlertEventEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class VoltDatabase : RoomDatabase() {
    abstract fun tripDao(): TripDao
    abstract fun activeTripDao(): ActiveTripDao
    abstract fun refuelDao(): RefuelDao
    abstract fun dtcDao(): DtcDao
    abstract fun healthDao(): HealthDao
    abstract fun maintenanceDao(): MaintenanceDao
    abstract fun alertEventDao(): AlertEventDao

    companion object {
        const val DATABASE_NAME = "volt_autoscan.db"

        fun build(context: Context): VoltDatabase =
            Room.databaseBuilder(context.applicationContext, VoltDatabase::class.java, DATABASE_NAME)
                .build()
    }
}
