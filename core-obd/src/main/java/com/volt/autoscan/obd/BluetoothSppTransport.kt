package com.volt.autoscan.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlin.coroutines.coroutineContext

/**
 * Bluetooth Classic RFCOMM (SPP) transport for ELM327 adapters, including inexpensive clones.
 * Tries a secure RFCOMM socket first, then falls back to an insecure RFCOMM socket.
 * Bytes received after the '>' prompt are retained for the next read instead of discarded.
 */
class BluetoothSppTransport(
    private val device: BluetoothDevice,
    private val adapter: BluetoothAdapter? = BluetoothAdapter.getDefaultAdapter(),
) : ObdTransport {

    companion object {
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }

    @Volatile private var socket: BluetoothSocket? = null
    @Volatile private var input: InputStream? = null
    @Volatile private var output: OutputStream? = null
    private val leftover = ArrayDeque<Int>()
    private val leftoverLock = Any()

    private fun closeQuietly(s: BluetoothSocket?) {
        runCatching { s?.close() }
    }

    private fun pushLeftover(bytes: ByteArray, from: Int, to: Int) {
        if (from >= to) return
        synchronized(leftoverLock) {
            for (i in from until to) leftover.addLast(bytes[i].toInt() and 0xFF)
        }
    }

    private fun clearLeftover() {
        synchronized(leftoverLock) { leftover.clear() }
    }

    private fun takeLeftoverPrompt(sb: StringBuilder): Boolean {
        while (true) {
            val b = synchronized(leftoverLock) {
                if (leftover.isEmpty()) null else leftover.removeFirst()
            } ?: return false
            val ch = b.toChar()
            if (ch == '>') return true
            sb.append(ch)
        }
    }

    override val isOpen: Boolean
        get() = socket?.isConnected == true && input != null && output != null

    @SuppressLint("MissingPermission")
    override suspend fun open() = withContext(Dispatchers.IO) {
        close()
        var pendingSocket: BluetoothSocket? = null
        try {
            runCatching { adapter?.cancelDiscovery() }
            val opened: BluetoothSocket = try {
                var secure: BluetoothSocket? = null
                try {
                    val candidate = device.createRfcommSocketToServiceRecord(SPP_UUID)
                    secure = candidate
                    candidate.connect()
                    pendingSocket = candidate
                    candidate
                } catch (e: IOException) {
                    // Always release the failed secure socket before attempting the clone-friendly fallback.
                    closeQuietly(secure)
                    var insecure: BluetoothSocket? = null
                    try {
                        val candidate = device.createInsecureRfcommSocketToServiceRecord(SPP_UUID)
                        insecure = candidate
                        candidate.connect()
                        pendingSocket = candidate
                        candidate
                    } catch (e2: SecurityException) {
                        closeQuietly(insecure)
                        throw ObdException(ObdError(ObdErrorType.PERMISSION_DENIED, "Bluetooth permission denied", e2))
                    } catch (e2: IOException) {
                        closeQuietly(insecure)
                        e2.addSuppressed(e)
                        throw ObdException(
                            ObdError(ObdErrorType.CONNECTION_FAILED, "Could not open RFCOMM socket (${e2.message ?: "connection failed"})", e2)
                        )
                    } catch (e2: Exception) {
                        closeQuietly(insecure)
                        throw e2
                    }
                } catch (e: SecurityException) {
                    closeQuietly(secure)
                    throw ObdException(ObdError(ObdErrorType.PERMISSION_DENIED, "Bluetooth permission denied", e))
                } catch (e: Exception) {
                    closeQuietly(secure)
                    throw e
                }
            } catch (e: ObdException) {
                throw e
            } catch (e: Exception) {
                throw ObdException(ObdError(ObdErrorType.CONNECTION_FAILED, e.message ?: "Bluetooth connection failed", e))
            }
            try {
                coroutineContext.ensureActive()
                clearLeftover()
                val inp = try {
                    opened.inputStream
                } catch (e: IOException) {
                    closeQuietly(opened)
                    throw ObdException(ObdError(ObdErrorType.CONNECTION_FAILED, "Connected socket streams unavailable", e))
                } catch (e: SecurityException) {
                    closeQuietly(opened)
                    throw ObdException(ObdError(ObdErrorType.PERMISSION_DENIED, "Bluetooth permission denied", e))
                }
                val out = try {
                    opened.outputStream
                } catch (e: IOException) {
                    closeQuietly(opened)
                    throw ObdException(ObdError(ObdErrorType.CONNECTION_FAILED, "Connected socket streams unavailable", e))
                } catch (e: SecurityException) {
                    closeQuietly(opened)
                    throw ObdException(ObdError(ObdErrorType.PERMISSION_DENIED, "Bluetooth permission denied", e))
                }
                socket = opened
                input = inp
                output = out
                pendingSocket = null
            } catch (e: Throwable) {
                // Covers cancellation between connect() returning and assigning the socket.
                closeQuietly(opened)
                socket = null
                input = null
                output = null
                throw e
            }
        } catch (e: ObdException) {
            closeQuietly(pendingSocket)
            throw e
        } catch (e: CancellationException) {
            closeQuietly(pendingSocket)
            close()
            throw e
        } catch (e: Exception) {
            closeQuietly(pendingSocket)
            throw ObdException(ObdError(ObdErrorType.CONNECTION_FAILED, e.message ?: "Bluetooth connection failed", e))
        }
    }

    override suspend fun write(data: ByteArray) = withContext(Dispatchers.IO) {
        val out = output ?: throw ObdException(ObdError(ObdErrorType.DISCONNECTED, "Adapter socket is not open"))
        try {
            out.write(data)
            out.flush()
        } catch (e: SecurityException) {
            close()
            throw ObdException(ObdError(ObdErrorType.PERMISSION_DENIED, "Bluetooth permission denied during write", e))
        } catch (e: IOException) {
            close()
            throw ObdException(ObdError(ObdErrorType.DISCONNECTED, "Bluetooth write failed: ${e.message ?: "I/O error"}", e))
        }
    }

    override suspend fun readUntilPrompt(timeoutMs: Long): TransportRead = withContext<TransportRead>(Dispatchers.IO) {
        val inp = input ?: throw ObdException(ObdError(ObdErrorType.DISCONNECTED, "Adapter socket is not open"))
        val deadline = SystemClock.elapsedRealtime() + timeoutMs.coerceAtLeast(1)
        val sb = StringBuilder()
        val buffer = ByteArray(256)
        if (takeLeftoverPrompt(sb)) return@withContext TransportRead(sb.toString())
        try {
            while (true) {
                coroutineContext.ensureActive()
                if (takeLeftoverPrompt(sb)) return@withContext TransportRead(sb.toString())
                val available = try {
                    inp.available()
                } catch (e: SecurityException) {
                    close()
                    throw ObdException(ObdError(ObdErrorType.PERMISSION_DENIED, "Bluetooth permission denied during read", e))
                } catch (e: IOException) {
                    close()
                    throw ObdException(ObdError(ObdErrorType.DISCONNECTED, "Bluetooth read failed: ${e.message ?: "I/O error"}", e))
                }
                if (available > 0) {
                    val read = try {
                        inp.read(buffer, 0, minOf(available, buffer.size))
                    } catch (e: SecurityException) {
                        close()
                        throw ObdException(ObdError(ObdErrorType.PERMISSION_DENIED, "Bluetooth permission denied during read", e))
                    } catch (e: IOException) {
                        close()
                        throw ObdException(ObdError(ObdErrorType.DISCONNECTED, "Bluetooth read failed: ${e.message ?: "I/O error"}", e))
                    }
                    if (read < 0) return@withContext TransportRead(sb.toString(), eof = true)
                    var promptAt = -1
                    for (i in 0 until read) {
                        val ch = (buffer[i].toInt() and 0xFF).toChar()
                        if (ch == '>') {
                            promptAt = i
                            break
                        }
                        sb.append(ch)
                    }
                    if (promptAt >= 0) {
                        // Preserve anything received after the prompt for the next read.
                        pushLeftover(buffer, promptAt + 1, read)
                        return@withContext TransportRead(sb.toString())
                    }
                    if (SystemClock.elapsedRealtime() >= deadline) {
                        return@withContext TransportRead(sb.toString(), timedOut = true)
                    }
                } else {
                    if (socket?.isConnected != true) return@withContext TransportRead(sb.toString(), eof = true)
                    if (SystemClock.elapsedRealtime() >= deadline) {
                        return@withContext TransportRead(sb.toString(), timedOut = true)
                    }
                    Thread.sleep(4)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ObdException) {
            throw e
        } catch (e: SecurityException) {
            close()
            throw ObdException(ObdError(ObdErrorType.PERMISSION_DENIED, "Bluetooth permission denied during read", e))
        } catch (e: IOException) {
            close()
            throw ObdException(ObdError(ObdErrorType.DISCONNECTED, "Bluetooth read failed: ${e.message ?: "I/O error"}", e))
        }
        @Suppress("UNREACHABLE_CODE")
        TransportRead(sb.toString(), eof = true)
    }

    override suspend fun drain(): Unit = withContext(Dispatchers.IO) {
        clearLeftover()
        val inp = input ?: return@withContext
        runCatching {
            val buf = ByteArray(256)
            var guard = 0
            while (guard++ < 64 && inp.available() > 0) {
                val n = inp.read(buf, 0, minOf(inp.available(), buf.size))
                if (n <= 0) break
            }
        }
        clearLeftover()
        Unit
    }

    override fun close() {
        val s = socket
        socket = null
        input = null
        output = null
        clearLeftover()
        runCatching { s?.close() }
    }
}
