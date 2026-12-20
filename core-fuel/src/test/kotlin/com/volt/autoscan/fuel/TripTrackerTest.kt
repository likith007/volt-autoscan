package com.volt.autoscan.fuel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class TripTrackerTest {
    private fun fuel(
        lph: Double?,
        provenance: FuelProvenance = FuelProvenance.ECU_MEASURED,
        method: FuelMethod = FuelMethod.ECU_FUEL_RATE,
        idle: Boolean = false,
        cut: Boolean = false,
    ): FuelResult = FuelResult(
        litresPerHour = lph, provenance = provenance,
        confidence = when (provenance) {
            FuelProvenance.ECU_MEASURED -> Confidence.HIGH
            FuelProvenance.CALCULATED -> Confidence.MEDIUM
            FuelProvenance.ESTIMATED -> Confidence.LOW
            FuelProvenance.MANUAL, FuelProvenance.UNAVAILABLE -> Confidence.NONE
        },
        method = method, fuelCut = cut, idle = idle,
    )

    private fun sample(
        rpm: Double?, speed: Double?, lph: Double? = 2.0, connected: Boolean = true, fresh: Boolean = true,
        price: Double = 100.0, runtime: Double? = null, idle: Boolean = false,
        provenance: FuelProvenance = FuelProvenance.ECU_MEASURED, method: FuelMethod = FuelMethod.ECU_FUEL_RATE, cut: Boolean = false,
    ): TripTelemetry = TripTelemetry(
        connected = connected, sampleFresh = fresh, rpm = rpm, speedKph = speed,
        fuel = fuel(lph, provenance, method, idle, cut), fuelPricePerLitre = price, engineRuntimeSec = runtime,
    )

    private fun assertClose(expected: Double, actual: Double?, tol: Double = 1e-6) {
        assertNotNull(actual)
        assertTrue("expected $expected but was $actual", abs(expected - actual!!) <= tol)
    }

    @Test fun engineStartDebounceAndIdleDrivingAccumulation() {
        val t = TripTracker()
        val idle = sample(800.0, 0.0, lph = 0.8, idle = true)
        assertFalse(t.onTelemetry(1_000, idle).started)
        val started = t.onTelemetry(1_800, idle)
        assertTrue(started.started)
        val s = started.state!!
        assertEquals(1_000L, s.startedAtMs)
        assertEquals(0.0, s.idleSec, 0.0)

        t.onTelemetry(2_800, idle)
        val afterIdle = t.snapshot()!!
        assertClose(1.0, afterIdle.idleSec)
        assertClose(0.0, afterIdle.drivingSec)
        assertClose(0.8 / 3600.0, afterIdle.fuelUsedL)
        assertClose(0.8 / 3600.0, afterIdle.idleFuelL)
        assertClose(0.8 / 3600.0 * 100.0, afterIdle.estimatedCost)
        assertClose(1.0, afterIdle.validFuelSec)
        assertClose(1.0, afterIdle.ecuSec)

        t.onTelemetry(3_800, sample(2000.0, 30.0, lph = 2.0))
        val afterAccel = t.snapshot()!!
        assertClose(1.0, afterAccel.drivingSec)
        // Trapezoid from 0 to 30 km/h over 1 s = 15 km/h average.
        assertClose(15.0 * 1.0 / 3600.0, afterAccel.distanceKm)
        assertEquals(30.0, afterAccel.maxSpeedKph, 0.0)
        assertClose(0.8 / 3600.0 + 2.0 / 3600.0, afterAccel.fuelUsedL)

        t.onTelemetry(4_800, sample(2000.0, 30.0, lph = 2.0))
        val afterCruise = t.snapshot()!!
        assertClose(2.0, afterCruise.drivingSec)
        assertClose((15.0 + 30.0) * 1.0 / 3600.0, afterCruise.distanceKm)
        assertEquals(30.0, afterCruise.maxSpeedKph, 0.0)
        // Distance accrued only while moving; average is over all active time (3 s incl. idle) = 15 km/h.
        assertEquals(15.0, afterCruise.avgSpeedKph()!!, 1e-9)
    }

    @Test fun duplicateAndOutOfOrderSamplesAreIgnored() {
        val t = TripTracker()
        t.onTelemetry(1_000, sample(800.0, 0.0))
        t.onTelemetry(1_800, sample(800.0, 0.0))
        t.onTelemetry(2_800, sample(800.0, 0.0))
        val once = t.snapshot()!!
        t.onTelemetry(2_800, sample(900.0, 10.0))
        t.onTelemetry(2_000, sample(900.0, 10.0))
        assertEquals(once, t.snapshot()!!)
    }

    @Test fun engineOffRequiresDebounceAndFinalizesOnce() {
        val t = TripTracker()
        t.onTelemetry(1_000, sample(800.0, 0.0))
        t.onTelemetry(1_800, sample(800.0, 0.0))
        t.onTelemetry(2_800, sample(800.0, 0.0, lph = 0.8, idle = true))
        t.onTelemetry(3_800, sample(2000.0, 40.0, lph = 2.0))
        // Brief RPM drop is ignored and does not end the trip.
        assertNull(t.onTelemetry(4_000, sample(0.0, 20.0)).ended)
        val resumed = t.onTelemetry(5_000, sample(1800.0, 40.0, lph = 2.0))
        assertNull(resumed.ended)
        assertNotNull(t.snapshot())
        // Gap from 4000 to 5000 was a brief glitch: engine off timer reset, integration gap 1s counted.
        val beforeOff = t.snapshot()!!
        assertClose(2.2, beforeOff.drivingSec)
        assertClose(1.0, beforeOff.idleSec)

        assertNull(t.onTelemetry(6_000, sample(0.0, 0.0)).ended)
        assertNull(t.onTelemetry(9_500, sample(0.0, 0.0)).ended) // 3.5 s < 4 s debounce
        val endSignal = t.onTelemetry(10_200, sample(0.0, 0.0))
        val done = endSignal.ended
        assertNotNull(done)
        assertNull(endSignal.state)
        assertNull(t.snapshot())
        assertTrue(done!!.distanceKm > 0.0)
        assertEquals(done.startedAtMs, 1_000L)
        assertEquals(done.fuelProvenance, FuelProvenance.ECU_MEASURED)
        assertEquals(done.fuelMethod, FuelMethod.ECU_FUEL_RATE)
        assertTrue(done.avgKmPerL != null && done.avgKmPerL!! > 0.0)
        assertTrue(done.dataQualityNote.contains("%"))
        // Subsequent engine-off samples do not emit the trip again.
        assertNull(t.onTelemetry(11_000, sample(0.0, 0.0)).ended)
    }

    @Test fun unavailableSpeedAddsNoInventedDistance() {
        val t = TripTracker()
        t.onTelemetry(1_000, sample(800.0, null))
        t.onTelemetry(1_800, sample(800.0, null))
        t.onTelemetry(2_800, sample(1800.0, null, lph = 2.4))
        t.onTelemetry(3_800, sample(1800.0, null, lph = 2.4))
        val s = t.snapshot()!!
        assertEquals(0.0, s.distanceKm, 0.0)
        assertEquals(0.0, s.drivingSec, 0.0)
        assertClose(2.0, s.unclassifiedSec)
        assertClose(0.0, s.maxSpeedKph)
        assertClose(2.4 * 2.0 / 3600.0, s.fuelUsedL)
        assertNull(s.avgSpeedKph())
    }

    @Test fun unavailableFuelDoesNotFabricateConsumption() {
        val t = TripTracker()
        val noFuel = sample(1800.0, 40.0, lph = null, provenance = FuelProvenance.UNAVAILABLE, method = FuelMethod.NONE)
        t.onTelemetry(1_000, noFuel)
        t.onTelemetry(1_800, noFuel)
        t.onTelemetry(2_800, noFuel)
        t.onTelemetry(3_800, noFuel)
        val s = t.snapshot()!!
        assertEquals(0.0, s.fuelUsedL, 0.0)
        assertEquals(0.0, s.validFuelSec, 0.0)
        assertClose(2.0, s.unavailableSec)
        assertTrue(s.distanceKm > 0.0)
        assertNull(s.avgKmPerL())
        assertEquals(0.0, s.validFuelFraction(), 0.0)
        assertEquals(FuelProvenance.UNAVAILABLE, s.estimatedProvenance())
        assertEquals(FuelMethod.NONE, s.estimatedMethod())
    }

    @Test fun temporaryDisconnectionPausesIntegrationWithoutSplittingTrip() {
        val t = TripTracker()
        t.onTelemetry(1_000, sample(800.0, 0.0))
        t.onTelemetry(1_800, sample(800.0, 0.0))
        t.onTelemetry(2_800, sample(1800.0, 30.0, lph = 2.0))
        t.onTelemetry(3_800, sample(1800.0, 30.0, lph = 2.0))
        val before = t.snapshot()!!

        val lost = t.onTelemetry(5_000, sample(null, null, connected = false, fresh = false))
        assertTrue(lost.connectionLost)
        assertNotNull(lost.state)
        assertNull(lost.ended)
        assertEquals(before.distanceKm, lost.state!!.distanceKm, 0.0)
        assertEquals(1, lost.state!!.interruptions)
        // Repeated unavailable samples count one interruption only.
        val stillLost = t.onTelemetry(6_000, sample(null, null, connected = false, fresh = false))
        assertFalse(stillLost.connectionLost)
        assertEquals(1, stillLost.state!!.interruptions)
        // Stale-but-connected data is equally unusable.
        assertFalse(t.onTelemetry(6_500, sample(1800.0, 30.0, fresh = false)).connectionLost)
        assertEquals(1, t.snapshot()!!.interruptions)

        // Reconnect: first fresh sample re-establishes a baseline; the outage gap is not integrated.
        t.onTelemetry(10_000, sample(1800.0, 30.0, lph = 2.0))
        assertEquals(before.distanceKm, t.snapshot()!!.distanceKm, 1e-12)
        assertEquals(before.fuelUsedL, t.snapshot()!!.fuelUsedL, 1e-12)
        t.onTelemetry(11_000, sample(1800.0, 30.0, lph = 2.0))
        val after = t.snapshot()!!
        assertClose(before.distanceKm + 30.0 / 3600.0, after.distanceKm)
        assertClose(before.fuelUsedL + 2.0 / 3600.0, after.fuelUsedL)
        assertEquals(1, after.interruptions)
        assertEquals(before.startedAtMs, after.startedAtMs)
    }

    @Test fun largeGapInsideConnectedSessionDropsUnknownInterval() {
        val t = TripTracker()
        t.onTelemetry(1_000, sample(800.0, 0.0))
        t.onTelemetry(1_800, sample(800.0, 0.0))
        t.onTelemetry(2_800, sample(1800.0, 50.0, lph = 2.0))
        val before = t.snapshot()!!
        // Next fresh sample arrives 5 s later (> 3.5 s max integration gap).
        t.onTelemetry(7_800, sample(1800.0, 50.0, lph = 2.0))
        val after = t.snapshot()!!
        assertEquals(before.distanceKm, after.distanceKm, 0.0)
        assertEquals(before.fuelUsedL, after.fuelUsedL, 0.0)
        assertEquals(before.drivingSec, after.drivingSec, 0.0)
        assertEquals(7_800L, after.updatedAtMs)
    }

    @Test fun mixedFuelMethodsPickDominantProvenanceAndConfidence() {
        val t = TripTracker()
        t.onTelemetry(1_000, sample(800.0, 0.0, lph = 0.8, provenance = FuelProvenance.CALCULATED, method = FuelMethod.MAF))
        t.onTelemetry(1_800, sample(800.0, 0.0, lph = 0.8, provenance = FuelProvenance.CALCULATED, method = FuelMethod.MAF))
        // First sample is baseline; next two seconds use ECU measured; later two use estimated speed-density.
        t.onTelemetry(2_800, sample(1800.0, 30.0, lph = 2.0, provenance = FuelProvenance.ECU_MEASURED, method = FuelMethod.ECU_FUEL_RATE))
        t.onTelemetry(3_800, sample(1800.0, 30.0, lph = 2.0, provenance = FuelProvenance.ECU_MEASURED, method = FuelMethod.ECU_FUEL_RATE))
        t.onTelemetry(4_800, sample(1800.0, 30.0, lph = 2.2, provenance = FuelProvenance.ESTIMATED, method = FuelMethod.SPEED_DENSITY))
        val s = t.snapshot()!!
        assertClose(3.0, s.validFuelSec)
        assertClose(2.0, s.ecuSec)
        assertClose(1.0, s.sdSec)
        assertEquals(0.0, s.mafSec, 0.0)
        assertEquals(FuelProvenance.ESTIMATED, s.estimatedProvenance()) // 2/3 ECU, 1/3 estimated; not >=90% ECU
        assertEquals(FuelMethod.ECU_FUEL_RATE, s.estimatedMethod())
    }

    @Test fun provenanceDominanceRules() {
        assertEquals(FuelProvenance.UNAVAILABLE, TripTracker.dominantProvenance(0.0, 0.0, 0.0, 0.0))
        assertEquals(FuelProvenance.ECU_MEASURED, TripTracker.dominantProvenance(9.5, 0.2, 0.3, 10.0))
        assertEquals(FuelProvenance.CALCULATED, TripTracker.dominantProvenance(2.0, 5.0, 3.0, 10.0))
        assertEquals(FuelProvenance.ESTIMATED, TripTracker.dominantProvenance(2.0, 3.0, 5.0, 10.0))
        assertEquals(FuelMethod.NONE, TripTracker.dominantMethod(0.0, 0.0, 0.0))
        assertEquals(FuelMethod.MAF, TripTracker.dominantMethod(1.0, 5.0, 3.0))
        assertEquals(FuelMethod.SPEED_DENSITY, TripTracker.dominantMethod(1.0, 3.0, 5.0))
        assertEquals(FuelMethod.ECU_FUEL_RATE, TripTracker.dominantMethod(5.0, 3.0, 2.0))
    }

    @Test fun processRecoveryWithSameEngineKeepsTripIntact() {
        val t = TripTracker()
        t.onTelemetry(1_000, sample(800.0, 0.0))
        t.onTelemetry(1_800, sample(800.0, 0.0))
        t.onTelemetry(2_800, sample(1800.0, 30.0, lph = 2.0))
        t.onTelemetry(3_800, sample(1800.0, 30.0, lph = 2.0))
        val saved = t.snapshot()!!

        val restarted = TripTracker()
        restarted.restore(saved)
        assertTrue(restarted.hasRecoveredTrip())
        // App reopens 20 s later while the same engine run continues (runtime 40 s at that point).
        val resumed = restarted.onTelemetry(23_800, sample(1800.0, 30.0, lph = 2.0, runtime = 40.0))
        assertNull(resumed.ended)
        val state = resumed.state!!
        assertEquals(saved.startedAtMs, state.startedAtMs)
        assertEquals(saved.distanceKm, state.distanceKm, 0.0) // reconnect baseline, no extrapolated gap
        assertEquals(0, state.interruptions) // process death is not itself counted as link loss
        restarted.onTelemetry(24_800, sample(1800.0, 30.0, lph = 2.0, runtime = 41.0))
        assertClose(saved.distanceKm + 30.0 / 3600.0, restarted.snapshot()!!.distanceKm)
        assertFalse(restarted.hasRecoveredTrip())
    }

    @Test fun recoveredTripFinalizesAtLastKnownSampleWhenEngineOffObserved() {
        val t = TripTracker()
        t.onTelemetry(1_000, sample(800.0, 0.0))
        t.onTelemetry(1_800, sample(800.0, 0.0))
        t.onTelemetry(2_800, sample(1800.0, 30.0, lph = 2.0))
        t.onTelemetry(3_800, sample(1800.0, 30.0, lph = 2.0))
        val saved = t.snapshot()!!
        val nextDay = TripTracker()
        nextDay.restore(saved)
        // App opens much later with ignition off; engine-off debounce ends the persisted trip at its last sample.
        assertNull(nextDay.onTelemetry(1_000_000, sample(0.0, 0.0)).ended)
        val done = nextDay.onTelemetry(1_005_000, sample(0.0, 0.0)).ended
        assertNotNull(done)
        assertEquals(saved.updatedAtMs, done!!.endedAtMs)
        assertEquals(saved.startedAtMs, done.startedAtMs)
        assertEquals(TripStatus.INTERRUPTED, done.status)
        assertTrue(done.dataQualityNote.contains("recovered", ignoreCase = true))
        assertNull(nextDay.snapshot())
    }

    @Test fun newIgnitionDetectedByEngineRuntimeRotatesTrip() {
        val t = TripTracker()
        t.onTelemetry(1_000, sample(800.0, 0.0))
        t.onTelemetry(1_800, sample(800.0, 0.0))
        t.onTelemetry(2_800, sample(1800.0, 30.0, lph = 2.0))
        t.onTelemetry(3_800, sample(1800.0, 30.0, lph = 2.0))
        val saved = t.snapshot()!! // updatedAt 3800

        val restarted = TripTracker()
        restarted.restore(saved)
        // Hours later, engine has only been running 120 s: this is a new ignition cycle.
        val now = 3_600_000L
        val signal = restarted.onTelemetry(now, sample(900.0, 0.0, runtime = 120.0))
        val finished = signal.ended
        assertNotNull(finished)
        assertEquals(saved.updatedAtMs, finished!!.endedAtMs)
        assertEquals(TripStatus.INTERRUPTED, finished.status)
        assertTrue(signal.started)
        val fresh = signal.state!!
        assertEquals(now - 120_000L, fresh.startedAtMs)
        assertEquals(0.0, fresh.distanceKm, 0.0)
        assertEquals(0.0, fresh.fuelUsedL, 0.0)
        assertEquals(0, fresh.interruptions)
        // And the new trip accumulates from its own baseline.
        restarted.onTelemetry(now + 1_000, sample(900.0, 0.0, lph = 0.8, idle = true, runtime = 121.0))
        assertClose(0.8 / 3600.0, restarted.snapshot()!!.fuelUsedL)
        assertClose(1.0, restarted.snapshot()!!.idleSec)
    }

    @Test fun finishParkedFinalizesCurrentTripAndClearDiscards() {
        val t = TripTracker()
        t.onTelemetry(1_000, sample(800.0, 0.0))
        t.onTelemetry(1_800, sample(800.0, 0.0))
        t.onTelemetry(2_800, sample(1800.0, 25.0, lph = 2.0))
        val done = t.finishParked(3_800)
        assertNotNull(done)
        assertNull(t.snapshot())
        assertNull(t.finishParked(4_000))

        val t2 = TripTracker()
        t2.onTelemetry(1_000, sample(800.0, 0.0))
        t2.onTelemetry(1_800, sample(800.0, 0.0))
        assertNotNull(t2.snapshot())
        t2.clear()
        assertNull(t2.snapshot())
        assertNull(t2.finishParked(2_000))
    }

    @Test fun fuelCutAndLowValidFractionReduceConfidence() {
        val t = TripTracker()
        // First sample baseline, then one second of fuel cut contributes 0 L but counts valid fuel time.
        t.onTelemetry(1_000, sample(800.0, 0.0))
        t.onTelemetry(1_800, sample(800.0, 0.0))
        t.onTelemetry(2_800, sample(1800.0, 50.0, lph = 0.0, cut = true, provenance = FuelProvenance.ESTIMATED, method = FuelMethod.MAF))
        val s = t.snapshot()!!
        assertEquals(0.0, s.fuelUsedL, 0.0)
        assertClose(1.0, s.validFuelSec)
        assertEquals(0.0, s.idleFuelL, 0.0)
        val done = t.finishParked(2_800)!!
        assertTrue(done.dataQualityNote.contains("%"))
        // Estimated-provenance cut counts as valid fuel time with LOW base confidence.
        assertEquals(Confidence.LOW, done.confidence)
    }

    @Test fun normalCompletedTripIsNotMarkedInterrupted() {
        val t = TripTracker()
        t.onTelemetry(1_000, sample(800.0, 0.0))
        t.onTelemetry(1_800, sample(800.0, 0.0))
        t.onTelemetry(2_800, sample(1800.0, 25.0, lph = 2.0))
        val done = t.finishParked(3_800)
        assertNotNull(done)
        assertEquals(TripStatus.COMPLETED, done!!.status)
        assertFalse(done.dataQualityNote.contains("recovered", ignoreCase = true))
    }
}
