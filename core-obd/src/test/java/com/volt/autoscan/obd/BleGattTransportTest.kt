package com.volt.autoscan.obd

import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class BleGattTransportTest {

    private data class NotificationCall(
        val serviceUuid: String,
        val characteristicUuid: String,
        val enable: Boolean,
        val useIndication: Boolean,
        val timeoutMs: Int,
    )

    private data class WriteCall(
        val serviceUuid: String,
        val characteristicUuid: String,
        val data: ByteArray,
        val withResponse: Boolean,
        val timeoutMs: Int,
    )

    private class FakeBleGattClient(
        var services: List<BleGattService> = emptyList(),
        var connectError: Exception? = null,
        var discoverError: Exception? = null,
        var mtuError: Exception? = null,
        var mtuResult: Int = 23,
        var notificationsError: Exception? = null,
        var writeError: Exception? = null,
    ) : BleGattClient {
        override var listener: BleGattListener? = null
        var connectCalls = 0
        var disconnectCalls = 0
        var requestedMtu = -1
        val notificationCalls = mutableListOf<NotificationCall>()
        val writes = mutableListOf<WriteCall>()

        override suspend fun connect(timeoutMs: Int) {
            connectCalls++
            connectError?.let { throw it }
        }

        override suspend fun discoverServices(timeoutMs: Int): List<BleGattService> {
            discoverError?.let { throw it }
            return services
        }

        override suspend fun requestMtu(mtu: Int, timeoutMs: Int): Int {
            requestedMtu = mtu
            mtuError?.let { throw it }
            return mtuResult
        }

        override suspend fun setNotifications(
            serviceUuid: String,
            characteristicUuid: String,
            enable: Boolean,
            useIndication: Boolean,
            timeoutMs: Int,
        ) {
            notificationsError?.let { throw it }
            notificationCalls += NotificationCall(serviceUuid, characteristicUuid, enable, useIndication, timeoutMs)
        }

        override suspend fun writeCharacteristic(
            serviceUuid: String,
            characteristicUuid: String,
            data: ByteArray,
            withResponse: Boolean,
            timeoutMs: Int,
        ) {
            writeError?.let { throw it }
            writes += WriteCall(serviceUuid, characteristicUuid, data, withResponse, timeoutMs)
        }

        override suspend fun readCharacteristic(serviceUuid: String, characteristicUuid: String, timeoutMs: Int): ByteArray =
            ByteArray(0)

        override fun disconnect() {
            disconnectCalls++
        }

        fun emit(data: String, characteristicUuid: String) {
            listener?.onNotification(characteristicUuid, data.toByteArray(Charsets.US_ASCII))
        }

        fun remoteDisconnect(reason: String? = "link lost") {
            listener?.onDisconnected(reason)
        }
    }

    private fun ffe0Service(
        writeProps: Int = BleCharacteristicProperties.WRITE or BleCharacteristicProperties.NOTIFY,
        notifyProps: Int = BleCharacteristicProperties.NOTIFY,
        writeUuid: String = "FFE1",
        notifyUuid: String = "FFE1",
    ): BleGattService = BleGattService(
        uuid = "FFE0",
        characteristics = listOf(
            BleGattCharacteristic(writeUuid, "FFE0", writeProps),
            BleGattCharacteristic(notifyUuid, "FFE0", notifyProps),
        ).distinctBy { it.uuid to it.properties },
    )

    // ---------------------------------------------------------------------------------------
    // UUIDs and profile registry (no universal UUID assumption)
    // ---------------------------------------------------------------------------------------

    @Test fun uuidNormalizationAndProfileRegistryNeverClaimsUniversalOrTested() {
        assertEquals("0000ffe0-0000-1000-8000-00805f9b34fb", BleUuids.normalize("FFE0"))
        assertEquals("0000ffe1-0000-1000-8000-00805f9b34fb", BleUuids.normalize("0xFFE1"))
        assertEquals("6e400001-b5a3-f393-e0a9-e50e24dcca9e", BleUuids.normalize("0x6E400001B5A3F393E0A9E50E24DCCA9E"))
        assertEquals("6e400001-b5a3-f393-e0a9-e50e24dcca9e", BleUuids.normalize("6E400001-B5A3-F393-E0A9-E50E24DCCA9E"))
        // Non-32-hex input is returned trimmed/lowercased rather than mis-expanded.
        assertEquals("not-a-uuid", BleUuids.normalize(" NOT-A-UUID "))

        val profiles = BleProfileRegistry.profiles
        assertEquals(profiles.size, profiles.map { it.id }.distinct().size)
        assertTrue(profiles.none { it.id == BleProfileRegistry.AUTO_PROFILE_ID })
        assertTrue(profiles.none { it.status == CompatibilityStatus.TESTED })
        assertTrue(profiles.all { it.status == CompatibilityStatus.COMPATIBLE_BY_INTERFACE })
        assertTrue(profiles.all { it.notes.contains("not", ignoreCase = true) || it.notes.contains("Not", ignoreCase = true) })
        assertTrue(profiles.map { it.serviceUuid }.toSet().size > 1)

        val known = BleProfileRegistry.resolve(listOf(ffe0Service()))
        assertNotNull(known)
        assertEquals("ffe0-ffe1", known!!.profileId)
        assertTrue(known.isKnownProfile)
        assertEquals(BleUuids.normalize("FFE0"), known.serviceUuid)
        assertEquals(BleUuids.normalize("FFE1"), known.writeUuid)
        assertEquals(BleUuids.normalize("FFE1"), known.notifyUuid)
        assertTrue(known.writeWithResponse)
        assertFalse(known.useIndication)
        assertEquals(CompatibilityStatus.COMPATIBLE_BY_INTERFACE, known.status)
    }

    @Test fun profileResolutionHonoursSpecificProfileAndIndicationOnlyCharacteristics() {
        val services = listOf(
            BleGattService(
                uuid = "FFF0",
                characteristics = listOf(
                    BleGattCharacteristic("FFF1", "FFF0", BleCharacteristicProperties.INDICATE),
                    BleGattCharacteristic("FFF2", "FFF0", BleCharacteristicProperties.WRITE_NO_RESPONSE),
                ),
            )
        )
        val resolved = BleProfileRegistry.resolve(services, "fff0-fff2")
        assertNotNull(resolved)
        assertEquals("fff0-fff2", resolved!!.profileId)
        assertTrue(resolved.useIndication)
        assertFalse(resolved.writeWithResponse)
        assertEquals(BleUuids.normalize("FFF1"), resolved.notifyUuid)
        assertEquals(BleUuids.normalize("FFF2"), resolved.writeUuid)

        // Selecting a specific profile requires that exact service/characteristic layout.
        assertNull(BleProfileRegistry.resolve(services, "ffe0-ffe1"))
        assertNull(BleProfileRegistry.resolve(services, "does-not-exist"))
        // Without an explicit profile, auto mode discovers the FFF0 profile.
        assertEquals("fff0-fff2", BleProfileRegistry.resolve(services)!!.profileId)
    }

    @Test fun autoResolutionFallsBackToHeuristicCustomServiceAndIgnoresGenericServices() {
        val generic = BleGattService(
            uuid = "180F",
            characteristics = listOf(BleGattCharacteristic("2A19", "180F", BleCharacteristicProperties.WRITE or BleCharacteristicProperties.NOTIFY)),
        )
        val customService = "12345678-1234-5678-1234-56789abcdef0"
        val customWrite = "12345678-1234-5678-1234-56789abcdef1"
        val customNotify = "12345678-1234-5678-1234-56789abcdef2"
        val custom = BleGattService(
            uuid = customService.uppercase(),
            characteristics = listOf(
                BleGattCharacteristic(customWrite.uppercase(), customService, BleCharacteristicProperties.WRITE_NO_RESPONSE),
                BleGattCharacteristic(customNotify.uppercase(), customService, BleCharacteristicProperties.NOTIFY),
            ),
        )
        val resolved = BleProfileRegistry.resolve(listOf(generic, custom))
        assertNotNull(resolved)
        resolved!!
        assertFalse(resolved.isKnownProfile)
        assertEquals(CompatibilityStatus.PARTIALLY_SUPPORTED, resolved.status)
        assertEquals("auto:$customService:$customWrite:$customNotify", resolved.profileId)
        assertEquals(customService, resolved.serviceUuid)
        assertEquals(customWrite, resolved.writeUuid)
        assertEquals(customNotify, resolved.notifyUuid)
        assertFalse(resolved.writeWithResponse)
        assertFalse(resolved.useIndication)
        assertTrue(resolved.notes.contains("not hardware-verified", ignoreCase = true))

        // No writable or no notify/indicate characteristic => no profile invented.
        assertNull(BleProfileRegistry.resolve(emptyList()))
        assertNull(BleProfileRegistry.resolve(listOf(
            BleGattService("2000", listOf(BleGattCharacteristic("2001", "2000", BleCharacteristicProperties.WRITE)))
        )))
        assertNull(BleProfileRegistry.resolve(listOf(
            BleGattService("2000", listOf(BleGattCharacteristic("2001", "2000", BleCharacteristicProperties.NOTIFY)))
        )))
        assertNull(BleProfileRegistry.resolve(listOf(generic)))
    }

    // ---------------------------------------------------------------------------------------
    // BLE transport lifecycle
    // ---------------------------------------------------------------------------------------

    @Test fun openNegotiatesMtuEnablesNotificationsAndChunksWritesByMtu() = runTest {
        val client = FakeBleGattClient(services = listOf(ffe0Service()), mtuResult = 23)
        val transport = BleGattTransport(client, requestedMtu = 247, operationTimeoutMs = 1000)
        transport.open()
        assertTrue(transport.isOpen)
        assertEquals(1, client.connectCalls)
        assertEquals(247, client.requestedMtu)
        assertEquals(23, transport.negotiatedMtu.value)
        assertNull(transport.mtuNegotiationError)
        val resolved = transport.resolvedProfile.value
        assertNotNull(resolved)
        assertEquals("ffe0-ffe1", resolved!!.profileId)
        assertEquals(1, client.notificationCalls.size)
        val notify = client.notificationCalls.single()
        assertEquals(BleUuids.normalize("FFE0"), notify.serviceUuid)
        assertEquals(BleUuids.normalize("FFE1"), notify.characteristicUuid)
        assertTrue(notify.enable)
        assertFalse(notify.useIndication)

        val payload = ByteArray(45) { (it + 1).toByte() }
        transport.write(payload)
        assertEquals(listOf(20, 20, 5), client.writes.map { it.data.size })
        assertArrayEquals(payload, client.writes.flatMap { it.data.toList() }.toByteArray())
        assertTrue(client.writes.all { it.withResponse })
        assertTrue(client.writes.all { it.serviceUuid == BleUuids.normalize("FFE0") && it.characteristicUuid == BleUuids.normalize("FFE1") })

        // Notification fragments from the wrong characteristic are ignored; matching ones reassemble at '>'.
        val reply = async { transport.readUntilPrompt(1000) }
        runCurrent()
        client.emit("41 0C 1A", "0000ffe2-0000-1000-8000-00805f9b34fb")
        client.emit("41 0C ", BleUuids.normalize("FFE1"))
        runCurrent()
        client.emit("1A F8\r\r>", BleUuids.normalize("FFE1"))
        val result = reply.await()
        assertFalse(result.timedOut)
        assertFalse(result.eof)
        assertEquals("41 0C 1A F8\r\r>".dropLast(1), result.data)

        transport.close()
        assertFalse(transport.isOpen)
        assertNull(client.listener)
        assertTrue(client.disconnectCalls >= 1)
    }

    @Test fun indicationOnlyWriteNoResponseProfileUsesCorrectFlags() = runTest {
        val services = listOf(
            BleGattService(
                uuid = "FFF0",
                characteristics = listOf(
                    BleGattCharacteristic("FFF1", "FFF0", BleCharacteristicProperties.INDICATE),
                    BleGattCharacteristic("FFF2", "FFF0", BleCharacteristicProperties.WRITE_NO_RESPONSE),
                ),
            )
        )
        val client = FakeBleGattClient(services = services, mtuResult = 247)
        val transport = BleGattTransport(client, preferredProfileId = "fff0-fff2")
        transport.open()
        val resolved = transport.resolvedProfile.value!!
        assertEquals("fff0-fff2", resolved.profileId)
        assertTrue(resolved.useIndication)
        assertFalse(resolved.writeWithResponse)
        assertTrue(client.notificationCalls.single().useIndication)
        assertEquals(247, transport.negotiatedMtu.value)

        transport.write("ATZ\r".toByteArray(Charsets.US_ASCII))
        assertEquals(1, client.writes.size)
        assertFalse(client.writes.single().withResponse)
        transport.close()
    }

    @Test fun mtuNegotiationFailureFallsBackTo23AndStillWorks() = runTest {
        val client = FakeBleGattClient(
            services = listOf(ffe0Service()),
            mtuError = BleGattException("MTU rejected", ObdErrorType.ADAPTER_ERROR),
        )
        val transport = BleGattTransport(client)
        transport.open()
        assertTrue(transport.isOpen)
        assertEquals(23, transport.negotiatedMtu.value)
        assertNotNull(transport.mtuNegotiationError)
        transport.write(ByteArray(21) { 0x41 })
        assertEquals(listOf(20, 1), client.writes.map { it.data.size })
        transport.close()
    }

    @Test fun openFailuresAreTypedCleanedUpAndSecretsNeverInferred() = runTest {
        // No matching profile.
        val noProfile = FakeBleGattClient(services = listOf(BleGattService("2000", emptyList())))
        val t1 = BleGattTransport(noProfile)
        try {
            t1.open(); fail("expected unsupported")
        } catch (e: ObdException) {
            assertEquals(ObdErrorType.UNSUPPORTED_ADAPTER, e.error.type)
            assertEquals(ConnectionStage.TRANSPORT_CONNECTED, e.error.stage)
            assertNotNull(e.error.recovery)
        }
        assertFalse(t1.isOpen)
        assertNull(noProfile.listener)
        assertTrue(noProfile.disconnectCalls >= 1)

        // Explicit profile missing on this device.
        val wrongProfile = FakeBleGattClient(services = listOf(ffe0Service()))
        val t2 = BleGattTransport(wrongProfile, preferredProfileId = "nordic-uart")
        try {
            t2.open(); fail("expected unsupported")
        } catch (e: ObdException) {
            assertEquals(ObdErrorType.UNSUPPORTED_ADAPTER, e.error.type)
            assertTrue(e.error.message.contains("nordic-uart"))
        }

        // Connect failure / permission denial via GATT exception.
        val denied = FakeBleGattClient(connectError = BleGattException("permission", ObdErrorType.PERMISSION_DENIED))
        val t3 = BleGattTransport(denied)
        try {
            t3.open(); fail("expected denied")
        } catch (e: ObdException) {
            assertEquals(ObdErrorType.PERMISSION_DENIED, e.error.type)
            assertNotNull(e.error.recovery)
        }
        assertTrue(denied.disconnectCalls >= 1)

        // Platform SecurityException during connect.
        val security = FakeBleGattClient(connectError = SecurityException("missing BLUETOOTH_CONNECT"))
        val t4 = BleGattTransport(security)
        try {
            t4.open(); fail("expected denied")
        } catch (e: ObdException) {
            assertEquals(ObdErrorType.PERMISSION_DENIED, e.error.type)
            assertEquals(ConnectionStage.TRANSPORT_CONNECTING, e.error.stage)
            assertNotNull(e.error.recovery)
        }

        // Notification enable failure after profile discovery.
        val notifyFail = FakeBleGattClient(
            services = listOf(ffe0Service()),
            notificationsError = BleGattException("CCCD refused", ObdErrorType.ADAPTER_INIT_FAILED),
        )
        val t5 = BleGattTransport(notifyFail)
        try {
            t5.open(); fail("expected init failure")
        } catch (e: ObdException) {
            assertEquals(ObdErrorType.ADAPTER_INIT_FAILED, e.error.type)
            assertEquals(ConnectionStage.TRANSPORT_CONNECTED, e.error.stage)
            assertNotNull(e.error.recovery)
            assertTrue(e.error.recovery!!.contains("profile", ignoreCase = true))
        }
        assertFalse(t5.isOpen)
        assertNull(notifyFail.listener)
    }

    @Test fun readTimeoutReturnsPartialFrameThenRecoversAndDisconnectYieldsEof() = runTest {
        val client = FakeBleGattClient(services = listOf(ffe0Service()), mtuResult = 247)
        val transport = BleGattTransport(client)
        transport.open()

        client.emit("41 0C", BleUuids.normalize("FFE1"))
        val timedOut = transport.readUntilPrompt(100)
        assertTrue(timedOut.timedOut)
        assertFalse(timedOut.eof)
        assertEquals("41 0C", timedOut.data)
        assertTrue(transport.isOpen)

        client.emit("41 0D 32\r\r>", BleUuids.normalize("FFE1"))
        val ok = transport.readUntilPrompt(100)
        assertFalse(ok.timedOut)
        assertEquals("41 0D 32\r\r", ok.data)

        val pending = async { transport.readUntilPrompt(5_000) }
        runCurrent()
        client.emit("41 0C 1A", BleUuids.normalize("FFE1"))
        runCurrent()
        client.remoteDisconnect("adapter power lost")
        val disconnected = pending.await()
        assertTrue(disconnected.eof)
        assertEquals("41 0C 1A", disconnected.data)
        assertFalse(transport.isOpen)
        try {
            transport.write("AT".toByteArray(Charsets.US_ASCII))
            fail("expected disconnected")
        } catch (e: ObdException) {
            assertEquals(ObdErrorType.DISCONNECTED, e.error.type)
        }
    }

    @Test fun writeFailuresCloseTransportAndMapToTypedErrors() = runTest {
        val client = FakeBleGattClient(services = listOf(ffe0Service()), mtuResult = 247)
        val transport = BleGattTransport(client)
        transport.open()
        client.writeError = BleGattException("permission revoked", ObdErrorType.PERMISSION_DENIED)
        try {
            transport.write("ATZ\r".toByteArray(Charsets.US_ASCII))
            fail("expected denied")
        } catch (e: ObdException) {
            assertEquals(ObdErrorType.PERMISSION_DENIED, e.error.type)
            assertEquals(ConnectionStage.TRANSPORT_CONNECTED, e.error.stage)
            assertNotNull(e.error.recovery)
        }
        assertFalse(transport.isOpen)
        assertNull(client.listener)

        // Re-open, then simulate a link-loss GATT failure on write.
        client.writeError = null
        transport.open()
        client.writeError = BleGattException("GATT 133", ObdErrorType.CONNECTION_FAILED, gattStatus = 133)
        try {
            transport.write("ATZ\r".toByteArray(Charsets.US_ASCII))
            fail("expected disconnect")
        } catch (e: ObdException) {
            assertEquals(ObdErrorType.DISCONNECTED, e.error.type)
            assertTrue(e.error.recovery!!.contains("Reconnect", ignoreCase = true))
        }
        assertFalse(transport.isOpen)

        // Re-open, then a platform SecurityException on write.
        client.writeError = null
        transport.open()
        client.writeError = SecurityException("BLUETOOTH_CONNECT revoked")
        try {
            transport.write("ATZ\r".toByteArray(Charsets.US_ASCII))
            fail("expected denied")
        } catch (e: ObdException) {
            assertEquals(ObdErrorType.PERMISSION_DENIED, e.error.type)
        }
        assertFalse(transport.isOpen)
    }

    @Test fun readBeforeOpenIsDisconnectedAndClosedTransportReturnsEof() = runTest {
        val client = FakeBleGattClient(services = listOf(ffe0Service()))
        val transport = BleGattTransport(client)
        try {
            transport.readUntilPrompt(50)
            fail("expected disconnected")
        } catch (e: ObdException) {
            assertEquals(ObdErrorType.DISCONNECTED, e.error.type)
            assertEquals(ConnectionStage.TRANSPORT_CONNECTING, e.error.stage)
        }
        transport.open()
        client.emit("partial", BleUuids.normalize("FFE1"))
        transport.close()
        val afterClose = transport.readUntilPrompt(50)
        assertTrue(afterClose.eof)
        assertTrue(afterClose.data.isEmpty())
    }

    @Test fun gattStatusDescriptionsGiveActionableRecovery() {
        assertTrue(BleGattStatus.describe(133).contains("133"))
        assertTrue(BleGattStatus.describe(8).contains("timed out", ignoreCase = true))
        assertTrue(BleGattStatus.describe(19).contains("closed"))
        assertTrue(BleGattStatus.describe(22).contains("stack"))
        assertTrue(BleGattStatus.describe(34).contains("timeout", ignoreCase = true))
        assertTrue(BleGattStatus.describe(null).contains("Unknown"))
        assertTrue(BleGattStatus.describe(99).contains("99"))
    }
}
