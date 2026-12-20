package com.volt.autoscan.obd

import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MonitorEngineTest {
    private fun record(pid: Int, priority: SensorPriority = SensorPriority.FAST, status: Reliability = Reliability.WORKING) =
        SensorRecord(pid = pid, name = PidCatalog.name(pid), unit = PidCatalog.get(pid)?.unit ?: "", status = status, advertised = true, priority = priority)

    private fun measurement(pid: Int, value: Double, ts: Long) = Measurement(
        pid = pid, name = PidCatalog.name(pid), value = value, unit = PidCatalog.get(pid)?.unit ?: "",
        source = "test", timestampMs = ts, reliability = Reliability.WORKING, raw = "41", priority = PidCatalog.priority(pid),
    )

    @Test fun fastSensorsPollMoreOftenThanSlowOnes() = runTest {
        val clock = { testScheduler.currentTime }
        val counts = mutableMapOf<Int, Int>()
        val seen = mutableListOf<Measurement>()
        val engine = MonitorEngine(
            queryPid = { pid ->
                counts[pid] = (counts[pid] ?: 0) + 1
                val m = measurement(pid, if (pid == 0x0C) 900.0 else 50.0, clock())
                PidQuery(CommandOutcome("", "", "", ElmStatus.OK, 1, 1), m)
            },
            clock = clock, fastIntervalMs = 100, mediumIntervalMs = 250, slowIntervalMs = 2000,
        )
        val job = launch {
            engine.run(
                initial = listOf(record(0x0C, SensorPriority.FAST), record(0x0D, SensorPriority.MEDIUM), record(0x05, SensorPriority.SLOW)),
                onSensor = {}, onMeasurement = { seen += it },
            )
        }
        advanceTimeBy(2050)
        runCurrent()
        job.cancel()
        val fast = counts[0x0C] ?: 0
        val medium = counts[0x0D] ?: 0
        val slow = counts[0x05] ?: 0
        assertTrue("fast=$fast medium=$medium slow=$slow", fast > medium && medium > slow)
        assertTrue(slow >= 1)
        assertTrue(seen.any { it.pid == 0x0C && it.value == 900.0 })
    }

    @Test fun unsupportedAndUnadvertisedSensorsAreNeverPolled() = runTest {
        val polled = mutableListOf<Int>()
        val engine = MonitorEngine(
            queryPid = { pid ->
                polled += pid
                PidQuery(CommandOutcome("", "", "", ElmStatus.NO_DATA, 1, 1), null)
            },
            clock = { testScheduler.currentTime }, fastIntervalMs = 50,
        )
        val job = launch {
            engine.run(
                initial = listOf(
                    record(0x0C, status = Reliability.UNSUPPORTED),
                    record(0x0D).copy(advertised = false),
                    record(0x05, SensorPriority.EVENT),
                ),
                onSensor = {}, onMeasurement = {},
            )
        }
        advanceTimeBy(500)
        runCurrent()
        job.cancel()
        assertTrue(polled.isEmpty())
    }

    @Test fun failedSensorIsBackedOffAndMarkedUnreliable() = runTest {
        val clock = { testScheduler.currentTime }
        val calls = mutableListOf<Long>()
        val updates = mutableListOf<SensorRecord>()
        val engine = MonitorEngine(
            queryPid = { pid ->
                calls += clock()
                PidQuery(CommandOutcome("", "", "", ElmStatus.NO_DATA, 1, 1), null)
            },
            clock = clock, fastIntervalMs = 100, unreliableProbeIntervalMs = 5000, failureThreshold = 2,
        )
        val job = launch {
            engine.run(listOf(record(0x0C)), onSensor = { updates += it }, onMeasurement = {})
        }
        advanceTimeBy(1500)
        runCurrent()
        assertEquals(2, calls.size)
        assertEquals(Reliability.UNRELIABLE, updates.last().status)
        assertEquals(2, updates.last().failureCount)
        // Backed off: no further probe until the unreliable interval elapses.
        advanceTimeBy(2000)
        runCurrent()
        assertEquals(2, calls.size)
        advanceTimeBy(2500)
        runCurrent()
        assertEquals(3, calls.size)
        job.cancel()
    }

    @Test fun repeatedFailuresBeyondLinkLossThresholdThrowTimeout() = runTest {
        val clock = { testScheduler.currentTime }
        val engine = MonitorEngine(
            queryPid = { PidQuery(CommandOutcome("", "", "", ElmStatus.NO_DATA, 1, 1), null) },
            clock = clock, fastIntervalMs = 50, unreliableProbeIntervalMs = 5000, linkLossAfterMs = 100, failureThreshold = 2,
        )
        try {
            engine.run(listOf(record(0x0C)), onSensor = {}, onMeasurement = {})
            fail("Expected link-loss exception")
        } catch (e: ObdException) {
            assertEquals(ObdErrorType.TIMEOUT, e.error.type)
        }
    }

    @Test fun workingSensorRecoversAfterTransientFailure() = runTest {
        val clock = { testScheduler.currentTime }
        val updates = mutableListOf<SensorRecord>()
        var succeed = true
        val engine = MonitorEngine(
            queryPid = { pid ->
                if (succeed) PidQuery(CommandOutcome("", "", "", ElmStatus.OK, 1, 1), measurement(pid, 800.0, clock()))
                else PidQuery(CommandOutcome("", "", "", ElmStatus.NO_DATA, 1, 1), null)
            },
            clock = clock, fastIntervalMs = 100, unreliableProbeIntervalMs = 300, failureThreshold = 1,
        )
        val job = launch { engine.run(listOf(record(0x0C)), onSensor = { updates += it }, onMeasurement = {}) }
        advanceTimeBy(250); runCurrent()
        succeed = false
        advanceTimeBy(400); runCurrent()
        assertTrue(updates.any { it.status == Reliability.UNRELIABLE })
        succeed = true
        advanceTimeBy(400); runCurrent()
        val last = updates.last()
        assertNotNull(last.lastValue)
        job.cancel()
        assertTrue(updates.count { it.status == Reliability.WORKING } >= 2)
    }

    @Test fun idleSensorsStillHeartbeatWithoutPolling() = runTest {
        var beats = 0
        val engine = MonitorEngine(
            queryPid = { error("should not poll") },
            heartbeat = { beats++ },
            clock = { testScheduler.currentTime },
        )
        val job = launch { engine.run(emptyList(), onSensor = {}, onMeasurement = {}) }
        advanceTimeBy(7000)
        runCurrent()
        job.cancel()
        assertTrue(beats >= 2)
    }

    @Test fun slowSensorsStayOnThreeToFiveSecondCadenceWhileCoreLoadsPollFaster() = runTest {
        val clock = { testScheduler.currentTime }
        val counts = mutableMapOf<Int, Int>()
        val slowPids = listOf(0x05, 0x0F, 0x2F, 0x42)
        val fastPids = listOf(0x0B, 0x0C, 0x0D, 0x10, 0x5E)
        for (pid in slowPids) assertEquals("catalog priority for 0x${pid.toString(16)}", SensorPriority.SLOW, PidCatalog.priority(pid))
        for (pid in fastPids) assertEquals("catalog priority for 0x${pid.toString(16)}", SensorPriority.FAST, PidCatalog.priority(pid))
        val engine = MonitorEngine(
            queryPid = { pid ->
                counts[pid] = (counts[pid] ?: 0) + 1
                PidQuery(CommandOutcome("", "", "", ElmStatus.OK, 1, 1), measurement(pid, 50.0, clock()))
            },
            clock = clock,
        )
        val records = (slowPids + fastPids).map { pid ->
            record(pid, priority = PidCatalog.priority(pid))
        }
        val job = launch { engine.run(records, onSensor = {}, onMeasurement = {}) }
        advanceTimeBy(3200)
        runCurrent()
        assertTrue("slow sensors must not poll before the 3–5 s tier", slowPids.sumOf { counts[it] ?: 0 } == 0)
        assertTrue("fast sensors should poll repeatedly", (counts[0x0C] ?: 0) >= 10)
        advanceTimeBy(2100)
        runCurrent()
        job.cancel()
        // By 5.3 s each slow PID has been polled exactly once (5 s default slow tier).
        for (pid in slowPids) assertEquals("slow PID 0x${pid.toString(16)}", 1, counts[pid] ?: 0)
        assertTrue((counts[0x0C] ?: 0) > 20)
    }
}
