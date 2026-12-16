package com.volt.autoscan.obd

import java.util.Locale

object PidDecoder {
    private val hexLine = Regex("^[0-9A-F ]+$")

    /** Extracts 2-digit hex tokens from ELM data lines; ignores text such as SEARCHING or NO DATA. */
    fun hexTokens(response: String): List<Int> {
        val out = ArrayList<Int>()
        for (rawLine in response.uppercase(Locale.US).split('\n', '\r')) {
            val line = rawLine.trim()
            if (line.isEmpty() || !hexLine.matches(line)) continue
            val hex = line.replace(" ", "")
            var i = 0
            while (i + 1 < hex.length) {
                hex.substring(i, i + 2).toIntOrNull(16)?.let { out.add(it) }
                i += 2
            }
        }
        return out
    }

    /** Returns data bytes following a positive response header [service][pid]. */
    fun bytes(response: String, service: Int, pid: Int): List<Int>? = dataFromTokens(hexTokens(response), service, pid)

    fun dataFromTokens(tokens: List<Int>, service: Int, pid: Int): List<Int>? {
        val header0 = service + 0x40
        for (i in 0 until tokens.size - 1) {
            if (tokens[i] == header0 && tokens[i + 1] == pid) return tokens.drop(i + 2)
        }
        return null
    }

    fun supportedPids(response: String, basePid: Int): Set<Int> {
        val data = bytes(response, 1, basePid) ?: return emptySet()
        if (data.size < 4) return emptySet()
        val result = LinkedHashSet<Int>()
        for (bit in 0 until 32) {
            val mask = 1 shl (7 - bit % 8)
            if ((data[bit / 8] and mask) != 0) result.add(basePid + bit + 1)
        }
        return result
    }

    fun decodeData(pid: Int, data: List<Int>): Double? {
        val a = data.getOrNull(0) ?: return null
        val b = data.getOrNull(1)
        val word = if (b != null) a * 256 + b else null
        return when (pid) {
            0x01, 0x03, 0x0B, 0x0D, 0x30, 0x33, 0x51 -> a.toDouble()
            0x04, 0x11, 0x2C, 0x2E, 0x2F, 0x45, 0x47, 0x49, 0x4A, 0x4C -> a * 100.0 / 255.0
            0x05, 0x0F, 0x46, 0x5C -> a - 40.0
            0x06, 0x07, 0x08, 0x09, 0x2D -> (a - 128) * 100.0 / 128.0
            0x0A -> a * 3.0
            0x0C -> word?.div(4.0)
            0x0E -> a / 2.0 - 64.0
            0x10 -> word?.div(100.0)
            0x14, 0x15, 0x16, 0x17, 0x18, 0x19, 0x1A, 0x1B -> a / 200.0
            0x1F, 0x21, 0x31 -> word?.toDouble()
            0x23 -> word?.times(10.0)
            0x24, 0x25, 0x26, 0x27, 0x28, 0x29, 0x2A, 0x2B, 0x44 -> word?.div(32768.0)
            0x3C -> word?.div(10.0)?.minus(40.0)
            0x42 -> word?.div(1000.0)
            0x43 -> word?.times(100.0)?.div(255.0)
            0x5E -> word?.div(20.0)
            else -> null
        }
    }

    fun decode(response: String, pid: Int): Double? {
        val data = bytes(response, 1, pid) ?: return null
        return decodeData(pid, data)
    }

    fun decodeFreezeFrame(response: String, pid: Int): Double? {
        val data = bytes(response, 2, pid) ?: return null
        // Mode 02 positive response: 42 <PID> <frame#> <data...>
        return decodeData(pid, data.drop(1))
    }

    fun displayOverride(pid: Int, data: List<Int>): String? {
        val a = data.getOrNull(0) ?: return null
        return when (pid) {
            0x01 -> {
                val mil = (a and 0x80) != 0
                val count = a and 0x7F
                when {
                    mil -> "MIL ON · $count DTC"
                    count > 0 -> "MIL OFF · $count DTC"
                    else -> "MIL OFF"
                }
            }
            0x03 -> fuelSystemText(a) + (data.getOrNull(1)?.takeIf { it != 0 }?.let { " + B2: ${fuelSystemText(it)}" }.orEmpty())
            0x51 -> fuelTypeText(a)
            else -> null
        }
    }

    fun fuelSystemText(a: Int): String {
        if (a == 0) return "Off / no status"
        val parts = ArrayList<String>()
        if (a and 0x01 != 0) parts.add("Open loop (cold)")
        if (a and 0x02 != 0) parts.add("Closed loop")
        if (a and 0x04 != 0) parts.add("Open loop (load/fuel cut)")
        if (a and 0x08 != 0) parts.add("Open loop (system fault)")
        if (a and 0x10 != 0) parts.add("Closed loop (feedback fault)")
        return if (parts.isEmpty()) "Status code $a" else parts.joinToString(" + ")
    }

    fun fuelTypeText(a: Int): String = when (a) {
        0 -> "Not available"
        1 -> "Gasoline"
        2 -> "Methanol"
        3 -> "Ethanol"
        4 -> "Diesel"
        5 -> "LPG"
        6 -> "CNG"
        7 -> "Propane"
        8 -> "Electric"
        else -> "Fuel type code $a"
    }

    fun formatValue(def: PidDefinition, data: List<Int>, value: Double): String {
        displayOverride(def.pid, data)?.let { return it }
        return if (def.decimals == 0) String.format(Locale.US, "%.0f", value)
        else String.format(Locale.US, "%.${def.decimals}f", value)
    }

    /**
     * Parses a Mode 01 response into a Measurement. Returns null when the response does not
     * contain a positive header for the requested PID. Out-of-range values become UNRELIABLE
     * with value null so they are never displayed as plausible readings.
     */
    fun toMeasurement(
        pid: Int,
        rawResponse: String,
        timestampMs: Long = System.currentTimeMillis(),
        source: String = "ELM327 Mode 01",
        reportedReliability: Reliability = Reliability.WORKING,
    ): Measurement? {
        val def = PidCatalog.get(pid) ?: return null
        val tokens = hexTokens(rawResponse)
        val data = dataFromTokens(tokens, 1, pid) ?: return null
        val value = decodeData(pid, data)
        if (value == null || !value.isFinite()) {
            return Measurement(
                pid = pid, name = def.name, value = null, unit = def.unit, source = source,
                timestampMs = timestampMs, reliability = Reliability.UNRELIABLE, raw = rawResponse.trim(),
                detail = "Insufficient or malformed data bytes", priority = def.priority,
            )
        }
        if (value < def.minValid || value > def.maxValid) {
            return Measurement(
                pid = pid, name = def.name, value = null, unit = def.unit, source = source,
                timestampMs = timestampMs, reliability = Reliability.UNRELIABLE, raw = rawResponse.trim(),
                detail = "Decoded value outside physical range", priority = def.priority,
            )
        }
        return Measurement(
            pid = pid, name = def.name, value = value, unit = def.unit, source = source,
            timestampMs = timestampMs, reliability = reportedReliability, raw = rawResponse.trim(),
            displayOverride = displayOverride(pid, data), priority = def.priority,
        )
    }

    /** Mode 02 freeze-frame measurement. */
    fun toFreezeFrameMeasurement(pid: Int, rawResponse: String, timestampMs: Long): Measurement? {
        val def = PidCatalog.get(pid) ?: return null
        val data = bytes(rawResponse, 2, pid) ?: return null
        val payload = data.drop(1)
        val value = decodeData(pid, payload) ?: return null
        if (!value.isFinite() || value < def.minValid || value > def.maxValid) return null
        return Measurement(
            pid = pid, name = def.name, value = value, unit = def.unit, source = "ELM327 Mode 02 freeze frame",
            timestampMs = timestampMs, reliability = Reliability.WORKING, raw = rawResponse.trim(),
            displayOverride = displayOverride(pid, payload), priority = def.priority,
        )
    }

    /** Returns the raw DTC codes from Mode 03 / 07 / 0A responses. */
    fun parseDtcCodes(response: String, mode: DtcMode): List<String> {
        val header = mode.responseService
        val codes = LinkedHashSet<String>()
        for (line in response.uppercase(Locale.US).split('\n', '\r')) {
            val tokens = hexTokens(line)
            var i = 0
            while (i < tokens.size) {
                if (tokens[i] != header) { i++; continue }
                var j = i + 1
                while (j + 1 < tokens.size) {
                    val hi = tokens[j]
                    val lo = tokens[j + 1]
                    if (hi == 0 && lo == 0) { j += 2; continue }
                    if (hi == header) break
                    codes.add(dtcFromBytes(hi, lo))
                    j += 2
                }
                i = if (j > i) j else i + 1
            }
        }
        return codes.toList()
    }

    fun dtcFromBytes(hi: Int, lo: Int): String {
        val first = when ((hi shr 6) and 0x03) {
            0 -> 'P'; 1 -> 'C'; 2 -> 'B'; else -> 'U'
        }
        val second = (hi shr 4) and 0x03
        val third = hi and 0x0F
        return "%c%d%X%02X".format(Locale.US, first, second, third, lo)
    }
}
