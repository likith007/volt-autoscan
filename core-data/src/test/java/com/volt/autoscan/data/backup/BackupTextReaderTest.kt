package com.volt.autoscan.data.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.io.Reader
import java.io.StringReader

/** Generates [total] identical characters without allocating the whole document in memory first. */
private class RepeatingReader(private var remaining: Int, private val ch: Char = 'x') : Reader() {
    override fun read(cbuf: CharArray, off: Int, len: Int): Int {
        if (remaining <= 0) return -1
        val n = minOf(len, remaining)
        cbuf.fill(ch, off, off + n)
        remaining -= n
        return n
    }

    override fun close() {}
}

class BackupTextReaderTest {
    @Test fun defaultLimitIs20MillionCharacters() {
        assertEquals(20_000_000, BackupTextReader.MAX_BACKUP_CHARS)
    }

    @Test fun readsTextAtAndBelowLimit() {
        assertEquals("", BackupTextReader.readLimited(StringReader(""), maxChars = 0))
        assertEquals("abc", BackupTextReader.readLimited(StringReader("abc"), maxChars = 3))
        assertEquals("abc", BackupTextReader.readLimited(StringReader("abc"), maxChars = 10))
    }

    @Test fun rejectsInputOverLimitWith20MbMessage() {
        try {
            BackupTextReader.readLimited(RepeatingReader(20_000_001))
            fail("Expected IOException for oversized backup text")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("limit 20 MB"))
        }
    }

    @Test fun acceptsExactly20MillionCharacters() {
        val text = BackupTextReader.readLimited(RepeatingReader(20_000_000))
        assertEquals(20_000_000, text.length)
    }

    @Test fun rejectsOneCharacterOverSmallLimit() {
        try {
            BackupTextReader.readLimited(StringReader("abcd"), maxChars = 3)
            fail("Expected IOException")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("limit 0 MB"))
        }
    }
}
