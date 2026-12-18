package com.volt.autoscan.obd

import java.util.Locale

object PidDecoder {
    private val hexSpaceLine = Regex("^[0-9A-F ]+$")
    private val lineNumberPrefix = Regex("^([0-9A-F]+):\\s*(.*)$")

    private data class ParsedLine(
        val bytes: List<Int>,
        val lineNo: Int? = null,
        val canHeader: Int? = null,
        val canData: List<Int>? = null,
    )

    private fun isHex(s: String): Boolean = s.isNotEmpty() && s.all { it in '0'..'9' || it in 'A'..'F' }

    /**
     * Parses the common ELM327 response layouts:
     *  - headerless single-line hex ("41 0C 1A F8"),
     *  - formatted multi-frame lines ("0: 43 01 ...", "1: ...") plus the optional 3-digit length line,
     *  - CAN 11-bit header lines ("7E8 10 14 43 ...") with ISO-TP PCI bytes,
     *  - text lines such as SEARCHING..., BUS INIT, NO DATA are ignored.
     */
    private fun parseLines(response: String): List<ParsedLine> {
        val parsed = ArrayList<ParsedLine>()
        for (raw in response.uppercase(Locale.US).split('\n', '\r')) {
            var line = raw.trim()
            while (line.startsWith(">")) line = line.substring(1).trim()
            if (line.isEmpty()) continue
            var lineNo: Int? = null
            val prefix = lineNumberPrefix.matchEntire(line)
            if (prefix != null) {
                lineNo = prefix.groupValues[1].toIntOrNull(16)
                line = prefix.groupValues[2].trim()
                if (line.isEmpty()) continue
            }
            if (!hexSpaceLine.matches(line)) continue
            val tokens = line.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (tokens.isEmpty()) continue
            // ELM327 with ATH1 on CAN prints an 11-bit (3 hex digits) or 29-bit (8 hex digits)
            // header followed by data bytes including the ISO-TP PCI byte.
            val headerDigits = tokens[0].length
            if ((headerDigits == 3 || headerDigits == 8) && tokens.size >= 2 && isHex(tokens[0]) &&
                tokens.drop(1).all { it.length == 2 && isHex(it) }
            ) {
                parsed.add(
                    ParsedLine(
                        bytes = emptyList(),
                        lineNo = lineNo,
                        canHeader = tokens[0].toLong(16).toInt(),
                        canData = tokens.drop(1).map { it.toInt(16) },
                    )
                )
                continue
            }
            val compact = line.replace(" ", "")
            // Odd-length lines are formatted length markers such as "014" or malformed data; never decode them.
            if (compact.length % 2 != 0) continue
            val bytes = compact.chunked(2).map { it.toInt(16) }
            parsed.add(ParsedLine(bytes, lineNo))
        }
        return parsed
    }

    /** Reassembles ISO-TP single/first/consecutive frames per CAN header. */
    private fun reassembleIsoTp(frames: List<List<Int>>): List<List<Int>> {
        val out = ArrayList<List<Int>>()
        var active: MutableList<Int>? = null
        var expected = 0
        for (frame in frames) {
            if (frame.isEmpty()) continue
            val b0 = frame[0]
            when ((b0 shr 4) and 0x0F) {
                0 -> {
                    // Single frame: first nibble 0 and low nibble payload length.
                    active = null
                    expected = 0
                    val len = (b0 and 0x0F).coerceAtMost((frame.size - 1).coerceAtLeast(0))
                    if (len > 0) out.add(frame.subList(1, 1 + len).toList())
                }
                1 -> {
                    // First frame: 12-bit length in low nibble + next byte, then up to 6 payload bytes.
                    if (frame.size < 2) { active = null; continue }
                    val len = ((b0 and 0x0F) shl 8) or frame[1]
                    val payload = frame.drop(2).toMutableList()
                    expected = len
                    if (len <= 0) { active = null }
                    else if (payload.size >= len) { out.add(payload.take(len)); active = null }
                    else active = payload
                }
                2 -> {
                    // Consecutive frame: append bytes after the PCI byte.
                    val payload = active ?: continue
                    payload.addAll(frame.drop(1))
                    if (payload.size >= expected) {
                        out.add(payload.take(expected))
                        active = null
                    }
                }
                else -> Unit // Flow-control frames carry no OBD payload.
            }
        }
        return out
    }

    /**
     * Returns payload byte lists starting with [header] (the positive response service byte).
     * Handles headerless (ATH0), ELM formatted multi-frame, and 11-bit CAN header (ATH1) output,
     * keeping separate messages per ECU where possible.
     */
    internal fun servicePayloads(response: String, header: Int): List<List<Int>> {
        val parsed = parseLines(response)
        if (parsed.isEmpty()) return emptyList()
        val canLines = parsed.filter { it.canData != null }
        if (canLines.isNotEmpty()) {
            val result = ArrayList<List<Int>>()
            val grouped = LinkedHashMap<Int, MutableList<List<Int>>>()
            for (line in canLines) {
                grouped.getOrPut(line.canHeader!!) { mutableListOf() }.add(line.canData!!)
            }
            for ((_, frames) in grouped) {
                val reassembled = reassembleIsoTp(frames)
                var found = false
                for (payload in reassembled) {
                    if (payload.firstOrNull() == header) {
                        result.add(payload)
                        found = true
                    }
                }
                if (!found) {
                    // Some adapters omit PCI in formatted mode; strip up to the service byte as a fallback.
                    for (frame in frames) {
                        val idx = frame.indexOf(header)
                        if (idx >= 0) result.add(frame.drop(idx))
                    }
                }
            }
            return result
        }

        val messages = ArrayList<MutableList<Int>>()
        var active: MutableList<Int>? = null
        var lastLineNo: Int? = null
        for (line in parsed) {
            var bytes = line.bytes
            if (bytes.isEmpty()) continue
            val prefix = line.lineNo
            val resetByPrefix = prefix != null && lastLineNo != null && prefix <= lastLineNo
            lastLineNo = prefix
            val startsWithHeader = bytes.first() == header
            // Plain lines beginning with the service byte start a new message (multi-ECU).
            // Prefixed continuation lines (0:, 1:, ...) are appended until the numbering resets.
            val newBlock = active == null || resetByPrefix || (prefix == null && startsWithHeader)
            if (newBlock) {
                if (!startsWithHeader) {
                    val idx = bytes.indexOf(header)
                    if (idx < 0) continue
                    bytes = bytes.drop(idx)
                    if (bytes.firstOrNull() != header) continue
                }
                val message = bytes.toMutableList()
                messages.add(message)
                active = message
            } else {
                active!!.addAll(bytes)
            }
        }
        return messages.filter { it.firstOrNull() == header }
    }

    /**
     * Extracts 2-digit hex tokens from ELM data lines; ignores text such as SEARCHING or NO DATA.
     * CAN header lines are reduced to their ISO-TP payload bytes and formatted line prefixes stripped.
     */
    fun hexTokens(response: String): List<Int> {
        val out = ArrayList<Int>()
        val parsed = parseLines(response)
        val canGroups = LinkedHashMap<Int, MutableList<List<Int>>>()
        for (line in parsed) {
            val frame = line.canData
            if (frame != null) {
                if (frame.isNotEmpty()) canGroups.getOrPut(line.canHeader!!) { mutableListOf() }.add(frame)
            } else {
                out.addAll(line.bytes)
            }
        }
        for ((_, frames) in canGroups) {
            val looksIsoTp = frames.any { f ->
                val t = (f[0] shr 4) and 0x0F
                // Types 0/1/2 are ISO-TP; 0x40..0x7F is a PCI-less positive OBD response.
                t <= 2 && f.size >= 2
            }
            if (looksIsoTp) {
                // Reassemble per ISO-TP length so trailing CAN padding bytes are never treated as data.
                out.addAll(reassembleIsoTp(frames).flatten())
            } else {
                // Some adapters omit PCI bytes even with headers on; keep the raw frame bytes.
                for (f in frames) out.addAll(f)
            }
        }
        return out
    }

    /** Returns data bytes following a positive response header [service][pid]. */
    fun bytes(response: String, service: Int, pid: Int): List<Int>? {
        val header = service + 0x40
        for (payload in servicePayloads(response, header)) {
            if (payload.size >= 2 && payload[0] == header && payload[1] == pid) {
                return payload.drop(2)
            }
        }
        return null
    }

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
        val data = bytes(rawResponse, 1, pid) ?: return null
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

    /** Returns the raw DTC codes from Mode 03 / 07 / 0A responses, preserving unknown codes. */
    fun parseDtcCodes(response: String, mode: DtcMode): List<String> {
        val header = mode.responseService
        val codes = LinkedHashSet<String>()
        for (payload in servicePayloads(response, header)) {
            var i = 1 // skip the positive response service byte
            while (i + 1 < payload.size) {
                val hi = payload[i]
                val lo = payload[i + 1]
                if (hi == 0 && lo == 0) {
                    i += 2
                    continue
                }
                codes.add(dtcFromBytes(hi, lo))
                i += 2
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
