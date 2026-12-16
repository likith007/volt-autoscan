package com.volt.autoscan.obd

object PidDecoder {
    fun bytes(response: String, service: Int, pid: Int): List<Int>? {
        val hex = response.replace(Regex("[^0-9A-F]"), "")
        val tokens = hex.chunked(2).mapNotNull { it.toIntOrNull(16) }
        val index = tokens.indices.firstOrNull { i -> i + 1 < tokens.size && tokens[i] == service + 0x40 && tokens[i + 1] == pid }
            ?: return null
        return tokens.drop(index + 2)
    }
    fun decode(response: String, pid: Int): Double? {
        val b = bytes(response, 1, pid) ?: return null
        val a = b.getOrNull(0) ?: return null
        val c = b.getOrNull(1) ?: 0
        return when (pid) {
            0x04 -> a * 100.0 / 255.0
            0x05 -> a - 40.0
            0x0B -> a.toDouble()
            0x0C -> (a * 256 + c) / 4.0
            0x0D -> a.toDouble()
            0x0F -> a - 40.0
            0x10 -> (a * 256 + c) / 100.0
            0x11 -> a * 100.0 / 255.0
            0x2F -> a * 100.0 / 255.0
            0x5E -> (a * 256 + c) / 20.0
            else -> null
        }
    }
    fun supportedPids(response: String, basePid: Int): Set<Int> {
        val data = bytes(response, 1, basePid) ?: return emptySet()
        if (data.size < 4) return emptySet()
        val result = mutableSetOf<Int>()
        for (bit in 0 until 32) {
            val mask = 1 shl (7 - bit % 8)
            if ((data[bit / 8] and mask) != 0) result += basePid + bit + 1
        }
        return result
    }
}
