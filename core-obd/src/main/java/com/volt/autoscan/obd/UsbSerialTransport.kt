package com.volt.autoscan.obd

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.coroutines.coroutineContext

/**
 * ELM327 byte transport over a USB/OTG serial adapter using a chipset [UsbSerialPort] and a
 * low-level [UsbSerialIo]. Supports partial reads/writes, timeouts, detach notification and
 * complete resource cleanup. No root or native libraries are required.
 */
class UsbSerialTransport(
    private val port: UsbSerialPort,
    private val io: UsbSerialIo,
    private val baudRate: Int = AdapterTarget.DEFAULT_USB_BAUD,
    private val writeTimeoutMs: Int = 1500,
    private val readSliceTimeoutMs: Int = 100,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nanoTime: () -> Long = System::nanoTime,
) : ObdTransport {

    private val accumulator = PromptAccumulator()

    @Volatile private var opened: Boolean = false
    @Volatile private var detached: Boolean = false
    @Volatile private var ioClosed: Boolean = false

    override val isOpen: Boolean get() = opened && !detached

    override suspend fun open() = withContext(ioDispatcher) {
        if (opened) return@withContext
        detached = false
        if (ioClosed) {
            throw ObdException(
                ObdError(
                    ObdErrorType.DISCONNECTED,
                    "USB serial transport was already closed; create a new transport to reconnect",
                    stage = ConnectionStage.TRANSPORT_CONNECTING,
                    recovery = RecoveryHints.forError(ObdErrorType.DISCONNECTED, ConnectionStage.TRANSPORT_CONNECTING),
                )
            )
        }
        if (baudRate <= 0) {
            throw ObdException(
                ObdError(
                    ObdErrorType.CONNECTION_FAILED,
                    "Invalid USB serial baud rate $baudRate",
                    stage = ConnectionStage.TRANSPORT_CONNECTING,
                    recovery = RecoveryHints.forError(ObdErrorType.CONNECTION_FAILED, ConnectionStage.TRANSPORT_CONNECTING),
                )
            )
        }
        try {
            port.initialize(io, baudRate)
            accumulator.clear()
            opened = true
        } catch (e: CancellationException) {
            close()
            throw e
        } catch (e: SecurityException) {
            close()
            throw ObdException(
                ObdError(
                    ObdErrorType.PERMISSION_DENIED,
                    "USB permission denied while opening the serial device",
                    e,
                    stage = ConnectionStage.TRANSPORT_CONNECTING,
                    recovery = RecoveryHints.forError(ObdErrorType.PERMISSION_DENIED, ConnectionStage.TRANSPORT_CONNECTING),
                )
            )
        } catch (e: Exception) {
            close()
            val type = if (e is UnsupportedOperationException) ObdErrorType.UNSUPPORTED_ADAPTER else ObdErrorType.CONNECTION_FAILED
            throw ObdException(
                ObdError(
                    type = type,
                    message = "USB serial initialisation failed (${port.chipset.displayName}): ${e.message ?: "I/O error"}",
                    cause = e,
                    stage = ConnectionStage.TRANSPORT_CONNECTING,
                    recovery = RecoveryHints.forError(type, ConnectionStage.TRANSPORT_CONNECTING),
                )
            )
        }
    }

    override suspend fun write(data: ByteArray) = withContext(ioDispatcher) {
        if (!isOpen) {
            val type = if (detached) ObdErrorType.DEVICE_DETACHED else ObdErrorType.DISCONNECTED
            throw ObdException(
                ObdError(
                    type,
                    if (detached) "USB adapter was detached" else "USB serial adapter is not open",
                    stage = ConnectionStage.TRANSPORT_CONNECTED,
                    recovery = RecoveryHints.forError(type, ConnectionStage.TRANSPORT_CONNECTED),
                )
            )
        }
        try {
            var offset = 0
            while (offset < data.size) {
                coroutineContext.ensureActive()
                val n = port.write(io, data, offset, data.size - offset, writeTimeoutMs)
                if (n <= 0) throw IOException("USB serial write made no progress (result=$n)")
                offset += n
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            close()
            throw ObdException(
                ObdError(
                    ObdErrorType.PERMISSION_DENIED,
                    "USB permission denied during write",
                    e,
                    stage = ConnectionStage.TRANSPORT_CONNECTED,
                    recovery = RecoveryHints.forError(ObdErrorType.PERMISSION_DENIED, ConnectionStage.TRANSPORT_CONNECTED),
                )
            )
        } catch (e: Exception) {
            close()
            val type = if (detached) ObdErrorType.DEVICE_DETACHED else ObdErrorType.DISCONNECTED
            throw ObdException(
                ObdError(
                    type,
                    "USB serial write failed: ${e.message ?: "I/O error"}",
                    e,
                    stage = ConnectionStage.TRANSPORT_CONNECTED,
                    recovery = RecoveryHints.forError(type, ConnectionStage.TRANSPORT_CONNECTED),
                )
            )
        }
    }

    override suspend fun readUntilPrompt(timeoutMs: Long): TransportRead = withContext(ioDispatcher) {
        if (!isOpen) {
            val partial = accumulator.takeAll()
            if (detached) return@withContext TransportRead(partial, eof = true)
            throw ObdException(
                ObdError(
                    ObdErrorType.DISCONNECTED,
                    "USB serial adapter is not open",
                    stage = ConnectionStage.TRANSPORT_CONNECTED,
                    recovery = RecoveryHints.forError(ObdErrorType.DISCONNECTED, ConnectionStage.TRANSPORT_CONNECTED),
                )
            )
        }
        accumulator.takeResponse()?.let { return@withContext TransportRead(it) }
        val budgetMs = timeoutMs.coerceAtLeast(1)
        val deadlineNs = nanoTime() + budgetMs * 1_000_000L
        val buffer = ByteArray(512)
        try {
            while (true) {
                coroutineContext.ensureActive()
                if (detached) {
                    throw ObdException(
                        ObdError(
                            ObdErrorType.DEVICE_DETACHED,
                            "USB adapter was detached during read",
                            stage = ConnectionStage.TRANSPORT_CONNECTED,
                            recovery = RecoveryHints.forError(ObdErrorType.DEVICE_DETACHED, ConnectionStage.TRANSPORT_CONNECTED),
                        )
                    )
                }
                val remainingMs = ((deadlineNs - nanoTime()) / 1_000_000L).coerceAtLeast(0)
                if (remainingMs <= 0) {
                    return@withContext TransportRead(accumulator.takeAll(), timedOut = true)
                }
                val slice = minOf(readSliceTimeoutMs.toLong(), remainingMs).coerceAtLeast(1).toInt()
                val n = port.read(io, buffer, 0, buffer.size, slice)
                if (n > 0) {
                    accumulator.append(buffer, 0, n)
                    accumulator.takeResponse()?.let { return@withContext TransportRead(it) }
                } else if (n < 0) {
                    throw IOException("USB serial read error (result=$n)")
                } else {
                    val left = deadlineNs - nanoTime()
                    if (left <= 0) return@withContext TransportRead(accumulator.takeAll(), timedOut = true)
                    // Avoid a busy loop if a fake/stack returns 0 immediately; real USB waits up to slice.
                    Thread.sleep(minOf(2L, ((left / 1_000_000L).coerceAtLeast(1L))))
                }
            }
            @Suppress("UNREACHABLE_CODE")
            TransportRead(accumulator.takeAll(), eof = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ObdException) {
            close()
            throw e
        } catch (e: SecurityException) {
            close()
            throw ObdException(
                ObdError(
                    ObdErrorType.PERMISSION_DENIED,
                    "USB permission denied during read",
                    e,
                    stage = ConnectionStage.TRANSPORT_CONNECTED,
                    recovery = RecoveryHints.forError(ObdErrorType.PERMISSION_DENIED, ConnectionStage.TRANSPORT_CONNECTED),
                )
            )
        } catch (e: Exception) {
            close()
            val type = if (detached) ObdErrorType.DEVICE_DETACHED else ObdErrorType.DISCONNECTED
            throw ObdException(
                ObdError(
                    type,
                    "USB serial read failed: ${e.message ?: "I/O error"}",
                    e,
                    stage = ConnectionStage.TRANSPORT_CONNECTED,
                    recovery = RecoveryHints.forError(type, ConnectionStage.TRANSPORT_CONNECTED),
                )
            )
        }
    }

    override suspend fun drain() = withContext(ioDispatcher) {
        if (!isOpen) return@withContext
        accumulator.clear()
        try {
            val buf = ByteArray(256)
            var guard = 0
            while (guard++ < 32) {
                val n = port.read(io, buf, 0, buf.size, 1)
                if (n <= 0) break
            }
        } catch (_: Exception) {
            close()
        }
        accumulator.clear()
    }

    /** Called by the Android USB detach receiver when this device is unplugged. */
    fun markDetached() {
        detached = true
        opened = false
        accumulator.clear()
        closeIo()
    }

    override fun close() {
        opened = false
        accumulator.clear()
        closeIo()
    }

    private fun closeIo() {
        if (ioClosed) return
        ioClosed = true
        runCatching { port.close(io) }
        runCatching { io.close() }
    }
}
