package com.volt.autoscan.fuel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthCalculatorTest {
    private fun healthyInputs() = HealthInputs(
        engineRunning = true,
        dtcs = emptyList(),
        dtcScanAvailable = true,
        coolantC = 86.0,
        voltageV = 14.2,
        stftPercent = 2.0,
        ltftPercent = 3.0,
        rpmAvailable = true,
        speedAvailable = true,
        coolantSensorAdvertised = true,
        voltageSensorAdvertised = true,
        fuelDataAvailable = true,
        sensorsWorking = 24,
        sensorsUnreliable = 0,
        sensorsUnsupported = 12,
        sensorsNotTested = 0,
    )

    private fun dtc(code: String, severity: FaultSeverity, area: HealthArea, known: Boolean = true) =
        HealthDtc(code = code, title = "Test fault $code", severity = severity, area = area, known = known)

    @Test fun healthyVehicleScoresFullWithHighConfidenceAndFiveCategories() {
        val a = HealthCalculator.assess(healthyInputs())
        assertEquals(100, a.overall)
        assertEquals(Confidence.HIGH, a.confidence)
        assertEquals(100, a.confidencePercent)
        assertTrue(a.criticalFaults.isEmpty())
        assertTrue(a.missingInformation.isEmpty())
        assertEquals(5, a.categories.size)
        assertEquals(
            listOf(HealthArea.ENGINE, HealthArea.FUEL_SYSTEM, HealthArea.COOLING, HealthArea.CHARGING, HealthArea.SENSOR_RELIABILITY),
            a.categories.map { it.area },
        )
        assertEquals(100, a.categories.sumOf { it.weight })
        assertTrue(a.categories.all { it.score == 100 })
        assertTrue(a.informationalOnly)
        assertTrue(a.disclaimer.contains("Informational"))
    }

    @Test fun criticalCoolantOverheatCapsScoreAndIsNeverHidden() {
        val inputs = healthyInputs().copy(coolantC = 119.0)
        val a = HealthCalculator.assess(inputs)
        assertTrue(a.overall <= 40)
        assertTrue(a.criticalFaults.any { it.contains("119.0") || it.contains("coolant", ignoreCase = true) })
        val cooling = a.categories.first { it.area == HealthArea.COOLING }
        assertTrue(cooling.score <= 35)
        assertTrue(cooling.factors.any { it.contains("overheating") })
        assertTrue(a.notes.any { it.contains("critical", ignoreCase = true) })
    }

    @Test fun criticalDtcCapsScoreEvenWhenOtherCategoriesPerfect() {
        val inputs = healthyInputs().copy(dtcs = listOf(dtc("P0217", FaultSeverity.CRITICAL, HealthArea.COOLING)))
        val a = HealthCalculator.assess(inputs)
        assertTrue(a.criticalFaults.any { it.contains("P0217") })
        assertTrue(a.overall <= 40)
        assertTrue(a.categories.first { it.area == HealthArea.COOLING }.score <= 40)
        assertEquals(100, a.categories.first { it.area == HealthArea.CHARGING }.score)
        assertTrue(a.confidencePercent < 100)
    }

    @Test fun unknownDtcLowersOverallAndConfidenceWithoutGuessingArea() {
        val inputs = healthyInputs().copy(dtcs = listOf(dtc("P1A2B", FaultSeverity.UNKNOWN, HealthArea.UNCLASSIFIED, known = false)))
        val a = HealthCalculator.assess(inputs)
        assertEquals(92, a.overall)
        assertTrue(a.notes.any { it.contains("not attributed") })
        assertTrue(a.confidencePercent <= 92)
        // Unclassified codes do not invent a category score reduction.
        assertTrue(a.categories.filter { it.area != HealthArea.SENSOR_RELIABILITY }.all { it.score == 100 })
    }

    @Test fun warningCodesReduceOnlyTheirCategory() {
        val inputs = healthyInputs().copy(
            dtcs = listOf(
                dtc("P0300", FaultSeverity.HIGH, HealthArea.ENGINE),
                dtc("P0171", FaultSeverity.MEDIUM, HealthArea.FUEL_SYSTEM),
                dtc("P0562", FaultSeverity.MEDIUM, HealthArea.CHARGING),
            ),
        )
        val a = HealthCalculator.assess(inputs)
        assertEquals(70, a.categories.first { it.area == HealthArea.ENGINE }.score)
        assertEquals(85, a.categories.first { it.area == HealthArea.FUEL_SYSTEM }.score)
        assertEquals(85, a.categories.first { it.area == HealthArea.CHARGING }.score)
        assertEquals(100, a.categories.first { it.area == HealthArea.COOLING }.score)
        assertTrue(a.criticalFaults.isEmpty())
        assertTrue(a.overall > 40 && a.overall < 100)
    }

    @Test fun elevatedCoolantReducesCoolingAnd105IsCritical() {
        val warm = HealthCalculator.assess(healthyInputs().copy(coolantC = 101.0))
        assertEquals(90, warm.categories.first { it.area == HealthArea.COOLING }.score)
        assertTrue(warm.criticalFaults.isEmpty())
        val hot = HealthCalculator.assess(healthyInputs().copy(coolantC = 106.0))
        assertTrue(hot.categories.first { it.area == HealthArea.COOLING }.score <= 35)
        assertTrue(hot.criticalFaults.any { it.contains("105") || it.contains("coolant", ignoreCase = true) })
        assertTrue(hot.overall <= 40)
    }

    @Test fun chargingIsOnlyPenalisedWhenEngineRunning() {
        val runningLow = HealthCalculator.assess(healthyInputs().copy(voltageV = 11.0))
        assertEquals(45, runningLow.categories.first { it.area == HealthArea.CHARGING }.score)
        assertTrue(runningLow.criticalFaults.any { it.contains("11.0") })
        assertTrue(runningLow.overall <= 40)

        val engineOff = HealthCalculator.assess(healthyInputs().copy(engineRunning = false, voltageV = 11.0, stftPercent = null, ltftPercent = null))
        assertEquals(100, engineOff.categories.first { it.area == HealthArea.CHARGING }.score)
        assertTrue(engineOff.missingInformation.any { it.contains("Charging assessment") })
        assertTrue(engineOff.missingInformation.any { it.contains("Fuel-trim assessment") })
        assertTrue(engineOff.confidencePercent < 100)
        val charging = engineOff.categories.first { it.area == HealthArea.CHARGING }
        assertTrue(charging.factors.any { it.contains("not confirmed running") })
    }

    @Test fun overvoltageAndLowChargingTiers() {
        assertEquals(40, HealthCalculator.assess(healthyInputs().copy(voltageV = 16.5)).categories.first { it.area == HealthArea.CHARGING }.score)
        assertEquals(70, HealthCalculator.assess(healthyInputs().copy(voltageV = 15.4)).categories.first { it.area == HealthArea.CHARGING }.score)
        assertEquals(90, HealthCalculator.assess(healthyInputs().copy(voltageV = 15.0)).categories.first { it.area == HealthArea.CHARGING }.score)
        assertEquals(97, HealthCalculator.assess(healthyInputs().copy(voltageV = 13.0)).categories.first { it.area == HealthArea.CHARGING }.score)
        assertEquals(70, HealthCalculator.assess(healthyInputs().copy(voltageV = 12.0)).categories.first { it.area == HealthArea.CHARGING }.score)
        val criticalLow = HealthCalculator.assess(healthyInputs().copy(voltageV = 11.7))
        assertEquals(45, criticalLow.categories.first { it.area == HealthArea.CHARGING }.score)
        assertTrue(criticalLow.criticalFaults.any { it.contains("11.7") })
        assertTrue(criticalLow.overall <= 40)
    }

    @Test fun fuelTrimSeverityTiersAndCombinedValue() {
        assertEquals(100, HealthCalculator.assess(healthyInputs().copy(stftPercent = 6.0, ltftPercent = 5.0)).categories.first { it.area == HealthArea.FUEL_SYSTEM }.score)
        // Combined 11 + 8 buffer = 19 > 15 -> -8
        assertEquals(92, HealthCalculator.assess(healthyInputs().copy(stftPercent = 6.0, ltftPercent = 5.0 + 10.0)).categories.first { it.area == HealthArea.FUEL_SYSTEM }.score)
        // LTFT 22 + 8 => 30 > 25 -> -20
        assertEquals(80, HealthCalculator.assess(healthyInputs().copy(stftPercent = 0.0, ltftPercent = 22.0)).categories.first { it.area == HealthArea.FUEL_SYSTEM }.score)
        // LTFT 30 + 8 => 38 > 35 -> -35
        assertEquals(65, HealthCalculator.assess(healthyInputs().copy(stftPercent = 0.0, ltftPercent = 30.0)).categories.first { it.area == HealthArea.FUEL_SYSTEM }.score)
        val big = HealthCalculator.assess(healthyInputs().copy(stftPercent = null, ltftPercent = -32.0))
        val fuel = big.categories.first { it.area == HealthArea.FUEL_SYSTEM }
        assertEquals(65, fuel.score)
        assertTrue(fuel.factors.any { it.contains("LTFT -32.0%") && it.contains("large correction") })
    }

    @Test fun unreliableSensorsLowerSensorScoreButUnsupportedDoNot() {
        val base = HealthCalculator.assess(healthyInputs().copy(sensorsUnsupported = 40))
        assertEquals(100, base.categories.first { it.area == HealthArea.SENSOR_RELIABILITY }.score)
        val unreliable = HealthCalculator.assess(healthyInputs().copy(sensorsWorking = 18, sensorsUnreliable = 2, sensorsUnsupported = 30))
        val sensor = unreliable.categories.first { it.area == HealthArea.SENSOR_RELIABILITY }
        assertEquals(88, sensor.score) // 10% unreliable * 1.2 = 12
        assertTrue(sensor.factors.any { it.contains("18 working, 2 unreliable") })
        assertTrue(unreliable.notes.any { it.contains("30 optional standard PID") })
    }

    @Test fun missingInformationLowersConfidenceNotScore() {
        val missing = HealthInputs(
            engineRunning = null, dtcScanAvailable = false, coolantC = null, voltageV = null,
            stftPercent = null, ltftPercent = null, rpmAvailable = false, speedAvailable = false,
            sensorsWorking = 0, sensorsUnreliable = 0, sensorsNotTested = 5,
        )
        val a = HealthCalculator.assess(missing)
        assertEquals(Confidence.NONE, a.confidence)
        assertTrue(a.overall >= 0)
        assertTrue(a.missingInformation.any { it.contains("Diagnostic trouble code scan") })
        assertTrue(a.missingInformation.any { it.contains("Live coolant temperature") })
        assertTrue(a.missingInformation.any { it.contains("Engine RPM") })
        assertTrue(a.missingInformation.any { it.contains("5 sensor(s) are still awaiting") })
        assertFalse(a.criticalFaults.isNotEmpty())
    }

    @Test fun coolantOnlyDataHasLimitedConfidence() {
        val inputs = HealthInputs(coolantC = 85.0, sensorsWorking = 1, sensorsUnreliable = 0, coolantSensorAdvertised = true)
        val a = HealthCalculator.assess(inputs)
        assertTrue(a.confidence == Confidence.NONE || a.confidence == Confidence.LOW)
        assertTrue(a.confidencePercent < 45)
        assertEquals(100, a.categories.first { it.area == HealthArea.COOLING }.score)
    }

    @Test fun lowVoltageWithEngineUnknownDoesNotCreateCriticalFault() {
        val a = HealthCalculator.assess(healthyInputs().copy(engineRunning = null, voltageV = 10.5))
        assertTrue(a.criticalFaults.none { it.contains("Charging") })
        assertEquals(100, a.categories.first { it.area == HealthArea.CHARGING }.score)
    }

    @Test fun healthyEvidenceIsVerifiedAndShowsNumericScore() {
        val a = HealthCalculator.assess(healthyInputs())
        assertEquals(HealthEvidence.SUFFICIENT, a.evidence)
        assertTrue(a.verified)
        assertEquals("100", a.displayOverall)
    }

    @Test fun noDtcScanIsNeverPresentedAsAVerifiedScore() {
        val a = HealthCalculator.assess(healthyInputs().copy(dtcScanAvailable = false))
        assertEquals(HealthEvidence.INSUFFICIENT, a.evidence)
        assertFalse(a.verified)
        assertEquals("--", a.displayOverall)
        assertEquals("NOT VERIFIED", a.evidenceLabel)
        assertTrue(a.notes.any { it.contains("not verified", ignoreCase = true) })
    }

    @Test fun coolantOnlyEvidenceIsNotVerifiedEvenThoughCoolingLooksPerfect() {
        val inputs = HealthInputs(coolantC = 85.0, sensorsWorking = 1, dtcScanAvailable = true, coolantSensorAdvertised = true)
        val a = HealthCalculator.assess(inputs)
        assertEquals(HealthEvidence.PARTIAL, a.evidence)
        assertFalse(a.verified)
        assertEquals("--", a.displayOverall)
        assertEquals(100, a.categories.first { it.area == HealthArea.COOLING }.score)
    }

    @Test fun noEvidenceAtAllIsInsufficient() {
        val a = HealthCalculator.assess(HealthInputs())
        assertEquals(HealthEvidence.INSUFFICIENT, a.evidence)
        assertFalse(a.verified)
        assertEquals("--", a.displayOverall)
    }
}
