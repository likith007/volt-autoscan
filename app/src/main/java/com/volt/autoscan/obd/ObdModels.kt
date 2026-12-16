package com.volt.autoscan.obd

enum class Reliability { VERIFIED, UNRELIABLE, UNSUPPORTED, NOT_TESTED }
enum class Provenance { ECU_MEASURED, CALCULATED, ESTIMATED, UNAVAILABLE }

data class Measurement(
    val key: String,
    val value: Double?,
    val unit: String,
    val source: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val reliability: Reliability = Reliability.VERIFIED
) {
    fun display(decimals: Int = 1): String = value?.let { String.format(java.util.Locale.US, "%.${decimals}f", it) } ?: "--"
}

data class VehicleSnapshot(
    val rpm: Measurement? = null,
    val speed: Measurement? = null,
    val coolant: Measurement? = null,
    val intakeTemp: Measurement? = null,
    val maf: Measurement? = null,
    val map: Measurement? = null,
    val throttle: Measurement? = null,
    val load: Measurement? = null,
    val fuelRate: Measurement? = null,
    val stft: Measurement? = null,
    val ltft: Measurement? = null,
    val supportedPids: Set<Int> = emptySet()
)
