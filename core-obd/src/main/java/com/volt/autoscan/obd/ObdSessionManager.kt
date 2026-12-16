package com.volt.autoscan.obd

import kotlinx.coroutines.CancellationException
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
    data class Connecting(val address: String, val name: String) : SessionState
    data class Initializing(val address: String, val name: String) : SessionState
    data class Discovering(val address: String, val name: String, val progress: String) : SessionState
    data class Monitoring(
        val address: String,
        val name: String,
        val adapterInfo: AdapterInfo,
        val protocol: String,
        val workingSensors: Int,
        val advertisedSensors: Int,
    ) : SessionState
    data class Reconnecting(
        val name: String,
        val attempt: Int,
        val retryInMs: Long,
        val lastError: ObdError,
    ) : SessionState
    data class Failed(val name: String, val error: ObdError) : SessionState
}

/**
 * Owns the complete OBD lifecycle: Bluetooth transport open, ELM327 initialisation, sensor
 * discovery, adaptive polling and exponential-backoff reconnection. UI and the foreground
 * service only observe flows and call connect/disconnect; monitoring does not depend on an
 * Activity being alive.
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
) {
    private val lock = Any()
    private val diagnosticGate = Mutex()

    private val _state = MutableStateFlow<SessionState>(SessionState.Disconnected)
    val state: StateFlow<SessionState> = _state.asStateFlow()

    private val _sensors = MutableStateFlow(SensorInventory.initialNotTested())
    val sensors: StateFlow<List<SensorRecord>> = _sensors.asStateFlow()

    private val _measurements = MutableStateFlow<Map<Int, Measurement>>(emptyMap())
    val measurements: StateFlow<Map<Int, Measurement>> = _measurements.asStateFlow()

    private val _adapterInfo = MutableStateFlow<AdapterInfo?>(null)
    val adapterInfo: StateFlow<AdapterInfo?> = _adapterInfo.asStateFlow()

    private val _lastConnectedAtMs = MutableStateFlow<Long?>(null)
    val lastConnectedAtMs: StateFlow<Long?> = _lastConnectedAtMs.asStateFlow()

    @Volatile private var desiredConnected: Boolean = false
    @Volatile private var currentAddress: String? = null
    @Volatile private var currentName: String? = null
    private var connectionJob: Job? = null
    private var activeClient: Elm327Client? = null

    val isMonitoring: Boolean get() = _state.value is SessionState.Monitoring
    val isDesiredConnected: Boolean get() = desiredConnected
    val connectedAddress: String? get() = currentAddress
    val connectedName: String? get() = currentName

    /** User-initiated connect. Replaces any previous connection or backoff wait immediately. */
    fun connect(address: String, name: String) {
        synchronized(lock) {
            desiredConnected = true
            currentAddress = address
            currentName = name
            connectionJob?.cancel()
            activeClient?.close()
            activeClient = null
            _measurements.value = emptyMap()
            _adapterInfo.value = null
            _lastConnectedAtMs.value = null
            _state.value = SessionState.Connecting(address, name)
            connectionJob = scope.launch { connectionLoop(address, name) }
        }
    }

    /** User-initiated disconnect. Cancels reconnection and closes the socket. */
    fun disconnect() {
        val job: Job?
        val client: Elm327Client?
        synchronized(lock) {
            desiredConnected = false
            currentAddress = null
            currentName = null
            job = connectionJob
            connectionJob = null
            client = activeClient
            activeClient = null
        }
        job?.cancel()
        client?.close()
        _measurements.value = emptyMap()
        _lastConnectedAtMs.value = null
        _state.value = SessionState.Disconnected
    }

    /** Immediately retries using the current adapter, resetting any pending backoff. */
    fun reconnectNow() {
        val address = currentAddress ?: return
        val name = currentName ?: address
        synchronized(lock) {
            desiredConnected = true
            connectionJob?.cancel()
            activeClient?.close()
            activeClient = null
            _measurements.value = emptyMap()
            _state.value = SessionState.Connecting(address, name)
            connectionJob = scope.launch { connectionLoop(address, name) }
        }
    }

    /**
     * Called when the host Activity resumes or the head unit wakes. Recovers promptly from
     * ACC fake-sleep / Bluetooth suspension without relying on hidden APIs.
     */
    fun onHostResume() {
        if (!desiredConnected) return
        if (currentAddress == null) return
        when (_state.value) {
            is SessionState.Reconnecting, is SessionState.Failed, SessionState.Disconnected -> reconnectNow()
            else -> Unit // Connecting / Initializing / Discovering / Monitoring need no action.
        }
    }

    fun onWake() {
        if (desiredConnected && currentAddress != null && _state.value is SessionState.Reconnecting) reconnectNow()
    }

    private suspend fun connectionLoop(address: String, name: String) {
        var attempt = 0
        var lastError: ObdError? = null
        while (currentCoroutineContext().isActive) {
            if (!desiredConnected) return
            _state.value = SessionState.Connecting(address, name)
            val transport = try {
                transportFactory(address)
            } catch (e: Exception) {
                val error = ObdError(ObdErrorType.CONNECTION_FAILED, e.message ?: "Bluetooth unavailable", e)
                lastError = error
                attempt++
                val backoff = backoffFor(attempt)
                _state.value = SessionState.Reconnecting(name, attempt, backoff, error)
                delay(backoff)
                continue
            }
            val client = Elm327Client(transport, clock)
            synchronized(lock) {
                if (!desiredConnected) { transport.close(); return }
                activeClient = client
            }
            try {
                client.open()
                _state.value = SessionState.Initializing(address, name)
                val info = client.initialize()
                _adapterInfo.value = info
                _state.value = SessionState.Discovering(address, name, "Reading supported PID bitmaps")
                val discovery = SensorDiscovery(client, clock, validationTimeoutMs).discover(info.initialPidBitmapResponse) { progress ->
                    val current = _state.value
                    if (current is SessionState.Discovering) _state.value = current.copy(progress = progress)
                }
                _sensors.value = discovery.sensors
                _measurements.value = emptyMap()
                attempt = 0
                lastError = null
                _lastConnectedAtMs.value = clock()
                _state.value = SessionState.Monitoring(
                    address = address, name = name, adapterInfo = info, protocol = info.protocolDescription,
                    workingSensors = discovery.workingCount, advertisedSensors = discovery.advertisedSensorCount,
                )
                val engine = monitorEngineFactory(
                    { pid ->
                        diagnosticGate.withLock {
                            client.queryPid(pid, timeoutMs = pollTimeoutMs, retries = 1)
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
                                    )
                                )
                            }
                        }
                    },
                )
                engine.run(
                    initial = discovery.sensors,
                    onSensor = { updated ->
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
                    },
                    onMeasurement = { m -> _measurements.value = _measurements.value + (m.pid to m) },
                )
                throw ObdException(ObdError(ObdErrorType.DISCONNECTED, "Monitoring loop stopped unexpectedly"))
            } catch (e: CancellationException) {
                withContext(NonCancellable) { client.close() }
                if (activeClient === client) activeClient = null
                throw e
            } catch (e: ObdException) {
                client.close()
                if (activeClient === client) activeClient = null
                _measurements.value = emptyMap()
                // A dropped link invalidates live values in the sensor inventory too.
                _sensors.value = _sensors.value.map { s ->
                    if (s.status == Reliability.WORKING || s.status == Reliability.UNRELIABLE)
                        s.copy(status = Reliability.NOT_TESTED, detail = "Connection interrupted; awaiting revalidation")
                    else s
                }
                lastError = e.error
                if (!desiredConnected) {
                    _state.value = SessionState.Disconnected
                    return
                }
                if (e.error.type == ObdErrorType.PERMISSION_DENIED || e.error.type == ObdErrorType.UNSUPPORTED_PROTOCOL) {
                    desiredConnected = false
                    _state.value = SessionState.Failed(name, e.error)
                    return
                }
            } catch (e: Exception) {
                client.close()
                if (activeClient === client) activeClient = null
                _measurements.value = emptyMap()
                lastError = ObdError(ObdErrorType.CONNECTION_FAILED, e.message ?: "Unexpected communication error", e)
            }

            if (!desiredConnected) {
                _state.value = SessionState.Disconnected
                _measurements.value = emptyMap()
                return
            }
            attempt++
            val error = lastError ?: ObdError(ObdErrorType.DISCONNECTED, "Connection lost")
            val backoff = backoffFor(attempt)
            _state.value = SessionState.Reconnecting(name, attempt, backoff, error)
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
        val client = activeClient
        if (client == null || !client.isOpen || _state.value !is SessionState.Monitoring) {
            throw ObdException(ObdError(ObdErrorType.DISCONNECTED, "Not connected to a vehicle ECU"))
        }
        block(client)
    }
}
