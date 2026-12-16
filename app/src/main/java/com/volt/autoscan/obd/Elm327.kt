package com.volt.autoscan.obd

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.util.UUID
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class Elm327(private val device: BluetoothDevice) {
    companion object { val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB") }
    private var socket: BluetoothSocket? = null
    private var reader: BufferedReader? = null
    private var output: OutputStream? = null
    private val commandMutex = Mutex()
    @Volatile var connected: Boolean = false
        private set

    suspend fun connect(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            runCatching { BluetoothAdapter.getDefaultAdapter()?.cancelDiscovery() }
            val s = try { device.createRfcommSocketToServiceRecord(SPP_UUID).also { it.connect() } }
            catch (_: Exception) { device.createInsecureRfcommSocketToServiceRecord(SPP_UUID).also { it.connect() } }
            socket = s
            reader = BufferedReader(InputStreamReader(s.inputStream, Charsets.US_ASCII))
            output = s.outputStream
            connected = true
            val reset = commandInternal("ATZ", 5000)
            listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATSP0").forEach { runCatching { commandInternal(it, 1800) } }
            val ecu = commandInternal("0100", 4500)
            require(ecu.contains("4100")) { "Adapter responded, but no ECU response was verified: $ecu" }
            "${device.name ?: "Bluetooth adapter"} connected · ECU responding"
        }.onFailure { close() }
    }

    suspend fun command(command: String, timeoutMs: Long = 2500): String = withContext(Dispatchers.IO) {
        commandMutex.withLock { check(connected) { "Not connected" }; commandInternal(command, timeoutMs) }
    }

    private fun commandInternal(command: String, timeoutMs: Long): String {
        val out = output ?: error("No output stream")
        val input = reader ?: error("No input stream")
        out.write((command + "\r").toByteArray(Charsets.US_ASCII)); out.flush()
        val start = System.currentTimeMillis(); val result = StringBuilder()
        while (System.currentTimeMillis() - start < timeoutMs) {
            if (input.ready()) {
                val ch = input.read()
                if (ch < 0) break
                if (ch.toChar() == '>') break
                result.append(ch.toChar())
            } else {
                Thread.sleep(12)
            }
        }
        return result.toString().replace("\r", " ").replace("\n", " ").trim().uppercase()
    }

    fun close() {
        connected = false
        runCatching { socket?.close() }; socket = null; reader = null; output = null
    }
}
