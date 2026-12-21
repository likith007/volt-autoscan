package com.volt.autoscan

import com.volt.autoscan.obd.AdapterTarget
import com.volt.autoscan.obd.BleProfileRegistry
import com.volt.autoscan.obd.BleUuids
import com.volt.autoscan.obd.TransportKind
import com.volt.autoscan.obd.UsbSerialChipsetId
import com.volt.autoscan.obd.WifiEndpoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdapterTargetSettingsTest {

    @Test fun defaultSettingsHaveNoLaunchTarget() {
        assertNull(AppSettings().lastAdapterTarget())
        assertFalse(AppSettings().autoReconnect)
    }

    @Test fun bluetoothClassicTargetRoundTripsThroughRememberingTarget() {
        val base = AppSettings()
        val target = AdapterTarget.BluetoothClassic("AA:BB:CC:DD:EE:FF", "OBDII")
        val updated = base.rememberingTarget(target)
        assertEquals(TransportKind.BLUETOOTH_CLASSIC, updated.lastTransportKind)
        assertEquals("AA:BB:CC:DD:EE:FF", updated.lastAdapterAddress)
        assertEquals("OBDII", updated.lastAdapterName)
        assertTrue(updated.autoReconnect)
        assertEquals(target, updated.lastAdapterTarget())

        // Blank display name falls back to the address without dropping the target.
        val unnamed = base.rememberingTarget(AdapterTarget.BluetoothClassic(" 11:22:33:44:55:66 ", "  "))
        assertEquals("11:22:33:44:55:66", unnamed.lastAdapterAddress)
        assertNotNull(unnamed.lastAdapterTarget())
        assertEquals("11:22:33:44:55:66", unnamed.lastAdapterTarget()!!.displayName)
    }

    @Test fun bleTargetRoundTripsAndUnknownProfileFallsBackToAuto() {
        val target = AdapterTarget.Ble("AA:BB:CC:DD:EE:01", "BLE ELM", "ffe0-ffe1")
        val updated = AppSettings().rememberingTarget(target)
        assertEquals(TransportKind.BLUETOOTH_LE, updated.lastTransportKind)
        assertEquals("AA:BB:CC:DD:EE:01", updated.lastAdapterAddress)
        assertEquals("BLE ELM", updated.lastAdapterName)
        assertEquals("ffe0-ffe1", updated.lastBleProfileId)
        assertTrue(updated.autoReconnect)
        assertEquals(target, updated.lastAdapterTarget())

        // A stale/removed profile id is accepted at load as AUTO, never as an arbitrary UUID.
        val stale = updated.copy(lastBleProfileId = "not-a-profile")
        val restored = stale.lastAdapterTarget() as AdapterTarget.Ble
        assertEquals(BleProfileRegistry.AUTO_PROFILE_ID, restored.profileId)
        assertNull(AppSettings(lastTransportKind = TransportKind.BLUETOOTH_LE).lastAdapterTarget())
    }

    @Test fun wifiTargetRoundTripsAndInvalidPersistedEndpointsAreRejected() {
        val target = AdapterTarget.WifiTcp("192.168.0.10", 35001, 2500)
        val updated = AppSettings().rememberingTarget(target)
        assertEquals(TransportKind.WIFI_TCP, updated.lastTransportKind)
        assertNull("Wi-Fi must not overwrite the legacy Bluetooth address", updated.lastAdapterAddress)
        assertNull(updated.lastAdapterName)
        assertEquals("192.168.0.10", updated.lastWifiHost)
        assertEquals(35001, updated.lastWifiPort)
        assertEquals(2500, updated.lastWifiTimeoutMs)
        assertTrue(updated.autoReconnect)
        assertEquals(target, updated.lastAdapterTarget())

        // localhost is normalised by WifiEndpoint.parse before becoming a target.
        val local = AppSettings(
            lastTransportKind = TransportKind.WIFI_TCP,
            lastWifiHost = " localhost ",
            lastWifiPort = AdapterTarget.DEFAULT_PORT,
            lastWifiTimeoutMs = AdapterTarget.DEFAULT_TIMEOUT_MS,
        ).lastAdapterTarget() as AdapterTarget.WifiTcp
        assertEquals("127.0.0.1", local.host)

        // Public, malformed, out-of-range and missing persisted targets yield null (no launch connect).
        assertNull(updated.copy(lastWifiHost = "8.8.8.8").lastAdapterTarget())
        assertNull(updated.copy(lastWifiHost = "example.com").lastAdapterTarget())
        assertNull(updated.copy(lastWifiHost = "192.168.0.10").copy(lastWifiPort = 0).lastAdapterTarget())
        assertNull(updated.copy(lastWifiTimeoutMs = 100).lastAdapterTarget())
        assertNull(updated.copy(lastWifiHost = null).lastAdapterTarget())
        assertNull(updated.copy(lastWifiHost = "  ").lastAdapterTarget())
    }

    @Test fun usbTargetRoundTripsAndInvalidPersistedDescriptorsAreRejected() {
        val target = AdapterTarget.UsbSerial(
            deviceName = "/dev/bus/usb/001/002",
            vendorId = 0x0403,
            productId = 0x6001,
            chipset = UsbSerialChipsetId.FTDI,
            baudRate = 115200,
        )
        val updated = AppSettings().rememberingTarget(target)
        assertEquals(TransportKind.USB_SERIAL, updated.lastTransportKind)
        assertNull(updated.lastAdapterAddress)
        assertNull(updated.lastAdapterName)
        assertEquals("/dev/bus/usb/001/002", updated.lastUsbDeviceName)
        assertEquals(0x0403, updated.lastUsbVendorId)
        assertEquals(0x6001, updated.lastUsbProductId)
        assertEquals(UsbSerialChipsetId.FTDI, updated.lastUsbChipset)
        assertEquals(115200, updated.lastUsbBaudRate)
        assertTrue(updated.autoReconnect)
        assertEquals(target, updated.lastAdapterTarget())

        assertNull(updated.copy(lastUsbChipset = UsbSerialChipsetId.UNKNOWN).lastAdapterTarget())
        assertNull(updated.copy(lastUsbVendorId = null).lastAdapterTarget())
        assertNull(updated.copy(lastUsbProductId = 0x1_0000).lastAdapterTarget())
        assertNull(updated.copy(lastUsbBaudRate = 0).lastAdapterTarget())
        assertNull(updated.copy(lastUsbBaudRate = 4_000_000).lastAdapterTarget())
        assertNull(updated.copy(lastUsbDeviceName = "  ").lastAdapterTarget())
    }

    @Test fun rememberingTargetPreservesUnrelatedAndOtherTransportFields() {
        val base = AppSettings(
            vehicleName = "Custom car",
            themeMode = ThemeMode.DAY,
            lastAdapterAddress = "AA:AA:AA:AA:AA:AA",
            lastAdapterName = "Old BT",
            lastWifiHost = "10.0.0.5",
            lastWifiPort = 35000,
            lastUsbBaudRate = 9600,
            autoReconnect = false,
        )
        val usb = AdapterTarget.UsbSerial("/dev/x", 0x1A86, 0x7523, UsbSerialChipsetId.CH34X, 38400)
        val updated = base.rememberingTarget(usb)
        assertEquals("Custom car", updated.vehicleName)
        assertEquals(ThemeMode.DAY, updated.themeMode)
        // Switching transport does not erase the previous Bluetooth/Wi-Fi fields; lookup uses kind.
        assertEquals("AA:AA:AA:AA:AA:AA", updated.lastAdapterAddress)
        assertEquals("10.0.0.5", updated.lastWifiHost)
        assertEquals(38400, updated.lastUsbBaudRate)
        assertEquals(TransportKind.USB_SERIAL, updated.lastTransportKind)
        assertTrue(updated.autoReconnect)
    }

    @Test fun adapterTargetAndPairingDataStayOutOfBackupMaps() {
        val target = AdapterTarget.WifiTcp("192.168.0.77", 35000, 5000)
        val settings = AppSettings(vehicleName = "Car", fuelPricePerLitre = 105.5)
            .rememberingTarget(target)
            .copy(
                lastAdapterAddress = "AA:BB:CC:DD:EE:FF",
                lastAdapterName = "Secret adapter",
                lastBleProfileId = "ffe0-ffe1",
                lastUsbDeviceName = "/dev/bus/usb/001/002",
                lastUsbVendorId = 0x0403,
                lastUsbProductId = 0x6001,
                lastUsbChipset = UsbSerialChipsetId.FTDI,
            )
        val backup = BackupSettings.toMap(settings)
        val expectedKeys = setOf(
            BackupSettings.KEY_VEHICLE_NAME, BackupSettings.KEY_DISPLACEMENT, BackupSettings.KEY_CYLINDERS,
            BackupSettings.KEY_FUEL_BLEND, BackupSettings.KEY_VE, BackupSettings.KEY_CALIBRATION,
            BackupSettings.KEY_FUEL_PRICE, BackupSettings.KEY_CURRENCY, BackupSettings.KEY_THEME,
            BackupSettings.KEY_ACCENT, BackupSettings.KEY_RAIL_SIDE, BackupSettings.KEY_GAUGE_MAX, BackupSettings.KEY_COOLANT_WARN,
            BackupSettings.KEY_COOLANT_CRIT, BackupSettings.KEY_VOLTAGE_LOW, BackupSettings.KEY_VOLTAGE_HIGH,
            BackupSettings.KEY_RPM_HIGH, BackupSettings.KEY_DASHBOARD_STYLE, BackupSettings.KEY_DEMO_MODE,
            BackupSettings.KEY_ALERT_CHIME, BackupSettings.KEY_ALERT_MUTED, BackupSettings.KEY_TANK_CAPACITY,
            BackupSettings.KEY_ECONOMY_SCALE_MAX,
        )
        assertEquals(expectedKeys, backup.keys)
        val joined = backup.values.joinToString("|")
        for (secret in listOf("192.168.0.77", "AA:BB:CC:DD:EE:FF", "Secret adapter", "/dev/bus/usb", "ffe0-ffe1", "FTDI")) {
            assertFalse("backup leaked $secret", joined.contains(secret))
        }
        // Restoring a backup leaves adapter selection/reconnect state untouched, including extra keys.
        val restored = BackupSettings.applyMap(
            settings,
            backup + mapOf(
                "lastAdapterAddress" to "11:22:33:44:55:66",
                "adapter_target_wifi_host" to "10.0.0.1",
                "lastTransportKind" to "BLUETOOTH_CLASSIC",
                "autoReconnect" to "false",
            ),
        )
        assertEquals(settings.lastAdapterAddress, restored.lastAdapterAddress)
        assertEquals(settings.lastTransportKind, restored.lastTransportKind)
        assertEquals(settings.lastWifiHost, restored.lastWifiHost)
        assertEquals(settings.lastUsbDeviceName, restored.lastUsbDeviceName)
        assertEquals(settings.lastBleProfileId, restored.lastBleProfileId)
        assertEquals(settings.autoReconnect, restored.autoReconnect)
        assertEquals(105.5, restored.fuelPricePerLitre, 0.0001)
        assertEquals(settings.lastAdapterTarget(), restored.lastAdapterTarget())
    }

    @Test fun wifiValidationBoundariesRejectArbitraryHostsAndBadPorts() {
        // Private/link-local/loopback v4 and v6/ULA are accepted.
        for (host in listOf("10.0.0.1", "172.16.0.1", "172.31.255.254", "192.168.1.1", "169.254.1.1", "127.0.0.1", "localhost", "::1", "fd00::1")) {
            assertTrue("expected allowed: $host", WifiEndpoint.isAllowedLocalHost(host))
        }
        // Public, multicast, broadcast, unspecified, hostnames, URLs and whitespace are rejected.
        for (host in listOf("8.8.8.8", "172.32.0.1", "192.169.0.1", "224.0.0.1", "255.255.255.255", "0.0.0.0", "example.com", "http://192.168.0.1", "192.168.0.1/24", "192.168.0.1 ", "010.0.0.1", "999.1.1.1", "fe80::1%wlan0")) {
            assertFalse("expected rejected: $host", WifiEndpoint.isAllowedLocalHost(host))
        }
        assertTrue(WifiEndpoint.parse(" 192.168.0.10 ", "35000", "5000").isSuccess)
        assertTrue(WifiEndpoint.parse("192.168.0.10", "0", "5000").isFailure)
        assertTrue(WifiEndpoint.parse("192.168.0.10", "65536", "5000").isFailure)
        assertTrue(WifiEndpoint.parse("192.168.0.10", "abc", "5000").isFailure)
        assertTrue(WifiEndpoint.parse("192.168.0.10", "35000", "499").isFailure)
        assertTrue(WifiEndpoint.parse("192.168.0.10", "35000", "30001").isFailure)
        assertTrue(WifiEndpoint.parse("", "35000", "5000").isFailure)
        // 4/8-hex short UUID normalisation only accepts valid hex.
        assertEquals("0000ffe0-0000-1000-8000-00805f9b34fb", BleUuids.normalize("FFE0"))
        assertEquals("not-a-uuid", BleUuids.normalize(" NOT-A-UUID "))
        assertNull(BleProfileRegistry.profileById("does-not-exist"))
    }
}
