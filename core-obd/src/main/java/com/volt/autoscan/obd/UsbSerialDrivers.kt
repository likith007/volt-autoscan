package com.volt.autoscan.obd

import java.io.IOException

/**
 * Pure-Java USB serial chipset drivers. Protocol constants/sequences are based on public chip
 * documentation and the MIT-licensed usb-serial-for-android reference implementation (see
 * THIRD_PARTY_NOTICES.md). No native libraries are used, so all ABIs (including armeabi-v7a)
 * are supported. Hardware paths are NOT VERIFIED without physical adapter testing.
 */
private abstract class BaseUsbSerialPort(
    override val chipset: UsbSerialChipsetId,
    override val descriptor: UsbSerialDeviceDescriptor,
    override val dataInterfaceId: Int,
    controlInterfaceId: Int,
    val inEndpoint: UsbEndpointDescriptor,
    val outEndpoint: UsbEndpointDescriptor,
    extraInterfaceIds: List<Int> = emptyList(),
) : UsbSerialPort {
    override val controlInterfaceId: Int = controlInterfaceId
    override val requiredInterfaceIds: List<Int> = (listOf(controlInterfaceId, dataInterfaceId) + extraInterfaceIds).distinct()
    override val bulkInAddress: Int get() = inEndpoint.address
    override val bulkOutAddress: Int get() = outEndpoint.address
    override val maxPacketSizeIn: Int get() = inEndpoint.maxPacketSize.coerceAtLeast(1)
    override val maxPacketSizeOut: Int get() = outEndpoint.maxPacketSize.coerceAtLeast(1)

    protected fun controlOut(
        io: UsbSerialIo,
        requestType: Int,
        request: Int,
        value: Int,
        index: Int,
        timeoutMs: Int = CONTROL_TIMEOUT_MS,
    ): Int = io.controlTransfer(requestType, request, value, index, null, 0, timeoutMs)

    protected fun controlIn(
        io: UsbSerialIo,
        requestType: Int,
        request: Int,
        value: Int,
        index: Int,
        data: ByteArray,
        timeoutMs: Int = CONTROL_TIMEOUT_MS,
    ): Int = io.controlTransfer(requestType, request, value, index, data, data.size, timeoutMs)

    protected fun requireControlOk(result: Int, what: String) {
        if (result < 0) throw IOException("$what failed (control transfer result=$result)")
    }

    override fun read(io: UsbSerialIo, buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
        if (length <= 0) return 0
        val n = io.bulkTransfer(bulkInAddress, buffer, offset, length, timeoutMs)
        return if (n < 0) 0 else n
    }

    override fun write(io: UsbSerialIo, data: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
        if (length <= 0) return 0
        val n = io.bulkTransfer(bulkOutAddress, data, offset, length, timeoutMs)
        if (n < 0) throw IOException("${chipset.displayName} bulk write failed (result=$n)")
        return n
    }

    override fun close(io: UsbSerialIo) {}

    companion object {
        const val CONTROL_TIMEOUT_MS = 5000
    }
}

// ---------------------------------------------------------------------------------------------
// CDC ACM (USB Communications Device Class, Abstract Control Model)
// ---------------------------------------------------------------------------------------------
object CdcAcmSerialDriver : UsbSerialDriver {
    override val chipset: UsbSerialChipsetId = UsbSerialChipsetId.CDC_ACM

    private const val REQTYPE_CLASS_INTERFACE_OUT = 0x21
    private const val SET_LINE_CODING = 0x20
    private const val SET_CONTROL_LINE_STATE = 0x22
    private const val LINE_STATE_DTR_RTS = 0x03

    private class Port(
        descriptor: UsbSerialDeviceDescriptor,
        controlInterfaceId: Int,
        dataInterfaceId: Int,
        inEp: UsbEndpointDescriptor,
        outEp: UsbEndpointDescriptor,
    ) : BaseUsbSerialPort(chipset, descriptor, dataInterfaceId, controlInterfaceId, inEp, outEp) {
        override fun initialize(io: UsbSerialIo, baudRate: Int) {
            if (baudRate <= 0) throw IllegalArgumentException("Invalid baud rate: $baudRate")
            val lineCoding = byteArrayOf(
                (baudRate and 0xFF).toByte(),
                ((baudRate shr 8) and 0xFF).toByte(),
                ((baudRate shr 16) and 0xFF).toByte(),
                ((baudRate shr 24) and 0xFF).toByte(),
                0, // 1 stop bit
                0, // no parity
                8, // 8 data bits
            )
            val r1 = io.controlTransfer(REQTYPE_CLASS_INTERFACE_OUT, SET_LINE_CODING, 0, controlInterfaceId, lineCoding, lineCoding.size, CONTROL_TIMEOUT_MS)
            if (r1 < 0) throw IOException("CDC ACM SET_LINE_CODING failed (result=$r1)")
            val r2 = controlOut(io, REQTYPE_CLASS_INTERFACE_OUT, SET_CONTROL_LINE_STATE, LINE_STATE_DTR_RTS, controlInterfaceId)
            if (r2 < 0) throw IOException("CDC ACM SET_CONTROL_LINE_STATE failed (result=$r2)")
        }

        override fun close(io: UsbSerialIo) {
            runCatching { controlOut(io, REQTYPE_CLASS_INTERFACE_OUT, SET_CONTROL_LINE_STATE, 0, controlInterfaceId) }
        }
    }

    override fun findPort(descriptor: UsbSerialDeviceDescriptor): UsbSerialPort? {
        val commInterfaces = descriptor.interfaces.filter {
            it.interfaceClass == UsbConstantsCompat.CLASS_COMM && it.subclass == UsbConstantsCompat.SUBCLASS_ACM
        }
        val dataInterfaces = descriptor.interfaces.filter { it.interfaceClass == UsbConstantsCompat.CLASS_CDC_DATA }
        // Standard two-interface CDC ACM layout: COMM control + CDC_DATA bulk endpoints.
        for (comm in commInterfaces) {
            val data = dataInterfaces.firstOrNull { it.bulkEndpoints() != null } ?: continue
            val (inEp, outEp) = data.bulkEndpoints() ?: continue
            return Port(descriptor, comm.interfaceId, data.interfaceId, inEp, outEp)
        }
        // Single-interface "castrated" ACM layout with bulk endpoints on the COMM interface.
        for (comm in commInterfaces) {
            val (inEp, outEp) = comm.bulkEndpoints() ?: continue
            return Port(descriptor, comm.interfaceId, comm.interfaceId, inEp, outEp)
        }
        return null
    }
}

// ---------------------------------------------------------------------------------------------
// FTDI FT232R / FT2232H / FT4232H / FT232H / FT231X
// ---------------------------------------------------------------------------------------------
object FtdiSerialDriver : UsbSerialDriver {
    override val chipset: UsbSerialChipsetId = UsbSerialChipsetId.FTDI
    private const val VENDOR_FTDI = 0x0403
    private val PRODUCT_IDS = setOf(0x6001, 0x6010, 0x6011, 0x6014, 0x6015)

    private const val REQTYPE_VENDOR_OUT = 0x40
    private const val REQUEST_RESET = 0
    private const val REQUEST_MODEM_CONTROL = 1
    private const val REQUEST_FLOW_CONTROL = 2
    private const val REQUEST_SET_BAUD_RATE = 3
    private const val REQUEST_SET_DATA = 4
    private const val REQUEST_SET_LATENCY_TIMER = 9
    private const val RESET_ALL = 0
    private const val MODEM_DTR_ENABLE = 0x0101
    private const val MODEM_RTS_ENABLE = 0x0202
    private const val READ_HEADER_LENGTH = 2

    private class Port(
        descriptor: UsbSerialDeviceDescriptor,
        dataInterfaceId: Int,
        inEp: UsbEndpointDescriptor,
        outEp: UsbEndpointDescriptor,
    ) : BaseUsbSerialPort(chipset, descriptor, dataInterfaceId, dataInterfaceId, inEp, outEp) {
        private val portIndex: Int = dataInterfaceId + 1
        private val baudRateWithPort: Boolean =
            ((descriptor.bcdDevice shr 8) and 0xFF) in 7..9 || descriptor.interfaces.size > 1

        private fun requireZero(result: Int, what: String) {
            if (result != 0) throw IOException("FTDI $what failed (result=$result)")
        }

        private fun encodeBaudRate(baudRate: Int): Pair<Int, Int> {
            if (baudRate <= 0) throw IllegalArgumentException("Invalid baud rate: $baudRate")
            if (baudRate > 3_500_000) throw UnsupportedOperationException("Baud rate too high: $baudRate")
            val divisor: Int
            val subdivisor: Int
            val effective: Int
            if (baudRate >= 2_500_000) {
                divisor = 0
                subdivisor = 0
                effective = 3_000_000
            } else if (baudRate >= 1_750_000) {
                divisor = 1
                subdivisor = 0
                effective = 2_000_000
            } else {
                var d = (24_000_000 shl 1) / baudRate
                d = (d + 1) shr 1
                subdivisor = d and 0x07
                divisor = d shr 3
                if (divisor > 0x3FFF) throw UnsupportedOperationException("Baud rate too low: $baudRate")
                val raw = (24_000_000 shl 1) / ((divisor shl 3) + subdivisor)
                effective = (raw + 1) shr 1
            }
            val error = kotlin.math.abs(1.0 - effective.toDouble() / baudRate)
            if (error >= 0.031) throw UnsupportedOperationException("Baud rate deviation too high: $baudRate")
            var value = divisor
            var index = 0
            when (subdivisor) {
                0 -> Unit
                4 -> value = value or 0x4000
                2 -> value = value or 0x8000
                1 -> value = value or 0xC000
                3 -> index = index or 1
                5 -> { value = value or 0x4000; index = index or 1 }
                6 -> { value = value or 0x8000; index = index or 1 }
                7 -> { value = value or 0xC000; index = index or 1 }
            }
            if (baudRateWithPort) {
                index = (index shl 8) or portIndex
            }
            return value to index
        }

        override fun initialize(io: UsbSerialIo, baudRate: Int) {
            val baud = encodeBaudRate(baudRate)
            val index = portIndex
            requireZero(controlOut(io, REQTYPE_VENDOR_OUT, REQUEST_RESET, RESET_ALL, index), "reset")
            requireZero(
                controlOut(io, REQTYPE_VENDOR_OUT, REQUEST_MODEM_CONTROL, MODEM_DTR_ENABLE or MODEM_RTS_ENABLE, index),
                "modem control"
            )
            requireZero(controlOut(io, REQTYPE_VENDOR_OUT, REQUEST_FLOW_CONTROL, 0, index), "flow control")
            requireZero(controlOut(io, REQTYPE_VENDOR_OUT, REQUEST_SET_BAUD_RATE, baud.first, baud.second), "baud rate")
            requireZero(controlOut(io, REQTYPE_VENDOR_OUT, REQUEST_SET_DATA, 0x0008, index), "data format")
            requireZero(controlOut(io, REQTYPE_VENDOR_OUT, REQUEST_SET_LATENCY_TIMER, 16, index), "latency timer")
        }

        override fun read(io: UsbSerialIo, buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
            if (length <= 0) return 0
            val requestSize = minOf(maxPacketSizeIn, length + READ_HEADER_LENGTH).coerceAtLeast(READ_HEADER_LENGTH + 1)
            val packet = ByteArray(requestSize)
            val n = io.bulkTransfer(bulkInAddress, packet, 0, packet.size, timeoutMs)
            if (n < 0) return 0
            if (n == 0) return 0
            if (n < READ_HEADER_LENGTH) throw IOException("FTDI packet shorter than 2-byte modem status header (n=$n)")
            val payload = n - READ_HEADER_LENGTH
            if (payload == 0) return 0
            val toCopy = minOf(payload, length)
            System.arraycopy(packet, READ_HEADER_LENGTH, buffer, offset, toCopy)
            return toCopy
        }
    }

    override fun findPort(descriptor: UsbSerialDeviceDescriptor): UsbSerialPort? {
        if (descriptor.vendorId != VENDOR_FTDI || descriptor.productId !in PRODUCT_IDS) return null
        for (iface in descriptor.interfaces) {
            val (inEp, outEp) = iface.bulkEndpoints() ?: continue
            return Port(descriptor, iface.interfaceId, inEp, outEp)
        }
        return null
    }
}

// ---------------------------------------------------------------------------------------------
// Silicon Labs CP210x (CP2101/2/3/4/5/8/9)
// ---------------------------------------------------------------------------------------------
object Cp21xxSerialDriver : UsbSerialDriver {
    override val chipset: UsbSerialChipsetId = UsbSerialChipsetId.CP210X
    private const val VENDOR_SILABS = 0x10C4
    private val PRODUCT_IDS = setOf(0xEA60, 0xEA70, 0xEA71)
    private const val REQTYPE_VENDOR_OUT = 0x41
    private const val REQUEST_IFC_ENABLE = 0x00
    private const val REQUEST_SET_LINE_CTL = 0x03
    private const val REQUEST_SET_MHS = 0x07
    private const val REQUEST_SET_FLOW = 0x13
    private const val REQUEST_SET_BAUD_RATE = 0x1E
    private const val UART_ENABLE = 0x0001
    private const val UART_DISABLE = 0x0000
    private const val MHS_DTR_ENABLE = 0x0101
    private const val MHS_RTS_ENABLE = 0x0202
    private const val LINE_CTL_8N1 = 0x0800

    private class Port(
        descriptor: UsbSerialDeviceDescriptor,
        interfaceId: Int,
        inEp: UsbEndpointDescriptor,
        outEp: UsbEndpointDescriptor,
    ) : BaseUsbSerialPort(chipset, descriptor, interfaceId, interfaceId, inEp, outEp) {
        private fun setConfigSingle(io: UsbSerialIo, request: Int, value: Int): Int =
            io.controlTransfer(REQTYPE_VENDOR_OUT, request, value, dataInterfaceId, null, 0, CONTROL_TIMEOUT_MS)

        override fun initialize(io: UsbSerialIo, baudRate: Int) {
            if (baudRate <= 0) throw IllegalArgumentException("Invalid baud rate: $baudRate")
            requireControlOk(setConfigSingle(io, REQUEST_IFC_ENABLE, UART_ENABLE), "CP210x interface enable")
            requireControlOk(setConfigSingle(io, REQUEST_SET_MHS, MHS_DTR_ENABLE or MHS_RTS_ENABLE), "CP210x modem control")
            // 16-byte flow-control structure: no hardware/software flow control, DTR/RTS asserted.
            val flow = ByteArray(16)
            flow[0] = 0x01 // DTR
            flow[4] = 0x40 // RTS
            val rFlow = io.controlTransfer(REQTYPE_VENDOR_OUT, REQUEST_SET_FLOW, 0, dataInterfaceId, flow, flow.size, CONTROL_TIMEOUT_MS)
            if (rFlow != flow.size) throw IOException("CP210x flow control failed (result=$rFlow)")
            val baud = byteArrayOf(
                (baudRate and 0xFF).toByte(),
                ((baudRate shr 8) and 0xFF).toByte(),
                ((baudRate shr 16) and 0xFF).toByte(),
                ((baudRate shr 24) and 0xFF).toByte(),
            )
            val rBaud = io.controlTransfer(REQTYPE_VENDOR_OUT, REQUEST_SET_BAUD_RATE, 0, dataInterfaceId, baud, baud.size, CONTROL_TIMEOUT_MS)
            if (rBaud < 0) throw IOException("CP210x set baud rate failed (result=$rBaud)")
            requireControlOk(setConfigSingle(io, REQUEST_SET_LINE_CTL, LINE_CTL_8N1), "CP210x line control")
            requireControlOk(setConfigSingle(io, REQUEST_SET_MHS, MHS_DTR_ENABLE or MHS_RTS_ENABLE), "CP210x modem control")
        }

        override fun close(io: UsbSerialIo) {
            runCatching { setConfigSingle(io, REQUEST_IFC_ENABLE, UART_DISABLE) }
        }
    }

    override fun findPort(descriptor: UsbSerialDeviceDescriptor): UsbSerialPort? {
        if (descriptor.vendorId != VENDOR_SILABS || descriptor.productId !in PRODUCT_IDS) return null
        for (iface in descriptor.interfaces) {
            val (inEp, outEp) = iface.bulkEndpoints() ?: continue
            return Port(descriptor, iface.interfaceId, inEp, outEp)
        }
        return null
    }
}

// ---------------------------------------------------------------------------------------------
// WCH CH340 / CH341A
// ---------------------------------------------------------------------------------------------
object Ch34xSerialDriver : UsbSerialDriver {
    override val chipset: UsbSerialChipsetId = UsbSerialChipsetId.CH34X
    private const val VENDOR_QINHENG = 0x1A86
    private val PRODUCT_IDS = setOf(0x7523, 0x5523)
    private const val REQTYPE_VENDOR_OUT = 0x40
    private const val REQTYPE_VENDOR_IN = 0xC0
    private const val LCR_ENABLE_RX = 0x80
    private const val LCR_ENABLE_TX = 0x40
    private const val LCR_CS8 = 0x03
    private const val SCL_DTR = 0x20
    private const val SCL_RTS = 0x40

    private class Port(
        descriptor: UsbSerialDeviceDescriptor,
        dataInterfaceId: Int,
        inEp: UsbEndpointDescriptor,
        outEp: UsbEndpointDescriptor,
    ) : BaseUsbSerialPort(
        chipset, descriptor, dataInterfaceId, dataInterfaceId, inEp, outEp,
        extraInterfaceIds = descriptor.interfaces.map { it.interfaceId },
    ) {
        private fun controlOutReq(io: UsbSerialIo, request: Int, value: Int, index: Int): Int =
            io.controlTransfer(REQTYPE_VENDOR_OUT, request, value, index, null, 0, CONTROL_TIMEOUT_MS)

        private fun controlInReq(io: UsbSerialIo, request: Int, value: Int, index: Int, data: ByteArray): Int =
            io.controlTransfer(REQTYPE_VENDOR_IN, request, value, index, data, data.size, CONTROL_TIMEOUT_MS)

        private fun checkState(io: UsbSerialIo, msg: String, request: Int, value: Int, expected: IntArray) {
            val buffer = ByteArray(expected.size)
            val ret = controlInReq(io, request, value, 0, buffer)
            if (ret < 0) throw IOException("CH34x failed command [$msg] (result=$ret)")
            if (ret != expected.size) throw IOException("CH34x expected ${expected.size} bytes, got $ret [$msg]")
            for (i in expected.indices) {
                if (expected[i] == -1) continue
                val current = buffer[i].toInt() and 0xFF
                if (current != expected[i]) {
                    throw IOException("CH34x unexpected response 0x${current.toString(16)} for [$msg]")
                }
            }
        }

        private fun setBaudRate(io: UsbSerialIo, baudRate: Int) {
            if (baudRate <= 0) throw IllegalArgumentException("Invalid baud rate: $baudRate")
            val factor: Long
            val divisor: Long
            if (baudRate == 921_600) {
                divisor = 7
                factor = 0xF300
            } else if (baudRate == 307_200) {
                divisor = 7
                factor = 0xD900
            } else {
                val baudBaseFactor = 1_532_620_800L
                var f = baudBaseFactor / baudRate
                var d = 3
                while (f > 0xFFF0 && d > 0) {
                    f = f shr 3
                    d--
                }
                if (f > 0xFFF0) throw UnsupportedOperationException("Unsupported CH34x baud rate: $baudRate")
                factor = 0x10000 - f
                divisor = d.toLong()
            }
            val div = divisor or 0x0080 // CH341A needs this bit set to avoid waiting for a full buffer
            val val1 = ((factor and 0xFF00) or div).toInt() and 0xFFFF
            val val2 = (factor and 0xFF).toInt() and 0xFF
            if (controlOutReq(io, 0x9A, 0x1312, val1) < 0) throw IOException("CH34x failed to set baud rate #1")
            if (controlOutReq(io, 0x9A, 0x0F2C, val2) < 0) throw IOException("CH34x failed to set baud rate #2")
        }

        private fun setDtrRts(io: UsbSerialIo, dtr: Boolean, rts: Boolean) {
            val mask = (if (dtr) SCL_DTR else 0) or (if (rts) SCL_RTS else 0)
            val value = mask.inv() and 0xFFFF
            if (controlOutReq(io, 0xA4, value, 0) < 0) throw IOException("CH34x failed to set DTR/RTS")
        }

        override fun initialize(io: UsbSerialIo, baudRate: Int) {
            checkState(io, "init #1", 0x5F, 0, intArrayOf(-1, 0x00))
            if (controlOutReq(io, 0xA1, 0, 0) < 0) throw IOException("CH34x init failed: #2")
            setBaudRate(io, baudRate)
            checkState(io, "init #4", 0x95, 0x2518, intArrayOf(-1, 0x00))
            if (controlOutReq(io, 0x9A, 0x2518, LCR_ENABLE_RX or LCR_ENABLE_TX or LCR_CS8) < 0) {
                throw IOException("CH34x init failed: #5")
            }
            checkState(io, "init #6", 0x95, 0x0706, intArrayOf(-1, -1))
            if (controlOutReq(io, 0xA1, 0x501F, 0xD90A) < 0) throw IOException("CH34x init failed: #7")
            setBaudRate(io, baudRate)
            setDtrRts(io, dtr = false, rts = false)
            checkState(io, "init #10", 0x95, 0x0706, intArrayOf(-1, -1))
            if (controlOutReq(io, 0x9A, 0x2727, 0x0000) < 0) throw IOException("CH34x failed to disable flow control")
        }
    }

    override fun findPort(descriptor: UsbSerialDeviceDescriptor): UsbSerialPort? {
        if (descriptor.vendorId != VENDOR_QINHENG || descriptor.productId !in PRODUCT_IDS) return null
        for (iface in descriptor.interfaces.reversed()) {
            val (inEp, outEp) = iface.bulkEndpoints() ?: continue
            return Port(descriptor, iface.interfaceId, inEp, outEp)
        }
        return null
    }
}
