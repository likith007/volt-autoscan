package com.volt.autoscan.obd

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import kotlin.coroutines.coroutineContext

/**
 * ELM327 transport over a TCP socket (typically a Wi-Fi OBD-II adapter listening on port 35000).
 *
 * The optional [configureSocket] hook lets the Android layer bind the socket to the selected
 * Wi-Fi network before connecting, so a Wi-Fi adapter network without internet still works and
 * normal process routing is never modified. Partial reads and multiple notifications are
 * accumulated until the ELM '>' prompt; no bytes after the prompt are discarded.
 */
class TcpObdTransport(
    private val host: String,
    private val port: Int,
    private val connectTimeoutMs: Int = AdapterTarget.DEFAULT_TIMEOUT_MS,
    private val socketFactory: () -> Socket = { Socket() },
    private val configureSocket: (Socket) -> Unit = {},
    private val pollTimeoutMs: Int = 150,
) : ObdTransport {

    @Volatile private var socket: Socket? = null
    @Volatile private var input: InputStream? = null
    @Volatile private var output: OutputStream? = null
    private val accumulator = PromptAccumulator()

    override val isOpen: Boolean
        get() = socket?.let { it.isConnected && !it.isClosed && input != null && output != null } == true

    override suspend fun open() = withContext(Dispatchers.IO) {
        close()
        if (host.isBlank() || port !in 1..65535) {
            throw ObdException(
                ObdError(
                    ObdErrorType.CONNECTION_FAILED,
                    "Invalid Wi-Fi adapter address $host:$port",
                    stage = ConnectionStage.TRANSPORT_CONNECTING,
                    recovery = "Enter a local/private numeric IP address and port 1-65535.",
                )
            )
        }
        if (!WifiEndpoint.isAllowedLocalHost(host.trim())) {
            throw ObdException(
                ObdError(
                    ObdErrorType.UNSUPPORTED_ADAPTER,
                    "Refusing to contact non-local Wi-Fi address $host:$port (only private/loopback/link-local numeric IPs are allowed)",
                    stage = ConnectionStage.TRANSPORT_CONNECTING,
                    recovery = "Use the adapter's local Wi-Fi IP address such as 192.168.0.10; public hosts and hostnames are not contacted.",
                )
            )
        }
        val connectHost = if (host.trim().equals("localhost", ignoreCase = true)) "127.0.0.1" else host.trim()
        var candidate: Socket? = null
        try {
            val s = socketFactory()
            candidate = s
            s.tcpNoDelay = true
            configureSocket(s)
            s.connect(InetSocketAddress(connectHost, port), connectTimeoutMs.coerceIn(100, 30_000))
            s.soTimeout = pollTimeoutMs.coerceIn(25, 1000)
            coroutineContext.ensureActive()
            socket = s
            input = s.getInputStream()
            output = s.getOutputStream()
        } catch (e: CancellationException) {
            runCatching { candidate?.close() }
            close()
            throw e
        } catch (e: SocketTimeoutException) {
            runCatching { candidate?.close() }
            close()
            throw ObdException(ObdError(ObdErrorType.TIMEOUT, "Timed out connecting to Wi-Fi adapter at $connectHost:$port", e, stage = ConnectionStage.TRANSPORT_CONNECTING, recovery = RecoveryHints.forError(ObdErrorType.TIMEOUT, ConnectionStage.TRANSPORT_CONNECTING)))
        } catch (e: SecurityException) {
            runCatching { candidate?.close() }
            close()
            throw ObdException(ObdError(ObdErrorType.PERMISSION_DENIED, "Network permission denied while connecting to $connectHost:$port", e, stage = ConnectionStage.TRANSPORT_CONNECTING, recovery = RecoveryHints.forError(ObdErrorType.PERMISSION_DENIED, ConnectionStage.TRANSPORT_CONNECTING)))
        } catch (e: IOException) {
            runCatching { candidate?.close() }
            close()
            throw ObdException(ObdError(ObdErrorType.CONNECTION_FAILED, "Could not connect to Wi-Fi adapter at $connectHost:$port: ${e.message ?: "connection failed"}", e, stage = ConnectionStage.TRANSPORT_CONNECTING, recovery = RecoveryHints.forError(ObdErrorType.CONNECTION_FAILED, ConnectionStage.TRANSPORT_CONNECTING)))
        } catch (e: Exception) {
            runCatching { candidate?.close() }
            close()
            throw ObdException(ObdError(ObdErrorType.CONNECTION_FAILED, "Could not connect to Wi-Fi adapter at $connectHost:$port: ${e.message ?: "connection failed"}", e, stage = ConnectionStage.TRANSPORT_CONNECTING, recovery = RecoveryHints.forError(ObdErrorType.CONNECTION_FAILED, ConnectionStage.TRANSPORT_CONNECTING)))
        }
    }

    override suspend fun write(data: ByteArray) = withContext(Dispatchers.IO) {
        val out = output ?: throw ObdException(
            ObdError(
                ObdErrorType.DISCONNECTED,
                "Wi-Fi adapter socket is not open",
                stage = ConnectionStage.TRANSPORT_CONNECTED,
                recovery = RecoveryHints.forError(ObdErrorType.DISCONNECTED, ConnectionStage.TRANSPORT_CONNECTED),
            )
        )
        try {
            var offset = 0
            while (offset < data.size) {
                coroutineContext.ensureActive()
                val n = data.size - offset
                out.write(data, offset, n)
                out.flush()
                offset += n
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            close()
            throw ObdException(ObdError(ObdErrorType.DISCONNECTED, "Wi-Fi write failed: ${e.message ?: "I/O error"}", e, stage = ConnectionStage.TRANSPORT_CONNECTED, recovery = RecoveryHints.forError(ObdErrorType.DISCONNECTED, ConnectionStage.TRANSPORT_CONNECTED)))
        }
    }

    override suspend fun readUntilPrompt(timeoutMs: Long): TransportRead = withContext<TransportRead>(Dispatchers.IO) {
        val inp = input ?: throw ObdException(
            ObdError(
                ObdErrorType.DISCONNECTED,
                "Wi-Fi adapter socket is not open",
                stage = ConnectionStage.TRANSPORT_CONNECTED,
                recovery = RecoveryHints.forError(ObdErrorType.DISCONNECTED, ConnectionStage.TRANSPORT_CONNECTED),
            )
        )
        val deadline = System.nanoTime() + timeoutMs.coerceAtLeast(1) * 1_000_000L
        val buffer = ByteArray(512)
        accumulator.takeResponse()?.let { return@withContext TransportRead(it) }
        try {
            while (true) {
                coroutineContext.ensureActive()
                val remainingMs = ((deadline - System.nanoTime()) / 1_000_000L).coerceAtLeast(1L)
                runCatching { socket?.soTimeout = minOf(pollTimeoutMs.toLong(), remainingMs).coerceIn(1L, 1000L).toInt() }
                val read = try {
                    inp.read(buffer)
                } catch (e: SocketTimeoutException) {
                    -2
                }
                if (read == -2) {
                    if (System.nanoTime() >= deadline) {
                        return@withContext TransportRead(accumulator.takeAll(), timedOut = true)
                    }
                    continue
                }
                if (read < 0) {
                    val partial = accumulator.takeAll()
                    close()
                    return@withContext TransportRead(partial, eof = true)
                }
                if (read > 0) {
                    accumulator.append(buffer, 0, read)
                    accumulator.takeResponse()?.let { return@withContext TransportRead(it) }
                    if (System.nanoTime() >= deadline) {
                        return@withContext TransportRead(accumulator.takeAll(), timedOut = true)
                    }
                }
            }
            @Suppress("UNREACHABLE_CODE")
            TransportRead("", eof = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            close()
            throw ObdException(ObdError(ObdErrorType.DISCONNECTED, "Wi-Fi read failed: ${e.message ?: "I/O error"}", e, stage = ConnectionStage.TRANSPORT_CONNECTED, recovery = RecoveryHints.forError(ObdErrorType.DISCONNECTED, ConnectionStage.TRANSPORT_CONNECTED)))
        }
    }

    override suspend fun drain(): Unit = withContext(Dispatchers.IO) {
        val inp = input ?: return@withContext
        accumulator.clear()
        try {
            val buf = ByteArray(512)
            var guard = 0
            while (guard++ < 64) {
                val available = inp.available()
                if (available <= 0) break
                val n = inp.read(buf, 0, minOf(available, buf.size))
                if (n <= 0) break
            }
        } catch (_: IOException) {
            close()
        }
        accumulator.clear()
    }

    override fun close() {
        val s = socket
        socket = null
        input = null
        output = null
        accumulator.clear()
        runCatching { s?.close() }
    }
}
