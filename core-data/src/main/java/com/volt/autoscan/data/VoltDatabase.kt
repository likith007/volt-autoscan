package com.volt.autoscan.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        VehicleEntity::class,
        AppStateEntity::class,
        TripEntity::class,
        ActiveTripEntity::class,
        RefuelEntity::class,
        DtcScanEntity::class,
        DtcRecordEntity::class,
        HealthSnapshotEntity::class,
        MaintenanceItemEntity::class,
        AlertEventEntity::class,
        CustomPidEntity::class,
        CatalogueCacheEntity::class,
    ],
    version = 6,
    exportSchema = true,
)
abstract class VoltDatabase : RoomDatabase() {
    abstract fun vehicleDao(): VehicleDao
    abstract fun appStateDao(): AppStateDao
    abstract fun tripDao(): TripDao
    abstract fun activeTripDao(): ActiveTripDao
    abstract fun refuelDao(): RefuelDao
    abstract fun dtcDao(): DtcDao
    abstract fun healthDao(): HealthDao
    abstract fun maintenanceDao(): MaintenanceDao
    abstract fun alertEventDao(): AlertEventDao
    abstract fun customPidDao(): CustomPidDao
    abstract fun catalogueCacheDao(): CatalogueCacheDao

    companion object {
        const val DATABASE_NAME = "volt_autoscan.db"

        /** Room schema v1 -> v2: preserve every row, seed the default vehicle and scope all rows to it. */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for (statement in VoltMigrations.V1_TO_V2) db.execSQL(statement)
            }
        }

        /** Room schema v2 -> v3: add catalogue identity fields and custom PID table. */
        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for (statement in VoltMigrations.V2_TO_V3) db.execSQL(statement)
            }
        }

        /** Room schema v3 -> v4: additive trip status for crash/service-interruption recovery. */
        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for (statement in VoltMigrations.V3_TO_V4) db.execSQL(statement)
            }
        }

        /** Room schema v4 -> v5: additive hybrid catalogue cache table (no existing rows touched). */
        val MIGRATION_4_5: Migration = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for (statement in VoltMigrations.V4_TO_V5) db.execSQL(statement)
            }
        }

        /** Room schema v5 -> v6: optional verified RPM/coolant limits and local garage photo URI. */
        val MIGRATION_5_6: Migration = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for (statement in VoltMigrations.V5_TO_V6) db.execSQL(statement)
            }
        }

        fun build(context: Context): VoltDatabase =
            Room.databaseBuilder(context.applicationContext, VoltDatabase::class.java, DATABASE_NAME)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                .build()
    }
}
