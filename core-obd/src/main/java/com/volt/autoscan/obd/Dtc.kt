package com.volt.autoscan.obd

/**
 * Curated local database of verified generic SAE powertrain codes. It is intentionally not
 * exhaustive: any code not present here is displayed raw with "description unknown" instead
 * of inventing a meaning. Manufacturer-specific codes are never guessed.
 */
object DtcCatalog {
    private data class Entry(val description: String, val category: String, val severity: String)

    private val entries: Map<String, Entry> = buildMap {
        fun add(code: String, description: String, category: String, severity: String = "WARNING") {
            put(code, Entry(description, category, severity))
        }
        // Ignition, timing and misfire
        add("P0010", "Intake Camshaft Position Actuator Circuit (Bank 1)", "Engine / Ignition")
        add("P0011", "Intake Camshaft Position Timing Over-Advanced or System Performance (Bank 1)", "Engine / Ignition")
        add("P0012", "Intake Camshaft Position Timing Over-Retarded (Bank 1)", "Engine / Ignition")
        add("P0013", "Exhaust Camshaft Position Actuator Circuit (Bank 1)", "Engine / Ignition")
        add("P0014", "Exhaust Camshaft Position Timing Over-Advanced or System Performance (Bank 1)", "Engine / Ignition")
        add("P0015", "Exhaust Camshaft Position Timing Over-Retarded (Bank 1)", "Engine / Ignition")
        add("P0016", "Crankshaft Position / Camshaft Position Correlation (Bank 1 Sensor A)", "Engine / Ignition")
        add("P0017", "Crankshaft Position / Camshaft Position Correlation (Bank 1 Sensor B)", "Engine / Ignition")
        add("P0300", "Random / Multiple Cylinder Misfire Detected", "Engine / Ignition", "CRITICAL")
        for (cyl in 1..8) {
            add("P030$cyl", "Cylinder $cyl Misfire Detected", "Engine / Ignition", "WARNING")
        }
        add("P0320", "Ignition / Distributor Engine Speed Input Circuit Malfunction", "Engine / Ignition")
        add("P0325", "Knock Sensor 1 Circuit Malfunction (Bank 1 or Single Sensor)", "Engine / Ignition")
        add("P0335", "Crankshaft Position Sensor A Circuit Malfunction", "Engine / Ignition", "CRITICAL")
        add("P0336", "Crankshaft Position Sensor A Circuit Range / Performance", "Engine / Ignition")
        add("P0340", "Camshaft Position Sensor Circuit Malfunction", "Engine / Ignition")
        add("P0341", "Camshaft Position Sensor Circuit Range / Performance", "Engine / Ignition")
        add("P0350", "Ignition Coil Primary / Secondary Circuit Malfunction", "Engine / Ignition")
        add("P0351", "Ignition Coil A Primary / Secondary Circuit Malfunction", "Engine / Ignition")
        add("P0352", "Ignition Coil B Primary / Secondary Circuit Malfunction", "Engine / Ignition")
        add("P0353", "Ignition Coil C Primary / Secondary Circuit Malfunction", "Engine / Ignition")
        add("P0354", "Ignition Coil D Primary / Secondary Circuit Malfunction", "Engine / Ignition")
        add("P0219", "Engine Overspeed Condition", "Engine / Ignition")
        // Air metering and fuel delivery
        add("P0100", "Mass or Volume Air Flow Circuit Malfunction", "Fuel & Air")
        add("P0101", "Mass or Volume Air Flow Circuit Range / Performance Problem", "Fuel & Air")
        add("P0102", "Mass or Volume Air Flow Circuit Low Input", "Fuel & Air")
        add("P0103", "Mass or Volume Air Flow Circuit High Input", "Fuel & Air")
        add("P0105", "Manifold Absolute Pressure / Barometric Pressure Circuit Malfunction", "Fuel & Air")
        add("P0106", "Manifold Absolute Pressure / Barometric Pressure Circuit Range / Performance Problem", "Fuel & Air")
        add("P0107", "Manifold Absolute Pressure / Barometric Pressure Circuit Low Input", "Fuel & Air")
        add("P0108", "Manifold Absolute Pressure / Barometric Pressure Circuit High Input", "Fuel & Air")
        add("P0110", "Intake Air Temperature Circuit Malfunction", "Fuel & Air")
        add("P0111", "Intake Air Temperature Circuit Range / Performance Problem", "Fuel & Air")
        add("P0112", "Intake Air Temperature Circuit Low Input", "Fuel & Air")
        add("P0113", "Intake Air Temperature Circuit High Input", "Fuel & Air")
        add("P0171", "System Too Lean (Bank 1)", "Fuel & Air")
        add("P0172", "System Too Rich (Bank 1)", "Fuel & Air")
        add("P0174", "System Too Lean (Bank 2)", "Fuel & Air")
        add("P0175", "System Too Rich (Bank 2)", "Fuel & Air")
        add("P0200", "Injector Circuit Malfunction", "Fuel & Air")
        add("P0201", "Injector Circuit Malfunction — Cylinder 1", "Fuel & Air")
        add("P0202", "Injector Circuit Malfunction — Cylinder 2", "Fuel & Air")
        add("P0203", "Injector Circuit Malfunction — Cylinder 3", "Fuel & Air")
        add("P0204", "Injector Circuit Malfunction — Cylinder 4", "Fuel & Air")
        add("P0230", "Fuel Pump Primary Circuit Malfunction", "Fuel & Air")
        add("P0234", "Turbocharger / Supercharger Overboost Condition", "Fuel & Air", "CRITICAL")
        add("P0505", "Idle Control System Malfunction", "Fuel & Air")
        add("P0506", "Idle Control System RPM Lower Than Expected", "Fuel & Air")
        add("P0507", "Idle Control System RPM Higher Than Expected", "Fuel & Air")
        // Cooling
        add("P0115", "Engine Coolant Temperature Circuit Malfunction", "Cooling")
        add("P0116", "Engine Coolant Temperature Circuit Range / Performance Problem", "Cooling")
        add("P0117", "Engine Coolant Temperature Circuit Low Input", "Cooling")
        add("P0118", "Engine Coolant Temperature Circuit High Input", "Cooling")
        add("P0119", "Engine Coolant Temperature Circuit Intermittent", "Cooling")
        add("P0125", "Insufficient Coolant Temperature for Closed Loop Fuel Control", "Cooling")
        add("P0128", "Coolant Thermostat (Coolant Temperature Below Thermostat Regulating Temperature)", "Cooling")
        add("P0217", "Engine Over Temperature Condition", "Cooling", "CRITICAL")
        add("P0218", "Transmission Fluid Over Temperature Condition", "Cooling")
        add("P2181", "Cooling System Performance", "Cooling")
        // Throttle and pedal
        add("P0120", "Throttle / Pedal Position Sensor / Switch A Circuit Malfunction", "Fuel & Air")
        add("P0121", "Throttle / Pedal Position Sensor / Switch A Circuit Range / Performance Problem", "Fuel & Air")
        add("P0122", "Throttle / Pedal Position Sensor / Switch A Circuit Low Input", "Fuel & Air")
        add("P0123", "Throttle / Pedal Position Sensor / Switch A Circuit High Input", "Fuel & Air")
        add("P0220", "Throttle / Pedal Position Sensor / Switch B Circuit Malfunction", "Fuel & Air")
        add("P0221", "Throttle / Pedal Position Sensor / Switch B Circuit Range / Performance Problem", "Fuel & Air")
        add("P0222", "Throttle / Pedal Position Sensor / Switch B Circuit Low Input", "Fuel & Air")
        add("P0223", "Throttle / Pedal Position Sensor / Switch B Circuit High Input", "Fuel & Air")
        add("P2100", "Throttle Actuator Control Motor Circuit / Open", "Fuel & Air", "CRITICAL")
        add("P2101", "Throttle Actuator Control Motor Circuit Range / Performance", "Fuel & Air", "CRITICAL")
        add("P2110", "Throttle Actuator Control System — Forced Limited RPM", "Fuel & Air", "CRITICAL")
        add("P2111", "Throttle Actuator Control System — Stuck Open", "Fuel & Air", "CRITICAL")
        add("P2112", "Throttle Actuator Control System — Stuck Closed", "Fuel & Air", "CRITICAL")
        add("P2119", "Throttle Actuator Control Throttle Body Range / Performance", "Fuel & Air")
        add("P2120", "Throttle / Pedal Position Sensor / Switch D Circuit Malfunction", "Fuel & Air")
        add("P2121", "Throttle / Pedal Position Sensor / Switch D Circuit Range / Performance", "Fuel & Air")
        add("P2122", "Throttle / Pedal Position Sensor / Switch D Circuit Low Input", "Fuel & Air")
        add("P2123", "Throttle / Pedal Position Sensor / Switch D Circuit High Input", "Fuel & Air")
        add("P2135", "Throttle / Pedal Position Sensor / Switch A / B Voltage Correlation", "Fuel & Air")
        add("P2138", "Throttle / Pedal Position Sensor / Switch D / E Voltage Correlation", "Fuel & Air")
        // Oxygen sensors, catalyst and EVAP
        add("P0030", "HO2S Heater Control Circuit (Bank 1 Sensor 1)", "Emissions")
        add("P0031", "HO2S Heater Control Circuit Low (Bank 1 Sensor 1)", "Emissions")
        add("P0032", "HO2S Heater Control Circuit High (Bank 1 Sensor 1)", "Emissions")
        add("P0036", "HO2S Heater Control Circuit (Bank 1 Sensor 2)", "Emissions")
        add("P0037", "HO2S Heater Control Circuit Low (Bank 1 Sensor 2)", "Emissions")
        add("P0038", "HO2S Heater Control Circuit High (Bank 1 Sensor 2)", "Emissions")
        add("P0130", "O2 Sensor Circuit Malfunction (Bank 1 Sensor 1)", "Emissions")
        add("P0131", "O2 Sensor Circuit Low Voltage (Bank 1 Sensor 1)", "Emissions")
        add("P0132", "O2 Sensor Circuit High Voltage (Bank 1 Sensor 1)", "Emissions")
        add("P0133", "O2 Sensor Circuit Slow Response (Bank 1 Sensor 1)", "Emissions")
        add("P0134", "O2 Sensor Circuit No Activity Detected (Bank 1 Sensor 1)", "Emissions")
        add("P0135", "O2 Sensor Heater Circuit Malfunction (Bank 1 Sensor 1)", "Emissions")
        add("P0136", "O2 Sensor Circuit Malfunction (Bank 1 Sensor 2)", "Emissions")
        add("P0137", "O2 Sensor Circuit Low Voltage (Bank 1 Sensor 2)", "Emissions")
        add("P0138", "O2 Sensor Circuit High Voltage (Bank 1 Sensor 2)", "Emissions")
        add("P0139", "O2 Sensor Circuit Slow Response (Bank 1 Sensor 2)", "Emissions")
        add("P0140", "O2 Sensor Circuit No Activity Detected (Bank 1 Sensor 2)", "Emissions")
        add("P0141", "O2 Sensor Heater Circuit Malfunction (Bank 1 Sensor 2)", "Emissions")
        add("P0400", "Exhaust Gas Recirculation Flow Malfunction", "Emissions")
        add("P0401", "Exhaust Gas Recirculation Flow Insufficient Detected", "Emissions")
        add("P0402", "Exhaust Gas Recirculation Flow Excessive Detected", "Emissions")
        add("P0403", "Exhaust Gas Recirculation Circuit Malfunction", "Emissions")
        add("P0404", "Exhaust Gas Recirculation Circuit Range / Performance Problem", "Emissions")
        add("P0420", "Catalyst System Efficiency Below Threshold (Bank 1)", "Emissions")
        add("P0430", "Catalyst System Efficiency Below Threshold (Bank 2)", "Emissions")
        add("P0440", "Evaporative Emission Control System Malfunction", "Emissions")
        add("P0441", "Evaporative Emission Control System Incorrect Purge Flow", "Emissions")
        add("P0442", "Evaporative Emission Control System Leak Detected (Small Leak)", "Emissions")
        add("P0443", "Evaporative Emission Control System Purge Control Valve Circuit Malfunction", "Emissions")
        add("P0446", "Evaporative Emission Control System Vent Control Circuit Malfunction", "Emissions")
        add("P0455", "Evaporative Emission Control System Leak Detected (Large Leak)", "Emissions")
        add("P0456", "Evaporative Emission Control System Leak Detected (Very Small Leak)", "Emissions")
        // Speed, idle, electrical and ECU
        add("P0500", "Vehicle Speed Sensor Malfunction", "Engine / Ignition")
        add("P0501", "Vehicle Speed Sensor Range / Performance", "Engine / Ignition")
        add("P0560", "System Voltage Malfunction", "Charging / Electrical")
        add("P0562", "System Voltage Low", "Charging / Electrical")
        add("P0563", "System Voltage High", "Charging / Electrical")
        add("P0600", "Serial Communication Link Malfunction", "Charging / Electrical")
        add("P0601", "Internal Control Module Memory Check Sum Error", "Engine / Ignition")
        add("P0602", "Control Module Programming Error", "Engine / Ignition")
        add("P0603", "Internal Control Module Keep Alive Memory (KAM) Error", "Charging / Electrical")
        add("P0604", "Internal Control Module Random Access Memory (RAM) Error", "Engine / Ignition")
        add("P0605", "Internal Control Module Read Only Memory (ROM) Error", "Engine / Ignition")
        add("P0606", "PCM / ECM Processor Fault", "Engine / Ignition", "CRITICAL")
        add("P0620", "Generator Control Circuit Malfunction", "Charging / Electrical")
        add("P0621", "Generator Lamp \"L\" Control Circuit Malfunction", "Charging / Electrical")
        add("P0622", "Generator Field \"F\" Control Circuit Malfunction", "Charging / Electrical")
        // Transmission
        add("P0700", "Transmission Control System Malfunction (MIL Request)", "Transmission")
        add("P0705", "Transmission Range Sensor Circuit Malfunction (PRNDL Input)", "Transmission")
        add("P0715", "Input / Turbine Speed Sensor Circuit Malfunction", "Transmission")
        add("P0720", "Output Speed Sensor Circuit Malfunction", "Transmission")
        add("P0730", "Incorrect Gear Ratio", "Transmission")
        add("P0740", "Torque Converter Clutch Circuit Malfunction", "Transmission")
        add("P0741", "Torque Converter Clutch Circuit Performance or Stuck Off", "Transmission")
        add("P0742", "Torque Converter Clutch Circuit Stuck On", "Transmission")
        add("P0750", "Shift Solenoid A Malfunction", "Transmission")
        add("P0755", "Shift Solenoid B Malfunction", "Transmission")
        add("P0760", "Shift Solenoid C Malfunction", "Transmission")
        add("P0765", "Shift Solenoid D Malfunction", "Transmission")
        add("P0770", "Shift Solenoid E Malfunction", "Transmission")
        // Network codes
        add("U0001", "High Speed CAN Communication Bus", "Network")
        add("U0073", "Control Module Communication Bus \"A\" Off", "Network")
        add("U0100", "Lost Communication With ECM / PCM \"A\"", "Network", "CRITICAL")
        add("U0101", "Lost Communication With Transmission Control Module", "Network")
        add("U0121", "Lost Communication With Anti-Lock Brake System (ABS) Control Module", "Network")
        add("U0140", "Lost Communication With Body Control Module", "Network")
        add("U0155", "Lost Communication With Instrument Panel Cluster (IPC) Control Module", "Network")
    }

    fun describe(rawCode: String, status: String = "Stored"): DiagnosticCode {
        val code = normalize(rawCode)
        val entry = entries[code]
        if (entry == null) {
            return DiagnosticCode(
                code = code,
                description = "Description not available in local verified database",
                category = "Unknown",
                severity = "UNKNOWN",
                status = status,
                known = false,
                likelyCauses = "This code is not in the verified local catalogue (many manufacturer-specific codes are not). No fault meaning is guessed.",
                nextChecks = "Record the raw code and consult manufacturer service information before replacing parts.",
                urgency = DtcUrgency.UNKNOWN,
                plainLanguage = "The app does not know this code's meaning. It is not guessed; record it and check manufacturer service information.",
            )
        }
        val (causes, checks) = guidance(entry.category, entry.severity)
        val urgency = urgencyFor(entry.category, entry.severity)
        return DiagnosticCode(
            code = code, description = entry.description, category = entry.category,
            severity = entry.severity, status = status, known = true,
            likelyCauses = causes, nextChecks = checks,
            urgency = urgency,
            plainLanguage = plainLanguage(entry.description, urgency),
        )
    }

    fun urgencyFor(category: String, severity: String): DtcUrgency = when {
        severity == "CRITICAL" -> DtcUrgency.IMMEDIATE
        category == "Emissions" -> DtcUrgency.MONITOR
        category in setOf("Cooling", "Engine / Ignition", "Charging / Electrical", "Transmission", "Network") -> DtcUrgency.SOON
        category == "Fuel & Air" -> DtcUrgency.SOON
        else -> DtcUrgency.UNKNOWN
    }

    private fun plainLanguage(description: String, urgency: DtcUrgency): String = when (urgency) {
        DtcUrgency.IMMEDIATE -> "Safety first: $description. Stop in a safe place if the engine is overheating, misfiring hard or warning lights are red, then get professional diagnosis."
        DtcUrgency.SOON -> "The ECU reports: $description. It is safe to drive gently to a workshop, but arrange diagnosis soon."
        DtcUrgency.MONITOR -> "The ECU reports: $description. This is usually an emissions or efficiency issue; diagnose at the next convenient service."
        DtcUrgency.UNKNOWN -> "The ECU reports: $description. Follow manufacturer service information."
    }

    fun normalize(rawCode: String): String {
        val cleaned = rawCode.trim().uppercase()
        return if (cleaned.matches(Regex("[PCBU][0-9A-F]{4}"))) cleaned else cleaned
    }

    fun isCritical(code: String): Boolean = entries[normalize(code)]?.severity == "CRITICAL"

    fun knownCount(): Int = entries.size

    private fun guidance(category: String, severity: String): Pair<String, String> = when (category) {
        "Cooling" -> "Cooling system fault, low coolant, thermostat, water pump, radiator fan or temperature sensor circuit." to
            "Stop safely if temperature is high or the engine is overheating. Check coolant level when cold, inspect for leaks, then test thermostat, fan operation and sensor circuit."
        "Charging / Electrical" -> "Battery, alternator/generator, belt, wiring, earth connection or voltage supply." to
            "Check battery terminals and charge voltage at idle. Have the charging system and battery load tested before replacing parts."
        "Fuel & Air" -> "Air metering, vacuum leak, fuel pressure, injector, throttle body or related wiring." to
            "Check for intake leaks and wiring connector issues. Compare live fuel trims, MAF/MAP and throttle readings against manufacturer specifications."
        "Engine / Ignition" -> "Ignition, sensor circuit, mechanical timing, misfire or control module fault." to
            "Avoid heavy load if misfire or oil pressure is suspected. Check freeze-frame data, wiring and manufacturer tests for this code."
        "Emissions" -> "Oxygen sensor, catalyst, EGR, EVAP or related circuit fault (often emissions-related rather than an immediate breakdown)." to
            "Record freeze-frame data, inspect hoses and wiring, and follow the manufacturer diagnostic procedure before replacing sensors or catalysts."
        "Transmission" -> "Transmission sensor, solenoid, wiring, fluid level or internal transmission fault." to
            "Check transmission fluid level/condition where serviceable and avoid harsh driving. Have a transmission specialist inspect if symptoms persist."
        "Network" -> "Communication bus wiring or a control module that stopped reporting on the vehicle network." to
            "Check for multiple warning lights and recent battery/wiring work. Diagnose with a network-capable scan tool; this app cannot pinpoint the module."
        else -> "No specific component pattern is assigned to this category." to "Follow the manufacturer diagnostic procedure for this code."
    }.let { (c, ch) ->
        if (severity == "CRITICAL") "$c A critical code requires prompt professional diagnosis." to "Reduce load and seek safe diagnosis promptly. $ch"
        else c to ch
    }
}
