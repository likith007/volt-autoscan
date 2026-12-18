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

    private fun createSchema1(connection: Connection) {
        val database = JSONObject(schemaFile(1).readText()).getJSONObject("database")
        assertEquals(1, database.getInt("version"))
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
}
