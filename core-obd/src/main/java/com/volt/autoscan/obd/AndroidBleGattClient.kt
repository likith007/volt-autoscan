package com.volt.autoscan.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * Android [BleGattClient] backed by [BluetoothGatt]. All GATT operations are serialised (Android
 * permits only one outstanding GATT operation), each await has a timeout, and callbacks complete
 * the matching pending operation. API 33+ method overloads are used behind version guards; older
 * releases use the deprecated forms. Requires BLUETOOTH_CONNECT on API 31+; callers check it.
 */
@SuppressLint("MissingPermission")
class AndroidBleGattClient(
    context: Context,
    private val device: BluetoothDevice,
) : BleGattClient {

    private val appContext = context.applicationContext
    private val lock = Any()
    private val opMutex = Mutex()

    private var gatt: BluetoothGatt? = null

    @Volatile
    override var listener: BleGattListener? = null

    private var pending: PendingOp? = null
    private var closingByUs = false

    private fun isCurrent(g: BluetoothGatt): Boolean = synchronized(lock) { gatt === g && !closingByUs }

    private enum class OpType { CONNECT, DISCOVER, MTU, DESCRIPTOR_WRITE, CHARACTERISTIC_WRITE, CHARACTERISTIC_READ }

    private class PendingOp(
        val type: OpType,
        val success: (Any?) -> Unit,
        val failure: (Throwable) -> Unit,
    )

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            // Ignore late callbacks from an old/closed GATT instance so they can never fail a new connect.
            if (!isCurrent(g)) return
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                complete(OpType.CONNECT) { Result.success(Unit) }
                return
            }
            if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                val errorType = if (status == BluetoothGatt.GATT_SUCCESS) ObdErrorType.DISCONNECTED else ObdErrorType.CONNECTION_FAILED
                val message = if (status == BluetoothGatt.GATT_SUCCESS) "BLE connection closed" else "BLE connection failed: ${BleGattStatus.describe(status)}"
                failAll(BleGattException(message, errorType, status))
                handleUnexpectedDisconnect(g, status)
                return
            }
            if (status != BluetoothGatt.GATT_SUCCESS) {
                failAll(BleGattException("BLE GATT error during connection: ${BleGattStatus.describe(status)}", ObdErrorType.CONNECTION_FAILED, status))
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (!isCurrent(g)) return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                val services = try {
                    g.services.orEmpty().map { it.toModel() }
                } catch (e: SecurityException) {
                    complete(OpType.DISCOVER) {
                        Result.failure(BleGattException("Bluetooth permission denied while reading GATT services", ObdErrorType.PERMISSION_DENIED, cause = e))
                    }
                    return
                } catch (e: Exception) {
                    complete(OpType.DISCOVER) {
                        Result.failure(BleGattException("Could not read GATT services: ${e.message ?: "unknown error"}", ObdErrorType.ADAPTER_INIT_FAILED, cause = e))
                    }
                    return
                }
                complete(OpType.DISCOVER) { Result.success(services) }
            } else {
                complete(OpType.DISCOVER) {
                    Result.failure(
                        BleGattException(
                            "BLE service discovery failed: ${BleGattStatus.describe(status)}",
                            ObdErrorType.ADAPTER_INIT_FAILED,
                            status,
                        )
                    )
                }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            if (!isCurrent(g)) return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                complete(OpType.MTU) { Result.success(mtu) }
            } else {
                complete(OpType.MTU) {
                    Result.failure(
                        BleGattException(
                            "BLE MTU negotiation failed: ${BleGattStatus.describe(status)}",
                            ObdErrorType.ADAPTER_INIT_FAILED,
                            status,
                        )
                    )
                }
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (!isCurrent(g)) return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                complete(OpType.DESCRIPTOR_WRITE) { Result.success(Unit) }
            } else {
                complete(OpType.DESCRIPTOR_WRITE) {
                    Result.failure(
                        BleGattException(
                            "BLE descriptor write failed: ${BleGattStatus.describe(status)}",
                            ObdErrorType.ADAPTER_INIT_FAILED,
                            status,
                        )
                    )
                }
            }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            if (!isCurrent(g)) return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                complete(OpType.CHARACTERISTIC_WRITE) { Result.success(Unit) }
            } else {
                complete(OpType.CHARACTERISTIC_WRITE) {
                    Result.failure(
                        BleGattException(
                            "BLE characteristic write failed: ${BleGattStatus.describe(status)}",
                            ObdErrorType.CONNECTION_FAILED,
                            status,
                        )
                    )
                }
            }
        }

        override fun onCharacteristicRead(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            if (!isCurrent(g)) return
            handleCharacteristicRead(characteristic, status, characteristic.value ?: byteArrayOf())
        }

        override fun onCharacteristicRead(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int,
        ) {
            if (!isCurrent(g)) return
            handleCharacteristicRead(characteristic, status, value)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (!isCurrent(g)) return
            @Suppress("DEPRECATION")
            handleNotification(characteristic, characteristic.value ?: byteArrayOf())
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            if (!isCurrent(g)) return
            handleNotification(characteristic, value)
        }
    }

    private fun handleCharacteristicRead(characteristic: BluetoothGattCharacteristic, status: Int, value: ByteArray) {
        if (status == BluetoothGatt.GATT_SUCCESS) {
            complete(OpType.CHARACTERISTIC_READ) { Result.success(value) }
        } else {
            complete(OpType.CHARACTERISTIC_READ) {
                Result.failure(
                    BleGattException(
                        "BLE characteristic read failed: ${BleGattStatus.describe(status)}",
                        ObdErrorType.CONNECTION_FAILED,
                        status,
                    )
                )
            }
        }
    }

    private fun handleNotification(characteristic: BluetoothGattCharacteristic, value: ByteArray) {
        val callbackListener = listener ?: return
        runCatching { callbackListener.onNotification(BleUuids.normalize(characteristic.uuid.toString()), value) }
    }

    private fun BluetoothGattService.toModel(): BleGattService = BleGattService(
        uuid = BleUuids.normalize(uuid.toString()),
        characteristics = characteristics.orEmpty().map { c ->
            BleGattCharacteristic(
                uuid = BleUuids.normalize(c.uuid.toString()),
                serviceUuid = BleUuids.normalize(uuid.toString()),
                properties = c.properties,
                descriptors = c.descriptors.orEmpty().map { BleUuids.normalize(it.uuid.toString()) },
            )
        },
    )

    private fun complete(type: OpType, result: () -> Result<Any?>) {
        val op = synchronized(lock) {
            val p = pending
            if (p != null && p.type == type) {
                pending = null
                p
            } else {
                null
            }
        } ?: return
        result().fold(onSuccess = op.success, onFailure = op.failure)
    }

    private fun failAll(error: Throwable) {
        val op = synchronized(lock) {
            val p = pending
            pending = null
            p
        }
        op?.failure(error)
    }

    private fun handleUnexpectedDisconnect(g: BluetoothGatt, status: Int) {
        var notifyListener = false
        synchronized(lock) {
            val wasCurrent = gatt === g
            if (wasCurrent) gatt = null
            // Ignore late callbacks from a previous BluetoothGatt instance that was replaced or closed.
            if (wasCurrent && !closingByUs) {
                closingByUs = true
                notifyListener = true
            }
        }
        if (synchronized(lock) { gatt !== null } && !notifyListener) {
            // A newer connection was established after this callback arrived; do not close it.
            return
        }
        runCatching { g.close() }
        if (notifyListener) listener?.onDisconnected(BleGattStatus.describe(status))
    }

    private fun currentGatt(): BluetoothGatt = synchronized(lock) { gatt }
        ?: throw BleGattException("BLE GATT is not connected", ObdErrorType.CONNECTION_FAILED)

    private suspend fun <T> awaitOp(
        type: OpType,
        timeoutMs: Int,
        initiate: (BluetoothGatt) -> Boolean,
    ): T {
        val g = currentGatt()
        val deferred = CompletableDeferred<T>()
        val op = PendingOp(
            type = type,
            success = { value ->
                @Suppress("UNCHECKED_CAST")
                deferred.complete(value as T)
            },
            failure = { error -> deferred.completeExceptionally(error) },
        )
        synchronized(lock) {
            if (pending != null) {
                throw BleGattException("Another BLE GATT operation is still pending", ObdErrorType.CONNECTION_FAILED)
            }
            pending = op
        }
        try {
            val started = try {
                initiate(g)
            } catch (e: SecurityException) {
                throw BleGattException("Bluetooth permission denied during ${type.name.lowercase()}", ObdErrorType.PERMISSION_DENIED, cause = e)
            }
            if (!started) {
                throw BleGattException("Android rejected the BLE ${type.name.lowercase()} request", ObdErrorType.CONNECTION_FAILED)
            }
            val result = withTimeoutOrNull(timeoutMs.coerceAtLeast(1).toLong()) { deferred.await() }
            if (result == null) {
                // The timed-out operation may still be in flight in the Android BLE stack. Closing
                // the GATT makes the client ignore any late callback instead of letting it complete
                // a later operation of the same type.
                synchronized(lock) { if (pending === op) pending = null }
                disconnect()
                throw BleGattException("BLE ${type.name.lowercase()} timed out after $timeoutMs ms", ObdErrorType.TIMEOUT)
            }
            return result
        } finally {
            synchronized(lock) { if (pending === op) pending = null }
        }
    }

    @SuppressLint("MissingPermission")
    override suspend fun connect(timeoutMs: Int) {
        opMutex.withLock {
            disconnect()
            val deferred = CompletableDeferred<Unit>()
            val op = PendingOp(
                type = OpType.CONNECT,
                success = { deferred.complete(Unit) },
                failure = { error -> deferred.completeExceptionally(error) },
            )
            synchronized(lock) {
                closingByUs = false
                pending = op
            }
            val newGatt = try {
                device.connectGatt(appContext, false, callback, BluetoothDevice.TRANSPORT_LE)
            } catch (e: SecurityException) {
                clearPending(op)
                throw BleGattException("Bluetooth permission denied while connecting BLE adapter", ObdErrorType.PERMISSION_DENIED, cause = e)
            } catch (e: Exception) {
                clearPending(op)
                throw BleGattException("Could not start BLE GATT connection: ${e.message ?: "unknown error"}", ObdErrorType.CONNECTION_FAILED, cause = e)
            }
            if (newGatt == null) {
                clearPending(op)
                throw BleGattException("Android returned no BluetoothGatt instance", ObdErrorType.CONNECTION_FAILED)
            }
            val stillWanted = synchronized(lock) {
                if (pending === op && !closingByUs) {
                    gatt = newGatt
                    true
                } else {
                    false
                }
            }
            if (!stillWanted) {
                runCatching { newGatt.disconnect() }
                runCatching { newGatt.close() }
                throw BleGattException("BLE connection was closed before it started", ObdErrorType.DISCONNECTED)
            }
            try {
                val completed = withTimeoutOrNull(timeoutMs.coerceAtLeast(1).toLong()) { deferred.await() }
                if (completed == null) {
                    disconnect()
                    throw BleGattException("BLE connection timed out after $timeoutMs ms", ObdErrorType.TIMEOUT)
                }
            } catch (e: CancellationException) {
                clearPending(op)
                disconnect()
                throw e
            } catch (e: BleGattException) {
                clearPending(op)
                disconnect()
                throw e
            } finally {
                clearPending(op)
            }
        }
    }

    private fun clearPending(op: PendingOp) {
        synchronized(lock) { if (pending === op) pending = null }
    }

    override suspend fun discoverServices(timeoutMs: Int): List<BleGattService> =
        opMutex.withLock {
            awaitOp<List<BleGattService>>(OpType.DISCOVER, timeoutMs) { g -> g.discoverServices() }
        }

    @SuppressLint("MissingPermission")
    override suspend fun requestMtu(mtu: Int, timeoutMs: Int): Int =
        opMutex.withLock {
            awaitOp<Int>(OpType.MTU, timeoutMs) { g -> g.requestMtu(mtu) }
        }

    @SuppressLint("MissingPermission")
    override suspend fun setNotifications(
        serviceUuid: String,
        characteristicUuid: String,
        enable: Boolean,
        useIndication: Boolean,
        timeoutMs: Int,
    ) {
        opMutex.withLock {
            val g = currentGatt()
            val characteristic = findCharacteristic(g, serviceUuid, characteristicUuid)
                ?: throw BleGattException("BLE characteristic $characteristicUuid was not found", ObdErrorType.UNSUPPORTED_ADAPTER)
            val cccdUuid = UUID.fromString(CCCD_UUID)
            val descriptor = try {
                characteristic.getDescriptor(cccdUuid)
            } catch (e: SecurityException) {
                throw BleGattException("Bluetooth permission denied while configuring notifications", ObdErrorType.PERMISSION_DENIED, cause = e)
            } ?: throw BleGattException(
                "BLE characteristic $characteristicUuid has no CCCD descriptor; notifications cannot be enabled",
                ObdErrorType.UNSUPPORTED_ADAPTER,
            )
            val enabled = try {
                g.setCharacteristicNotification(characteristic, enable)
            } catch (e: SecurityException) {
                throw BleGattException("Bluetooth permission denied while enabling notifications", ObdErrorType.PERMISSION_DENIED, cause = e)
            }
            if (!enabled) {
                throw BleGattException("Android rejected enabling notifications for $characteristicUuid", ObdErrorType.ADAPTER_INIT_FAILED)
            }
            val value = when {
                !enable -> BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
                useIndication -> BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                else -> BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            }
            awaitOp<Unit>(OpType.DESCRIPTOR_WRITE, timeoutMs) { gatt ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    gatt.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    descriptor.value = value
                    @Suppress("DEPRECATION")
                    gatt.writeDescriptor(descriptor)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    override suspend fun writeCharacteristic(
        serviceUuid: String,
        characteristicUuid: String,
        data: ByteArray,
        withResponse: Boolean,
        timeoutMs: Int,
    ) {
        opMutex.withLock {
            val g = currentGatt()
            val characteristic = findCharacteristic(g, serviceUuid, characteristicUuid)
                ?: throw BleGattException("BLE characteristic $characteristicUuid was not found", ObdErrorType.UNSUPPORTED_ADAPTER)
            val writeType = if (withResponse) {
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            } else {
                BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            }
            if (!withResponse) {
                val started = try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        g.writeCharacteristic(characteristic, data, writeType) == BluetoothStatusCodes.SUCCESS
                    } else {
                        @Suppress("DEPRECATION")
                        run {
                            characteristic.writeType = writeType
                            characteristic.value = data
                        }
                        g.writeCharacteristic(characteristic)
                    }
                } catch (e: SecurityException) {
                    throw BleGattException("Bluetooth permission denied during BLE write", ObdErrorType.PERMISSION_DENIED, cause = e)
                }
                if (!started) {
                    throw BleGattException("Android rejected the BLE characteristic write", ObdErrorType.CONNECTION_FAILED)
                }
                return@withLock
            }
            awaitOp<Unit>(OpType.CHARACTERISTIC_WRITE, timeoutMs) { gatt ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    gatt.writeCharacteristic(characteristic, data, writeType) == BluetoothStatusCodes.SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    run {
                        characteristic.writeType = writeType
                        characteristic.value = data
                    }
                    gatt.writeCharacteristic(characteristic)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    override suspend fun readCharacteristic(serviceUuid: String, characteristicUuid: String, timeoutMs: Int): ByteArray =
        opMutex.withLock {
            val g = currentGatt()
            val characteristic = findCharacteristic(g, serviceUuid, characteristicUuid)
                ?: throw BleGattException("BLE characteristic $characteristicUuid was not found", ObdErrorType.UNSUPPORTED_ADAPTER)
            awaitOp<ByteArray>(OpType.CHARACTERISTIC_READ, timeoutMs) { gatt ->
                @Suppress("DEPRECATION")
                gatt.readCharacteristic(characteristic)
            }
        }

    private fun findCharacteristic(g: BluetoothGatt, serviceUuid: String, characteristicUuid: String): BluetoothGattCharacteristic? {
        val wantedService = BleUuids.normalize(serviceUuid)
        val wantedCharacteristic = BleUuids.normalize(characteristicUuid)
        val services = try {
            g.services.orEmpty()
        } catch (e: SecurityException) {
            throw BleGattException("Bluetooth permission denied while reading GATT services", ObdErrorType.PERMISSION_DENIED, cause = e)
        }
        val service = services.firstOrNull { BleUuids.normalize(it.uuid.toString()) == wantedService } ?: return null
        return service.characteristics.orEmpty().firstOrNull { BleUuids.normalize(it.uuid.toString()) == wantedCharacteristic }
    }

    override fun disconnect() {
        val op: PendingOp?
        val g: BluetoothGatt?
        synchronized(lock) {
            closingByUs = true
            op = pending
            pending = null
            g = gatt
            gatt = null
        }
        op?.failure(BleGattException("BLE GATT operation cancelled because the connection was closed", ObdErrorType.DISCONNECTED))
        if (g != null) {
            runCatching { g.disconnect() }
            runCatching { g.close() }
        }
    }

    companion object {
        const val CCCD_UUID = "00002902-0000-1000-8000-00805f9b34fb"
    }
}
