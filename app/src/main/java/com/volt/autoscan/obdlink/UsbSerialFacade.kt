package com.volt.autoscan.obdlink

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.volt.autoscan.obd.AdapterTarget
import com.volt.autoscan.obd.CompatibilityStatus
import com.volt.autoscan.obd.ConnectionStage
import com.volt.autoscan.obd.ObdError
import com.volt.autoscan.obd.ObdErrorType
import com.volt.autoscan.obd.ObdException
import com.volt.autoscan.obd.ObdTransport
import com.volt.autoscan.obd.RecoveryHints
import com.volt.autoscan.obd.UsbConstantsCompat
import com.volt.autoscan.obd.UsbEndpointDescriptor
import com.volt.autoscan.obd.UsbInterfaceDescriptor
import com.volt.autoscan.obd.UsbSerialChipsetId
import com.volt.autoscan.obd.UsbSerialDeviceDescriptor
import com.volt.autoscan.obd.UsbSerialDriverRegistry
import com.volt.autoscan.obd.UsbSerialIo
import com.volt.autoscan.obd.UsbSerialTransport
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

data class UsbSerialCandidate(
    val device: UsbDevice,
    val descriptor: UsbSerialDeviceDescriptor,
    val chipset: UsbSerialChipsetId,
    val compatibility: CompatibilityStatus,
    val hasPermission: Boolean,
    val displayName: String,
)

/**
 * Android USB/OTG host facade. Permission is requested per device with a mutable PendingIntent
 * and package-scoped broadcast receiver (API 31+ requirement), interfaces are claimed with force
 * detach from any kernel driver, and a detach receiver marks the active transport detached.
 * No root access is required. Unknown VID/PID/serial interfaces are reported UNSUPPORTED and are
 * never opened.
 */
class UsbSerialFacade(context: Context) {
    private val appContext = context.applicationContext
    private val usbManager = appContext.getSystemService(Context.USB_SERVICE) as? UsbManager
    private val handler = Handler(Looper.getMainLooper())

    private var permissionReceiver: BroadcastReceiver? = null
    private var permissionTimeout: Runnable? = null
    private var permissionCallback: ((Boolean) -> Unit)? = null

    fun isSupported(): Boolean =
        appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_USB_HOST) && usbManager != null

    fun listAttached(): List<UsbSerialCandidate> {
        val manager = usbManager ?: return emptyList()
        val devices = try {
            manager.deviceList.values.toList()
        } catch (e: Exception) {
            emptyList()
        }
        return devices.map { candidateFor(it) }.sortedWith(
            compareBy<UsbSerialCandidate> { it.chipset == UsbSerialChipsetId.UNKNOWN }
                .thenBy { it.displayName.lowercase() }
        )
    }

    fun candidateFor(device: UsbDevice): UsbSerialCandidate {
        val descriptor = toDescriptor(device)
        val chipset = UsbSerialDriverRegistry.chipsetFor(descriptor)
        val hasPermission = runCatching { usbManager?.hasPermission(device) == true }.getOrDefault(false)
        val id = "%04X:%04X".format(device.vendorId, device.productId)
        val displayName = if (chipset == UsbSerialChipsetId.UNKNOWN) {
            "Unsupported USB device $id (${device.deviceName})"
        } else {
            "${chipset.displayName} $id (${device.deviceName})"
        }
        return UsbSerialCandidate(
            device = device,
            descriptor = descriptor,
            chipset = chipset,
            compatibility = chipset.compatibility,
            hasPermission = hasPermission,
            displayName = displayName,
        )
    }

    fun toDescriptor(device: UsbDevice): UsbSerialDeviceDescriptor {
        val interfaces = (0 until device.interfaceCount).map { i ->
            val intf = device.getInterface(i)
            val endpoints = (0 until intf.endpointCount).map { j ->
                val ep = intf.getEndpoint(j)
                val type = when (ep.type) {
                    UsbConstants.USB_ENDPOINT_XFER_BULK -> UsbConstantsCompat.TYPE_BULK
                    UsbConstants.USB_ENDPOINT_XFER_INT -> UsbConstantsCompat.TYPE_INTERRUPT
                    else -> ep.type
                }
                UsbEndpointDescriptor(ep.address, type, ep.maxPacketSize)
            }
            UsbInterfaceDescriptor(
                interfaceId = intf.id,
                interfaceClass = intf.interfaceClass,
                subclass = intf.interfaceSubclass,
                protocol = intf.interfaceProtocol,
                endpoints = endpoints,
            )
        }
        return UsbSerialDeviceDescriptor(
            deviceName = device.deviceName,
            vendorId = device.vendorId,
            productId = device.productId,
            interfaces = interfaces,
            bcdDevice = parseBcdDevice(runCatching { device.version }.getOrNull()),
        )
    }

    /** Android exposes the USB device bcdDevice as a dotted string (e.g. "7.00"); keep major in the high byte. */
    private fun parseBcdDevice(version: String?): Int {
        val text = version?.trim().orEmpty()
        if (text.isEmpty()) return 0
        val major = text.substringBefore('.').toIntOrNull(16) ?: return 0
        return (major and 0xFF) shl 8
    }

    fun findDevice(target: AdapterTarget.UsbSerial): UsbDevice? {
        val devices = try {
            usbManager?.deviceList?.values?.toList()
        } catch (e: Exception) {
            null
        } ?: return null
        fun matches(device: UsbDevice): Boolean =
            device.vendorId == target.vendorId &&
                device.productId == target.productId &&
                UsbSerialDriverRegistry.chipsetFor(toDescriptor(device)) == target.chipset
        // A reused device path must not be mistaken for the previously authorised hardware.
        // If the exact path is gone, allow a reconnect only when exactly one attached device
        // matches the remembered VID/PID/chipset; multiple identical matches are ambiguous.
        return devices.firstOrNull { it.deviceName == target.deviceName && matches(it) }
            ?: devices.filter { matches(it) }.singleOrNull()
    }

    fun hasPermission(target: AdapterTarget.UsbSerial): Boolean {
        val manager = usbManager ?: return false
        val device = findDevice(target) ?: return false
        return runCatching { manager.hasPermission(device) }.getOrDefault(false)
    }

    fun canConnect(target: AdapterTarget.UsbSerial): Boolean {
        if (!isSupported()) return false
        if (target.chipset == UsbSerialChipsetId.UNKNOWN) return false
        if (target.baudRate !in 1200..3_500_000) return false
        val manager = usbManager ?: return false
        val device = findDevice(target) ?: return false
        val descriptor = toDescriptor(device)
        val detectedChipset = UsbSerialDriverRegistry.chipsetFor(descriptor)
        if (detectedChipset != target.chipset || detectedChipset == UsbSerialChipsetId.UNKNOWN) return false
        return runCatching { manager.hasPermission(device) }.getOrDefault(false)
    }

    /**
     * Requests USB permission for [device]. The callback is invoked on the main thread exactly
     * once with true/false. A timeout treats a missing result as denied.
     */
    fun requestPermission(device: UsbDevice, onResult: (Boolean) -> Unit) {
        val manager = usbManager
        if (manager == null) {
            onResult(false)
            return
        }
        if (runCatching { manager.hasPermission(device) }.getOrDefault(false)) {
            onResult(true)
            return
        }
        val previous = permissionCallback
        permissionCallback = null
        finishPermissionReceiver()
        previous?.invoke(false)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != ACTION_USB_PERMISSION) return
                val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                val resultDevice = extraDevice(intent)
                if (resultDevice != null && resultDevice.deviceName != device.deviceName) return
                val allowed = granted && runCatching { manager.hasPermission(device) }.getOrDefault(false)
                finishPermission(allowed)
            }
        }
        permissionReceiver = receiver
        try {
            // Explicit package-scoped custom action: never receive permission results from
            // other apps, only from the system USB service via our immutable-package PendingIntent.
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                IntentFilter(ACTION_USB_PERMISSION),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        } catch (e: Exception) {
            permissionReceiver = null
            permissionCallback = null
            onResult(false)
            return
        }
        permissionCallback = onResult
        val timeout = Runnable { finishPermission(false) }
        permissionTimeout = timeout
        handler.postDelayed(timeout, PERMISSION_TIMEOUT_MS)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val intent = Intent(ACTION_USB_PERMISSION).setPackage(appContext.packageName)
        val pendingIntent = PendingIntent.getBroadcast(appContext, 0, intent, flags)
        try {
            manager.requestPermission(device, pendingIntent)
        } catch (e: Exception) {
            finishPermission(false)
        }
    }

    private fun finishPermission(granted: Boolean) {
        val callback = permissionCallback
        permissionCallback = null
        finishPermissionReceiver()
        callback?.let { cb ->
            if (Looper.myLooper() == Looper.getMainLooper()) cb(granted) else handler.post { cb(granted) }
        }
    }

    private fun finishPermissionReceiver() {
        permissionTimeout?.let { handler.removeCallbacks(it) }
        permissionTimeout = null
        val receiver = permissionReceiver
        permissionReceiver = null
        if (receiver != null) {
            runCatching { appContext.unregisterReceiver(receiver) }
        }
    }

    private fun extraDevice(intent: Intent): UsbDevice? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }
    } catch (e: Exception) {
        null
    }

    /**
     * Opens the USB device, claims the interfaces required by the chipset driver and returns a
     * transport that unregisters its detach receiver on close. Throws typed [ObdException]s.
     */
    fun transportFor(target: AdapterTarget.UsbSerial): ObdTransport {
        val manager = usbManager ?: throw usbError(
            ObdErrorType.TRANSPORT_UNAVAILABLE,
            "USB host support is not available on this device",
            ConnectionStage.TRANSPORT_CONNECTING,
        )
        if (target.chipset == UsbSerialChipsetId.UNKNOWN) {
            throw usbError(
                ObdErrorType.UNSUPPORTED_ADAPTER,
                "This USB device is not recognised as a supported serial adapter",
                ConnectionStage.ADAPTER_DISCOVERED,
            )
        }
        val device = findDevice(target) ?: throw ObdException(
            ObdError(
                ObdErrorType.DEVICE_DETACHED,
                "USB adapter is not attached",
                stage = ConnectionStage.TRANSPORT_CONNECTING,
                recovery = RecoveryHints.forError(ObdErrorType.DEVICE_DETACHED, ConnectionStage.TRANSPORT_CONNECTING),
            )
        )
        val descriptor = toDescriptor(device)
        val port = UsbSerialDriverRegistry.findPort(descriptor) ?: throw usbError(
            ObdErrorType.UNSUPPORTED_ADAPTER,
            "No USB serial driver matched ${"%04X:%04X".format(device.vendorId, device.productId)}",
            ConnectionStage.TRANSPORT_CONNECTING,
        )
        if (UsbSerialDriverRegistry.chipsetFor(descriptor) != target.chipset || port.chipset != target.chipset) {
            throw usbError(
                ObdErrorType.UNSUPPORTED_ADAPTER,
                "The attached USB device no longer matches the selected chipset driver",
                ConnectionStage.TRANSPORT_CONNECTING,
            )
        }
        if (!runCatching { manager.hasPermission(device) }.getOrDefault(false)) {
            throw ObdException(
                ObdError(
                    ObdErrorType.PERMISSION_DENIED,
                    "USB permission was not granted for ${target.displayName}",
                    stage = ConnectionStage.TRANSPORT_CONNECTING,
                    recovery = "Select the USB adapter again and allow the Android USB permission dialog.",
                )
            )
        }
        val connection = try {
            manager.openDevice(device)
        } catch (e: SecurityException) {
            throw ObdException(
                ObdError(
                    ObdErrorType.PERMISSION_DENIED,
                    "USB permission denied while opening ${target.displayName}",
                    e,
                    stage = ConnectionStage.TRANSPORT_CONNECTING,
                    recovery = RecoveryHints.forError(ObdErrorType.PERMISSION_DENIED, ConnectionStage.TRANSPORT_CONNECTING),
                )
            )
        } ?: throw usbError(
            ObdErrorType.CONNECTION_FAILED,
            "Android could not open the USB device; reconnect the OTG adapter and retry",
            ConnectionStage.TRANSPORT_CONNECTING,
        )

        val claimed = mutableListOf<UsbInterface>()
        val endpointsByAddress = mutableMapOf<Int, UsbEndpoint>()
        try {
            for (interfaceId in port.requiredInterfaceIds) {
                val usbInterface = (0 until device.interfaceCount)
                    .map { device.getInterface(it) }
                    .firstOrNull { it.id == interfaceId }
                    ?: throw IOException("USB interface $interfaceId is missing")
                if (!connection.claimInterface(usbInterface, true)) {
                    throw IOException("Could not claim USB interface $interfaceId")
                }
                claimed += usbInterface
                for (i in 0 until usbInterface.endpointCount) {
                    val ep = usbInterface.getEndpoint(i)
                    endpointsByAddress[ep.address] = ep
                }
            }
        } catch (e: Exception) {
            claimed.asReversed().forEach { intf -> runCatching { connection.releaseInterface(intf) } }
            runCatching { connection.close() }
            val type = if (e is SecurityException) ObdErrorType.PERMISSION_DENIED else ObdErrorType.CONNECTION_FAILED
            throw ObdException(
                ObdError(
                    type,
                    "Could not claim USB serial interface: ${e.message ?: "error"}",
                    e,
                    stage = ConnectionStage.TRANSPORT_CONNECTING,
                    recovery = if (type == ObdErrorType.PERMISSION_DENIED) {
                        RecoveryHints.forError(type, ConnectionStage.TRANSPORT_CONNECTING)
                    } else {
                        "Close other apps using the USB adapter, reconnect the OTG cable, then retry."
                    },
                )
            )
        }

        val closed = AtomicBoolean(false)
        val io = object : UsbSerialIo {
            override fun controlTransfer(
                requestType: Int,
                request: Int,
                value: Int,
                index: Int,
                data: ByteArray?,
                length: Int,
                timeoutMs: Int,
            ): Int = connection.controlTransfer(requestType, request, value, index, data, length, timeoutMs)

            override fun bulkTransfer(
                endpointAddress: Int,
                data: ByteArray,
                offset: Int,
                length: Int,
                timeoutMs: Int,
            ): Int {
                val ep = endpointsByAddress[endpointAddress] ?: return -1
                return connection.bulkTransfer(ep, data, offset, length, timeoutMs)
            }

            override fun close() {
                if (!closed.compareAndSet(false, true)) return
                claimed.asReversed().forEach { intf -> runCatching { connection.releaseInterface(intf) } }
                runCatching { connection.close() }
            }
        }

        val transport = UsbSerialTransport(
            port = port,
            io = io,
            baudRate = target.baudRate,
            ioDispatcher = kotlinx.coroutines.Dispatchers.IO,
        )

        lateinit var detachReceiver: BroadcastReceiver
        detachReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != UsbManager.ACTION_USB_DEVICE_DETACHED) return
                val detached = extraDevice(intent) ?: return
                if (detached.deviceName == device.deviceName) {
                    transport.markDetached()
                }
            }
        }
        try {
            // USB detach is a protected system broadcast; NOT_EXPORTED still receives system broadcasts.
            ContextCompat.registerReceiver(
                appContext,
                detachReceiver,
                IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        } catch (e: Exception) {
            runCatching { port.close(io) }
            runCatching { io.close() }
            throw usbError(
                ObdErrorType.CONNECTION_FAILED,
                "Could not register USB detach monitoring: ${e.message ?: "error"}",
                ConnectionStage.TRANSPORT_CONNECTING,
            )
        }
        return ManagedUsbTransport(transport) {
            runCatching { appContext.unregisterReceiver(detachReceiver) }
        }
    }

    private fun usbError(type: ObdErrorType, message: String, stage: ConnectionStage): ObdException =
        ObdException(
            ObdError(
                type = type,
                message = message,
                stage = stage,
                recovery = RecoveryHints.forError(type, stage),
            )
        )

    private class ManagedUsbTransport(
        private val delegate: UsbSerialTransport,
        private val onClose: () -> Unit,
    ) : ObdTransport {
        private val closeOnce = AtomicBoolean(false)

        override val isOpen: Boolean get() = delegate.isOpen
        override suspend fun open() = delegate.open()
        override suspend fun write(data: ByteArray) = delegate.write(data)
        override suspend fun readUntilPrompt(timeoutMs: Long): com.volt.autoscan.obd.TransportRead =
            delegate.readUntilPrompt(timeoutMs)
        override suspend fun drain() = delegate.drain()

        override fun close() {
            if (closeOnce.compareAndSet(false, true)) onClose()
            delegate.close()
        }
    }

    companion object {
        const val ACTION_USB_PERMISSION = "com.volt.autoscan.USB_PERMISSION"
        const val PERMISSION_TIMEOUT_MS = 60_000L
    }
}
