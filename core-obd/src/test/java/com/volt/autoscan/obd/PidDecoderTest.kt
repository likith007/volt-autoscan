package com.volt.autoscan.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PidDecoderTest {
    @Test fun hexTokensExtractsOnlyHexDataLines() {
        val tokens = PidDecoder.hexTokens("SEARCHING...\n41 0C 1A F8\n\n>")
        assertEquals(listOf(0x41, 0x0C, 0x1A, 0xF8), tokens)
    }

    @Test fun supportedPidsMatchesJ1979Bitmap() {
        val pids = PidDecoder.supportedPids("41 00 BE 3F A8 13", 0x00)
        assertTrue(pids.contains(0x01))
        assertTrue(pids.containsAll(listOf(0x03, 0x04, 0x05, 0x06, 0x07)))
        assertFalse(pids.contains(0x02))
        assertFalse(pids.contains(0x08))
        assertFalse(pids.contains(0x09))
        assertTrue(pids.containsAll(listOf(0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10)))
        assertFalse(pids.contains(0x0A))
        assertTrue(pids.containsAll(listOf(0x11, 0x13, 0x15)))
        assertFalse(pids.contains(0x12))
        assertTrue(pids.containsAll(listOf(0x1C, 0x1F, 0x20)))
        assertFalse(pids.contains(0x1A))
        assertFalse(pids.contains(0x1E))
    }

    @Test fun nextRangeBitmapUsesBaseOffset() {
        val pids = PidDecoder.supportedPids("41 20 80 00 00 00", 0x20)
        assertEquals(setOf(0x21), pids)
    }

    @Test fun decodesStandardScalings() {
        assertEquals(1726.0, PidDecoder.decode("41 0C 1A F8", 0x0C)!!, 0.001)
        assertEquals(50.0, PidDecoder.decode("41 0D 32", 0x0D)!!, 0.0001)
        assertEquals(83.0, PidDecoder.decode("41 05 7B", 0x05)!!, 0.0001)
        assertEquals(5.0, PidDecoder.decode("41 10 01 F4", 0x10)!!, 0.0001)
        assertEquals(27.5, PidDecoder.decode("41 5E 02 26", 0x5E)!!, 0.0001)
        assertEquals(1.0, PidDecoder.decode("41 24 80 00", 0x24)!!, 0.0001)
        assertEquals(14.5, PidDecoder.decode("41 42 38 A4", 0x42)!!, 0.01)
        assertEquals(1.0, PidDecoder.decode("41 44 80 00", 0x44)!!, 0.0001) // commanded lambda
        assertEquals(0.45, PidDecoder.decode("41 14 5A FF", 0x14)!!, 0.0001)
    }

    @Test fun outOfPhysicalRangeBecomesUnreliableWithNullValue() {
        val m = PidDecoder.toMeasurement(0x5E, "41 5E FF FF", 123L)!!
        assertEquals(Reliability.UNRELIABLE, m.reliability)
        assertNull(m.value)
        assertEquals("--", m.formatted(2))
        assertNotNull(m.detail)
    }

    @Test fun wrongHeaderIsRejected() {
        assertNull(PidDecoder.toMeasurement(0x0C, "7F 01 12", 1L))
        assertNull(PidDecoder.bytes("41 0D 32", 1, 0x0C))
    }

    @Test fun displayOverridesForStatusPids() {
        val mil = PidDecoder.toMeasurement(0x01, "41 01 83 00 00 00", 1L)!!
        assertEquals(Reliability.WORKING, mil.reliability)
        assertEquals("MIL ON · 3 DTC", mil.displayOverride)
        val fuel = PidDecoder.displayOverride(0x03, listOf(0x02, 0x00))
        assertTrue(fuel!!.contains("Closed loop"))
        assertFalse(fuel.contains("B2"))
        assertEquals("Gasoline", PidDecoder.displayOverride(0x51, listOf(1)))
    }

    @Test fun freezeFrameSkipsFrameNumber() {
        val m = PidDecoder.toFreezeFrameMeasurement(0x0C, "42 0C 00 1A F8", 5L)
        assertNotNull(m)
        assertEquals(1726.0, m!!.value!!, 0.001)
        assertEquals(Reliability.WORKING, m.reliability)
        // Frame # is not data: a frame byte of FF must not be folded into the value.
        assertEquals(1726.0, PidDecoder.decodeFreezeFrame("42 0C 7F 1A F8", 0x0C)!!, 0.001)
    }

    @Test fun parsesStoredPendingAndPermanentDtcResponses() {
        assertEquals(listOf("P0133", "P0300"), PidDecoder.parseDtcCodes("43 01 33 03 00 00 00 00", DtcMode.STORED))
        assertEquals(listOf("P0300"), PidDecoder.parseDtcCodes("47 03 00", DtcMode.PENDING))
        assertEquals(listOf("P0420"), PidDecoder.parseDtcCodes("4A 04 20 00 00", DtcMode.PERMANENT))
        assertEquals(emptyList<String>(), PidDecoder.parseDtcCodes("43 00 00 00 00", DtcMode.STORED))
    }

    @Test fun dtcFromBytesCoversAllPrefixes() {
        assertEquals("P0133", PidDecoder.dtcFromBytes(0x01, 0x33))
        assertEquals("C0035", PidDecoder.dtcFromBytes(0x40, 0x35))
        assertEquals("B0001", PidDecoder.dtcFromBytes(0x80, 0x01))
        assertEquals("U0100", PidDecoder.dtcFromBytes(0xC1, 0x00))
    }

    @Test fun parsedDtcResponsesHandleFormattingContinuationAndCanHeaders() {
        // ELM327 multi-frame, headers off: length marker plus formatted line numbers.
        val formatted = "014\r0: 43 01 33 03 00 04 20\r1: 00 00 00 00 00\r"
        assertEquals(
            listOf("P0133", "P0300", "P0420"),
            PidDecoder.parseDtcCodes(formatted, DtcMode.STORED),
        )
        // Continuation line without repeated 43 header (plain multi-line clone output).
        assertEquals(
            listOf("P0133", "P0300", "P0420"),
            PidDecoder.parseDtcCodes("43 01 33 03 00 04 20 00\n00 00", DtcMode.STORED),
        )
        // ATH1 11-bit CAN multi-frame with headers and ISO-TP PCI bytes (two messages/ECUs).
        val can = "7E8 10 09 43 01 33 03 00 00 00\n" +
            "7E8 21 04 20 00 00 00 00 00\n" +
            "7E9 06 43 01 71 00 00 00 00"
        assertEquals(
            listOf("P0133", "P0300", "P0420", "P0171"),
            PidDecoder.parseDtcCodes(can, DtcMode.STORED),
        )
        // Unknown manufacturer/code values are preserved, not dropped.
        assertEquals(listOf("P1A2B", "U0100"), PidDecoder.parseDtcCodes("43 1A 2B C1 00 00 00", DtcMode.STORED))
    }

    @Test fun mode01BytesSurviveELMFormattingAndCanHeaders() {
        val formatted = "0: 41 0C 1A F8\r"
        assertEquals(1726.0, PidDecoder.decode(formatted, 0x0C)!!, 0.001)
        val can = "7E8 04 41 0C 1A F8 00 00 00"
        assertEquals(1726.0, PidDecoder.decode(can, 0x0C)!!, 0.001)
        // Two ECUs answered: matching ECU for 0x0C must be selected rather than mixing headers.
        val multiEcu = "7E8 03 41 0D 32 00 00 00 00\n7E9 04 41 0C 1A F8 00 00 00"
        assertEquals(50.0, PidDecoder.decode(multiEcu, 0x0D)!!, 0.001)
        assertEquals(1726.0, PidDecoder.decode(multiEcu, 0x0C)!!, 0.001)
        val t0 = 100L
        val m = PidDecoder.toMeasurement(0x0C, "7E8 04 41 0C 1A F8 00 00 00", t0)!!
        assertEquals(Reliability.WORKING, m.reliability)
        assertEquals(1726.0, m.value!!, 0.001)
    }

    @Test fun mode02FreezeFrameParsesFormattedResponse() {
        val m = PidDecoder.toFreezeFrameMeasurement(0x0C, "0: 42 0C 00 1A F8", 5L)
        assertNotNull(m)
        assertEquals(1726.0, m!!.value!!, 0.001)
    }

    @Test fun dtcCatalogueDescribesKnownAndNeverGuessesUnknownCodes() {
        val known = DtcCatalog.describe("p0300", "Pending")
        assertTrue(known.known)
        assertEquals("Pending", known.status)
        assertEquals("P0300", known.code)
        val unknown = DtcCatalog.describe("P1A2B")
        assertFalse(unknown.known)
        assertEquals("UNKNOWN", unknown.severity)
        assertTrue(unknown.description.contains("not available"))
        assertTrue(DtcCatalog.isCritical("P0217"))
        assertTrue(DtcCatalog.knownCount() > 100)
    }

    @Test fun catalogExcludesUnsupportedPid0x5F() {
        assertNull(PidCatalog.get(0x5F))
        assertNotNull(PidCatalog.get(0x5E))
        assertTrue(PidCatalog.all.isNotEmpty())
        assertTrue(PidCatalog.all.map { it.pid }.toSet().size == PidCatalog.all.size)
    }
}
