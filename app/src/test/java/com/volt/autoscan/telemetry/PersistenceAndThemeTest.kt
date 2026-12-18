package com.volt.autoscan

import com.volt.autoscan.fuel.CompletedTrip
import com.volt.autoscan.fuel.Confidence
import com.volt.autoscan.fuel.FuelMethod
import com.volt.autoscan.fuel.FuelProvenance
import com.volt.autoscan.fuel.HealthArea
import com.volt.autoscan.fuel.HealthAssessment
import com.volt.autoscan.fuel.HealthCategory
import com.volt.autoscan.fuel.TripState
import com.volt.autoscan.telemetry.HealthSnapshots
import com.volt.autoscan.telemetry.TripPersistence
import com.volt.autoscan.telemetry.TripPersistence.toEntity
import com.volt.autoscan.telemetry.TripPersistence.toTripState
import com.volt.autoscan.theme.VoltPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PersistenceAndThemeTest {

    @Test fun activeTripRoundTripPreservesAccumulators() {
        val state = TripState(
            startedAtMs = 1_000_000L, updatedAtMs = 1_600_000L,
            drivingSec = 420.5, idleSec = 90.25, unclassifiedSec = 5.0,
            distanceKm = 7.123, fuelUsedL = 0.678, idleFuelL = 0.071, maxSpeedKph = 63.5,
            estimatedCost = 71.43, interruptions = 2, validFuelSec = 500.0,
            ecuSec = 300.0, mafSec = 100.0, sdSec = 110.0, unavailableSec = 15.75,
            ecuMethodSec = 300.0, mafMethodSec = 210.0, sdMethodSec = 0.0,
        )
        val entity = with(TripPersistence) { state.toEntity() }
        assertEquals(1L, entity.vehicleId)
        val defaultVehicle = with(TripPersistence) { state.toEntity(7L) }
        assertEquals(7L, defaultVehicle.vehicleId)
        val back = with(TripPersistence) { entity.toTripState() }
        assertEquals(state, back)
    }

    @Test fun completedTripMapsToEntityWithTotalsIncluded() {
        val completed = CompletedTrip(
            startedAtMs = 10_000L, endedAtMs = 610_000L, durationSec = 600.0,
            drivingSec = 480.0, idleSec = 100.0, unclassifiedSec = 20.0, distanceKm = 8.4,
            avgSpeedKph = 34.5, maxSpeedKph = 72.0, fuelUsedL = 0.62, idleFuelL = 0.06,
            avgKmPerL = 13.5, estimatedCost = 65.0, connectionInterruptions = 1,
            fuelProvenance = FuelProvenance.CALCULATED, fuelMethod = FuelMethod.MAF,
            confidence = Confidence.HIGH, fuelValidFraction = 0.96,
            dataQualityNote = "Fuel derived from MAF; one brief reconnect.",
        )
        val now = 700_000L
        val entity = with(TripPersistence) { completed.toEntity(now) }
        assertEquals(0L, entity.id)
        assertEquals(10_000L, entity.startedAtMs)
        assertEquals(610_000L, entity.endedAtMs)
        assertEquals("CALCULATED", entity.fuelProvenance)
        assertEquals("MAF", entity.fuelMethod)
        assertEquals("HIGH", entity.confidence)
        assertEquals(1, entity.connectionInterruptions)
        assertEquals(now, entity.createdAtMs)
        assertTrue(entity.includedInTotals)
        assertEquals(0.62, entity.fuelUsedL, 0.0)
        assertEquals(600, entity.durationSec.toInt())
    }

    @Test fun healthSnapshotJsonContainsAllCategoriesAndEscapesCriticalFaults() {
        val assessment = HealthAssessment(
            overall = 62,
            confidence = Confidence.MEDIUM,
            confidencePercent = 58,
            categories = listOf(
                HealthCategory(HealthArea.ENGINE, 80, 25, listOf("RPM and load look normal"), emptyList()),
                HealthCategory(HealthArea.FUEL_SYSTEM, 55, 20, listOf("Trim \"bank 1\" elevated"), listOf("O2 sensor")),
                HealthCategory(HealthArea.COOLING, 90, 15, listOf("Coolant in range"), emptyList()),
                HealthCategory(HealthArea.CHARGING, 85, 15, listOf("Voltage healthy"), emptyList()),
                HealthCategory(HealthArea.SENSOR_RELIABILITY, 70, 25, listOf("1 unreliable sensor"), emptyList()),
            ),
            criticalFaults = listOf("P0117 — Engine coolant temperature circuit low \"input\""),
            missingInformation = listOf("Freeze frame for stored codes"),
            notes = listOf("Optional PID 5E not supported by ECU"),
        )
        val categoriesJson = HealthSnapshots.categoriesJson(assessment)
        assertTrue(categoriesJson.startsWith("["))
        assertTrue(categoriesJson.endsWith("]"))
        assertEquals(5, Regex("\"area\":").findAll(categoriesJson).count())
        assertTrue(categoriesJson.contains("{\"area\":\"FUEL_SYSTEM\",\"label\":\"Fuel system\",\"score\":55,\"weight\":20,"))
        assertTrue(categoriesJson.contains("\"factors\":[\"Trim \\\"bank 1\\\" elevated\"],\"missing\":[\"O2 sensor\"]"))
        assertTrue(categoriesJson.contains("\"label\":\"Sensor reliability\",\"score\":70"))

        val criticalJson = HealthSnapshots.criticalJson(assessment)
        assertEquals("[\"P0117 — Engine coolant temperature circuit low \\\"input\\\"\"]", criticalJson)

        val entity = HealthSnapshots.from(assessment, 5_000L)
        assertEquals(62, entity.overall)
        assertEquals("MEDIUM", entity.confidence)
        assertEquals(58, entity.confidencePercent)
        assertEquals(1, entity.criticalCount)
        assertEquals(5_000L, entity.timestampMs)
        assertEquals(categoriesJson, entity.categoriesJson)
        assertEquals(criticalJson, entity.criticalJson)
        assertTrue(entity.summary.contains("1 critical"))
        assertTrue(entity.summary.contains("information gap"))
        assertTrue(assessment.disclaimer.contains("not a certified mechanical inspection"))
    }

    @Test fun emptyCriticalListSerializesAsEmptyJsonArray() {
        val assessment = HealthAssessment(
            overall = 100, confidence = Confidence.NONE, confidencePercent = 0,
            categories = emptyList(), criticalFaults = emptyList(), missingInformation = emptyList(), notes = emptyList(),
        )
        assertEquals("[]", HealthSnapshots.criticalJson(assessment))
        assertEquals("[]", HealthSnapshots.categoriesJson(assessment))
        assertTrue(HealthSnapshots.summary(assessment).contains("overall condition looks good"))
    }

    @Test fun stealthPaletteBlendsTowardNightBackgroundAt35Percent() {
        val night = VoltPalette.Night
        val stealth = VoltPalette.StealthDimmed
        assertEquals(night.background, stealth.background)
        assertTrue(stealth.stealthDimmed)
        assertFalse(stealth.isLight)
        assertEquals("STEALTH", stealth.name)
        // Surfaces fade 35% toward the night background; text is raised to keep AA contrast.
        val nightSurfaceDelta = ((night.surface ushr 16) and 0xFF) - ((night.background ushr 16) and 0xFF)
        val stealthSurfaceDelta = ((stealth.surface ushr 16) and 0xFF) - ((stealth.background ushr 16) and 0xFF)
        assertTrue(stealthSurfaceDelta < nightSurfaceDelta)
        val dimText = stealth.textPrimary
        for (surface in intArrayOf(stealth.background, stealth.surface, stealth.surfaceAlt, stealth.accentSoft)) {
            assertTrue(VoltPalette.contrastRatio(dimText, surface) >= 4.5)
            assertTrue(VoltPalette.contrastRatio(stealth.textSecondary, surface) >= 4.5)
            assertTrue(VoltPalette.contrastRatio(stealth.accent, surface) >= 4.5)
            assertTrue(VoltPalette.contrastRatio(stealth.ok, surface) >= 4.5)
            assertTrue(VoltPalette.contrastRatio(stealth.warning, surface) >= 4.5)
            assertTrue(VoltPalette.contrastRatio(stealth.critical, surface) >= 4.5)
        }
        assertEquals(VoltPalette.Night, VoltPalette.baseFor(ThemeMode.NIGHT))
        assertEquals(VoltPalette.Day, VoltPalette.baseFor(ThemeMode.DAY))
        assertEquals(VoltPalette.StealthDimmed, VoltPalette.baseFor(ThemeMode.STEALTH))
        assertEquals(0.35f, VoltPalette.STEALTH_EMPHASIS, 0.0001f)
        assertEquals("DAY", VoltPalette.Day.name)
        assertEquals("NIGHT", VoltPalette.Night.name)
    }
}
