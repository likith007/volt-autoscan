package com.volt.autoscan.obd

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale

enum class ElmStatus {
    OK, NO_DATA, STOPPED, UNABLE_TO_CONNECT, UNSUPPORTED_COMMAND, ADAPTER_ERROR,
    TIMEOUT, DISCONNECTED, EMPTY, MALFORMED
}

data class CommandOutcome(
    val command: String,
    val raw: String,
    val normalized: String,
    val status: ElmStatus,
    val elapsedMs: Long,
    val attempts: Int,
) {
    val isOk: Boolean get() = status == ElmStatus.OK
    val text: String get() = if (normalized.isNotBlank()) normalized else raw.trim()
}

data class AdapterInfo(
    val identity: String,
    val protocolCode: String?,
    val protocolDescription: String,
    val supportedInitCommands: List<String>,
    val unsupportedInitCommands: List<String>,
    val ecuVerified: Boolean,
    val initialPidBitmapResponse: String,
    val driverId: String = AdapterRegistry.ELM327_DRIVER_ID,
    val adapterCapabilities: AdapterCapabilities? = null,
    val vehicleProtocol: VehicleProtocol? = null,
    /** True only for a CAN single-ECU 0100 reply where appending ELM327's fast-response suffix is safe. */
    val fastResponseSuffix: Boolean = false,
)

data class PidQuery(val outcome: CommandOutcome, val measurement: Measurement?)

object ElmParser {
    private val errRegex = Regex("\\bERR\\d+\\b")

    fun normalize(raw: String, command: String): String {
        val cmd = command.trim().uppercase(Locale.US)
        val lines = raw.split('\n', '\r')
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != ">" }
            .filterNot {
                val upper = it.uppercase(Locale.US)
                upper == cmd || upper == ">$cmd" || upper == "> $cmd"
            }
            .filterNot {
                val upper = it.uppercase(Locale.US)
                upper.startsWith("SEARCHING") || upper.startsWith("BUS INIT")
            }
        return lines.joinToString("\n").trim()
    }

    fun classify(command: String, raw: String): ElmStatus {
        val upper = raw.uppercase(Locale.US)
        if (upper.isBlank()) return ElmStatus.EMPTY
        if (upper.contains("UNABLE TO CONNECT")) return ElmStatus.UNABLE_TO_CONNECT
        if (upper.contains("STOPPED")) return ElmStatus.STOPPED
        val errorMarkers = listOf(
            "CAN ERROR", "BUS ERROR", "DATA ERROR", "FB ERROR", "BUFFER FULL", "LV RESET",
            "ACT ALERT", "BUS BUSY", "<RX ERROR", "RX ERROR"
        )
        if (errorMarkers.any { upper.contains(it) } || errRegex.containsMatchIn(upper)) return ElmStatus.ADAPTER_ERROR
        val normalized = normalize(raw, command)
        if (normalized.lines().any { it.trim() == "?" } || normalized.trim() == "?") return ElmStatus.UNSUPPORTED_COMMAND
        val cmd = command.trim().uppercase(Locale.US)
        if (cmd.startsWith("AT") || cmd == "STI" || cmd == "STDI") {
            // ATI / ATDPN / ATRV / STI / STDI return text rather than OK.
            return if (normalized.isNotBlank() || upper.contains("OK")) ElmStatus.OK else ElmStatus.MALFORMED
        }
        val tokens = PidDecoder.hexTokens(raw)
        if (tokens.isEmpty()) {
            return if (upper.contains("NO DATA")) ElmStatus.NO_DATA else ElmStatus.MALFORMED
        }
        val mode = cmd.take(2).toIntOrNull(16) ?: return ElmStatus.OK
        val expectedPositive = mode + 0x40
        // Negative response: 7F <service> <NRC>. 11/12 mean service/subfunction not supported.
        val negIdx = tokens.indexOf(0x7F)
        if (negIdx >= 0 && negIdx + 2 < tokens.size && tokens[negIdx + 1] == mode) {
            val nrc = tokens[negIdx + 2]
            return if (nrc == 0x11 || nrc == 0x12) ElmStatus.UNSUPPORTED_COMMAND else ElmStatus.MALFORMED
        }
        if (tokens.none { it == expectedPositive }) return ElmStatus.MALFORMED
        if (mode == 1 || mode == 2) {
            val requested = cmd.drop(2).take(2).toIntOrNull(16)
            if (requested != null) {
                // A positive reply must echo the requested PID; a reply for another PID is not our data.
                val matches = tokens.indices.any { i ->
                    tokens[i] == expectedPositive && i + 1 < tokens.size && tokens[i + 1] == requested
                }
                if (!matches) return ElmStatus.MALFORMED
            }
        }
        return ElmStatus.OK
    }
}

/**
 * ELM327 client with single-flight command scheduling, bounded retries, adaptive polling
 * timeouts and tolerant initialisation for clone adapters. Requests are serialised by a Mutex.
 */
class Elm327Client(
    private val transport: ObdTransport,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val commandMutex = Mutex()

    @Volatile
    private var adaptiveMs: Long = 2000L

    val isOpen: Boolean get() = transport.isOpen

    suspend fun open() {
        transport.open()
    }

    fun close() {
        transport.close()
    }

    private fun effectiveTimeout(requestedMs: Long): Long =
        requestedMs.coerceAtMost(adaptiveMs.coerceIn(1200L, 3500L))

    private fun recordSuccess() {
        adaptiveMs = (adaptiveMs * 9 / 10).coerceAtLeast(1200L)
    }

    private fun recordTimeout(requestedMs: Long) {
        adaptiveMs = (adaptiveMs * 3 / 2).coerceAtMost(minOf(requestedMs.coerceAtLeast(1200L), 3500L))
    }

    /**
     * Sends one command and waits for the ELM prompt. A single-flight mutex guarantees that
     * polling and diagnostic scans can never interleave bytes on the serial link.
     */
    suspend fun execute(
        command: String,
        timeoutMs: Long = 2200,
        retries: Int = 1,
        adaptive: Boolean = timeoutMs <= 2500,
    ): CommandOutcome = commandMutex.withLock {
        val cmd = command.trim().uppercase(Locale.US)
        if (!transport.isOpen) throw ObdException(ObdError(ObdErrorType.DISCONNECTED, "Adapter is not connected"))
        val started = clock()
        var attempt = 0
        while (true) {
            attempt++
            val effTimeout = if (adaptive) effectiveTimeout(timeoutMs) else timeoutMs
            try {
                transport.drain()
                transport.write((cmd + "\r").toByteArray(Charsets.US_ASCII))
            } catch (e: ObdException) {
                throw e
            } catch (e: Exception) {
                transport.close()
                throw ObdException(ObdError(ObdErrorType.DISCONNECTED, "Adapter transport write failed: ${e.message ?: "I/O error"}", e))
            }
            val read = try {
                transport.readUntilPrompt(effTimeout)
            } catch (e: ObdException) {
                throw e
            } catch (e: Exception) {
                transport.close()
                throw ObdException(ObdError(ObdErrorType.DISCONNECTED, "Adapter transport read failed: ${e.message ?: "I/O error"}", e))
            }
            if (read.eof) {
                transport.close()
                throw ObdException(ObdError(ObdErrorType.DISCONNECTED, "Adapter closed the transport connection"))
            }
            val status = if (read.timedOut) ElmStatus.TIMEOUT else ElmParser.classify(cmd, read.data)
            val normalized = ElmParser.normalize(read.data, cmd)
            val outcome = CommandOutcome(cmd, read.data, normalized, status, elapsedMs = (clock() - started).coerceAtLeast(0), attempts = attempt)
            when (status) {
                ElmStatus.OK -> {
                    if (adaptive) recordSuccess()
                    return@withLock outcome
                }
                ElmStatus.TIMEOUT -> {
                    runCatching { transport.drain() }
                    if (adaptive) recordTimeout(timeoutMs)
                    if (attempt <= retries) { delay(50L * attempt); continue }
                    return@withLock outcome
                }
                ElmStatus.STOPPED, ElmStatus.ADAPTER_ERROR -> {
                    runCatching { transport.drain() }
                    if (attempt <= retries) { delay(80L * attempt); continue }
                    return@withLock outcome
                }
                ElmStatus.NO_DATA, ElmStatus.UNSUPPORTED_COMMAND, ElmStatus.UNABLE_TO_CONNECT,
                ElmStatus.EMPTY, ElmStatus.MALFORMED, ElmStatus.DISCONNECTED -> return@withLock outcome
            }
        }
        throw IllegalStateException("unreachable")
    }

    /**
     * Initialises the adapter tolerantly through the registered adapter driver. Unsupported
     * optional AT commands are recorded but do not abort initialisation; a verified positive
     * Mode 01 response from the ECU is required before monitoring can begin.
     */
    suspend fun initialize(): AdapterInfo = initializeWith(AdapterRegistry.defaultDriver()).info

    suspend fun initializeWith(
        driver: AdapterDriver,
        onStage: (ConnectionStage) -> Unit = {},
    ): AdapterInitialization = driver.initialize(this, onStage)

    suspend fun ensureOpen() {
        if (!transport.isOpen) transport.open()
    }

    suspend fun queryPid(pid: Int, timeoutMs: Long = 2200, retries: Int = 1, fastSuffix: Boolean = false): PidQuery {
        // ELM327 fast-response suffix "1" asks for the first/only ECU response. Callers only enable
        // it for CAN after 0100 proved a single ECU reply; multiple-ECU buses keep the plain request.
        val cmd = String.format(Locale.US, "01%02X", pid) + if (fastSuffix) "1" else ""
        val outcome = execute(cmd, timeoutMs = timeoutMs, retries = retries)
        if (outcome.status == ElmStatus.OK) {
            val measurement = PidDecoder.toMeasurement(pid, outcome.raw, clock())
            if (measurement == null) {
                return PidQuery(outcome.copy(status = ElmStatus.MALFORMED), null)
            }
            return PidQuery(outcome, measurement)
        }
        return PidQuery(outcome, null)
    }

    suspend fun queryRaw(command: String, timeoutMs: Long = 2200, retries: Int = 1): CommandOutcome = execute(command, timeoutMs, retries)

    suspend fun clearDiagnosticCodes(): CommandOutcome = execute("04", timeoutMs = 6000, retries = 1, adaptive = false)

    companion object {
        fun parseProtocolCode(dpn: String): String? {
            val lastLine = dpn.lines().map { it.trim() }.lastOrNull { it.isNotEmpty() } ?: return null
            val upper = lastLine.uppercase(Locale.US)
            // ATDPN returns "A<code>" when automatic protocol search is enabled, or just "<code>" otherwise.
            // A bare "A" is an incomplete auto prefix, not protocol A (which appears as "AA").
            if (upper == "A") return null
            val code = if (upper.length > 1 && upper.startsWith("A")) upper.substring(1) else upper
            return code.takeIf { it.length == 1 && (it[0] in '1'..'9' || it[0] in 'A'..'C') }
        }

        fun protocolDescription(code: String): String = when (code.uppercase(Locale.US)) {
            "1" -> "SAE J1850 PWM (41.6 kbit/s)"
            "2" -> "SAE J1850 VPW (10.4 kbit/s)"
            "3" -> "ISO 9141-2 (5 baud init, 10.4 kbit/s)"
            "4" -> "ISO 14230-4 KWP (5 baud init, 10.4 kbit/s)"
            "5" -> "ISO 14230-4 KWP (fast init, 10.4 kbit/s)"
            "6" -> "ISO 15765-4 CAN (11-bit ID, 500 kbit/s)"
            "7" -> "ISO 15765-4 CAN (29-bit ID, 500 kbit/s)"
            "8" -> "ISO 15765-4 CAN (11-bit ID, 250 kbit/s)"
            "9" -> "ISO 15765-4 CAN (29-bit ID, 250 kbit/s)"
            "A" -> "SAE J1939 CAN (29-bit ID, 250 kbit/s)"
            "B" -> "User CAN 1"
            "C" -> "User CAN 2"
            else -> "Unknown ELM protocol code $code"
        }
    }
}
