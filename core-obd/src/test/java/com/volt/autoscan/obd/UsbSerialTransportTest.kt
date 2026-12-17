package com.volt.autoscan.obd

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.ArrayDeque

class UsbSerialTransportTest {

    private class FakeIo : UsbSerialIo {
        var closeCalls = 0
        override fun controlTransfer(
            requestType: Int, request: Int, value: Int, index: Int,
            data: ByteArray?, length: Int, timeoutMs: Int,
        ): Int = 0

        override fun bulkTransfer(endpointAddress: Int, data: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int = 0
        override fun close() { closeCalls++ }
    }

    private class FakePort : UsbSerialPort {
        override val chipset: UsbSerialChipsetId = UsbSerialChipsetId.CDC_ACM
        override val descriptor = UsbSerialDeviceDescriptor("/dev/fake", 0x1234, 0x5678, emptyList())
        override val controlInterfaceId = 0
        override val dataInterfaceId = 1
        override val requiredInterfaceIds = listOf(0, 1)
        override val bulkInAddress = 0x81
        override val bulkOutAddress = 0x02
        override val maxPacketSizeIn = 64
        override val maxPacketSizeOut = 64

        var initializeError: Exception? = null
        var writeError: Exception? = null
        var readError: Exception? = null
        var initializeCalls = 0
        var closeCalls = 0
        var baudRate = -1
        var writeChunkLimit: Int? = null
        var readHook: (() -> Unit)? = null
        var writeHook: (() -> Int)? = null
        val written = ByteArrayOutputStream()
        val readQueue = ArrayDeque<String>()
        val maxRequestedReads = mutableListOf<Int>()

        override fun initialize(io: UsbSerialIo, baudRate: Int) {
            initializeCalls++
            this.baudRate = baudRate
            initializeError?.let { throw it }
        }

        override fun read(io: UsbSerialIo, buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
            maxRequestedReads += length
            readHook?.invoke()
            readError?.let { throw it }
            val next = readQueue.pollFirst() ?: return 0
            val bytes = next.toByteArray(Charsets.US_ASCII)
            val n = minOf(length, bytes.size)
            System.arraycopy(bytes, 0, buffer, offset, n)
            if (bytes.size > n) {
                readQueue.addFirst(String(bytes, n, bytes.size - n, Charsets.US_ASCII))
            }
            return n
        }

        override fun write(io: UsbSerialIo, data: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
            writeHook?.let { return it() }
            writeError?.let { throw it }
            val n = writeChunkLimit?.let { minOf(it, length) } ?: length
            written.write(data, offset, n)
            return n
        }

        override fun close(io: UsbSerialIo) { closeCalls++ }
    }

    private fun transport(
        port: FakePort,
        io: FakeIo,
        baudRate: Int = 38400,
        nanoTime: () -> Long = System::nanoTime,
    ) = UsbSerialTransport(
        port = port,
        io = io,
        baudRate = baudRate,
        ioDispatcher = Dispatchers.Unconfined,
        nanoTime = nanoTime,
    )

    @Test fun openInitialisesPortAndWritesReassemblePartialWrites() = runBlocking {
        val port = FakePort().apply { writeChunkLimit = 2 }
        val io = FakeIo()
        val t = transport(port, io)
        assertFalse(t.isOpen)
        t.open()
        assertTrue(t.isOpen)
        assertEquals(1, port.initializeCalls)
        assertEquals(38400, port.baudRate)
        assertEquals(0, port.closeCalls)

        val payload = "ATZ\r".toByteArray(Charsets.US_ASCII)
        t.write(payload)
        assertArrayEquals(payload, port.written.toByteArray())
        assertEquals(0, io.closeCalls)
        // Calling open() again is a no-op while already open.
        t.open()
        assertEquals(1, port.initializeCalls)

        t.close()
        assertFalse(t.isOpen)
        assertEquals(1, port.closeCalls)
        assertEquals(1, io.closeCalls)
    }

    @Test fun readAssemblesPartialChunksAndKeepsBackToBackReplies() = runBlocking {
        val port = FakePort()
        val io = FakeIo()
        var nowNs = 0L
        val t = transport(port, io) { nowNs }
        t.open()
        t.write("010C\r".toByteArray(Charsets.US_ASCII))
        port.readQueue += "41 0C"
        port.readQueue += " 1A F8\r\r>41 0D 32\r\r>"
        val first = t.readUntilPrompt(1000)
        assertFalse(first.timedOut)
        assertFalse(first.eof)
        assertEquals("41 0C 1A F8\r\r", first.data)
        // The second reply already buffered by the transport is returned without another USB read.
        val readsBefore = port.maxRequestedReads.size
        val second = t.readUntilPrompt(1000)
        assertFalse(second.timedOut)
        assertEquals("41 0D 32\r\r", second.data)
        assertEquals(readsBefore, port.maxRequestedReads.size)

        // Partial data with no prompt is returned on timeout and the transport remains usable.
        port.readQueue += "41 0C"
        port.readHook = { nowNs += 60_000_000L }
        val timedOut = t.readUntilPrompt(60)
        assertTrue(timedOut.timedOut)
        assertFalse(timedOut.eof)
        assertEquals("41 0C", timedOut.data)
        assertTrue(t.isOpen)

        port.readHook = null
        port.readQueue += "41 0C 1A F8\r\r>"
        val recovered = t.readUntilPrompt(1000)
        assertFalse(recovered.timedOut)
        assertEquals("41 0C 1A F8\r\r", recovered.data)
        t.close()
    }

    @Test fun drainDiscardsTrailingBytesAndPortJunk() = runBlocking {
        val port = FakePort()
        val io = FakeIo()
        val t = transport(port, io)
        t.open()
        port.readQueue += "41 0D 32\r\r>LEFTOVER"
        val first = t.readUntilPrompt(500)
        assertEquals("41 0D 32\r\r", first.data)

        // Junk that arrived after the prompt, plus bytes still sitting in the port queue.
        port.readQueue += "STRAY"
        t.drain()
        assertTrue(port.readQueue.isEmpty())
        port.readQueue += "41 0C 1A F8\r\r>"
        val clean = t.readUntilPrompt(500)
        assertEquals("41 0C 1A F8\r\r", clean.data)
        t.close()
    }

    @Test fun readErrorClosesResourcesAndReportsDisconnected() = runBlocking {
        val port = FakePort()
        val io = FakeIo()
        val t = transport(port, io)
        t.open()
        port.readError = IOException("stall")
        try {
            t.readUntilPrompt(500)
            fail("expected disconnected")
        } catch (e: ObdException) {
            assertEquals(ObdErrorType.DISCONNECTED, e.error.type)
            assertEquals(ConnectionStage.TRANSPORT_CONNECTED, e.error.stage)
            assertNotNull(e.error.recovery)
        }
        assertFalse(t.isOpen)
        assertEquals(1, port.closeCalls)
        assertEquals(1, io.closeCalls)
        // Reopening a closed transport is rejected; the session creates a fresh transport.
        try {
            t.open()
            fail("expected closed transport rejection")
        } catch (e: ObdException) {
            assertEquals(ObdErrorType.DISCONNECTED, e.error.type)
            assertEquals(ConnectionStage.TRANSPORT_CONNECTING, e.error.stage)
            assertNotNull(e.error.recovery)
        }
        assertEquals(1, port.initializeCalls)
    }

    @Test fun writeFailuresAreTypedAndCleanUp() = runBlocking {
        val port = FakePort().apply { writeError = IOException("pipe") }
        val io = FakeIo()
        val t = transport(port, io)
        t.open()
        try {
            t.write(ByteArray(4))
            fail("expected write failure")
        } catch (e: ObdException) {
            assertEquals(ObdErrorType.DISCONNECTED, e.error.type)
            assertNotNull(e.error.recovery)
        }
        assertFalse(t.isOpen)
        assertEquals(1, io.closeCalls)

        // Zero progress on write must not spin forever or pretend success.
        val stalledPort = FakePort().apply { writeHook = { 0 } }
        val stalledIo = FakeIo()
        val t2 = transport(stalledPort, stalledIo)
        t2.open()
        try {
            t2.write(ByteArray(3))
            fail("expected no-progress failure")
        } catch (e: ObdException) {
            assertEquals(ObdErrorType.DISCONNECTED, e.error.type)
            assertTrue(e.error.message.contains("no progress"))
        }
        assertFalse(t2.isOpen)

        // SecurityException maps to PERMISSION_DENIED with recovery, never a generic disconnect.
        val deniedPort = FakePort().apply { writeError = SecurityException("revoked") }
        val deniedIo = FakeIo()
        val t3 = transport(deniedPort, deniedIo)
        t3.open()
        try {
            t3.write(ByteArray(2))
            fail("expected permission denied")
        } catch (e: ObdException) {
            assertEquals(ObdErrorType.PERMISSION_DENIED, e.error.type)
            assertNotNull(e.error.recovery)
        }
        assertFalse(t3.isOpen)
    }

    @Test fun detachDuringReadAndBeforeWriteYieldsDetachedErrorsAndCleansUpOnce() = runBlocking {
        val port = FakePort()
        val io = FakeIo()
        lateinit var t: UsbSerialTransport
        t = transport(port, io)
        t.open()
        port.readHook = { t.markDetached() }
        try {
            t.readUntilPrompt(500)
            fail("expected detached")
        } catch (e: ObdException) {
            assertEquals(ObdErrorType.DEVICE_DETACHED, e.error.type)
            assertEquals(ConnectionStage.TRANSPORT_CONNECTED, e.error.stage)
            assertNotNull(e.error.recovery)
        }
        assertFalse(t.isOpen)
        // markDetached() closed the I/O once; subsequent close() must be idempotent.
        t.close()
        assertEquals(1, port.closeCalls)
        assertEquals(1, io.closeCalls)

        // Detach before write: typed DEVICE_DETACHED, no I/O attempted.
        val port2 = FakePort()
        val io2 = FakeIo()
        val t2 = transport(port2, io2)
        t2.open()
        t2.markDetached()
        try {
            t2.write("AT\r".toByteArray(Charsets.US_ASCII))
            fail("expected detached")
        } catch (e: ObdException) {
            assertEquals(ObdErrorType.DEVICE_DETACHED, e.error.type)
            assertNotNull(e.error.recovery)
        }
        // Read after detach behaves as EOF instead of hanging.
        val afterDetach = t2.readUntilPrompt(100)
        assertTrue(afterDetach.eof)
        assertTrue(afterDetach.data.isEmpty())
        assertEquals(0, port2.written.size())
        assertEquals(1, io2.closeCalls)
    }

    @Test fun openFailuresAreClassifiedAndNeverReusable() = runBlocking {
        // Permission denied during initialisation.
        val deniedPort = FakePort().apply { initializeError = SecurityException("USB permission denied") }
        val deniedIo = FakeIo()
        val t1 = transport(deniedPort, deniedIo)
        try {
            t1.open()
            fail("expected permission denied")
        } catch (e: ObdException) {
            assertEquals(ObdErrorType.PERMISSION_DENIED, e.error.type)
            assertEquals(ConnectionStage.TRANSPORT_CONNECTING, e.error.stage)
            assertNotNull(e.error.recovery)
        }
        assertFalse(t1.isOpen)
        assertEquals(1, deniedIo.closeCalls)
        try {
            t1.open()
            fail("expected closed rejection")
        } catch (e: ObdException) {
            assertEquals(ObdErrorType.DISCONNECTED, e.error.type)
        }
        assertEquals(1, deniedPort.initializeCalls)

        // Unsupported chipset/protocol condition.
        val unsupportedPort = FakePort().apply { initializeError = UnsupportedOperationException("bad baud") }
        val t2 = transport(unsupportedPort, FakeIo())
        try {
            t2.open()
            fail("expected unsupported")
        } catch (e: ObdException) {
            assertEquals(ObdErrorType.UNSUPPORTED_ADAPTER, e.error.type)
            assertNotNull(e.error.recovery)
        }
        assertFalse(t2.isOpen)

        // Generic I/O failure during init.
        val brokenPort = FakePort().apply { initializeError = IOException("device gone") }
        val t3 = transport(brokenPort, FakeIo())
        try {
            t3.open()
            fail("expected connection failure")
        } catch (e: ObdException) {
            assertEquals(ObdErrorType.CONNECTION_FAILED, e.error.type)
            assertNotNull(e.error.recovery)
        }
        assertFalse(t3.isOpen)

        // Invalid baud is rejected before touching the port.
        val untouchedPort = FakePort()
        val t4 = transport(untouchedPort, FakeIo(), baudRate = 0)
        try {
            t4.open()
            fail("expected invalid baud")
        } catch (e: ObdException) {
            assertEquals(ObdErrorType.CONNECTION_FAILED, e.error.type)
            assertNotNull(e.error.recovery)
        }
        assertEquals(0, untouchedPort.initializeCalls)
    }

    @Test fun readAndWriteBeforeOpenAreDisconnected() = runBlocking {
        val t = transport(FakePort(), FakeIo())
        try {
            t.readUntilPrompt(10)
            fail("expected disconnected")
        } catch (e: ObdException) {
            assertEquals(ObdErrorType.DISCONNECTED, e.error.type)
            assertNotNull(e.error.recovery)
        }
        try {
            t.write(ByteArray(1))
            fail("expected disconnected")
        } catch (e: ObdException) {
            assertEquals(ObdErrorType.DISCONNECTED, e.error.type)
            assertNotNull(e.error.recovery)
        }
        // drain()/close() before open are safe no-ops.
        t.drain()
        t.close()
    }

    @Test fun realFtdiDriverDrivesTransportOverFakeUsbIo() = runBlocking {
        val descriptor = UsbSerialDeviceDescriptor(
            deviceName = "/dev/bus/usb/001/009",
            vendorId = 0x0403,
            productId = 0x6001,
            interfaces = listOf(
                UsbInterfaceDescriptor(
                    0, 0xFF, 0xFF, 0xFF,
                    listOf(
                        UsbEndpointDescriptor(0x81, UsbConstantsCompat.TYPE_BULK, 64),
                        UsbEndpointDescriptor(0x02, UsbConstantsCompat.TYPE_BULK, 64),
                    ),
                ),
            ),
            bcdDevice = 0x0700,
        )
        val port = UsbSerialDriverRegistry.findPort(descriptor)
        assertNotNull(port)
        val rx = ArrayDeque<ByteArray>()
        val tx = ByteArrayOutputStream()
        var closed = 0
        val io = object : UsbSerialIo {
            override fun controlTransfer(
                requestType: Int, request: Int, value: Int, index: Int,
                data: ByteArray?, length: Int, timeoutMs: Int,
            ): Int = when {
                data != null -> length
                else -> 0
            }

            override fun bulkTransfer(endpointAddress: Int, data: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
                if (endpointAddress and 0x80 != 0) {
                    val chunk = rx.pollFirst() ?: return -1
                    val n = minOf(length, chunk.size)
                    System.arraycopy(chunk, 0, data, offset, n)
                    return n
                }
                tx.write(data, offset, length)
                return length
            }

            override fun close() { closed++ }
        }
        val t = UsbSerialTransport(port!!, io, baudRate = 38400, ioDispatcher = Dispatchers.Unconfined)
        t.open()
        assertTrue(t.isOpen)
        t.write("010C\r".toByteArray(Charsets.US_ASCII))
        assertArrayEquals("010C\r".toByteArray(Charsets.US_ASCII), tx.toByteArray())
        // FTDI read path strips the 2-byte modem-status header: queue packets with header first.
        rx.add(byteArrayOf(0x01, 0x60) + "41 0C".toByteArray(Charsets.US_ASCII))
        rx.add(byteArrayOf(0x01, 0x60) + " 1A F8\r\r>".toByteArray(Charsets.US_ASCII))
        val result = t.readUntilPrompt(500)
        assertFalse(result.timedOut)
        assertEquals("41 0C 1A F8\r\r", result.data)
        t.close()
        assertEquals(1, closed)
    }
}
