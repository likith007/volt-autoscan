package com.volt.autoscan.inspection

import com.volt.autoscan.data.DtcRecordEntity
import com.volt.autoscan.fuel.HealthCalculator
import com.volt.autoscan.fuel.HealthInputs
import com.volt.autoscan.obd.Reliability
import com.volt.autoscan.obd.SensorRecord
import com.volt.autoscan.ui.SparklineBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InspectionAndSparklineTest {
    private fun sensors(working: Int): List<SensorRecord> =
        (0 until working).map { i ->
            SensorRecord(pid = 0x0C + i, name = "Sensor $i", unit = "u", status = Reliability.WORKING, advertised = true, lastValue = 1.0, successCount = 3)
        }

    @Test fun sparklineBufferPrunesDeduplicatesCapsAndIgnoresInvalidSamples() {
        val buffer = SparklineBuffer(windowMs = 60_000L, maxSamples = 3)
        buffer.add(1_000L, 10.0)
        buffer.add(2_000L, 20.0)
        // Duplicate timestamp replaces the previous value rather than doubling the sample.
        buffer.add(2_000L, 25.0)
        assertEquals(2, buffer.size)
        assertEquals(25.0, buffer.snapshot(2_000L).last().value, 0.0)
        // Out-of-order and non-finite samples are ignored.
        buffer.add(1_500L, 5.0)
        buffer.add(2_500L, Double.NaN)
        assertEquals(2, buffer.size)
        // Capacity cap keeps the newest samples.
        buffer.add(3_000L, 30.0)
        buffer.add(4_000L, 40.0)
        assertEquals(listOf(2_000L, 3_000L, 4_000L), buffer.snapshot(4_000L).map { it.timestampMs })
        // Older-than-window samples prune, boundary is retained.
        assertEquals(listOf(3_000L, 4_000L), buffer.snapshot(63_000L).map { it.timestampMs })
        buffer.clear()
        assertEquals(0, buffer.size)
        assertTrue(buffer.snapshot(63_000L).isEmpty())
    }

    @Test fun inspectionWithoutScanOrEvidenceNeverPassesDiagnosticsOrPhysicalItems() {
        val report = UsedCarInspection.build(
            health = null,
            latestScanAvailable = false,
            dtcRecords = emptyList(),
            sensors = sensors(2),
            fuelAvailable = false,
            fuelReason = "No reliable fuel input was available",
        )
        val scan = report.items.first { it.title == "Trouble-code scan" }
        assertEquals(InspectionStatus.NOT_VERIFIED, scan.status)
        assertTrue(scan.evidence.contains("No completed", ignoreCase = true))
        for (title in listOf("Engine & ignition evidence", "Fuel system & trims", "Cooling system", "Charging system")) {
            assertEquals(title, InspectionStatus.NOT_VERIFIED, report.items.first { it.title == title }.status)
        }
        val fuel = report.items.first { it.title == "Fuel calculation availability" }
        assertEquals(InspectionStatus.NOT_VERIFIED, fuel.status)
        assertTrue(fuel.evidence.contains("No reliable fuel input"))
        val physical = report.items.filter { it.advice.contains("lift") || it.advice.contains("tread", ignoreCase = true) || it.advice.contains("leaks", ignoreCase = true) || it.advice.contains("bushes", ignoreCase = true) || it.advice.contains("service records", ignoreCase = true) }
        assertTrue(physical.isNotEmpty())
        assertTrue(physical.all { it.status == InspectionStatus.NOT_VERIFIED })
        assertTrue(report.disclaimer.contains("not a mechanical inspection", ignoreCase = true))
    }

    @Test fun verifiedCleanEvidencePassesLiveCategoriesButPhysicalItemsStayNotVerified() {
        val health = HealthCalculator.assess(
            HealthInputs(
                engineRunning = true,
                dtcs = emptyList(),
                dtcScanAvailable = true,
                coolantC = 87.0,
                voltageV = 14.1,
                stftPercent = 2.0,
                ltftPercent = 3.0,
                rpmAvailable = true,
                speedAvailable = true,
                coolantSensorAdvertised = true,
                voltageSensorAdvertised = true,
                fuelDataAvailable = true,
                sensorsWorking = 8,
                sensorsUnreliable = 0,
                sensorsUnsupported = 2,
                sensorsNotTested = 0,
            )
        )
        assertTrue("health evidence should be sufficient", health.verified)
        val report = UsedCarInspection.build(
            health = health,
            latestScanAvailable = true,
            dtcRecords = emptyList(),
            sensors = sensors(8),
            fuelAvailable = true,
        )
        assertEquals(InspectionStatus.PASS, report.items.first { it.title == "Trouble-code scan" }.status)
        for (title in listOf("Engine & ignition evidence", "Fuel system & trims", "Cooling system", "Charging system", "Sensor validation", "Fuel calculation availability")) {
            val item = report.items.first { it.title == title }
            assertEquals("$title should pass: ${item.evidence}", InspectionStatus.PASS, item.status)
        }
        val physical = report.items.filter { it.title in setOf("Body, paint & accident history", "Tyre tread, age & brakes", "Oil leaks & fluids", "Suspension & steering", "Service history & odometer") }
        assertEquals(5, physical.size)
        assertTrue(physical.all { it.status == InspectionStatus.NOT_VERIFIED })
        assertTrue(report.passCount > 0 && report.notVerifiedCount == 5)
    }

    @Test fun unknownCodeIsAttentionWithUncertaintyNeverGuessedAsMinor() {
        val record = DtcRecordEntity(
            scanId = 1,
            timestampMs = 1234L,
            code = "P1A2B",
            description = "Unknown manufacturer-specific code",
            category = "Unknown",
            severity = "UNKNOWN",
            status = "Stored",
            known = false,
            likelyCauses = "Not in local catalogue",
            nextChecks = "Consult service data",
        )
        val report = UsedCarInspection.build(
            health = null,
            latestScanAvailable = true,
            dtcRecords = listOf(record),
            sensors = sensors(1),
            fuelAvailable = true,
        )
        val scan = report.items.first { it.title == "Trouble-code scan" }
        assertEquals(InspectionStatus.ATTENTION, scan.status)
        assertTrue(scan.advice.contains("not in the local catalogue", ignoreCase = true))
        assertTrue(scan.advice.contains("not guessed", ignoreCase = true))
        assertFalse(scan.advice.contains("Emissions/monitor codes only"))
    }
}
