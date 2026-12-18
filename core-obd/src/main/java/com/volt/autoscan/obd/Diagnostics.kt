package com.volt.autoscan.obd

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import java.util.Locale

object DiagnosticOperations {
    private val freezeFramePids = listOf(
        0x04, 0x05, 0x06, 0x07, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11, 0x1F, 0x21, 0x2F, 0x33, 0x42, 0x44, 0x5E
    )

    /**
     * Explicit user-triggered diagnostic scan: Mode 03 stored, Mode 07 pending, Mode 0A permanent.
     * Freeze frame (Mode 02) is read only when stored codes exist and the ECU offers frame data.
     * The whole sequence is bounded by [budgetMs] so a slow/unresponsive adapter cannot hold the
     * polling gate indefinitely.
     */
    suspend fun scan(
        client: Elm327Client,
        clock: () -> Long = { System.currentTimeMillis() },
        includeFreezeFrame: Boolean = true,
        budgetMs: Long = 20_000L,
    ): DtcScanResult {
        return try {
            withTimeout(budgetMs.coerceAtLeast(1L)) {
                scanWithinBudget(client, clock, includeFreezeFrame)
            }
        } catch (e: TimeoutCancellationException) {
            throw ObdException(
                ObdError(
                    ObdErrorType.TIMEOUT,
                    "Diagnostic scan exceeded its ${budgetMs / 1000.0}s time budget; no partial scan was stored. Check adapter/ECU responsiveness and retry.",
                    e,
                    stage = ConnectionStage.ECU_RESPONDING,
                    recovery = RecoveryHints.forError(ObdErrorType.TIMEOUT, ConnectionStage.ECU_RESPONDING),
                )
            )
        }
    }

    private suspend fun scanWithinBudget(
        client: Elm327Client,
        clock: () -> Long,
        includeFreezeFrame: Boolean,
    ): DtcScanResult {
        val warnings = mutableListOf<String>()
        val stored = queryMode(client, DtcMode.STORED, warnings)
        val pending = queryMode(client, DtcMode.PENDING, warnings)
        val permanent = queryMode(client, DtcMode.PERMANENT, warnings)
        var freeze: Map<Int, Measurement> = emptyMap()
        var freezeAvailable = false
        if (includeFreezeFrame && stored.isNotEmpty()) {
            val ff = client.execute("020200", timeoutMs = 2500, retries = 0, adaptive = false)
            if (ff.status == ElmStatus.OK) {
                freezeAvailable = true
                val values = LinkedHashMap<Int, Measurement>()
                for (pid in freezeFramePids) {
                    val cmd = String.format(Locale.US, "02%02X00", pid)
                    val r = client.execute(cmd, timeoutMs = 1800, retries = 0, adaptive = false)
                    if (r.status == ElmStatus.OK) {
                        PidDecoder.toFreezeFrameMeasurement(pid, r.raw, clock())?.let { values[pid] = it }
                    }
                }
                freeze = values
            }
        }
        return DtcScanResult(stored, pending, permanent, freezeAvailable, freeze, warnings)
    }

    private suspend fun queryMode(client: Elm327Client, mode: DtcMode, warnings: MutableList<String>): List<String> {
        val cmd = String.format(Locale.US, "%02X", mode.mode)
        val outcome = client.execute(cmd, timeoutMs = 5000, retries = 1, adaptive = false)
        return when (outcome.status) {
            ElmStatus.OK -> PidDecoder.parseDtcCodes(outcome.raw, mode)
            ElmStatus.NO_DATA -> emptyList()
            ElmStatus.UNSUPPORTED_COMMAND -> {
                warnings.add("Mode ${cmd}: not supported by this adapter/ECU")
                emptyList()
            }
            else -> {
                warnings.add("Mode ${cmd}: ${outcome.status}")
                emptyList()
            }
        }
    }

    /** Mode 04. The caller must enforce parked-only confirmation and must never call this automatically. */
    suspend fun clear(client: Elm327Client): CommandOutcome = client.clearDiagnosticCodes()

    fun clearSucceeded(outcome: CommandOutcome): Boolean =
        outcome.status == ElmStatus.OK && PidDecoder.hexTokens(outcome.raw).contains(0x44)
}
