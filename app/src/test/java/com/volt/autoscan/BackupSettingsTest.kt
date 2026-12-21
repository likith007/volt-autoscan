package com.volt.autoscan

import com.volt.autoscan.fuel.FuelBlend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupSettingsTest {

    @Test fun toMapContainsOnlyDocumentedSettingsKeys() {
        val map = BackupSettings.toMap(AppSettings())
        assertEquals(
            setOf(
                "vehicle_name", "displacement_cc", "cylinders", "fuel_blend", "volumetric_efficiency",
                "calibration_factor", "fuel_price_per_litre", "currency_symbol", "theme", "accent_choice",
                "rail_side", "gauge_max_lph", "alert_coolant_warn_c", "alert_coolant_critical_c",
                "alert_voltage_low_v", "alert_voltage_high_v", "alert_rpm_high",
                "dashboard_style", "demo_mode", "alert_chime", "alert_muted", "tank_capacity_l",
                "economy_scale_max_km_per_l",
            ),
            map.keys,
        )
        assertEquals("NIGHT", map["theme"])
        assertEquals("GOLD", map["accent_choice"])
        assertEquals("RIGHT", map["rail_side"])
        assertEquals("E10", map["fuel_blend"])
    }

    @Test fun applyMapIgnoresMalformedOutOfRangeAndUnknownValues() {
        val base = AppSettings()
        val applied = BackupSettings.applyMap(
            base,
            mapOf(
                "vehicle_name" to "   ",
                "displacement_cc" to "not-a-number",
                "cylinders" to "99",
                "fuel_blend" to "E85",
                "volumetric_efficiency" to "NaN",
                "calibration_factor" to "Infinity",
                "fuel_price_per_litre" to "-5",
                "currency_symbol" to "   ",
                "theme" to "NEON",
                "rail_side" to "MIDDLE",
                "gauge_max_lph" to "1000",
                "alert_coolant_warn_c" to "10",
                "alert_coolant_critical_c" to "999",
                "alert_voltage_low_v" to "0",
                "alert_voltage_high_v" to "100",
                "alert_rpm_high" to "10",
                "unknown_key" to "anything",
            ),
        )
        assertEquals(base, applied)
    }

    @Test fun applyMapRewritesContradictoryThresholdsIntoValidOrderedPairs() {
        val coolantRepaired = BackupSettings.applyMap(
            AppSettings(),
            mapOf("alert_coolant_warn_c" to "120.0", "alert_coolant_critical_c" to "90.0"),
        )
        assertEquals(120.0, coolantRepaired.coolantWarnC, 0.0)
        assertEquals(125.0, coolantRepaired.coolantCriticalC, 0.0)
        assertTrue(coolantRepaired.coolantCriticalC > coolantRepaired.coolantWarnC)

        val maxWarnCoolant = BackupSettings.applyMap(
            AppSettings(),
            mapOf("alert_coolant_warn_c" to "130.0", "alert_coolant_critical_c" to "70.0"),
        )
        assertEquals(130.0, maxWarnCoolant.coolantWarnC, 0.0)
        assertEquals(135.0, maxWarnCoolant.coolantCriticalC, 0.0)

        val voltageRepaired = BackupSettings.applyMap(
            AppSettings(),
            mapOf("alert_voltage_low_v" to "14.0", "alert_voltage_high_v" to "13.0"),
        )
        assertEquals(14.0, voltageRepaired.voltageLowV, 0.0)
        assertEquals(15.0, voltageRepaired.voltageHighV, 0.0)
        assertTrue(voltageRepaired.voltageHighV > voltageRepaired.voltageLowV)

        // Extreme valid but contradictory pair at the upper bound must still end up ordered.
        val extreme = BackupSettings.applyMap(
            AppSettings(),
            mapOf("alert_voltage_low_v" to "20.0", "alert_voltage_high_v" to "5.0"),
        )
        assertTrue(extreme.voltageLowV in 5.0..20.0)
        assertTrue(extreme.voltageHighV in 5.0..20.0)
        assertTrue(extreme.voltageHighV > extreme.voltageLowV)
    }

    @Test fun applyMapAcceptsEveryValidWhitelistedField() {
        val applied = BackupSettings.applyMap(
            AppSettings(),
            mapOf(
                "vehicle_name" to "  My car  ",
                "displacement_cc" to "1598",
                "cylinders" to "4",
                "fuel_blend" to "E20",
                "volumetric_efficiency" to "0.88",
                "calibration_factor" to "1.05",
                "fuel_price_per_litre" to "102.5",
                "currency_symbol" to " ₹ ",
                "theme" to "DAY",
                "rail_side" to "LEFT",
                "gauge_max_lph" to "35.5",
                "alert_coolant_warn_c" to "98",
                "alert_coolant_critical_c" to "112",
                "alert_voltage_low_v" to "11.8",
                "alert_voltage_high_v" to "15.0",
                "alert_rpm_high" to "6000",
            ),
        )
        assertEquals("My car", applied.vehicleName)
        assertEquals(1598.0, applied.displacementCc, 0.0)
        assertEquals(4, applied.cylinders)
        assertEquals(FuelBlend.E20, applied.fuelBlend)
        assertEquals(0.88, applied.volumetricEfficiency, 0.0)
        assertEquals(1.05, applied.calibrationFactor, 0.0)
        assertEquals(102.5, applied.fuelPricePerLitre, 0.0)
        assertEquals("₹", applied.currencySymbol)
        assertEquals(ThemeMode.DAY, applied.themeMode)
        assertEquals(RailSide.LEFT, applied.railSide)
        assertEquals(35.5, applied.gaugeMaxLph, 0.0)
        assertEquals(98.0, applied.coolantWarnC, 0.0)
        assertEquals(112.0, applied.coolantCriticalC, 0.0)
        assertEquals(11.8, applied.voltageLowV, 0.0)
        assertEquals(15.0, applied.voltageHighV, 0.0)
        assertEquals(6000.0, applied.rpmHigh, 0.0)
    }
}
