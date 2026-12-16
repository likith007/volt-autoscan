package com.volt.autoscan.obd

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsTest {
    private fun handler(): (String) -> FakeObdTransport.FakeResponse = { cmd ->
        when (cmd) {
            "03" -> FakeObdTransport.FakeResponse("43 01 33 03 00 00 00 00")
            "07" -> FakeObdTransport.FakeResponse("47 03 00")
            "0A" -> FakeObdTransport.FakeResponse("4A 04 20 00 00")
            "020200" -> FakeObdTransport.FakeResponse("42 02 00 03 00")
            "020C00" -> FakeObdTransport.FakeResponse("42 0C 00 1A F8")
            "020500" -> FakeObdTransport.FakeResponse("42 05 00 7B")
            "020D00" -> FakeObdTransport.FakeResponse("42 0D 00 32")
            "04" -> FakeObdTransport.FakeResponse("44")
            else -> FakeObdTransport.FakeResponse("NO DATA")
        }
    }

    @Test fun scanReadsStoredPendingPermanentAndFreezeFrameWithoutClearing() = runTest {
        val transport = FakeObdTransport(handler = handler())
        transport.open()
        val client = Elm327Client(transport)
        val result = DiagnosticOperations.scan(client, clock = { 42L })
        assertEquals(listOf("P0133", "P0300"), result.stored)
        assertEquals(listOf("P0300"), result.pending)
        assertEquals(listOf("P0420"), result.permanent)
        assertTrue(result.freezeFrameAvailable)
        assertEquals(1726.0, result.freezeFrame.getValue(0x0C).value!!, 0.001)
        assertEquals(83.0, result.freezeFrame.getValue(0x05).value!!, 0.001)
        assertEquals(50.0, result.freezeFrame.getValue(0x0D).value!!, 0.001)
        assertTrue(result.warnings.isEmpty())
        assertFalse("Mode 04 must never be sent during a scan", transport.sentCommands.contains("04"))
    }

    @Test fun noCodesProducesEmptyLists() = runTest {
        val transport = FakeObdTransport { cmd ->
            when (cmd) {
                "03" -> FakeObdTransport.FakeResponse("43 00 00 00 00 00 00")
                "07" -> FakeObdTransport.FakeResponse("47 00 00")
                "0A" -> FakeObdTransport.FakeResponse("?")
                else -> FakeObdTransport.FakeResponse("?")
            }
        }
        transport.open()
        val result = DiagnosticOperations.scan(Elm327Client(transport))
        assertTrue(result.stored.isEmpty())
        assertTrue(result.pending.isEmpty())
        assertTrue(result.permanent.isEmpty())
        assertFalse(result.freezeFrameAvailable)
        assertTrue("Mode 0A warning missing: ${result.warnings}", result.warnings.any { it.contains("Mode 0A") })
        // No stored codes: freeze frame (Mode 02) must not be queried at all.
        assertFalse(transport.sentCommands.any { it.startsWith("02") })
    }

    @Test fun freezeFrameIsNotRequestedWhenNoStoredCodes() = runTest {
        val transport = FakeObdTransport { cmd ->
            when (cmd) {
                "03" -> FakeObdTransport.FakeResponse("43 00 00 00 00")
                "07" -> FakeObdTransport.FakeResponse("47 00 00")
                "0A" -> FakeObdTransport.FakeResponse("4A 00 00")
                else -> FakeObdTransport.FakeResponse("NO DATA")
            }
        }
        transport.open()
        DiagnosticOperations.scan(Elm327Client(transport))
        assertFalse(transport.sentCommands.any { it.startsWith("02") })
    }

    @Test fun clearRequiresPositiveMode04Acknowledgement() = runTest {
        val transport = FakeObdTransport(handler = handler())
        transport.open()
        val client = Elm327Client(transport)
        val ok = DiagnosticOperations.clear(client)
        assertTrue(DiagnosticOperations.clearSucceeded(ok))
        val refused = FakeObdTransport { FakeObdTransport.FakeResponse("NO DATA") }
        refused.open()
        assertFalse(DiagnosticOperations.clearSucceeded(DiagnosticOperations.clear(Elm327Client(refused))))
        assertEquals(1, transport.sentCommands.count { it == "04" })
    }

    @Test fun largeResponseWithMultipleLinesParsesEveryCode() {
        val raw = "43 01 33 03 00 04 20 00\n43 01 71 00 00 00 00 00"
        assertEquals(listOf("P0133", "P0300", "P0420", "P0171"), PidDecoder.parseDtcCodes(raw, DtcMode.STORED))
    }
}
