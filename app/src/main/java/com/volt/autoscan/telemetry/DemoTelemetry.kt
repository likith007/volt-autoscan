package com.volt.autoscan.telemetry

import com.volt.autoscan.obd.Measurement
import com.volt.autoscan.obd.PidCatalog
import com.volt.autoscan.obd.Reliability
import kotlin.math.sin

/**
 * Deterministic simulated telemetry for DEMO MODE. Values are clearly labelled DEMO and are never
 * written to Room, never mixed with live adapter readings and never presented as vehicle data.
 */
object DemoTelemetry {
    const val SOURCE = "DEMO"

    fun measurements(nowMs: Long): Map<Int, Measurement> {
        val t = nowMs / 1000.0
        val speed = (36.0 + 22.0 * sin(t / 5.0)).coerceIn(0.0, 68.0)
        val rpm = if (speed < 1.0) 820.0 + 35.0 * sin(t / 2.0) else 1100.0 + 900.0 * (0.5 + 0.5 * sin(t / 4.0))
        val load = 22.0 + 24.0 * (0.5 + 0.5 * sin(t / 4.0 + 0.6))
        val maf = 4.0 + 18.0 * (0.5 + 0.5 * sin(t / 4.0 + 0.2))
        val map = 35.0 + 28.0 * (0.5 + 0.5 * sin(t / 4.0 + 0.2))
        val coolant = 86.0 + 3.0 * sin(t / 30.0)
        val voltage = 14.1 + 0.18 * sin(t / 7.0)
        val fuelRate = 0.75 + 3.1 * (0.5 + 0.5 * sin(t / 4.0 + 0.2))
        val stft = 4.0 * sin(t / 6.0)
        val ltft = 2.4 + 1.2 * sin(t / 18.0)
        val values = listOf(
            0x0C to rpm,
            0x0D to speed,
            0x04 to load,
            0x10 to maf,
            0x0B to map,
            0x0F to 32.0,
            0x05 to coolant,
            0x42 to voltage,
            0x5E to fuelRate,
            0x06 to stft,
            0x07 to ltft,
            0x11 to (14.0 + 16.0 * (0.5 + 0.5 * sin(t / 4.0))),
            0x2F to 64.0,
            0x1F to 400.0 + (t % 1800.0),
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
