package com.volt.autoscan.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet

/**
 * Executes the exact production v1 -> v2 Room migration statements against a real SQLite
 * database created from the committed v1 schema fixture, then checks every legacy row survived
 * and is scoped to the seeded default vehicle. Runs on the JVM with sqlite-jdbc (no device).
 */
class RoomMigrationTest {
    private fun schemaFile(version: Int): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            val f = File(dir, "core-data/schemas/com.volt.autoscan.data.VoltDatabase/$version.json")
            if (f.isFile) return f
            dir = dir.parentFile
        }
        error("Could not find Room schema v$version from user.dir=${System.getProperty("user.dir")}")
    }

    private fun createSchema(connection: Connection, version: Int) {
        val database = JSONObject(schemaFile(version).readText()).getJSONObject("database")
        assertEquals(version, database.getInt("version"))
        assertEquals(0, database.optJSONArray("views")?.length() ?: 0)
        val entities = database.getJSONArray("entities")
        connection.createStatement().use { st ->
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                val table = entity.getString("tableName")
                st.execute(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) {
                    st.execute(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
                }
            }
        }
    }

    private fun createSchema1(connection: Connection) = createSchema(connection, 1)

    /** One representative row per v1 table, with explicit ids so preservation can be asserted. */
    private fun seedLegacyRows(connection: Connection) {
        connection.createStatement().use { st ->
            st.executeUpdate(
                "INSERT INTO trips (id, startedAtMs, endedAtMs, durationSec, drivingSec, idleSec, unclassifiedSec, " +
                    "distanceKm, avgSpeedKph, maxSpeedKph, fuelUsedL, idleFuelL, avgKmPerL, estimatedCost, " +
                    "connectionInterruptions, fuelProvenance, fuelMethod, confidence, fuelValidFraction, " +
                    "dataQualityNote, createdAtMs, includedInTotals) VALUES (7, 1000, 61000, 60.0, 45.0, 10.0, 5.0, " +
                    "3.5, 21.0, 48.0, 0.31, 0.05, 11.29, 34.1, 1, 'CALCULATED', 'MAF', 'MEDIUM', 0.98, 'ok', 61000, 1)"
            )
            st.executeUpdate(
                "INSERT INTO active_trip (id, startedAtMs, updatedAtMs, drivingSec, idleSec, unclassifiedSec, " +
                    "distanceKm, fuelUsedL, idleFuelL, maxSpeedKph, estimatedCost, interruptions, validFuelSec, " +
                    "ecuSec, mafSec, sdSec, unavailableSec, ecuMethodSec, mafMethodSec, sdMethodSec) " +
                    "VALUES (1, 2000, 3000, 12.0, 1.0, 0.5, 0.4, 0.03, 0.01, 30.0, 3.0, 2, 10.0, 5.0, 4.0, 2.0, 1.0, 4.0, 3.0, 2.0)"
            )
            st.executeUpdate(
                "INSERT INTO refuels (id, timestampMs, litres, pricePerLitre, totalCost, odometerKm, station, notes, " +
                    "fullTank, createdAtMs) VALUES (3, 5000, 24.5, 106.5, 2609.25, 12345.0, 'HP', 'full', 1, 6000)"
            )
            st.executeUpdate(
                "INSERT INTO dtc_scans (id, timestampMs, storedCount, pendingCount, permanentCount, " +
                    "freezeFrameAvailable, warnings, clearEvent) VALUES (11, 9000, 1, 0, 0, 1, '', 0)"
            )
            st.executeUpdate(
                "INSERT INTO dtc_records (id, scanId, timestampMs, code, description, category, severity, status, " +
                    "known, likelyCauses, nextChecks, freezeFrame) VALUES (21, 11, 9000, 'P0300', 'Misfire', " +
                    "'Powertrain', 'HIGH', 'Stored', 1, 'Plugs', 'Inspect', 'RPM 1820')"
            )
            st.executeUpdate(
                "INSERT INTO health_snapshots (id, timestampMs, overall, confidence, confidencePercent, " +
                    "criticalCount, summary, categoriesJson, criticalJson) VALUES (5, 10000, 82, 'HIGH', 95, 0, " +
                    "'No critical findings', '[]', '[]')"
            )
            st.executeUpdate(
                "INSERT INTO maintenance_items (id, title, detail, dueAtMs, dueOdometerKm, completed, " +
                    "completedAtMs, createdAtMs) VALUES (9, 'Engine oil & filter', '5W-30', 95000, 15000.0, 0, NULL, 11000)"
            )
            st.executeUpdate(
                "INSERT INTO alert_events (id, timestampMs, key, title, message, severity, acknowledged) " +
                    "VALUES (4, 12000, 'coolant_high', 'Coolant temperature high', '112.0 °C', 'CRITICAL', 0)"
            )
        }
    }

    private fun assertV3IdentityAndRows(conn: Connection, expectModifiedProfile: Boolean = false) {
        assertEquals(1, conn.scalarInt("SELECT COUNT(*) FROM vehicles"))
        assertEquals("PETROL", conn.scalarString("SELECT fuelKind FROM vehicles"))
        assertEquals("Hyundai", conn.scalarString("SELECT brand FROM vehicles"))
        assertEquals("i20 (PB)", conn.scalarString("SELECT model FROM vehicles"))
        assertEquals("2011", conn.scalarString("SELECT modelYear FROM vehicles"))
        assertEquals("hyundai-i20-pb-2011-petrol-1197", conn.scalarString("SELECT catalogueVehicleId FROM vehicles"))
        assertEquals("THIRD_PARTY", conn.scalarString("SELECT catalogueProvenance FROM vehicles"))
        assertEquals("CATALOGUE", conn.scalarString("SELECT displacementSource FROM vehicles"))
        assertEquals("1197.0", conn.scalarString("SELECT catalogueDisplacementCc FROM vehicles"))
        assertEquals("0", conn.scalarString("SELECT isCustom FROM vehicles"))
        assertEquals(if (expectModifiedProfile) "E20" else "E10", conn.scalarString("SELECT fuelBlend FROM vehicles"))
        assertEquals(if (expectModifiedProfile) "1.2" else "1.0", conn.scalarString("SELECT calibrationFactor FROM vehicles"))
        assertEquals("0.82", conn.scalarString("SELECT volumetricEfficiency FROM vehicles"))

        for (table in listOf("trips", "refuels", "dtc_scans", "health_snapshots", "maintenance_items", "alert_events")) {
            assertEquals("row count for $table", 1, conn.scalarInt("SELECT COUNT(*) FROM `$table`"))
            assertEquals("vehicleId for $table", 1, conn.scalarInt("SELECT vehicleId FROM `$table`"))
        }
        assertEquals("7", conn.scalarString("SELECT id FROM trips"))
        assertEquals("3", conn.scalarString("SELECT id FROM refuels"))
        assertEquals("11", conn.scalarString("SELECT id FROM dtc_scans"))
        assertEquals("21", conn.scalarString("SELECT id FROM dtc_records WHERE scanId = 11"))
        assertEquals("5", conn.scalarString("SELECT id FROM health_snapshots"))
        assertEquals("9", conn.scalarString("SELECT id FROM maintenance_items"))
        assertEquals("4", conn.scalarString("SELECT id FROM alert_events"))
        assertEquals("1", conn.scalarString("SELECT vehicleId FROM active_trip"))
        assertEquals("2000", conn.scalarString("SELECT startedAtMs FROM active_trip"))
        assertEquals("1", conn.scalarString("SELECT activeVehicleId FROM app_state WHERE id = 1"))

        assertTrue(
            "custom_pids table/columns missing",
            setOf("id", "vehicleId", "name", "mode", "pid", "formula", "enabled", "provenance")
                .all { it in conn.columnNames("custom_pids") },
        )
        assertEquals(0, conn.scalarInt("SELECT COUNT(*) FROM custom_pids"))
        assertTrue("custom_pids vehicleId index missing", conn.scalarInt("SELECT COUNT(*) FROM sqlite_master WHERE type='index' AND name='index_custom_pids_vehicleId'") == 1)
    }

    private fun Connection.scalarInt(sql: String): Int = createStatement().use { st ->
        st.executeQuery(sql).use { rs -> if (rs.next()) rs.getInt(1) else 0 }
    }

    private fun Connection.scalarString(sql: String): String? = createStatement().use { st ->
        st.executeQuery(sql).use { rs -> if (rs.next()) rs.getString(1) else null }
    }

    private fun Connection.columnNames(table: String): List<String> = createStatement().use { st ->
        st.executeQuery("PRAGMA table_info(`$table`)").use { rs ->
            val names = ArrayList<String>()
            while (rs.next()) names.add(rs.getString("name"))
            names
        }
    }

    @Test fun migrationV1ToV2PreservesEveryRowAndScopesItToSeededVehicle() {
        Class.forName("org.sqlite.JDBC")
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            conn.createStatement().use { it.execute("PRAGMA foreign_keys = ON") }
            createSchema1(conn)
            conn.createStatement().use { st ->
                st.executeUpdate(
                    "INSERT INTO trips (id, startedAtMs, endedAtMs, durationSec, drivingSec, idleSec, unclassifiedSec, " +
                        "distanceKm, avgSpeedKph, maxSpeedKph, fuelUsedL, idleFuelL, avgKmPerL, estimatedCost, " +
                        "connectionInterruptions, fuelProvenance, fuelMethod, confidence, fuelValidFraction, " +
                        "dataQualityNote, createdAtMs, includedInTotals) VALUES (7, 1000, 61000, 60.0, 45.0, 10.0, 5.0, " +
                        "3.5, 21.0, 48.0, 0.31, 0.05, 11.29, 34.1, 1, 'CALCULATED', 'MAF', 'MEDIUM', 0.98, 'ok', 61000, 1)"
                )
                st.executeUpdate(
                    "INSERT INTO active_trip (id, startedAtMs, updatedAtMs, drivingSec, idleSec, unclassifiedSec, " +
                        "distanceKm, fuelUsedL, idleFuelL, maxSpeedKph, estimatedCost, interruptions, validFuelSec, " +
                        "ecuSec, mafSec, sdSec, unavailableSec, ecuMethodSec, mafMethodSec, sdMethodSec) " +
                        "VALUES (1, 2000, 3000, 12.0, 1.0, 0.5, 0.4, 0.03, 0.01, 30.0, 3.0, 2, 10.0, 5.0, 4.0, 2.0, 1.0, 4.0, 3.0, 2.0)"
                )
                st.executeUpdate(
                    "INSERT INTO refuels (id, timestampMs, litres, pricePerLitre, totalCost, odometerKm, station, notes, " +
                        "fullTank, createdAtMs) VALUES (3, 5000, 24.5, 106.5, 2609.25, 12345.0, 'HP', 'full', 1, 6000)"
                )
                st.executeUpdate(
                    "INSERT INTO dtc_scans (id, timestampMs, storedCount, pendingCount, permanentCount, " +
                        "freezeFrameAvailable, warnings, clearEvent) VALUES (11, 9000, 1, 0, 0, 1, '', 0)"
                )
                st.executeUpdate(
                    "INSERT INTO dtc_records (id, scanId, timestampMs, code, description, category, severity, status, " +
                        "known, likelyCauses, nextChecks, freezeFrame) VALUES (21, 11, 9000, 'P0300', 'Misfire', " +
                        "'Powertrain', 'HIGH', 'Stored', 1, 'Plugs', 'Inspect', 'RPM 1820')"
                )
                st.executeUpdate(
                    "INSERT INTO health_snapshots (id, timestampMs, overall, confidence, confidencePercent, " +
                        "criticalCount, summary, categoriesJson, criticalJson) VALUES (5, 10000, 82, 'HIGH', 95, 0, " +
                        "'No critical findings', '[]', '[]')"
                )
                st.executeUpdate(
                    "INSERT INTO maintenance_items (id, title, detail, dueAtMs, dueOdometerKm, completed, " +
                        "completedAtMs, createdAtMs) VALUES (9, 'Engine oil & filter', '5W-30', 95000, 15000.0, 0, NULL, 11000)"
                )
                st.executeUpdate(
                    "INSERT INTO alert_events (id, timestampMs, key, title, message, severity, acknowledged) " +
                        "VALUES (4, 12000, 'coolant_high', 'Coolant temperature high', '112.0 °C', 'CRITICAL', 0)"
                )
            }

            conn.createStatement().use { st ->
                for (sql in VoltMigrations.V1_TO_V2) st.execute(sql)
            }

            // Default vehicle and active pointer seeded with the documented i20 defaults.
            assertEquals(1, conn.scalarInt("SELECT COUNT(*) FROM vehicles"))
            assertEquals("1", conn.scalarString("SELECT id FROM vehicles"))
            assertEquals("2011 Hyundai i20 PB 1.2 Kappa MPI", conn.scalarString("SELECT name FROM vehicles"))
            assertEquals("hyundai-i20-pb-2011-1.2-kappa-mpi", conn.scalarString("SELECT profileId FROM vehicles"))
            assertEquals(1197.0, conn.scalarString("SELECT displacementCc FROM vehicles")!!.toDouble(), 0.0)
            assertEquals("1", conn.scalarString("SELECT activeVehicleId FROM app_state WHERE id = 1"))

            // Every existing scoped row survived and received vehicleId = 1.
            for (table in listOf("trips", "refuels", "dtc_scans", "health_snapshots", "maintenance_items", "alert_events")) {
                assertEquals("row count for $table", 1, conn.scalarInt("SELECT COUNT(*) FROM `$table`"))
                assertEquals("vehicleId for $table", 1, conn.scalarInt("SELECT vehicleId FROM `$table`"))
                assertTrue("vehicleId column missing from $table", "vehicleId" in conn.columnNames(table))
            }
            assertEquals(1, conn.scalarInt("SELECT COUNT(*) FROM dtc_records WHERE scanId = 11"))
            assertEquals("P0300", conn.scalarString("SELECT code FROM dtc_records WHERE id = 21"))
            assertEquals(1, conn.scalarInt("SELECT COUNT(*) FROM trips WHERE startedAtMs = 1000 AND distanceKm = 3.5 AND vehicleId = 1"))

            // Active session re-keyed from fixed id=1 to vehicleId=1 with its accumulators intact.
            val activeColumns = conn.columnNames("active_trip")
            assertTrue("vehicleId" in activeColumns)
            assertFalse("legacy id column should be replaced", "id" in activeColumns)
            assertEquals(1, conn.scalarInt("SELECT COUNT(*) FROM active_trip"))
            assertEquals(1, conn.scalarInt("SELECT vehicleId FROM active_trip"))
            assertEquals(2000, conn.scalarInt("SELECT startedAtMs FROM active_trip WHERE vehicleId = 1"))
            assertEquals(12.0, conn.scalarString("SELECT drivingSec FROM active_trip WHERE vehicleId = 1")!!.toDouble(), 0.0)
            assertEquals(0.4, conn.scalarString("SELECT distanceKm FROM active_trip WHERE vehicleId = 1")!!.toDouble(), 0.0)
            assertEquals(2, conn.scalarInt("SELECT interruptions FROM active_trip WHERE vehicleId = 1"))

            // Required lookup indexes exist after migration (Room schema validation relies on them).
            val indexes = HashSet<String>()
            conn.createStatement().use { st ->
                st.executeQuery("SELECT name FROM sqlite_master WHERE type = 'index'").use { rs: ResultSet ->
                    while (rs.next()) indexes.add(rs.getString(1))
                }
            }
            for (expected in listOf(
                "index_vehicles_createdAtMs", "index_trips_startedAtMs", "index_trips_vehicleId",
                "index_trips_vehicleId_startedAtMs", "index_trips_vehicleId_endedAtMs", "index_refuels_vehicleId",
                "index_refuels_vehicleId_timestampMs", "index_dtc_scans_vehicleId",
                "index_dtc_scans_vehicleId_timestampMs", "index_health_snapshots_vehicleId",
                "index_health_snapshots_vehicleId_timestampMs", "index_maintenance_items_vehicleId",
                "index_alert_events_vehicleId",
            )) {
                assertTrue("Missing index $expected", expected in indexes)
            }

            // Committed v2 schema file matches the target version and key tables.
            val schema2 = JSONObject(schemaFile(2).readText()).getJSONObject("database")
            assertEquals(2, schema2.getInt("version"))
            val tables2 = (0 until schema2.getJSONArray("entities").length())
                .map { schema2.getJSONArray("entities").getJSONObject(it).getString("tableName") }
                .toSet()
            assertTrue(tables2.containsAll(setOf("vehicles", "app_state", "trips", "active_trip")))
        }
    }

    @Test fun chainedV1ToV2ToV3PreservesAllDataAndAddsCatalogueIdentity() {
        Class.forName("org.sqlite.JDBC")
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            conn.createStatement().use { it.execute("PRAGMA foreign_keys = ON") }
            createSchema(conn, 1)
            seedLegacyRows(conn)
            conn.createStatement().use { st ->
                for (sql in VoltMigrations.V1_TO_V2 + VoltMigrations.V2_TO_V3) st.execute(sql)
            }
            assertV3IdentityAndRows(conn)

            val schema3 = JSONObject(schemaFile(3).readText()).getJSONObject("database")
            assertEquals(3, schema3.getInt("version"))
            val tables3 = (0 until schema3.getJSONArray("entities").length())
                .map { schema3.getJSONArray("entities").getJSONObject(it).getString("tableName") }
                .toSet()
            assertTrue(tables3.containsAll(setOf("vehicles", "app_state", "trips", "active_trip", "custom_pids")))
        }
    }

    @Test fun directV2ToV3KeepsUserCalibrationBlendAndEveryRow() {
        Class.forName("org.sqlite.JDBC")
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            conn.createStatement().use { it.execute("PRAGMA foreign_keys = ON") }
            createSchema(conn, 2)
            conn.createStatement().use { st ->
                // Simulate a user who changed the i20's petrol blend and calibration in 2.0.x.
                st.executeUpdate(
                    "INSERT INTO vehicles (id, name, profileId, displacementCc, cylinders, fuelBlend, " +
                        "volumetricEfficiency, calibrationFactor, fuelPricePerLitre, currencySymbol, gaugeMaxLph, " +
                        "coolantWarnC, coolantCriticalC, voltageLowV, voltageHighV, rpmHigh, createdAtMs, updatedAtMs) " +
                        "VALUES (1, '2011 Hyundai i20 PB 1.2 Kappa MPI', '${VoltMigrations.SEED_PROFILE_ID}', 1197.0, 4, 'E20', " +
                        "0.82, 1.2, 95.0, '₹', 30.0, 100.0, 115.0, 12.2, 15.2, 5500.0, 0, 0)"
                )
                st.executeUpdate("INSERT INTO app_state (id, activeVehicleId) VALUES (1, 1)")
                st.executeUpdate(
                    "INSERT INTO trips (id, startedAtMs, endedAtMs, durationSec, drivingSec, idleSec, unclassifiedSec, " +
                        "distanceKm, avgSpeedKph, maxSpeedKph, fuelUsedL, idleFuelL, avgKmPerL, estimatedCost, " +
                        "connectionInterruptions, fuelProvenance, fuelMethod, confidence, fuelValidFraction, " +
                        "dataQualityNote, createdAtMs, includedInTotals, vehicleId) VALUES (7, 1000, 61000, 60.0, 45.0, 10.0, 5.0, " +
                        "3.5, 21.0, 48.0, 0.31, 0.05, 11.29, 34.1, 1, 'CALCULATED', 'MAF', 'MEDIUM', 0.98, 'ok', 61000, 1, 1)"
                )
                st.executeUpdate(
                    "INSERT INTO active_trip (vehicleId, startedAtMs, updatedAtMs, drivingSec, idleSec, unclassifiedSec, " +
                        "distanceKm, fuelUsedL, idleFuelL, maxSpeedKph, estimatedCost, interruptions, validFuelSec, " +
                        "ecuSec, mafSec, sdSec, unavailableSec, ecuMethodSec, mafMethodSec, sdMethodSec) " +
                        "VALUES (1, 2000, 3000, 12.0, 1.0, 0.5, 0.4, 0.03, 0.01, 30.0, 3.0, 2, 10.0, 5.0, 4.0, 2.0, 1.0, 4.0, 3.0, 2.0)"
                )
                st.executeUpdate(
                    "INSERT INTO refuels (id, timestampMs, litres, pricePerLitre, totalCost, odometerKm, station, notes, " +
                        "fullTank, createdAtMs, vehicleId) VALUES (3, 5000, 24.5, 106.5, 2609.25, 12345.0, 'HP', 'full', 1, 6000, 1)"
                )
                st.executeUpdate(
                    "INSERT INTO dtc_scans (id, timestampMs, storedCount, pendingCount, permanentCount, " +
                        "freezeFrameAvailable, warnings, clearEvent, vehicleId) VALUES (11, 9000, 1, 0, 0, 1, '', 0, 1)"
                )
                st.executeUpdate(
                    "INSERT INTO dtc_records (id, scanId, timestampMs, code, description, category, severity, status, " +
                        "known, likelyCauses, nextChecks, freezeFrame) VALUES (21, 11, 9000, 'P0300', 'Misfire', " +
                        "'Powertrain', 'HIGH', 'Stored', 1, 'Plugs', 'Inspect', 'RPM 1820')"
                )
                st.executeUpdate(
                    "INSERT INTO health_snapshots (id, timestampMs, overall, confidence, confidencePercent, " +
                        "criticalCount, summary, categoriesJson, criticalJson, vehicleId) VALUES (5, 10000, 82, 'HIGH', 95, 0, " +
                        "'No critical findings', '[]', '[]', 1)"
                )
                st.executeUpdate(
                    "INSERT INTO maintenance_items (id, title, detail, dueAtMs, dueOdometerKm, completed, " +
                        "completedAtMs, createdAtMs, vehicleId) VALUES (9, 'Engine oil & filter', '5W-30', 95000, 15000.0, 0, NULL, 11000, 1)"
                )
                st.executeUpdate(
                    "INSERT INTO alert_events (id, timestampMs, key, title, message, severity, acknowledged, vehicleId) " +
                        "VALUES (4, 12000, 'coolant_high', 'Coolant temperature high', '112.0 °C', 'CRITICAL', 0, 1)"
                )
            }
            conn.createStatement().use { st ->
                for (sql in VoltMigrations.V2_TO_V3) st.execute(sql)
            }
            assertV3IdentityAndRows(conn, expectModifiedProfile = true)
            assertEquals("95.0", conn.scalarString("SELECT fuelPricePerLitre FROM vehicles"))
        }
    }

    @Test fun chainedMigrationToV4AddsTripStatusWithoutTouchingExistingTrips() {
        Class.forName("org.sqlite.JDBC")
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            conn.createStatement().use { it.execute("PRAGMA foreign_keys = ON") }
            createSchema(conn, 1)
            seedLegacyRows(conn)
            conn.createStatement().use { st ->
                for (sql in VoltMigrations.V1_TO_V2 + VoltMigrations.V2_TO_V3 + VoltMigrations.V3_TO_V4) st.execute(sql)
            }
            assertV3IdentityAndRows(conn)
            assertTrue("tripStatus column missing", "tripStatus" in conn.columnNames("trips"))
            assertEquals("COMPLETED", conn.scalarString("SELECT tripStatus FROM trips WHERE id = 7"))
            assertEquals("3.5", conn.scalarString("SELECT distanceKm FROM trips WHERE id = 7"))
            // New explicit interrupted status round-trips and other tables remain intact.
            conn.createStatement().use { st ->
                st.executeUpdate(
                    "INSERT INTO trips (startedAtMs, endedAtMs, durationSec, drivingSec, idleSec, unclassifiedSec, " +
                        "distanceKm, avgSpeedKph, maxSpeedKph, fuelUsedL, idleFuelL, avgKmPerL, estimatedCost, " +
                        "connectionInterruptions, fuelProvenance, fuelMethod, confidence, fuelValidFraction, " +
                        "dataQualityNote, createdAtMs, includedInTotals, vehicleId, tripStatus) VALUES " +
                        "(2000, 32000, 30.0, 20.0, 5.0, 5.0, 1.25, 22.5, 40.0, 0.11, 0.01, 11.36, 12.1, 1, " +
                        "'CALCULATED', 'MAF', 'MEDIUM', 0.9, 'recovered', 32000, 1, 1, 'INTERRUPTED')"
                )
            }
            assertEquals("INTERRUPTED", conn.scalarString("SELECT tripStatus FROM trips WHERE id = 8"))
            assertEquals(1, conn.scalarInt("SELECT COUNT(*) FROM refuels"))
            assertEquals(1, conn.scalarInt("SELECT COUNT(*) FROM dtc_scans"))

            val schema4 = JSONObject(schemaFile(4).readText()).getJSONObject("database")
            assertEquals(4, schema4.getInt("version"))
            val entities4 = (0 until schema4.getJSONArray("entities").length())
                .map { schema4.getJSONArray("entities").getJSONObject(it) }
            val trips4 = entities4.first { it.getString("tableName") == "trips" }
            val fieldNames4 = (0 until trips4.getJSONArray("fields").length())
                .map { trips4.getJSONArray("fields").getJSONObject(it).getString("columnName") }
            assertTrue("tripStatus missing from schema v4 trips", "tripStatus" in fieldNames4)
            assertTrue(entities4.any { it.getString("tableName") == "custom_pids" })
            assertEquals(1, conn.scalarInt("SELECT COUNT(*) FROM sqlite_master WHERE type='index' AND name='index_trips_vehicleId_startedAtMs'"))
        }
    }

    @Test fun migrationV4ToV5AddsCatalogueCacheWithoutTouchingExistingData() {
        Class.forName("org.sqlite.JDBC")
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            conn.createStatement().use { it.execute("PRAGMA foreign_keys = ON") }
            createSchema(conn, 4)
            conn.createStatement().use { st ->
                st.executeUpdate(
                    "INSERT INTO vehicles (id, name, profileId, displacementCc, cylinders, fuelBlend, " +
                        "volumetricEfficiency, calibrationFactor, fuelPricePerLitre, currencySymbol, gaugeMaxLph, " +
                        "coolantWarnC, coolantCriticalC, voltageLowV, voltageHighV, rpmHigh, createdAtMs, updatedAtMs, " +
                        "fuelKind, brand, model, modelYear, catalogueVehicleId, catalogueSource, catalogueProvenance, " +
                        "isCustom, displacementSource, catalogueDisplacementCc) VALUES (1, 'My car', 'custom', 1197.0, 4, " +
                        "'E10', 0.82, 1.0, 95.0, '₹', 30.0, 100.0, 115.0, 12.2, 15.2, 5500.0, 1, 1, 'PETROL', 'Hyundai', " +
                        "'i20 (PB)', 2011, 'hyundai-i20-pb-2011-petrol-1197', 'VOLT bundled catalogue v1', 'THIRD_PARTY', " +
                        "0, 'CATALOGUE', 1197.0)"
                )
                st.executeUpdate("INSERT INTO trips (id, startedAtMs, endedAtMs, durationSec, drivingSec, idleSec, " +
                    "unclassifiedSec, distanceKm, avgSpeedKph, maxSpeedKph, fuelUsedL, idleFuelL, avgKmPerL, estimatedCost, " +
                    "connectionInterruptions, fuelProvenance, fuelMethod, confidence, fuelValidFraction, dataQualityNote, " +
                    "createdAtMs, includedInTotals, vehicleId, tripStatus) VALUES (7, 1000, 2000, 10.0, 8.0, 1.0, 1.0, " +
                    "1.5, 20.0, 40.0, 0.12, 0.01, 12.5, 11.0, 0, 'CALCULATED', 'MAF', 'MEDIUM', 0.9, 'ok', 2000, 1, 1, 'COMPLETED')")
            }
            conn.createStatement().use { st -> for (sql in VoltMigrations.V4_TO_V5) st.execute(sql) }
            assertEquals(1, conn.scalarInt("SELECT COUNT(*) FROM vehicles"))
            assertEquals(1, conn.scalarInt("SELECT COUNT(*) FROM trips"))
            assertEquals("My car", conn.scalarString("SELECT name FROM vehicles"))
            assertEquals("12.5", conn.scalarString("SELECT avgKmPerL FROM trips WHERE id = 7"))
            val columns = conn.columnNames("catalogue_cache")
            assertEquals(setOf("cacheKey", "payload", "updatedAtMs"), columns.toSet())
            conn.createStatement().use { st ->
                st.executeUpdate("INSERT INTO catalogue_cache (cacheKey, payload, updatedAtMs) VALUES ('catalogue_json', '{}', 123)")
            }
            assertEquals("{}", conn.scalarString("SELECT payload FROM catalogue_cache WHERE cacheKey = 'catalogue_json'"))

            val schema5 = JSONObject(schemaFile(5).readText()).getJSONObject("database")
            assertEquals(5, schema5.getInt("version"))
            val entities5 = (0 until schema5.getJSONArray("entities").length())
                .map { schema5.getJSONArray("entities").getJSONObject(it) }
            assertTrue(entities5.any { it.getString("tableName") == "catalogue_cache" })
        }
    }

    @Test fun migrationV5ToV6AddsVerifiedLimitsAndPhotoWithoutTouchingExistingData() {
        Class.forName("org.sqlite.JDBC")
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            conn.createStatement().use { it.execute("PRAGMA foreign_keys = ON") }
            createSchema(conn, 5)
            conn.createStatement().use { st ->
                st.executeUpdate(
                    "INSERT INTO vehicles (id, name, profileId, displacementCc, cylinders, fuelBlend, " +
                        "volumetricEfficiency, calibrationFactor, fuelPricePerLitre, currencySymbol, gaugeMaxLph, " +
                        "coolantWarnC, coolantCriticalC, voltageLowV, voltageHighV, rpmHigh, createdAtMs, updatedAtMs, " +
                        "fuelKind, brand, model, modelYear, catalogueVehicleId, catalogueSource, catalogueProvenance, " +
                        "isCustom, displacementSource, catalogueDisplacementCc) VALUES (1, '2011 Hyundai i20', 'custom', 1197.0, 4, " +
                        "'E10', 0.82, 1.0, 95.0, '₹', 30.0, 100.0, 115.0, 12.2, 15.2, 5500.0, 1, 1, 'PETROL', 'Hyundai', " +
                        "'i20 (PB)', 2011, 'hyundai-i20-pb-2011-petrol-1197', 'VOLT bundled catalogue v1', 'THIRD_PARTY', " +
                        "0, 'CATALOGUE', 1197.0)"
                )
                st.executeUpdate("INSERT INTO app_state (id, activeVehicleId) VALUES (1, 1)")
                st.executeUpdate("INSERT INTO trips (id, startedAtMs, endedAtMs, durationSec, drivingSec, idleSec, " +
                    "unclassifiedSec, distanceKm, avgSpeedKph, maxSpeedKph, fuelUsedL, idleFuelL, avgKmPerL, estimatedCost, " +
                    "connectionInterruptions, fuelProvenance, fuelMethod, confidence, fuelValidFraction, dataQualityNote, " +
                    "createdAtMs, includedInTotals, vehicleId, tripStatus) VALUES (7, 1000, 2000, 10.0, 8.0, 1.0, 1.0, " +
                    "1.5, 20.0, 40.0, 0.12, 0.01, 12.5, 11.0, 0, 'CALCULATED', 'MAF', 'MEDIUM', 0.9, 'ok', 2000, 1, 1, 'COMPLETED')")
                st.executeUpdate("INSERT INTO refuels (id, timestampMs, litres, pricePerLitre, totalCost, odometerKm, " +
                    "station, notes, fullTank, createdAtMs, vehicleId) VALUES (3, 5000, 24.5, 106.5, 2609.25, 12345.0, " +
                    "'HP', 'full', 1, 6000, 1)")
                st.executeUpdate("INSERT INTO catalogue_cache (cacheKey, payload, updatedAtMs) VALUES ('catalogue_json', '{}', 123)")
            }
            conn.createStatement().use { st -> for (sql in VoltMigrations.V5_TO_V6) st.execute(sql) }
            assertEquals(1, conn.scalarInt("SELECT COUNT(*) FROM vehicles"))
            assertEquals(1, conn.scalarInt("SELECT COUNT(*) FROM trips"))
            assertEquals(1, conn.scalarInt("SELECT COUNT(*) FROM refuels"))
            assertEquals("{}", conn.scalarString("SELECT payload FROM catalogue_cache WHERE cacheKey = 'catalogue_json'"))
            assertEquals("2011 Hyundai i20", conn.scalarString("SELECT name FROM vehicles"))
            assertEquals("1197.0", conn.scalarString("SELECT displacementCc FROM vehicles"))
            assertEquals("12.5", conn.scalarString("SELECT avgKmPerL FROM trips WHERE id = 7"))
            assertEquals("24.5", conn.scalarString("SELECT litres FROM refuels WHERE id = 3"))

            val columns = conn.columnNames("vehicles")
            for (expected in listOf("verifiedRedlineRpm", "verifiedCoolantWarnC", "verifiedCoolantCriticalC", "localPhotoUri")) {
                assertTrue("$expected column missing", expected in columns)
            }
            for (nullable in listOf("verifiedRedlineRpm", "verifiedCoolantWarnC", "verifiedCoolantCriticalC", "localPhotoUri")) {
                assertTrue("$nullable should default to NULL", conn.scalarString("SELECT $nullable FROM vehicles WHERE id = 1") == null)
            }
            conn.createStatement().use { st ->
                st.executeUpdate(
                    "UPDATE vehicles SET verifiedRedlineRpm = 6500, verifiedCoolantWarnC = 105, " +
                        "verifiedCoolantCriticalC = 118, localPhotoUri = 'content://local/photo' WHERE id = 1"
                )
            }
            assertEquals(6500, conn.scalarInt("SELECT verifiedRedlineRpm FROM vehicles WHERE id = 1"))
            assertEquals(105, conn.scalarInt("SELECT verifiedCoolantWarnC FROM vehicles WHERE id = 1"))
            assertEquals(118, conn.scalarInt("SELECT verifiedCoolantCriticalC FROM vehicles WHERE id = 1"))
            assertEquals("content://local/photo", conn.scalarString("SELECT localPhotoUri FROM vehicles WHERE id = 1"))

            val schema6 = JSONObject(schemaFile(6).readText()).getJSONObject("database")
            assertEquals(6, schema6.getInt("version"))
            val vehicle6 = (0 until schema6.getJSONArray("entities").length())
                .map { schema6.getJSONArray("entities").getJSONObject(it) }
                .first { it.getString("tableName") == "vehicles" }
            assertTrue(vehicle6.getString("createSql").contains("`verifiedRedlineRpm`"))
            assertTrue(vehicle6.getString("createSql").contains("`localPhotoUri`"))
        }
    }
}
