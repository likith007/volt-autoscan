package com.volt.autoscan.obd

import kotlinx.coroutines.CancellationException
import java.util.Locale

// ---------------------------------------------------------------------------------------------
// Adapter benchmark (~10 s)
// ---------------------------------------------------------------------------------------------

data class AdapterBenchmarkResult(
    val durationMs: Long,
    val attempted: Int,
    val successful: Int,
    val failed: Int,
    val timeouts: Int,
    val averageLatencyMs: Long,
    val maxLatencyMs: Long,
    val commandsPerSecond: Double,
    val statusCounts: Map<String, Int>,
    val completed: Boolean,
    val notes: List<String>,
)

/**
 * Measures real round-trip command latency on a live adapter for a bounded budget (default 10 s).
 * Never invents throughput numbers: if the link drops or responds slowly, the measured counts and
 * statuses say exactly that. Runs through [Elm327Client] so single-flight scheduling is preserved.
 */
object AdapterBenchmark {
    const val DEFAULT_BUDGET_MS = 10_000L

    suspend fun run(
        client: Elm327Client,
        clock: () -> Long = { System.currentTimeMillis() },
        budgetMs: Long = DEFAULT_BUDGET_MS,
        command: String = "010C",
        maxCommands: Int = Int.MAX_VALUE,
        perCommandTimeoutMs: Long = 1200L,
    ): AdapterBenchmarkResult {
        val budget = budgetMs.coerceAtLeast(200L)
        val started = clock()
        var attempted = 0
        var successful = 0
        var failed = 0
        var timeouts = 0
        var totalLatency = 0L
        var maxLatency = 0L
        val statuses = LinkedHashMap<String, Int>()
        val notes = mutableListOf<String>()
        var completed = false
        while (attempted < maxCommands) {
            val before = clock()
            if (attempted > 0 && before - started >= budget) {
                completed = true
                break
            }
            val outcome = try {
                client.execute(command, timeoutMs = perCommandTimeoutMs, retries = 0, adaptive = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notes += "Benchmark interrupted: ${e.message ?: e.javaClass.simpleName}"
                break
            }
            attempted++
            val latency = (outcome.elapsedMs.takeIf { it > 0 } ?: (clock() - before)).coerceAtLeast(0)
            totalLatency += latency
            if (latency > maxLatency) maxLatency = latency
            val key = outcome.status.name
            statuses[key] = (statuses[key] ?: 0) + 1
            if (outcome.status == ElmStatus.OK || outcome.status == ElmStatus.NO_DATA) successful++ else {
                failed++
                if (outcome.status == ElmStatus.TIMEOUT) timeouts++
            }
            if (clock() - started >= budget) {
                completed = true
                break
            }
        }
        if (notes.none { it.startsWith("Benchmark interrupted") }) completed = attempted > 0
        val duration = (clock() - started).coerceAtLeast(1L)
        if (notes.isEmpty() && attempted == 0) notes += "No responses were measured."
        if (failed > 0) notes += "$failed request(s) did not succeed; treat throughput as a lower bound on a marginal link."
        if (timeouts > 0) notes += "$timeouts request(s) timed out within ${perCommandTimeoutMs} ms."
        return AdapterBenchmarkResult(
            durationMs = duration,
            attempted = attempted,
            successful = successful,
            failed = failed,
            timeouts = timeouts,
            averageLatencyMs = if (attempted > 0) totalLatency / attempted else 0L,
            maxLatencyMs = maxLatency,
            commandsPerSecond = if (attempted > 0) attempted * 1000.0 / duration else 0.0,
            statusCounts = statuses,
            completed = completed,
            notes = notes,
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Safe raw terminal policy
// ---------------------------------------------------------------------------------------------

enum class TerminalDecision { ALLOWED, BLOCKED }

data class TerminalVerdict(val decision: TerminalDecision, val reason: String? = null, val normalized: String = "") {
    val allowed: Boolean get() = decision == TerminalDecision.ALLOWED
}

/**
 * Strict read-only allowlist policy for the manual raw terminal. Only OBD read services
 * (01/02/03/06/07/09/0A/21/22) and adapter identity/state queries (ATI, ATRV, ATDP, ATDPN) are
 * allowed. Anything that clears codes, actuates hardware, writes ECU memory, changes security
 * access, resets or reconfigures the adapter, or injects multi-command syntax is blocked so a
 * terminal command can never clear faults or disrupt the live monitoring session.
 */
object RawTerminalPolicy {
    private val safeAtExact = setOf("ATI", "ATRV", "ATDP", "ATDPN")
    private val blockedObdModes = setOf("04", "08", "0E", "0F", "10", "11", "14", "27", "28", "2E", "2F", "31", "34", "35", "36", "37", "3D", "3E", "85")
    private val allowedObdModes = setOf("01", "02", "03", "06", "07", "09", "0A", "21", "22")

    fun inspect(raw: String): TerminalVerdict {
        val command = raw.trim().uppercase(Locale.US).replace(Regex("\\s+"), "")
        if (command.isEmpty()) return TerminalVerdict(TerminalDecision.BLOCKED, "Enter a command.")
        if (command.length > 32) return TerminalVerdict(TerminalDecision.BLOCKED, "Command is too long (max 32 characters).")
        if (!command.matches(Regex("[A-Z0-9]+"))) return TerminalVerdict(TerminalDecision.BLOCKED, "Only letters and digits are accepted; no separators or multi-command input.")
        if (command.startsWith("AT") || command.startsWith("ST")) {
            if (command.startsWith("ST")) {
                return TerminalVerdict(TerminalDecision.BLOCKED, "ST vendor-specific commands are not allowlisted in the safe terminal.")
            }
            if (command in safeAtExact) {
                return TerminalVerdict(TerminalDecision.ALLOWED, null, command)
            }
            return TerminalVerdict(
                TerminalDecision.BLOCKED,
                "Adapter reset/settings commands are blocked in the read-only terminal so the live session cannot be disrupted. Allowed AT queries: ${safeAtExact.sorted().joinToString(", ")}.",
            )
        }
        if (!command.matches(Regex("[0-9A-F]+")) || command.length < 2 || command.length % 2 != 0) {
            return TerminalVerdict(TerminalDecision.BLOCKED, "OBD commands must be an even-length hex string, e.g. 010C or 03.")
        }
        if (command.length > 16) return TerminalVerdict(TerminalDecision.BLOCKED, "OBD command is too long (max 8 bytes).")
        val mode = command.take(2)
        if (mode in blockedObdModes) {
            val why = when (mode) {
                "04" -> "Mode 04 clears trouble codes and readiness monitors; use the guarded Clear action instead."
                "08" -> "Mode 08 controls actuators and is blocked in a safe terminal."
                "2E", "2F", "31", "34", "36", "37" -> "ECU write/control/download services (Mode $mode) are blocked."
                "27" -> "Security access seed/key exchange is blocked."
                else -> "Mode $mode is not allowlisted for safe read-only use."
            }
            return TerminalVerdict(TerminalDecision.BLOCKED, why)
        }
        if (mode !in allowedObdModes) {
            return TerminalVerdict(TerminalDecision.BLOCKED, "Mode $mode is not allowlisted. Allowed read modes: $allowedObdModes.")
        }
        val needsPayload = mode in setOf("01", "02", "06", "09", "21", "22")
        if (needsPayload && command.length < 4) {
            return TerminalVerdict(TerminalDecision.BLOCKED, "Mode $mode requires at least one data/identifier byte.")
        }
        return TerminalVerdict(TerminalDecision.ALLOWED, null, command)
    }
}

// ---------------------------------------------------------------------------------------------
// Custom manufacturer PID (Mode 21 / 22 only)
// ---------------------------------------------------------------------------------------------

data class CustomPidSpec(
    val name: String,
    val mode: Int,
    val pidHex: String,
    val formula: String,
    val unit: String = "",
    val header: String = "",
    val minValue: Double? = null,
    val maxValue: Double? = null,
)

data class CustomPidReading(
    val value: Double?,
    val display: String,
    val raw: String,
    val status: String,
    val verifiedReply: Boolean,
)

object CustomPidEngine {
    /** Validates the spec before saving or sending anything. Blank header means the adapter default. */
    fun validate(spec: CustomPidSpec): String? {
        if (spec.name.isBlank() || spec.name.length > 48) return "Name must be 1–48 characters."
        if (spec.mode != 21 && spec.mode != 22) return "Only Mode 21 or Mode 22 read-data-by-identifier is supported."
        val pid = spec.pidHex.trim().uppercase(Locale.US)
        if (!pid.matches(Regex("[0-9A-F]{2,8}")) || pid.length % 2 != 0) return "PID bytes must be 1–4 hex bytes (e.g. F190)."
        if (spec.header.isNotBlank() && !spec.header.trim().matches(Regex("[0-9A-Fa-f]{3,6}"))) return "Header must be 3–6 hex digits or blank."
        if (spec.header.isNotBlank()) return "Custom non-default headers are not sent by the safe reader; clear the header field."
        if (spec.formula.isBlank() || spec.formula.length > 64) return "Formula must be 1–64 characters using A,B,C,D and + - * / ( )."
        if (FormulaEvaluator.validate(spec.formula) != null) return FormulaEvaluator.validate(spec.formula)
        if (spec.unit.length > 12) return "Unit is too long (max 12 characters)."
        val min = spec.minValue
        val max = spec.maxValue
        if (min != null && max != null && min > max) return "Min value cannot be greater than max value."
        return null
    }

    private fun modeByte(mode: Int): Int = when (mode) {
        21 -> 0x21
        22 -> 0x22
        else -> mode
    }

    fun buildRequest(spec: CustomPidSpec): String {
        require(validate(spec) == null) { validate(spec) ?: "Invalid custom PID" }
        return String.format(Locale.US, "%02X", modeByte(spec.mode)) + spec.pidHex.trim().uppercase(Locale.US)
    }

    /** Positive reply must echo service (mode + 0x40) and all requested identifier bytes. */
    fun extractDataBytes(mode: Int, pidHex: String, raw: String): IntArray? {
        val tokens = PidDecoder.hexTokens(raw)
        val positive = modeByte(mode) + 0x40
        val pidBytes = pidHex.trim().chunked(2).mapNotNull { it.toIntOrNull(16) }
        if (pidBytes.isEmpty()) return null
        for (i in tokens.indices) {
            if (tokens[i] != positive) continue
            var match = true
            for (j in pidBytes.indices) {
                if (i + 1 + j >= tokens.size || tokens[i + 1 + j] != pidBytes[j]) { match = false; break }
            }
            if (match) {
                val start = i + 1 + pidBytes.size
                return tokens.subList(start, tokens.size).toIntArray()
            }
        }
        return null
    }

    /** Executes one explicit user-triggered read. Never fabricates a value on a missing/invalid reply. */
    suspend fun read(client: Elm327Client, spec: CustomPidSpec, timeoutMs: Long = 2500L): CustomPidReading {
        val error = validate(spec)
        if (error != null) return CustomPidReading(null, "--", "", "INVALID: $error", false)
        val request = buildRequest(spec)
        val outcome = client.execute(request, timeoutMs = timeoutMs, retries = 0, adaptive = false)
        if (outcome.status != ElmStatus.OK && outcome.status != ElmStatus.NO_DATA) {
            return CustomPidReading(null, "--", outcome.raw.trim(), "NO REPLY (${outcome.status})", false)
        }
        val data = extractDataBytes(spec.mode, spec.pidHex, outcome.raw)
        if (data == null || data.isEmpty()) {
            return CustomPidReading(null, "--", outcome.raw.trim(), "NO VERIFIED MODE ${spec.mode} REPLY", false)
        }
        val value = FormulaEvaluator.evaluate(spec.formula, data)
        if (value == null || !value.isFinite()) {
            return CustomPidReading(null, "--", outcome.raw.trim(), "REPLY DID NOT MATCH FORMULA (need bytes A–D)", true)
        }
        val min = spec.minValue
        val max = spec.maxValue
        if ((min != null && value < min) || (max != null && value > max)) {
            return CustomPidReading(null, "--", outcome.raw.trim(), "OUTSIDE CONFIGURED RANGE", true)
        }
        val text = String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')
        return CustomPidReading(value, text, outcome.raw.trim(), "VERIFIED MODE ${spec.mode} REPLY", true)
    }
}

/** Minimal arithmetic evaluator for A,B,C,D byte formulas. No scripting, no reflection. */
object FormulaEvaluator {
    fun validate(formula: String): String? {
        val result = parse(formula, validateOnly = true)
        return result.error
    }

    fun evaluate(formula: String, bytes: IntArray): Double? {
        if (bytes.isEmpty()) return null
        val result = parse(formula, validateOnly = false, byte = { idx -> if (idx < bytes.size) bytes[idx].toDouble() else Double.NaN })
        val v = result.value
        return if (result.error == null && v.isFinite()) v else null
    }

    private data class Result(val value: Double, val error: String?)

    private class Parser(
        private val s: String,
        private val validateOnly: Boolean,
        private val byte: (Int) -> Double,
    ) {
        private var pos = 0
        private var depth = 0
        private var failure: String? = null

        fun run(): Result {
            val value = expr()
            skip()
            if (failure == null && pos != s.length) failure = "Unexpected trailing characters."
            return Result(value, failure)
        }

        private fun skip() { while (pos < s.length && s[pos].isWhitespace()) pos++ }

        private fun expr(): Double {
            var v = term()
            while (failure == null) {
                skip()
                if (pos < s.length && (s[pos] == '+' || s[pos] == '-')) {
                    val op = s[pos++]
                    val r = term()
                    v = if (op == '+') v + r else v - r
                } else break
            }
            return v
        }

        private fun term(): Double {
            var v = factor()
            while (failure == null) {
                skip()
                if (pos < s.length && (s[pos] == '*' || s[pos] == '/')) {
                    val op = s[pos++]
                    val r = factor()
                    v = if (op == '*') v * r else if (r == 0.0) {
                        if (!validateOnly) failure = "Division by zero."
                        Double.NaN
                    } else v / r
                } else break
            }
            return v
        }

        private fun factor(): Double {
            skip()
            if (pos >= s.length) { failure = "Unexpected end of formula."; return Double.NaN }
            val c = s[pos]
            if (c == '+') { pos++; return factor() }
            if (c == '-') { pos++; return -factor() }
            if (c == '(') {
                depth++
                if (depth > 16) { failure = "Formula is nested too deeply."; return Double.NaN }
                pos++
                val v = expr()
                skip()
                if (pos >= s.length || s[pos] != ')') { failure = "Missing closing parenthesis."; return Double.NaN }
                pos++
                depth--
                return v
            }
            if (c in 'A'..'D') {
                pos++
                if (validateOnly) return 0.0
                val raw = byte(c - 'A')
                if (!raw.isFinite()) { failure = "Formula needs byte $c, but the reply did not contain it."; return Double.NaN }
                return raw
            }
            if (c.isDigit() || c == '.') {
                val start = pos
                while (pos < s.length && (s[pos].isDigit() || s[pos] == '.')) pos++
                val num = s.substring(start, pos).toDoubleOrNull()
                if (num == null) { failure = "Invalid number."; return Double.NaN }
                return num
            }
            failure = "Unexpected character '$c'."
            return Double.NaN
        }
    }

    private fun parse(formula: String, validateOnly: Boolean, byte: (Int) -> Double = { 0.0 }): Result {
        if (formula.length > 64) return Result(Double.NaN, "Formula is too long.")
        val s = formula.trim()
        if (s.isEmpty()) return Result(Double.NaN, "Formula is empty.")
        return Parser(s, validateOnly, byte).run()
    }
}

// ---------------------------------------------------------------------------------------------
// Adapter & PID health report + sanitized diagnostic log
// ---------------------------------------------------------------------------------------------

data class PidHealthItem(
    val pid: Int,
    val code: String,
    val name: String,
    val supported: Boolean,
    val working: Boolean,
    val status: String,
    val latestValue: String = "",
    val detail: String = "",
)

data class AdapterHealthReport(
    val firmware: String,
    val protocol: String,
    val protocolCode: String?,
    val ecuVerified: Boolean,
    val initCommandsOk: List<String>,
    val initCommandsFailed: List<String>,
    val fastResponseSuffix: Boolean,
    val averageLatencyMs: Long?,
    val supportedCount: Int,
    val totalCount: Int,
    val checklist: List<PidHealthItem>,
    val logText: String,
)

/** Removes personal or device-identifying text from anything before it is shown or copied. */
object DiagnosticLogSanitizer {
    private val url = Regex("(?i)https?://\\S+")
    private val email = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val mac = Regex("(?i)\\b(?:[0-9a-f]{2}[:-]){5}[0-9a-f]{2}\\b")
    private val uuid = Regex("(?i)\\b[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}\\b")
    private val vinLike = Regex("\\b(?=[A-HJ-NPR-Z0-9]{17}\\b)(?=[A-HJ-NPR-Z0-9]*[A-Z])(?=[A-HJ-NPR-Z0-9]*[0-9])[A-HJ-NPR-Z0-9]{17}\\b")
    private val path = Regex("(?<![A-Za-z0-9])/(?:[A-Za-z0-9._-]+/)+[A-Za-z0-9._-]*")
    private val longDigits = Regex("(?<!\\d)\\+?\\d[\\d\\s-]{7,}\\d(?!\\d)")

    fun sanitize(input: String): String = input.lineSequence().joinToString("\n") { raw ->
        var line = raw.replace('\r', ' ').filter { it == '\t' || it.code in 32..126 || it == '°' || it == 'λ' || it == '₹' }
        line = url.replace(line, "[url]")
        line = email.replace(line, "[email]")
        line = mac.replace(line, "[device-id]")
        line = uuid.replace(line, "[device-id]")
        line = path.replace(line, "[path]")
        line = vinLike.replace(line, "[redacted-id]")
        line = longDigits.replace(line, "[redacted-number]")
        line.trimEnd().take(200)
    }.trim()
}

object AdapterHealth {
    fun build(
        adapterInfo: AdapterInfo?,
        protocol: VehicleProtocol?,
        sensors: List<SensorRecord>,
        benchmark: AdapterBenchmarkResult? = null,
        measurements: Map<Int, Measurement> = emptyMap(),
        clockMs: Long? = null,
    ): AdapterHealthReport {
        val identity = adapterInfo?.identity?.trim().orEmpty()
        val stn = adapterInfo?.adapterCapabilities?.reportedStnVersion?.trim().orEmpty()
        val firmware = when {
            identity.isNotEmpty() && stn.isNotEmpty() && !identity.contains(stn, ignoreCase = true) -> "$identity / STN $stn"
            identity.isNotEmpty() -> identity
            else -> "Not connected (firmware not verified)"
        }
        val protocolText = adapterInfo?.protocolDescription?.takeIf { it.isNotBlank() }
            ?: protocol?.name?.takeIf { it.isNotBlank() }
            ?: "Not detected (connect with ignition on)"
        val protocolCode = adapterInfo?.protocolCode ?: protocol?.code
        val checklist = sensors.sortedBy { it.pid }.map { s ->
            val def = PidCatalog.get(s.pid)
            val m = measurements[s.pid]
            val latest = m?.takeIf { it.reliability == Reliability.WORKING }?.formatted(def?.decimals ?: 1)
                ?.let { v -> if (v == "--") "" else "$v ${def?.unit.orEmpty()}".trim() }
                ?: s.lastDisplay?.takeIf { it.isNotBlank() } ?: ""
            PidHealthItem(
                pid = s.pid,
                code = "0x" + s.pid.toString(16).uppercase(Locale.US).padStart(2, '0'),
                name = s.name,
                supported = s.advertised && s.status != Reliability.UNSUPPORTED,
                working = s.status == Reliability.WORKING,
                status = s.status.name,
                latestValue = DiagnosticLogSanitizer.sanitize(latest),
                detail = if (s.status == Reliability.WORKING) "" else DiagnosticLogSanitizer.sanitize(s.detail.orEmpty()),
            )
        }
        val supported = checklist.count { it.supported }
        val latency = benchmark?.averageLatencyMs?.takeIf { benchmark.attempted > 0 }
        val log = buildString {
            appendLine("VOLT AutoScan adapter & PID health log (sanitized; no VIN, vehicle profile, location, account or device address)")
            clockMs?.let { ms ->
                val fmt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
                fmt.timeZone = java.util.TimeZone.getTimeZone("UTC")
                appendLine("Time (UTC): ${fmt.format(java.util.Date(ms))}")
            }
            appendLine("Firmware (adapter-reported): ${DiagnosticLogSanitizer.sanitize(firmware)}")
            appendLine("Protocol: ${DiagnosticLogSanitizer.sanitize(protocolText)}${protocolCode?.let { " (code=$it)" } ?: ""}")
            appendLine("ECU verified (0100): ${adapterInfo?.ecuVerified == true}")
            appendLine("Fast-response suffix: ${if (adapterInfo?.fastResponseSuffix == true) "enabled (single-ECU CAN)" else "disabled"}")
            appendLine("Init OK: ${adapterInfo?.supportedInitCommands?.joinToString(" ").orEmpty().ifBlank { "none" }}")
            appendLine("Init failed: ${adapterInfo?.unsupportedInitCommands?.joinToString(" ").orEmpty().ifBlank { "none" }}")
            if (benchmark != null) {
                appendLine(
                    "Benchmark: avg ${benchmark.averageLatencyMs} ms, max ${benchmark.maxLatencyMs} ms, " +
                        "attempted ${benchmark.attempted}, ok ${benchmark.successful}, failed ${benchmark.failed}, " +
                        "timeouts ${benchmark.timeouts}, ${String.format(Locale.US, "%.1f", benchmark.commandsPerSecond)} cmd/s, " +
                        "completed=${benchmark.completed}"
                )
                if (benchmark.notes.isNotEmpty()) appendLine("Benchmark notes: ${benchmark.notes.joinToString("; ")}")
            } else {
                appendLine("Benchmark: not run")
            }
            appendLine("PID checklist ($supported/${checklist.size} supported):")
            for (item in checklist) {
                val mark = if (item.supported) "SUPPORTED" else "UNSUPPORTED"
                val valPart = if (item.latestValue.isNotEmpty() && item.working) " — latest ${item.latestValue}" else ""
                val detailPart = if (item.detail.isNotEmpty()) " — ${item.detail}" else ""
                appendLine("  [$mark] ${item.code} ${item.name} — ${item.status}$valPart$detailPart")
            }
        }
        return AdapterHealthReport(
            firmware = DiagnosticLogSanitizer.sanitize(firmware).take(80),
            protocol = DiagnosticLogSanitizer.sanitize(protocolText).take(100),
            protocolCode = protocolCode,
            ecuVerified = adapterInfo?.ecuVerified == true,
            initCommandsOk = adapterInfo?.supportedInitCommands.orEmpty(),
            initCommandsFailed = adapterInfo?.unsupportedInitCommands.orEmpty(),
            fastResponseSuffix = adapterInfo?.fastResponseSuffix == true,
            averageLatencyMs = latency,
            supportedCount = supported,
            totalCount = checklist.size,
            checklist = checklist,
            logText = DiagnosticLogSanitizer.sanitize(log),
        )
    }
}
