package com.volt.autoscan.obd

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/**
 * Byte-stream transport over BLE GATT using a resolved service/write/notify characteristic
 * profile. Notification/indication fragments are reassembled until the ELM '>' prompt; writes are
 * chunked to the negotiated ATT MTU (MTU-3 payload). All GATT operations go through the injected
 * [BleGattClient], which serialises them. No universal UUID is assumed.
 */
class BleGattTransport(
    private val client: BleGattClient,
    private val preferredProfileId: String = BleProfileRegistry.AUTO_PROFILE_ID,
    private val requestedMtu: Int = DEFAULT_MTU,
    private val operationTimeoutMs: Int = 5000,
    private val writeTimeoutMs: Int = 2000,
) : ObdTransport {

    companion object {
        const val DEFAULT_MTU = 247
        const val MIN_MTU = 23
        const val MAX_MTU = 517
        const val BUFFERED_CHUNKS = 64
    }

    private val writeMutex = Mutex()
    private val accumulator = PromptAccumulator()
    @Volatile
    private var channel: Channel<ByteArray> = Channel(BUFFERED_CHUNKS)

    @Volatile private var opened: Boolean = false
    @Volatile private var disconnected: Boolean = false
    @Volatile private var closedByUser: Boolean = false
    @Volatile private var listenerRef: BleGattListener? = null

    private val _resolvedProfile = MutableStateFlow<ResolvedBleProfile?>(null)
    val resolvedProfile: StateFlow<ResolvedBleProfile?> = _resolvedProfile.asStateFlow()

    private val _negotiatedMtu = MutableStateFlow(MIN_MTU)
    val negotiatedMtu: StateFlow<Int> = _negotiatedMtu.asStateFlow()

    @Volatile var mtuNegotiationError: String? = null
        private set

    override val isOpen: Boolean get() = opened && !disconnected && !closedByUser

    override suspend fun open() {
        close()
        closedByUser = false
        disconnected = false
        accumulator.clear()
        val myChannel = Channel<ByteArray>(BUFFERED_CHUNKS)
        channel = myChannel
        _resolvedProfile.value = null
        _negotiatedMtu.value = MIN_MTU
        mtuNegotiationError = null
        val myListener = object : BleGattListener {
            override fun onNotification(characteristicUuid: String, data: ByteArray) {
                val profile = _resolvedProfile.value ?: return
                if (BleUuids.normalize(characteristicUuid) != profile.notifyUuid) return
                if (closedByUser || channel !== myChannel) return
                // Bounded queue: an overflowing/misbehaving notification stream fails the link
                // instead of growing memory without limit.
                if (myChannel.trySend(data.copyOf()).isFailure) {
                    disconnected = true
                    opened = false
                    myChannel.close()
                }
            }

            override fun onDisconnected(reason: String?) {
                if (channel !== myChannel) return
                disconnected = true
                opened = false
                myChannel.close()
            }
        }
        listenerRef = myListener
        client.listener = myListener
        try {
            client.connect(operationTimeoutMs)
            val services = client.discoverServices(operationTimeoutMs)
            val resolved = BleProfileRegistry.resolve(services, preferredProfileId)
                ?: throw ObdException(
                    ObdError(
                        type = ObdErrorType.UNSUPPORTED_ADAPTER,
                        message = if (preferredProfileId == BleProfileRegistry.AUTO_PROFILE_ID) {
                            "No writable + notify/indicate GATT characteristic profile was found on this BLE device"
                        } else {
                            "The selected BLE GATT profile '$preferredProfileId' was not found on this device"
                        },
                        stage = ConnectionStage.TRANSPORT_CONNECTED,
                        recovery = RecoveryHints.forError(ObdErrorType.UNSUPPORTED_ADAPTER, ConnectionStage.TRANSPORT_CONNECTED),
                    )
                )
            _resolvedProfile.value = resolved
            if (requestedMtu > MIN_MTU) {
                val target = requestedMtu.coerceIn(MIN_MTU, MAX_MTU)
                try {
                    val negotiated = client.requestMtu(target, operationTimeoutMs)
                    _negotiatedMtu.value = negotiated.coerceIn(MIN_MTU, MAX_MTU)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Some Android stacks/peripherals reject MTU negotiation; default ATT MTU still works.
                    mtuNegotiationError = e.message ?: "MTU negotiation failed"
                    _negotiatedMtu.value = MIN_MTU
                }
            }
            client.setNotifications(
                resolved.serviceUuid,
                resolved.notifyUuid,
                enable = true,
                useIndication = resolved.useIndication,
                timeoutMs = operationTimeoutMs,
            )
            // A concurrent close()/disconnect can complete while the last GATT operation awaits;
            // never report success after the session was already closed.
            if (closedByUser || disconnected || channel !== myChannel) {
                throw ObdException(
                    ObdError(
                        ObdErrorType.DISCONNECTED,
                        "BLE connection was closed while opening the adapter",
                        stage = ConnectionStage.TRANSPORT_CONNECTING,
                        recovery = RecoveryHints.forError(ObdErrorType.DISCONNECTED, ConnectionStage.TRANSPORT_CONNECTING),
                    )
                )
            }
            opened = true
        } catch (e: CancellationException) {
            cleanupAfterOpenFailure()
            throw e
        } catch (e: ObdException) {
            cleanupAfterOpenFailure()
            throw e
        } catch (e: SecurityException) {
            cleanupAfterOpenFailure()
            throw ObdException(
                ObdError(
                    ObdErrorType.PERMISSION_DENIED,
                    "Bluetooth permission denied while opening BLE adapter",
                    e,
                    stage = ConnectionStage.TRANSPORT_CONNECTING,
                    recovery = RecoveryHints.forError(ObdErrorType.PERMISSION_DENIED, ConnectionStage.TRANSPORT_CONNECTING),
                )
            )
        } catch (e: BleGattException) {
            cleanupAfterOpenFailure()
            val stage = if (_resolvedProfile.value == null) ConnectionStage.TRANSPORT_CONNECTING else ConnectionStage.TRANSPORT_CONNECTED
            val type = if (e.errorType == ObdErrorType.CONNECTION_FAILED && _resolvedProfile.value == null) {
                ObdErrorType.CONNECTION_FAILED
            } else e.errorType
            throw ObdException(
                ObdError(
                    type = type,
                    message = e.message ?: "BLE GATT operation failed",
                    cause = e,
                    stage = stage,
                    recovery = if (type == ObdErrorType.ADAPTER_INIT_FAILED) {
                        "Could not enable BLE notifications for this GATT profile. The adapter may use a different profile; select another profile or retry."
                    } else RecoveryHints.forError(type, stage),
                )
            )
        } catch (e: Exception) {
            cleanupAfterOpenFailure()
            throw ObdException(
                ObdError(
                    ObdErrorType.CONNECTION_FAILED,
                    "BLE connection failed: ${e.message ?: "unknown error"}",
                    e,
                    stage = ConnectionStage.TRANSPORT_CONNECTING,
                    recovery = RecoveryHints.forError(ObdErrorType.CONNECTION_FAILED, ConnectionStage.TRANSPORT_CONNECTING),
                )
            )
        }
    }

    private fun cleanupAfterOpenFailure() {
        opened = false
        closedByUser = true
        val ref = listenerRef
        if (ref != null && client.listener === ref) client.listener = null
        listenerRef = null
        channel.close()
        accumulator.clear()
        runCatching { client.disconnect() }
    }

    private fun mapOperationFailure(prefix: String, e: Exception): ObdException = when (e) {
        is ObdException -> e
        is SecurityException -> ObdException(
            ObdError(
                ObdErrorType.PERMISSION_DENIED,
                "Bluetooth permission denied during $prefix",
                e,
                stage = ConnectionStage.TRANSPORT_CONNECTED,
                recovery = RecoveryHints.forError(ObdErrorType.PERMISSION_DENIED, ConnectionStage.TRANSPORT_CONNECTED),
            )
        )
        is BleGattException -> ObdException(
            ObdError(
                if (e.errorType == ObdErrorType.PERMISSION_DENIED) ObdErrorType.PERMISSION_DENIED
                else if (e.errorType == ObdErrorType.TIMEOUT) ObdErrorType.TIMEOUT
                else ObdErrorType.DISCONNECTED,
                "$prefix failed: ${e.message ?: "GATT error"}",
                e,
                stage = ConnectionStage.TRANSPORT_CONNECTED,
                recovery = when (e.errorType) {
                    ObdErrorType.PERMISSION_DENIED -> RecoveryHints.forError(ObdErrorType.PERMISSION_DENIED, ConnectionStage.TRANSPORT_CONNECTED)
                    ObdErrorType.TIMEOUT -> RecoveryHints.forError(ObdErrorType.TIMEOUT, ConnectionStage.TRANSPORT_CONNECTED)
                    else -> "The BLE link dropped or rejected the operation. Reconnect to re-establish GATT notifications; check adapter power and distance."
                }
            )
        )
        else -> ObdException(
            ObdError(
                ObdErrorType.DISCONNECTED,
                "$prefix failed: ${e.message ?: "I/O error"}",
                e,
                stage = ConnectionStage.TRANSPORT_CONNECTED,
                recovery = RecoveryHints.forError(ObdErrorType.DISCONNECTED, ConnectionStage.TRANSPORT_CONNECTED),
            )
        )
    }

    override suspend fun write(data: ByteArray) {
        if (!isOpen) {
            throw ObdException(
                ObdError(
                    ObdErrorType.DISCONNECTED,
                    "BLE adapter is not connected",
                    stage = ConnectionStage.TRANSPORT_CONNECTING,
                    recovery = RecoveryHints.forError(ObdErrorType.DISCONNECTED, ConnectionStage.TRANSPORT_CONNECTING),
                )
            )
        }
        val resolved = _resolvedProfile.value ?: throw ObdException(
            ObdError(
                ObdErrorType.DISCONNECTED,
                "BLE GATT profile is not resolved",
                stage = ConnectionStage.TRANSPORT_CONNECTED,
                recovery = RecoveryHints.forError(ObdErrorType.DISCONNECTED, ConnectionStage.TRANSPORT_CONNECTED),
            )
        )
        val chunkSize = (_negotiatedMtu.value - 3).coerceAtLeast(20)
        writeMutex.withLock {
            try {
                var offset = 0
                while (offset < data.size) {
                    val end = minOf(data.size, offset + chunkSize)
                    val chunk = data.copyOfRange(offset, end)
                    client.writeCharacteristic(
                        resolved.serviceUuid,
                        resolved.writeUuid,
                        chunk,
                        resolved.writeWithResponse,
                        writeTimeoutMs,
                    )
                    offset = end
                }
            } catch (e: CancellationException) {
                close()
                throw e
            } catch (e: Exception) {
                close()
                throw mapOperationFailure("BLE write", e)
            }
        }
    }

    override suspend fun readUntilPrompt(timeoutMs: Long): TransportRead {
        accumulator.takeResponse()?.let { return TransportRead(it) }
        if (!opened && (disconnected || closedByUser)) {
            return TransportRead(accumulator.takeAll(), eof = true)
        }
        if (!opened) {
            throw ObdException(
                ObdError(
                    ObdErrorType.DISCONNECTED,
                    "BLE adapter is not connected",
                    stage = ConnectionStage.TRANSPORT_CONNECTING,
                    recovery = RecoveryHints.forError(ObdErrorType.DISCONNECTED, ConnectionStage.TRANSPORT_CONNECTING),
                )
            )
        }
        var closedDuringWait = false
        val result: Pair<String, Boolean>? = withTimeoutOrNull(timeoutMs.coerceAtLeast(1)) {
            while (true) {
                val received = channel.receiveCatching()
                val chunk = received.getOrNull()
                if (chunk == null) {
                    closedDuringWait = true
                    return@withTimeoutOrNull accumulator.takeAll() to true
                }
                accumulator.append(chunk)
                val response = accumulator.takeResponse()
                if (response != null) return@withTimeoutOrNull response to false
            }
            @Suppress("UNREACHABLE_CODE")
            accumulator.takeAll() to true
        }
        if (result != null) {
            return TransportRead(result.first, eof = result.second || closedDuringWait)
        }
        val partial = accumulator.takeAll()
        return if (disconnected || closedByUser) {
            TransportRead(partial, eof = true)
        } else {
            TransportRead(partial, timedOut = true)
        }
    }

    override suspend fun drain() {
        accumulator.clear()
        while (true) {
            val r = channel.tryReceive()
            if (r.isFailure) break
        }
        accumulator.clear()
    }

    override fun close() {
        closedByUser = true
        opened = false
        val ref = listenerRef
        if (ref != null && client.listener === ref) client.listener = null
        listenerRef = null
        channel.close()
        accumulator.clear()
        runCatching { client.disconnect() }
    }
}
