package com.volt.autoscan.telemetry

import com.volt.autoscan.AppSettings
import com.volt.autoscan.VehicleFuelKind
import com.volt.autoscan.data.AlertEventEntity
import com.volt.autoscan.data.DtcRecordEntity
import com.volt.autoscan.data.DtcScanEntity
import com.volt.autoscan.data.DtcScanWithRecords
import com.volt.autoscan.data.HealthSnapshotEntity
import com.volt.autoscan.data.VoltRepository
import com.volt.autoscan.fuel.CompletedTrip
import com.volt.autoscan.fuel.Confidence
import com.volt.autoscan.fuel.DisplaySmoother
import com.volt.autoscan.fuel.DriveLockState
import com.volt.autoscan.fuel.FuelCalculator
import com.volt.autoscan.fuel.FuelMethod
import com.volt.autoscan.fuel.FuelProvenance
import com.volt.autoscan.fuel.FuelResult
import com.volt.autoscan.fuel.HealthAssessment
import com.volt.autoscan.fuel.TripSignal
import com.volt.autoscan.fuel.TripTelemetry
import com.volt.autoscan.fuel.TripTracker
import com.volt.autoscan.obd.DiagnosticOperations
import com.volt.autoscan.obd.ObdException
import com.volt.autoscan.obd.ObdSessionManager
import com.volt.autoscan.obd.Reliability
import com.volt.autoscan.obd.SessionState
import com.volt.autoscan.store.SettingsStore
import com.volt.autoscan.telemetry.TripPersistence.toEntity
import com.volt.autoscan.telemetry.TripPersistence.toTripState
import com.volt.autoscan.theme.ThemeController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class Trend { RISING, FALLING, STEADY, NONE }

data class FuelUiState(
    val fuel: FuelResult = FuelResult(null, FuelProvenance.UNAVAILABLE, Confidence.NONE, FuelMethod.NONE),
    val smoothedLph: Double? = null,
    val trend: Trend = Trend.NONE,
    val kmPerL: Double? = null,
    val lPer100Km: Double? = null,
    /** Safety gate for manual Mode 04 DTC clearing only; never used for vehicle management. */
    val driveLock: DriveLockState = DriveLockState(
        true, "Trouble-code clearing needs a fresh 0–5 km/h speed reading. Vehicle management is never speed-locked."
    ),
    val speedKph: Double? = null,
    val telemetryFresh: Boolean = false,
    val updatedAtMs: Long = 0L,
    val staleKeys: Set<String> = emptySet(),
    val fuelLevelPercent: Double? = null,
    /** True while the isolated DEMO MODE simulation is active; no Room writes occur. */
    val demoMode: Boolean = false,
)

data class ScanUiState(
    val latestScanAtMs: Long? = null,
    val latestScanAvailable: Boolean = false,
    val records: List<DtcRecordEntity> = emptyList(),
    val freezeFrameAvailable: Boolean = false,
    val freezeFrameText: String? = null,
    val warnings: String = "",
    val lastClearAtMs: Long? = null,
)

sealed interface DiagnosticOutcome {
    data class Success(val message: String) : DiagnosticOutcome
    data class Failure(val message: String) : DiagnosticOutcome
}

/**
 * Single telemetry pipeline for the whole app. At 4 Hz it converts validated OBD measurements
 * into fuel results (hierarchy + provenance), the Mode 04 clearing safety state, trip integration with durable
 * persistence, health assessment, passive alerts and stealth auto-wake. UI screens only observe
 * these StateFlows, so every screen sees exactly the same numbers.
 *
 * All mutable state, trip restoration/persistence and diagnostic actions are serialized by one
 * mutex. Every write is explicitly scoped to the vehicle active when the operation started, so a
 * vehicle switch can never leak trips, DTC scans, health snapshots or alerts into another vehicle.
 */
class TelemetryCoordinator(
    private val sessionManager: ObdSessionManager,
    private val repository: VoltRepository,
    private val settingsStore: SettingsStore,
    private val themeController: ThemeController,
    private val scope: CoroutineScope,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val onAlertEvent: (ActiveAlert, Long) -> Unit = { _, _ -> },
    private val onActiveAlertsChanged: (Set<String>) -> Unit = {},
    private val tickMs: Long = 250L,
) {
    private val smoother = DisplaySmoother(alpha = 0.25, maxGapMs = 2_500L)
    private val tracker = TripTracker()
    private val alertTracker = AlertTracker()
    private val stateMutex = Mutex()
    private val startLock = Any()

    private var previousSmoothed: Double? = null
    @Volatile
    private var started = false
    private var initialized = false
    private var currentVehicleId: Long = -1L
    private var lastTripPersistAt = 0L
    private var lastHealthSavedSignature: String? = null
    private var lastHealthSavedAt = 0L
    private var lastAlertKeys: Set<String> = emptySet()
    private var latestScans: List<DtcScanWithRecords> = emptyList()
    private data class PendingCompletion(val vehicleId: Long, val atMs: Long, val trip: CompletedTrip)

    // Completed trips waiting for a durable write. A single slot could silently overwrite an
    // earlier failed save if another trip ends before the database recovers; keep a small ordered
    // queue instead. The bound prevents unbounded memory growth during a long storage outage.
    private val pendingCompletions = ArrayDeque<PendingCompletion>()

    private val _fuelUi = MutableStateFlow(FuelUiState())
    val fuelUi: StateFlow<FuelUiState> = _fuelUi.asStateFlow()

    private val _activeTrip = MutableStateFlow<com.volt.autoscan.fuel.TripState?>(null)
    val activeTrip: StateFlow<com.volt.autoscan.fuel.TripState?> = _activeTrip.asStateFlow()

    private val _health = MutableStateFlow<HealthAssessment?>(null)
    val health: StateFlow<HealthAssessment?> = _health.asStateFlow()

    private val _scan = MutableStateFlow(ScanUiState())
    val scan: StateFlow<ScanUiState> = _scan.asStateFlow()

    private val _alerts = MutableStateFlow<List<ActiveAlert>>(emptyList())
    val alerts: StateFlow<List<ActiveAlert>> = _alerts.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private val _lastActionMessage = MutableStateFlow<String?>(null)
    val lastActionMessage: StateFlow<String?> = _lastActionMessage.asStateFlow()

    /** Completed trip emitted only after it was durably written to Room; consumed by the summary overlay. */
    private val _tripSummary = MutableStateFlow<CompletedTrip?>(null)
    val tripSummary: StateFlow<CompletedTrip?> = _tripSummary.asStateFlow()
    fun clearTripSummary() { _tripSummary.value = null }

    fun clearActionMessage() { _lastActionMessage.value = null }

    fun isStarted(): Boolean = started

    fun start() {
        synchronized(startLock) {
            if (started) return
            started = true
        }
        scope.launch {
            try {
                repository.ensureInitialized()
            } catch (_: Exception) {
                // The loop below keeps retrying the active-vehicle check on every tick.
            }
            stateMutex.withLock {
                try {
                    val id = repository.activeVehicleId.value
                    if (repository.getVehicle(id) != null) {
                        currentVehicleId = id
                        settingsStore.syncVehicle(repository.getVehicle(id))
                        restoreVehicleStateLocked(id)
                        initialized = true
                    }
                } catch (_: Exception) {
                    initialized = false
                }
            }
            while (isActive) {
                val now = clock()
                try {
                    stateMutex.withLock {
                        ensureInitializedLocked()
                        if (initialized) {
                            syncActiveVehicleLocked()
                            tickLocked(now)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Keep the telemetry loop alive; individual DB writes are best-effort.
                }
                delay(tickMs)
            }
        }
    }

    private suspend fun ensureInitializedLocked() {
        if (initialized) return
        repository.ensureInitialized()
        val id = repository.activeVehicleId.value
        val vehicle = repository.getVehicle(id) ?: return
        currentVehicleId = id
        settingsStore.syncVehicle(vehicle)
        restoreVehicleStateLocked(id)
        initialized = true
    }

    /** Detects an active-vehicle change made outside the coordinator and swaps all state atomically. */
    private suspend fun syncActiveVehicleLocked() {
        val repoId = repository.activeVehicleId.value
        if (repoId != currentVehicleId) switchVehicleLocked(repoId)
    }

    private suspend fun switchVehicleLocked(newVehicleId: Long) {
        // Try to flush any completed trip belonging to the previous vehicle first. A still-active
        // in-memory snapshot is saved to the previous vehicle before clearing so switching never
        // drops the up-to-one-tick progress since the last durable save. Skip writes when the
        // previous vehicle was deleted, so a stale snapshot cannot recreate orphaned rows.
        flushPendingCompletedLocked()
        val previousId = currentVehicleId
        if (previousId > 0L) {
            val snapshot = tracker.snapshot()
            if (snapshot != null && repository.getVehicle(previousId) != null) {
                try {
                    repository.saveActiveTrip(previousId, snapshot.toEntity(previousId))
                } catch (_: Exception) {
                }
            }
        }
        val vehicle = repository.getVehicle(newVehicleId)
        if (vehicle == null) {
            // Active vehicle vanished; re-run initialization to pick a valid one next tick.
            initialized = false
            return
        }
        currentVehicleId = newVehicleId
        settingsStore.syncVehicle(vehicle)
        tracker.clear()
        smoother.reset()
        previousSmoothed = null
        lastTripPersistAt = 0L
        alertTracker.reset()
        lastHealthSavedSignature = null
        lastHealthSavedAt = 0L
        _fuelUi.value = FuelUiState()
        _health.value = null
        _alerts.value = emptyList()
        _activeTrip.value = null
        _tripSummary.value = null
        // Clears any active-alert notification from the previous vehicle.
        stayNotified(emptySet())
        restoreVehicleStateLocked(newVehicleId)
    }

    private suspend fun restoreVehicleStateLocked(vehicleId: Long) {
        try {
            repository.getActiveTrip(vehicleId)?.let { tracker.restore(it.toTripState()) }
        } catch (_: Exception) {
            // A corrupt active-trip row must not prevent the app from starting.
        }
        _activeTrip.value = tracker.snapshot()
        reloadScansLocked(vehicleId)
    }

    /** Ensures initialization and reconciles an external active-vehicle change before a scoped action. */
    private suspend fun activeVehicleIdLocked(): Long {
        ensureInitializedLocked()
        syncActiveVehicleLocked()
        if (!initialized) ensureInitializedLocked()
        return currentVehicleId
    }

    private suspend fun reloadScansLocked(vehicleId: Long) {
        latestScans = try {
            repository.getDtcScansWithRecords(vehicleId)
        } catch (_: Exception) {
            emptyList()
        }
        refreshScanState(latestScans)
    }

    private fun refreshScanState(scans: List<DtcScanWithRecords>) {
        val latest = scans.firstOrNull { !it.scan.clearEvent }
        val latestClear = scans.filter { it.scan.clearEvent }
            .maxWithOrNull(compareBy<DtcScanWithRecords> { it.scan.timestampMs }.thenBy { it.scan.id })
        val clearedSupersedesLatest = latestClear != null && (
            latest == null ||
                latestClear.scan.timestampMs > latest.scan.timestampMs ||
                (latestClear.scan.timestampMs == latest.scan.timestampMs && latestClear.scan.id > latest.scan.id)
            )
        _scan.value = if (clearedSupersedesLatest) {
            ScanUiState(
                latestScanAtMs = latest?.scan?.timestampMs,
                latestScanAvailable = false,
                records = emptyList(),
                freezeFrameAvailable = false,
                freezeFrameText = null,
                warnings = latestClear!!.scan.warnings,
                lastClearAtMs = latestClear.scan.timestampMs,
            )
        } else {
            ScanUiState(
                latestScanAtMs = latest?.scan?.timestampMs,
                latestScanAvailable = latest != null,
                records = latest?.records ?: emptyList(),
                freezeFrameAvailable = latest?.scan?.freezeFrameAvailable ?: false,
                freezeFrameText = latest?.records?.firstNotNullOfOrNull { rec -> rec.freezeFrame?.takeIf { it.isNotBlank() } }
                    ?: if (latest?.scan?.freezeFrameAvailable == true) "Freeze-frame response was present but no supported PID values were decoded." else null,
                warnings = latest?.scan?.warnings ?: "",
                lastClearAtMs = latestClear?.scan?.timestampMs,
            )
        }
    }

    /**
     * Saves queued completed trips in order. Entries for deleted vehicles are dropped instead of
     * being written back into a deleted vehicle's history. A failed write stops the queue at that
     * entry so a later tick retries it; newer entries are never discarded in its favour.
     */
    private suspend fun flushPendingCompletedLocked(): Boolean {
        while (pendingCompletions.isNotEmpty()) {
            val pending = pendingCompletions.first()
            val exists = try {
                repository.getVehicle(pending.vehicleId) != null
            } catch (_: Exception) {
                return false
            }
            if (!exists) {
                pendingCompletions.removeFirst()
                continue
            }
            try {
                repository.completeActiveTrip(pending.trip.toEntity(pending.atMs), pending.vehicleId)
            } catch (_: Exception) {
                return false
            }
            pendingCompletions.removeFirst()
            if (pending.vehicleId == currentVehicleId) _tripSummary.value = pending.trip
        }
        return true
    }

    private fun hasPendingCompletionFor(vehicleId: Long): Boolean =
        pendingCompletions.any { it.vehicleId == vehicleId }

    private fun stayNotified(keys: Set<String>) {
        if (keys == lastAlertKeys) return
        lastAlertKeys = keys
        try { onActiveAlertsChanged(keys) } catch (_: Exception) {}
    }

    private suspend fun tickLocked(now: Long) {
        val vehicleId = currentVehicleId
        val storedSettings = settingsStore.settings.value
        val demo = storedSettings.demoMode
        // DEMO MODE is fully isolated: default demo assumptions and simulated readings are used,
        // the active vehicle profile is ignored and every Room write below is skipped.
        val settings = if (demo) AppSettings() else storedSettings
        val monitoring = demo || sessionManager.state.value is SessionState.Monitoring
        val measurements = if (demo) DemoTelemetry.measurements(now) else sessionManager.measurements.value
        val sensors = if (demo) emptyList() else sessionManager.sensors.value
        val usable = TelemetryMapper.usable(measurements, now)
        val fuelInputs = TelemetryMapper.toFuelInputs(usable)
        val result = if (settings.fuelKind == VehicleFuelKind.PETROL) {
            FuelCalculator.calculate(fuelInputs, if (demo) com.volt.autoscan.fuel.FuelAssumptions() else settings.fuelAssumptions())
        } else {
            // Identity is known, but no validated type-specific fuel model exists yet. Never apply
            // petrol AFR/density assumptions to diesel, LPG, CNG, hybrid or electric entries.
            FuelResult(
                litresPerHour = null,
                provenance = FuelProvenance.UNAVAILABLE,
                confidence = Confidence.NONE,
                method = FuelMethod.NONE,
                notes = listOf("No validated fuel-rate model for ${settings.fuelKind.label} in this build."),
            )
        }
        val smoothed = if (result.available) smoother.push(result.litresPerHour, now) else {
            smoother.reset(); null
        }
        val trend = if (smoothed == null) {
            previousSmoothed = null
            Trend.NONE
        } else {
            val prev = previousSmoothed
            previousSmoothed = smoothed
            val eps = maxOf(0.03, smoothed * 0.01)
            when {
                prev == null -> Trend.STEADY
                smoothed - prev > eps -> Trend.RISING
                prev - smoothed > eps -> Trend.FALLING
                else -> Trend.STEADY
            }
        }
        val speed = usable.value(TelemetryMapper.PID_SPEED)
        val driveLock = TelemetryMapper.driveLock(measurements, now)
        val kmPerL = if (result.idle) null else FuelCalculator.kmPerLitre(speed, result.litresPerHour)
        val lPer100 = if (result.idle) null else FuelCalculator.lPer100Km(speed, result.litresPerHour)
        _fuelUi.value = FuelUiState(
            fuel = result, smoothedLph = smoothed, trend = trend, kmPerL = kmPerL, lPer100Km = lPer100,
            driveLock = driveLock, speedKph = speed, telemetryFresh = result.available,
            updatedAtMs = now, staleKeys = usable.staleKeys,
            fuelLevelPercent = usable.value(TelemetryMapper.PID_FUEL_LEVEL),
            demoMode = demo,
        )

        // --- Trip state machine ------------------------------------------------------------------
        if (demo) {
            _activeTrip.value = null
        } else {
            val tripTelemetry = TripTelemetry(
                connected = monitoring,
                sampleFresh = monitoring && usable.values.containsKey(TelemetryMapper.PID_RPM),
                rpm = usable.value(TelemetryMapper.PID_RPM),
                speedKph = speed,
                fuel = result,
                fuelPricePerLitre = settings.fuelPricePerLitre,
                engineRuntimeSec = usable.value(TelemetryMapper.PID_RUNTIME),
            )
            val signal: TripSignal = tracker.onTelemetry(now, tripTelemetry)
            val tripSnapshot = tracker.snapshot()
            _activeTrip.value = tripSnapshot
            signal.ended?.let { completed ->
                if (pendingCompletions.size >= MAX_PENDING_COMPLETIONS) {
                    // Storage has been unwritable for a long stretch; keep the most recent trips and
                    // drop the oldest queued item rather than growing memory without bound.
                    pendingCompletions.removeFirst()
                }
                pendingCompletions.addLast(PendingCompletion(vehicleId, now, completed))
                lastTripPersistAt = 0L
            }
            flushPendingCompletedLocked()
            // A failed save blocks active-trip writes for that same vehicle only: completeActiveTrip
            // clears the vehicle's active_trip row, so writing a newer snapshot before it commits
            // would let the delayed completion erase the new Current Session. Other vehicles may
            // still persist their own active session while an earlier vehicle's completion retries.
            val pendingForCurrentVehicle = hasPendingCompletionFor(vehicleId)
            if (signal.ended != null && !pendingForCurrentVehicle) {
                _activeTrip.value = null
            }
            if (!pendingForCurrentVehicle) {
                if (signal.started) {
                    if (tripSnapshot != null) persistActiveTrip(vehicleId, tripSnapshot)
                    lastTripPersistAt = now
                } else if (signal.ended == null && tripSnapshot != null) {
                    val interruptionsChanged = signal.connectionLost
                    if (interruptionsChanged || now - lastTripPersistAt >= 2_000L) {
                        persistActiveTrip(vehicleId, tripSnapshot)
                        lastTripPersistAt = now
                    }
                }
            }
        }

        // --- Health ------------------------------------------------------------------------------
        val scanState = _scan.value
        val hasLiveData = monitoring && (usable.values.isNotEmpty() || sensors.any {
            it.status == Reliability.WORKING || it.status == Reliability.UNRELIABLE
        })
        val assessment = if (hasLiveData || scanState.latestScanAvailable) {
            HealthMapper.compute(usable, sensors, scanState.records, scanState.latestScanAvailable, result.available)
        } else null
        _health.value = assessment
        if (assessment != null && !demo) persistHealthIfNeeded(assessment, now, vehicleId)

        // --- Passive alerts (live only; stale values are excluded by `usable`) ------------------
        val thresholds = AlertThresholds(
            coolantWarnC = settings.verifiedCoolantWarnC?.toDouble(),
            coolantCriticalC = settings.verifiedCoolantCriticalC?.toDouble(),
            voltageLowV = settings.voltageLowV, voltageHighV = settings.voltageHighV,
            rpmHigh = settings.verifiedRedlineRpm?.toDouble(),
        )
        val alerts = AlertEvaluator.evaluate(
            usable = usable, thresholds = thresholds,
            engineRunning = TelemetryMapper.engineRunning(usable),
            latestScanRecords = if (monitoring) scanState.records else emptyList(),
        ).distinctBy { it.key }
        _alerts.value = alerts
        if (demo) {
            alertTracker.update(alerts, now)
        } else {
            stayNotified(alerts.mapTo(LinkedHashSet()) { it.key })
            val newlyActive = alertTracker.update(alerts, now)
            for (alert in newlyActive) {
                try {
                    repository.addAlertEvent(
                        vehicleId,
                        AlertEventEntity(
                            timestampMs = now, key = alert.key, title = alert.title,
                            message = alert.message, severity = alert.level.name,
                        ),
                    )
                } catch (_: Exception) {
                }
                try {
                    onAlertEvent(alert, now)
                } catch (_: Exception) {
                }
            }
            if (alerts.isNotEmpty()) themeController.wake()
        }
    }

    private suspend fun persistActiveTrip(vehicleId: Long, state: com.volt.autoscan.fuel.TripState) {
        try {
            repository.saveActiveTrip(vehicleId, state.toEntity(vehicleId))
        } catch (_: Exception) {
        }
    }

    private suspend fun persistHealthIfNeeded(a: HealthAssessment, now: Long, vehicleId: Long) {
        // Never store an unverified score: a snapshot is a durable record and must not imply evidence
        // that was not available. Identical signatures are deduplicated, and distinct signatures are
        // rate-limited so a noisy sensor cannot flood history.
        if (!a.verified) return
        val signature = "${a.evidence}|${a.overall}|${a.confidence}|${a.confidencePercent}|" +
            "${a.criticalFaults.joinToString(";")}|${a.categories.joinToString(";") { "${it.area}:${it.score}" }}"
        if (signature == lastHealthSavedSignature) return
        val withinRateLimit = lastHealthSavedSignature != null && now - lastHealthSavedAt < HEALTH_SNAPSHOT_MIN_INTERVAL_MS
        if (withinRateLimit) return
        try {
            repository.addHealthSnapshot(vehicleId, HealthSnapshots.from(a, now))
            // Only remember the signature after a successful durable write so a failed save retries.
            lastHealthSavedSignature = signature
            lastHealthSavedAt = now
        } catch (_: Exception) {
        }
    }

    suspend fun scanDtc(): DiagnosticOutcome = stateMutex.withLock {
        if (_scanning.value) return@withLock DiagnosticOutcome.Failure("A diagnostic operation is already running.")
        if (sessionManager.state.value !is SessionState.Monitoring) {
            return@withLock DiagnosticOutcome.Failure("Not connected to a vehicle ECU. Connect an adapter with the ignition on first.")
        }
        _scanning.value = true
        try {
            if (settingsStore.settings.value.demoMode) {
                val msg = "DEMO MODE is active. Turn Demo Mode off in Settings to scan a real vehicle."
                _lastActionMessage.value = msg
                return@withLock DiagnosticOutcome.Failure(msg)
            }
            val vehicleId = activeVehicleIdLocked()
            if (vehicleId <= 0L) {
                val msg = "No active vehicle is available for a diagnostic scan."
                _lastActionMessage.value = msg
                return@withLock DiagnosticOutcome.Failure(msg)
            }
            val result = sessionManager.withDiagnostic { client -> DiagnosticOperations.scan(client, clock) }
            val ts = clock()
            val built = DtcMapper.build(result, ts)
            repository.recordDtcScan(
                vehicleId,
                DtcScanEntity(
                    timestampMs = ts, storedCount = built.storedCount, pendingCount = built.pendingCount,
                    permanentCount = built.permanentCount, freezeFrameAvailable = built.freezeFrameAvailable,
                    warnings = built.warnings, clearEvent = false,
                ),
                built.records,
            )
            if (repository.activeVehicleId.value == vehicleId && currentVehicleId == vehicleId) {
                reloadScansLocked(vehicleId)
                lastHealthSavedSignature = null // always capture a snapshot after a scan
                try { tickLocked(clock()) } catch (_: Exception) {}
            }
            val total = built.records.size
            val summary = "Scan complete: $total code(s) — stored ${built.storedCount}, pending ${built.pendingCount}, permanent ${built.permanentCount}" +
                if (built.freezeFrameAvailable) " · freeze frame captured" else ""
            _lastActionMessage.value = summary
            DiagnosticOutcome.Success(summary)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ObdException) {
            val msg = "Diagnostic scan failed: ${e.error.message}"
            _lastActionMessage.value = msg
            DiagnosticOutcome.Failure(msg)
        } catch (e: Exception) {
            val msg = "Diagnostic scan failed: ${e.message ?: "unknown error"}"
            _lastActionMessage.value = msg
            DiagnosticOutcome.Failure(msg)
        } finally {
            _scanning.value = false
        }
    }

    /** Manual Mode 04 clear. Never called automatically; requires fresh parked speed plus explicit UI confirmation. */
    suspend fun clearDtc(): DiagnosticOutcome = stateMutex.withLock {
        if (_scanning.value) return@withLock DiagnosticOutcome.Failure("A diagnostic operation is already running.")
        if (sessionManager.state.value !is SessionState.Monitoring) {
            return@withLock DiagnosticOutcome.Failure("Not connected to a vehicle ECU.")
        }
        _scanning.value = true
        try {
            if (settingsStore.settings.value.demoMode) {
                val msg = "DEMO MODE is active. Turn Demo Mode off in Settings to clear real trouble codes."
                _lastActionMessage.value = msg
                return@withLock DiagnosticOutcome.Failure(msg)
            }
            val vehicleId = activeVehicleIdLocked()
            if (vehicleId <= 0L) {
                val msg = "No active vehicle is available for DTC clearing."
                _lastActionMessage.value = msg
                return@withLock DiagnosticOutcome.Failure(msg)
            }
            var lockFailure: String? = null
            val outcome = sessionManager.withDiagnostic { client ->
                // Re-check the drive lock inside the diagnostic gate immediately before clearing.
                val lock = TelemetryMapper.driveLock(sessionManager.measurements.value, clock())
                if (lock.locked) {
                    lockFailure = "DTC clearing is locked for safety: ${lock.reason}"
                    null
                } else {
                    DiagnosticOperations.clear(client)
                }
            }
            if (outcome == null) {
                val msg = lockFailure ?: "DTC clearing could not start."
                _lastActionMessage.value = msg
                return@withLock DiagnosticOutcome.Failure(msg)
            }
            if (DiagnosticOperations.clearSucceeded(outcome)) {
                val ts = clock()
                repository.recordDtcScan(
                    vehicleId,
                    DtcScanEntity(
                        timestampMs = ts, storedCount = 0, pendingCount = 0, permanentCount = 0,
                        warnings = "User-confirmed Mode 04 clear executed. Permanent codes may remain until the ECU re-tests the fault.",
                        clearEvent = true,
                    ),
                    emptyList(),
                )
                if (repository.activeVehicleId.value == vehicleId && currentVehicleId == vehicleId) {
                    reloadScansLocked(vehicleId)
                    lastHealthSavedSignature = null
                    try { tickLocked(clock()) } catch (_: Exception) {}
                }
                val msg = "Mode 04 clear accepted by the ECU. Stored and pending codes were cleared; permanent codes may remain. Scan again after a drive cycle if the fault returns."
                _lastActionMessage.value = msg
                DiagnosticOutcome.Success(msg)
            } else {
                val msg = "The ECU did not confirm the Mode 04 clear (status: ${outcome.status.name}). Codes may not have been cleared."
                _lastActionMessage.value = msg
                DiagnosticOutcome.Failure(msg)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ObdException) {
            val msg = "DTC clear failed: ${e.error.message}"
            _lastActionMessage.value = msg
            DiagnosticOutcome.Failure(msg)
        } catch (e: Exception) {
            val msg = "DTC clear failed: ${e.message ?: "unknown error"}"
            _lastActionMessage.value = msg
            DiagnosticOutcome.Failure(msg)
        } finally {
            _scanning.value = false
        }
    }

    /** Discards the Current Session only; completed trips and totals are untouched. */
    suspend fun resetCurrentSession(): DiagnosticOutcome = stateMutex.withLock {
        val vehicleId = activeVehicleIdLocked()
        if (vehicleId <= 0L) {
            return@withLock DiagnosticOutcome.Failure("No active vehicle is available to reset the current session.")
        }
        try {
            repository.clearActiveTrip(vehicleId)
        } catch (e: Exception) {
            return@withLock DiagnosticOutcome.Failure("Could not clear the stored current session: ${e.message ?: "storage error"}")
        }
        if (currentVehicleId == vehicleId) {
            tracker.clear()
            _activeTrip.value = null
            smoother.reset()
            previousSmoothed = null
            lastTripPersistAt = 0L
        }
        DiagnosticOutcome.Success("Current session discarded. Completed trips and totals are unchanged.")
    }

    suspend fun resetTotals(): DiagnosticOutcome = stateMutex.withLock {
        val vehicleId = activeVehicleIdLocked()
        if (vehicleId <= 0L) {
            return@withLock DiagnosticOutcome.Failure("No active vehicle is available to reset totals.")
        }
        try {
            val count = repository.resetTotals(vehicleId)
            DiagnosticOutcome.Success("Totals reset. $count trip(s) remain in History but are excluded from future total sums.")
        } catch (e: Exception) {
            DiagnosticOutcome.Failure("Could not reset totals: ${e.message ?: "storage error"}")
        }
    }

    /** Switches the active vehicle under the coordinator lock so telemetry and history stay in step. */
    suspend fun setActiveVehicle(id: Long): Boolean = stateMutex.withLock {
        if (!repository.setActiveVehicle(id)) return@withLock false
        if (currentVehicleId != id) switchVehicleLocked(id)
        if (initialized && currentVehicleId == id) {
            try { tickLocked(clock()) } catch (_: Exception) {}
        }
        true
    }

    /** Deletes a vehicle and reconciles active telemetry atomically with respect to DB writes. */
    suspend fun deleteVehicle(id: Long): Boolean = stateMutex.withLock {
        val deleted = repository.deleteVehicle(id)
        if (!deleted) return@withLock false
        ensureInitializedLocked()
        val activeId = repository.activeVehicleId.value
        if (currentVehicleId != activeId) {
            switchVehicleLocked(activeId)
        } else {
            flushPendingCompletedLocked()
        }
        if (initialized && currentVehicleId == activeId) {
            try { tickLocked(clock()) } catch (_: Exception) {}
        }
        true
    }

    suspend fun reloadScanState() = stateMutex.withLock {
        val vehicleId = activeVehicleIdLocked()
        if (vehicleId <= 0L) return@withLock
        reloadScansLocked(vehicleId)
        lastHealthSavedSignature = null
        if (initialized) {
            try { tickLocked(clock()) } catch (_: Exception) {}
        }
    }

    /** Reloads the active vehicle after restore/vehicle edits without losing an in-progress trip. */
    suspend fun reloadActiveVehicle() = stateMutex.withLock {
        ensureInitializedLocked()
        var id = repository.activeVehicleId.value
        var vehicle = repository.getVehicle(id)
        if (vehicle == null) {
            initialized = false
            ensureInitializedLocked()
            id = repository.activeVehicleId.value
            vehicle = repository.getVehicle(id) ?: return@withLock
        }
        if (currentVehicleId != id) {
            switchVehicleLocked(id)
        } else {
            settingsStore.syncVehicle(vehicle)
            // Fuel assumptions may have changed; reset smoothing/health persistence but keep the
            // in-memory Current Session and alert dedupe state for the same vehicle.
            smoother.reset()
            previousSmoothed = null
            reloadScansLocked(id)
            _activeTrip.value = tracker.snapshot()
            lastHealthSavedSignature = null
            lastHealthSavedAt = 0L
        }
        if (initialized && currentVehicleId == id) {
            try { tickLocked(clock()) } catch (_: Exception) {}
        }
    }

    private companion object {
        const val MAX_PENDING_COMPLETIONS = 16

        /** Distinct health signatures are written at most once per minute; identical ones never repeat. */
        const val HEALTH_SNAPSHOT_MIN_INTERVAL_MS = 60_000L
    }
}
