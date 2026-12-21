package com.volt.autoscan.telemetry

import com.volt.autoscan.data.DtcRecordEntity
import com.volt.autoscan.fuel.Confidence
import com.volt.autoscan.fuel.DriveLock
import com.volt.autoscan.fuel.DriveLockState
import com.volt.autoscan.fuel.FaultSeverity
import com.volt.autoscan.fuel.FuelInputs
import com.volt.autoscan.fuel.FuelProvenance
import com.volt.autoscan.fuel.FuelResult
import com.volt.autoscan.fuel.HealthArea
import com.volt.autoscan.fuel.HealthAssessment
import com.volt.autoscan.fuel.HealthCalculator
import com.volt.autoscan.fuel.HealthDtc
import com.volt.autoscan.fuel.HealthInputs
import com.volt.autoscan.fuel.LoopStatus
import com.volt.autoscan.obd.DiagnosticCode
import com.volt.autoscan.obd.DtcScanResult
import com.volt.autoscan.obd.Measurement
import com.volt.autoscan.obd.PidCatalog
import com.volt.autoscan.obd.Reliability
import com.volt.autoscan.obd.SensorPriority
import com.volt.autoscan.obd.SensorRecord
import java.util.Locale

/** Range validation shared by the settings UI and backup import. */
object SettingsValidator {
    fun validDisplacement(v: Double) = v.isFinite() && v in 50.0..10_000.0
    fun validCylinders(v: Int) = v in 1..16
    fun validVe(v: Double) = v.isFinite() && v in 0.40..1.20
    fun validCalibration(v: Double) = v.isFinite() && v in 0.80..1.20
    fun validTankCapacity(v: Double) = v.isFinite() && v in 20.0..150.0
    fun validPrice(v: Double) = v.isFinite() && v in 0.0..1000.0
    fun validGaugeMax(v: Double) = v.isFinite() && v in 5.0..100.0
    fun validEconomyScale(v: Double) = v.isFinite() && v in 10.0..100.0
    fun validCoolantWarn(v: Double) = v.isFinite() && v in 60.0..130.0
    fun validCoolantCritical(v: Double) = v.isFinite() && v in 70.0..150.0
    fun validVoltage(v: Double) = v.isFinite() && v in 5.0..20.0
    fun validRpmHigh(v: Double) = v.isFinite() && v in 1000.0..12000.0
}

data class UsableTelemetry(
    val nowMs: Long,
    val values: Map<Int, Double>,
    val timestamps: Map<Int, Long>,
    /** Sensors that were reported but are unreliable or stale — never silently treated as valid. */
    val staleKeys: Set<String>,
) {
    fun value(key: Int): Double? = values[key]
}

/**
 * Converts OBD measurements into validated telemetry for fuel, drive-lock, health and alerts.
 * A reading is usable only when it is WORKING, finite, and fresher than its polling priority allows.
 * Missing sensors stay missing (never zero) so no fuel or health number is fabricated.
 */
object TelemetryMapper {
    const val PID_RPM = 0x0C
    const val PID_SPEED = 0x0D
    const val PID_COOLANT = 0x05
    const val PID_MAF = 0x10
    const val PID_MAP = 0x0B
    const val PID_IAT = 0x0F
    const val PID_FUEL_RATE = 0x5E
    const val PID_LAMBDA = 0x24
    const val PID_STFT = 0x06
    const val PID_LTFT = 0x07
    const val PID_LOAD = 0x04
    const val PID_THROTTLE = 0x11
    const val PID_REL_THROTTLE = 0x45
    const val PID_VOLTAGE = 0x42
    const val PID_RUNTIME = 0x1F
    const val PID_FUEL_SYSTEM = 0x03
    const val PID_FUEL_LEVEL = 0x2F
    const val PID_OIL_TEMP = 0x5C

    private val staleKeyByPid = mapOf(
        PID_FUEL_RATE to "fuel_rate", PID_MAF to "maf", PID_MAP to "map", PID_IAT to "iat",
        PID_LAMBDA to "lambda", PID_COOLANT to "coolant", PID_STFT to "stft", PID_LTFT to "ltft",
        PID_RPM to "rpm", PID_SPEED to "speed", PID_LOAD to "load", PID_THROTTLE to "absolute_throttle",
        PID_REL_THROTTLE to "relative_throttle", PID_RUNTIME to "runtime", PID_FUEL_SYSTEM to "fuel_system",
        PID_VOLTAGE to "voltage",
    )

    fun maxAgeMs(pid: Int): Long = when (PidCatalog.priority(pid)) {
        SensorPriority.FAST -> 2_500L
        SensorPriority.MEDIUM -> 6_000L
        SensorPriority.SLOW -> 15_000L
        SensorPriority.EVENT -> 15_000L
    }

    fun isFresh(m: Measurement, nowMs: Long): Boolean {
        if (m.reliability != Reliability.WORKING) return false
        val v = m.value ?: return false
        if (!v.isFinite()) return false
        val age = nowMs - m.timestampMs
        return age in 0..maxAgeMs(m.pid)
    }

    fun usable(measurements: Map<Int, Measurement>, nowMs: Long): UsableTelemetry {
        val values = LinkedHashMap<Int, Double>()
        val timestamps = LinkedHashMap<Int, Long>()
        val stale = LinkedHashSet<String>()
        for ((pid, m) in measurements) {
            if (isFresh(m, nowMs)) {
                values[pid] = m.value!!
                timestamps[pid] = m.timestampMs
            } else {
                staleKeyByPid[pid]?.let { stale.add(it) }
            }
        }
        return UsableTelemetry(nowMs = nowMs, values = values, timestamps = timestamps, staleKeys = stale)
    }

    fun loopStatus(fuelSystemStatus: Double?): LoopStatus = when (fuelSystemStatus) {
        2.0 -> LoopStatus.CLOSED_LOOP
        1.0, 4.0, 8.0 -> LoopStatus.OPEN_LOOP
        else -> LoopStatus.UNKNOWN
    }

    fun toFuelInputs(u: UsableTelemetry): FuelInputs = FuelInputs(
        rpm = u.value(PID_RPM),
        speedKph = u.value(PID_SPEED),
        mafGps = u.value(PID_MAF),
        mapKpa = u.value(PID_MAP),
        intakeTempC = u.value(PID_IAT),
        fuelRateLph = u.value(PID_FUEL_RATE),
        measuredLambda = u.value(PID_LAMBDA),
        coolantC = u.value(PID_COOLANT),
        stftPercent = u.value(PID_STFT),
        ltftPercent = u.value(PID_LTFT),
        engineLoadPercent = u.value(PID_LOAD),
        absoluteThrottlePercent = u.value(PID_THROTTLE),
        relativeThrottlePercent = u.value(PID_REL_THROTTLE),
        engineRuntimeSec = u.value(PID_RUNTIME),
        loopStatus = loopStatus(u.value(PID_FUEL_SYSTEM)),
        staleSensorKeys = u.staleKeys,
    )

    const val SPEED_FRESH_FOR_LOCK_MS = 3_000L

    /** Safety gate for manual Mode 04 DTC clearing only. Never used for vehicle management. */
    fun driveLock(measurements: Map<Int, Measurement>, nowMs: Long): DriveLockState {
        val speed = measurements[PID_SPEED]
        val usable = speed != null && isFresh(speed, nowMs)
        return if (usable) {
            DriveLock.evaluate(
                speedKph = speed!!.value,
                speedTimestampMs = speed.timestampMs,
                nowMs = nowMs,
                staleAfterMs = SPEED_FRESH_FOR_LOCK_MS,
            )
        } else {
            DriveLock.evaluate(speedKph = null, speedTimestampMs = null, nowMs = nowMs)
        }
    }

    fun engineRunning(u: UsableTelemetry): Boolean? = u.value(PID_RPM)?.let { it > 400.0 }

    /** Formats an ISO-8601 UTC timestamp without pulling in Android classes. */
    fun utc(ms: Long): String {
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        fmt.timeZone = java.util.TimeZone.getTimeZone("UTC")
        return fmt.format(java.util.Date(ms)) + " UTC"
    }
}

object HealthMapper {
    fun severity(raw: String): FaultSeverity = when (raw.trim().uppercase(Locale.US)) {
        "CRITICAL" -> FaultSeverity.CRITICAL
        "HIGH" -> FaultSeverity.HIGH
        "MEDIUM", "WARNING" -> FaultSeverity.MEDIUM
        "LOW" -> FaultSeverity.LOW
        "INFO" -> FaultSeverity.INFO
        else -> FaultSeverity.UNKNOWN
    }

    fun area(category: String): HealthArea {
        val c = category.trim().lowercase(Locale.US)
        return when {
            c.startsWith("cooling") -> HealthArea.COOLING
            c.startsWith("charging") -> HealthArea.CHARGING
            c.startsWith("fuel") || c.startsWith("emissions") -> HealthArea.FUEL_SYSTEM
            c.startsWith("engine") -> HealthArea.ENGINE
            else -> HealthArea.UNCLASSIFIED
        }
    }

    fun toHealthDtc(record: DtcRecordEntity): HealthDtc = HealthDtc(
        code = record.code,
        title = record.description,
        severity = if (!record.known) FaultSeverity.UNKNOWN else severity(record.severity),
        area = if (!record.known) HealthArea.UNCLASSIFIED else area(record.category),
        known = record.known,
        status = record.status.uppercase(Locale.US),
    )

    fun compute(
        usable: UsableTelemetry,
        sensors: List<SensorRecord>,
        latestScanRecords: List<DtcRecordEntity>,
        dtcScanAvailable: Boolean,
        fuelAvailable: Boolean,
    ): HealthAssessment {
        val advertised = sensors.filter { it.advertised }.map { it.pid }.toSet()
        val inputs = HealthInputs(
            engineRunning = TelemetryMapper.engineRunning(usable),
            dtcs = latestScanRecords.map { toHealthDtc(it) },
            dtcScanAvailable = dtcScanAvailable,
            coolantC = usable.value(TelemetryMapper.PID_COOLANT),
            voltageV = usable.value(TelemetryMapper.PID_VOLTAGE),
            stftPercent = usable.value(TelemetryMapper.PID_STFT),
            ltftPercent = usable.value(TelemetryMapper.PID_LTFT),
            rpmAvailable = usable.values.containsKey(TelemetryMapper.PID_RPM),
            speedAvailable = usable.values.containsKey(TelemetryMapper.PID_SPEED),
            coolantSensorAdvertised = TelemetryMapper.PID_COOLANT in advertised,
            voltageSensorAdvertised = TelemetryMapper.PID_VOLTAGE in advertised,
            fuelDataAvailable = fuelAvailable,
            sensorsWorking = sensors.count { it.status == Reliability.WORKING },
            sensorsUnreliable = sensors.count { it.status == Reliability.UNRELIABLE },
            sensorsUnsupported = sensors.count { it.status == Reliability.UNSUPPORTED },
            sensorsNotTested = sensors.count { it.status == Reliability.NOT_TESTED },
        )
        return HealthCalculator.assess(inputs)
    }
}

data class ScanEntities(
    val storedCount: Int,
    val pendingCount: Int,
    val permanentCount: Int,
    val freezeFrameAvailable: Boolean,
    val warnings: String,
    val records: List<DtcRecordEntity>,
    val freezeFrameText: String?,
)

/** Maps a diagnostic scan result into persistable records; unknown codes keep their raw code. */
object DtcMapper {
    fun build(scan: DtcScanResult, timestampMs: Long): ScanEntities {
        val freezeText = scan.freezeFrame.entries.sortedBy { it.key }.joinToString("; ") { (pid, m) ->
            val def = PidCatalog.get(pid)
            val label = def?.shortName ?: "PID 0x${pid.toString(16).uppercase(Locale.US)}"
            val decimals = def?.decimals ?: 1
            val value = if (m.reliability == Reliability.WORKING) m.formatted(decimals) else "--"
            "$label $value${if (def?.unit.orEmpty().isNotBlank()) " ${def!!.unit}" else ""}"
        }.ifBlank { null }
        val records = ArrayList<DtcRecordEntity>()
        fun add(codes: List<String>, status: String) {
            for (raw in codes) {
                val normalized = com.volt.autoscan.obd.DtcCatalog.normalize(raw)
                if (normalized.isBlank()) continue
                val desc: DiagnosticCode = com.volt.autoscan.obd.DtcCatalog.describe(normalized, status)
                records.add(
                    DtcRecordEntity(
                        scanId = 0, timestampMs = timestampMs, code = desc.code, description = desc.description,
                        category = desc.category, severity = desc.severity, status = status, known = desc.known,
                        likelyCauses = desc.likelyCauses, nextChecks = desc.nextChecks, freezeFrame = freezeText,
                    )
                )
            }
        }
        add(scan.stored, "Stored")
        add(scan.pending, "Pending")
        add(scan.permanent, "Permanent")
        return ScanEntities(
            storedCount = scan.stored.size,
            pendingCount = scan.pending.size,
            permanentCount = scan.permanent.size,
            freezeFrameAvailable = scan.freezeFrameAvailable,
            warnings = scan.warnings.joinToString("\n"),
            records = records,
            freezeFrameText = freezeText,
        )
    }
}
