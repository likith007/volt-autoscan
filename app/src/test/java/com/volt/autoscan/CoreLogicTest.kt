package com.volt.autoscan

import com.volt.autoscan.obd.PidDecoder
import com.volt.autoscan.fuel.FuelCalculator
import com.volt.autoscan.obd.Provenance
import org.junit.Assert.*
import org.junit.Test

class CoreLogicTest {
    @Test fun decodesRpm() {
        assertEquals(1722.0, PidDecoder.decode("41 0C 1A E8", 0x0C)!!, 0.001)
    }
    @Test fun decodesSpeed() {
        assertEquals(80.0, PidDecoder.decode("41 0D 50", 0x0D)!!, 0.001)
    }
    @Test fun decodesCoolant() {
        assertEquals(90.0, PidDecoder.decode("41 05 82", 0x05)!!, 0.001)
    }
    @Test fun missingPidIsNull() {
        assertNull(PidDecoder.decode("NO DATA", 0x0C))
    }
    @Test fun mafCalculationHasCalculatedProvenance() {
        val result = FuelCalculator.fromMaf(10.0, 14.7)
        assertEquals(Provenance.CALCULATED, result.provenance)
        assertTrue(result.litresPerHour!! > 0.0)
    }
    @Test fun mapCalculationIsExplicitlyEstimated() {
        val result = FuelCalculator.fromMap(95.0, 25.0, 2000.0, 1.197, 0.82, 14.7)
        assertEquals(Provenance.ESTIMATED, result.provenance)
        assertTrue(result.litresPerHour!! > 0.0)
    }
    @Test fun invalidMapInputsAreUnavailable() {
        assertEquals(Provenance.UNAVAILABLE, FuelCalculator.fromMap(null, 20.0, 1500.0, 1.197, 0.82, 14.7).provenance)
    }
}
