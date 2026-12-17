package com.volt.autoscan.obd

import java.net.InetAddress

/** Physical link families supported by the adapter layer. */
enum class TransportKind(val label: String) {
    BLUETOOTH_CLASSIC("Bluetooth Classic (SPP / RFCOMM)"),
    BLUETOOTH_LE("Bluetooth Low Energy (GATT)"),
    WIFI_TCP("Wi-Fi TCP"),
    USB_SERIAL("USB / OTG serial"),
}

/**
 * Honest compatibility labels. TESTED is reserved for hardware that was actually exercised
 * against a real adapter and vehicle/ECU; compilation and fake-transport tests never qualify.
 */
enum class CompatibilityStatus(val label: String) {
    TESTED("TESTED"),
    COMPATIBLE_BY_INTERFACE("COMPATIBLE BY INTERFACE"),
    PARTIALLY_SUPPORTED("PARTIALLY SUPPORTED"),
    NOT_VERIFIED("NOT VERIFIED"),
    UNSUPPORTED("UNSUPPORTED"),
}

/** USB serial chipset families with implemented, pure-Java protocol drivers (no native libs). */
enum class UsbSerialChipsetId(
    val displayName: String,
    val compatibility: CompatibilityStatus,
    val notes: String,
) {
    CDC_ACM(
        "CDC ACM",
        CompatibilityStatus.COMPATIBLE_BY_INTERFACE,
        "Standard USB CDC ACM class; unit-tested with fake I/O only, no physical adapter tested.",
    ),
    FTDI(
        "FTDI (FT232R/FT2232H/FT4232H/FT232H/FT231X)",
        CompatibilityStatus.COMPATIBLE_BY_INTERFACE,
        "Vendor control requests derived from public FTDI documentation; unit-tested with fake I/O only, no physical adapter tested.",
    ),
    CP210X(
        "Silicon Labs CP210x",
        CompatibilityStatus.COMPATIBLE_BY_INTERFACE,
        "CP2102/CP2103/CP2104/CP2109/CP2105/CP2108 IDs; single-interface path unit-tested with fake I/O only, no physical adapter tested.",
    ),
    CH34X(
        "WCH CH340/CH341",
        CompatibilityStatus.COMPATIBLE_BY_INTERFACE,
        "CH340/CH341A vendor sequence; some clone revisions differ; unit-tested with fake I/O only, no physical adapter tested.",
    ),
    UNKNOWN(
        "Unknown USB serial device",
        CompatibilityStatus.UNSUPPORTED,
        "No serial driver matched this USB device.",
    ),
}

/**
 * A user-selected physical adapter endpoint. The id/display name are used for persistence and
 * UI only; the adapter command protocol is selected separately by [AdapterRegistry].
 */
sealed interface AdapterTarget {
    val kind: TransportKind
    val stableId: String
    val displayName: String

    data class BluetoothClassic(
        val address: String,
        val name: String,
    ) : AdapterTarget {
        override val kind: TransportKind get() = TransportKind.BLUETOOTH_CLASSIC
        override val stableId: String get() = address
        override val displayName: String get() = name.trim().ifBlank { address }
    }

    data class Ble(
        val address: String,
        val name: String,
        val profileId: String = BleProfileRegistry.AUTO_PROFILE_ID,
    ) : AdapterTarget {
        override val kind: TransportKind get() = TransportKind.BLUETOOTH_LE
        override val stableId: String get() = address
        override val displayName: String get() = name.trim().ifBlank { address }
    }

    data class WifiTcp(
        val host: String,
        val port: Int = DEFAULT_PORT,
        val connectTimeoutMs: Int = DEFAULT_TIMEOUT_MS,
        val name: String = "Wi-Fi ELM327",
    ) : AdapterTarget {
        override val kind: TransportKind get() = TransportKind.WIFI_TCP
        override val stableId: String get() = "wifi:$host:$port"
        override val displayName: String get() = "$name ($host:$port)"
    }

    data class UsbSerial(
        val deviceName: String,
        val vendorId: Int,
        val productId: Int,
        val chipset: UsbSerialChipsetId,
        val baudRate: Int = DEFAULT_USB_BAUD,
        val label: String = chipset.displayName,
    ) : AdapterTarget {
        override val kind: TransportKind get() = TransportKind.USB_SERIAL
        override val stableId: String get() = "usb:$deviceName"
        override val displayName: String get() = "$label (${"%04X:%04X".format(vendorId, productId)})"
    }

    companion object {
        const val DEFAULT_PORT = 35000
        const val DEFAULT_TIMEOUT_MS = 5000
        const val DEFAULT_USB_BAUD = 38400
    }
}

/**
 * Validated private/local Wi-Fi endpoint for an ELM327 Wi-Fi adapter. Deliberately rejects
 * public/broadcast/multicast addresses and hostnames so the app never probes arbitrary network
 * devices; no subnet scanning is performed.
 */
data class WifiEndpoint(
    val host: String,
    val port: Int = AdapterTarget.DEFAULT_PORT,
    val connectTimeoutMs: Int = AdapterTarget.DEFAULT_TIMEOUT_MS,
) {
    fun toTarget(): AdapterTarget.WifiTcp = AdapterTarget.WifiTcp(host, port, connectTimeoutMs)

    companion object {
        const val MIN_TIMEOUT_MS = 500
        const val MAX_TIMEOUT_MS = 30_000

        fun parse(
            hostRaw: String,
            portRaw: String = AdapterTarget.DEFAULT_PORT.toString(),
            timeoutRaw: String = AdapterTarget.DEFAULT_TIMEOUT_MS.toString(),
        ): Result<WifiEndpoint> {
            val host = hostRaw.trim()
            if (host.isEmpty()) return Result.failure(IllegalArgumentException("Enter the Wi-Fi adapter IP address (for example 192.168.0.10)."))
            if (host.any { it.isWhitespace() } || host.contains("://") || host.contains('/')) {
                return Result.failure(IllegalArgumentException("Enter only an IP address, without http://, paths or spaces."))
            }
            val port = portRaw.trim().toIntOrNull()
                ?: return Result.failure(IllegalArgumentException("Port must be a number between 1 and 65535."))
            if (port !in 1..65535) return Result.failure(IllegalArgumentException("Port must be between 1 and 65535."))
            val timeout = timeoutRaw.trim().toIntOrNull()
                ?: return Result.failure(IllegalArgumentException("Connect timeout must be a number in milliseconds."))
            if (timeout !in MIN_TIMEOUT_MS..MAX_TIMEOUT_MS) {
                return Result.failure(IllegalArgumentException("Connect timeout must be between $MIN_TIMEOUT_MS and $MAX_TIMEOUT_MS ms."))
            }
            if (!isAllowedLocalHost(host)) {
                return Result.failure(IllegalArgumentException("Use a local/private IP address (10.x, 172.16–31.x, 192.168.x, 169.254.x or localhost); public addresses are not contacted."))
            }
            return Result.success(WifiEndpoint(normalizeHost(host), port, timeout))
        }

        /** True only for loopback, RFC1918 private, link-local or IPv6 ULA numeric literals. */
        fun isAllowedLocalHost(host: String): Boolean {
            if (host.equals("localhost", ignoreCase = true)) return true
            val address = parseNumericLiteral(host) ?: return false
            val bytes = address.address
            if (bytes.size == 4) {
                if (address.isLoopbackAddress || address.isSiteLocalAddress || address.isLinkLocalAddress) return true
                return false
            }
            if (bytes.size == 16) {
                if (address.isLoopbackAddress || address.isLinkLocalAddress) return true
                // Unique local addresses fc00::/7 (not covered consistently by isSiteLocalAddress).
                return (bytes[0].toInt() and 0xFE) == 0xFC
            }
            return false
        }

        private fun normalizeHost(host: String): String = if (host.equals("localhost", ignoreCase = true)) "127.0.0.1" else host

        private fun parseNumericLiteral(host: String): InetAddress? {
            if (host.contains(':')) {
                if (!host.all { it.isDigit() || it in "abcdefABCDEF:." }) return null
                if (host.contains('%')) return null
                return runCatching { InetAddress.getByName(host) }.getOrNull()
            }
            val parts = host.split('.')
            if (parts.size != 4) return null
            val octets = IntArray(4)
            for (i in parts.indices) {
                val p = parts[i]
                if (p.isEmpty() || p.length > 3 || !p.all { it.isDigit() }) return null
                if (p.length > 1 && p[0] == '0') return null
                val v = p.toIntOrNull() ?: return null
                if (v !in 0..255) return null
                octets[i] = v
            }
            return runCatching { InetAddress.getByAddress(byteArrayOf(octets[0].toByte(), octets[1].toByte(), octets[2].toByte(), octets[3].toByte())) }.getOrNull()
        }
    }
}
