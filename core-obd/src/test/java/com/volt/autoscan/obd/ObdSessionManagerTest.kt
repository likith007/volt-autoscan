package com.volt.autoscan.obd

import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ObdSessionManagerTest {
    private class Chip(var failPolling: Boolean = false) {
        val handler: (String) -> FakeObdTransport.FakeResponse = { cmd ->
            when (cmd) {
                "ATZ" -> FakeObdTransport.FakeResponse("ELM327 v1.5")
                "ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0" -> FakeObdTransport.FakeResponse("OK")
                "ATI" -> FakeObdTransport.FakeResponse("ELM327 v2.1")
                "0100" -> FakeObdTransport.FakeResponse("41 00 00 18 00 00")
                "ATDPN" -> FakeObdTransport.FakeResponse("A6")
                "010C", "010C1" -> if (failPolling) FakeObdTransport.FakeResponse("", eof = true) else FakeObdTransport.FakeResponse("41 0C 1A F8")
                "010D", "010D1" -> if (failPolling) FakeObdTransport.FakeResponse("", eof = true) else FakeObdTransport.FakeResponse("41 0D 32")
                else -> FakeObdTransport.FakeResponse("NO DATA")
            }
        }
    }

    @Test fun connectsDiscoversStreamsAndDisconnectsCleanly() = runTest {
        val chip = Chip()
        val transport = FakeObdTransport(handler = chip.handler)
        val manager = ObdSessionManager(
            transportFactory = { transport }, scope = this, clock = { testScheduler.currentTime },
        )
        val seenStates = mutableListOf<SessionState>()
        val job = launch { manager.state.collect { seenStates += it } }
        manager.connect("AA:BB:CC", "Test ELM")
        advanceTimeBy(2000)
        runCurrent()
        val state = manager.state.value
        assertTrue("state was $state", state is SessionState.Monitoring)
        state as SessionState.Monitoring
        assertEquals("Test ELM", state.name)
        assertEquals("ELM327 v2.1", state.adapterInfo.identity)
        assertEquals(2, state.workingSensors)
        assertEquals(2, state.advertisedSensors)
        val measurements = manager.measurements.value
        assertEquals(1726.0, measurements.getValue(0x0C).value!!, 0.001)
        assertEquals(50.0, measurements.getValue(0x0D).value!!, 0.001)
        assertTrue(manager.sensors.value.first { it.pid == 0x0C }.successCount >= 2)
        assertTrue(seenStates.any { it is SessionState.Connecting })
        assertTrue(manager.isMonitoring)

        manager.disconnect()
        runCurrent()
        assertTrue(manager.state.value is SessionState.Disconnected)
        assertTrue(manager.measurements.value.isEmpty())
        assertFalse(transport.isOpen)
        job.cancel()
    }

    @Test fun linkLossReconnectsAutomaticallyWithBackoff() = runTest {
        val chip = Chip()
        val transport = FakeObdTransport(handler = chip.handler)
        val clock = { testScheduler.currentTime }
        val manager = ObdSessionManager(
            transportFactory = { transport }, scope = this, clock = clock,
            reconnectBaseMs = 100, reconnectMaxMs = 400,
            monitorEngineFactory = { query, heartbeat ->
                MonitorEngine(query, heartbeat, clock, fastIntervalMs = 50, mediumIntervalMs = 50, slowIntervalMs = 50,
                    unreliableProbeIntervalMs = 50, linkLossAfterMs = 100)
            },
        )
        val seenStates = mutableListOf<SessionState>()
        val job = launch { manager.state.collect { seenStates += it } }
        manager.connect("AA:BB:CC", "Test ELM")
        advanceTimeBy(400)
        runCurrent()
        assertTrue(manager.state.value is SessionState.Monitoring)
        val firstOpens = transport.openCount

        chip.failPolling = true
        advanceTimeBy(120)
        runCurrent()
        assertTrue("expected Reconnecting, got ${manager.state.value}", manager.state.value is SessionState.Reconnecting)
        assertTrue(seenStates.any { it is SessionState.Reconnecting })
        assertTrue(manager.measurements.value.isEmpty())

        chip.failPolling = false
        advanceTimeBy(600)
        runCurrent()
        assertTrue("expected recovery, got ${manager.state.value}", manager.state.value is SessionState.Monitoring)
        assertTrue(transport.openCount > firstOpens)
        assertEquals(1726.0, manager.measurements.value.getValue(0x0C).value!!, 0.001)
        manager.disconnect()
        runCurrent()
        job.cancel()
    }

    @Test fun userDisconnectDuringBackoffStopsReconnection() = runTest {
        val chip = Chip(failPolling = true)
        val transport = FakeObdTransport(handler = chip.handler)
        val clock = { testScheduler.currentTime }
        val manager = ObdSessionManager(
            transportFactory = { transport }, scope = this, clock = clock,
            reconnectBaseMs = 5000, reconnectMaxMs = 60_000,
            monitorEngineFactory = { query, heartbeat ->
                MonitorEngine(query, heartbeat, clock, fastIntervalMs = 50, mediumIntervalMs = 50, slowIntervalMs = 50,
                    unreliableProbeIntervalMs = 50, linkLossAfterMs = 100)
            },
        )
        manager.connect("AA", "Test")
        advanceTimeBy(2000)
        runCurrent()
        // Discovery itself failed over closed sockets, so the manager must be waiting to retry.
        assertTrue(manager.state.value is SessionState.Reconnecting)
        manager.disconnect()
        advanceTimeBy(20_000)
        runCurrent()
        assertTrue(manager.state.value is SessionState.Disconnected)
        assertFalse(manager.isDesiredConnected)
        val opensAfterDisconnect = transport.openCount
        advanceTimeBy(20_000)
        runCurrent()
        assertEquals(opensAfterDisconnect, transport.openCount)
    }

    @Test fun permissionDeniedStopsAndReportsFailure() = runTest {
        val transport = FakeObdTransport(
            handler = { FakeObdTransport.FakeResponse("NO DATA") },
            openError = ObdException(ObdError(ObdErrorType.PERMISSION_DENIED, "Nearby devices permission not granted")),
        )
        val manager = ObdSessionManager(transportFactory = { transport }, scope = this, clock = { testScheduler.currentTime })
        manager.connect("AA", "Test")
        advanceTimeBy(100)
        runCurrent()
        val state = manager.state.value
        assertTrue("state was $state", state is SessionState.Failed)
        state as SessionState.Failed
        assertEquals(ObdErrorType.PERMISSION_DENIED, state.error.type)
        assertFalse(manager.isDesiredConnected)
    }

    @Test fun diagnosticGateRejectsWhenNotMonitoringAndWorksWhenMonitoring() = runTest {
        val chip = Chip()
        val transport = FakeObdTransport(handler = chip.handler)
        val manager = ObdSessionManager(transportFactory = { transport }, scope = this, clock = { testScheduler.currentTime })
        try {
            manager.withDiagnostic { 1 }
            fail("Expected disconnected error")
        } catch (e: ObdException) {
            assertEquals(ObdErrorType.DISCONNECTED, e.error.type)
        }
        manager.connect("AA", "Test")
        advanceTimeBy(500)
        runCurrent()
        val answer = manager.withDiagnostic { client ->
            val q = client.queryPid(0x0D, retries = 0)
            assertNotNull(q.measurement)
            q.measurement!!.value
        }
        assertEquals(50.0, answer!!, 0.001)
        manager.disconnect()
        runCurrent()
    }

    @Test fun reconnectDuringOldInitializationKeepsNewerSessionState() = runTest {
        val clock = { testScheduler.currentTime }
        fun validHandler(delayAtz: Long = 0): (String) -> FakeObdTransport.FakeResponse = { cmd ->
            when (cmd) {
                "ATZ" -> FakeObdTransport.FakeResponse("ELM327 v1.5", delayMs = delayAtz)
                "ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0" -> FakeObdTransport.FakeResponse("OK")
                "ATI" -> FakeObdTransport.FakeResponse("ELM327 v2.1")
                "0100" -> FakeObdTransport.FakeResponse("41 00 00 18 00 00")
                "ATDPN" -> FakeObdTransport.FakeResponse("A6")
                "010C", "010C1" -> FakeObdTransport.FakeResponse("41 0C 1A F8")
                "010D", "010D1" -> FakeObdTransport.FakeResponse("41 0D 32")
                else -> FakeObdTransport.FakeResponse("NO DATA")
            }
        }
        val oldTransport = FakeObdTransport(handler = validHandler(delayAtz = 1500))
        val newTransport = FakeObdTransport(handler = validHandler())
        val manager = ObdSessionManager(
            transportFactory = { address -> if (address == "OLD") oldTransport else newTransport },
            scope = this, clock = clock,
            monitorEngineFactory = { query, heartbeat ->
                MonitorEngine(query, heartbeat, clock, fastIntervalMs = 100, mediumIntervalMs = 200, slowIntervalMs = 300)
            },
        )
        manager.connect("OLD", "Old adapter")
        advanceTimeBy(50)
        runCurrent()
        manager.connect("NEW", "New adapter")
        advanceTimeBy(2000)
        runCurrent()
        val state = manager.state.value
        assertTrue("Expected newer session Monitoring, got $state", state is SessionState.Monitoring)
        assertEquals("New adapter", (state as SessionState.Monitoring).name)
        assertEquals("NEW", manager.connectedAddress)
        assertFalse(oldTransport.isOpen)
        assertTrue(newTransport.isOpen)
        assertTrue(manager.measurements.value.containsKey(0x0C))
        manager.disconnect()
        runCurrent()
        assertTrue(manager.state.value is SessionState.Disconnected)
    }

    @Test fun onHostResumeTriggersReconnectOnlyWhenDesired() = runTest {
        val chip = Chip()
        val transport = FakeObdTransport(handler = chip.handler)
        val clock = { testScheduler.currentTime }
        val manager = ObdSessionManager(
            transportFactory = { transport }, scope = this, clock = clock,
            reconnectBaseMs = 1000, reconnectMaxMs = 30_000,
        )
        manager.onHostResume()
        advanceTimeBy(100)
        runCurrent()
        assertTrue(manager.state.value is SessionState.Disconnected)
        assertEquals(0, transport.openCount)
    }

    // ---------------------------------------------------------------------------------------
    // Checkpoint A: universal target routing, stages, recovery and fatal errors
    // ---------------------------------------------------------------------------------------

    private fun timedChip(delayMs: Long = 1L, dpn: String = "A6"): (String) -> FakeObdTransport.FakeResponse = { cmd ->
        val raw = when (cmd) {
            "ATZ" -> "ELM327 v1.5"
            "ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0" -> "OK"
            "ATI" -> "ELM327 v2.1"
            "STI" -> "?"
            "0100" -> "41 00 00 18 00 00"
            "ATDPN" -> dpn
            "010C", "010C1" -> "41 0C 1A F8"
            "010D", "010D1" -> "41 0D 32"
            else -> "NO DATA"
        }
        FakeObdTransport.FakeResponse(raw, delayMs = delayMs)
    }

    @Test fun targetConnectionReportsEveryStageInOrderAndResetsOnDisconnect() = runTest {
        val target = AdapterTarget.WifiTcp("192.168.0.10", 35000, 5000)
        val transports = mutableListOf<FakeObdTransport>()
        val manager = ObdSessionManager(
            transportFactory = { error("legacy Bluetooth factory must not be used for Wi-Fi") },
            scope = this,
            clock = { testScheduler.currentTime },
            targetTransportFactory = { t ->
                FakeObdTransport(handler = timedChip(delayMs = 1)).also { transports += it }.also {
                    assertEquals(target, t)
                }
            },
        )
        val stages = mutableListOf<ConnectionStage>()
        val states = mutableListOf<SessionState>()
        val stageJob = launch(UnconfinedTestDispatcher(testScheduler)) { manager.connectionStage.collect { stages += it } }
        val stateJob = launch(UnconfinedTestDispatcher(testScheduler)) { manager.state.collect { states += it } }
        runCurrent()

        manager.connect(target)
        // Stage immediately reflects "adapter discovered" before any transport I/O happens.
        val connecting = manager.state.value as SessionState.Connecting
        assertEquals(ConnectionStage.ADAPTER_DISCOVERED, connecting.stage)
        assertEquals(ConnectionStage.ADAPTER_DISCOVERED, manager.connectionStage.value)
        assertEquals(target.stableId, connecting.address)
        assertEquals(target.displayName, connecting.name)

        advanceTimeBy(500)
        runCurrent()
        val expected = listOf(
            ConnectionStage.ADAPTER_DISCOVERED,
            ConnectionStage.TRANSPORT_CONNECTING,
            ConnectionStage.TRANSPORT_CONNECTED,
            ConnectionStage.ADAPTER_INITIALIZING,
            ConnectionStage.ADAPTER_INITIALIZED,
            ConnectionStage.VEHICLE_PROTOCOL_DETECTED,
            ConnectionStage.ECU_RESPONDING,
            ConnectionStage.LIVE_DATA,
        )
        val indices = expected.map { stages.indexOf(it) }
        assertTrue("missing stage in $stages", indices.all { it >= 0 })
        assertEquals("stages out of order: $stages", indices.sorted(), indices)
        assertFalse(stages.contains(ConnectionStage.FAILED))
        assertFalse(stages.contains(ConnectionStage.RECONNECTING))
        assertEquals(1, transports.size)

        val monitoring = manager.state.value as SessionState.Monitoring
        assertEquals(ConnectionStage.LIVE_DATA, monitoring.stage)
        assertEquals(target, monitoring.target)
        assertEquals(target.stableId, monitoring.address)
        assertEquals(target.displayName, monitoring.name)
        assertEquals("6", monitoring.vehicleProtocol?.code)
        assertEquals("ISO 15765-4 CAN", monitoring.vehicleProtocol?.standard)
        assertEquals(ProtocolImplementation.DETECTED_IMPLEMENTED, monitoring.vehicleProtocol?.implementation)
        assertTrue(monitoring.vehicleProtocol!!.verifiedByEcuResponse)
        assertFalse(monitoring.vehicleProtocol!!.hardwareTested)
        assertEquals("ELM327 v2.1", monitoring.adapterInfo.identity)
        assertEquals(AdapterCommandSet.ELM327_COMPATIBLE, monitoring.adapterInfo.adapterCapabilities?.commandSet)
        assertFalse(monitoring.adapterInfo.adapterCapabilities!!.genuineIdentityVerified)
        assertEquals(2, monitoring.workingSensors)
        assertEquals(2, monitoring.advertisedSensors)
        assertTrue(states.any { it is SessionState.Initializing && it.stage == ConnectionStage.ADAPTER_INITIALIZING })
        assertTrue(states.any { it is SessionState.Discovering && it.stage == ConnectionStage.ECU_RESPONDING })
        assertEquals("6", manager.vehicleProtocol.value?.code)
        assertEquals("ELM327 v2.1", manager.adapterInfo.value?.identity)
        assertNotNull(manager.adapterCapabilities.value)

        manager.disconnect()
        runCurrent()
        assertTrue(manager.state.value is SessionState.Disconnected)
        assertEquals(ConnectionStage.DISCONNECTED, manager.connectionStage.value)
        assertFalse(manager.isDesiredConnected)
        assertTrue(manager.measurements.value.isEmpty())
        assertEquals(null, manager.vehicleProtocol.value)
        assertEquals(null, manager.adapterCapabilities.value)
        assertEquals(null, manager.adapterInfo.value)
        assertEquals(null, manager.connectedTarget)
        assertEquals(null, manager.connectedAddress)
        assertFalse(transports.single().isOpen)
        stageJob.cancel()
        stateJob.cancel()
    }

    @Test fun targetTransportFactoryReceivesEveryTargetKind() = runTest {
        val seen = mutableListOf<AdapterTarget>()
        val manager = ObdSessionManager(
            transportFactory = { error("legacy factory must not be used when target factory is present") },
            scope = this,
            clock = { testScheduler.currentTime },
            targetTransportFactory = { t ->
                seen += t
                FakeObdTransport(handler = timedChip(delayMs = 0))
            },
        )
        val bt = AdapterTarget.BluetoothClassic("AA:BB:CC:DD:EE:FF", "Head unit BT")
        manager.connect(bt)
        runCurrent()
        val btState = manager.state.value as SessionState.Monitoring
        assertEquals(bt, btState.target)
        assertEquals("AA:BB:CC:DD:EE:FF", btState.address)
        manager.disconnect()
        runCurrent()

        val ble = AdapterTarget.Ble("11:22:33:44:55:66", "BLE adapter", "ffe0-ffe1")
        manager.connect(ble)
        runCurrent()
        assertEquals(ble, (manager.state.value as SessionState.Monitoring).target)
        manager.disconnect()
        runCurrent()

        val usb = AdapterTarget.UsbSerial(
            "/dev/bus/usb/001/002", 0x1A86, 0x7523, UsbSerialChipsetId.CH34X, 38400,
        )
        manager.connect(usb)
        runCurrent()
        assertEquals(usb, (manager.state.value as SessionState.Monitoring).target)
        assertEquals(listOf(bt, ble, usb), seen)
        manager.disconnect()
        runCurrent()
    }

    @Test fun nonBluetoothTargetWithoutTargetFactoryFailsUnsupported() = runTest {
        var legacyCalls = 0
        val manager = ObdSessionManager(
            transportFactory = { legacyCalls++; FakeObdTransport(handler = timedChip()) },
            scope = this,
            clock = { testScheduler.currentTime },
        )
        val target = AdapterTarget.WifiTcp("192.168.0.10")
        manager.connect(target)
        runCurrent()
        val failed = manager.state.value as SessionState.Failed
        assertEquals(ObdErrorType.UNSUPPORTED_ADAPTER, failed.error.type)
        assertNotNull(failed.error.stage)
        assertNotNull(failed.error.recovery)
        assertEquals(ConnectionStage.FAILED, manager.connectionStage.value)
        assertEquals(target, failed.target)
        assertFalse(manager.isDesiredConnected)
        assertEquals(0, legacyCalls)
        advanceTimeBy(5000)
        runCurrent()
        assertEquals(0, legacyCalls)
    }

    @Test fun retryableInitFailureCreatesFreshTransportAndRecoversAfterBackoff() = runTest {
        val target = AdapterTarget.WifiTcp("127.0.0.1", 35000, 1000)
        val targets = mutableListOf<AdapterTarget>()
        val transports = mutableListOf<FakeObdTransport>()
        val failing: (String) -> FakeObdTransport.FakeResponse = { cmd ->
            when (cmd) {
                "ATZ" -> FakeObdTransport.FakeResponse("ELM327 v1.5")
                "ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0" -> FakeObdTransport.FakeResponse("OK")
                "ATI" -> FakeObdTransport.FakeResponse("ELM327 v2.1")
                "STI" -> FakeObdTransport.FakeResponse("?")
                "0100" -> FakeObdTransport.FakeResponse("NO DATA")
                else -> FakeObdTransport.FakeResponse("?")
            }
        }
        val manager = ObdSessionManager(
            transportFactory = { error("legacy factory not used") },
            scope = this,
            clock = { testScheduler.currentTime },
            reconnectBaseMs = 100,
            reconnectMaxMs = 1000,
            targetTransportFactory = { t ->
                targets += t
                FakeObdTransport(handler = if (targets.size == 1) failing else timedChip(delayMs = 0)).also { transports += it }
            },
        )
        manager.connect(target)
        runCurrent()
        val reconnecting = manager.state.value as SessionState.Reconnecting
        assertEquals(1, reconnecting.attempt)
        assertEquals(100, reconnecting.retryInMs)
        assertEquals(target, reconnecting.target)
        assertEquals(ObdErrorType.ECU_COMMUNICATION_FAILED, reconnecting.lastError.type)
        assertEquals(ConnectionStage.ECU_RESPONDING, reconnecting.lastError.stage)
        assertNotNull(reconnecting.lastError.recovery)
        assertNotNull(reconnecting.lastStage)
        assertEquals(ConnectionStage.RECONNECTING, manager.connectionStage.value)
        assertEquals(1, targets.size)
        assertFalse(transports[0].isOpen)
        assertTrue(transports[0].closeCount >= 1)

        advanceTimeBy(100)
        runCurrent()
        val monitoring = manager.state.value as SessionState.Monitoring
        assertEquals(target, monitoring.target)
        assertEquals(2, targets.size)
        assertTrue(targets.all { it == target })
        assertEquals("6", monitoring.vehicleProtocol?.code)
        assertTrue(transports[1].isOpen)
        assertEquals(ConnectionStage.LIVE_DATA, manager.connectionStage.value)
        manager.disconnect()
        runCurrent()
    }

    @Test fun rejectedObdRequestIsFatalUnsupportedProtocolAndNotRetried() = runTest {
        var factoryCalls = 0
        val handler: (String) -> FakeObdTransport.FakeResponse = { cmd ->
            when (cmd) {
                "ATZ" -> FakeObdTransport.FakeResponse("ELM327 v1.5")
                "ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0" -> FakeObdTransport.FakeResponse("OK")
                "ATI" -> FakeObdTransport.FakeResponse("ELM327 v2.1")
                "STI" -> FakeObdTransport.FakeResponse("?")
                "0100" -> FakeObdTransport.FakeResponse("?")
                else -> FakeObdTransport.FakeResponse("?")
            }
        }
        val manager = ObdSessionManager(
            transportFactory = { error("legacy") },
            scope = this,
            clock = { testScheduler.currentTime },
            targetTransportFactory = { factoryCalls++; FakeObdTransport(handler = handler) },
        )
        manager.connect(AdapterTarget.Ble("AA:BB", "ble"))
        runCurrent()
        val failed = manager.state.value as SessionState.Failed
        assertEquals(ObdErrorType.UNSUPPORTED_PROTOCOL, failed.error.type)
        assertEquals(ConnectionStage.ECU_RESPONDING, failed.error.stage)
        assertEquals(ConnectionStage.FAILED, failed.stage)
        assertNotNull(failed.error.recovery)
        assertFalse(manager.isDesiredConnected)
        assertEquals(1, factoryCalls)
        assertEquals(ConnectionStage.FAILED, manager.connectionStage.value)
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(1, factoryCalls)
        assertTrue(manager.state.value is SessionState.Failed)
    }

    @Test fun permissionDeniedFromTransportFactoryIsFatalAndPreservesRecovery() = runTest {
        var factoryCalls = 0
        val manager = ObdSessionManager(
            transportFactory = { error("legacy") },
            scope = this,
            clock = { testScheduler.currentTime },
            targetTransportFactory = {
                factoryCalls++
                throw ObdException(
                    ObdError(
                        ObdErrorType.PERMISSION_DENIED,
                        "Nearby devices permission required",
                        stage = ConnectionStage.ADAPTER_DISCOVERED,
                        recovery = "Grant Nearby devices permission and retry.",
                    )
                )
            },
        )
        val target = AdapterTarget.Ble("AA:BB", "ble")
        manager.connect(target)
        runCurrent()
        val failed = manager.state.value as SessionState.Failed
        assertEquals(ObdErrorType.PERMISSION_DENIED, failed.error.type)
        assertEquals(ConnectionStage.ADAPTER_DISCOVERED, failed.error.stage)
        assertEquals("Grant Nearby devices permission and retry.", failed.error.recovery)
        assertEquals(target, failed.target)
        assertFalse(manager.isDesiredConnected)
        assertEquals(1, factoryCalls)
        advanceTimeBy(5000)
        runCurrent()
        assertEquals(1, factoryCalls)
    }

    @Test fun unsupportedAdapterFromTransportFactoryIsFatalNotRetried() = runTest {
        var factoryCalls = 0
        val manager = ObdSessionManager(
            transportFactory = { error("legacy") },
            scope = this,
            clock = { testScheduler.currentTime },
            targetTransportFactory = {
                factoryCalls++
                throw ObdException(
                    ObdError(
                        ObdErrorType.UNSUPPORTED_ADAPTER,
                        "No matching BLE profile",
                        stage = ConnectionStage.TRANSPORT_CONNECTED,
                    )
                )
            },
        )
        manager.connect(AdapterTarget.Ble("AA:BB", "ble", "missing-profile"))
        runCurrent()
        val failed = manager.state.value as SessionState.Failed
        assertEquals(ObdErrorType.UNSUPPORTED_ADAPTER, failed.error.type)
        assertEquals(ConnectionStage.TRANSPORT_CONNECTED, failed.error.stage)
        assertNotNull(failed.error.recovery)
        assertFalse(manager.isDesiredConnected)
        advanceTimeBy(5000)
        runCurrent()
        assertEquals(1, factoryCalls)
    }

    @Test fun malformedPidBitmapRetriesThenUserDisconnectStopsFactory() = runTest {
        var factoryCalls = 0
        val handler: (String) -> FakeObdTransport.FakeResponse = { cmd ->
            when (cmd) {
                "ATZ" -> FakeObdTransport.FakeResponse("ELM327 v1.5")
                "ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0" -> FakeObdTransport.FakeResponse("OK")
                "ATI" -> FakeObdTransport.FakeResponse("ELM327 v2.1")
                "STI" -> FakeObdTransport.FakeResponse("?")
                "0100" -> FakeObdTransport.FakeResponse("41 00 00")
                else -> FakeObdTransport.FakeResponse("?")
            }
        }
        val manager = ObdSessionManager(
            transportFactory = { error("legacy") },
            scope = this,
            clock = { testScheduler.currentTime },
            reconnectBaseMs = 500,
            targetTransportFactory = { factoryCalls++; FakeObdTransport(handler = handler) },
        )
        val target = AdapterTarget.WifiTcp("10.0.0.5")
        manager.connect(target)
        runCurrent()
        val reconnecting = manager.state.value as SessionState.Reconnecting
        assertEquals(ObdErrorType.INVALID_RESPONSE, reconnecting.lastError.type)
        assertEquals(ConnectionStage.ECU_RESPONDING, reconnecting.lastError.stage)
        assertNotNull(reconnecting.lastError.recovery)
        assertEquals(500, reconnecting.retryInMs)
        assertEquals(1, factoryCalls)

        manager.disconnect()
        runCurrent()
        assertTrue(manager.state.value is SessionState.Disconnected)
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(1, factoryCalls)
    }

    @Test fun detectedUnsupportedProtocolStillReachesMonitoringWithHonestFlags() = runTest {
        val target = AdapterTarget.UsbSerial("/dev/bus/usb/001/002", 0x0403, 0x6001, UsbSerialChipsetId.FTDI, 38400)
        val manager = ObdSessionManager(
            transportFactory = { error("legacy") },
            scope = this,
            clock = { testScheduler.currentTime },
            targetTransportFactory = { FakeObdTransport(handler = timedChip(delayMs = 0, dpn = "AB")) },
        )
        manager.connect(target)
        runCurrent()
        val monitoring = manager.state.value as SessionState.Monitoring
        val protocol = monitoring.vehicleProtocol!!
        assertEquals("B", protocol.code)
        assertEquals(ProtocolImplementation.DETECTED_UNSUPPORTED, protocol.implementation)
        assertTrue(protocol.detected)
        assertFalse(protocol.implemented)
        assertTrue(protocol.ecuResponding)
        assertFalse(protocol.verifiedByEcuResponse)
        assertFalse(protocol.hardwareTested)
        assertTrue(protocol.notes.contains("not supported", ignoreCase = true))
        assertTrue(monitoring.adapterInfo.ecuVerified)
        manager.disconnect()
        runCurrent()
    }

    @Test fun onWakeRestartsReconnectImmediatelyForTargetConnections() = runTest {
        val target = AdapterTarget.Ble("AA:BB:CC", "BLE ELM", "ffe0-ffe1")
        val targets = mutableListOf<AdapterTarget>()
        val failing: (String) -> FakeObdTransport.FakeResponse = { cmd ->
            when (cmd) {
                "ATZ" -> FakeObdTransport.FakeResponse("ELM327 v1.5")
                "ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0" -> FakeObdTransport.FakeResponse("OK")
                "ATI" -> FakeObdTransport.FakeResponse("ELM327 v2.1")
                "STI" -> FakeObdTransport.FakeResponse("?")
                "0100" -> FakeObdTransport.FakeResponse("NO DATA")
                else -> FakeObdTransport.FakeResponse("?")
            }
        }
        val manager = ObdSessionManager(
            transportFactory = { error("legacy") },
            scope = this,
            clock = { testScheduler.currentTime },
            reconnectBaseMs = 5000,
            reconnectMaxMs = 60_000,
            targetTransportFactory = { t ->
                targets += t
                FakeObdTransport(handler = if (targets.size == 1) failing else timedChip(delayMs = 0))
            },
        )
        manager.connect(target)
        runCurrent()
        assertTrue(manager.state.value is SessionState.Reconnecting)
        assertEquals(1, targets.size)

        manager.onWake()
        assertEquals(ConnectionStage.ADAPTER_DISCOVERED, manager.connectionStage.value)
        assertTrue(manager.state.value is SessionState.Connecting)
        advanceTimeBy(100)
        runCurrent()
        assertTrue(manager.state.value is SessionState.Monitoring)
        assertEquals(2, targets.size)
        assertTrue(targets.all { it == target })
        manager.disconnect()
        runCurrent()
    }
}
