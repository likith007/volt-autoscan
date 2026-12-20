package com.volt.autoscan.data

import com.volt.autoscan.data.CustomPidEntity
import com.volt.autoscan.data.backup.BackupCodec
import com.volt.autoscan.data.backup.BackupDocument
import com.volt.autoscan.data.backup.BackupException
import com.volt.autoscan.data.backup.BackupPlanner
import com.volt.autoscan.data.backup.BackupScan
import com.volt.autoscan.data.backup.ExistingSnapshot
import com.volt.autoscan.data.report.CsvExporter
import com.volt.autoscan.data.report.PdfWriter
import com.volt.autoscan.data.report.ReportBuilder
import com.volt.autoscan.data.report.ReportData
import com.volt.autoscan.data.report.ReportFormat
import com.volt.autoscan.data.report.ReportPdf
import com.volt.autoscan.data.update.ReleaseJsonParser
import com.volt.autoscan.data.update.VersionCompare
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BackupCodecTest {
    private fun trip(id: Long = 7, start: Long = 1_000, end: Long = 61_000) = TripEntity(
        id = id, startedAtMs = start, endedAtMs = end, durationSec = 60.0, drivingSec = 45.0, idleSec = 15.0,
        unclassifiedSec = 0.0, distanceKm = 3.5, avgSpeedKph = 21.0, maxSpeedKph = 48.0, fuelUsedL = 0.31,
        idleFuelL = 0.05, avgKmPerL = 11.29, estimatedCost = 34.1, connectionInterruptions = 1,
        fuelProvenance = "CALCULATED", fuelMethod = "MAF", confidence = "MEDIUM", fuelValidFraction = 0.98,
        dataQualityNote = "98% valid fuel coverage", createdAtMs = end, includedInTotals = true,
    )

    private fun refuel(id: Long = 3, ts: Long = 5_000) = RefuelEntity(
        id = id, timestampMs = ts, litres = 24.5, pricePerLitre = 106.5, totalCost = 2609.25,
        odometerKm = 12345.0, station = "Highway, \"North\"", notes = "full tank\nline2", fullTank = true,
    )

    private fun scan(ts: Long = 9_000) = BackupScan(
        scan = DtcScanEntity(id = 11, timestampMs = ts, storedCount = 1, pendingCount = 0, permanentCount = 0, freezeFrameAvailable = true),
        records = listOf(
            DtcRecordEntity(id = 21, scanId = 11, timestampMs = ts, code = "P0300", description = "Random/multiple cylinder misfire detected", category = "Powertrain", severity = "HIGH", status = "Stored", known = true, likelyCauses = "Spark plugs; coils", nextChecks = "Inspect ignition", freezeFrame = "RPM 1820; Coolant 86 °C"),
            DtcRecordEntity(id = 22, scanId = 11, timestampMs = ts, code = "P1A2B", description = "Unknown manufacturer-defined code P1A2B (raw code preserved)", category = "Powertrain", severity = "UNKNOWN", status = "Stored", known = false),
        ),
    )

    private fun health(ts: Long = 10_000) = HealthSnapshotEntity(
        id = 5, timestampMs = ts, overall = 82, confidence = "HIGH", confidencePercent = 95, criticalCount = 0,
        summary = "No critical findings", categoriesJson = "[{\"area\":\"ENGINE\",\"score\":90}]", criticalJson = "[]",
    )

    private fun maintenance(ts: Long = 11_000, id: Long = 9) = MaintenanceItemEntity(
        id = id, title = "Engine oil & filter", detail = "5W-30, 3.6 L", dueAtMs = ts + 86_400_000, dueOdometerKm = 15_000.0,
        completed = false, createdAtMs = ts,
    )

    private fun alert(ts: Long = 12_000) = AlertEventEntity(
        id = 4, timestampMs = ts, key = "coolant_high", title = "Coolant temperature high", message = "112.0 °C", severity = "CRITICAL", acknowledged = false,
    )

    private fun document() = BackupDocument(
        exportedAtMs = 20_000, appVersion = "1.0.0", vehicleLabel = "2011 Hyundai i20 1.2 Kappa MPI",
        trips = listOf(trip(), trip(id = 8, start = 100_000, end = 200_000)),
        refuels = listOf(refuel()),
        scans = listOf(scan()),
        healthSnapshots = listOf(health()),
        maintenance = listOf(maintenance()),
        alertEvents = listOf(alert()),
        settings = mapOf("fuel_blend" to "E20", "rail_side" to "right", "theme" to "night"),
    )

    @Test fun roundTripPreservesEverythingAndRekeysIds() {
        val doc = document()
        val json = BackupCodec.encode(doc)
        assertTrue(json.contains("\"schemaVersion\": 2"))
        assertTrue(json.contains("\"format\": \"volt-autoscan-backup\""))
        val decoded = BackupCodec.decode(json)
        assertEquals(2, decoded.schemaVersion)
        assertEquals(20_000L, decoded.exportedAtMs)
        assertEquals("1.0.0", decoded.appVersion)
        assertEquals(doc.vehicleLabel, decoded.vehicleLabel)
        assertEquals(doc.trips.size, decoded.trips.size)
        assertEquals("COMPLETED", decoded.trips[0].tripStatus)
        // IDs are deliberately zeroed on decode so restore assigns fresh keys.
        assertTrue(decoded.trips.all { it.id == 0L })
        assertEquals(doc.trips[1].copy(id = 0), decoded.trips[1])
        assertEquals(doc.refuels.single().copy(id = 0), decoded.refuels.single())
        assertEquals(1, decoded.scans.size)
        val scan = decoded.scans.single()
        assertEquals(0L, scan.scan.id)
        assertEquals(listOf(0L, 0L), scan.records.map { it.id })
        assertEquals(listOf(0L, 0L), scan.records.map { it.scanId })
        assertEquals(listOf("P0300", "P1A2B"), scan.records.map { it.code })
        assertEquals(false, scan.records[1].known)
        assertEquals("Unknown manufacturer-defined code P1A2B (raw code preserved)", scan.records[1].description)
        assertEquals(doc.healthSnapshots.single().copy(id = 0), decoded.healthSnapshots.single())
        assertEquals(doc.maintenance.single().copy(id = 0), decoded.maintenance.single())
        assertEquals(doc.alertEvents.single().copy(id = 0), decoded.alertEvents.single())
        assertEquals(mapOf("fuel_blend" to "E20", "rail_side" to "right", "theme" to "night"), decoded.settings)
        // Re-encoding the decoded doc is stable and yields an identical document.
        assertEquals(decoded.exportedAtMs, BackupCodec.decode(BackupCodec.encode(decoded)).exportedAtMs)
    }

    @Test fun interruptedTripStatusRoundTripsAndLegacyTripsDefaultCompleted() {
        val interrupted = trip().copy(tripStatus = "INTERRUPTED", dataQualityNote = "recovered after interruption")
        val doc = BackupDocument(exportedAtMs = 1, trips = listOf(interrupted), settings = mapOf("tripStatus" to "ignored"))
        val decoded = BackupCodec.decode(BackupCodec.encode(doc))
        assertEquals("INTERRUPTED", decoded.trips.single().tripStatus)
        assertEquals("recovered after interruption", decoded.trips.single().dataQualityNote)
        assertEquals("COMPLETED", BackupCodec.decode(BackupCodec.encode(document())).trips[0].tripStatus)
        // Unknown status values are never trusted from a backup; they restore as COMPLETED.
        val weird = BackupCodec.encode(doc).replace("\"INTERRUPTED\"", "\"CORRUPTED\"")
        assertEquals("COMPLETED", BackupCodec.decode(weird).trips.single().tripStatus)
    }

    @Test fun nullFieldsRoundTripAsNull() {
        val doc = BackupDocument(
            exportedAtMs = 1, trips = listOf(trip().copy(avgKmPerL = null, avgSpeedKph = null)),
            refuels = listOf(refuel().copy(odometerKm = null, station = null, notes = null)),
            maintenance = listOf(maintenance().copy(dueAtMs = null, dueOdometerKm = null)),
        )
        val decoded = BackupCodec.decode(BackupCodec.encode(doc))
        assertNull(decoded.trips.single().avgKmPerL)
        assertNull(decoded.trips.single().avgSpeedKph)
        assertNull(decoded.refuels.single().odometerKm)
        assertNull(decoded.refuels.single().station)
        assertNull(decoded.maintenance.single().dueAtMs)
    }

    @Test fun rejectsBadFormatMissingVersionNewerVersionAndMalformedJson() {
        fun expectError(json: String, expectedFragment: String) {
            try {
                BackupCodec.decode(json)
                fail("Expected BackupException for: $json")
            } catch (e: BackupException) {
                assertTrue("Message was: ${e.message}", e.message!!.contains(expectedFragment, ignoreCase = true))
            }
        }
        expectError("{not json", "not valid JSON")
        expectError("""{"format":"something-else","schemaVersion":1}""", "not a VOLT AutoScan backup")
        expectError("""{"format":"volt-autoscan-backup"}""", "missing a valid schemaVersion")
        expectError("""{"format":"volt-autoscan-backup","schemaVersion":0}""", "missing a valid schemaVersion")
        expectError("""{"format":"volt-autoscan-backup","schemaVersion":3,"trips":[]}""", "newer than this app supports")
        expectError("""{"format":"volt-autoscan-backup","schemaVersion":1,"trips":[{"startedAtMs":5}]}""", "missing")
    }

    @Test fun rejectsInvalidTripOrRefuelValues() {
        val badTrip = """{"format":"volt-autoscan-backup","schemaVersion":1,"trips":[{"startedAtMs":100,"endedAtMs":50,"durationSec":1,"drivingSec":0,"idleSec":0,"unclassifiedSec":0,"distanceKm":1,"avgSpeedKph":null,"maxSpeedKph":10,"fuelUsedL":0,"idleFuelL":0,"avgKmPerL":null,"estimatedCost":0,"connectionInterruptions":0,"fuelProvenance":"CALCULATED","fuelMethod":"MAF","confidence":"LOW","fuelValidFraction":1,"dataQualityNote":"","createdAtMs":1}]}"""
        try { BackupCodec.decode(badTrip); fail() } catch (e: BackupException) { assertTrue(e.message!!.contains("invalid timestamps")) }

        val badRefuel = """{"format":"volt-autoscan-backup","schemaVersion":1,"refuels":[{"id":1,"timestampMs":1,"litres":-2,"pricePerLitre":1,"totalCost":1}]}"""
        try { BackupCodec.decode(badRefuel); fail() } catch (e: BackupException) { assertTrue(e.message!!.contains("invalid litres")) }

        val nonFinite = """{"format":"volt-autoscan-backup","schemaVersion":1,"trips":[{"startedAtMs":1,"endedAtMs":2,"durationSec":1,"drivingSec":0,"idleSec":0,"unclassifiedSec":0,"distanceKm":"NaN","avgSpeedKph":null,"maxSpeedKph":10,"fuelUsedL":0,"idleFuelL":0,"avgKmPerL":null,"estimatedCost":0,"connectionInterruptions":0,"fuelProvenance":"X","fuelMethod":"X","confidence":"X","fuelValidFraction":1,"dataQualityNote":"","createdAtMs":1}]}"""
        try { BackupCodec.decode(nonFinite); fail() } catch (e: BackupException) { assertTrue(e.message!!.contains("invalid value") || e.message!!.contains("finite")) }
    }

    @Test fun legacyV1BackupDecodesIntoImplicitVehicleAndMergesIntoActive() {
        val legacy = """{"format":"volt-autoscan-backup","schemaVersion":1,"exportedAtMs":5,"vehicleLabel":"old","trips":[${"{}"}]}"""
        // Replace malformed trip with a real serialized v1 trip (no vehicleId field, schema 1).
        val tripJson = org.json.JSONObject().put("startedAtMs", 1000).put("endedAtMs", 2000)
            .put("durationSec", 1.0).put("drivingSec", 1.0).put("idleSec", 0.0).put("unclassifiedSec", 0.0)
            .put("distanceKm", 0.1).put("avgSpeedKph", 10.0).put("maxSpeedKph", 20.0)
            .put("fuelUsedL", 0.01).put("idleFuelL", 0.0).put("avgKmPerL", 10.0).put("estimatedCost", 1.0)
            .put("connectionInterruptions", 0).put("fuelProvenance", "CALCULATED").put("fuelMethod", "MAF")
            .put("confidence", "LOW").put("fuelValidFraction", 1.0).put("dataQualityNote", "").put("createdAtMs", 2000)
        val v1 = """{"format":"volt-autoscan-backup","schemaVersion":1,"exportedAtMs":5,"vehicleLabel":"old","trips":[$tripJson]}"""
        val decoded = BackupCodec.decode(v1)
        assertEquals(1, decoded.schemaVersion)
        assertEquals(listOf(1L), decoded.trips.map { it.vehicleId })
        assertTrue(decoded.vehicles.isEmpty())
        val plan = BackupPlanner.plan(decoded, ExistingSnapshot(activeVehicleId = 9L))
        assertEquals(1, plan.preview.newTrips)
        assertEquals(9L, plan.trips.single().vehicleId)
        assertEquals(0, plan.preview.newVehicles)
    }

    @Test fun v2VehiclesRoundTripIsolatedAndPlannerPreservesIdentity() {
        val carA = VehicleEntity(id = 1, name = "Car A")
        val carB = VehicleEntity(id = 2, name = "Car B", fuelBlend = "E20", cylinders = 3, displacementCc = 998.0)
        val doc = BackupDocument(
            exportedAtMs = 30_000, appVersion = "2.0.0", vehicleLabel = "garage",
            vehicles = listOf(carA, carB),
            trips = listOf(trip(id = 1).copy(vehicleId = 1), trip(id = 2, start = 10_000, end = 20_000).copy(vehicleId = 2)),
            refuels = listOf(refuel(id = 1).copy(vehicleId = 2)),
            settings = mapOf("theme" to "NIGHT"),
        )
        val encoded = BackupCodec.encode(doc)
        val decoded = BackupCodec.decode(encoded)
        assertEquals(2, decoded.vehicles.size)
        assertEquals(listOf(1L, 2L), decoded.trips.map { it.vehicleId })
        assertEquals(2L, decoded.refuels.single().vehicleId)
        assertEquals("Car B", decoded.vehicles[1].name)
        // A mismatched row vehicle reference is rejected.
        val bad = org.json.JSONObject(encoded).put("refuels", org.json.JSONArray().put(org.json.JSONObject(encoded).getJSONArray("refuels").getJSONObject(0).put("vehicleId", 99)))
        try { BackupCodec.decode(bad.toString()); fail() } catch (e: BackupException) { assertTrue(e.message!!.contains("unknown vehicle") || e.message!!.contains("vehicle id 99")) }

        val carAExisting = carA.copy(id = 10)
        val otherExisting = VehicleEntity(id = 11, name = "Existing other")
        val existing = ExistingSnapshot(vehicles = listOf(carAExisting, otherExisting), activeVehicleId = 11)
        val plan = BackupPlanner.plan(decoded, existing)
        // Car A matches by identity -> data merges into vehicle 10; Car B is new -> negative placeholder.
        assertEquals(1, plan.preview.newVehicles)
        assertEquals(10L, plan.trips.first { it.startedAtMs == 1_000L }.vehicleId)
        assertEquals(-2L, plan.trips.first { it.startedAtMs == 10_000L }.vehicleId)
        assertEquals(listOf(-2L), plan.refuels.map { it.vehicleId })
        assertTrue(plan.newVehicles.single().vehicle.id == 0L)
    }

    @Test fun emptyDocumentIsValid() {
        val decoded = BackupCodec.decode(BackupCodec.encode(BackupDocument(exportedAtMs = 123)))
        assertEquals(123L, decoded.exportedAtMs)
        assertTrue(decoded.trips.isEmpty() && decoded.refuels.isEmpty() && decoded.scans.isEmpty())
        assertTrue(decoded.settings.isEmpty())
    }

    @Test fun plannerSkipsDuplicatesNeverDeletesAndPreviewsCounts() {
        val doc = document()
        val existing = ExistingSnapshot(
            trips = listOf(trip(id = 100)), // same content, different local ID
            refuels = emptyList(),
            scans = listOf(scan().scan.copy(id = 77)),
            healthSnapshots = listOf(health(ts = 999)), // different timestamp -> new
            maintenance = listOf(maintenance(id = 50)),
            alertEvents = emptyList(),
            settings = mapOf("fuel_blend" to "E10", "rail_side" to "right"),
        )
        val plan = BackupPlanner.plan(doc, existing)
        val p = plan.preview
        assertEquals(1, p.newTrips)
        assertEquals(1, p.newRefuels)
        assertEquals(0, p.newScans)
        assertEquals(0, p.newDtcRecords)
        assertEquals(1, p.newHealthSnapshots)
        assertEquals(0, p.newMaintenance)
        assertEquals(1, p.newAlertEvents)
        // fuel_blend changes, rail_side unchanged, theme is new.
        assertEquals(2, p.settingsChanges)
        assertEquals(mapOf("fuel_blend" to "E20", "theme" to "night"), plan.settingsUpdates)
        // 1 trip + 1 scan + 1 maintenance = 3 duplicates; the new health row has a different key.
        assertEquals(3, p.duplicatesSkipped)
        assertEquals(4, p.newTotalRows)
        assertTrue(p.hasChanges)
        assertTrue(plan.trips.all { it.id == 0L })
        assertTrue(plan.refuels.all { it.id == 0L })
        assertTrue(plan.healthSnapshots.all { it.id == 0L })
        assertTrue(plan.alertEvents.all { it.id == 0L })
    }

    @Test fun plannerHandlesDuplicatesWithinTheSameFile() {
        val doc = BackupDocument(
            exportedAtMs = 1,
            trips = listOf(trip(start = 10, end = 20), trip(start = 10, end = 20)),
            refuels = listOf(refuel(ts = 5), refuel(ts = 5)),
        )
        val plan = BackupPlanner.plan(doc, ExistingSnapshot())
        assertEquals(1, plan.preview.newTrips)
        assertEquals(1, plan.preview.newRefuels)
        assertEquals(2, plan.preview.duplicatesSkipped)
        // Identical document imported a second time adds nothing.
        val second = BackupPlanner.plan(doc, ExistingSnapshot(trips = plan.trips, refuels = plan.refuels))
        assertFalse(second.preview.hasChanges)
        assertEquals(0, second.preview.newTrips)
    }

    @Test fun scanChildRecordsAreReparentedAndReindexed() {
        val plan = BackupPlanner.plan(document(), ExistingSnapshot())
        assertEquals(1, plan.scans.size)
        assertEquals(0L, plan.scans[0].scan.id)
        assertEquals(listOf(0L, 0L), plan.scans[0].records.map { it.scanId })
        assertEquals(2, plan.preview.newDtcRecords)
        assertEquals(3, plan.preview.settingsChanges) // all three settings keys are new
    }

    @Test fun newScanWithDifferentTimestampIsNew() {
        val existing = ExistingSnapshot(scans = listOf(scan(ts = 8_000).scan))
        val plan = BackupPlanner.plan(document(), existing)
        assertEquals(1, plan.preview.newScans)
        assertEquals(0, plan.preview.duplicatesSkipped)
    }

    @Test fun v2BackupRestoreOnlyUpdatesGlobalSettingsAndNeverRewritesExistingProfiles() {
        val existingVehicle = VehicleEntity(
            id = 5, name = "My i20", profileId = "hyundai-i20-pb-2011-1.2-kappa-mpi",
            displacementCc = 1197.0, cylinders = 4, fuelBlend = "E10",
            volumetricEfficiency = 0.82, calibrationFactor = 1.0, fuelPricePerLitre = 50.0,
            currencySymbol = "₹", createdAtMs = 10, updatedAtMs = 20,
        )
        val backupVehicle = existingVehicle.copy(
            id = 1, volumetricEfficiency = 0.99, calibrationFactor = 1.30,
            fuelPricePerLitre = 99.0, currencySymbol = "$", gaugeMaxLph = 50.0,
            coolantWarnC = 110.0, coolantCriticalC = 130.0, voltageLowV = 11.0, voltageHighV = 16.0,
            rpmHigh = 7000.0,
        )
        val doc = BackupDocument(
            exportedAtMs = 30, appVersion = "2.0.0", vehicleLabel = "My i20",
            vehicles = listOf(backupVehicle),
            settings = mapOf(
                "theme" to "DAY",
                "rail_side" to "LEFT",
                "fuel_blend" to "E20",
                "vehicle_name" to "Renamed by restore",
                "gauge_max_lph" to "80.0",
                "alert_rpm_high" to "12000.0",
            ),
        )
        val existing = ExistingSnapshot(
            vehicles = listOf(existingVehicle),
            activeVehicleId = existingVehicle.id,
            settings = mapOf("theme" to "DAY", "rail_side" to "RIGHT"),
        )
        val plan = BackupPlanner.plan(doc, existing)
        assertFalse(plan.legacyBackup)
        assertEquals(0, plan.preview.newVehicles)
        assertEquals(0, plan.preview.newTrips)
        assertEquals(1, plan.preview.settingsChanges)
        assertTrue(plan.preview.hasChanges)
        assertEquals(mapOf("rail_side" to "LEFT"), plan.settingsUpdates)
        assertTrue(plan.newVehicles.isEmpty())
    }

    @Test fun v2BackupWithSameVehiclesRowsAndGlobalSettingsReportsNoChanges() {
        val vehicle = VehicleEntity(id = 1, name = "My car", createdAtMs = 1, updatedAtMs = 2)
        val doc = BackupDocument(
            exportedAtMs = 5, vehicles = listOf(vehicle),
            settings = mapOf("theme" to "NIGHT", "rail_side" to "RIGHT"),
        )
        val existing = ExistingSnapshot(
            vehicles = listOf(vehicle.copy(id = 9)),
            activeVehicleId = 9,
            settings = doc.settings,
        )
        val plan = BackupPlanner.plan(doc, existing)
        assertFalse(plan.legacyBackup)
        assertEquals(0, plan.preview.newVehicles)
        assertEquals(0, plan.preview.settingsChanges)
        assertTrue(plan.settingsUpdates.isEmpty())
        assertFalse(plan.preview.hasChanges)
    }

    @Test fun v3IdentityAndCustomPidExtensionsRoundTripInsideV2Envelope() {
        val vehicle = VehicleEntity(
            id = 1, name = "2011 Hyundai i20 PB 1.2 Kappa MPI", fuelKind = "PETROL",
            brand = "Hyundai", model = "i20 (PB)", modelYear = 2011,
            catalogueVehicleId = "hyundai-i20-pb-2011-petrol-1197",
            catalogueSource = "VOLT bundled catalogue v1", catalogueProvenance = "THIRD_PARTY",
            isCustom = false, displacementSource = "CATALOGUE", catalogueDisplacementCc = 1197.0,
        )
        val pid = CustomPidEntity(
            id = 9, vehicleId = 1, name = "Engine oil temp", mode = 22, pid = "F190",
            formula = "A-40", unit = "°C", enabled = true, provenance = "VERIFIED",
            notes = "Confirmed on 2011 i20 PB only", createdAtMs = 100, updatedAtMs = 200,
        )
        val doc = BackupDocument(
            exportedAtMs = 40, appVersion = "2.1.0", vehicleLabel = "garage",
            vehicles = listOf(vehicle), customPids = listOf(pid),
            settings = mapOf("theme" to "NIGHT"),
        )
        val json = BackupCodec.encode(doc)
        assertTrue(json.contains("\"schemaVersion\": 2"))
        assertTrue(json.contains("\"fuelKind\": \"PETROL\""))
        assertTrue(json.contains("customPids"))
        val decoded = BackupCodec.decode(json)
        assertEquals(2, decoded.schemaVersion)
        assertEquals("PETROL", decoded.vehicles.single().fuelKind)
        assertEquals("hyundai-i20-pb-2011-petrol-1197", decoded.vehicles.single().catalogueVehicleId)
        assertEquals("THIRD_PARTY", decoded.vehicles.single().catalogueProvenance)
        assertEquals(1197.0, decoded.vehicles.single().catalogueDisplacementCc, 0.0)
        assertEquals(pid.copy(id = 0), decoded.customPids.single())

        // Legacy v2 file without the optional extensions decodes to honest defaults.
        val legacyV2 = org.json.JSONObject(json).apply { remove("customPids") }.let { root ->
            root.getJSONArray("vehicles").getJSONObject(0).apply {
                remove("fuelKind"); remove("brand"); remove("catalogueProvenance"); remove("catalogueDisplacementCc")
            }
            root.toString()
        }
        val old = BackupCodec.decode(legacyV2)
        assertTrue(old.customPids.isEmpty())
        assertEquals("PETROL", old.vehicles.single().fuelKind)
        assertEquals("USER_ENTERED", old.vehicles.single().catalogueProvenance)
        assertEquals(0.0, old.vehicles.single().catalogueDisplacementCc, 0.0)

        val plan = BackupPlanner.plan(decoded, ExistingSnapshot(vehicles = listOf(vehicle.copy(id = 7)), activeVehicleId = 7))
        assertEquals(1, plan.preview.newCustomPids)
        assertEquals(7L, plan.customPids.single().vehicleId)
        assertEquals(0L, plan.customPids.single().id)

        val badMode = org.json.JSONObject(json).getJSONArray("customPids").getJSONObject(0).put("mode", 3).let {
            org.json.JSONObject(json).put("customPids", org.json.JSONArray().put(it)).toString()
        }
        try {
            BackupCodec.decode(badMode)
            fail("Expected unsupported Mode 3 to be rejected")
        } catch (e: BackupException) {
            assertTrue(e.message!!.contains("only 21/22"))
        }
    }

    @Test fun v1BackupIsLegacyAndAppliesFullVehicleSettingsToActiveVehicle() {
        val doc = BackupDocument(
            schemaVersion = 1, exportedAtMs = 7,
            trips = listOf(trip(id = 1).copy(vehicleId = 1)),
            settings = mapOf(
                "theme" to "DAY",
                "fuel_blend" to "E10", // already matches, must not be counted
                "vehicle_name" to "Legacy i20",
                "gauge_max_lph" to "45.0",
            ),
        )
        val existing = ExistingSnapshot(
            vehicles = listOf(VehicleEntity(id = 12, name = "Current car")),
            activeVehicleId = 12,
            settings = mapOf("theme" to "NIGHT", "fuel_blend" to "E10"),
        )
        val plan = BackupPlanner.plan(doc, existing)
        assertTrue(plan.legacyBackup)
        assertEquals(12L, plan.trips.single().vehicleId)
        assertEquals(1, plan.preview.newTrips)
        assertEquals(
            mapOf("theme" to "DAY", "vehicle_name" to "Legacy i20", "gauge_max_lph" to "45.0"),
            plan.settingsUpdates,
        )
        assertEquals(3, plan.preview.settingsChanges)
        assertTrue(plan.preview.hasChanges)
    }
}

class ReportExporterTest {
    private fun sampleData(): ReportData {
        val scan = DtcScanWithRecords(
            scan = DtcScanEntity(id = 1, timestampMs = 1_700_000_000_000, storedCount = 1, pendingCount = 0, permanentCount = 0, freezeFrameAvailable = true),
            records = listOf(
                DtcRecordEntity(id = 1, scanId = 1, timestampMs = 1_700_000_000_000, code = "P0171", description = "System too lean (bank 1), \"lean\"", category = "Fuel", severity = "MEDIUM", status = "Stored", known = true, likelyCauses = "Vacuum leak, MAF", nextChecks = "Smoke test", freezeFrame = "RPM 880"),
                DtcRecordEntity(id = 2, scanId = 1, timestampMs = 1_700_000_000_000, code = "P1A2B", description = "Unknown code P1A2B (raw preserved)", category = "Powertrain", severity = "UNKNOWN", status = "Stored", known = false),
            ),
        )
        val clearScan = DtcScanWithRecords(
            scan = DtcScanEntity(id = 2, timestampMs = 1_700_000_100_000, storedCount = 0, pendingCount = 0, permanentCount = 0, warnings = "Mode 0A: unsupported", clearEvent = true),
            records = emptyList(),
        )
        return ReportBuilder.build(
            generatedAtMs = 1_700_000_200_000,
            vehicleLabel = "2011 Hyundai i20 1.2 Kappa MPI (petrol, E20)",
            appVersion = "1.0.0",
            trips = listOf(
                TripEntity(
                    id = 1, startedAtMs = 1_699_999_000_000, endedAtMs = 1_699_999_600_000, durationSec = 600.0,
                    drivingSec = 420.0, idleSec = 180.0, unclassifiedSec = 0.0, distanceKm = 8.42, avgSpeedKph = 25.3,
                    maxSpeedKph = 54.0, fuelUsedL = 0.71, idleFuelL = 0.09, avgKmPerL = 11.86, estimatedCost = 78.1,
                    connectionInterruptions = 1, fuelProvenance = "CALCULATED", fuelMethod = "MAF", confidence = "MEDIUM",
                    fuelValidFraction = 0.97, dataQualityNote = "97% of trip time had usable fuel data", includedInTotals = true,
                ),
                TripEntity(
                    id = 2, startedAtMs = 1_699_990_000_000, endedAtMs = 1_699_990_500_000, durationSec = 500.0,
                    drivingSec = 400.0, idleSec = 100.0, unclassifiedSec = 0.0, distanceKm = 5.0, avgSpeedKph = null,
                    maxSpeedKph = 40.0, fuelUsedL = 0.4, idleFuelL = 0.05, avgKmPerL = null, estimatedCost = 44.0,
                    connectionInterruptions = 0, fuelProvenance = "ESTIMATED", fuelMethod = "SPEED_DENSITY", confidence = "LOW",
                    fuelValidFraction = 1.0, dataQualityNote = "ok", includedInTotals = false,
                ),
            ),
            refuels = listOf(
                RefuelEntity(id = 1, timestampMs = 1_700_000_050_000, litres = 25.0, pricePerLitre = 106.0, totalCost = 2650.0, odometerKm = 12345.0, station = "HP, Highway", notes = "full\nservice", fullTank = true),
            ),
            scans = listOf(clearScan, scan),
            health = listOf(
                HealthSnapshotEntity(id = 1, timestampMs = 1_699_999_500_000, overall = 88, confidence = "MEDIUM", confidencePercent = 78, criticalCount = 0, summary = "No critical faults; one lean code", categoriesJson = "[]"),
                HealthSnapshotEntity(id = 2, timestampMs = 1_699_999_900_000, overall = 86, confidence = "MEDIUM", confidencePercent = 80, criticalCount = 0, summary = "Latest summary", categoriesJson = "[]"),
            ),
            maintenance = listOf(
                MaintenanceItemEntity(id = 1, title = "Engine oil & filter", detail = "5W-30", dueAtMs = 1_700_100_000_000, dueOdometerKm = 15000.0, createdAtMs = 1_699_000_000_000),
                MaintenanceItemEntity(id = 2, title = "Air filter", completed = true, completedAtMs = 1_699_500_000_000, createdAtMs = 1_699_000_000_000),
            ),
        )
    }

    @Test fun reportDataComputesTotalsSeparatelyFromConsumedFuelAndRespectsTotalsReset() {
        val d = sampleData()
        assertEquals(2, d.totalTrips)
        assertEquals(13.42, d.totalDistanceKm, 1e-9)
        assertEquals(1.11, d.totalFuelUsedL, 1e-9)
        assertEquals(25.0, d.refuelTotalLitres, 1e-9) // refuels never added into consumed fuel
        assertEquals(2, d.totalDtcRecords)
        // Reset totals excludes the second trip (includedInTotals=false) but History keeps both.
        assertEquals(1, d.includedTrips.size)
        assertEquals(8.42, d.totalsDistanceKm, 1e-9)
        assertEquals(0.71, d.totalsFuelUsedL, 1e-9)
        assertEquals(78.1, d.totalsFuelCost, 1e-9)
        // Latest health is by timestamp, not list order.
        assertEquals("Latest summary", d.latestHealth!!.summary)
    }

    @Test fun csvHasAllSectionsRfc4180EscapingAndCrlf() {
        val csv = CsvExporter.export(sampleData())
        assertTrue(csv.contains("VOLT AutoScan Report\r\n"))
        listOf("[SUMMARY]", "[TRIPS]", "[REFUELS]", "[DTC_RECORDS]", "[HEALTH_SNAPSHOTS]", "[MAINTENANCE]").forEach {
            assertTrue("Missing section $it", csv.contains("$it\r\n"))
        }
        // Fields containing commas/quotes/newlines are quoted and quotes doubled.
        assertTrue(csv.contains("\"System too lean (bank 1), \"\"lean\"\"\""))
        assertTrue(csv.contains("\"HP, Highway\""))
        assertTrue(csv.contains("\"full\nservice\""))
        assertTrue(csv.contains("P1A2B"))
        assertTrue(csv.contains("no (totals reset)"))
        assertTrue(csv.contains("Mode 04 clear event"))
        assertTrue(csv.contains("No codes returned; Mode 0A: unsupported"))
        // Every physical record line (outside quoted newlines) ends with CRLF.
        assertTrue(csv.endsWith("\r\n"))
        assertEquals("\"a\"\"b\"", CsvExporter.escape("a\"b"))
        assertEquals("\"a,b\"", CsvExporter.escape("a,b"))
        assertEquals("plain", CsvExporter.escape("plain"))
        assertEquals("\"line1\nline2\"", CsvExporter.escape("line1\nline2"))
    }

    @Test fun reportFormatIsDeterministicUtc() {
        assertEquals("2023-11-14 22:13 UTC", ReportFormat.timestamp(1_700_000_000_000))
        assertEquals("2023-11-14 22:13:20 UTC", ReportFormat.timestamp(1_700_000_000_000, withSeconds = true))
        assertEquals("--", ReportFormat.num(null))
        assertEquals("--", ReportFormat.num(Double.NaN))
        assertEquals("12.35", ReportFormat.num(12.345, 2))
        assertEquals("12.35", ReportFormat.num(12.345, 2)) // Locale.US decimal point even on other locales
    }

    @Test fun pdfWriterProducesValidHeaderXrefAndEofWithEscapedStrings() {
        val bytes = PdfWriter.build("Test (report) \\ title", listOf(PdfWriter.Page(listOf("Hello (world) \\ ₹ 20 °C", "line two"))))
        val text = String(bytes, Charsets.ISO_8859_1)
        assertTrue(text.startsWith("%PDF-1.4\n"))
        assertTrue(text.trimEnd().endsWith("%%EOF"))
        assertTrue(text.contains("/Type /Catalog"))
        assertTrue(text.contains("/Type /Pages /Kids [7 0 R] /Count 1"))
        assertTrue(text.contains("/BaseFont /Helvetica-Bold"))
        assertTrue(text.contains("Hello \\(world\\) \\\\ Rs. 20  degC"))
        assertTrue(text.contains("startxref"))
        // xref offset must point exactly at the "xref" keyword.
        val startxref = text.substringAfter("startxref\n").substringBefore("\n").trim().toInt()
        assertEquals("xref", text.substring(startxref, startxref + 4))
        // Verify each in-use xref entry points to "<id> 0 obj".
        val xref = text.substring(startxref).lines()
        for (id in 1..8) {
            val entry = xref[2 + id]
            val off = entry.substring(0, 10).toInt()
            assertTrue("Object $id xref offset $off invalid", text.startsWith("$id 0 obj", off))
        }
    }

    @Test fun pdfReportPaginatesAndContainsKeyData() {
        val data = sampleData()
        val lines = ReportPdf.buildLines(data)
        assertTrue(lines.any { it.contains("Latest health score: 86/100") })
        assertTrue(lines.any { it.contains("separate from fuel consumed by trips") })
        assertTrue(lines.any { it.contains("P1A2B") && it.contains("unknown code") })
        assertTrue(lines.any { it.contains("[excluded from totals]") })
        assertTrue(lines.any { it.contains("CLEAR EVENT (Mode 04)") })
        assertTrue(lines.any { it.contains("Adapter warnings: Mode 0A: unsupported") })
        val pdf = ReportPdf.export(data)
        val text = String(pdf, Charsets.ISO_8859_1)
        assertTrue(text.startsWith("%PDF-1.4\n"))
        assertTrue(text.contains("/Count 1"))
        assertTrue(text.contains("VOLT AutoScan Vehicle Report"))
        // Recovered trips are visibly flagged in the report.
        val interrupted = data.copy(trips = listOf(data.trips.first().copy(tripStatus = "INTERRUPTED")))
        assertTrue(ReportPdf.buildLines(interrupted).any { it.contains("[INTERRUPTED]") })

        // Force pagination with many maintenance items.
        val many = data.copy(maintenance = (1..150).map { MaintenanceItemEntity(id = it.toLong(), title = "Item $it", createdAtMs = it.toLong()) })
        val pages = ReportPdf.buildLines(many).chunked(68).size
        assertTrue(pages >= 3)
        val big = ReportPdf.export(many)
        val bigText = String(big, Charsets.ISO_8859_1)
        assertTrue(bigText.contains("/Count $pages"))
        assertTrue(bigText.contains("Page $pages of $pages"))
        // xref sanity for multi-page document.
        val startxref = bigText.substringAfter("startxref\n").substringBefore("\n").trim().toInt()
        assertEquals("xref", bigText.substring(startxref, startxref + 4))
        assertTrue(bigText.substringAfter("trailer").contains("/Size ${6 + pages * 2 + 1}"))
    }

    @Test fun emptyReportStillGeneratesCsvAndSinglePagePdf() {
        val data = ReportBuilder.build(1_700_000_000_000, "", "1.0.0", emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        assertEquals("Vehicle not configured", data.vehicleLabel)
        val csv = CsvExporter.export(data)
        assertTrue(csv.contains("(no trips recorded)"))
        assertTrue(csv.contains("(no DTC scans recorded)"))
        val pdf = ReportPdf.export(data)
        assertNotNull(pdf)
        assertTrue(String(pdf, Charsets.ISO_8859_1).contains("/Count 1"))
    }
}

class UpdateCheckerTest {
    @Test fun versionComparisonHandlesPrefixesLengthsAndPrerelease() {
        assertEquals(listOf(1, 2, 3), VersionCompare.parse("v1.2.3"))
        assertEquals(listOf(1, 2, 3), VersionCompare.parse("1.2.3-beta+5"))
        assertTrue(VersionCompare.isNewer("1.0.1", "1.0.0"))
        assertTrue(VersionCompare.isNewer("1.1", "1.0.9"))
        assertTrue(VersionCompare.isNewer("v2.0.0", "1.9.9"))
        assertTrue(VersionCompare.isNewer("1.0.0.1", "1.0.0"))
        assertFalse(VersionCompare.isNewer("1.0.0", "1.0.0"))
        assertFalse(VersionCompare.isNewer("1.0.0", "1.0.1"))
        assertFalse(VersionCompare.isNewer("0.9.9", "1.0.0"))
        assertFalse(VersionCompare.isNewer("1.0.0-beta", "1.0.0"))
        assertTrue(VersionCompare.isNewer("1.0.0", "1.0.0-beta"))
        assertEquals(0, VersionCompare.compare("v1.2.0", "1.2"))
        assertFalse(VersionCompare.isSupportedReleaseTag("nightly"))
        assertFalse(VersionCompare.isSupportedReleaseTag("0.0.0"))
        assertTrue(VersionCompare.isSupportedReleaseTag("v1.0.0"))
    }

    @Test fun releaseParserSelectsReleaseApkAndRejectsDraftsPrereleases() {
        val json = """
            {"tag_name":"v1.2.0","draft":false,"prerelease":false,
             "html_url":"https://github.com/likith007/volt-autoscan/releases/tag/v1.2.0",
             "published_at":"2026-12-01T10:00:00Z","body":"Fixes and improvements",
             "assets":[
               {"name":"app-debug.apk","browser_download_url":"https://example.com/app-debug.apk"},
               {"name":"volt-autoscan-1.2.0-release.apk","browser_download_url":"https://example.com/volt-autoscan-1.2.0-release.apk"},
               {"name":"volt-autoscan-1.2.0-release.apk.sha256","browser_download_url":"https://example.com/sha"}
             ]}
        """.trimIndent()
        val info = ReleaseJsonParser.parse(json)
        assertNotNull(info)
        assertEquals("1.2.0", info!!.latestVersion)
        assertEquals("https://example.com/volt-autoscan-1.2.0-release.apk", info.apkAssetUrl)
        assertEquals("Fixes and improvements", info.releaseNotes)
        assertEquals("https://github.com/likith007/volt-autoscan/releases/tag/v1.2.0", info.releaseUrl)
        assertTrue(info.isNewerThan("1.1.9"))
        assertFalse(info.isNewerThan("1.2.0"))

        assertNull(ReleaseJsonParser.parse(json.replace("\"draft\":false", "\"draft\":true")))
        assertNull(ReleaseJsonParser.parse(json.replace("\"prerelease\":false", "\"prerelease\":true")))
        assertNull(ReleaseJsonParser.parse("{}"))
        assertNull(ReleaseJsonParser.parse("not json"))
        // Falls back to any non-debug APK when no release-named asset exists.
        val plain = json.replace("volt-autoscan-1.2.0-release.apk", "app-release.apk")
        assertEquals("https://example.com/app-release.apk", ReleaseJsonParser.parse(plain)!!.apkAssetUrl)
        // Only debug APKs -> no APK download link, but release notes still shown.
        val debugOnly = """{"tag_name":"v2.0.0","draft":false,"prerelease":false,"assets":[{"name":"app-debug.apk","browser_download_url":"https://x/debug.apk"}]}"""
        val debugInfo = ReleaseJsonParser.parse(debugOnly)!!
        assertNull(debugInfo.apkAssetUrl)
        assertTrue(debugInfo.isNewerThan("1.0.0"))
    }
}
