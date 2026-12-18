package com.volt.autoscan.obd

/** Reusable incremental byte framer for ELM327 replies terminated by a '>' prompt. */
class PromptAccumulator(private val maxBytes: Int = MAX_BYTES) {
    private val pending = ArrayDeque<Byte>()

    val size: Int @Synchronized get() = pending.size

    @Synchronized
    fun append(data: ByteArray, offset: Int = 0, length: Int = data.size - offset) {
        if (length <= 0 || offset < 0 || offset >= data.size) return
        val end = minOf(data.size, offset + length)
        for (i in offset until end) {
            // Keep the buffer bounded: a misbehaving/noisy adapter must never grow memory without limit.
            while (pending.size >= maxBytes.coerceAtLeast(1)) pending.removeFirst()
            pending.addLast(data[i])
        }
    }

    fun appendAscii(text: String) = append(text.toByteArray(Charsets.US_ASCII))

    /** Removes and returns the response up to and including the first prompt; null if no prompt yet. */
    @Synchronized
    fun takeResponse(): String? {
        var promptIndex = -1
        var i = 0
        for (b in pending) {
            if (b == PROMPT) {
                promptIndex = i
                break
            }
            i++
        }
        if (promptIndex < 0) return null
        val sb = StringBuilder(promptIndex)
        repeat(promptIndex) {
            val b = pending.removeFirst()
            sb.append((b.toInt() and 0xFF).toChar())
        }
        pending.removeFirst() // consume '>'
        return sb.toString()
    }

    /** Returns all buffered bytes without waiting for a prompt and clears the buffer. */
    @Synchronized
    fun takeAll(): String {
        if (pending.isEmpty()) return ""
        val sb = StringBuilder(pending.size)
        while (pending.isNotEmpty()) {
            sb.append((pending.removeFirst().toInt() and 0xFF).toChar())
        }
        return sb.toString()
    }

    @Synchronized
    fun clear() {
        pending.clear()
    }

    private companion object {
        const val PROMPT: Byte = 0x3E // '>'
        const val MAX_BYTES = 65_536
    }
}
