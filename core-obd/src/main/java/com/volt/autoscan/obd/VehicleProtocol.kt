package com.volt.autoscan.obd

/** Whether the vehicle protocol reported by the adapter is implemented by the app's OBD layer. */
enum class ProtocolImplementation {
    DETECTED_IMPLEMENTED,
    DETECTED_UNSUPPORTED,
    UNKNOWN,
}

/**
 * Distinguishes protocol detection from implementation and actual ECU verification.
 * [hardwareTested] is intentionally false for all protocols in this build: no physical vehicle
 * has been validated yet. See docs/ADAPTER_COMPATIBILITY.md for the honest test matrix.
 */
data class VehicleProtocol(
    val code: String?,
    val name: String,
    val standard: String,
    val implementation: ProtocolImplementation,
    val detected: Boolean,
    val implemented: Boolean,
    val ecuResponding: Boolean,
    val verifiedByEcuResponse: Boolean,
    val hardwareTested: Boolean = false,
    val notes: String = "",
) {
    val implementationLabel: String
        get() = when (implementation) {
            ProtocolImplementation.DETECTED_IMPLEMENTED -> "Detected · generic OBD-II implemented"
            ProtocolImplementation.DETECTED_UNSUPPORTED -> "Detected · not implemented"
            ProtocolImplementation.UNKNOWN -> "Unknown / not reported"
        }

    companion object {
        private val names: Map<String, Pair<String, String>> = mapOf(
            "1" to ("SAE J1850 PWM (41.6 kbit/s)" to "SAE J1850 PWM"),
            "2" to ("SAE J1850 VPW (10.4 kbit/s)" to "SAE J1850 VPW"),
            "3" to ("ISO 9141-2 (5 baud init, 10.4 kbit/s)" to "ISO 9141-2"),
            "4" to ("ISO 14230-4 KWP (5 baud init, 10.4 kbit/s)" to "ISO 14230-4 KWP2000"),
            "5" to ("ISO 14230-4 KWP (fast init, 10.4 kbit/s)" to "ISO 14230-4 KWP2000"),
            "6" to ("ISO 15765-4 CAN (11-bit ID, 500 kbit/s)" to "ISO 15765-4 CAN"),
            "7" to ("ISO 15765-4 CAN (29-bit ID, 500 kbit/s)" to "ISO 15765-4 CAN"),
            "8" to ("ISO 15765-4 CAN (11-bit ID, 250 kbit/s)" to "ISO 15765-4 CAN"),
            "9" to ("ISO 15765-4 CAN (29-bit ID, 250 kbit/s)" to "ISO 15765-4 CAN"),
            "A" to ("SAE J1939 CAN (29-bit ID, 250 kbit/s)" to "SAE J1939"),
            "B" to ("User CAN 1" to "User CAN"),
            "C" to ("User CAN 2" to "User CAN"),
        )

        fun fromElmCode(code: String?, ecuResponding: Boolean): VehicleProtocol {
            val normalized = code?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
            if (normalized == null) {
                return VehicleProtocol(
                    code = null,
                    name = "Auto-detected protocol (code unavailable)",
                    standard = "",
                    implementation = ProtocolImplementation.UNKNOWN,
                    detected = false,
                    implemented = false,
                    ecuResponding = ecuResponding,
                    verifiedByEcuResponse = false,
                    notes = "The adapter did not report a protocol code via ATDPN; ECU communication cannot be tied to a confirmed protocol.",
                )
            }
            val entry = names[normalized]
            if (entry == null) {
                return VehicleProtocol(
                    code = normalized,
                    name = "Unknown ELM protocol code $normalized",
                    standard = "Unknown",
                    implementation = ProtocolImplementation.UNKNOWN,
                    detected = true,
                    implemented = false,
                    ecuResponding = ecuResponding,
                    verifiedByEcuResponse = false,
                    notes = "Protocol code was reported by the adapter but is not a recognised OBD-II passenger protocol.",
                )
            }
            val implemented = normalized in setOf("1", "2", "3", "4", "5", "6", "7", "8", "9")
            return VehicleProtocol(
                code = normalized,
                name = entry.first,
                standard = entry.second,
                implementation = if (implemented) ProtocolImplementation.DETECTED_IMPLEMENTED else ProtocolImplementation.DETECTED_UNSUPPORTED,
                detected = true,
                implemented = implemented,
                ecuResponding = ecuResponding,
                verifiedByEcuResponse = implemented && ecuResponding,
                notes = if (implemented) {
                    "Generic OBD-II requests (Modes 01/02/03/04/07/0A) are sent through the ELM327 command set; no vehicle-specific or manufacturer diagnostic extensions are implemented. Not verified on a physical vehicle."
                } else {
                    "Detected only: this protocol is outside passenger-car OBD-II Modes 01–0A and is not supported by this app."
                },
            )
        }

        fun descriptionForCode(code: String): String = fromElmCode(code, ecuResponding = false).name
    }
}
