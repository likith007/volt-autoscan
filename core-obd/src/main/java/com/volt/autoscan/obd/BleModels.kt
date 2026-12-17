package com.volt.autoscan.obd

/** GATT characteristic property bit masks (same values as Android BluetoothGattCharacteristic). */
object BleCharacteristicProperties {
    const val READ = 0x02
    const val WRITE_NO_RESPONSE = 0x04
    const val WRITE = 0x08
    const val NOTIFY = 0x10
    const val INDICATE = 0x20
}

data class BleGattCharacteristic(
    val uuid: String,
    val serviceUuid: String,
    val properties: Int,
    val descriptors: List<String> = emptyList(),
) {
    val canRead: Boolean get() = properties and BleCharacteristicProperties.READ != 0
    val canWrite: Boolean get() = properties and BleCharacteristicProperties.WRITE != 0
    val canWriteNoResponse: Boolean get() = properties and BleCharacteristicProperties.WRITE_NO_RESPONSE != 0
    val canNotify: Boolean get() = properties and BleCharacteristicProperties.NOTIFY != 0
    val canIndicate: Boolean get() = properties and BleCharacteristicProperties.INDICATE != 0
    val canWriteAtAll: Boolean get() = canWrite || canWriteNoResponse
    val canReceiveNotifications: Boolean get() = canNotify || canIndicate
}

data class BleGattService(
    val uuid: String,
    val characteristics: List<BleGattCharacteristic>,
)

object BleUuids {
    private const val BASE_SUFFIX = "-0000-1000-8000-00805f9b34fb"

    /** Expands 4/8-hex short UUIDs to the canonical 128-bit Bluetooth base UUID and lowercases. */
    fun normalize(raw: String): String {
        val s = raw.trim().lowercase()
        val hex = s.removePrefix("0x").replace("-", "")
        if (hex.length == 32 && hex.all { it in '0'..'9' || it in 'a'..'f' }) {
            return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20)}"
        }
        val isHex = hex.all { it in '0'..'9' || it in 'a'..'f' }
        if (!isHex) return s
        return when (hex.length) {
            4 -> "0000$hex$BASE_SUFFIX"
            8 -> "$hex$BASE_SUFFIX"
            else -> s
        }
    }
}

data class BleProfile(
    val id: String,
    val displayName: String,
    val serviceUuid: String,
    val writeUuid: String,
    val notifyUuid: String,
    val status: CompatibilityStatus,
    val notes: String,
) {
    init {
        require(id != BleProfileRegistry.AUTO_PROFILE_ID) { "auto is reserved" }
    }
}

data class ResolvedBleProfile(
    val profileId: String,
    val displayName: String,
    val serviceUuid: String,
    val writeUuid: String,
    val notifyUuid: String,
    val useIndication: Boolean,
    val writeWithResponse: Boolean,
    val isKnownProfile: Boolean,
    val status: CompatibilityStatus,
    val notes: String,
)

/**
 * Registry of BLE GATT serial bridge profiles. There is no single universal OBD-II BLE UUID
 * profile: adapters use different vendor services/characteristics. These are interface profiles
 * discovered from GATT services, not brand guarantees. Hardware has not been tested; see
 * docs/ADAPTER_COMPATIBILITY.md.
 */
object BleProfileRegistry {
    const val AUTO_PROFILE_ID = "auto"

    val profiles: List<BleProfile> = listOf(
        BleProfile(
            id = "ffe0-ffe1",
            displayName = "BLE UART FFE0/FFE1",
            serviceUuid = BleUuids.normalize("FFE0"),
            writeUuid = BleUuids.normalize("FFE1"),
            notifyUuid = BleUuids.normalize("FFE1"),
            status = CompatibilityStatus.COMPATIBLE_BY_INTERFACE,
            notes = "Community-reported BLE serial profile used by some ELM327 BLE adapters. Not universal and not hardware-verified.",
        ),
        BleProfile(
            id = "fff0-fff2",
            displayName = "BLE UART FFF0/FFF1/FFF2",
            serviceUuid = BleUuids.normalize("FFF0"),
            writeUuid = BleUuids.normalize("FFF2"),
            notifyUuid = BleUuids.normalize("FFF1"),
            status = CompatibilityStatus.COMPATIBLE_BY_INTERFACE,
            notes = "Community-reported BLE serial profile (write FFF2, notify FFF1). Some adapters swap or omit characteristics; not hardware-verified.",
        ),
        BleProfile(
            id = "nordic-uart",
            displayName = "Nordic UART Service (NUS)",
            serviceUuid = BleUuids.normalize("6E400001-B5A3-F393-E0A9-E50E24DCCA9E"),
            writeUuid = BleUuids.normalize("6E400002-B5A3-F393-E0A9-E50E24DCCA9E"),
            notifyUuid = BleUuids.normalize("6E400003-B5A3-F393-E0A9-E50E24DCCA9E"),
            status = CompatibilityStatus.COMPATIBLE_BY_INTERFACE,
            notes = "Generic Nordic UART Service bridge profile; only useful if an adapter exposes this custom service. Not hardware-verified.",
        ),
    )

    fun profileById(id: String): BleProfile? = profiles.firstOrNull { it.id == id }

    /**
     * Resolves a profile from discovered GATT services. A specific profile ID requires that
     * exact service/characteristic layout; "auto" tries known profiles in order and then
     * discovers a writable characteristic paired with a notify/indicate characteristic in a
     * non-standard service. It never assumes a universal UUID.
     */
    fun resolve(services: List<BleGattService>, preferredProfileId: String = AUTO_PROFILE_ID): ResolvedBleProfile? {
        val normalized = services.map { svc ->
            BleGattService(
                uuid = BleUuids.normalize(svc.uuid),
                characteristics = svc.characteristics.map { c ->
                    c.copy(uuid = BleUuids.normalize(c.uuid), serviceUuid = BleUuids.normalize(svc.uuid))
                },
            )
        }
        if (preferredProfileId != AUTO_PROFILE_ID) {
            val profile = profileById(preferredProfileId) ?: return null
            val service = normalized.firstOrNull { it.uuid == profile.serviceUuid } ?: return null
            return resolveCharacteristicPair(service, profile.writeUuid, profile.notifyUuid, profile, isKnown = true)
        }
        for (profile in profiles) {
            val service = normalized.firstOrNull { it.uuid == profile.serviceUuid } ?: continue
            resolveCharacteristicPair(service, profile.writeUuid, profile.notifyUuid, profile, isKnown = true)?.let { return it }
        }
        return heuristicResolve(normalized)
    }

    private fun resolveCharacteristicPair(
        service: BleGattService,
        writeUuid: String,
        notifyUuid: String,
        profile: BleProfile?,
        isKnown: Boolean,
    ): ResolvedBleProfile? {
        val write = service.characteristics.firstOrNull { it.uuid == writeUuid && it.canWriteAtAll } ?: return null
        val notify = service.characteristics.firstOrNull { it.uuid == notifyUuid && it.canReceiveNotifications } ?: return null
        val useIndication = !notify.canNotify && notify.canIndicate
        return ResolvedBleProfile(
            profileId = profile?.id ?: "auto:${service.uuid}:${write.uuid}:${notify.uuid}",
            displayName = profile?.displayName ?: "Discovered BLE UART profile",
            serviceUuid = service.uuid,
            writeUuid = write.uuid,
            notifyUuid = notify.uuid,
            useIndication = useIndication,
            writeWithResponse = write.canWrite,
            isKnownProfile = isKnown,
            status = profile?.status ?: CompatibilityStatus.PARTIALLY_SUPPORTED,
            notes = profile?.notes ?: "Heuristically discovered from writable + notify/indicate characteristics; not hardware-verified and not a universal profile.",
        )
    }

    private fun heuristicResolve(services: List<BleGattService>): ResolvedBleProfile? {
        val ignored = setOf(
            BleUuids.normalize("1800"), // Generic Access
            BleUuids.normalize("1801"), // Generic Attribute
            BleUuids.normalize("180A"), // Device Information
            BleUuids.normalize("180F"), // Battery Service
        )
        for (service in services) {
            if (service.uuid in ignored) continue
            val writable = service.characteristics.filter { it.canWriteAtAll }
            if (writable.isEmpty()) continue
            val notifyAll = service.characteristics.filter { it.canReceiveNotifications }
            if (notifyAll.isEmpty()) continue
            for (write in writable) {
                val notify = notifyAll.firstOrNull { it.uuid != write.uuid } ?: notifyAll.firstOrNull { it.uuid == write.uuid } ?: continue
                val useIndication = !notify.canNotify && notify.canIndicate
                return ResolvedBleProfile(
                    profileId = "auto:${service.uuid}:${write.uuid}:${notify.uuid}",
                    displayName = "Discovered BLE UART profile",
                    serviceUuid = service.uuid,
                    writeUuid = write.uuid,
                    notifyUuid = notify.uuid,
                    useIndication = useIndication,
                    writeWithResponse = write.canWrite,
                    isKnownProfile = false,
                    status = CompatibilityStatus.PARTIALLY_SUPPORTED,
                    notes = "Heuristically discovered from writable + notify/indicate characteristics; not hardware-verified and not a universal profile.",
                )
            }
        }
        return null
    }
}

/** Exception raised by BLE GATT client implementations with a typed failure reason. */
class BleGattException(
    message: String,
    val errorType: ObdErrorType = ObdErrorType.CONNECTION_FAILED,
    val gattStatus: Int? = null,
    cause: Throwable? = null,
) : Exception(message, cause)

interface BleGattListener {
    fun onNotification(characteristicUuid: String, data: ByteArray)
    fun onDisconnected(reason: String?)
}

/**
 * Minimal testable GATT client abstraction. Implementations serialise GATT operations and
 * enforce the passed operation timeouts; Android implementation is [AndroidBleGattClient].
 */
interface BleGattClient {
    var listener: BleGattListener?
    suspend fun connect(timeoutMs: Int)
    suspend fun discoverServices(timeoutMs: Int): List<BleGattService>
    suspend fun requestMtu(mtu: Int, timeoutMs: Int): Int
    suspend fun setNotifications(
        serviceUuid: String,
        characteristicUuid: String,
        enable: Boolean,
        useIndication: Boolean,
        timeoutMs: Int,
    )
    suspend fun writeCharacteristic(
        serviceUuid: String,
        characteristicUuid: String,
        data: ByteArray,
        withResponse: Boolean,
        timeoutMs: Int,
    )
    suspend fun readCharacteristic(serviceUuid: String, characteristicUuid: String, timeoutMs: Int): ByteArray
    fun disconnect()
}

object BleGattStatus {
    /** Human-readable recovery text for common Android GATT status/connection failures. */
    fun describe(status: Int?): String = when (status) {
        133 -> "GATT error 133 (generic Android BLE stack failure). Move closer, toggle Bluetooth, close other BLE apps and retry."
        8 -> "GATT connection timed out (status 8). Move closer to the adapter and retry."
        19 -> "The BLE adapter closed the connection (status 19). Power-cycle the adapter and retry."
        22 -> "The local Bluetooth stack terminated the connection (status 22). Toggle Bluetooth and retry."
        34 -> "BLE connection timeout (status 34). Move closer and retry."
        null -> "Unknown GATT failure."
        else -> "GATT failure (status $status)."
    }
}
