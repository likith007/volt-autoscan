package com.volt.autoscan.data

/**
 * Room migration SQL kept as plain statements so the exact production statements can be
 * executed against a deterministic SQLite fixture in JVM unit tests.
 */
internal object VoltMigrations {
    const val SEED_VEHICLE_NAME = "2011 Hyundai i20 PB 1.2 Kappa MPI"
    const val SEED_PROFILE_ID = "hyundai-i20-pb-2011-1.2-kappa-mpi"

    /** Schema v1 -> v2: preserve every row, seed the default vehicle and scope all rows to it. */
    val V1_TO_V2: List<String> = listOf(
        "CREATE TABLE IF NOT EXISTS `vehicles` (" +
            "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, " +
            "`profileId` TEXT NOT NULL, `displacementCc` REAL NOT NULL, `cylinders` INTEGER NOT NULL, " +
            "`fuelBlend` TEXT NOT NULL, `volumetricEfficiency` REAL NOT NULL, " +
            "`calibrationFactor` REAL NOT NULL, `fuelPricePerLitre` REAL NOT NULL, " +
            "`currencySymbol` TEXT NOT NULL, `gaugeMaxLph` REAL NOT NULL, `coolantWarnC` REAL NOT NULL, " +
            "`coolantCriticalC` REAL NOT NULL, `voltageLowV` REAL NOT NULL, `voltageHighV` REAL NOT NULL, " +
            "`rpmHigh` REAL NOT NULL, `createdAtMs` INTEGER NOT NULL, `updatedAtMs` INTEGER NOT NULL)",
        "CREATE INDEX IF NOT EXISTS `index_vehicles_createdAtMs` ON `vehicles` (`createdAtMs`)",
        "INSERT INTO `vehicles` (`id`, `name`, `profileId`, `displacementCc`, `cylinders`, `fuelBlend`, " +
            "`volumetricEfficiency`, `calibrationFactor`, `fuelPricePerLitre`, `currencySymbol`, `gaugeMaxLph`, " +
            "`coolantWarnC`, `coolantCriticalC`, `voltageLowV`, `voltageHighV`, `rpmHigh`, `createdAtMs`, `updatedAtMs`) " +
            "VALUES (1, '$SEED_VEHICLE_NAME', '$SEED_PROFILE_ID', 1197.0, 4, 'E10', " +
            "0.82, 1.0, 0.0, '₹', 30.0, 100.0, 115.0, 12.2, 15.2, 5500.0, 0, 0)",
        "CREATE TABLE IF NOT EXISTS `app_state` (`id` INTEGER NOT NULL, `activeVehicleId` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "INSERT INTO `app_state` (`id`, `activeVehicleId`) VALUES (1, 1)",
        // Rebuild active_trip with one durable session per vehicle instead of a fixed id=1 row.
        "CREATE TABLE IF NOT EXISTS `active_trip_new` (" +
            "`vehicleId` INTEGER NOT NULL, `startedAtMs` INTEGER NOT NULL, `updatedAtMs` INTEGER NOT NULL, " +
            "`drivingSec` REAL NOT NULL, `idleSec` REAL NOT NULL, `unclassifiedSec` REAL NOT NULL, " +
            "`distanceKm` REAL NOT NULL, `fuelUsedL` REAL NOT NULL, `idleFuelL` REAL NOT NULL, " +
            "`maxSpeedKph` REAL NOT NULL, `estimatedCost` REAL NOT NULL, `interruptions` INTEGER NOT NULL, " +
            "`validFuelSec` REAL NOT NULL, `ecuSec` REAL NOT NULL, `mafSec` REAL NOT NULL, `sdSec` REAL NOT NULL, " +
            "`unavailableSec` REAL NOT NULL, `ecuMethodSec` REAL NOT NULL, `mafMethodSec` REAL NOT NULL, " +
            "`sdMethodSec` REAL NOT NULL, PRIMARY KEY(`vehicleId`))",
        "INSERT INTO `active_trip_new` (`vehicleId`, `startedAtMs`, `updatedAtMs`, `drivingSec`, `idleSec`, " +
            "`unclassifiedSec`, `distanceKm`, `fuelUsedL`, `idleFuelL`, `maxSpeedKph`, `estimatedCost`, " +
            "`interruptions`, `validFuelSec`, `ecuSec`, `mafSec`, `sdSec`, `unavailableSec`, `ecuMethodSec`, " +
            "`mafMethodSec`, `sdMethodSec`) SELECT 1, `startedAtMs`, `updatedAtMs`, `drivingSec`, `idleSec`, " +
            "`unclassifiedSec`, `distanceKm`, `fuelUsedL`, `idleFuelL`, `maxSpeedKph`, `estimatedCost`, " +
            "`interruptions`, `validFuelSec`, `ecuSec`, `mafSec`, `sdSec`, `unavailableSec`, `ecuMethodSec`, " +
            "`mafMethodSec`, `sdMethodSec` FROM `active_trip`",
        "DROP TABLE `active_trip`",
        "ALTER TABLE `active_trip_new` RENAME TO `active_trip`",
    ) + listOf(
        "trips", "refuels", "dtc_scans", "health_snapshots", "maintenance_items", "alert_events",
    ).flatMap { table ->
        listOf(
            "ALTER TABLE `$table` ADD COLUMN `vehicleId` INTEGER NOT NULL DEFAULT 1",
            "CREATE INDEX IF NOT EXISTS `index_${table}_vehicleId` ON `$table` (`vehicleId`)",
        )
    } + listOf(
        "CREATE INDEX IF NOT EXISTS `index_trips_vehicleId_startedAtMs` ON `trips` (`vehicleId`, `startedAtMs`)",
        "CREATE INDEX IF NOT EXISTS `index_trips_vehicleId_endedAtMs` ON `trips` (`vehicleId`, `endedAtMs`)",
        "CREATE INDEX IF NOT EXISTS `index_refuels_vehicleId_timestampMs` ON `refuels` (`vehicleId`, `timestampMs`)",
        "CREATE INDEX IF NOT EXISTS `index_dtc_scans_vehicleId_timestampMs` ON `dtc_scans` (`vehicleId`, `timestampMs`)",
        "CREATE INDEX IF NOT EXISTS `index_health_snapshots_vehicleId_timestampMs` ON `health_snapshots` (`vehicleId`, `timestampMs`)",
    )
}
