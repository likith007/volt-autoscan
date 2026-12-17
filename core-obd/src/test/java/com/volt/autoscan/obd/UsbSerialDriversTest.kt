package com.volt.autoscan.obd

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class UsbSerialDriversTest {

    private data class ControlCall(
        val requestType: Int,
        val request: Int,
        val value: Int,
        val index: Int,
        val data: ByteArray?,
        val length: Int,
        val timeoutMs: Int,
    )

    private data class BulkCall(
        val endpointAddress: Int,
        val length: Int,
        val timeoutMs: Int,
    )

    private class RecordingUsbIo(
        var onControl: (ControlCall, ByteArray?) -> Int = { call, data ->
            when {
                call.requestType == 0xC0 -> {
                    // Device-to-host vendor read (CH34x status); leave zeros unless overridden.
                    call.length
                }
                call.request == 0x13 && call.length == 16 -> 16 // CP210x flow-control struct
                else -> 0
            }
        },
    ) : UsbSerialIo {
        val controls = mutableListOf<ControlCall>()
        val bulks = mutableListOf<BulkCall>()
        val written = mutableListOf<Byte>()
        val bulkInQueue = ArrayDeque<ByteArray>()
        var bulkOutChunkSize: Int? = null
        var bulkInResultOverride: Int? = null
        var closeCalls = 0

        override fun controlTransfer(
            requestType: Int,
            request: Int,
            value: Int,
            index: Int,
            data: ByteArray?,
            length: Int,
            timeoutMs: Int,
        ): Int {
            val call = ControlCall(requestType, request, value, index, data?.copyOf(length), length, timeoutMs)
            controls += call
            return onControl(call, data)
        }

        override fun bulkTransfer(
            endpointAddress: Int,
            data: ByteArray,
            offset: Int,
            length: Int,
            timeoutMs: Int,
        ): Int {
            bulks += BulkCall(endpointAddress, length, timeoutMs)
            if (endpointAddress and 0x80 != 0) {
                bulkInResultOverride?.let { return it }
                val chunk = bulkInQueue.removeFirstOrNull() ?: return -1
                val n = minOf(length, chunk.size)
                System.arraycopy(chunk, 0, data, offset, n)
                if (chunk.size > n) bulkInQueue.addFirst(chunk.copyOfRange(n, chunk.size))
                return n
            }
            val n = bulkOutChunkSize?.let { minOf(it, length) } ?: length
            for (i in 0 until n) written += data[offset + i]
            return n
        }

        override fun close() {
            closeCalls++
        }
    }

    private fun ep(address: Int, type: Int = UsbConstantsCompat.TYPE_BULK, maxPacket: Int = 64) =
        UsbEndpointDescriptor(address, type, maxPacket)

    private fun iface(
        id: Int,
        cls: Int,
        subclass: Int = 0,
        protocol: Int = 0,
        vararg endpoints: UsbEndpointDescriptor,
    ) = UsbInterfaceDescriptor(id, cls, subclass, protocol, endpoints.toList())

    private fun descriptor(
        vendorId: Int,
        productId: Int,
        vararg interfaces: UsbInterfaceDescriptor,
        bcdDevice: Int = 0,
    ) = UsbSerialDeviceDescriptor(
        deviceName = "/dev/bus/usb/001/002",
        vendorId = vendorId,
        productId = productId,
        interfaces = interfaces.toList(),
        bcdDevice = bcdDevice,
    )

    private fun cdcTwoInterface() = descriptor(
        0x1234, 0x5678,
        iface(0, UsbConstantsCompat.CLASS_COMM, UsbConstantsCompat.SUBCLASS_ACM, 1, ep(0x81, UsbConstantsCompat.TYPE_INTERRUPT, 16)),
        iface(1, UsbConstantsCompat.CLASS_CDC_DATA, 0, 0, ep(0x82, maxPacket = 64), ep(0x02, maxPacket = 64)),
    )

    private fun ftdiDescriptor(bcdDevice: Int = 0x0700) = descriptor(
        0x0403, 0x6001,
        iface(0, 0xFF, 0xFF, 0xFF, ep(0x81), ep(0x02)),
        bcdDevice = bcdDevice,
    )

    private fun cp210xDescriptor(interfaceId: Int = 2) = descriptor(
        0x10C4, 0xEA60,
        iface(interfaceId, 0xFF, 0, 0, ep(0x83), ep(0x03)),
    )

    private fun ch34xDescriptor() = descriptor(
        0x1A86, 0x7523,
        iface(0, 0xFF, 1, 2, ep(0x81, UsbConstantsCompat.TYPE_INTERRUPT, 8)),
        iface(1, 0xFF, 1, 2, ep(0x82), ep(0x02)),
    )

    @Test fun registryRecognisesImplementedChipsetsAndRejectsUnknownDevices() {
        assertEquals(UsbSerialChipsetId.CDC_ACM, UsbSerialDriverRegistry.chipsetFor(cdcTwoInterface()))
        assertEquals(UsbSerialChipsetId.FTDI, UsbSerialDriverRegistry.chipsetFor(ftdiDescriptor()))
        assertEquals(UsbSerialChipsetId.CP210X, UsbSerialDriverRegistry.chipsetFor(cp210xDescriptor()))
        assertEquals(UsbSerialChipsetId.CH34X, UsbSerialDriverRegistry.chipsetFor(ch34xDescriptor()))
        assertEquals(
            setOf(UsbSerialChipsetId.CDC_ACM, UsbSerialChipsetId.FTDI, UsbSerialChipsetId.CP210X, UsbSerialChipsetId.CH34X),
            UsbSerialDriverRegistry.knownChipsets().toSet(),
        )

        // Unknown VID/PID and unsupported interface layouts are never matched.
        val unknownVid = descriptor(0x9999, 0x0001, iface(0, 0xFF, endpoints = arrayOf(ep(0x81), ep(0x02))))
        assertEquals(UsbSerialChipsetId.UNKNOWN, UsbSerialDriverRegistry.chipsetFor(unknownVid))
        assertNull(UsbSerialDriverRegistry.findPort(unknownVid))
        assertEquals(CompatibilityStatus.UNSUPPORTED, UsbSerialDriverRegistry.compatibilityFor(unknownVid))

        assertEquals(UsbSerialChipsetId.UNKNOWN, UsbSerialDriverRegistry.chipsetFor(
            descriptor(0x0403, 0x9999, iface(0, 0xFF, endpoints = arrayOf(ep(0x81), ep(0x02))))
        ))
        assertEquals(UsbSerialChipsetId.UNKNOWN, UsbSerialDriverRegistry.chipsetFor(
            descriptor(0x0403, 0x6001, iface(0, 0xFF, endpoints = arrayOf(ep(0x81, UsbConstantsCompat.TYPE_INTERRUPT))))
        ))
        assertEquals(UsbSerialChipsetId.UNKNOWN, UsbSerialDriverRegistry.chipsetFor(
            descriptor(0x1234, 0x5678, iface(0, UsbConstantsCompat.CLASS_COMM, UsbConstantsCompat.SUBCLASS_ACM))
        ))
        assertEquals(UsbSerialChipsetId.UNKNOWN, UsbSerialDriverRegistry.chipsetFor(
            descriptor(0x1A86, 0x7523, iface(0, 0xFF))
        ))

        // No hardware is labelled TESTED; every implemented chipset is interface-level only.
        for (id in UsbSerialChipsetId.entries) {
            assertFalse("${id.name} must not claim TESTED", id.compatibility == CompatibilityStatus.TESTED)
            assertTrue(id.notes.isNotBlank())
        }
        assertEquals(CompatibilityStatus.COMPATIBLE_BY_INTERFACE, UsbSerialChipsetId.CDC_ACM.compatibility)
        assertEquals(CompatibilityStatus.COMPATIBLE_BY_INTERFACE, UsbSerialChipsetId.FTDI.compatibility)
        assertEquals(CompatibilityStatus.COMPATIBLE_BY_INTERFACE, UsbSerialChipsetId.CP210X.compatibility)
        assertEquals(CompatibilityStatus.COMPATIBLE_BY_INTERFACE, UsbSerialChipsetId.CH34X.compatibility)
        assertTrue(UsbSerialChipsetId.CH34X.notes.contains("clone", ignoreCase = true))
    }

    @Test fun cdcAcmTwoInterfaceInitialisesLineCodingHandshakeAndBulkIo() {
        val descriptor = cdcTwoInterface()
        val port = UsbSerialDriverRegistry.findPort(descriptor)
        assertNotNull(port)
        port!!
        assertEquals(UsbSerialChipsetId.CDC_ACM, port.chipset)
        assertEquals(0, port.controlInterfaceId)
        assertEquals(1, port.dataInterfaceId)
        assertEquals(listOf(0, 1), port.requiredInterfaceIds)
        assertEquals(0x82, port.bulkInAddress)
        assertEquals(0x02, port.bulkOutAddress)
        assertEquals(64, port.maxPacketSizeIn)
        assertEquals(64, port.maxPacketSizeOut)

        val io = RecordingUsbIo()
        port.initialize(io, 115200)
        assertEquals(2, io.controls.size)
        val lineCoding = io.controls[0]
        assertEquals(0x21, lineCoding.requestType)
        assertEquals(0x20, lineCoding.request)
        assertEquals(0, lineCoding.value)
        assertEquals(0, lineCoding.index)
        assertEquals(7, lineCoding.length)
        assertArrayEquals(byteArrayOf(0x00, 0xC2.toByte(), 0x01, 0x00, 0, 0, 8), lineCoding.data)
        assertEquals(5000, lineCoding.timeoutMs)
        val lineState = io.controls[1]
        assertEquals(0x21, lineState.requestType)
        assertEquals(0x22, lineState.request)
        assertEquals(0x03, lineState.value) // DTR | RTS
        assertEquals(0, lineState.index)
        assertNull(lineState.data)

        val tx = "ATZ\r".toByteArray(Charsets.US_ASCII)
        assertEquals(4, port.write(io, tx, 0, tx.size, 1200))
        assertEquals(0x02, io.bulks.last().endpointAddress)
        assertArrayEquals(tx, io.written.toByteArray())
        assertEquals(1200, io.bulks.last().timeoutMs)

        io.bulkInQueue += "OK\r".toByteArray(Charsets.US_ASCII)
        val buf = ByteArray(8)
        assertEquals(3, port.read(io, buf, 0, buf.size, 900))
        assertEquals(0x82, io.bulks.last().endpointAddress)
        assertArrayEquals("OK\r".toByteArray(Charsets.US_ASCII), buf.copyOfRange(0, 3))
        // Timeout/no data maps to 0 bytes, not an invented payload.
        assertEquals(0, port.read(io, buf, 0, buf.size, 900))

        port.close(io)
        val deassert = io.controls.last()
        assertEquals(0x22, deassert.request)
        assertEquals(0, deassert.value)
        try {
            port.initialize(io, 0)
            fail("expected invalid baud")
        } catch (e: IllegalArgumentException) {
            // expected
        }
    }

    @Test fun cdcAcmSingleInterfaceFallbackUsesCommInterfaceForControlAndBulkEndpoints() {
        val descriptor = descriptor(
            0x1234, 0x5678,
            iface(3, UsbConstantsCompat.CLASS_COMM, UsbConstantsCompat.SUBCLASS_ACM, 0, ep(0x84), ep(0x04)),
        )
        val port = UsbSerialDriverRegistry.findPort(descriptor)
        assertNotNull(port)
        port!!
        assertEquals(UsbSerialChipsetId.CDC_ACM, port.chipset)
        assertEquals(3, port.controlInterfaceId)
        assertEquals(3, port.dataInterfaceId)
        assertEquals(listOf(3), port.requiredInterfaceIds)
        assertEquals(0x84, port.bulkInAddress)
        assertEquals(0x04, port.bulkOutAddress)

        val io = RecordingUsbIo()
        port.initialize(io, 38400)
        assertEquals(2, io.controls.size)
        assertEquals(3, io.controls[0].index)
        assertArrayEquals(byteArrayOf(0x00, 0x96.toByte(), 0x00, 0x00, 0, 0, 8), io.controls[0].data)
        assertEquals(3, io.controls[1].index)
        assertEquals(0x0303, 3 or 0x0300) // readability; value checked below
        assertEquals(0x03, io.controls[1].value)
    }

    @Test fun ftdiInitialisesPortSequenceEncodesBaudAndStripsTwoByteHeader() {
        val descriptor = ftdiDescriptor(bcdDevice = 0x0700)
        val port = UsbSerialDriverRegistry.findPort(descriptor)
        assertNotNull(port)
        port!!
        assertEquals(UsbSerialChipsetId.FTDI, port.chipset)
        assertEquals(listOf(0), port.requiredInterfaceIds)
        assertEquals(0, port.controlInterfaceId)
        assertEquals(0, port.dataInterfaceId)

        val io = RecordingUsbIo()
        port.initialize(io, 38400)
        assertEquals(6, io.controls.size)
        val expected = listOf(
            Triple(0, 0x0000, 1),
            Triple(1, 0x0303, 1),
            Triple(2, 0x0000, 1),
            Triple(3, 0xC04E, 1), // 38400 baud, port index 1 when baudRateWithPort
            Triple(4, 0x0008, 1), // 8N1
            Triple(9, 16, 1),     // latency timer
        )
        for (i in expected.indices) {
            val c = io.controls[i]
            assertEquals(0x40, c.requestType)
            assertEquals(expected[i].first, c.request)
            assertEquals(expected[i].second, c.value)
            assertEquals(expected[i].third, c.index)
            assertNull(c.data)
        }

        // Older single-interface device (bcd high byte 6) omits the port index bits in SET_BAUD_RATE.
        val olderIo = RecordingUsbIo()
        UsbSerialDriverRegistry.findPort(ftdiDescriptor(bcdDevice = 0x0600))!!.initialize(olderIo, 38400)
        assertEquals(0xC04E, olderIo.controls[3].value)
        assertEquals(0, olderIo.controls[3].index)
        assertEquals(1, olderIo.controls[0].index)

        // Read strips FTDI's 2-byte modem-status header and honours destination offset/length.
        io.bulkInQueue += byteArrayOf(0x01, 0x60, 0x41, 0x0C, 0x3E)
        val buf = ByteArray(16)
        val n = port.read(io, buf, 2, 10, 500)
        assertEquals(3, n)
        assertArrayEquals(byteArrayOf(0x41, 0x0C, 0x3E), buf.copyOfRange(2, 5))
        val call = io.bulks.last()
        assertEquals(0x81, call.endpointAddress)
        assertEquals(12, call.length) // length + 2 header bytes, bounded by maxPacketSizeIn
        assertEquals(500, call.timeoutMs)

        // A one-byte packet cannot contain the 2-byte status header -> I/O error, never misparsed data.
        io.bulkInQueue += byteArrayOf(0x01)
        try {
            port.read(io, buf, 0, buf.size, 500)
            fail("expected short-header IOException")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("header"))
        }
        // Timeout (-1 from bulk IN) maps to 0 bytes.
        assertEquals(0, port.read(io, buf, 0, buf.size, 500))
        // Header-only packet maps to 0 payload bytes.
        io.bulkInQueue += byteArrayOf(0x01, 0x60)
        assertEquals(0, port.read(io, buf, 0, buf.size, 500))

        // Partial bulk writes are passed through to caller for the transport to continue.
        io.bulkOutChunkSize = 2
        val data = byteArrayOf(1, 2, 3, 4, 5)
        assertEquals(2, port.write(io, data, 0, data.size, 700))
        assertEquals(0x02, io.bulks.last().endpointAddress)

        try {
            port.initialize(io, 4_000_000)
            fail("expected unsupported baud")
        } catch (e: UnsupportedOperationException) {
            // expected
        }
        try {
            port.initialize(io, 1)
            fail("expected unsupported baud")
        } catch (e: UnsupportedOperationException) {
            // expected
        }
    }

    @Test fun cp21xxInitialisesVendorSequenceWithFlowStructAndInterfaceIndex() {
        val port = UsbSerialDriverRegistry.findPort(cp210xDescriptor(interfaceId = 2))
        assertNotNull(port)
        port!!
        assertEquals(UsbSerialChipsetId.CP210X, port.chipset)
        assertEquals(2, port.controlInterfaceId)
        assertEquals(2, port.dataInterfaceId)
        assertEquals(listOf(2), port.requiredInterfaceIds)

        val io = RecordingUsbIo()
        port.initialize(io, 921600)
        assertEquals(6, io.controls.size)
        val calls = io.controls
        assertTrue(calls.all { it.requestType == 0x41 && it.index == 2 })
        assertEquals(0x00, calls[0].request); assertEquals(1, calls[0].value)
        assertEquals(0x07, calls[1].request); assertEquals(0x0303, calls[1].value)
        assertEquals(0x13, calls[2].request); assertEquals(16, calls[2].length)
        val flow = calls[2].data!!
        assertEquals(0x01, flow[0].toInt())
        assertEquals(0x40, flow[4].toInt())
        for (i in flow.indices) if (i != 0 && i != 4) assertEquals(0, flow[i].toInt())
        assertEquals(0x1E, calls[3].request)
        assertArrayEquals(byteArrayOf(0x00, 0x10, 0x0E, 0x00), calls[3].data)
        assertEquals(0x03, calls[4].request); assertEquals(0x0800, calls[4].value) // 8N1
        assertEquals(0x07, calls[5].request); assertEquals(0x0303, calls[5].value)

        port.close(io)
        val disable = io.controls.last()
        assertEquals(0x00, disable.request)
        assertEquals(0, disable.value)
        assertEquals(2, disable.index)

        // Control failures are surfaced as IOException; invalid baud rejected before any transfer.
        val failIo = RecordingUsbIo(onControl = { call, _ -> if (call.request == 0x00) -1 else 0 })
        try {
            port.initialize(failIo, 115200)
            fail("expected enable failure")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("enable"))
        }
        val shortFlowIo = RecordingUsbIo(onControl = { call, _ -> if (call.request == 0x13) 15 else 0 })
        try {
            port.initialize(shortFlowIo, 115200)
            fail("expected flow failure")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("flow"))
        }
        try {
            port.initialize(RecordingUsbIo(), 0)
            fail("expected invalid baud")
        } catch (e: IllegalArgumentException) {
            // expected
        }
    }

    @Test fun ch34xClaimsAllInterfacesUsesLastBulkInterfaceAndVendorSequence() {
        val port = UsbSerialDriverRegistry.findPort(ch34xDescriptor())
        assertNotNull(port)
        port!!
        assertEquals(UsbSerialChipsetId.CH34X, port.chipset)
        assertEquals(1, port.dataInterfaceId)
        assertEquals(1, port.controlInterfaceId)
        assertEquals(listOf(1, 0), port.requiredInterfaceIds)
        assertEquals(0x82, port.bulkInAddress)
        assertEquals(0x02, port.bulkOutAddress)

        val io = RecordingUsbIo()
        port.initialize(io, 921600)
        assertEquals(13, io.controls.size)
        // #1 status read 0x5F
        assertEquals(0xC0, io.controls[0].requestType)
        assertEquals(0x5F, io.controls[0].request)
        assertEquals(2, io.controls[0].length)
        // #2 vendor enable
        assertEquals(0x40, io.controls[1].requestType); assertEquals(0xA1, io.controls[1].request)
        // #3/#4 baud special case 921600: 0x1312 / 0xF387, 0x0F2C / 0x00
        assertEquals(0x9A, io.controls[2].request); assertEquals(0x1312, io.controls[2].value); assertEquals(0xF387, io.controls[2].index)
        assertEquals(0x9A, io.controls[3].request); assertEquals(0x0F2C, io.controls[3].value); assertEquals(0x0000, io.controls[3].index)
        // #5 status 0x95/0x2518, #6 line control
        assertEquals(0x95, io.controls[4].request); assertEquals(0x2518, io.controls[4].value)
        assertEquals(0x9A, io.controls[5].request); assertEquals(0x2518, io.controls[5].value); assertEquals(0xC3, io.controls[5].index)
        // #7 status 0x95/0x0706, #8 handshake, #9/#10 baud repeat
        assertEquals(0x95, io.controls[6].request); assertEquals(0x0706, io.controls[6].value)
        assertEquals(0xA1, io.controls[7].request); assertEquals(0x501F, io.controls[7].value); assertEquals(0xD90A, io.controls[7].index)
        assertEquals(0x1312, io.controls[8].value); assertEquals(0xF387, io.controls[8].index)
        assertEquals(0x0F2C, io.controls[9].value); assertEquals(0x0000, io.controls[9].index)
        // #11 DTR/RTS deasserted (bit-inverted mask), #12 status, #13 flow disabled
        assertEquals(0xA4, io.controls[10].request); assertEquals(0xFFFF, io.controls[10].value)
        assertEquals(0x95, io.controls[11].request); assertEquals(0x0706, io.controls[11].value)
        assertEquals(0x9A, io.controls[12].request); assertEquals(0x2727, io.controls[12].value); assertEquals(0x0000, io.controls[12].index)

        // Unexpected status response aborts initialisation with IOException.
        val badStatusIo = RecordingUsbIo(onControl = { call, data ->
            if (call.request == 0x5F && data != null) {
                data[1] = 0x55
                data.size
            } else call.length
        })
        try {
            port.initialize(badStatusIo, 38400)
            fail("expected status mismatch")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("unexpected response"))
        }
        try {
            port.initialize(RecordingUsbIo(), 1)
            fail("expected unsupported baud")
        } catch (e: UnsupportedOperationException) {
            // expected
        }
    }

    @Test fun bulkWriteFailureIsReportedAsIoException() {
        val port = UsbSerialDriverRegistry.findPort(ftdiDescriptor())!!
        val io = RecordingUsbIo()
        io.bulkOutChunkSize = null
        // Override by returning a negative result through a tiny custom UsbSerialIo.
        val failing = object : UsbSerialIo {
            override fun controlTransfer(requestType: Int, request: Int, value: Int, index: Int, data: ByteArray?, length: Int, timeoutMs: Int) = 0
            override fun bulkTransfer(endpointAddress: Int, data: ByteArray, offset: Int, length: Int, timeoutMs: Int) = -1
            override fun close() {}
        }
        try {
            port.write(failing, ByteArray(4), 0, 4, 100)
            fail("expected write failure")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("write failed"))
        }
        // Zero-length operations are no-ops and do not touch the device.
        assertEquals(0, port.write(io, ByteArray(0), 0, 0, 100))
        assertEquals(0, port.read(io, ByteArray(0), 0, 0, 100))
        assertTrue(io.bulks.isEmpty())
    }
}
