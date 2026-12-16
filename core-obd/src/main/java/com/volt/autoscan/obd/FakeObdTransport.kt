package com.volt.autoscan.obd

import kotlinx.coroutines.delay

/**
 * Deterministic in-memory transport for unit tests and non-hardware UI development.
 * It never fabricates data unless a test explicitly supplies a response handler.
 */
class FakeObdTransport(
    var openError: ObdException? = null,
    private var nowMs: () -> Long = { 0L },
    var handler: (String) -> FakeResponse = { FakeResponse("NO DATA") },
) : ObdTransport {

    data class FakeResponse(
        val raw: String = "",
        val delayMs: Long = 0,
        val timedOut: Boolean = false,
        val eof: Boolean = false,
        val error: ObdException? = null,
    )

    override var isOpen: Boolean = false
        private set

    val sentCommands: MutableList<String> = mutableListOf()
    var openCount: Int = 0
        private set
    var closeCount: Int = 0
        private set
    var drainCount: Int = 0
        private set
    private var pending: FakeResponse? = null
    private var activeCommand: String = ""

    override suspend fun open() {
        openError?.let { throw it }
        openCount++
        isOpen = true
        pending = null
    }

    override suspend fun write(data: ByteArray) {
        if (!isOpen) throw ObdException(ObdError(ObdErrorType.DISCONNECTED, "Fake transport is closed"))
        val cmd = String(data, Charsets.US_ASCII).trim().trimEnd('\r').trim()
        activeCommand = cmd
        sentCommands.add(cmd)
        val response = handler(cmd)
        response.error?.let { throw it }
        pending = response
    }

    override suspend fun readUntilPrompt(timeoutMs: Long): TransportRead {
        val response = pending ?: return TransportRead("", timedOut = true)
        pending = null
        if (response.eof) return TransportRead("", eof = true)
        if (response.error != null) throw response.error
        if (response.timedOut) {
            if (response.delayMs > 0) delay(minOf(response.delayMs, timeoutMs))
            return TransportRead(response.raw, timedOut = true)
        }
        if (response.delayMs > timeoutMs) {
            delay(timeoutMs)
            // Leave a late answer out of this exchange; drain() in the client discards it.
            return TransportRead(response.raw, timedOut = true)
        }
        if (response.delayMs > 0) delay(response.delayMs)
        return TransportRead(response.raw)
    }

    override suspend fun drain() {
        drainCount++
        pending = null
    }

    override fun close() {
        isOpen = false
        closeCount++
        pending = null
    }

    fun lastCommand(): String = activeCommand

    @Suppress("unused")
    fun currentTimeMs(): Long = nowMs()
}
