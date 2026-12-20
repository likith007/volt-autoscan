package com.volt.autoscan

import com.volt.autoscan.data.VehicleEntity
import com.volt.autoscan.fuel.FuelBlend
import com.volt.autoscan.obd.AdapterTarget
import com.volt.autoscan.obd.TransportKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VehicleSettingsTest {

    @Test fun applyToSettingsCopiesVehicleFieldsAndPreservesGlobalAndAdapterFields() {
        val base = AppSettings(
            themeMode = ThemeMode.DAY,
            railSide = RailSide.LEFT,
            lastAdapterAddress = "AA:BB:CC:DD:EE:FF",
            lastAdapterName = "Adapter",
            autoReconnect = true,
            lastTransportKind = TransportKind.WIFI_TCP,
            lastWifiHost = "192.168.0.10",
            lastWifiPort = 35000,
        )
        val vehicle = VehicleEntity(
            id = 4, name = "  Weekend car  ", profileId = "custom",
            displacementCc = 1998.0, cylinders = 4, fuelBlend = "E20", fuelKind = "DIESEL",
            brand = "Tata", model = "Nexon", modelYear = 2022,
            catalogueVehicleId = "tata-nexon-2022-diesel-1497", catalogueSource = "VOLT bundled catalogue v1",
            catalogueProvenance = "THIRD_PARTY", isCustom = false,
            displacementSource = "CATALOGUE", catalogueDisplacementCc = 1497.0,
            volumetricEfficiency = 0.91, calibrationFactor = 1.07,
            fuelPricePerLitre = 103.5, currencySymbol = " $ ", gaugeMaxLph = 44.0,
            coolantWarnC = 105.0, coolantCriticalC = 120.0,
            voltageLowV = 11.5, voltageHighV = 15.1, rpmHigh = 6800.0,
            createdAtMs = 10, updatedAtMs = 20,
        )
        val applied = vehicle.applyToSettings(base)
        assertEquals("Weekend car", applied.vehicleName)
        assertEquals(1998.0, applied.displacementCc, 0.0)
        assertEquals(4, applied.cylinders)
        assertEquals(FuelBlend.E20, applied.fuelBlend)
        assertEquals(VehicleFuelKind.DIESEL, applied.fuelKind)
        assertEquals("Tata", applied.brand)
        assertEquals("Nexon", applied.model)
        assertEquals(2022, applied.modelYear)
        assertEquals("tata-nexon-2022-diesel-1497", applied.catalogueVehicleId)
        assertEquals("THIRD_PARTY", applied.catalogueProvenance)
        assertFalse(applied.isCustomVehicle)
        assertEquals("CATALOGUE", applied.displacementSource)
        assertEquals(1497.0, applied.catalogueDisplacementCc, 0.0)
        assertEquals(0.91, applied.volumetricEfficiency, 0.0)
        assertEquals(1.07, applied.calibrationFactor, 0.0)
        assertEquals(103.5, applied.fuelPricePerLitre, 0.0)
        assertEquals("$", applied.currencySymbol)
        assertEquals(44.0, applied.gaugeMaxLph, 0.0)
        assertEquals(105.0, applied.coolantWarnC, 0.0)
        assertEquals(120.0, applied.coolantCriticalC, 0.0)
        assertEquals(11.5, applied.voltageLowV, 0.0)
        assertEquals(15.1, applied.voltageHighV, 0.0)
        assertEquals(6800.0, applied.rpmHigh, 0.0)
        // Global display and adapter target state must not be touched by a vehicle sync.
        assertEquals(ThemeMode.DAY, applied.themeMode)
        assertEquals(RailSide.LEFT, applied.railSide)
        assertEquals(base.lastAdapterAddress, applied.lastAdapterAddress)
        assertEquals(base.lastAdapterName, applied.lastAdapterName)
        assertTrue(applied.autoReconnect)
        assertEquals(TransportKind.WIFI_TCP, applied.lastTransportKind)
        assertEquals("192.168.0.10", applied.lastWifiHost)
        assertEquals(35000, applied.lastWifiPort)
    }

    @Test fun applyToSettingsRepairsBlankNameCurrencyAndUnknownBlend() {
        val vehicle = VehicleEntity(
            name = "   ", fuelBlend = "E85", currencySymbol = "     ",
            displacementCc = 1197.0, cylinders = 4,
        )
        val applied = vehicle.applyToSettings(AppSettings(themeMode = ThemeMode.STEALTH))
        assertEquals(AppSettings.DEFAULT_VEHICLE_NAME, applied.vehicleName)
        assertEquals("₹", applied.currencySymbol)
        assertEquals(FuelBlend.E10, applied.fuelBlend)
        assertEquals(ThemeMode.STEALTH, applied.themeMode)
    }

    @Test fun applyToVehicleCopiesVehicleFieldsAndPreservesRowIdentityAndTimestamps() {
        val settings = AppSettings(
            vehicleName = "  City hatch  ", displacementCc = 998.0, cylinders = 3,
            fuelBlend = FuelBlend.E0, fuelKind = VehicleFuelKind.CNG,
            brand = "Maruti", model = "Swift", modelYear = 2019,
            catalogueVehicleId = "maruti-swift-2019-cng-1197", catalogueSource = "VOLT bundled catalogue v1",
            catalogueProvenance = "VERIFIED", isCustomVehicle = false,
            displacementSource = "USER_ENTERED", catalogueDisplacementCc = 1200.0,
            volumetricEfficiency = 0.77, calibrationFactor = 0.95,
            fuelPricePerLitre = 0.0, currencySymbol = " € ",
            gaugeMaxLph = 25.0, coolantWarnC = 96.0, coolantCriticalC = 112.0,
            voltageLowV = 12.0, voltageHighV = 15.0, rpmHigh = 6200.0,
            themeMode = ThemeMode.DAY, railSide = RailSide.LEFT,
        )
        val base = VehicleEntity(
            id = 12, name = "Old", profileId = "keep-profile",
            createdAtMs = 100, updatedAtMs = 200,
        )
        val updated = settings.applyToVehicle(base)
        assertEquals(12L, updated.id)
        assertEquals("keep-profile", updated.profileId)
        assertEquals(100L, updated.createdAtMs)
        assertEquals(200L, updated.updatedAtMs)
        assertEquals("City hatch", updated.name)
        assertEquals(998.0, updated.displacementCc, 0.0)
        assertEquals(3, updated.cylinders)
        assertEquals("E0", updated.fuelBlend)
        assertEquals("CNG", updated.fuelKind)
        assertEquals("Maruti", updated.brand)
        assertEquals("Swift", updated.model)
        assertEquals(2019, updated.modelYear)
        assertEquals("maruti-swift-2019-cng-1197", updated.catalogueVehicleId)
        assertEquals("VERIFIED", updated.catalogueProvenance)
        assertFalse(updated.isCustom)
        assertEquals("USER_ENTERED", updated.displacementSource)
        assertEquals(1200.0, updated.catalogueDisplacementCc, 0.0)
        assertEquals(0.77, updated.volumetricEfficiency, 0.0)
        assertEquals(0.95, updated.calibrationFactor, 0.0)
        assertEquals(0.0, updated.fuelPricePerLitre, 0.0)
        assertEquals("€", updated.currencySymbol)
        assertEquals(25.0, updated.gaugeMaxLph, 0.0)
        assertEquals(96.0, updated.coolantWarnC, 0.0)
        assertEquals(112.0, updated.coolantCriticalC, 0.0)
        assertEquals(12.0, updated.voltageLowV, 0.0)
        assertEquals(15.0, updated.voltageHighV, 0.0)
        assertEquals(6200.0, updated.rpmHigh, 0.0)

        val blank = AppSettings(vehicleName = " ", currencySymbol = "  €€€€€€ ").applyToVehicle(base)
        assertEquals(AppSettings.DEFAULT_VEHICLE_NAME, blank.name)
        assertEquals("€€€€", blank.currencySymbol)
        assertFalse(blank.name.isBlank())
    }

    @Test fun applyToSettingsKeepsManualIdentityWithoutLegacyI20Fallback() {
        val manual = VehicleEntity(
            id = 9, name = "Weekend car", profileId = "custom",
            brand = "", model = "", modelYear = 0,
            catalogueVehicleId = "", catalogueProvenance = "USER_ENTERED",
            displacementCc = 1497.0, cylinders = 4, fuelKind = "PETROL",
        ).applyToSettings(AppSettings())
        assertEquals("", manual.brand)
        assertEquals("", manual.model)
        assertEquals(0, manual.modelYear)
        assertEquals("USER_ENTERED", manual.catalogueProvenance)

        val preCatalogue = VehicleEntity(
            id = 10, name = "Old hatch", brand = "  Maruti  ", model = "  Swift  ",
            modelYear = 2016, catalogueVehicleId = "",
        ).applyToSettings(AppSettings())
        assertEquals("Maruti", preCatalogue.brand)
        assertEquals("Swift", preCatalogue.model)
        assertEquals(2016, preCatalogue.modelYear)
    }
}
