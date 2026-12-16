package com.volt.autoscan.obd

import java.io.Closeable

data class TransportRead(
    val data: String,
    val timedOut: Boolean = false,
    val eof: Boolean = false,
)

/**
 * Byte-stream transport to an ELM327-compatible adapter. Implementations are not required to
 * be thread-safe; Elm327Client serialises every exchange through a single-flight mutex.
 */
interface ObdTransport : Closeable {
    val isOpen: Boolean
    suspend fun open()
    suspend fun write(data: ByteArray)
    suspend fun readUntilPrompt(timeoutMs: Long): TransportRead
    suspend fun drain()
    override fun close()
}
