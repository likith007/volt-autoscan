package com.volt.autoscan.data.backup

/**
 * Minimal RFC 4648 base64 codec for backup encryption envelopes. Pure Kotlin so the library works
 * down to minSdk 24 without core-library desugaring or Android framework classes; it matches the
 * strict basic encoder/decoder used by the existing backup format (no line breaks, standard
 * alphabet, '=' padding, non-alphabet characters rejected).
 */
internal object BackupBase64 {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private val decodeTable = IntArray(128) { -1 }.also { table ->
        for (i in ALPHABET.indices) table[ALPHABET[i].code] = i
    }

    fun encodeToString(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val out = StringBuilder(((bytes.size + 2) / 3) * 4)
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i].toInt() and 0xFF
            val b1 = if (i + 1 < bytes.size) bytes[i + 1].toInt() and 0xFF else 0
            val b2 = if (i + 2 < bytes.size) bytes[i + 2].toInt() and 0xFF else 0
            out.append(ALPHABET[b0 ushr 2])
            out.append(ALPHABET[((b0 and 0x03) shl 4) or (b1 ushr 4)])
            if (i + 1 < bytes.size) {
                out.append(ALPHABET[((b1 and 0x0F) shl 2) or (b2 ushr 6)])
            } else {
                out.append('=')
            }
            if (i + 2 < bytes.size) {
                out.append(ALPHABET[b2 and 0x3F])
            } else {
                out.append('=')
            }
            i += 3
        }
        return out.toString()
    }

    /** @throws IllegalArgumentException when [text] is not valid padded standard base64. */
    fun decode(text: String): ByteArray {
        if (text.isEmpty()) return ByteArray(0)
        if (text.length % 4 != 0) throw IllegalArgumentException("Invalid base64 length")
        var padding = 0
        for (i in text.indices) {
            if (text[i] == '=') {
                if (i < text.length - 2) throw IllegalArgumentException("Unexpected padding")
                padding++
            } else if (padding > 0) {
                throw IllegalArgumentException("Data after padding")
            }
        }
        if (padding > 2) throw IllegalArgumentException("Invalid padding")
        val out = ByteArray((text.length / 4) * 3 - padding)
        var outIndex = 0
        var i = 0
        while (i < text.length) {
            val c0 = valueAt(text[i])
            val c1 = valueAt(text[i + 1])
            val pad2 = text[i + 2] == '='
            val pad3 = text[i + 3] == '='
            if (pad2 && !pad3) throw IllegalArgumentException("Invalid padding")
            if ((pad2 || pad3) && i + 4 != text.length) throw IllegalArgumentException("Unexpected padding")
            val c2 = if (pad2) 0 else valueAt(text[i + 2])
            val c3 = if (pad3) 0 else valueAt(text[i + 3])
            val triple = (c0 shl 18) or (c1 shl 12) or (c2 shl 6) or c3
            if (outIndex < out.size) out[outIndex++] = (triple ushr 16).toByte()
            if (!pad2 && outIndex < out.size) out[outIndex++] = (triple ushr 8).toByte()
            if (!pad3 && outIndex < out.size) out[outIndex++] = triple.toByte()
            i += 4
        }
        return out
    }

    private fun valueAt(ch: Char): Int {
        val code = ch.code
        if (code >= decodeTable.size) throw IllegalArgumentException("Invalid base64 character")
        val v = decodeTable[code]
        if (v < 0) throw IllegalArgumentException("Invalid base64 character")
        return v
    }
}
