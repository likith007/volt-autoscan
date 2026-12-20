package com.volt.autoscan.obd

enum class AdapterCommandSet(val label: String) {
    ELM327_COMPATIBLE("ELM327-compatible AT/OBD command set"),
    STN_ENHANCED("STN/STN-based (ELM327 subset + STI/STDI identification only)"),
}

data class AdapterCapabilities(
    val commandSet: AdapterCommandSet,
    val reportedIdentity: String,
    val reportedStnVersion: String? = null,
    val reportedStnDeviceId: String? = null,
    val stnProbeSucceeded: Boolean = false,
    val genuineIdentityVerified: Boolean = false,
    val protocolAutoDetection: Boolean = true,
    val notes: List<String> = emptyList(),
)

data class AdapterDriverDescriptor(
    val id: String,
    val displayName: String,
    val commandSet: AdapterCommandSet,
    val compatibilityStatus: CompatibilityStatus,
    val notes: String,
)

data class AdapterInitialization(
    val info: AdapterInfo,
    val vehicleProtocol: VehicleProtocol,
    val capabilities: AdapterCapabilities,
)

/**
 * Adapter command-protocol driver. Separate from physical transports ([ObdTransport]) and from
 * the shared diagnostic engines (parser/PID discovery/monitoring/diagnostics).
 */
interface AdapterDriver {
    val descriptor: AdapterDriverDescriptor

    suspend fun initialize(
        client: Elm327Client,
        onStage: (ConnectionStage) -> Unit = {},
    ): AdapterInitialization
}

/**
 * Driver for ELM327-compatible adapters (including STN/STN-based devices that accept the ELM
 * command set). STN identity is only *reported* by optional STI/STDI probes; it is never
 * inferred from Bluetooth names/manufacturer strings and does not prove genuine hardware.
 * No STN-specific proprietary commands, OBDLink proprietary modes or vLinker/Veepeak extensions
 * are implemented beyond the common ELM327 init/OBD command path.
 */
class Elm327AdapterDriver : AdapterDriver {
    private fun singlePositiveEcuResponse(raw: String): Boolean {
        // Count positive 41 00 service headers in the raw 0100 reply. The fast-response suffix is
        // only safe when exactly one ECU answered; multi-ECU or ambiguous replies keep plain requests.
        val tokens = PidDecoder.hexTokens(raw)
        var positive = 0
        var i = 0
        while (i + 1 < tokens.size) {
            if (tokens[i] == 0x41 && tokens[i + 1] == 0x00) { positive++; i += 2 } else i++
        }
        return positive == 1
    }

    override val descriptor: AdapterDriverDescriptor = AdapterDriverDescriptor(
        id = AdapterRegistry.ELM327_DRIVER_ID,
        displayName = "ELM327-compatible adapter driver (STN/STN-based probe)",
        commandSet = AdapterCommandSet.ELM327_COMPATIBLE,
        compatibilityStatus = CompatibilityStatus.COMPATIBLE_BY_INTERFACE,
        notes = "Implements AT reset/echo/linefeeds/headers/protocol auto-detect, ATI, 0100 ECU verification, ATDPN protocol report and optional STI/STDI STN probe. Unit-tested with fake transports only; no physical adapter or vehicle verified.",
    )

    override suspend fun initialize(
        client: Elm327Client,
        onStage: (ConnectionStage) -> Unit,
    ): AdapterInitialization {
        if (!client.isOpen) client.open()
        onStage(ConnectionStage.ADAPTER_INITIALIZING)
        val supported = mutableListOf<String>()
        val unsupported = mutableListOf<String>()

        // Strict deterministic ELM327 initialisation sequence. Every required command must be
        // acknowledged; a clone that rejects one is reported as an adapter-init failure instead
        // of silently continuing with unknown echo/linefeed/header/adaptive-timing state.
        val atz = client.execute("ATZ", timeoutMs = 3500, retries = 0, adaptive = false)
        if (atz.status == ElmStatus.OK) supported.add("ATZ") else unsupported.add("ATZ")
        var requiredFailure: Pair<String, ElmStatus>? = if (atz.status == ElmStatus.OK) null else "ATZ" to atz.status
        for (cmd in REQUIRED_INIT_COMMANDS) {
            val result = client.execute(cmd, timeoutMs = 1500, retries = 0, adaptive = false)
            if (result.status == ElmStatus.OK) {
                supported.add(cmd)
            } else {
                unsupported.add(cmd)
                if (requiredFailure == null) requiredFailure = cmd to result.status
            }
        }
        if (requiredFailure != null) {
            val (failedCmd, failedStatus) = requiredFailure
            val timedOut = atz.status == ElmStatus.TIMEOUT && failedCmd == "ATZ"
            throw ObdException(
                ObdError(
                    if (timedOut) ObdErrorType.ADAPTER_INIT_FAILED else ObdErrorType.UNSUPPORTED_ADAPTER,
                    "Required adapter initialisation command $failedCmd failed ($failedStatus). " +
                        "This adapter does not complete the standard ELM327 AT init sequence " +
                        "(ATZ, ATE0, ATL0, ATS0, ATH0, ATAT1, ATSP0).",
                    stage = ConnectionStage.ADAPTER_INITIALIZING,
                    recovery = RecoveryHints.forError(
                        if (timedOut) ObdErrorType.ADAPTER_INIT_FAILED else ObdErrorType.UNSUPPORTED_ADAPTER,
                        ConnectionStage.ADAPTER_INITIALIZING,
                    ),
                )
            )
        }

        val identityOutcome = client.execute("ATI", timeoutMs = 1500, retries = 0, adaptive = false)
        val reportedIdentity = identityOutcome.takeIf { it.status == ElmStatus.OK }
            ?.normalized?.replace("\n", " ")?.trim()?.takeIf { it.isNotBlank() }
        val atiIdentity = reportedIdentity ?: "ELM327-compatible adapter"
        if (identityOutcome.status == ElmStatus.OK) supported.add("ATI") else unsupported.add("ATI")

        // Optional STN probe. A "?" (unsupported) or timeout is normal on plain ELM327 clones.
        val stiOutcome = client.execute("STI", timeoutMs = 1200, retries = 0, adaptive = false)
        val stiText: String? = stiOutcome.takeIf { it.status == ElmStatus.OK }
            ?.normalized?.replace("\n", " ")?.trim()?.takeIf { it.isNotBlank() }
        val stnDetected = stiText != null && stiText.uppercase().contains("STN")
        if (stiOutcome.status == ElmStatus.OK) supported.add("STI") else unsupported.add("STI")
        var stnDeviceId: String? = null
        if (stnDetected) {
            val stdiOutcome = client.execute("STDI", timeoutMs = 1200, retries = 0, adaptive = false)
            val stdiText = stdiOutcome.takeIf { it.status == ElmStatus.OK }
                ?.normalized?.replace("\n", " ")?.trim()?.takeIf { it.isNotBlank() }
            if (stdiOutcome.status == ElmStatus.OK) supported.add("STDI") else unsupported.add("STDI")
            stnDeviceId = stdiText
        }
        val identity = reportedIdentity ?: stiText?.takeIf { stnDetected } ?: "ELM327-compatible adapter"

        onStage(ConnectionStage.ADAPTER_INITIALIZED)

        // Verify a real ECU positive reply (Mode 01 PID 00) before declaring monitoring available.
        val ecu = client.execute("0100", timeoutMs = 10000, retries = 1, adaptive = false)
        when (ecu.status) {
            ElmStatus.OK -> {
                val bitmap = PidDecoder.bytes(ecu.raw, 1, 0)
                if (bitmap == null || bitmap.size < 4) {
                    throw ObdException(
                        ObdError(
                            ObdErrorType.INVALID_RESPONSE,
                            "Adapter replied to 0100 without a valid 41 00 PID bitmap",
                            stage = ConnectionStage.ECU_RESPONDING,
                            recovery = RecoveryHints.forError(ObdErrorType.INVALID_RESPONSE, ConnectionStage.ECU_RESPONDING),
                        )
                    )
                }
            }
            ElmStatus.TIMEOUT -> {
                val type = if (atz.status == ElmStatus.TIMEOUT && supported.isEmpty() && identity == "ELM327-compatible adapter") {
                    ObdErrorType.ADAPTER_INIT_FAILED
                } else ObdErrorType.ECU_COMMUNICATION_FAILED
                val failingStage = if (type == ObdErrorType.ADAPTER_INIT_FAILED) ConnectionStage.ADAPTER_INITIALIZING else ConnectionStage.ECU_RESPONDING
                throw ObdException(
                    ObdError(
                        type,
                        "No response to 0100: check ignition, adapter seating and vehicle OBD-II support",
                        stage = failingStage,
                        recovery = RecoveryHints.forError(type, failingStage),
                    )
                )
            }
            ElmStatus.UNABLE_TO_CONNECT, ElmStatus.NO_DATA -> throw ObdException(
                ObdError(
                    ObdErrorType.ECU_COMMUNICATION_FAILED,
                    "Adapter is alive but the ECU did not answer (${ecu.status}). Check ignition and protocol.",
                    stage = ConnectionStage.ECU_RESPONDING,
                    recovery = RecoveryHints.forError(ObdErrorType.ECU_COMMUNICATION_FAILED, ConnectionStage.ECU_RESPONDING),
                )
            )
            ElmStatus.UNSUPPORTED_COMMAND -> throw ObdException(
                ObdError(
                    ObdErrorType.UNSUPPORTED_PROTOCOL,
                    "Adapter rejected the 0100 OBD-II request",
                    stage = ConnectionStage.ECU_RESPONDING,
                    recovery = RecoveryHints.forError(ObdErrorType.UNSUPPORTED_PROTOCOL, ConnectionStage.ECU_RESPONDING),
                )
            )
            ElmStatus.ADAPTER_ERROR -> throw ObdException(
                ObdError(
                    ObdErrorType.ECU_COMMUNICATION_FAILED,
                    "Adapter reported a bus/protocol error: ${ecu.text.ifBlank { ecu.status.name }}",
                    stage = ConnectionStage.ECU_RESPONDING,
                    recovery = RecoveryHints.forError(ObdErrorType.ECU_COMMUNICATION_FAILED, ConnectionStage.ECU_RESPONDING),
                )
            )
            ElmStatus.MALFORMED, ElmStatus.EMPTY -> {
                val type = if (supported.isEmpty() && atz.status == ElmStatus.TIMEOUT) ObdErrorType.ADAPTER_INIT_FAILED else ObdErrorType.INVALID_RESPONSE
                throw ObdException(
                    ObdError(
                        type,
                        "Invalid response to 0100: ${ecu.raw.take(80).ifBlank { "empty" }}",
                        stage = ConnectionStage.ECU_RESPONDING,
                        recovery = RecoveryHints.forError(type, ConnectionStage.ECU_RESPONDING),
                    )
                )
            }
            ElmStatus.STOPPED, ElmStatus.DISCONNECTED -> throw ObdException(
                ObdError(
                    ObdErrorType.ADAPTER_INIT_FAILED,
                    "Adapter stopped during initialisation",
                    stage = ConnectionStage.ADAPTER_INITIALIZING,
                    recovery = RecoveryHints.forError(ObdErrorType.ADAPTER_INIT_FAILED, ConnectionStage.ADAPTER_INITIALIZING),
                )
            )
        }

        val dpn = client.execute("ATDPN", timeoutMs = 1500, retries = 0, adaptive = false)
        val protocolCode = if (dpn.status == ElmStatus.OK) Elm327Client.parseProtocolCode(dpn.normalized) else null
        if (dpn.status == ElmStatus.OK) supported.add("ATDPN") else unsupported.add("ATDPN")
        val protocolDescription = protocolCode?.let { Elm327Client.protocolDescription(it) }
            ?: "Auto-detected by ELM327 (ATSP0); protocol code unavailable"
        val vehicleProtocol = VehicleProtocol.fromElmCode(protocolCode, ecuResponding = true)
        // Only claim protocol detection when the adapter actually reported a code; a missing ATDPN
        // reply is reported honestly as unknown rather than advancing through a false stage.
        if (vehicleProtocol.detected) onStage(ConnectionStage.VEHICLE_PROTOCOL_DETECTED)
        onStage(ConnectionStage.ECU_RESPONDING)

        val capabilities = AdapterCapabilities(
            commandSet = if (stnDetected) AdapterCommandSet.STN_ENHANCED else AdapterCommandSet.ELM327_COMPATIBLE,
            reportedIdentity = identity,
            reportedStnVersion = if (stnDetected) stiText else null,
            reportedStnDeviceId = stnDeviceId,
            stnProbeSucceeded = stnDetected,
            genuineIdentityVerified = false,
            protocolAutoDetection = true,
            notes = buildList {
                add("Identity is only what the adapter reported (ATI${if (stnDetected) ", STI, STDI" else ""}); genuine chipset identity is not verified.")
                if (stnDetected) add("STN/STN-based identification responded to STI, but only the ELM327-compatible OBD command path is implemented.")
                add("Hardware not verified on a physical adapter/vehicle.")
            },
        )
        val fastSuffixSafe = protocolCode in CAN_PROTOCOL_CODES && singlePositiveEcuResponse(ecu.raw)
        val info = AdapterInfo(
            identity = identity,
            protocolCode = protocolCode,
            protocolDescription = protocolDescription,
            supportedInitCommands = supported,
            unsupportedInitCommands = unsupported,
            ecuVerified = true,
            initialPidBitmapResponse = ecu.raw,
            driverId = descriptor.id,
            adapterCapabilities = capabilities,
            vehicleProtocol = vehicleProtocol,
            fastResponseSuffix = fastSuffixSafe,
        )
        return AdapterInitialization(info = info, vehicleProtocol = vehicleProtocol, capabilities = capabilities)
    }

    companion object {
        val REQUIRED_INIT_COMMANDS = listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0")
        val CAN_PROTOCOL_CODES = setOf("6", "7", "8", "9")
    }
}

data class AdapterCompatibilityEntry(
    val family: String,
    val commandSet: AdapterCommandSet,
    val supportedTransports: Set<TransportKind>,
    val driverId: String,
    val status: CompatibilityStatus,
    val notes: String,
)

/**
 * Central registry of adapter drivers, capabilities and honest compatibility labels. Labels are
 * interface-level only; no hardware entry is TESTED until real adapter/ECU validation exists.
 */
object AdapterRegistry {
    const val ELM327_DRIVER_ID = "elm327-compatible"

    val universalDriver: AdapterDriver = Elm327AdapterDriver()

    val drivers: List<AdapterDriverDescriptor> = listOf(universalDriver.descriptor)

    fun driverById(id: String): AdapterDriver? = if (id == ELM327_DRIVER_ID) universalDriver else null

    fun defaultDriver(): AdapterDriver = universalDriver

    fun driverForTarget(@Suppress("UNUSED_PARAMETER") target: AdapterTarget): AdapterDriver = universalDriver

    fun compatibilityEntries(): List<AdapterCompatibilityEntry> = listOf(
        AdapterCompatibilityEntry(
            family = "Generic ELM327-compatible (version 1.5/2.x clones)",
            commandSet = AdapterCommandSet.ELM327_COMPATIBLE,
            supportedTransports = setOf(TransportKind.BLUETOOTH_CLASSIC, TransportKind.BLUETOOTH_LE, TransportKind.WIFI_TCP, TransportKind.USB_SERIAL),
            driverId = ELM327_DRIVER_ID,
            status = CompatibilityStatus.COMPATIBLE_BY_INTERFACE,
            notes = "AT/OBD command path implemented and fake-transport tested. Timing/clone quirks and real adapter compatibility NOT VERIFIED on hardware.",
        ),
        AdapterCompatibilityEntry(
            family = "STN / STN-based adapters (STN1110/STN2120/STN2255 etc.)",
            commandSet = AdapterCommandSet.STN_ENHANCED,
            supportedTransports = setOf(TransportKind.BLUETOOTH_CLASSIC, TransportKind.BLUETOOTH_LE, TransportKind.WIFI_TCP, TransportKind.USB_SERIAL),
            driverId = ELM327_DRIVER_ID,
            status = CompatibilityStatus.PARTIALLY_SUPPORTED,
            notes = "Only ELM327-compatible OBD path plus optional STI/STDI identification probe are implemented. STN-specific features are not implemented; NOT VERIFIED on physical hardware.",
        ),
        AdapterCompatibilityEntry(
            family = "OBDLink (MX+/CX etc., ELM/STN-compatible modes only)",
            commandSet = AdapterCommandSet.ELM327_COMPATIBLE,
            supportedTransports = setOf(TransportKind.BLUETOOTH_CLASSIC, TransportKind.BLUETOOTH_LE, TransportKind.WIFI_TCP, TransportKind.USB_SERIAL),
            driverId = ELM327_DRIVER_ID,
            status = CompatibilityStatus.NOT_VERIFIED,
            notes = "No OBDLink-specific proprietary protocol or testing. Only generic ELM327 commands are sent if the adapter exposes them; identity is never inferred from name or BLE advertising. Hardware NOT VERIFIED.",
        ),
        AdapterCompatibilityEntry(
            family = "vLinker (MC/BLE/Wi-Fi/USB, ELM-compatible modes only)",
            commandSet = AdapterCommandSet.ELM327_COMPATIBLE,
            supportedTransports = setOf(TransportKind.BLUETOOTH_CLASSIC, TransportKind.BLUETOOTH_LE, TransportKind.WIFI_TCP, TransportKind.USB_SERIAL),
            driverId = ELM327_DRIVER_ID,
            status = CompatibilityStatus.NOT_VERIFIED,
            notes = "No vLinker-specific protocol or testing. BLE service profiles vary; only discovered/selected GATT profiles work. Hardware NOT VERIFIED.",
        ),
        AdapterCompatibilityEntry(
            family = "Veepeak (OBDCheck BLE/BLE+/Wi-Fi, ELM-compatible modes only)",
            commandSet = AdapterCommandSet.ELM327_COMPATIBLE,
            supportedTransports = setOf(TransportKind.BLUETOOTH_CLASSIC, TransportKind.BLUETOOTH_LE, TransportKind.WIFI_TCP),
            driverId = ELM327_DRIVER_ID,
            status = CompatibilityStatus.NOT_VERIFIED,
            notes = "No Veepeak-specific protocol or testing. BLE adapters commonly use vendor GATT profiles (resolved via FFE0/FFE1-style or heuristic discovery); not universal. Hardware NOT VERIFIED.",
        ),
        AdapterCompatibilityEntry(
            family = "Unknown / proprietary adapters",
            commandSet = AdapterCommandSet.ELM327_COMPATIBLE,
            supportedTransports = emptySet(),
            driverId = ELM327_DRIVER_ID,
            status = CompatibilityStatus.UNSUPPORTED,
            notes = "J2534, DoIP, CAN FD-specific, extended UDS, manufacturer proprietary diagnostics and ECU programming/flashing are not implemented.",
        ),
    )
}
