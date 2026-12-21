package com.volt.autoscan.telemetry

import com.volt.autoscan.obd.Measurement
import com.volt.autoscan.obd.PidCatalog
import com.volt.autoscan.obd.Reliability
import kotlin.math.sin

/**
 * Deterministic simulated telemetry for DEMO MODE. Values are clearly labelled DEMO and are never
 * written to Room, never mixed with live adapter readings and never presented as vehicle data.
 * The display values match the approved reference: avg 26.9 km/L, range 354 km, instant
 * "-- km/L", current trip 24.8 km, fuel consumed 0.8 L, RPM 812, coolant 87 °C, outside 28 °C.
 */
object DemoTelemetry {
    const val SOURCE = "DEMO"
    const val AVG_KM_PER_L = 26.9
    const val RANGE_KM = 354.0
    const val TRIP_DISTANCE_KM = 24.8
    const val FUEL_CONSUMED_L = 0.8
    const val RPM = 812.0
    const val COOLANT_C = 87.0
    const val OUTSIDE_C = 28.0
    const val FUEL_LEVEL_PERCENT = 70.0

    fun measurements(nowMs: Long): Map<Int, Measurement> {
        val t = nowMs / 1000.0
        // Curves breathe subtly so live rendering animates while rounded readouts stay on reference.
        val speed = (42.0 + 8.0 * sin(t / 5.0)).coerceIn(0.0, 70.0)
        val rpm = RPM + 0.35 * sin(t / 3.0)
        val load = 24.0 + 10.0 * (0.5 + 0.5 * sin(t / 4.0 + 0.6))
        val maf = 4.5 + 1.4 * (0.5 + 0.5 * sin(t / 4.0 + 0.2))
        val map = 38.0 + 10.0 * (0.5 + 0.5 * sin(t / 4.0 + 0.2))
        val intake = 30.0 + 2.0 * sin(t / 8.0)
        val coolant = COOLANT_C + 0.25 * sin(t / 30.0)
        val outside = OUTSIDE_C + 0.20 * sin(t / 25.0)
        val voltage = 14.1 + 0.18 * sin(t / 7.0)
        val fuelRate = 0.75 + 0.45 * (0.5 + 0.5 * sin(t / 4.0 + 0.2))
        val stft = 3.0 * sin(t / 6.0)
        val ltft = 1.6 + 0.6 * sin(t / 18.0)
        val values = listOf(
            0x0C to rpm,
            0x0D to speed,
            0x04 to load,
            0x10 to maf,
            0x0B to map,
            0x0F to intake,
            0x05 to coolant,
            0x42 to voltage,
            0x5E to fuelRate,
            0x06 to stft,
            0x07 to ltft,
            0x11 to (14.0 + 16.0 * (0.5 + 0.5 * sin(t / 4.0))),
            0x2F to FUEL_LEVEL_PERCENT,
            0x1F to (t % 1800.0),
            0x46 to outside,
        )
        return values.associate { (pid, value) ->
            val def = PidCatalog.get(pid)
            pid to Measurement(
                pid = pid,
                name = PidCatalog.name(pid),
                value = value,
                unit = def?.unit.orEmpty(),
                source = SOURCE,
                timestampMs = nowMs,
                reliability = Reliability.WORKING,
                raw = "DEMO",
                priority = PidCatalog.priority(pid),
            )
        }
    }
}
