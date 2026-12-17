package com.volt.autoscan.obd

import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ObdSessionManagerTest {
    private class Chip(var failPolling: Boolean = false) {
        val handler: (String) -> FakeObdTransport.FakeResponse = { cmd ->
            when (cmd) {
                "ATZ" -> FakeObdTransport.FakeResponse("ELM327 v1.5")
                "ATE0", "ATL0", "ATS0", "ATH0", "ATSP0" -> FakeObdTransport.FakeResponse("OK")
                "ATI" -> FakeObdTransport.FakeResponse("ELM327 v2.1")
                "0100" -> FakeObdTransport.FakeResponse("41 00 00 18 00 00")
                "ATDPN" -> FakeObdTransport.FakeResponse("A6")
                "010C" -> if (failPolling) FakeObdTransport.FakeResponse("", eof = true) else FakeObdTransport.FakeResponse("41 0C 1A F8")
                "010D" -> if (failPolling) FakeObdTransport.FakeResponse("", eof = true) else FakeObdTransport.FakeResponse("41 0D 32")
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
                "ATE0", "ATL0", "ATS0", "ATH0", "ATSP0" -> FakeObdTransport.FakeResponse("OK")
                "ATI" -> FakeObdTransport.FakeResponse("ELM327 v2.1")
                "0100" -> FakeObdTransport.FakeResponse("41 00 00 18 00 00")
                "ATDPN" -> FakeObdTransport.FakeResponse("A6")
                "010C" -> FakeObdTransport.FakeResponse("41 0C 1A F8")
                "010D" -> FakeObdTransport.FakeResponse("41 0D 32")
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
}
