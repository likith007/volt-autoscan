package com.volt.autoscan.obd

/**
 * Verified standard SAE J1979 / ISO 15031-5 Mode 01 PID catalogue.
 * Only PIDs whose scaling is defined by the public standard are decoded here.
 * Anything advertised by a bitmap but absent from this catalogue is reported as
 * MANUFACTURER_SPECIFIC / undecoded rather than guessed.
 */
object PidCatalog {
    private fun p(
        pid: Int, name: String, short: String, unit: String, description: String,
        priority: SensorPriority, decimals: Int, min: Double, max: Double, freeze: Boolean = true, supported: Boolean = true,
    ) = PidDefinition(pid, name, short, unit, description, priority, decimals, min, max, freeze, supported)

    private val defs: List<PidDefinition> = listOf(
        p(0x01, "Monitor status since DTCs cleared", "MIL status", "", "MIL state and number of confirmed emission-related DTCs.", SensorPriority.MEDIUM, 0, 0.0, 255.0),
        p(0x03, "Fuel system status", "Fuel system", "", "Open/closed-loop status reported by the ECU.", SensorPriority.MEDIUM, 0, 0.0, 255.0),
        p(0x04, "Calculated engine load", "Engine load", "%", "ECU calculated engine load.", SensorPriority.MEDIUM, 1, 0.0, 100.0),
        p(0x05, "Engine coolant temperature", "Coolant", "°C", "Engine coolant temperature.", SensorPriority.MEDIUM, 0, -40.0, 215.0),
        p(0x06, "Short-term fuel trim — bank 1", "STFT bank 1", "%", "Short-term fuel trim, bank 1.", SensorPriority.MEDIUM, 1, -100.0, 99.2),
        p(0x07, "Long-term fuel trim — bank 1", "LTFT bank 1", "%", "Long-term fuel trim, bank 1.", SensorPriority.MEDIUM, 1, -100.0, 99.2),
        p(0x08, "Short-term fuel trim — bank 2", "STFT bank 2", "%", "Short-term fuel trim, bank 2.", SensorPriority.SLOW, 1, -100.0, 99.2),
        p(0x09, "Long-term fuel trim — bank 2", "LTFT bank 2", "%", "Long-term fuel trim, bank 2.", SensorPriority.SLOW, 1, -100.0, 99.2),
        p(0x0A, "Fuel pressure", "Fuel pressure", "kPa", "Fuel pressure (gauge).", SensorPriority.SLOW, 0, 0.0, 765.0),
        p(0x0B, "Intake manifold absolute pressure", "MAP", "kPa", "Intake manifold absolute pressure.", SensorPriority.FAST, 0, 0.0, 255.0),
        p(0x0C, "Engine speed", "RPM", "rpm", "Engine revolutions per minute.", SensorPriority.FAST, 0, 0.0, 16383.75),
        p(0x0D, "Vehicle speed", "Speed", "km/h", "Vehicle speed from the ECU.", SensorPriority.FAST, 0, 0.0, 255.0),
        p(0x0E, "Timing advance", "Timing", "°", "Ignition timing advance relative to cylinder 1.", SensorPriority.MEDIUM, 1, -64.0, 63.5),
        p(0x0F, "Intake air temperature", "IAT", "°C", "Intake air temperature.", SensorPriority.MEDIUM, 0, -40.0, 215.0),
        p(0x10, "Mass air flow", "MAF", "g/s", "Mass air flow sensor reading.", SensorPriority.FAST, 2, 0.0, 655.35),
        p(0x11, "Throttle position", "Throttle", "%", "Throttle plate position.", SensorPriority.MEDIUM, 1, 0.0, 100.0),
        p(0x14, "O2 sensor 1 voltage (B1S1)", "O2 B1S1", "V", "Narrow-band oxygen sensor voltage.", SensorPriority.SLOW, 3, 0.0, 1.275),
        p(0x15, "O2 sensor 2 voltage (B1S2)", "O2 B1S2", "V", "Narrow-band oxygen sensor voltage.", SensorPriority.SLOW, 3, 0.0, 1.275),
        p(0x16, "O2 sensor 3 voltage (B1S3)", "O2 B1S3", "V", "Narrow-band oxygen sensor voltage.", SensorPriority.SLOW, 3, 0.0, 1.275),
        p(0x17, "O2 sensor 4 voltage (B1S4)", "O2 B1S4", "V", "Narrow-band oxygen sensor voltage.", SensorPriority.SLOW, 3, 0.0, 1.275),
        p(0x18, "O2 sensor 5 voltage (B2S1)", "O2 B2S1", "V", "Narrow-band oxygen sensor voltage.", SensorPriority.SLOW, 3, 0.0, 1.275),
        p(0x19, "O2 sensor 6 voltage (B2S2)", "O2 B2S2", "V", "Narrow-band oxygen sensor voltage.", SensorPriority.SLOW, 3, 0.0, 1.275),
        p(0x1A, "O2 sensor 7 voltage (B2S3)", "O2 B2S3", "V", "Narrow-band oxygen sensor voltage.", SensorPriority.SLOW, 3, 0.0, 1.275),
        p(0x1B, "O2 sensor 8 voltage (B2S4)", "O2 B2S4", "V", "Narrow-band oxygen sensor voltage.", SensorPriority.SLOW, 3, 0.0, 1.275),
        p(0x1F, "Engine run time", "Run time", "s", "Time since engine start.", SensorPriority.SLOW, 0, 0.0, 65535.0),
        p(0x21, "Distance travelled with MIL on", "MIL distance", "km", "Distance travelled while malfunction indicator lamp was on.", SensorPriority.SLOW, 0, 0.0, 65535.0),
        p(0x23, "Fuel rail gauge pressure", "Rail pressure", "kPa", "Fuel rail gauge pressure (diesel / direct injection).", SensorPriority.SLOW, 0, 0.0, 655350.0),
        p(0x24, "O2 sensor 1 lambda (B1S1)", "Lambda B1S1", "λ", "Wide-band oxygen sensor equivalence ratio (lambda).", SensorPriority.MEDIUM, 3, 0.0, 2.0),
        p(0x25, "O2 sensor 2 lambda (B1S2)", "Lambda B1S2", "λ", "Wide-band oxygen sensor equivalence ratio (lambda).", SensorPriority.SLOW, 3, 0.0, 2.0),
        p(0x26, "O2 sensor 3 lambda (B1S3)", "Lambda B1S3", "λ", "Wide-band oxygen sensor equivalence ratio (lambda).", SensorPriority.SLOW, 3, 0.0, 2.0),
        p(0x27, "O2 sensor 4 lambda (B1S4)", "Lambda B1S4", "λ", "Wide-band oxygen sensor equivalence ratio (lambda).", SensorPriority.SLOW, 3, 0.0, 2.0),
        p(0x28, "O2 sensor 5 lambda (B2S1)", "Lambda B2S1", "λ", "Wide-band oxygen sensor equivalence ratio (lambda).", SensorPriority.SLOW, 3, 0.0, 2.0),
        p(0x29, "O2 sensor 6 lambda (B2S2)", "Lambda B2S2", "λ", "Wide-band oxygen sensor equivalence ratio (lambda).", SensorPriority.SLOW, 3, 0.0, 2.0),
        p(0x2A, "O2 sensor 7 lambda (B2S3)", "Lambda B2S3", "λ", "Wide-band oxygen sensor equivalence ratio (lambda).", SensorPriority.SLOW, 3, 0.0, 2.0),
        p(0x2B, "O2 sensor 8 lambda (B2S4)", "Lambda B2S4", "λ", "Wide-band oxygen sensor equivalence ratio (lambda).", SensorPriority.SLOW, 3, 0.0, 2.0),
        p(0x2C, "Commanded EGR", "EGR", "%", "Commanded exhaust gas recirculation.", SensorPriority.SLOW, 1, 0.0, 100.0),
        p(0x2D, "EGR error", "EGR error", "%", "Exhaust gas recirculation error.", SensorPriority.SLOW, 1, -100.0, 99.2),
        p(0x2E, "Commanded evaporative purge", "EVAP purge", "%", "Commanded evaporative purge.", SensorPriority.SLOW, 1, 0.0, 100.0),
        p(0x2F, "Fuel tank level", "Fuel level", "%", "Fuel tank level input.", SensorPriority.SLOW, 1, 0.0, 100.0),
        p(0x30, "Warm-ups since codes cleared", "Warm-ups", "", "Number of warm-up cycles since codes were cleared.", SensorPriority.SLOW, 0, 0.0, 255.0),
        p(0x31, "Distance since codes cleared", "Distance cleared", "km", "Distance travelled since codes were cleared.", SensorPriority.SLOW, 0, 0.0, 65535.0),
        p(0x33, "Absolute barometric pressure", "Barometric", "kPa", "Absolute barometric pressure.", SensorPriority.SLOW, 0, 0.0, 255.0),
        p(0x3C, "Catalyst temperature B1S1", "Catalyst temp", "°C", "Catalyst temperature, bank 1 sensor 1.", SensorPriority.SLOW, 1, -40.0, 6513.5),
        p(0x42, "Control module voltage", "ECU voltage", "V", "Control module supply voltage.", SensorPriority.MEDIUM, 2, 0.0, 20.0),
        p(0x43, "Absolute load value", "Absolute load", "%", "Absolute load value.", SensorPriority.SLOW, 1, 0.0, 25700.0),
        p(0x44, "Commanded equivalence ratio", "Commanded λ", "λ", "Commanded equivalence ratio (lambda).", SensorPriority.MEDIUM, 3, 0.0, 2.0),
        p(0x45, "Relative throttle position", "Relative throttle", "%", "Relative throttle position.", SensorPriority.SLOW, 1, 0.0, 100.0),
        p(0x46, "Ambient air temperature", "Ambient temp", "°C", "Ambient air temperature.", SensorPriority.SLOW, 0, -40.0, 215.0),
        p(0x47, "Absolute throttle position B", "Throttle B", "%", "Absolute throttle position sensor B.", SensorPriority.SLOW, 1, 0.0, 100.0),
        p(0x49, "Accelerator pedal position D", "Pedal D", "%", "Accelerator pedal position D.", SensorPriority.SLOW, 1, 0.0, 100.0),
        p(0x4A, "Accelerator pedal position E", "Pedal E", "%", "Accelerator pedal position E.", SensorPriority.SLOW, 1, 0.0, 100.0),
        p(0x4C, "Commanded throttle actuator", "Throttle actuator", "%", "Commanded throttle actuator control.", SensorPriority.SLOW, 1, 0.0, 100.0),
        p(0x51, "Fuel type", "Fuel type", "", "Fuel type reported by the ECU.", SensorPriority.SLOW, 0, 0.0, 255.0, freeze = false),
        p(0x5C, "Engine oil temperature", "Oil temp", "°C", "Engine oil temperature.", SensorPriority.SLOW, 0, -40.0, 215.0),
        p(0x5E, "Engine fuel rate", "Fuel rate", "L/h", "Fuel rate reported by the ECU.", SensorPriority.FAST, 2, 0.0, 150.0),
        p(0x5F, "Emission requirements", "Emissions standard", "", "Emission requirements to which the vehicle is designed.", SensorPriority.EVENT, 0, 0.0, 255.0, freeze = false, supported = false),
    )

    val all: List<PidDefinition> = defs.filter { it.supported }
    private val byPid: Map<Int, PidDefinition> = all.associateBy { it.pid }

    fun get(pid: Int): PidDefinition? = byPid[pid]
    fun contains(pid: Int): Boolean = byPid.containsKey(pid)
    fun name(pid: Int): String = byPid[pid]?.name ?: "Unverified PID 0x${pid.toString(16).uppercase().padStart(2, '0')}"
    fun priority(pid: Int): SensorPriority = byPid[pid]?.priority ?: SensorPriority.EVENT

    /** Extra narrow-band O2 fuel trim (byte B) is exposed for information, not used for double correction. */
    fun o2TrimPercent(pid: Int, data: List<Int>): Double? {
        if (pid !in 0x14..0x1B) return null
        val b = data.getOrNull(1) ?: return null
        if (b == 0xFF) return null
        return (b - 128) * 100.0 / 128.0
    }

    fun postCatalystSensor(pid: Int): Boolean = pid in setOf(0x15, 0x17, 0x19, 0x1B)
}
