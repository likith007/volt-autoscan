package com.volt.autoscan.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VehicleProtocolTest {

    @Test fun passengerObdProtocolsAreDetectedAndMarkedImplementedWithoutHardwareClaims() {
        val expected = mapOf(
            "1" to "SAE J1850 PWM",
            "2" to "SAE J1850 VPW",
            "3" to "ISO 9141-2",
            "4" to "ISO 14230-4 KWP2000",
            "5" to "ISO 14230-4 KWP2000",
            "6" to "ISO 15765-4 CAN",
            "7" to "ISO 15765-4 CAN",
            "8" to "ISO 15765-4 CAN",
            "9" to "ISO 15765-4 CAN",
        )
        for ((code, standard) in expected) {
            val p = VehicleProtocol.fromElmCode(code, ecuResponding = true)
            assertEquals(code, p.code)
            assertEquals(standard, p.standard)
            assertEquals(ProtocolImplementation.DETECTED_IMPLEMENTED, p.implementation)
            assertTrue(p.detected)
            assertTrue(p.implemented)
            assertTrue(p.ecuResponding)
            assertTrue(p.verifiedByEcuResponse)
            assertFalse("hardwareTested must never be fabricated", p.hardwareTested)
            assertTrue(p.notes.contains("Not verified on a physical vehicle", ignoreCase = true))
            assertEquals("Detected · generic OBD-II implemented", p.implementationLabel)
        }
    }

    @Test fun ecuVerificationRequiresImplementedProtocolAndEcuResponse() {
        val noEcu = VehicleProtocol.fromElmCode("6", ecuResponding = false)
        assertTrue(noEcu.implemented)
        assertTrue(noEcu.detected)
        assertFalse(noEcu.ecuResponding)
        assertFalse(noEcu.verifiedByEcuResponse)

        val whitespace = VehicleProtocol.fromElmCode(" 3 ", ecuResponding = true)
        assertEquals("3", whitespace.code)
        assertEquals("ISO 9141-2", whitespace.standard)
        assertTrue(whitespace.verifiedByEcuResponse)
    }

    @Test fun nonObdDetectedProtocolsAreNotImplementedOrVerified() {
        for (code in listOf("A", "B", "C")) {
            val p = VehicleProtocol.fromElmCode(code, ecuResponding = true)
            assertTrue(p.detected)
            assertFalse(p.implemented)
            assertFalse(p.verifiedByEcuResponse)
            assertEquals(ProtocolImplementation.DETECTED_UNSUPPORTED, p.implementation)
            assertEquals("Detected · not implemented", p.implementationLabel)
            assertTrue(p.name.isNotBlank())
            assertTrue(p.notes.contains("not supported", ignoreCase = true))
            assertFalse(p.hardwareTested)
        }
        assertEquals("SAE J1939", VehicleProtocol.fromElmCode("A", true).standard)
        assertEquals("User CAN", VehicleProtocol.fromElmCode("B", true).standard)
    }

    @Test fun unknownMissingAndUnrecognisedCodesAreDistinguished() {
        val missing = VehicleProtocol.fromElmCode(null, ecuResponding = true)
        assertFalse(missing.detected)
        assertFalse(missing.implemented)
        assertFalse(missing.verifiedByEcuResponse)
        assertEquals(ProtocolImplementation.UNKNOWN, missing.implementation)
        assertEquals("Unknown / not reported", missing.implementationLabel)
        assertTrue(missing.ecuResponding)
        assertTrue(missing.code == null)
        assertTrue(missing.notes.contains("ATDPN"))

        val blank = VehicleProtocol.fromElmCode("   ", ecuResponding = false)
        assertFalse(blank.detected)
        assertEquals(ProtocolImplementation.UNKNOWN, blank.implementation)

        val unknown = VehicleProtocol.fromElmCode("Z", ecuResponding = true)
        assertTrue(unknown.detected)
        assertFalse(unknown.implemented)
        assertFalse(unknown.verifiedByEcuResponse)
        assertEquals(ProtocolImplementation.UNKNOWN, unknown.implementation)
        assertEquals("Unknown ELM protocol code Z", unknown.name)
        assertEquals("Unknown", unknown.standard)
        assertTrue(unknown.notes.contains("not a recognised"))
        assertFalse(unknown.hardwareTested)
    }

    @Test fun descriptionsMatchCanonicalProtocolNames() {
        assertEquals("ISO 9141-2 (5 baud init, 10.4 kbit/s)", Elm327Client.protocolDescription("3"))
        assertEquals("SAE J1850 PWM (41.6 kbit/s)", Elm327Client.protocolDescription("1"))
        assertEquals("SAE J1850 VPW (10.4 kbit/s)", Elm327Client.protocolDescription("2"))
        assertTrue(Elm327Client.protocolDescription("4").contains("ISO 14230-4"))
        assertTrue(Elm327Client.protocolDescription("9").contains("250"))
        assertEquals("Unknown ELM protocol code q", Elm327Client.protocolDescription("q"))
    }
}
