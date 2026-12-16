package com.volt.autoscan.fuel

/** Result of evaluating whether the vehicle is safely parked for editing or active diagnostics. */
data class DriveLockState(
    val locked: Boolean,
    val reason: String,
    val speedKph: Double? = null,
    val speedAgeMs: Long? = null,
) {
    val parked: Boolean get() = !locked

    /** Free-text entry (names, notes, numeric settings, refuelling amounts). */
    val allowsTextEntry: Boolean get() = !locked
    /** Changing fuel/vehicle/calibration settings that alter calculations. */
    val allowsSettingsEdits: Boolean get() = !locked
    /** Editing gauge configuration, limits, alerts and unit thresholds. */
    val allowsGaugeConfig: Boolean get() = !locked
    /** Manual DTC clear (also requires explicit confirmation in addition to parked status). */
    val allowsDtcClear: Boolean get() = !locked
    /** Live telemetry, passive alerts and simple display/mode switches stay available while moving. */
    val allowsLiveTelemetry: Boolean get() = true
    val allowsPassiveAlerts: Boolean get() = true
    val allowsSimpleModeSwitch: Boolean get() = true
}

/**
 * Safe-drive lockout. Text entry, refuelling/settings edits, DTC clearing and gauge configuration are
 * disabled whenever the vehicle is moving faster than 5 km/h OR when speed is unavailable, invalid or
 * stale. Unknown speed is never assumed to mean parked.
 */
object DriveLock {
    const val MAX_PARKED_SPEED_KPH = 5.0
    const val DEFAULT_STALE_AFTER_MS = 5_000L

    fun evaluate(
        speedKph: Double?,
        speedTimestampMs: Long?,
        nowMs: Long,
        staleAfterMs: Long = DEFAULT_STALE_AFTER_MS,
    ): DriveLockState {
        val limit = staleAfterMs.coerceAtLeast(1L)
        if (speedKph == null || !speedKph.isFinite() || speedKph < 0.0 || speedKph > 400.0) {
            return DriveLockState(locked = true, reason = "Vehicle speed is unknown or invalid — editing is locked until a fresh 0–5 km/h reading is available.")
        }
        if (speedTimestampMs == null) {
            return DriveLockState(locked = true, reason = "Vehicle speed has not been received yet — editing is locked.", speedKph = speedKph)
        }
        val age = nowMs - speedTimestampMs
        if (age < 0L || age > limit) {
            val detail = if (age < 0L) "clock mismatch" else "stale by ${(age / 1000.0).let { String.format(java.util.Locale.US, "%.1f", it) }} s"
            return DriveLockState(locked = true, reason = "Vehicle speed reading is not fresh ($detail) — editing is locked.", speedKph = speedKph, speedAgeMs = age)
        }
        if (speedKph > MAX_PARKED_SPEED_KPH) {
            return DriveLockState(
                locked = true,
                reason = "Vehicle is moving at ${String.format(java.util.Locale.US, "%.0f", speedKph)} km/h (above 5 km/h) — editing and DTC clearing are locked for safety.",
                speedKph = speedKph, speedAgeMs = age,
            )
        }
        return DriveLockState(locked = false, reason = "Parked (${String.format(java.util.Locale.US, "%.1f", speedKph)} km/h) — edits allowed.", speedKph = speedKph, speedAgeMs = age)
    }
}
