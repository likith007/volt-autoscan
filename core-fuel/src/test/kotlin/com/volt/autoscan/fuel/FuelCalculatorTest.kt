package com.volt.autoscan.fuel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class FuelCalculatorTest {
    private fun assertClose(expected: Double, actual: Double?, tolerance: Double = 1e-6) {
        assertNotNull(actual)
        assertTrue("expected $expected but was $actual", abs(expected - actual!!) <= tolerance)
    }

    private fun mafExpected(maf: Double, afr: Double, density: Double, cal: Double = 1.0): Double =
        (maf / afr / 1000.0 / density) * 3600.0 * cal

    private fun sdExpected(
        map: Double, iatC: Double, rpm: Double, displacementCc: Double = 1197.0, ve: Double = 0.82,
        afr: Double = 14.7, density: Double = 0.745, cold: Double = 1.0, trimPct: Double = 0.0, cal: Double = 1.0,
    ): Double {
        val densityAir = map * 1000.0 / (287.05 * (iatC + 273.15))
        val volume = displacementCc / 1000.0 / 1000.0 * (rpm / 2.0 / 60.0) * ve
        return densityAir * volume * cold * (1.0 + trimPct / 100.0) / afr / density * 3600.0 * cal
    }

    @Test fun verifiedEcuFuelRateIsHighestPriorityAndNeverTrimmed() {
        val inputs = FuelInputs(
            rpm = 850.0, speedKph = 0.0, fuelRateLph = 0.82, mafGps = 4.0, mapKpa = 35.0, intakeTempC = 30.0,
            stftPercent = 12.0, ltftPercent = -7.0, measuredLambda = 1.02, engineLoadPercent = 20.0,
        )
        val r = FuelCalculator.calculate(inputs, FuelAssumptions())
        assertEquals(FuelMethod.ECU_FUEL_RATE, r.method)
        assertEquals(FuelProvenance.ECU_MEASURED, r.provenance)
        assertEquals(Confidence.HIGH, r.confidence)
        assertEquals(0.82, r.litresPerHour!!, 1e-9)
        assertEquals("0.82", r.displayValue)
        assertTrue(r.idle)
        assertTrue(r.notes.any { it.contains("0x5E") })
        assertTrue(r.notes.any { it.contains("no fuel trims", ignoreCase = true) })
    }

    @Test fun ecuFuelRateRejectedWhenImplausibleOrContradictsZeroRpm() {
        val a = FuelAssumptions()
        val implausible = FuelCalculator.calculate(FuelInputs(fuelRateLph = 500.0), a)
        assertEquals(FuelProvenance.UNAVAILABLE, implausible.provenance)
        val contra = FuelCalculator.calculate(FuelInputs(fuelRateLph = 12.0, rpm = 0.0), a)
        assertEquals(FuelProvenance.UNAVAILABLE, contra.provenance)
        val idleZero = FuelCalculator.calculate(FuelInputs(fuelRateLph = 0.4, rpm = 0.0), a)
        // Small flow with rpm 0 may be a stale/ignition-on quirk: still ECU-labelled only if accepted range rule passes.
        assertEquals(FuelProvenance.ECU_MEASURED, idleZero.provenance)
        assertFalse(idleZero.idle)
    }

    @Test fun mafCalculationUsesStoichAndNeverAppliesFuelTrimsAgain() {
        val a = FuelAssumptions(fuelBlend = FuelBlend.E10)
        val base = FuelInputs(mafGps = 3.2, coolantC = 85.0, loopStatus = LoopStatus.CLOSED_LOOP, rpm = 2000.0, speedKph = 60.0)
        val withTrims = base.copy(stftPercent = 22.0, ltftPercent = -15.0, measuredLambda = null)
        val r1 = FuelCalculator.calculate(base, a)
        val r2 = FuelCalculator.calculate(withTrims, a)
        assertEquals(FuelMethod.MAF, r1.method)
        assertEquals(FuelProvenance.CALCULATED, r1.provenance)
        assertClose(mafExpected(3.2, 14.1, 0.7494), r1.litresPerHour)
        assertClose(r1.litresPerHour!!, r2.litresPerHour)
        assertTrue(r1.notes.any { it.contains("trims are not applied", ignoreCase = true) })
        assertTrue(r1.notes.any { it.contains("No verified lambda", ignoreCase = true) })
        assertFalse(r1.assumptionsUsed.any { it.contains("trim", ignoreCase = true) })
        // Closed loop, warm, fixed stoich without lambda: medium confidence.
        assertEquals(Confidence.MEDIUM, r1.confidence)
    }

    @Test fun mafPrefersReliableLambdaOverFixedStoich() {
        val a = FuelAssumptions()
        val base = FuelInputs(mafGps = 4.5, coolantC = 88.0, loopStatus = LoopStatus.CLOSED_LOOP, rpm = 2400.0)
        val withLambda = FuelCalculator.calculate(base.copy(measuredLambda = 1.04), a)
        val fixed = FuelCalculator.calculate(base, a)
        val expected = mafExpected(4.5, 1.04 * 14.1, 0.7494)
        assertClose(expected, withLambda.litresPerHour)
        assertTrue(fixed.litresPerHour!! > expected)
        assertClose(mafExpected(4.5, 14.1, 0.7494), fixed.litresPerHour)
        assertEquals(Confidence.HIGH, withLambda.confidence)
        assertTrue(withLambda.assumptionsUsed.any { it.contains("Measured lambda") })
        assertTrue(withLambda.notes.any { it.contains("No verified lambda").not() })
    }

    @Test fun invalidLambdaIsIgnoredAndConfidenceFallsInColdOpenLoop() {
        val a = FuelAssumptions(fuelBlend = FuelBlend.E0)
        val inputs = FuelInputs(mafGps = 4.5, coolantC = 10.0, loopStatus = LoopStatus.OPEN_LOOP, measuredLambda = 2.5)
        val r = FuelCalculator.calculate(inputs, a)
        // No reliable lambda -> cold-start enrichment above 1.0 applies.
        val cold = FuelCalculator.coldStartEnrichment(inputs)
        assertTrue(cold > 1.0)
        val expected = mafExpected(4.5, 14.7 / cold, 0.745)
        assertClose(expected, r.litresPerHour)
        assertEquals(Confidence.LOW, r.confidence)
        assertTrue(r.assumptionsUsed.any { it.contains("Cold-start") })
    }

    @Test fun lambdaSuppressesColdStartEnrichmentEvenInOpenLoop() {
        val a = FuelAssumptions()
        val inputs = FuelInputs(mafGps = 4.5, coolantC = 10.0, loopStatus = LoopStatus.OPEN_LOOP, measuredLambda = 0.9)
        val r = FuelCalculator.calculate(inputs, a)
        assertClose(mafExpected(4.5, 0.9 * 14.1, 0.7494), r.litresPerHour)
        assertFalse(r.assumptionsUsed.any { it.contains("Cold-start") })
    }

    @Test fun speedDensityFallbackAppliesTrimsOnceAndClamps() {
        val a = FuelAssumptions(fuelBlend = FuelBlend.E0)
        val inputs = FuelInputs(
            rpm = 2500.0, speedKph = 70.0, mapKpa = 60.0, intakeTempC = 25.0, coolantC = 85.0,
            loopStatus = LoopStatus.CLOSED_LOOP, stftPercent = 5.0, ltftPercent = 3.0, fuelRateLph = null, mafGps = null,
        )
        val r = FuelCalculator.calculate(inputs, a)
        assertEquals(FuelMethod.SPEED_DENSITY, r.method)
        assertEquals(FuelProvenance.ESTIMATED, r.provenance)
        assertClose(sdExpected(60.0, 25.0, 2500.0, trimPct = 8.0), r.litresPerHour, 1e-5)
        assertTrue(r.assumptionsUsed.any { it.contains("trim correction 8") })
        assertTrue(r.notes.any { it.contains("never combined with MAF or ECU", ignoreCase = true) })
        assertEquals(Confidence.LOW, r.confidence) // trims > 0 is conservative

        // Combined trims are clamped to -50%..+50%.
        val huge = FuelCalculator.calculate(inputs.copy(stftPercent = 60.0, ltftPercent = 60.0), a)
        assertClose(sdExpected(60.0, 25.0, 2500.0, trimPct = 50.0), huge.litresPerHour, 1e-5)
    }

    @Test fun speedDensityUsesLambdaAndAppliesValidTrimsOnce() {
        val a = FuelAssumptions(fuelBlend = FuelBlend.E0)
        val base = FuelInputs(
            rpm = 2500.0, speedKph = 70.0, mapKpa = 60.0, intakeTempC = 25.0, coolantC = 85.0,
            loopStatus = LoopStatus.CLOSED_LOOP, measuredLambda = 0.98,
        )
        val r1 = FuelCalculator.calculate(base, a)
        val r2 = FuelCalculator.calculate(base.copy(stftPercent = 15.0, ltftPercent = 10.0), a)
        assertClose(sdExpected(60.0, 25.0, 2500.0, afr = 0.98 * 14.7, trimPct = 0.0), r1.litresPerHour, 1e-5)
        assertClose(sdExpected(60.0, 25.0, 2500.0, afr = 0.98 * 14.7, trimPct = 25.0), r2.litresPerHour, 1e-5)
        assertEquals(1, r2.assumptionsUsed.count { it.contains("trim correction", ignoreCase = true) })
    }

    @Test fun speedDensityAppliesValidTrimsEvenWhenOpenLoopReported() {
        val a = FuelAssumptions(fuelBlend = FuelBlend.E0)
        val inputs = FuelInputs(
            rpm = 2500.0, speedKph = 70.0, mapKpa = 60.0, intakeTempC = 25.0, coolantC = 85.0,
            loopStatus = LoopStatus.OPEN_LOOP, stftPercent = 20.0, ltftPercent = 10.0,
        )
        val r = FuelCalculator.calculate(inputs, a)
        assertClose(sdExpected(60.0, 25.0, 2500.0, trimPct = 30.0), r.litresPerHour, 1e-5)
        assertTrue(r.notes.any { it.contains("Open-loop") })
    }

    @Test fun calibrationScalesCalculatedAndEstimatedButNotEcuMeasured() {
        val a = FuelAssumptions(calibrationFactor = 1.12)
        val ecu = FuelCalculator.calculate(FuelInputs(fuelRateLph = 2.0, rpm = 2000.0), a)
        assertEquals(2.0, ecu.litresPerHour!!, 1e-9)
        val maf = FuelCalculator.calculate(FuelInputs(mafGps = 3.0, coolantC = 85.0, loopStatus = LoopStatus.CLOSED_LOOP), a)
        assertClose(mafExpected(3.0, 14.1, 0.7494, cal = 1.12), maf.litresPerHour)
        assertTrue(maf.assumptionsUsed.any { it.contains("Consumption calibration") })
        val sd = FuelCalculator.calculate(FuelInputs(rpm = 2000.0, mapKpa = 50.0, intakeTempC = 25.0, coolantC = 85.0, loopStatus = LoopStatus.CLOSED_LOOP), a)
        assertClose(sdExpected(50.0, 25.0, 2000.0, afr = 14.1, density = 0.7494, cal = 1.12), sd.litresPerHour, 1e-5)
        // Garbage calibration is ignored rather than producing nonsense.
        val bad = FuelCalculator.calculate(FuelInputs(mafGps = 3.0, coolantC = 85.0, loopStatus = LoopStatus.CLOSED_LOOP), FuelAssumptions(calibrationFactor = 9.0))
        assertClose(mafExpected(3.0, 14.1, 0.7494, cal = 1.0), bad.litresPerHour)
    }

    @Test fun ethanolBlendChangesStoichAndDensity() {
        val maf = FuelInputs(mafGps = 3.0, coolantC = 85.0, loopStatus = LoopStatus.CLOSED_LOOP)
        val e0 = FuelCalculator.calculate(maf, FuelAssumptions(fuelBlend = FuelBlend.E0))
        val e10 = FuelCalculator.calculate(maf, FuelAssumptions(fuelBlend = FuelBlend.E10))
        val e20 = FuelCalculator.calculate(maf, FuelAssumptions(fuelBlend = FuelBlend.E20))
        assertClose(mafExpected(3.0, 14.7, 0.745), e0.litresPerHour)
        assertClose(mafExpected(3.0, 14.1, 0.7494), e10.litresPerHour)
        assertClose(mafExpected(3.0, 13.6, 0.7538), e20.litresPerHour)
        assertTrue(e20.litresPerHour!! > e10.litresPerHour!! && e10.litresPerHour!! > e0.litresPerHour!!)
        assertTrue(e20.assumptionsUsed.any { it.contains("E20") })
    }

    @Test fun overridesForAfrAndDensityAreExposed() {
        val a = FuelAssumptions(
            fuelBlend = FuelBlend.E0, afrOverride = 15.0, fuelDensityKgPerL = 0.80,
            displacementCc = 1500.0, volumetricEfficiency = 0.88,
        )
        val r = FuelCalculator.calculate(FuelInputs(mafGps = 3.0, coolantC = 85.0, loopStatus = LoopStatus.CLOSED_LOOP), a)
        assertClose(mafExpected(3.0, 15.0, 0.80), r.litresPerHour)
        assertTrue(r.assumptionsUsed.any { it.contains("Custom AFR override 15:1") })
        assertTrue(r.assumptionsUsed.any { it.contains("Custom fuel density 0.8 kg/L") })
        assertEquals(15.0, r.stoichAfr!!, 0.0)
        assertEquals(0.88, r.volumetricEfficiency!!, 0.0)
    }

    @Test fun unavailableWhenInputsMissingOrInvalidAndNeverFabricated() {
        val a = FuelAssumptions()
        val empty = FuelCalculator.calculate(FuelInputs(), a)
        assertNull(empty.litresPerHour)
        assertEquals(FuelProvenance.UNAVAILABLE, empty.provenance)
        assertEquals(FuelMethod.NONE, empty.method)
        assertEquals(Confidence.NONE, empty.confidence)
        assertEquals("--", empty.displayValue)
        assertFalse(empty.available)

        val badMaf = FuelCalculator.calculate(FuelInputs(mafGps = 900.0), a)
        assertEquals(FuelProvenance.UNAVAILABLE, badMaf.provenance)
        assertTrue(badMaf.notes.any { it.contains("MAF") })

        // MAP without IAT cannot be estimated.
        val partialSd = FuelCalculator.calculate(FuelInputs(rpm = 2000.0, mapKpa = 50.0, intakeTempC = null), a)
        assertEquals(FuelProvenance.UNAVAILABLE, partialSd.provenance)
        val invalidIat = FuelCalculator.calculate(FuelInputs(rpm = 2000.0, mapKpa = 50.0, intakeTempC = 400.0), a)
        assertEquals(FuelProvenance.UNAVAILABLE, invalidIat.provenance)
    }

    @Test fun zeroRpmSpeedDensityIsZeroEstimateNotMeasurement() {
        val r = FuelCalculator.calculate(FuelInputs(rpm = 0.0, mapKpa = 100.0, intakeTempC = 25.0), FuelAssumptions())
        assertEquals(0.0, r.litresPerHour!!, 0.0)
        assertEquals(FuelProvenance.ESTIMATED, r.provenance)
        assertEquals(FuelMethod.SPEED_DENSITY, r.method)
    }

    @Test fun staleSensorKeysDowngradeConfidenceAndAreNoted() {
        val base = FuelInputs(mafGps = 4.0, coolantC = 88.0, loopStatus = LoopStatus.CLOSED_LOOP, measuredLambda = 1.0)
        val fresh = FuelCalculator.calculate(base, FuelAssumptions())
        val stale = FuelCalculator.calculate(base.copy(staleSensorKeys = setOf("coolant", "lambda")), FuelAssumptions())
        assertEquals(Confidence.HIGH, fresh.confidence)
        assertEquals(Confidence.MEDIUM, stale.confidence)
        assertTrue(stale.notes.any { it.contains("Stale/ignored") && it.contains("lambda") })
        assertClose(fresh.litresPerHour!!, stale.litresPerHour)
    }

    @Test fun decelerationFuelCutOnlyUnderConservativeConditions() {
        val cutInputs = FuelInputs(
            rpm = 1600.0, speedKph = 55.0, mafGps = 8.0, coolantC = 85.0,
            relativeThrottlePercent = 1.0, engineLoadPercent = 4.0,
        )
        assertTrue(FuelCalculator.isDecelerationFuelCut(cutInputs))
        val cut = FuelCalculator.calculate(cutInputs, FuelAssumptions())
        assertTrue(cut.fuelCut)
        assertEquals(0.0, cut.litresPerHour!!, 0.0)
        assertEquals(FuelProvenance.ESTIMATED, cut.provenance)
        assertEquals(FuelMethod.MAF, cut.method)
        assertTrue(cut.notes.any { it.contains("inferred") })

        // Not cut when cold, stationary, low RPM, throttle open or load high.
        assertFalse(FuelCalculator.isDecelerationFuelCut(cutInputs.copy(coolantC = 30.0)))
        assertFalse(FuelCalculator.isDecelerationFuelCut(cutInputs.copy(speedKph = 0.0)))
        assertFalse(FuelCalculator.isDecelerationFuelCut(cutInputs.copy(rpm = 900.0)))
        assertFalse(FuelCalculator.isDecelerationFuelCut(cutInputs.copy(relativeThrottlePercent = 8.0)))
        assertFalse(FuelCalculator.isDecelerationFuelCut(cutInputs.copy(engineLoadPercent = 20.0)))
        // Without throttle/load signals DFCO is not guessed.
        assertFalse(FuelCalculator.isDecelerationFuelCut(cutInputs.copy(relativeThrottlePercent = null, engineLoadPercent = null)))
        // ECU-measured fuel rate is never overwritten by an inferred cut.
        val ecuCut = FuelCalculator.calculate(cutInputs.copy(fuelRateLph = 0.6), FuelAssumptions())
        assertEquals(FuelProvenance.ECU_MEASURED, ecuCut.provenance)
        assertFalse(ecuCut.fuelCut)
        assertEquals(0.6, ecuCut.litresPerHour!!, 0.0)
    }

    @Test fun dfcoAppliesToSpeedDensityToo() {
        val inputs = FuelInputs(
            rpm = 1600.0, speedKph = 55.0, mapKpa = 25.0, intakeTempC = 25.0, coolantC = 85.0,
            relativeThrottlePercent = 0.5, engineLoadPercent = 3.0,
        )
        val r = FuelCalculator.calculate(inputs, FuelAssumptions())
        assertTrue(r.fuelCut)
        assertEquals(FuelMethod.SPEED_DENSITY, r.method)
        assertEquals(0.0, r.litresPerHour!!, 0.0)
    }

    @Test fun idleAndZeroFlowNeverProduceInfiniteEconomy() {
        assertNull(FuelCalculator.kmPerLitre(0.0, 0.7))
        assertNull(FuelCalculator.kmPerLitre(0.9, 0.7))
        assertNull(FuelCalculator.kmPerLitre(40.0, 0.0))
        assertNull(FuelCalculator.kmPerLitre(null, 0.7))
        assertNull(FuelCalculator.kmPerLitre(40.0, null))
        assertEquals(15.0, FuelCalculator.kmPerLitre(36.0, 2.4)!!, 1e-9)
        assertEquals(100.0 / 15.0, FuelCalculator.lPer100Km(36.0, 2.4)!!, 1e-9)
        assertNull(FuelCalculator.lPer100Km(0.0, 0.7))

        val idle = FuelInputs(rpm = 800.0, speedKph = 0.0, fuelRateLph = 0.7)
        val r = FuelCalculator.calculate(idle, FuelAssumptions())
        assertTrue(r.idle)
        assertTrue(r.available)
        assertEquals("0.70", r.displayValue)
        assertNull(FuelCalculator.kmPerLitre(idle.speedKph, r.litresPerHour))
    }

    @Test fun rangeUsesFuelLevelAndTripCostFallbackWithoutFabricatingMissingData() {
        assertEquals(310.0, FuelCalculator.remainingRangeKm(50.0, 45.0, 13.7777777778)!!, 1e-5)
        assertNull(FuelCalculator.remainingRangeKm(null, 45.0, 15.0))
        assertNull(FuelCalculator.remainingRangeKm(50.0, 45.0, null))
        // Trip average fallback: 60 km / 4 L = 15 km/L.
        assertEquals(337.5, FuelCalculator.remainingRangeKm(50.0, 45.0, null, 60.0, 4.0)!!, 1e-5)
        // Fuel-used derivation from trip cost / price when direct litres are missing.
        assertEquals(337.5, FuelCalculator.remainingRangeKm(50.0, 45.0, null, 60.0, null, 400.0, 100.0)!!, 1e-5)
        // Invalid tank capacity falls back to 45 L; negative/NaN level is rejected.
        assertEquals(337.5, FuelCalculator.remainingRangeKm(50.0, -5.0, 15.0)!!, 1e-5)
        assertNull(FuelCalculator.remainingRangeKm(Double.NaN, 45.0, 15.0))
    }

    @Test fun idleRecognisesSpeedUpToTwoKphAndEconomyIsClampedToFifty() {
        val ecu = FuelCalculator.calculate(FuelInputs(rpm = 800.0, speedKph = 2.0, fuelRateLph = 0.8), FuelAssumptions())
        assertTrue(ecu.idle)
        val maf = FuelCalculator.calculate(
            FuelInputs(rpm = 800.0, speedKph = 2.0, mafGps = 3.0, coolantC = 85.0, loopStatus = LoopStatus.CLOSED_LOOP),
            FuelAssumptions(),
        )
        assertTrue(maf.idle)
        assertNull(FuelCalculator.kmPerLitre(60.0, 0.8)) // 75 km/L clamped out
        assertEquals(50.0, FuelCalculator.kmPerLitre(50.0, 1.0)!!, 0.0)
    }

    @Test fun displaySmootherResetsOnNullAndGaps() {
        val s = DisplaySmoother(alpha = 0.25, maxGapMs = 1000)
        assertEquals(10.0, s.push(10.0, 0)!!, 0.0)
        assertEquals(12.5, s.push(20.0, 100)!!, 1e-9)
        assertEquals(16.875, s.push(30.0, 200)!!, 1e-9)
        assertEquals(40.0, s.push(40.0, 2000)!!, 0.0) // gap resets smoothing
        assertNull(s.push(null, 2100))
        assertEquals(5.0, s.push(5.0, 2200)!!, 0.0) // null resets smoothing
        assertNull(s.push(Double.NaN, 2300))
    }

    @Test fun driveLockRequiresFreshParkedSpeedForEveryEditingAction() {
        val parked = DriveLock.evaluate(speedKph = 0.0, speedTimestampMs = 10_000L, nowMs = 12_000L)
        assertFalse(parked.locked)
        assertTrue(parked.allowsTextEntry && parked.allowsSettingsEdits && parked.allowsGaugeConfig && parked.allowsDtcClear)
        assertTrue(parked.allowsLiveTelemetry && parked.allowsPassiveAlerts && parked.allowsSimpleModeSwitch)

        val edge = DriveLock.evaluate(5.0, 10_000L, 12_000L)
        assertFalse(edge.locked)

        val moving = DriveLock.evaluate(5.1, 10_000L, 12_000L)
        assertTrue(moving.locked)
        assertTrue(moving.reason.contains("5 km/h"))
        assertFalse(moving.allowsTextEntry)
        assertFalse(moving.allowsSettingsEdits)
        assertFalse(moving.allowsGaugeConfig)
        assertFalse(moving.allowsDtcClear)
        // Live telemetry, passive alerts and simple mode switches are never blocked.
        assertTrue(moving.allowsLiveTelemetry && moving.allowsPassiveAlerts && moving.allowsSimpleModeSwitch)

        val unknown = DriveLock.evaluate(null, 10_000L, 12_000L)
        assertTrue(unknown.locked)
        assertTrue(unknown.reason.contains("unknown"))
        assertFalse(unknown.allowsDtcClear)

        val noTimestamp = DriveLock.evaluate(0.0, null, 12_000L)
        assertTrue(noTimestamp.locked)

        val stale = DriveLock.evaluate(0.0, 10_000L, 15_001L)
        assertTrue(stale.locked)
        assertTrue(stale.reason.contains("not fresh"))

        val justFresh = DriveLock.evaluate(0.0, 10_000L, 15_000L)
        assertFalse(justFresh.locked)

        val future = DriveLock.evaluate(0.0, 20_000L, 12_000L)
        assertTrue(future.locked)

        listOf(-1.0, Double.NaN, Double.POSITIVE_INFINITY, 401.0).forEach { bad ->
            assertTrue("speed $bad must lock", DriveLock.evaluate(bad, 10_000L, 12_000L).locked)
        }
    }
}
