package com.volt.autoscan.data.backup

import java.io.IOException
import java.io.Reader

/**
 * Reads a backup document with a hard character bound. The restriction is applied while reading
 * so an oversized or malicious file can never be buffered completely in memory before rejection.
 */
object BackupTextReader {
    const val MAX_BACKUP_CHARS = 20_000_000

    fun readLimited(reader: Reader, maxChars: Int = MAX_BACKUP_CHARS): String {
        require(maxChars >= 0) { "maxChars must not be negative" }
        val sb = StringBuilder()
        val buf = CharArray(8192)
        while (true) {
            val n = reader.read(buf)
            if (n < 0) break
            if (sb.length + n > maxChars) {
                throw IOException("File is too large to be a VOLT AutoScan backup (limit ${maxChars / 1_000_000} MB)")
            }
            sb.append(buf, 0, n)
        }
        return sb.toString()
    }
}
