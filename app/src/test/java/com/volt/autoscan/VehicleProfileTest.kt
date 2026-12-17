package com.volt.autoscan

import com.volt.autoscan.fuel.FuelBlend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VehicleProfileTest {
    @Test fun defaultSettingsUseTheI20PbProfileValues() {
        val profile = VehicleProfiles.HyundaiI20PB2011
        val settings = AppSettings()
        assertEquals("2011 Hyundai i20 PB 1.2 Kappa MPI", settings.vehicleName)
        assertEquals(profile.displayName, settings.vehicleName)
        assertEquals(profile.defaultDisplacementCc, settings.displacementCc, 0.0)
        assertEquals(profile.defaultCylinders, settings.cylinders)
        assertEquals(profile.defaultFuelBlend, settings.fuelBlend)
        assertEquals(profile.defaultVolumetricEfficiency, settings.volumetricEfficiency, 0.0)
        assertEquals(profile.defaultCalibrationFactor, settings.calibrationFactor, 0.0)
        assertEquals(1197.0, settings.displacementCc, 0.0)
        assertEquals(4, settings.cylinders)
        assertEquals(FuelBlend.E10, settings.fuelBlend)
    }

    @Test fun factoryFactsAreSeparatedFromTunableAssumptions() {
        val profile = VehicleProfiles.HyundaiI20PB2011
        assertTrue(profile.facts.any { it.label.contains("Displacement") && it.value == "1197 cc" })
        assertTrue(profile.facts.any { it.label.contains("Cylinders") && it.value == "4" })
        assertTrue(profile.facts.any { it.value.contains("Kappa") && it.value.contains("MPI") })
        assertTrue(profile.facts.any { it.value.contains("2011") && it.value.contains("i20") })
        // Every assumption must state that it is an estimate/default and remain editable.
        assertTrue(profile.assumptions.size >= 4)
        assertTrue(profile.assumptions.any { it.label.contains("fuel blend") })
        assertTrue(profile.assumptions.any { it.label.contains("Volumetric efficiency") })
        assertTrue(profile.assumptions.all { it.note.isNotBlank() })
        assertTrue(profile.assumptions.none { it.note.contains("factory measurement", ignoreCase = true) })
        // Assumptions are not duplicated as facts.
        val factLabels = profile.facts.map { it.label.lowercase() }.toSet()
        assertFalse(factLabels.contains("volumetric efficiency"))
        assertFalse(factLabels.contains("calibration factor"))
    }

    @Test fun profileProducesBoundedFuelAssumptionsButDoesNotLockUserChoices() {
        val profile = VehicleProfiles.default
        val defaults = profile.fuelAssumptions()
        assertEquals(1197.0, defaults.displacementCc, 0.0)
        assertEquals(4, defaults.cylinders)
        assertEquals(FuelBlend.E10, defaults.fuelBlend)
        assertEquals(0.82, defaults.volumetricEfficiency, 0.0)
        assertEquals(14.1, defaults.stoichAfr, 1e-9)
        var tuned = profile.fuelAssumptions(fuelBlend = FuelBlend.E0, volumetricEfficiency = 0.85)
        assertEquals(FuelBlend.E0, tuned.fuelBlend)
        assertEquals(0.85, tuned.volumetricEfficiency, 0.0)
        assertEquals(14.7, tuned.stoichAfr, 1e-9)
    }
}
