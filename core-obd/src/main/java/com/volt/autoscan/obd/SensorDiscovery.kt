package com.volt.autoscan.obd

import java.util.Locale

data class SensorRecord(
    val pid: Int,
    val name: String,
    val unit: String,
    val status: Reliability,
    val advertised: Boolean,
    val lastValue: Double? = null,
    val lastDisplay: String? = null,
    val lastTimestampMs: Long? = null,
    val raw: String? = null,
    val successCount: Int = 0,
    val failureCount: Int = 0,
    val lastError: String? = null,
    val detail: String? = null,
    val priority: SensorPriority = SensorPriority.EVENT,
    val consecutiveFailures: Int = 0,
)

object SensorInventory {
    private val rangeMarkers = setOf(0x00, 0x20, 0x40, 0x60, 0x80, 0xA0, 0xC0, 0xE0)

    fun initialNotTested(): List<SensorRecord> = PidCatalog.all.map { def ->
        SensorRecord(
            pid = def.pid, name = def.name, unit = def.unit, status = Reliability.NOT_TESTED,
            advertised = false, detail = "Not tested yet", priority = def.priority,
        )
    }

    fun withMeasurement(record: SensorRecord, m: Measurement): SensorRecord = record.copy(
        status = if (m.reliability == Reliability.WORKING) Reliability.WORKING else Reliability.UNRELIABLE,
        lastValue = if (m.reliability == Reliability.WORKING) m.value else record.lastValue,
        lastDisplay = if (m.reliability == Reliability.WORKING) {
            val def = PidCatalog.get(m.pid)
            if (def != null) PidDecoder.formatValue(def, PidDecoder.bytes(m.raw, 1, m.pid).orEmpty(), m.value ?: 0.0) else null
        } else record.lastDisplay,
        lastTimestampMs = m.timestampMs,
        raw = m.raw,
        successCount = if (m.reliability == Reliability.WORKING) record.successCount + 1 else record.successCount,
        failureCount = if (m.reliability == Reliability.WORKING) record.failureCount else record.failureCount + 1,
        lastError = if (m.reliability == Reliability.WORKING) null else (m.detail ?: "Invalid response"),
        consecutiveFailures = if (m.reliability == Reliability.WORKING) 0 else record.consecutiveFailures + 1,
    )

    fun replace(list: List<SensorRecord>, updated: SensorRecord): List<SensorRecord> {
        if (list.none { it.pid == updated.pid }) return list + updated
        return list.map { if (it.pid == updated.pid) updated else it }
    }

    val isRangeMarker: (Int) -> Boolean = { it in rangeMarkers }
}

data class DiscoveryResult(
    val advertisedPids: Set<Int>,
    val sensors: List<SensorRecord>,
    val bitmapsQueried: List<Int>,
    val bitmapWarnings: List<String>,
) {
    val workingCount: Int get() = sensors.count { it.status == Reliability.WORKING }
    val advertisedSensorCount: Int get() = sensors.count { it.advertised }
}

/**
 * Discovers advertised Mode 01 PIDs through the chained 0100/0120/.../01A0 bitmaps, then
 * validates every advertised standard PID with a live request. Bitmap presence alone is
 * never treated as proof that a sensor works.
 */
class SensorDiscovery(
    private val client: Elm327Client,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val validationTimeoutMs: Long = 2200,
) {
    suspend fun discover(initialHintBitmap: String? = null, onProgress: (String) -> Unit = {}): DiscoveryResult {
        val advertised = LinkedHashSet<Int>()
        val queried = mutableListOf<Int>()
        val warnings = mutableListOf<String>()
        var base = 0x00
        var response: String? = initialHintBitmap
        var useHint = initialHintBitmap != null
        while (base <= 0xA0) {
            val cmd = String.format(Locale.US, "01%02X", base)
            val raw: String
            if (useHint && base == 0x00 && response != null) {
                raw = response
                useHint = false
            } else {
                onProgress(String.format(Locale.US, "Reading PID bitmap 01%02X", base))
                val outcome = client.execute(cmd, timeoutMs = 4000, retries = 1, adaptive = false)
                if (outcome.status != ElmStatus.OK) {
                    warnings.add("$cmd failed: ${outcome.status}")
                    if (base == 0x00) return DiscoveryResult(emptySet(), initialInventory(warnings), queried, warnings)
                    break
                }
                queried.add(base)
                raw = outcome.raw
            }
            val bytes = PidDecoder.bytes(raw, 1, base)
            if (bytes == null || bytes.size < 4) {
                warnings.add("$cmd returned an incomplete bitmap")
                if (base == 0x00) return DiscoveryResult(emptySet(), initialInventory(warnings), queried, warnings)
                break
            }
            val pids = PidDecoder.supportedPids(raw, base)
            advertised.addAll(pids)
            val nextBase = base + 0x20
            if (nextBase in pids) base = nextBase else break
        }

        val sensors = ArrayList<SensorRecord>()
        val advertisedSensors = advertised.filterNot { SensorInventory.isRangeMarker(it) }.sorted()
        for (def in PidCatalog.all) {
            val isAdvertised = def.pid in advertised
            if (!isAdvertised) {
                sensors.add(
                    SensorRecord(
                        pid = def.pid, name = def.name, unit = def.unit, status = Reliability.UNSUPPORTED,
                        advertised = false, detail = "Not advertised in the ECU PID bitmaps", priority = def.priority,
                    )
                )
            }
        }
        for (pid in advertisedSensors) {
            val def = PidCatalog.get(pid)
            if (def == null) {
                sensors.add(
                    SensorRecord(
                        pid = pid, name = "Unverified PID 0x${pid.toString(16).uppercase(Locale.US).padStart(2, '0')}",
                        unit = "", status = Reliability.MANUFACTURER_SPECIFIC, advertised = true,
                        detail = "Advertised in bitmap; not decoded because no verified standard definition exists locally",
                        priority = SensorPriority.EVENT,
                    )
                )
                continue
            }
            onProgress("Validating ${def.shortName} (01${String.format(Locale.US, "%02X", pid)})")
            val query = client.queryPid(pid, timeoutMs = validationTimeoutMs, retries = 0)
            val m = query.measurement
            val now = clock()
            when {
                m != null && m.reliability == Reliability.WORKING -> sensors.add(
                    SensorRecord(
                        pid = pid, name = def.name, unit = def.unit, status = Reliability.WORKING,
                        advertised = true, lastValue = m.value, lastDisplay = m.formatted(def.decimals),
                        lastTimestampMs = now, raw = m.raw, successCount = 1, priority = def.priority,
                        detail = "Live response validated",
                    )
                )
                m != null -> sensors.add(
                    SensorRecord(
                        pid = pid, name = def.name, unit = def.unit, status = Reliability.UNRELIABLE,
                        advertised = true, lastTimestampMs = now, raw = m.raw, failureCount = 1,
                        lastError = m.detail ?: "Out-of-range or malformed data", priority = def.priority,
                        detail = "Bitmap advertised this PID, but the live value was invalid",
                    )
                )
                else -> sensors.add(
                    SensorRecord(
                        pid = pid, name = def.name, unit = def.unit, status = Reliability.UNRELIABLE,
                        advertised = true, failureCount = 1, lastError = query.outcome.status.name,
                        priority = def.priority,
                        detail = "Bitmap advertised this PID, but live validation returned ${query.outcome.status}",
                    )
                )
            }
        }
        sensors.sortWith(compareBy<SensorRecord> { statusOrder(it.status) }.thenBy { priorityOrder(it.priority) }.thenBy { it.pid })
        return DiscoveryResult(advertised, sensors, queried, warnings)
    }

    private fun initialInventory(warnings: List<String>): List<SensorRecord> =
        PidCatalog.all.map { def ->
            SensorRecord(
                pid = def.pid, name = def.name, unit = def.unit, status = Reliability.NOT_TESTED,
                advertised = false, lastError = warnings.lastOrNull(), detail = "Discovery did not complete",
                priority = def.priority,
            )
        }

    companion object {
        fun statusOrder(s: Reliability): Int = when (s) {
            Reliability.WORKING -> 0
            Reliability.UNRELIABLE -> 1
            Reliability.NOT_TESTED -> 2
            Reliability.MANUFACTURER_SPECIFIC -> 3
            Reliability.UNSUPPORTED -> 4
        }

        fun priorityOrder(p: SensorPriority): Int = when (p) {
            SensorPriority.FAST -> 0
            SensorPriority.MEDIUM -> 1
            SensorPriority.SLOW -> 2
            SensorPriority.EVENT -> 3
        }
    }
}
