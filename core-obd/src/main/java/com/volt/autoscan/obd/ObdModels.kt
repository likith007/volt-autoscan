package com.volt.autoscan.obd

/** Reliability is earned by live validation, never by bitmap advertisement alone. */
enum class Reliability { WORKING, UNRELIABLE, UNSUPPORTED, NOT_TESTED, MANUFACTURER_SPECIFIC }

enum class Provenance { ECU_MEASURED, CALCULATED, ESTIMATED, UNAVAILABLE }

enum class SensorPriority { FAST, MEDIUM, SLOW, EVENT }

enum class ObdErrorType {
    BLUETOOTH_UNAVAILABLE, PERMISSION_DENIED, CONNECTION_FAILED, ADAPTER_INIT_FAILED,
    ECU_COMMUNICATION_FAILED, UNSUPPORTED_PROTOCOL, UNSUPPORTED_PID, INVALID_RESPONSE,
    TIMEOUT, DISCONNECTED, NO_DATA, ADAPTER_ERROR, STOPPED, MALFORMED_RESPONSE
}

data class ObdError(val type: ObdErrorType, val message: String, val cause: Throwable? = null)

class ObdException(val error: ObdError) : Exception(error.message, error.cause)

data class Measurement(
    val pid: Int,
    val name: String,
    val value: Double?,
    val unit: String,
    val source: String,
    val timestampMs: Long,
    val reliability: Reliability,
    val raw: String = "",
    val displayOverride: String? = null,
    val detail: String? = null,
    val priority: SensorPriority = SensorPriority.SLOW,
    val provenance: Provenance = Provenance.ECU_MEASURED,
) {
    fun formatted(decimals: Int = 1): String {
        if (reliability != Reliability.WORKING) return "--"
        displayOverride?.let { return it }
        val v = value ?: return "--"
        if (!v.isFinite()) return "--"
        return String.format(java.util.Locale.US, "%.${decimals.coerceIn(0, 3)}f", v)
    }
}

data class PidDefinition(
    val pid: Int,
    val name: String,
    val shortName: String,
    val unit: String,
    val description: String,
    val priority: SensorPriority,
    val decimals: Int,
    val minValid: Double,
    val maxValid: Double,
    val freezeFrame: Boolean = true,
    val supported: Boolean = true,
)

data class DiagnosticCode(
    val code: String,
    val description: String,
    val category: String,
    val severity: String,
    val status: String,
    val known: Boolean,
    val likelyCauses: String = "",
    val nextChecks: String = "",
    val freezeFrame: Map<Int, String> = emptyMap(),
)

enum class DtcMode(val mode: Int, val responseService: Int, val label: String) {
    STORED(3, 0x43, "Stored"),
    PENDING(7, 0x47, "Pending"),
    PERMANENT(10, 0x4A, "Permanent"),
    FREEZE_FRAME(2, 0x42, "Freeze frame"),
}

data class DtcScanResult(
    val stored: List<String>,
    val pending: List<String>,
    val permanent: List<String>,
    val freezeFrameAvailable: Boolean,
    val freezeFrame: Map<Int, Measurement>,
    val warnings: List<String> = emptyList(),
)
