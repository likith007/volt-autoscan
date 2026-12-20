package com.volt.autoscan.obd

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface SessionState {
    data object Disconnected : SessionState
    data class Connecting(
        val address: String,
        val name: String,
        val stage: ConnectionStage = ConnectionStage.TRANSPORT_CONNECTING,
        val detail: String = "",
    ) : SessionState
    data class Initializing(
        val address: String,
        val name: String,
        val stage: ConnectionStage = ConnectionStage.ADAPTER_INITIALIZING,
        val detail: String = "",
    ) : SessionState
    data class Discovering(
        val address: String,
        val name: String,
        val progress: String,
        val stage: ConnectionStage = ConnectionStage.ECU_RESPONDING,
    ) : SessionState
    data class Monitoring(
        val address: String,
        val name: String,
        val adapterInfo: AdapterInfo,
        val protocol: String,
        val workingSensors: Int,
        val advertisedSensors: Int,
        val target: AdapterTarget? = null,
        val vehicleProtocol: VehicleProtocol? = null,
        val stage: ConnectionStage = ConnectionStage.LIVE_DATA,
    ) : SessionState
    data class Reconnecting(
        val name: String,
        val attempt: Int,
        val retryInMs: Long,
        val lastError: ObdError,
        val target: AdapterTarget? = null,
        val lastStage: ConnectionStage? = null,
    ) : SessionState
    data class Failed(
        val name: String,
        val error: ObdError,
        val target: AdapterTarget? = null,
        val stage: ConnectionStage = ConnectionStage.FAILED,
    ) : SessionState
}

/**
 * Owns the complete OBD lifecycle for every physical transport: transport open, adapter protocol
 * initialisation, protocol/ECU verification, sensor discovery, adaptive polling and
 * exponential-backoff reconnection. UI and the foreground service only observe flows and call
 * connect/disconnect; monitoring does not depend on an Activity being alive.
 *
 * Distinct public stages are published through [connectionStage] and embedded in [SessionState]:
 * adapter discovered → physical transport connected → adapter initialised → vehicle protocol
 * detected → ECU responding → live diagnostic data available. Socket/pairing success is never
 * treated as ECU success.
 */
class ObdSessionManager(
    private val transportFactory: (String) -> ObdTransport,
    private val scope: kotlinx.coroutines.CoroutineScope,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val reconnectBaseMs: Long = 1000,
    private val reconnectMaxMs: Long = 30_000,
    private val validationTimeoutMs: Long = 2200,
    private val pollTimeoutMs: Long = 2200,
    private val monitorEngineFactory: (
        query: suspend (Int) -> PidQuery,
        heartbeat: suspend () -> Unit,
    ) -> MonitorEngine = { query, heartbeat -> MonitorEngine(query, heartbeat, clock) },
    private val targetTransportFactory: ((AdapterTarget) -> ObdTransport)? = null,
) {
    private val lock = Any()
    private val diagnosticGate = Mutex()

    private val _state = MutableStateFlow<SessionState>(SessionState.Disconnected)
    val state: StateFlow<SessionState> = _state.asStateFlow()

    private val _connectionStage = MutableStateFlow(ConnectionStage.DISCONNECTED)
    val connectionStage: StateFlow<ConnectionStage> = _connectionStage.asStateFlow()

    private val _vehicleProtocol = MutableStateFlow<VehicleProtocol?>(null)
    val vehicleProtocol: StateFlow<VehicleProtocol?> = _vehicleProtocol.asStateFlow()

    private val _adapterCapabilities = MutableStateFlow<AdapterCapabilities?>(null)
    val adapterCapabilities: StateFlow<AdapterCapabilities?> = _adapterCapabilities.asStateFlow()

    private val _sensors = MutableStateFlow(SensorInventory.initialNotTested())
    val sensors: StateFlow<List<SensorRecord>> = _sensors.asStateFlow()

    private val _measurements = MutableStateFlow<Map<Int, Measurement>>(emptyMap())
    val measurements: StateFlow<Map<Int, Measurement>> = _measurements.asStateFlow()

    private val _adapterInfo = MutableStateFlow<AdapterInfo?>(null)
    val adapterInfo: StateFlow<AdapterInfo?> = _adapterInfo.asStateFlow()

    private val _lastConnectedAtMs = MutableStateFlow<Long?>(null)
    val lastConnectedAtMs: StateFlow<Long?> = _lastConnectedAtMs.asStateFlow()

    @Volatile private var desiredConnected: Boolean = false
    @Volatile private var currentTarget: AdapterTarget? = null
    @Volatile private var currentAddress: String? = null
    @Volatile private var currentName: String? = null
    private var generation: Long = 0L
    private var connectionJob: Job? = null
    private var activeClient: Elm327Client? = null

    val isMonitoring: Boolean get() = _state.value is SessionState.Monitoring
    val isDesiredConnected: Boolean get() = desiredConnected
    val connectedAddress: String? get() = currentAddress
    val connectedName: String? get() = currentName
    val connectedTarget: AdapterTarget? get() = currentTarget

    private fun isCurrent(gen: Long): Boolean = synchronized(lock) { gen == generation }

    private fun ensureCurrent(gen: Long) {
        if (!isCurrent(gen)) throw CancellationException("Connection superseded by a newer request")
    }

    private fun stageOf(state: SessionState): ConnectionStage = when (state) {
        SessionState.Disconnected -> ConnectionStage.DISCONNECTED
        is SessionState.Connecting -> state.stage
        is SessionState.Initializing -> state.stage
        is SessionState.Discovering -> state.stage
        is SessionState.Monitoring -> ConnectionStage.LIVE_DATA
        is SessionState.Reconnecting -> ConnectionStage.RECONNECTING
        is SessionState.Failed -> ConnectionStage.FAILED
    }

    private fun publishState(gen: Long, state: SessionState): Boolean = synchronized(lock) {
        if (gen != generation) return false
        _state.value = state
        _connectionStage.value = stageOf(state)
        true
    }

    private fun publishStage(gen: Long, stage: ConnectionStage): Boolean = synchronized(lock) {
        if (gen != generation) return false
        _connectionStage.value = stage
        _state.value = when (val current = _state.value) {
            is SessionState.Connecting -> current.copy(stage = stage)
            is SessionState.Initializing -> current.copy(stage = stage)
            is SessionState.Discovering -> current.copy(stage = stage)
            else -> current
        }
        true
    }

    /** User-initiated connect for Bluetooth Classic compatibility (existing call sites). */
    fun connect(address: String, name: String) {
        connect(AdapterTarget.BluetoothClassic(address, name))
    }

    /** User-initiated connect for any supported physical transport. Replaces any prior session. */
    fun connect(target: AdapterTarget) {
        val oldJob: Job?
        val oldClient: Elm327Client?
        val job: Job
        synchronized(lock) {
            oldJob = connectionJob
            oldClient = activeClient
            desiredConnected = true
            currentTarget = target
            currentAddress = target.stableId
            currentName = target.displayName
            generation++
            val gen = generation
            connectionJob = null
            activeClient = null
            _measurements.value = emptyMap()
            _sensors.value = SensorInventory.initialNotTested()
            _adapterInfo.value = null
            _vehicleProtocol.value = null
            _adapterCapabilities.value = null
            _lastConnectedAtMs.value = null
            _connectionStage.value = ConnectionStage.ADAPTER_DISCOVERED
            _state.value = SessionState.Connecting(target.stableId, target.displayName, stage = ConnectionStage.ADAPTER_DISCOVERED)
            job = scope.launch(start = CoroutineStart.LAZY) { connectionLoop(gen, target) }
            connectionJob = job
        }
        // Closing transports can block on I/O; never do it while holding the state lock.
        oldJob?.cancel()
        oldClient?.close()
        job.start()
    }

    /** User-initiated disconnect. Cancels reconnection and closes the transport. */
    fun disconnect() {
        val job: Job?
        val client: Elm327Client?
        synchronized(lock) {
            desiredConnected = false
            currentTarget = null
            currentAddress = null
            currentName = null
            generation++
            job = connectionJob
            connectionJob = null
            client = activeClient
            activeClient = null
            _measurements.value = emptyMap()
            _sensors.value = SensorInventory.initialNotTested()
            _adapterInfo.value = null
            _vehicleProtocol.value = null
            _adapterCapabilities.value = null
            _lastConnectedAtMs.value = null
            _connectionStage.value = ConnectionStage.DISCONNECTED
            _state.value = SessionState.Disconnected
        }
        job?.cancel()
        client?.close()
    }

    /** Immediately retries using the current adapter target, resetting any pending backoff. */
    fun reconnectNow() {
        val oldJob: Job?
        val oldClient: Elm327Client?
        val job: Job
        synchronized(lock) {
            val target = currentTarget ?: return
            oldJob = connectionJob
            oldClient = activeClient
            desiredConnected = true
            generation++
            val gen = generation
            connectionJob = null
            activeClient = null
            _measurements.value = emptyMap()
            _sensors.value = SensorInventory.initialNotTested()
            _adapterInfo.value = null
            _vehicleProtocol.value = null
            _adapterCapabilities.value = null
            _lastConnectedAtMs.value = null
            _connectionStage.value = ConnectionStage.ADAPTER_DISCOVERED
            _state.value = SessionState.Connecting(target.stableId, target.displayName, stage = ConnectionStage.ADAPTER_DISCOVERED)
            job = scope.launch(start = CoroutineStart.LAZY) { connectionLoop(gen, target) }
            connectionJob = job
        }
        oldJob?.cancel()
        oldClient?.close()
        job.start()
    }

    /**
     * Called when the host Activity resumes or the head unit wakes. Recovers promptly from
     * ACC fake-sleep / Bluetooth suspension without relying on hidden APIs.
     */
    fun onHostResume() {
        if (!desiredConnected) return
        if (currentTarget == null) return
        when (_state.value) {
            is SessionState.Reconnecting, is SessionState.Failed, SessionState.Disconnected -> reconnectNow()
            else -> Unit // Connecting / Initializing / Discovering / Monitoring need no action.
        }
    }

    fun onWake() {
        if (desiredConnected && currentTarget != null && _state.value is SessionState.Reconnecting) reconnectNow()
    }

    private fun isFatal(error: ObdError): Boolean = when (error.type) {
        ObdErrorType.PERMISSION_DENIED, ObdErrorType.UNSUPPORTED_PROTOCOL, ObdErrorType.UNSUPPORTED_ADAPTER -> true
        else -> false
    }

    private fun createTransport(target: AdapterTarget): ObdTransport {
        val factory = targetTransportFactory
        if (factory != null) return factory(target)
        if (target is AdapterTarget.BluetoothClassic) return transportFactory(target.address)
        throw ObdException(
            ObdError(
                ObdErrorType.UNSUPPORTED_ADAPTER,
                "No transport factory is configured for ${target.kind.label}",
                stage = ConnectionStage.ADAPTER_DISCOVERED,
                recovery = RecoveryHints.forError(ObdErrorType.UNSUPPORTED_ADAPTER, ConnectionStage.ADAPTER_DISCOVERED),
            )
        )
    }

    private suspend fun connectionLoop(gen: Long, target: AdapterTarget) {
        var attempt = 0
        var lastError: ObdError? = null
        val address = target.stableId
        val name = target.displayName
        while (currentCoroutineContext().isActive) {
            if (!desiredConnected || !isCurrent(gen)) return
            if (!publishState(gen, SessionState.Connecting(address, name, stage = ConnectionStage.TRANSPORT_CONNECTING))) return
            var stage = ConnectionStage.TRANSPORT_CONNECTING
            val transport = try {
                createTransport(target)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val rawError = if (e is ObdException) e.error else ObdError(
                    ObdErrorType.CONNECTION_FAILED,
                    e.message ?: "Transport unavailable",
                    e,
                    stage = ConnectionStage.TRANSPORT_CONNECTING,
                )
                val error = RecoveryHints.enrich(rawError, ConnectionStage.TRANSPORT_CONNECTING)
                lastError = error
                if (isFatal(error)) {
                    synchronized(lock) {
                        if (gen != generation) return
                        desiredConnected = false
                        _connectionStage.value = ConnectionStage.FAILED
                        _state.value = SessionState.Failed(name, error, target = target, stage = ConnectionStage.FAILED)
                    }
                    return
                }
                attempt++
                val backoff = backoffFor(attempt)
                if (!publishState(gen, SessionState.Reconnecting(name, attempt, backoff, error, target = target, lastStage = ConnectionStage.TRANSPORT_CONNECTING))) return
                delay(backoff)
                continue
            }
            val client = Elm327Client(transport, clock)
            val registered = synchronized(lock) {
                if (gen == generation && desiredConnected) {
                    activeClient = client
                    true
                } else {
                    false
                }
            }
            if (!registered) {
                transport.close()
                return
            }
            try {
                client.open()
                ensureCurrent(gen)
                publishStage(gen, ConnectionStage.TRANSPORT_CONNECTED)
                stage = ConnectionStage.ADAPTER_INITIALIZING
                if (!publishState(gen, SessionState.Initializing(address, name, stage = ConnectionStage.ADAPTER_INITIALIZING, detail = "Physical transport connected"))) {
                    throw CancellationException("Connection superseded by a newer request")
                }
                val initialization = client.initializeWith(AdapterRegistry.driverForTarget(target)) { newStage ->
                    if (isCurrent(gen)) {
                        stage = newStage
                        publishStage(gen, newStage)
                    }
                }
                ensureCurrent(gen)
                synchronized(lock) {
                    if (gen != generation) throw CancellationException("Connection superseded by a newer request")
                    _adapterInfo.value = initialization.info
                    _vehicleProtocol.value = initialization.vehicleProtocol
                    _adapterCapabilities.value = initialization.capabilities
                }
                stage = ConnectionStage.ECU_RESPONDING
                publishStage(gen, ConnectionStage.ECU_RESPONDING)
                if (!publishState(gen, SessionState.Discovering(address, name, "Reading supported PID bitmaps", stage = ConnectionStage.ECU_RESPONDING))) {
                    throw CancellationException("Connection superseded by a newer request")
                }
                val discovery = SensorDiscovery(client, clock, validationTimeoutMs).discover(initialization.info.initialPidBitmapResponse) { progress ->
                    synchronized(lock) {
                        if (gen == generation) {
                            val current = _state.value
                            if (current is SessionState.Discovering) _state.value = current.copy(progress = progress)
                        }
                    }
                }
                ensureCurrent(gen)
                val monitoring = SessionState.Monitoring(
                    address = address, name = name, adapterInfo = initialization.info, protocol = initialization.info.protocolDescription,
                    workingSensors = discovery.workingCount, advertisedSensors = discovery.advertisedSensorCount,
                    target = target, vehicleProtocol = initialization.vehicleProtocol, stage = ConnectionStage.LIVE_DATA,
                )
                synchronized(lock) {
                    if (gen != generation) throw CancellationException("Connection superseded by a newer request")
                    _sensors.value = discovery.sensors
                    _measurements.value = emptyMap()
                    _lastConnectedAtMs.value = clock()
                    _connectionStage.value = ConnectionStage.LIVE_DATA
                    _state.value = monitoring
                }
                attempt = 0
                lastError = null
                val fastSuffix = initialization.info.fastResponseSuffix
                val engine = monitorEngineFactory(
                    { pid ->
                        diagnosticGate.withLock {
                            // Fast-response suffix only for verified standard Mode 01 PIDs on a single-ECU CAN bus.
                            client.queryPid(
                                pid, timeoutMs = pollTimeoutMs, retries = 1,
                                fastSuffix = fastSuffix && PidCatalog.contains(pid),
                            )
                        }
                    },
                    {
                        diagnosticGate.withLock {
                            val hb = client.execute("0100", timeoutMs = 2500, retries = 1)
                            if (hb.status != ElmStatus.OK) {
                                throw ObdException(
                                    ObdError(
                                        if (hb.status == ElmStatus.TIMEOUT) ObdErrorType.TIMEOUT else ObdErrorType.ECU_COMMUNICATION_FAILED,
                                        "ECU heartbeat failed: ${hb.status}",
                                        stage = ConnectionStage.LIVE_DATA,
                                    )
                                )
                            }
                        }
                    },
                )
                engine.run(
                    initial = discovery.sensors,
                    onSensor = { updated ->
                        synchronized(lock) {
                            if (gen == generation) {
                                _sensors.value = SensorInventory.replace(_sensors.value, updated)
                                if (updated.status == Reliability.UNRELIABLE) {
                                    val previous = _measurements.value[updated.pid]
                                    val def = PidCatalog.get(updated.pid)
                                    if (def != null) {
                                        _measurements.value = _measurements.value + (
                                            updated.pid to Measurement(
                                                pid = updated.pid, name = def.name, value = null, unit = def.unit,
                                                source = "ELM327 Mode 01", timestampMs = updated.lastTimestampMs ?: clock(),
                                                reliability = Reliability.UNRELIABLE, raw = updated.raw.orEmpty(),
                                                detail = updated.lastError ?: "Sensor stopped returning valid data",
                                                priority = def.priority,
                                            )
                                        )
                                    } else if (previous != null) {
                                        _measurements.value = _measurements.value + (
                                            updated.pid to previous.copy(value = null, reliability = Reliability.UNRELIABLE,
                                                detail = updated.lastError ?: "Sensor stopped returning valid data")
                                        )
                                    }
                                }
                            }
                        }
                    },
                    onMeasurement = { m ->
                        synchronized(lock) {
                            if (gen == generation) _measurements.value = _measurements.value + (m.pid to m)
                        }
                    },
                )
                throw ObdException(ObdError(ObdErrorType.DISCONNECTED, "Monitoring loop stopped unexpectedly", stage = ConnectionStage.LIVE_DATA))
            } catch (e: CancellationException) {
                withContext(NonCancellable) { client.close() }
                synchronized(lock) { if (activeClient === client) activeClient = null }
                throw e
            } catch (e: ObdException) {
                client.close()
                synchronized(lock) { if (activeClient === client) activeClient = null }
                if (!isCurrent(gen)) return
                val error = RecoveryHints.enrich(e.error, stage)
                synchronized(lock) {
                    if (gen != generation) return
                    _measurements.value = emptyMap()
                    // A dropped link invalidates live values in the sensor inventory too.
                    _sensors.value = _sensors.value.map { s ->
                        if (s.status == Reliability.WORKING || s.status == Reliability.UNRELIABLE)
                            s.copy(status = Reliability.NOT_TESTED, detail = "Connection interrupted; awaiting revalidation")
                        else s
                    }
                }
                lastError = error
                if (!desiredConnected) {
                    publishState(gen, SessionState.Disconnected)
                    return
                }
                if (isFatal(error)) {
                    synchronized(lock) {
                        if (gen != generation) return
                        desiredConnected = false
                        _connectionStage.value = ConnectionStage.FAILED
                        _state.value = SessionState.Failed(name, error, target = target, stage = ConnectionStage.FAILED)
                    }
                    return
                }
            } catch (e: Exception) {
                client.close()
                synchronized(lock) { if (activeClient === client) activeClient = null }
                if (!isCurrent(gen)) return
                synchronized(lock) {
                    if (gen != generation) return
                    _measurements.value = emptyMap()
                    _sensors.value = _sensors.value.map { s ->
                        if (s.status == Reliability.WORKING || s.status == Reliability.UNRELIABLE)
                            s.copy(status = Reliability.NOT_TESTED, detail = "Connection interrupted; awaiting revalidation")
                        else s
                    }
                }
                lastError = RecoveryHints.enrich(
                    ObdError(ObdErrorType.CONNECTION_FAILED, e.message ?: "Unexpected communication error", e, stage = stage),
                    stage,
                )
            }

            if (!desiredConnected) {
                synchronized(lock) {
                    if (gen == generation) {
                        _state.value = SessionState.Disconnected
                    }
                }
                return
            }
            if (!isCurrent(gen)) return
            attempt++
            val error = lastError ?: ObdError(ObdErrorType.DISCONNECTED, "Connection lost")
            val backoff = backoffFor(attempt)
            if (!publishState(gen, SessionState.Reconnecting(name, attempt, backoff, error, target = target, lastStage = stage))) return
            try {
                delay(backoff)
            } catch (e: CancellationException) {
                throw e
            }
        }
    }

    private fun backoffFor(attempt: Int): Long {
        val shift = (attempt - 1).coerceIn(0, 10)
        return (reconnectBaseMs shl shift).coerceAtMost(reconnectMaxMs)
    }

    /**
     * Runs an exclusive diagnostic sequence (Mode 02/03/07/0A/04) while pausing polling
     * between commands. Because the gate is a fair Mutex, polling resumes right after.
     */
    suspend fun <T> withDiagnostic(block: suspend (Elm327Client) -> T): T = diagnosticGate.withLock {
        val (client, monitoring) = synchronized(lock) { activeClient to (_state.value is SessionState.Monitoring) }
        if (client == null || !client.isOpen || !monitoring) {
            throw ObdException(ObdError(ObdErrorType.DISCONNECTED, "Not connected to a vehicle ECU"))
        }
        block(client)
    }
}
