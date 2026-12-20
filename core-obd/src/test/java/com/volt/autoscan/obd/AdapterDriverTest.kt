package com.volt.autoscan.obd

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AdapterDriverTest {

    private fun baseHandler(
        ati: String = "ELM327 v2.1",
        sti: String = "?",
        stdi: String = "?",
        dpn: String = "A6",
        pid00: FakeObdTransport.FakeResponse = FakeObdTransport.FakeResponse("41 00 BE 3F A8 13"),
        includeAt: Boolean = true,
    ): Pair<FakeObdTransport, (String) -> FakeObdTransport.FakeResponse> {
        val handler: (String) -> FakeObdTransport.FakeResponse = { cmd ->
            when (cmd) {
                "ATZ" -> FakeObdTransport.FakeResponse("ELM327 v1.5")
                "ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0" ->
                    if (includeAt) FakeObdTransport.FakeResponse("OK") else FakeObdTransport.FakeResponse("?")
                "ATI" -> FakeObdTransport.FakeResponse(ati)
                "STI" -> FakeObdTransport.FakeResponse(sti)
                "STDI" -> FakeObdTransport.FakeResponse(stdi)
                "0100" -> pid00
                "ATDPN" -> FakeObdTransport.FakeResponse(dpn)
                "010C" -> FakeObdTransport.FakeResponse("41 0C 1A F8")
                else -> FakeObdTransport.FakeResponse("NO DATA")
            }
        }
        return FakeObdTransport(handler = handler) to handler
    }

    @Test fun ordinaryElmAdapterInitialisesThroughStagesWithHonestCapabilities() = runTest {
        val (transport, _) = baseHandler()
        // The driver itself opens the transport if the caller has not.
        val client = Elm327Client(transport)
        val stages = mutableListOf<ConnectionStage>()
        val init = AdapterRegistry.defaultDriver().initialize(client) { stages += it }

        assertEquals(1, transport.openCount)
        assertEquals(
            listOf(
                ConnectionStage.ADAPTER_INITIALIZING,
                ConnectionStage.ADAPTER_INITIALIZED,
                ConnectionStage.VEHICLE_PROTOCOL_DETECTED,
                ConnectionStage.ECU_RESPONDING,
            ),
            stages,
        )
        assertEquals("ELM327 v2.1", init.info.identity)
        assertEquals("6", init.info.protocolCode)
        assertEquals(AdapterRegistry.ELM327_DRIVER_ID, init.info.driverId)
        assertTrue(init.info.ecuVerified)
        assertEquals("41 00 BE 3F A8 13", init.info.initialPidBitmapResponse)
        assertTrue(init.info.supportedInitCommands.containsAll(listOf("ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0", "ATI", "ATDPN")))
        assertTrue(init.info.unsupportedInitCommands.contains("STI"))

        val caps = init.capabilities
        assertEquals(AdapterCommandSet.ELM327_COMPATIBLE, caps.commandSet)
        assertEquals("ELM327 v2.1", caps.reportedIdentity)
        assertNull(caps.reportedStnVersion)
        assertNull(caps.reportedStnDeviceId)
        assertFalse(caps.stnProbeSucceeded)
        assertFalse("Adapter identity strings never prove genuine hardware", caps.genuineIdentityVerified)
        assertTrue(caps.protocolAutoDetection)
        assertTrue(caps.notes.any { it.contains("not verified", ignoreCase = true) })
        assertTrue(caps.notes.any { it.contains("Identity is only what the adapter reported") })

        val protocol = init.vehicleProtocol
        assertEquals("6", protocol.code)
        assertEquals("ISO 15765-4 CAN", protocol.standard)
        assertEquals(ProtocolImplementation.DETECTED_IMPLEMENTED, protocol.implementation)
        assertTrue(protocol.ecuResponding)
        assertTrue(protocol.verifiedByEcuResponse)
        assertFalse(protocol.hardwareTested)
        assertEquals(caps, init.info.adapterCapabilities)
        assertEquals(protocol, init.info.vehicleProtocol)
        // Only documented ELM/STN identification commands were sent; no proprietary probe traffic.
        assertTrue(transport.sentCommands.all { cmd ->
            cmd.startsWith("AT") || cmd == "STI" || cmd == "STDI" || cmd.startsWith("01")
        })
    }

    @Test fun stnResponderIsReportedAsStnButOnlyElmSubsetIsUsed() = runTest {
        val (transport, _) = baseHandler(
            ati = "ELM327 v1.4b",
            sti = "STN1110 v4.0.1",
            stdi = "STN1110",
            dpn = "A7",
        )
        val init = Elm327Client(transport).let { client ->
            transport.open()
            AdapterRegistry.defaultDriver().initialize(client)
        }
        assertEquals("STN1110 v4.0.1", init.capabilities.reportedStnVersion)
        assertEquals("STN1110", init.capabilities.reportedStnDeviceId)
        assertTrue(init.capabilities.stnProbeSucceeded)
        assertEquals(AdapterCommandSet.STN_ENHANCED, init.capabilities.commandSet)
        // ATI's reported identity is kept when available.
        assertEquals("ELM327 v1.4b", init.info.identity)
        assertEquals("ELM327 v1.4b", init.capabilities.reportedIdentity)
        assertFalse(init.capabilities.genuineIdentityVerified)
        assertTrue(init.info.supportedInitCommands.containsAll(listOf("STI", "STDI")))
        assertTrue(init.capabilities.notes.any { it.contains("only the ELM327-compatible OBD command path") })
        // ATDPN "A7" -> protocol 7 (CAN 29-bit 500 kbit/s).
        assertEquals("7", init.vehicleProtocol.code)
        assertTrue(init.vehicleProtocol.standard.contains("ISO 15765-4"))
        assertTrue(transport.sentCommands.none { it.startsWith("ST") && it != "STI" && it != "STDI" })
    }

    @Test fun stnIdentityFallsBackToStiWhenAtiUnavailable() = runTest {
        val handler: (String) -> FakeObdTransport.FakeResponse = { cmd ->
            when (cmd) {
                "ATZ" -> FakeObdTransport.FakeResponse("ELM327 v1.5")
                "ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0" -> FakeObdTransport.FakeResponse("OK")
                "ATI" -> FakeObdTransport.FakeResponse("?")
                "STI" -> FakeObdTransport.FakeResponse("STN2120 v5.6.0")
                "STDI" -> FakeObdTransport.FakeResponse("STN2120")
                "0100" -> FakeObdTransport.FakeResponse("41 00 00 18 00 00")
                "ATDPN" -> FakeObdTransport.FakeResponse("A6")
                else -> FakeObdTransport.FakeResponse("NO DATA")
            }
        }
        val transport = FakeObdTransport(handler = handler).also { it.open() }
        val init = AdapterRegistry.defaultDriver().initialize(Elm327Client(transport))
        assertEquals("STN2120 v5.6.0", init.info.identity)
        assertTrue(init.capabilities.stnProbeSucceeded)
        assertTrue(init.info.unsupportedInitCommands.contains("ATI"))
        assertTrue(init.info.supportedInitCommands.contains("STI"))
    }

    @Test fun missingProtocolCodeStillMonitorsButIsReportedUnknown() = runTest {
        val (transport, _) = baseHandler(dpn = "?")
        val stages = mutableListOf<ConnectionStage>()
        val init = AdapterRegistry.defaultDriver().initialize(Elm327Client(transport)) { stages += it }
        assertFalse("must not claim protocol detection without a reported code", stages.contains(ConnectionStage.VEHICLE_PROTOCOL_DETECTED))
        assertTrue(stages.contains(ConnectionStage.ADAPTER_INITIALIZED))
        assertTrue(stages.contains(ConnectionStage.ECU_RESPONDING))
        assertTrue(init.info.ecuVerified)
        assertNull(init.info.protocolCode)
        assertTrue(init.info.unsupportedInitCommands.contains("ATDPN"))
        val p = init.vehicleProtocol
        assertEquals(ProtocolImplementation.UNKNOWN, p.implementation)
        assertFalse(p.detected)
        assertFalse(p.implemented)
        assertTrue(p.ecuResponding)
        assertFalse(p.verifiedByEcuResponse)
    }

    @Test fun detectedButUnimplementedProtocolIsReportedHonestly() = runTest {
        val (transport, _) = baseHandler(dpn = "AB") // User CAN 1 (protocol B)
        val stages = mutableListOf<ConnectionStage>()
        val init = AdapterRegistry.defaultDriver().initialize(Elm327Client(transport)) { stages += it }
        assertTrue(stages.contains(ConnectionStage.VEHICLE_PROTOCOL_DETECTED))
        assertTrue(init.info.ecuVerified)
        assertEquals("B", init.vehicleProtocol.code)
        assertEquals(ProtocolImplementation.DETECTED_UNSUPPORTED, init.vehicleProtocol.implementation)
        assertFalse(init.vehicleProtocol.implemented)
        assertFalse(init.vehicleProtocol.verifiedByEcuResponse)
        assertTrue(init.vehicleProtocol.notes.contains("not supported", ignoreCase = true))
    }

    @Test fun ecuFailureModesProduceTypedErrorsWithStageAndRecovery() = runTest {
        suspend fun initWith(pid00: FakeObdTransport.FakeResponse): ObdException {
            val (transport, _) = baseHandler(pid00 = pid00)
            transport.open()
            try {
                AdapterRegistry.defaultDriver().initialize(Elm327Client(transport))
                fail("expected initialization failure for $pid00")
                error("unreachable")
            } catch (e: ObdException) {
                return e
            }
        }

        val unable = initWith(FakeObdTransport.FakeResponse("UNABLE TO CONNECT"))
        assertEquals(ObdErrorType.ECU_COMMUNICATION_FAILED, unable.error.type)
        assertEquals(ConnectionStage.ECU_RESPONDING, unable.error.stage)
        assertNotNull(unable.error.recovery)

        val rejected = initWith(FakeObdTransport.FakeResponse("?"))
        assertEquals(ObdErrorType.UNSUPPORTED_PROTOCOL, rejected.error.type)
        assertEquals(ConnectionStage.ECU_RESPONDING, rejected.error.stage)
        assertNotNull(rejected.error.recovery)

        val badBitmap = initWith(FakeObdTransport.FakeResponse("41 00 00"))
        assertEquals(ObdErrorType.INVALID_RESPONSE, badBitmap.error.type)
        assertEquals(ConnectionStage.ECU_RESPONDING, badBitmap.error.stage)
        assertNotNull(badBitmap.error.recovery)

        val timedOut = initWith(FakeObdTransport.FakeResponse("", timedOut = true))
        assertEquals(ObdErrorType.ECU_COMMUNICATION_FAILED, timedOut.error.type)
        assertEquals(ConnectionStage.ECU_RESPONDING, timedOut.error.stage)
        assertNotNull(timedOut.error.recovery)

        val busError = initWith(FakeObdTransport.FakeResponse("CAN ERROR"))
        assertEquals(ObdErrorType.ECU_COMMUNICATION_FAILED, busError.error.type)
        assertTrue(busError.error.message.contains("bus/protocol error"))
        assertNotNull(busError.error.recovery)

        val empty = initWith(FakeObdTransport.FakeResponse(""))
        assertEquals(ObdErrorType.INVALID_RESPONSE, empty.error.type)
        assertEquals(ConnectionStage.ECU_RESPONDING, empty.error.stage)
    }

    @Test fun completelySilentAdapterIsAdapterInitFailureNotEcuFailure() = runTest {
        val transport = FakeObdTransport { _ -> FakeObdTransport.FakeResponse("", timedOut = true) }
        transport.open()
        try {
            AdapterRegistry.defaultDriver().initialize(Elm327Client(transport))
            fail("expected adapter init failure")
        } catch (e: ObdException) {
            assertEquals(ObdErrorType.ADAPTER_INIT_FAILED, e.error.type)
            assertEquals(ConnectionStage.ADAPTER_INITIALIZING, e.error.stage)
            assertNotNull(e.error.recovery)
        }
    }

    @Test fun registryLabelsNeverClaimTestedHardware() {
        val entries = AdapterRegistry.compatibilityEntries()
        assertTrue(entries.isNotEmpty())
        assertEquals(entries.size, entries.map { it.family }.distinct().size)
        assertTrue(entries.none { it.status == CompatibilityStatus.TESTED })
        assertTrue(entries.all { it.notes.contains("NOT VERIFIED", ignoreCase = true) || it.status == CompatibilityStatus.UNSUPPORTED })
        val unsupported = entries.single { it.status == CompatibilityStatus.UNSUPPORTED }
        assertTrue(unsupported.supportedTransports.isEmpty())
        assertTrue(unsupported.notes.contains("J2534"))
        assertTrue(unsupported.notes.contains("DoIP"))
        assertEquals(AdapterRegistry.ELM327_DRIVER_ID, unsupported.driverId)

        assertEquals(AdapterRegistry.universalDriver, AdapterRegistry.driverById(AdapterRegistry.ELM327_DRIVER_ID))
        assertNull(AdapterRegistry.driverById("unknown-driver"))
        assertEquals(AdapterRegistry.ELM327_DRIVER_ID, AdapterRegistry.drivers.single().id)
        val target = AdapterTarget.WifiTcp("192.168.0.10")
        assertEquals(AdapterRegistry.universalDriver, AdapterRegistry.driverForTarget(target))

        val stn = entries.single { it.commandSet == AdapterCommandSet.STN_ENHANCED }
        assertEquals(CompatibilityStatus.PARTIALLY_SUPPORTED, stn.status)
        val elm = entries.single { it.family.startsWith("Generic ELM327") }
        assertEquals(CompatibilityStatus.COMPATIBLE_BY_INTERFACE, elm.status)
    }
}
