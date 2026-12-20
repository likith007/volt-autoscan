package com.volt.autoscan.ui

data class SparkPoint(val timestampMs: Long, val value: Double)

/**
 * Bounded rolling sample buffer for the 60-second sparklines. Samples are kept in timestamp order,
 * older than the window are pruned, duplicate timestamps replace the previous value (so a UI
 * re-render never doubles a sample) and out-of-order samples are ignored. Pure Kotlin so it can be
 * unit-tested without Android.
 */
class SparklineBuffer(
    val windowMs: Long = DEFAULT_WINDOW_MS,
    val maxSamples: Int = DEFAULT_MAX_SAMPLES,
) {
    private val points = ArrayDeque<SparkPoint>()

    val size: Int get() = points.size

    fun add(timestampMs: Long, value: Double) {
        if (timestampMs <= 0L || !value.isFinite()) return
        val last = points.lastOrNull()
        if (last != null && timestampMs < last.timestampMs) return
        if (last != null && timestampMs == last.timestampMs) {
            points.removeLast()
            points.addLast(SparkPoint(timestampMs, value))
        } else {
            points.addLast(SparkPoint(timestampMs, value))
        }
        prune(timestampMs)
        val cap = maxSamples.coerceAtLeast(2)
        while (points.size > cap) points.removeFirst()
    }

    fun prune(nowMs: Long) {
        while (points.isNotEmpty() && nowMs - points.first().timestampMs > windowMs) {
            points.removeFirst()
        }
    }

    fun snapshot(nowMs: Long): List<SparkPoint> {
        prune(nowMs)
        return points.toList()
    }

    fun clear() = points.clear()

    companion object {
        const val DEFAULT_WINDOW_MS = 60_000L
        const val DEFAULT_MAX_SAMPLES = 240
    }
}
