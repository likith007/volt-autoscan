package com.volt.autoscan.fuel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Explicit matrix of the 24 fuel-accounting scenarios: priority, blend, lambda, cold start,
 * closed/open-loop trims (once, never twice), clamping, fuel cut, invalid inputs and calibration.
 */
class FuelScenarioMatrixTest {
    private fun assertClose(expected: Double, actual: Double?, tolerance: Double = 1e-5) {
        assertNotNull(actual)
        assertTrue("expected $expected but was $actual", abs(expected - actual!!) <= tolerance)
    }

    private fun mafExpected(maf: Double, afr: Double, density: Double, cal: Double = 1.0): Double =
        (maf / afr / 1000.0 / density) * 3600.0 * cal

    private fun sdExpected(
        map: Double, iatC: Double, rpm: Double, afr: Double = 14.7, density: Double = 0.745,
        cold: Double = 1.0, trimPct: Double = 0.0, cal: Double = 1.0,
    ): Double {
        val air = map * 1000.0 / (287.05 * (iatC + 273.15))
        val volume = 1197.0 / 1000.0 / 1000.0 * (rpm / 2.0 / 60.0) * 0.82
        return air * volume * cold * (1.0 + trimPct / 100.0) / afr / density * 3600.0 * cal
    }

    private val warmClosed = FuelInputs(
        rpm = 2500.0, speedKph = 70.0, mapKpa = 60.0, intakeTempC = 25.0,
        coolantC = 85.0, loopStatus = LoopStatus.CLOSED_LOOP,
    )

    @Test fun scenario01_pid5eHasHighestPriority() {
        val r = FuelCalculator.calculate(
            FuelInputs(rpm = 2000.0, fuelRateLph = 4.2, mafGps = 20.0, mapKpa = 80.0, intakeTempC = 25.0),
            FuelAssumptions(),
        )
        assertEquals(FuelMethod.ECU_FUEL_RATE, r.method)
        assertEquals(FuelProvenance.ECU_MEASURED, r.provenance)
        assertClose(4.2, r.litresPerHour, 0.0)
    }

    @Test fun scenario02_implausiblePid5eFallsBackToMaf() {
        val r = FuelCalculator.calculate(
            FuelInputs(fuelRateLph = 500.0, mafGps = 4.0, coolantC = 85.0, loopStatus = LoopStatus.CLOSED_LOOP),
            FuelAssumptions(fuelBlend = FuelBlend.E10),
        )
        assertEquals(FuelMethod.MAF, r.method)
        assertClose(mafExpected(4.0, 14.1, 0.7494), r.litresPerHour, 1e-6)
    }

    @Test fun scenario03_pid5eContradictedByZeroRpmLargeFlowIsRejected() {
        val r = FuelCalculator.calculate(
            FuelInputs(fuelRateLph = 12.0, rpm = 0.0, mafGps = 4.0, coolantC = 85.0, loopStatus = LoopStatus.CLOSED_LOOP),
            FuelAssumptions(fuelBlend = FuelBlend.E10),
        )
        assertEquals(FuelMethod.MAF, r.method)
        assertClose(mafExpected(4.0, 14.1, 0.7494), r.litresPerHour, 1e-6)
    }

    @Test fun scenario04_pid5eNeverScaledByCalibrationOrTrims() {
        val r = FuelCalculator.calculate(
            FuelInputs(
                rpm = 2000.0, fuelRateLph = 2.5, measuredLambda = 0.85, stftPercent = 20.0, ltftPercent = 10.0,
                coolantC = 5.0, loopStatus = LoopStatus.OPEN_LOOP,
            ),
            FuelAssumptions(calibrationFactor = 1.2, fuelBlend = FuelBlend.E0),
        )
        assertClose(2.5, r.litresPerHour, 0.0)
        assertEquals(FuelMethod.ECU_FUEL_RATE, r.method)
        assertFalse(r.assumptionsUsed.any { it.contains("calibration", ignoreCase = true) })
    }

    @Test fun scenario05_pid5eReportsMeasuredProvenanceAndHighConfidence() {
        val r = FuelCalculator.calculate(FuelInputs(rpm = 850.0, speedKph = 0.0, fuelRateLph = 0.82), FuelAssumptions())
        assertEquals(FuelProvenance.ECU_MEASURED, r.provenance)
        assertEquals(Confidence.HIGH, r.confidence)
        assertTrue(r.idle)
        assertTrue(r.available)
    }

    @Test fun scenario06_mafWithReliableLambdaUsesLambdaTimesStoich() {
        val r = FuelCalculator.calculate(
            FuelInputs(mafGps = 4.5, coolantC = 88.0, loopStatus = LoopStatus.CLOSED_LOOP, measuredLambda = 1.04),
            FuelAssumptions(fuelBlend = FuelBlend.E10),
        )
        assertClose(mafExpected(4.5, 1.04 * 14.1, 0.7494), r.litresPerHour, 1e-6)
        assertClose(1.04 * 14.1, r.effectiveAfr, 1e-6)
        assertEquals(Confidence.HIGH, r.confidence)
    }

    @Test fun scenario07_mafInvalidLambdaFallsBackToColdEnrichment() {
        val r = FuelCalculator.calculate(
            FuelInputs(mafGps = 4.5, coolantC = 25.0, loopStatus = LoopStatus.OPEN_LOOP, measuredLambda = 2.5),
            FuelAssumptions(fuelBlend = FuelBlend.E0),
        )
        val cold = 1.0 + 0.25 * ((50.0 - 25.0) / 50.0)
        assertClose(mafExpected(4.5, 14.7 / cold, 0.745), r.litresPerHour, 1e-6)
        assertEquals(Confidence.LOW, r.confidence)
    }

    @Test fun scenario08_mafColdOpenLoopWithoutLambdaIsEnriched() {
        val r = FuelCalculator.calculate(
            FuelInputs(mafGps = 4.5, coolantC = 0.0, loopStatus = LoopStatus.OPEN_LOOP),
            FuelAssumptions(fuelBlend = FuelBlend.E0),
        )
        assertClose(mafExpected(4.5, 14.7 / 1.25, 0.745), r.litresPerHour, 1e-6)
        assertTrue(r.assumptionsUsed.any { it.contains("Cold-start") })
    }

    @Test fun scenario09_mafClosedLoopColdDoesNotDoubleEnrich() {
        val r = FuelCalculator.calculate(
            FuelInputs(mafGps = 4.5, coolantC = 0.0, loopStatus = LoopStatus.CLOSED_LOOP),
            FuelAssumptions(fuelBlend = FuelBlend.E0),
        )
        assertClose(mafExpected(4.5, 14.7, 0.745), r.litresPerHour, 1e-6)
        assertFalse(r.assumptionsUsed.any { it.contains("Cold-start") })
    }

    @Test fun scenario10_mafNeverAppliesStftLtftAgain() {
        val base = FuelInputs(mafGps = 3.2, coolantC = 85.0, loopStatus = LoopStatus.CLOSED_LOOP)
        val a = FuelAssumptions(fuelBlend = FuelBlend.E10)
        val none = FuelCalculator.calculate(base, a)
        val trims = FuelCalculator.calculate(base.copy(stftPercent = 22.0, ltftPercent = -15.0), a)
        assertClose(none.litresPerHour!!, trims.litresPerHour)
        assertTrue(trims.notes.any { it.contains("trims are not applied", ignoreCase = true) })
    }

    @Test fun scenario11_fuelBlendChangesStoichAndDensity() {
        val inputs = FuelInputs(mafGps = 3.0, coolantC = 85.0, loopStatus = LoopStatus.CLOSED_LOOP)
        val e0 = FuelCalculator.calculate(inputs, FuelAssumptions(fuelBlend = FuelBlend.E0))
        val e10 = FuelCalculator.calculate(inputs, FuelAssumptions(fuelBlend = FuelBlend.E10))
        val e20 = FuelCalculator.calculate(inputs, FuelAssumptions(fuelBlend = FuelBlend.E20))
        assertClose(mafExpected(3.0, 14.7, 0.745), e0.litresPerHour, 1e-6)
        assertClose(mafExpected(3.0, 14.1, 0.7494), e10.litresPerHour, 1e-6)
        assertClose(mafExpected(3.0, 13.6, 0.7538), e20.litresPerHour, 1e-6)
        assertTrue(e20.litresPerHour!! > e10.litresPerHour!! && e10.litresPerHour!! > e0.litresPerHour!!)
    }

    @Test fun scenario12_mafOutOfRangeFallsBackToSpeedDensity() {
        val r = FuelCalculator.calculate(
            warmClosed.copy(mafGps = 900.0, fuelRateLph = null),
            FuelAssumptions(fuelBlend = FuelBlend.E0),
        )
        assertEquals(FuelMethod.SPEED_DENSITY, r.method)
        assertEquals(FuelProvenance.ESTIMATED, r.provenance)
        assertClose(sdExpected(60.0, 25.0, 2500.0), r.litresPerHour)
    }

    @Test fun scenario13_speedDensityWarmClosedLoopWithoutTrimsIsUncorrected() {
        val r = FuelCalculator.calculate(warmClosed, FuelAssumptions(fuelBlend = FuelBlend.E0))
        assertEquals(FuelMethod.SPEED_DENSITY, r.method)
        assertClose(sdExpected(60.0, 25.0, 2500.0), r.litresPerHour)
        assertClose(14.7, r.effectiveAfr, 0.0)
    }

    @Test fun scenario14_speedDensityClosedLoopAppliesCombinedTrimsOnce() {
        val r = FuelCalculator.calculate(
            warmClosed.copy(stftPercent = 5.0, ltftPercent = 3.0),
            FuelAssumptions(fuelBlend = FuelBlend.E0),
        )
        assertClose(sdExpected(60.0, 25.0, 2500.0, trimPct = 8.0), r.litresPerHour)
        assertEquals(1, r.assumptionsUsed.count { it.contains("trim correction", ignoreCase = true) })
    }

    @Test fun scenario15_speedDensityClampsCombinedTrimsTo50Percent() {
        val positive = FuelCalculator.calculate(
            warmClosed.copy(stftPercent = 60.0, ltftPercent = 60.0),
            FuelAssumptions(fuelBlend = FuelBlend.E0),
        )
        assertClose(sdExpected(60.0, 25.0, 2500.0, trimPct = 50.0), positive.litresPerHour)
        val negative = FuelCalculator.calculate(
            warmClosed.copy(stftPercent = -60.0, ltftPercent = -60.0),
            FuelAssumptions(fuelBlend = FuelBlend.E0),
        )
        assertClose(sdExpected(60.0, 25.0, 2500.0, trimPct = -50.0), negative.litresPerHour)
    }

    @Test fun scenario16_speedDensityMissingTrimsDefaultToNoCorrection() {
        val a = FuelAssumptions(fuelBlend = FuelBlend.E0)
        val none = FuelCalculator.calculate(warmClosed.copy(stftPercent = null, ltftPercent = null), a)
        val onlyStft = FuelCalculator.calculate(warmClosed.copy(stftPercent = 7.0, ltftPercent = null), a)
        val onlyLtft = FuelCalculator.calculate(warmClosed.copy(stftPercent = null, ltftPercent = 7.0), a)
        assertClose(sdExpected(60.0, 25.0, 2500.0, trimPct = 0.0), none.litresPerHour)
        assertClose(sdExpected(60.0, 25.0, 2500.0, trimPct = 7.0), onlyStft.litresPerHour)
        assertClose(sdExpected(60.0, 25.0, 2500.0, trimPct = 7.0), onlyLtft.litresPerHour)
    }

    @Test fun scenario17_speedDensityLambdaAndValidTrimsBothApplyOnce() {
        val withLambda = FuelCalculator.calculate(
            warmClosed.copy(measuredLambda = 0.98, stftPercent = 15.0, ltftPercent = 10.0),
            FuelAssumptions(fuelBlend = FuelBlend.E10),
        )
        assertClose(
            sdExpected(60.0, 25.0, 2500.0, afr = 0.98 * 14.1, density = 0.7494, trimPct = 25.0),
            withLambda.litresPerHour,
        )
        assertClose(0.98 * 14.1, withLambda.effectiveAfr, 1e-6)
        assertEquals(1, withLambda.assumptionsUsed.count { it.contains("trim correction", ignoreCase = true) })
    }

    @Test fun scenario18_speedDensityAppliesValidPid0106TrimsEvenWhenOpenLoopReported() {
        val r = FuelCalculator.calculate(
            warmClosed.copy(loopStatus = LoopStatus.OPEN_LOOP, stftPercent = 20.0, ltftPercent = 10.0),
            FuelAssumptions(fuelBlend = FuelBlend.E0),
        )
        assertClose(sdExpected(60.0, 25.0, 2500.0, trimPct = 30.0), r.litresPerHour)
        assertTrue(r.notes.any { it.contains("Open-loop") })
    }

    @Test fun scenario19_speedDensityColdOpenLoopUsesColdEnrichment() {
        val r = FuelCalculator.calculate(
            warmClosed.copy(loopStatus = LoopStatus.OPEN_LOOP, coolantC = 10.0),
            FuelAssumptions(fuelBlend = FuelBlend.E0),
        )
        assertClose(sdExpected(60.0, 25.0, 2500.0, cold = 1.2), r.litresPerHour)
        assertEquals(Confidence.LOW, r.confidence)
    }

    @Test fun scenario20_speedDensityInvalidInputsAreUnavailable() {
        val a = FuelAssumptions()
        val badMap = FuelCalculator.calculate(warmClosed.copy(mapKpa = 5.0), a)
        val badIat = FuelCalculator.calculate(warmClosed.copy(intakeTempC = 400.0), a)
        val badRpm = FuelCalculator.calculate(warmClosed.copy(rpm = 20_000.0), a)
        val missing = FuelCalculator.calculate(warmClosed.copy(intakeTempC = null), a)
        listOf(badMap, badIat, badRpm, missing).forEach {
            assertEquals(FuelProvenance.UNAVAILABLE, it.provenance)
            assertEquals(FuelMethod.NONE, it.method)
            assertNull(it.litresPerHour)
            assertFalse(it.available)
        }
    }

    @Test fun scenario21_speedDensityZeroRpmIsAZeroEstimateNotMeasurement() {
        val r = FuelCalculator.calculate(
            warmClosed.copy(rpm = 0.0),
            FuelAssumptions(fuelBlend = FuelBlend.E0),
        )
        assertEquals(0.0, r.litresPerHour!!, 0.0)
        assertEquals(FuelProvenance.ESTIMATED, r.provenance)
        assertEquals(FuelMethod.SPEED_DENSITY, r.method)
    }

    @Test fun scenario22_decelerationFuelCutIsInferredForMaf() {
        val r = FuelCalculator.calculate(
            FuelInputs(
                rpm = 1600.0, speedKph = 55.0, mafGps = 8.0, coolantC = 85.0,
                relativeThrottlePercent = 1.0, engineLoadPercent = 4.0,
            ),
            FuelAssumptions(),
        )
        assertTrue(r.fuelCut)
        assertEquals(0.0, r.litresPerHour!!, 0.0)
        assertEquals(FuelProvenance.ESTIMATED, r.provenance)
        assertEquals(FuelMethod.MAF, r.method)
    }

    @Test fun scenario23_fuelCutNeedsConservativeSignalsAndNeverOverridesPid5e() {
        val cut = FuelInputs(
            rpm = 1600.0, speedKph = 55.0, mafGps = 8.0, coolantC = 85.0,
            relativeThrottlePercent = 1.0, engineLoadPercent = 4.0,
        )
        assertFalse(FuelCalculator.isDecelerationFuelCut(cut.copy(coolantC = 30.0)))
        assertFalse(FuelCalculator.isDecelerationFuelCut(cut.copy(speedKph = 0.0)))
        assertFalse(FuelCalculator.isDecelerationFuelCut(cut.copy(rpm = 900.0)))
        assertFalse(FuelCalculator.isDecelerationFuelCut(cut.copy(relativeThrottlePercent = 8.0)))
        assertFalse(FuelCalculator.isDecelerationFuelCut(cut.copy(relativeThrottlePercent = null, engineLoadPercent = null)))
        val ecu = FuelCalculator.calculate(cut.copy(fuelRateLph = 0.6), FuelAssumptions())
        assertEquals(FuelProvenance.ECU_MEASURED, ecu.provenance)
        assertFalse(ecu.fuelCut)
        assertClose(0.6, ecu.litresPerHour, 0.0)
    }

    @Test fun scenario24_calibrationAndInvalidOverridesAreBoundedAndEconomyIsSafe() {
        val a = FuelAssumptions(calibrationFactor = 1.12, fuelBlend = FuelBlend.E10)
        val maf = FuelCalculator.calculate(
            FuelInputs(mafGps = 3.0, coolantC = 85.0, loopStatus = LoopStatus.CLOSED_LOOP), a,
        )
        assertClose(mafExpected(3.0, 14.1, 0.7494, cal = 1.12), maf.litresPerHour)
        val sd = FuelCalculator.calculate(warmClosed, a)
        assertClose(
            sdExpected(60.0, 25.0, 2500.0, afr = 14.1, density = 0.7494, cal = 1.12),
            sd.litresPerHour,
        )
        val injection = FuelAssumptions(
            calibrationFactor = 0.1, afrOverride = Double.NaN, fuelDensityKgPerL = -5.0,
        )
        val guarded = FuelCalculator.calculate(
            FuelInputs(mafGps = 3.0, coolantC = 85.0, loopStatus = LoopStatus.CLOSED_LOOP), injection,
        )
        assertClose(mafExpected(3.0, 14.1, 0.7494), guarded.litresPerHour)
        assertEquals(14.1, guarded.stoichAfr!!, 0.0)
        assertFalse(guarded.assumptionsUsed.any { it.contains("Custom") || it.contains("calibration") })
        // Stationary / zero-flow economy is never infinite.
        assertNull(FuelCalculator.kmPerLitre(0.0, 0.7))
        assertNull(FuelCalculator.kmPerLitre(40.0, 0.0))
        assertEquals(15.0, FuelCalculator.kmPerLitre(36.0, 2.4)!!, 1e-9)
    }
}
