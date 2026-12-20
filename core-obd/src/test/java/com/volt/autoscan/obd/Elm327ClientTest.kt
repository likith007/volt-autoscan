package com.volt.autoscan.obd

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class Elm327ClientTest {
    private fun validAdapterHandler(
        bitmap: String = "41 00 BE 3F A8 13",
        onPid: (Int) -> FakeObdTransport.FakeResponse = { FakeObdTransport.FakeResponse("NO DATA") },
    ): (String) -> FakeObdTransport.FakeResponse = { cmd ->
        val r = when (cmd) {
            "ATZ" -> FakeObdTransport.FakeResponse("ELM327 v1.5")
            "ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0" -> FakeObdTransport.FakeResponse("OK")
            "ATI" -> FakeObdTransport.FakeResponse("ELM327 v2.1")
            "0100" -> FakeObdTransport.FakeResponse(bitmap)
            "ATDPN" -> FakeObdTransport.FakeResponse("A6")
            else -> if (cmd.startsWith("01") && cmd.length == 4) {
                cmd.substring(2).toIntOrNull(16)?.let(onPid) ?: FakeObdTransport.FakeResponse("?")
            } else FakeObdTransport.FakeResponse("?")
        }
        r
    }

    private class InterleavingTransport : ObdTransport {
        private val active = AtomicBoolean(false)
        val overlaps = AtomicInteger(0)
        val sent = mutableListOf<String>()
        @Volatile override var isOpen: Boolean = false
        override suspend fun open() { isOpen = true }
        override suspend fun write(data: ByteArray) {
            if (!active.compareAndSet(false, true)) overlaps.incrementAndGet()
            synchronized(sent) { sent += String(data, Charsets.US_ASCII).trim() }
            yield()
        }
        override suspend fun readUntilPrompt(timeoutMs: Long): TransportRead {
            yield()
            active.set(false)
            return TransportRead("OK\r\r>")
        }
        override suspend fun drain() {}
        override fun close() { isOpen = false }
    }

    @Test fun concurrentCommandsAreSerialisedWithoutOverlap() = runTest {
        val transport = InterleavingTransport()
        transport.open()
        val client = Elm327Client(transport)
        coroutineScope {
            val a = launch { client.execute("ATI", retries = 0, adaptive = false) }
            val b = launch { client.execute("ATRV", retries = 0, adaptive = false) }
            a.join(); b.join()
        }
        assertEquals("transport operations must never overlap", 0, transport.overlaps.get())
        assertEquals(listOf("ATI", "ATRV"), transport.sent)
    }

    @Test fun parserNormalisesEchoAndClassifiesErrors() {
        assertEquals("41 0C 1A F8", ElmParser.normalize("SEARCHING...\r010C\r41 0C 1A F8\r\r", "010C"))
        assertEquals(ElmStatus.UNSUPPORTED_COMMAND, ElmParser.classify("0100", "0100\r?\r"))
        assertEquals(ElmStatus.NO_DATA, ElmParser.classify("010C", "NO DATA\r"))
        assertEquals(ElmStatus.UNABLE_TO_CONNECT, ElmParser.classify("0100", "UNABLE TO CONNECT\r"))
        assertEquals(ElmStatus.ADAPTER_ERROR, ElmParser.classify("010C", "CAN ERROR\r"))
        assertEquals(ElmStatus.STOPPED, ElmParser.classify("010C", "STOPPED\r"))
        assertEquals(ElmStatus.MALFORMED, ElmParser.classify("010C", "41 0D 10\r"))
        assertEquals(ElmStatus.OK, ElmParser.classify("ATE0", "OK\r"))
        assertEquals(ElmStatus.OK, ElmParser.classify("ATZ", "ELM327 v1.5\r"))
        assertEquals(ElmStatus.UNSUPPORTED_COMMAND, ElmParser.classify("010C", "7F 01 12\r"))
        assertEquals(ElmStatus.MALFORMED, ElmParser.classify("010C", "7F 01 31\r"))
        assertEquals(ElmStatus.OK, ElmParser.classify("010C", "7E8 04 41 0C 1A F8 00 00 00\r"))
        assertEquals(ElmStatus.OK, ElmParser.classify("010C", "NO DATA\r\n41 0C 1A F8\r"))
        assertEquals(ElmStatus.OK, ElmParser.classify("03", "014\r0: 43 01 33 03 00 04 20\r1: 00 00 00\r"))
    }

    @Test fun initializeToleratesUnsupportedOptionalCommandsAndVerifiesEcu() = runTest {
        val transport = FakeObdTransport(handler = validAdapterHandler())
        transport.open()
        val info = Elm327Client(transport).initialize()
        assertTrue(info.ecuVerified)
        assertEquals("ELM327 v2.1", info.identity)
        assertEquals("6", info.protocolCode)
        assertTrue(info.protocolDescription.contains("ISO 15765-4"))
        assertTrue(info.supportedInitCommands.containsAll(listOf("ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0")))
        assertEquals(ElmStatus.OK, ElmParser.classify("0100", info.initialPidBitmapResponse))
        assertTrue(transport.sentCommands.contains("ATZ"))
        assertTrue(transport.sentCommands.contains("ATAT1"))
    }

    @Test fun adapterMissingRequiredAtCommandIsRejectedAsUnsupportedAdapter() = runTest {
        val transport = FakeObdTransport { cmd ->
            when (cmd) {
                "ATZ" -> FakeObdTransport.FakeResponse("ELM327 v1.5")
                "ATI" -> FakeObdTransport.FakeResponse("ELM327 v1.5")
                else -> if (cmd == "0100") FakeObdTransport.FakeResponse("41 00 00 18 00 00")
                else FakeObdTransport.FakeResponse("?")
            }
        }
        transport.open()
        val error = runCatching { Elm327Client(transport).initialize() }.exceptionOrNull() as ObdException
        assertEquals(ObdErrorType.UNSUPPORTED_ADAPTER, error.error.type)
        assertEquals(ConnectionStage.ADAPTER_INITIALIZING, error.error.stage)
        assertTrue(error.error.message.contains("ATE0"))
    }

    @Test fun fastResponseSuffixIsOnlyAppliedOnRequestAndOnlyAcceptedWhenEchoed() = runTest {
        val transport = FakeObdTransport { cmd ->
            when (cmd) {
                "010C" -> FakeObdTransport.FakeResponse("41 0C 1A F8")
                "010C1" -> FakeObdTransport.FakeResponse("41 0C 1A F8")
                else -> FakeObdTransport.FakeResponse("NO DATA")
            }
        }
        transport.open()
        val client = Elm327Client(transport)
        val plain = client.queryPid(0x0C, retries = 0)
        val fast = client.queryPid(0x0C, retries = 0, fastSuffix = true)
        assertEquals(ElmStatus.OK, plain.outcome.status)
        assertEquals(ElmStatus.OK, fast.outcome.status)
        assertEquals(1726.0, fast.measurement!!.value!!, 0.001)
        assertEquals("010C", transport.sentCommands[0])
        assertEquals("010C1", transport.sentCommands[1])
    }

    @Test fun initializationFailuresAreClassified() = runTest {
        val silent = FakeObdTransport { FakeObdTransport.FakeResponse("", timedOut = true) }
        silent.open()
        val e1 = runCatching { Elm327Client(silent).initialize() }.exceptionOrNull() as ObdException
        assertEquals(ObdErrorType.ADAPTER_INIT_FAILED, e1.error.type)

        val unable = FakeObdTransport { cmd ->
            when (cmd) {
                "ATZ" -> FakeObdTransport.FakeResponse("ELM327 v1.5")
                "ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0" -> FakeObdTransport.FakeResponse("OK")
                "ATI" -> FakeObdTransport.FakeResponse("ELM327 v1.5")
                "ATDPN" -> FakeObdTransport.FakeResponse("?")
                else -> FakeObdTransport.FakeResponse("UNABLE TO CONNECT")
            }
        }
        unable.open()
        val e2 = runCatching { Elm327Client(unable).initialize() }.exceptionOrNull() as ObdException
        assertEquals(ObdErrorType.ECU_COMMUNICATION_FAILED, e2.error.type)

        val badBitmap = FakeObdTransport(handler = validAdapterHandler(bitmap = "41 00 00"))
        badBitmap.open()
        val e3 = runCatching { Elm327Client(badBitmap).initialize() }.exceptionOrNull() as ObdException
        assertEquals(ObdErrorType.INVALID_RESPONSE, e3.error.type)
    }

    @Test fun retriesTimedOutCommandThenSucceeds() = runTest {
        var calls = 0
        val transport = FakeObdTransport { cmd ->
            if (cmd == "010C") {
                calls++
                if (calls == 1) FakeObdTransport.FakeResponse("", timedOut = true)
                else FakeObdTransport.FakeResponse("41 0C 1A F8")
            } else FakeObdTransport.FakeResponse("NO DATA")
        }
        transport.open()
        val client = Elm327Client(transport)
        val q = client.queryPid(0x0C, timeoutMs = 2000, retries = 1)
        assertEquals(ElmStatus.OK, q.outcome.status)
        assertEquals(2, q.outcome.attempts)
        assertEquals(1726.0, q.measurement!!.value!!, 0.001)
        assertEquals(Reliability.WORKING, q.measurement!!.reliability)
    }

    @Test fun noDataAndMalformedResponsesDoNotFabricateMeasurements() = runTest {
        val transport = FakeObdTransport { cmd ->
            when (cmd) {
                "010C" -> FakeObdTransport.FakeResponse("NO DATA")
                "010D" -> FakeObdTransport.FakeResponse("41 0E 10")
                "0105" -> FakeObdTransport.FakeResponse("41 05 7B")
                else -> FakeObdTransport.FakeResponse("?")
            }
        }
        transport.open()
        val client = Elm327Client(transport)
        val noData = client.queryPid(0x0C)
        assertEquals(ElmStatus.NO_DATA, noData.outcome.status)
        assertNull(noData.measurement)
        // A reply for another PID is malformed, never accepted as data for the requested PID.
        val malformed = client.queryPid(0x0D)
        assertNull(malformed.measurement)
        assertEquals(ElmStatus.MALFORMED, malformed.outcome.status)
        val good = client.queryPid(0x05, retries = 0)
        assertEquals(83.0, good.measurement!!.value!!, 0.001)
        val unsupported = client.execute("0199", retries = 0)
        assertEquals(ElmStatus.UNSUPPORTED_COMMAND, unsupported.status)
    }

    @Test fun eofRaisesDisconnectedAndClosesTransport() = runTest {
        val transport = FakeObdTransport { FakeObdTransport.FakeResponse("", eof = true) }
        transport.open()
        val e = runCatching { Elm327Client(transport).execute("010C") }.exceptionOrNull() as ObdException
        assertEquals(ObdErrorType.DISCONNECTED, e.error.type)
        assertFalse(transport.isOpen)
        assertTrue(transport.closeCount >= 1)
    }

    @Test fun closedTransportThrowsBeforeWriting() = runTest {
        val transport = FakeObdTransport()
        val e = runCatching { Elm327Client(transport).execute("010C") }.exceptionOrNull() as ObdException
        assertEquals(ObdErrorType.DISCONNECTED, e.error.type)
        assertTrue(transport.sentCommands.isEmpty())
    }

    @Test fun protocolCodeParserHandlesPrefixesAndDescriptions() {
        assertEquals("6", Elm327Client.parseProtocolCode("A6"))
        assertEquals("3", Elm327Client.parseProtocolCode("A3"))
        assertEquals("6", Elm327Client.parseProtocolCode("6"))
        assertEquals("6", Elm327Client.parseProtocolCode("A6\r\n"))
        assertEquals("3", Elm327Client.parseProtocolCode("  a3  "))
        assertEquals("A", Elm327Client.parseProtocolCode("AA"))
        assertEquals("B", Elm327Client.parseProtocolCode("AB"))
        assertNull(Elm327Client.parseProtocolCode(""))
        assertNull(Elm327Client.parseProtocolCode("A"))
        assertNull(Elm327Client.parseProtocolCode("A0"))
        assertNull(Elm327Client.parseProtocolCode("0"))
        assertNull(Elm327Client.parseProtocolCode("D"))
        assertNull(Elm327Client.parseProtocolCode("A66"))
        assertNull(Elm327Client.parseProtocolCode("?"))
        assertTrue(Elm327Client.protocolDescription("3").contains("ISO 9141-2"))
        assertTrue(Elm327Client.protocolDescription("Z").contains("Unknown"))
    }

    @Test fun parserRejectsTruncatedInvalidAndOutOfRangeFrames() {
        assertEquals(ElmStatus.MALFORMED, ElmParser.classify("010C", "garbage"))
        assertEquals(ElmStatus.MALFORMED, ElmParser.classify("010C", "41 0E 10"))
        assertEquals(ElmStatus.MALFORMED, ElmParser.classify("010C", "42 0C 1A F8"))
        assertEquals(ElmStatus.EMPTY, ElmParser.classify("010C", "   \r\n"))
        assertEquals(ElmStatus.UNSUPPORTED_COMMAND, ElmParser.classify("ATI", "?"))
        assertEquals(ElmStatus.EMPTY, ElmParser.classify("ATI", ""))
        assertEquals(ElmStatus.OK, ElmParser.classify("ATI", "ELM327 v2.1"))
        assertEquals(ElmStatus.ADAPTER_ERROR, ElmParser.classify("010C", "BUFFER FULL"))
        assertEquals(ElmStatus.ADAPTER_ERROR, ElmParser.classify("010C", "LV RESET"))
        assertEquals(ElmStatus.ADAPTER_ERROR, ElmParser.classify("010C", "ERR99"))
        assertEquals("41 0C 1A F8", ElmParser.normalize("SEARCHING...\nBUS INIT: ...OK\n010C\n41 0C 1A F8\n>", "010C"))
    }

    @Test fun truncatedPidPayloadNeverFabricatesValue() = runTest {
        val transport = FakeObdTransport { cmd ->
            when (cmd) {
                "010C" -> FakeObdTransport.FakeResponse("41 0C")
                "010D" -> FakeObdTransport.FakeResponse("41 0D 32")
                else -> FakeObdTransport.FakeResponse("NO DATA")
            }
        }
        transport.open()
        val client = Elm327Client(transport)
        // Header/PID match, but the two RPM data bytes are missing: decoded value stays null and the
        // measurement is marked UNRELIABLE rather than inventing 0 rpm.
        val truncated = client.queryPid(0x0C, retries = 0)
        val m = truncated.measurement
        assertNotNull(m)
        assertNull(m!!.value)
        assertEquals(Reliability.UNRELIABLE, m.reliability)
        assertEquals("--", m.formatted())
        assertNotNull(m.detail)
        val good = client.queryPid(0x0D, retries = 0)
        assertEquals(ElmStatus.OK, good.outcome.status)
        assertEquals(50.0, good.measurement!!.value!!, 0.001)
    }
}
