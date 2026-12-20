package com.volt.autoscan.obd

/** Reliability is earned by live validation, never by bitmap advertisement alone. */
enum class Reliability { WORKING, UNRELIABLE, UNSUPPORTED, NOT_TESTED, MANUFACTURER_SPECIFIC }

enum class Provenance { ECU_MEASURED, CALCULATED, ESTIMATED, UNAVAILABLE }

enum class SensorPriority { FAST, MEDIUM, SLOW, EVENT }

enum class ObdErrorType {
    BLUETOOTH_UNAVAILABLE, PERMISSION_DENIED, CONNECTION_FAILED, ADAPTER_INIT_FAILED,
    ECU_COMMUNICATION_FAILED, UNSUPPORTED_PROTOCOL, UNSUPPORTED_PID, INVALID_RESPONSE,
    TIMEOUT, DISCONNECTED, NO_DATA, ADAPTER_ERROR, STOPPED, MALFORMED_RESPONSE,
    UNSUPPORTED_ADAPTER, TRANSPORT_UNAVAILABLE, DEVICE_DETACHED,
}

/**
 * Distinct connection stages reported to the UI and stored with errors. Socket/pairing success
 * is never conflated with adapter initialisation or an actual ECU response.
 */
enum class ConnectionStage(val label: String) {
    DISCONNECTED("Disconnected"),
    ADAPTER_DISCOVERED("Adapter discovered"),
    TRANSPORT_CONNECTING("Connecting physical transport"),
    TRANSPORT_CONNECTED("Physical transport connected"),
    ADAPTER_INITIALIZING("Initialising adapter protocol"),
    ADAPTER_INITIALIZED("Adapter initialised"),
    VEHICLE_PROTOCOL_DETECTED("Vehicle protocol detected"),
    ECU_RESPONDING("ECU responding"),
    LIVE_DATA("Live diagnostic data available"),
    RECONNECTING("Reconnecting"),
    FAILED("Connection failed"),
}

data class ObdError(
    val type: ObdErrorType,
    val message: String,
    val cause: Throwable? = null,
    val stage: ConnectionStage? = null,
    val recovery: String? = null,
)

/** Transport-neutral recovery guidance attached to user-visible session errors. */
object RecoveryHints {
    fun forError(type: ObdErrorType, stage: ConnectionStage?): String = when (type) {
        ObdErrorType.PERMISSION_DENIED -> "Grant the requested Nearby devices / Bluetooth or USB permission in Android settings, then retry Reconnect."
        ObdErrorType.BLUETOOTH_UNAVAILABLE -> "Turn Bluetooth on, confirm the device has a working Bluetooth adapter, then retry."
        ObdErrorType.TIMEOUT -> when (stage) {
            ConnectionStage.TRANSPORT_CONNECTING -> "Check the adapter is powered and reachable on the selected connection (Bluetooth/Wi-Fi/USB) or target address/port, then retry."
            ConnectionStage.TRANSPORT_CONNECTED, ConnectionStage.ADAPTER_INITIALIZING -> "The adapter did not answer. Check adapter power/seating and that the selected transport/profile matches it, then retry."
            else -> "The ECU/adapter did not answer in time. Check ignition and connection, then retry."
        }
        ObdErrorType.UNSUPPORTED_ADAPTER -> "This adapter/transport profile is not supported. Use a standard ELM327-compatible adapter or select the correct BLE profile / USB device."
        ObdErrorType.UNSUPPORTED_PROTOCOL -> "The vehicle protocol or OBD-II service is not supported by the generic app implementation. Use a compatible vehicle/adapter; no proprietary diagnostics are provided."
        ObdErrorType.TRANSPORT_UNAVAILABLE -> "Check Wi-Fi/Bluetooth/USB is enabled and that the selected network/device is attached, then retry."
        ObdErrorType.DEVICE_DETACHED -> "The USB adapter was detached. Reconnect the OTG adapter and connect again."
        ObdErrorType.ADAPTER_INIT_FAILED -> "The adapter did not complete ELM327 initialisation. Confirm it is an ELM327-compatible adapter and not a different peripheral, then retry."
        ObdErrorType.ECU_COMMUNICATION_FAILED -> "The adapter is alive but the ECU did not answer. Check ignition is on, adapter is seated and the vehicle supports OBD-II."
        ObdErrorType.INVALID_RESPONSE, ObdErrorType.MALFORMED_RESPONSE -> "The adapter returned an invalid frame. Check the selected profile/chipset, cable/connection quality, then retry."
        ObdErrorType.DISCONNECTED -> "The adapter link dropped. Check power/cable/Wi-Fi and retry; monitoring reconnects automatically while enabled."
        ObdErrorType.CONNECTION_FAILED -> "Could not open the selected adapter connection. Check the target is powered, in range and configured correctly, then retry."
        else -> "Retry the connection. If it keeps failing, verify the adapter, ignition and vehicle OBD-II support."
    }

    fun enrich(error: ObdError, stage: ConnectionStage?): ObdError = error.copy(
        stage = error.stage ?: stage,
        recovery = error.recovery ?: forError(error.type, error.stage ?: stage),
    )
}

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

enum class DtcUrgency(val label: String) {
    IMMEDIATE("Immediate — stop safely"), SOON("Inspect soon"), MONITOR("Monitor / emissions"), UNKNOWN("Unknown — consult service data")
}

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
    val urgency: DtcUrgency = DtcUrgency.UNKNOWN,
    val plainLanguage: String = "",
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
