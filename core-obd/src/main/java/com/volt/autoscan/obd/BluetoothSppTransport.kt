package com.volt.autoscan.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.os.SystemClock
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

    private fun closeQuietly(s: BluetoothSocket?) {
        runCatching { s?.close() }
    }

    override val isOpen: Boolean
        get() = socket?.isConnected == true && input != null && output != null

    @SuppressLint("MissingPermission")
    override suspend fun open() = withContext(Dispatchers.IO) {
        close()
        try {
            runCatching { adapter?.cancelDiscovery() }
            val opened: BluetoothSocket = try {
                var secure: BluetoothSocket? = null
                try {
                    val candidate = device.createRfcommSocketToServiceRecord(SPP_UUID)
                    secure = candidate
                    candidate.connect()
                    candidate
                } catch (e: IOException) {
                    // Always release the failed secure socket before attempting the clone-friendly fallback.
                    closeQuietly(secure)
                    var insecure: BluetoothSocket? = null
                    try {
                        val candidate = device.createInsecureRfcommSocketToServiceRecord(SPP_UUID)
                        insecure = candidate
                        candidate.connect()
                        candidate
                    } catch (e2: IOException) {
                        closeQuietly(insecure)
                        e2.addSuppressed(e)
                        throw ObdException(
                            ObdError(ObdErrorType.CONNECTION_FAILED, "Could not open RFCOMM socket (${e2.message ?: "connection failed"})", e2)
                        )
                    } catch (e2: SecurityException) {
                        closeQuietly(insecure)
                        throw ObdException(ObdError(ObdErrorType.PERMISSION_DENIED, "Bluetooth permission denied", e2))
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
            coroutineContext.ensureActive()
            try {
                socket = opened
                input = opened.inputStream
                output = opened.outputStream
            } catch (e: IOException) {
                closeQuietly(opened)
                socket = null
                input = null
                output = null
                throw ObdException(ObdError(ObdErrorType.CONNECTION_FAILED, "Connected socket streams unavailable", e))
            } catch (e: SecurityException) {
                closeQuietly(opened)
                socket = null
                input = null
                output = null
                throw ObdException(ObdError(ObdErrorType.PERMISSION_DENIED, "Bluetooth permission denied", e))
            }
        } catch (e: ObdException) {
            throw e
        } catch (e: kotlinx.coroutines.CancellationException) {
            close()
            throw e
        } catch (e: Exception) {
            throw ObdException(ObdError(ObdErrorType.CONNECTION_FAILED, e.message ?: "Bluetooth connection failed", e))
        }
    }

    override suspend fun write(data: ByteArray) = withContext(Dispatchers.IO) {
        val out = output ?: throw ObdException(ObdError(ObdErrorType.DISCONNECTED, "Adapter socket is not open"))
        try {
            out.write(data)
            out.flush()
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
        try {
            while (true) {
                coroutineContext.ensureActive()
                val available = runCatching { inp.available() }.getOrElse { e ->
                    close()
                    throw ObdException(ObdError(ObdErrorType.DISCONNECTED, "Bluetooth read failed: ${e.message ?: "I/O error"}", e))
                }
                if (available > 0) {
                    val read = runCatching { inp.read(buffer, 0, minOf(available, buffer.size)) }.getOrElse { e ->
                        close()
                        throw ObdException(ObdError(ObdErrorType.DISCONNECTED, "Bluetooth read failed: ${e.message ?: "I/O error"}", e))
                    }
                    if (read < 0) return@withContext TransportRead(sb.toString(), eof = true)
                    var foundPrompt = false
                    for (i in 0 until read) {
                        val ch = (buffer[i].toInt() and 0xFF).toChar()
                        if (ch == '>') { foundPrompt = true; break }
                        sb.append(ch)
                    }
                    if (foundPrompt) return@withContext TransportRead(sb.toString())
                    // Bytes after the prompt are intentionally not consumed here; drain() clears them
                    // before the next command is written, so a late trailing CR/LF cannot poison a reply.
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
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: ObdException) {
            throw e
        } catch (e: IOException) {
            close()
            throw ObdException(ObdError(ObdErrorType.DISCONNECTED, "Bluetooth read failed: ${e.message ?: "I/O error"}", e))
        }
        @Suppress("UNREACHABLE_CODE")
        TransportRead(sb.toString(), eof = true)
    }

    override suspend fun drain(): Unit = withContext(Dispatchers.IO) {
        val inp = input ?: return@withContext
        runCatching {
            val buf = ByteArray(256)
            var guard = 0
            while (guard++ < 64 && inp.available() > 0) {
                val n = inp.read(buf, 0, minOf(inp.available(), buf.size))
                if (n <= 0) break
            }
        }
        Unit
    }

    override fun close() {
        val s = socket
        socket = null
        input = null
        output = null
        runCatching { s?.close() }
    }
}
