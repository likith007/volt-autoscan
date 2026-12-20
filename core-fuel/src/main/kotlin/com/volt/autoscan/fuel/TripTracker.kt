package com.volt.autoscan.fuel

import kotlin.math.max
import kotlin.math.min

/** Durable state of an unfinished trip. All durations are seconds, distance km, fuel litres, cost in profile currency. */
data class TripState(
    val startedAtMs: Long,
    val updatedAtMs: Long,
    val drivingSec: Double = 0.0,
    val idleSec: Double = 0.0,
    val unclassifiedSec: Double = 0.0,
    val distanceKm: Double = 0.0,
    val fuelUsedL: Double = 0.0,
    val idleFuelL: Double = 0.0,
    val maxSpeedKph: Double = 0.0,
    val estimatedCost: Double = 0.0,
    val interruptions: Int = 0,
    val validFuelSec: Double = 0.0,
    val ecuSec: Double = 0.0,
    val mafSec: Double = 0.0,
    val sdSec: Double = 0.0,
    val unavailableSec: Double = 0.0,
    val ecuMethodSec: Double = 0.0,
    val mafMethodSec: Double = 0.0,
    val sdMethodSec: Double = 0.0
) {
    val activeSec: Double get() = drivingSec + idleSec + unclassifiedSec
    val fuelMeasuredSec: Double get() = ecuSec + mafSec + sdSec

    fun durationSec(nowMs: Long = updatedAtMs): Double = max(0.0, (nowMs - startedAtMs) / 1000.0)
    fun avgSpeedKph(nowMs: Long = updatedAtMs): Double? =
        if (activeSec > 0.0 && distanceKm > 0.0) distanceKm / (activeSec / 3600.0) else null
    fun avgKmPerL(): Double? = if (fuelUsedL > 0.001 && distanceKm > 0.01) distanceKm / fuelUsedL else null
    fun estimatedProvenance(): FuelProvenance = TripTracker.dominantProvenance(ecuSec, mafSec, sdSec, validFuelSec)
    fun estimatedMethod(): FuelMethod = TripTracker.dominantMethod(ecuMethodSec, mafMethodSec, sdMethodSec)
    fun validFuelFraction(): Double = if (activeSec > 0.0) (validFuelSec / activeSec).coerceIn(0.0, 1.0) else 0.0
}

enum class TripStatus(val label: String) { COMPLETED("Completed"), INTERRUPTED("Interrupted — recovered") }

data class CompletedTrip(
    val startedAtMs: Long,
    val endedAtMs: Long,
    val durationSec: Double,
    val drivingSec: Double,
    val idleSec: Double,
    val unclassifiedSec: Double,
    val distanceKm: Double,
    val avgSpeedKph: Double?,
    val maxSpeedKph: Double,
    val fuelUsedL: Double,
    val idleFuelL: Double,
    val avgKmPerL: Double?,
    val estimatedCost: Double,
    val connectionInterruptions: Int,
    val fuelProvenance: FuelProvenance,
    val fuelMethod: FuelMethod,
    val confidence: Confidence,
    val fuelValidFraction: Double,
    val dataQualityNote: String,
    /** INTERRUPTED means the session was recovered from durable incremental state after a process/service interruption. */
    val status: TripStatus = TripStatus.COMPLETED
)

data class TripTelemetry(
    val connected: Boolean,
    val sampleFresh: Boolean,
    val rpm: Double?,
    val speedKph: Double?,
    val fuel: FuelResult,
    val fuelPricePerLitre: Double,
    /** Optional PID 0x1F engine run time; lets a recovered trip notice a brand-new ignition cycle. */
    val engineRuntimeSec: Double? = null,
)

data class TripSignal(
    val state: TripState? = null,
    val started: Boolean = false,
    val ended: CompletedTrip? = null,
    val connectionLost: Boolean = false
)

/**
 * Persistent trip state machine. Engine start/stop are debounced from RPM; distance uses OBD speed only.
 * Temporary disconnections pause integration without splitting or discarding the trip.
 */
class TripTracker(
    private val engineStartDebounceMs: Long = 700L,
    private val engineOffDebounceMs: Long = 4000L,
    private val maxIntegrationGapMs: Long = 3500L
) {
    var active: TripState? = null
        private set
    private var engineOnSinceMs: Long? = null
    private var engineOffSinceMs: Long? = null
    private var lastSampleAtMs: Long? = null
    private var lastSampleRpm: Double? = null
    private var previousSpeedKph: Double? = null
    private var disconnectCounted = false
    private var lastEventAtMs: Long = Long.MIN_VALUE
    private var recovered = false

    fun restore(state: TripState) {
        active = state
        engineOnSinceMs = null
        engineOffSinceMs = null
        lastSampleAtMs = null
        lastSampleRpm = null
        previousSpeedKph = null
        disconnectCounted = false
        lastEventAtMs = Long.MIN_VALUE
        recovered = true
    }

    fun hasRecoveredTrip(): Boolean = recovered && active != null

    fun snapshot(): TripState? = active

    fun clear() {
        active = null; engineOnSinceMs = null; engineOffSinceMs = null; lastSampleAtMs = null
        lastSampleRpm = null; previousSpeedKph = null; disconnectCounted = false; recovered = false
    }

    /**
     * Feed a telemetry sample. Safe to call repeatedly with the same timestamp (duplicate events are ignored
     * for integration). Never call with fabricated/default readings; pass null for unavailable sensors.
     */
    fun onTelemetry(nowMs: Long, t: TripTelemetry): TripSignal {
        if (nowMs <= lastEventAtMs) return TripSignal(state = active)
        lastEventAtMs = nowMs

        val fresh = t.connected && t.sampleFresh && t.rpm != null && t.rpm.isFinite()
        if (!fresh) return handleUnavailable(nowMs)

        disconnectCounted = false
        val rpm = t.rpm!!
        var started = false
        var ended: CompletedTrip? = null

        // Process-death recovery: if engine run time proves the engine was restarted after the
        // persisted trip ended, finish the old trip and start a fresh Current Session for this ignition.
        if (rpm > ENGINE_ON_RPM && active != null && recovered) {
            val runtime = t.engineRuntimeSec
            if (runtime != null && runtime.isFinite() && runtime in 0.0..604_800.0) {
                val engineStartAt = nowMs - (runtime * 1000.0).toLong()
                val current = active
                if (current != null && current.startedAtMs + 5_000L < engineStartAt && current.updatedAtMs < nowMs - 5_000L) {
                    val old = finalize(current.updatedAtMs)
                    val newStart = engineStartAt.coerceAtLeast(current.updatedAtMs).coerceAtMost(nowMs)
                    active = TripState(startedAtMs = newStart, updatedAtMs = nowMs)
                    lastSampleAtMs = nowMs
                    lastSampleRpm = null
                    previousSpeedKph = null
                    recovered = false
                    engineOnSinceMs = null
                    engineOffSinceMs = null
                    return TripSignal(state = active, started = true, ended = old)
                }
                // Same engine run reconnected after a temporary disconnect: keep the trip intact.
                recovered = false
            }
        }

        // Engine run detection, debounced to reject cranking/ignition noise and brief CAN glitches.
        if (rpm > ENGINE_ON_RPM) {
            engineOffSinceMs = null
            if (engineOnSinceMs == null) engineOnSinceMs = nowMs
            val confirmed = active != null || (nowMs - engineOnSinceMs!! >= engineStartDebounceMs)
            if (confirmed && active == null) {
                active = TripState(startedAtMs = engineOnSinceMs!!, updatedAtMs = nowMs)
                lastSampleAtMs = nowMs
                previousSpeedKph = null
                started = true
                recovered = false
            }
        } else if (rpm <= ENGINE_OFF_RPM) {
            engineOnSinceMs = null
            if (active != null) {
                if (engineOffSinceMs == null) engineOffSinceMs = nowMs
                val offFor = nowMs - engineOffSinceMs!!
                if (offFor >= engineOffDebounceMs) {
                    // A trip recovered from a previous process ended before the app was reopened.
                    val endAt = if (recovered && nowMs - active!!.updatedAtMs > engineOffDebounceMs) active!!.updatedAtMs else engineOffSinceMs!!
                    ended = finalize(max(active!!.updatedAtMs, endAt))
                    return TripSignal(state = null, ended = ended)
                }
            }
        } else {
            // RPM in an ambiguous band: do not start or end a trip.
        }

        val current = active
        if (current != null && rpm > ENGINE_OFF_RPM) {
            val updated = integrate(current, nowMs, t, rpm)
            active = updated
        }
        return TripSignal(state = active, started = started, ended = ended)
    }

    /** Explicitly finalize (for example, the user ends a parked session or the service is stopped while parked). */
    fun finishParked(nowMs: Long): CompletedTrip? {
        val current = active ?: return null
        val endAt = max(current.updatedAtMs, nowMs).let { if (nowMs - current.updatedAtMs > engineOffDebounceMs) current.updatedAtMs else nowMs }
        return finalize(endAt)
    }

    private fun handleUnavailable(nowMs: Long): TripSignal {
        val current = active ?: return TripSignal(null)
        lastSampleAtMs = null
        previousSpeedKph = null
        if (!disconnectCounted) {
            disconnectCounted = true
            val updated = current.copy(interruptions = current.interruptions + 1)
            active = updated
            return TripSignal(state = updated, connectionLost = true)
        }
        return TripSignal(state = current)
    }

    private fun integrate(s: TripState, nowMs: Long, t: TripTelemetry, rpm: Double): TripState {
        val last = lastSampleAtMs
        lastSampleAtMs = nowMs
        val previousRpm = lastSampleRpm
        lastSampleRpm = rpm
        if (last == null) {
            previousSpeedKph = validSpeed(t.speedKph)
            return s.copy(updatedAtMs = nowMs) // first fresh sample establishes a baseline, no invented interval
        }
        val dtMs = nowMs - last
        if (dtMs <= 0L) return s
        if (dtMs > maxIntegrationGapMs) {
            // Data gap inside a still-connected session: drop the unknown interval rather than extrapolate it.
            previousSpeedKph = validSpeed(t.speedKph)
            return s.copy(updatedAtMs = nowMs)
        }
        val dt = dtMs / 1000.0
        val speed = validSpeed(t.speedKph)
        val engineRunning = rpm > ENGINE_ON_RPM || (previousRpm != null && previousRpm > ENGINE_ON_RPM)

        var driving = s.drivingSec
        var idle = s.idleSec
        var unclassified = s.unclassifiedSec
        var distance = s.distanceKm
        var maxSpeed = s.maxSpeedKph
        var fuelUsed = s.fuelUsedL
        var idleFuel = s.idleFuelL
        var cost = s.estimatedCost
        var validFuel = s.validFuelSec
        var ecu = s.ecuSec
        var maf = s.mafSec
        var sd = s.sdSec
        var unavailable = s.unavailableSec
        var ecuMethod = s.ecuMethodSec
        var mafMethod = s.mafMethodSec
        var sdMethod = s.sdMethodSec

        val stationary = speed != null && speed < 1.0
        if (speed != null) {
            if (speed > maxSpeed) maxSpeed = speed
            val movingPart = if (speed >= 1.0) dt else 0.0
            if (!engineRunning) {
                unclassified += dt
            } else if (stationary) {
                idle += dt
            } else {
                driving += movingPart
                val prev = previousSpeedKph
                val avgSpeed = if (prev != null) (prev + speed) / 2.0 else speed
                distance += avgSpeed * dt / 3600.0
            }
            previousSpeedKph = speed
        } else {
            // No reliable speed: fuel/time still accumulate, but no distance is invented.
            unclassified += dt
            previousSpeedKph = null
        }

        val fuel = t.fuel
        val lph = fuel.litresPerHour
        if (engineRunning && fuel.available && lph != null && lph.isFinite() && lph in 0.0..200.0) {
            val deltaL = lph * dt / 3600.0
            fuelUsed += deltaL
            if (stationary && fuel.idle && !fuel.fuelCut) idleFuel += deltaL
            if (t.fuelPricePerLitre.isFinite() && t.fuelPricePerLitre in 0.01..1000.0) cost += deltaL * t.fuelPricePerLitre
            validFuel += dt
            when (fuel.provenance) {
                FuelProvenance.ECU_MEASURED -> ecu += dt
                FuelProvenance.CALCULATED -> maf += dt
                FuelProvenance.ESTIMATED -> sd += dt
                FuelProvenance.MANUAL, FuelProvenance.UNAVAILABLE -> unavailable += dt
            }
            when (fuel.method) {
                FuelMethod.ECU_FUEL_RATE -> ecuMethod += dt
                FuelMethod.MAF -> mafMethod += dt
                FuelMethod.SPEED_DENSITY -> sdMethod += dt
                FuelMethod.NONE -> Unit
            }
        } else if (engineRunning) {
            unavailable += dt
        }

        return s.copy(
            updatedAtMs = nowMs, drivingSec = driving, idleSec = idle, unclassifiedSec = unclassified,
            distanceKm = distance, fuelUsedL = fuelUsed, idleFuelL = idleFuel, maxSpeedKph = maxSpeed,
            estimatedCost = cost, validFuelSec = validFuel, ecuSec = ecu, mafSec = maf, sdSec = sd,
            unavailableSec = unavailable, ecuMethodSec = ecuMethod, mafMethodSec = mafMethod, sdMethodSec = sdMethod
        )
    }

    private fun finalize(endAtMs: Long): CompletedTrip? {
        val s = active ?: return null
        val end = max(s.startedAtMs, min(endAtMs, max(s.updatedAtMs, endAtMs)))
        val duration = max(0.0, (end - s.startedAtMs) / 1000.0)
        val validFraction = if (s.activeSec > 0.0) (s.validFuelSec / s.activeSec).coerceIn(0.0, 1.0) else 0.0
        val provenance = s.estimatedProvenance()
        val method = s.estimatedMethod()
        val confidence = when {
            s.validFuelSec <= 0.0 || validFraction < 0.30 -> Confidence.NONE
            provenance == FuelProvenance.UNAVAILABLE -> Confidence.NONE
            else -> {
                val base = when (provenance) {
                    FuelProvenance.ECU_MEASURED -> Confidence.HIGH
                    FuelProvenance.CALCULATED -> Confidence.MEDIUM
                    FuelProvenance.ESTIMATED -> Confidence.LOW
                    FuelProvenance.MANUAL, FuelProvenance.UNAVAILABLE -> Confidence.NONE
                }
                when {
                    validFraction >= 0.95 && s.interruptions == 0 -> base
                    validFraction >= 0.75 -> downgrade(base)
                    else -> Confidence.LOW
                }
            }
        }
        val status = if (recovered) TripStatus.INTERRUPTED else TripStatus.COMPLETED
        val note = buildString {
            append("Fuel data valid for ${(validFraction * 100).toInt()}% of running time")
            if (status == TripStatus.INTERRUPTED) append("; recovered after an app/service interruption — only persisted samples are included, no totals were fabricated")
            if (s.interruptions > 0) append("; ${s.interruptions} connection interruption(s)")
            if (s.unclassifiedSec > 0.5) append("; speed unavailable for ${s.unclassifiedSec.toInt()} s (no distance added)")
        }
        val completed = CompletedTrip(
            startedAtMs = s.startedAtMs, endedAtMs = s.updatedAtMs.coerceAtLeast(end), durationSec = duration,
            drivingSec = s.drivingSec, idleSec = s.idleSec, unclassifiedSec = s.unclassifiedSec,
            distanceKm = s.distanceKm, avgSpeedKph = s.avgSpeedKph(), maxSpeedKph = s.maxSpeedKph,
            fuelUsedL = s.fuelUsedL, idleFuelL = s.idleFuelL, avgKmPerL = s.avgKmPerL(),
            estimatedCost = s.estimatedCost, connectionInterruptions = s.interruptions,
            fuelProvenance = provenance, fuelMethod = method, confidence = confidence,
            fuelValidFraction = validFraction, dataQualityNote = note, status = status
        )
        active = null; engineOnSinceMs = null; engineOffSinceMs = null; lastSampleAtMs = null
        lastSampleRpm = null; previousSpeedKph = null; disconnectCounted = false; recovered = false
        return completed
    }

    private fun validSpeed(speed: Double?): Double? = speed?.takeIf { it.isFinite() && it in 0.0..400.0 }

    private fun downgrade(c: Confidence): Confidence = when (c) {
        Confidence.HIGH -> Confidence.MEDIUM
        Confidence.MEDIUM -> Confidence.LOW
        else -> Confidence.LOW
    }

    companion object {
        const val ENGINE_ON_RPM = 400.0
        const val ENGINE_OFF_RPM = 50.0

        fun dominantProvenance(ecuSec: Double, mafSec: Double, sdSec: Double, validSec: Double): FuelProvenance {
            if (validSec <= 0.0) return FuelProvenance.UNAVAILABLE
            return when {
                ecuSec >= validSec * 0.9 -> FuelProvenance.ECU_MEASURED
                sdSec > mafSec && sdSec >= ecuSec -> FuelProvenance.ESTIMATED
                mafSec > 0.0 -> FuelProvenance.CALCULATED
                else -> FuelProvenance.ESTIMATED
            }
        }

        fun dominantMethod(ecu: Double, maf: Double, sd: Double): FuelMethod = when {
            ecu <= 0.0 && maf <= 0.0 && sd <= 0.0 -> FuelMethod.NONE
            ecu >= maf && ecu >= sd -> FuelMethod.ECU_FUEL_RATE
            maf >= sd -> FuelMethod.MAF
            else -> FuelMethod.SPEED_DENSITY
        }
    }
}
