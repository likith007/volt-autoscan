package com.volt.autoscan.obd

/** USB constants duplicated here so pure JVM driver tests do not depend on Android framework classes. */
object UsbConstantsCompat {
    const val DIR_IN = 0x80
    const val DIR_OUT = 0x00
    const val TYPE_BULK = 2
    const val TYPE_INTERRUPT = 3
    const val CLASS_COMM = 0x02
    const val CLASS_CDC_DATA = 0x0A
    const val SUBCLASS_ACM = 0x02
}

data class UsbEndpointDescriptor(
    val address: Int,
    val type: Int,
    val maxPacketSize: Int,
) {
    val isIn: Boolean get() = address and UsbConstantsCompat.DIR_IN != 0
    val isOut: Boolean get() = !isIn
    val isBulk: Boolean get() = type == UsbConstantsCompat.TYPE_BULK
    val isInterrupt: Boolean get() = type == UsbConstantsCompat.TYPE_INTERRUPT
}

data class UsbInterfaceDescriptor(
    val interfaceId: Int,
    val interfaceClass: Int,
    val subclass: Int,
    val protocol: Int,
    val endpoints: List<UsbEndpointDescriptor>,
) {
    fun bulkEndpoints(): Pair<UsbEndpointDescriptor, UsbEndpointDescriptor>? {
        val inEp = endpoints.firstOrNull { it.isBulk && it.isIn } ?: return null
        val outEp = endpoints.firstOrNull { it.isBulk && it.isOut } ?: return null
        return inEp to outEp
    }
}

data class UsbSerialDeviceDescriptor(
    val deviceName: String,
    val vendorId: Int,
    val productId: Int,
    val interfaces: List<UsbInterfaceDescriptor>,
    val bcdDevice: Int = 0,
    val manufacturerName: String? = null,
    val productName: String? = null,
)

/** Low-level USB transfer abstraction implemented by Android UsbDeviceConnection in the app. */
interface UsbSerialIo {
    fun controlTransfer(
        requestType: Int,
        request: Int,
        value: Int,
        index: Int,
        data: ByteArray?,
        length: Int,
        timeoutMs: Int,
    ): Int

    fun bulkTransfer(endpointAddress: Int, data: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int

    fun close()
}

/**
 * A chipset-specific serial port bound to one USB descriptor. All methods are blocking and are
 * invoked from the transport's I/O context.
 */
interface UsbSerialPort {
    val chipset: UsbSerialChipsetId
    val descriptor: UsbSerialDeviceDescriptor
    val controlInterfaceId: Int
    val dataInterfaceId: Int
    val requiredInterfaceIds: List<Int>
    val bulkInAddress: Int
    val bulkOutAddress: Int
    val maxPacketSizeIn: Int
    val maxPacketSizeOut: Int

    fun initialize(io: UsbSerialIo, baudRate: Int)
    fun read(io: UsbSerialIo, buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int
    fun write(io: UsbSerialIo, data: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int
    fun close(io: UsbSerialIo)
}

interface UsbSerialDriver {
    val chipset: UsbSerialChipsetId
    fun findPort(descriptor: UsbSerialDeviceDescriptor): UsbSerialPort?
}

/** Registry of implemented USB serial chipset drivers; unknown devices return null / UNSUPPORTED. */
object UsbSerialDriverRegistry {
    val drivers: List<UsbSerialDriver> = listOf(
        Ch34xSerialDriver,
        Cp21xxSerialDriver,
        FtdiSerialDriver,
        CdcAcmSerialDriver,
    )

    fun findPort(descriptor: UsbSerialDeviceDescriptor): UsbSerialPort? =
        drivers.firstNotNullOfOrNull { it.findPort(descriptor) }

    fun chipsetFor(descriptor: UsbSerialDeviceDescriptor): UsbSerialChipsetId =
        findPort(descriptor)?.chipset ?: UsbSerialChipsetId.UNKNOWN

    fun compatibilityFor(descriptor: UsbSerialDeviceDescriptor): CompatibilityStatus =
        findPort(descriptor)?.chipset?.compatibility ?: CompatibilityStatus.UNSUPPORTED

    fun knownChipsets(): List<UsbSerialChipsetId> = drivers.map { it.chipset }
}
