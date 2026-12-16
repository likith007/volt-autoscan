package com.volt.autoscan.obd

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * Adaptive polling scheduler. Fast sensors (RPM, speed, MAF, MAP, fuel rate) run most often,
 * medium sensors less often and slow sensors least often. A PID that fails is backed off and
 * probed only occasionally, so it can never stall the rest of the link.
 */
class MonitorEngine(
    private val queryPid: suspend (Int) -> PidQuery,
    private val heartbeat: suspend () -> Unit = {},
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val fastIntervalMs: Long = 180,
    private val mediumIntervalMs: Long = 900,
    private val slowIntervalMs: Long = 5000,
    private val unreliableProbeIntervalMs: Long = 30_000,
    private val linkLossAfterMs: Long = 12_000,
    private val failureThreshold: Int = 2,
) {
    suspend fun run(
        initial: List<SensorRecord>,
        onSensor: (SensorRecord) -> Unit,
        onMeasurement: (Measurement) -> Unit,
    ) {
        val records = LinkedHashMap<Int, SensorRecord>()
        val nextDue = HashMap<Int, Long>()
        for (s in initial) {
            if (!s.advertised) continue
            if (!PidCatalog.contains(s.pid)) continue
            if (s.priority == SensorPriority.EVENT) continue
            if (s.status != Reliability.WORKING && s.status != Reliability.UNRELIABLE) continue
            records[s.pid] = s
            nextDue[s.pid] = clock() + if (s.status == Reliability.UNRELIABLE) unreliableProbeIntervalMs else intervalFor(s.priority)
        }
        if (records.isEmpty()) {
            // No decodable advertised sensors: maintain a lightweight heartbeat so the link is still watched.
            while (currentCoroutineContext().isActive) {
                heartbeat()
                delay(3000)
            }
            return
        }
        var failuresSinceSuccess = 0
        var lastSuccessAt = clock()
        while (currentCoroutineContext().isActive) {
            val now = clock()
            val pid = records.values
                .filter { (nextDue[it.pid] ?: Long.MAX_VALUE) <= now }
                .minByOrNull { nextDue[it.pid] ?: Long.MAX_VALUE }
                ?.pid
            if (pid == null) {
                val soonest = records.keys.minOfOrNull { nextDue[it] ?: Long.MAX_VALUE } ?: (now + 1000)
                delay((soonest - now).coerceIn(5, 500))
                continue
            }
            val record = records.getValue(pid)
            val query = queryPid(pid)
            val nowAfter = clock()
            val m = query.measurement
            if (m != null && m.reliability == Reliability.WORKING) {
                val updated = SensorInventory.withMeasurement(record, m).copy(priority = PidCatalog.priority(pid))
                records[pid] = updated
                nextDue[pid] = nowAfter + intervalFor(updated.priority)
                failuresSinceSuccess = 0
                lastSuccessAt = nowAfter
                onSensor(updated)
                onMeasurement(m)
            } else {
                val error = when {
                    m != null -> m.detail ?: "Invalid physical value"
                    query.outcome.status == ElmStatus.OK -> "Malformed response"
                    else -> query.outcome.status.name
                }
                val failures = record.consecutiveFailures + 1
                val updated = record.copy(
                    status = if (failures >= failureThreshold) Reliability.UNRELIABLE else record.status,
                    failureCount = record.failureCount + 1,
                    lastError = error,
                    consecutiveFailures = failures,
                )
                records[pid] = updated
                nextDue[pid] = nowAfter + if (failures >= failureThreshold) unreliableProbeIntervalMs
                else (intervalFor(updated.priority) * 2).coerceAtMost(unreliableProbeIntervalMs)
                onSensor(updated)
                failuresSinceSuccess++
                if (failuresSinceSuccess >= 2 && nowAfter - lastSuccessAt > linkLossAfterMs) {
                    throw ObdException(
                        ObdError(ObdErrorType.TIMEOUT, "ECU stopped responding during live monitoring")
                    )
                }
            }
        }
    }

    private fun intervalFor(priority: SensorPriority): Long = when (priority) {
        SensorPriority.FAST -> fastIntervalMs
        SensorPriority.MEDIUM -> mediumIntervalMs
        SensorPriority.SLOW -> slowIntervalMs
        SensorPriority.EVENT -> slowIntervalMs
    }
}
