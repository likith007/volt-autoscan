package com.volt.autoscan.obd

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensorDiscoveryTest {
    private fun handler(noDataForValidation: Boolean = false): (String) -> FakeObdTransport.FakeResponse = { cmd ->
        when (cmd) {
            // Advertises 0x02 (not in catalogue), 0x0C, 0x0D and the next range marker 0x20.
            "0100" -> FakeObdTransport.FakeResponse("41 00 40 18 00 01")
            "0120" -> FakeObdTransport.FakeResponse("41 20 00 00 00 00")
            "010C" -> FakeObdTransport.FakeResponse("41 0C 1A F8")
            "010D" -> if (noDataForValidation) FakeObdTransport.FakeResponse("NO DATA") else FakeObdTransport.FakeResponse("41 0D 32")
            else -> FakeObdTransport.FakeResponse("NO DATA")
        }
    }

    @Test fun discoversChainedBitmapsAndValidatesEveryAdvertisedPidLive() = runTest {
        val transport = FakeObdTransport(handler = handler())
        transport.open()
        val result = SensorDiscovery(Elm327Client(transport)).discover()
        assertEquals(setOf(0x02, 0x0C, 0x0D, 0x20), result.advertisedPids)
        assertEquals(listOf(0x00, 0x20), result.bitmapsQueried)
        assertTrue(result.bitmapWarnings.isEmpty())

        val rpm = result.sensors.first { it.pid == 0x0C }
        assertEquals(Reliability.WORKING, rpm.status)
        assertEquals(1726.0, rpm.lastValue!!, 0.001)
        assertEquals("1726", rpm.lastDisplay)

        val speed = result.sensors.first { it.pid == 0x0D }
        assertEquals(Reliability.WORKING, speed.status)
        assertEquals("50", speed.lastDisplay)

        val unknown = result.sensors.first { it.pid == 0x02 }
        assertEquals(Reliability.MANUFACTURER_SPECIFIC, unknown.status)
        assertTrue(unknown.advertised)
        assertTrue(unknown.detail!!.contains("not decoded"))

        val coolant = result.sensors.first { it.pid == 0x05 }
        assertEquals(Reliability.UNSUPPORTED, coolant.status)
        assertFalse(coolant.advertised)
        assertEquals(2, result.workingCount)
        assertTrue(transport.sentCommands.contains("010C"))
        assertTrue(transport.sentCommands.contains("010D"))
    }

    @Test fun usesHintBitmapWithoutRequerying0100() = runTest {
        val transport = FakeObdTransport(handler = handler())
        transport.open()
        val result = SensorDiscovery(Elm327Client(transport)).discover("41 00 00 18 00 00")
        assertEquals(emptyList<Int>(), result.bitmapsQueried)
        assertFalse(transport.sentCommands.contains("0100"))
        assertFalse(transport.sentCommands.contains("0120"))
        assertEquals(2, result.workingCount)
    }

    @Test fun advertisedPidThatFailsLiveValidationIsUnreliableNotWorking() = runTest {
        val transport = FakeObdTransport(handler = handler(noDataForValidation = true))
        transport.open()
        val result = SensorDiscovery(Elm327Client(transport)).discover()
        val speed = result.sensors.first { it.pid == 0x0D }
        assertEquals(Reliability.UNRELIABLE, speed.status)
        assertTrue(speed.advertised)
        assertEquals(1, speed.failureCount)
        assertEquals("NO_DATA", speed.lastError)
        assertEquals(1, result.workingCount)
    }

    @Test fun failedInitialBitmapLeavesEverythingNotTested() = runTest {
        val transport = FakeObdTransport { FakeObdTransport.FakeResponse("NO DATA") }
        transport.open()
        val result = SensorDiscovery(Elm327Client(transport)).discover()
        assertTrue(result.advertisedPids.isEmpty())
        assertTrue(result.sensors.isNotEmpty())
        assertTrue(result.sensors.all { it.status == Reliability.NOT_TESTED })
        assertEquals(0, result.workingCount)
        assertTrue(result.bitmapWarnings.isNotEmpty())
    }

    @Test fun sensorInventoryUpdateTracksSuccessAndFailuresSeparately() {
        val initial = SensorRecord(pid = 0x0C, name = "Engine speed", unit = "rpm", status = Reliability.WORKING, advertised = true, priority = SensorPriority.FAST)
        val bad = Measurement(pid = 0x0C, name = "Engine speed", value = null, unit = "rpm", source = "test", timestampMs = 2L, reliability = Reliability.UNRELIABLE, detail = "bad")
        val failed = SensorInventory.withMeasurement(initial, bad)
        assertEquals(Reliability.UNRELIABLE, failed.status)
        assertEquals(1, failed.failureCount)
        assertEquals(0, failed.successCount)
        assertEquals(1, failed.consecutiveFailures)
        val good = Measurement(pid = 0x0C, name = "Engine speed", value = 800.0, unit = "rpm", source = "test", timestampMs = 3L, reliability = Reliability.WORKING, raw = "41 0C 0C 80")
        val ok = SensorInventory.withMeasurement(failed, good)
        assertEquals(Reliability.WORKING, ok.status)
        assertEquals(0, ok.consecutiveFailures)
        assertEquals(1, ok.successCount)
        assertEquals("800", ok.lastDisplay)
        assertEquals(0x0C, SensorInventory.replace(listOf(initial), ok).single().pid)
    }
}
