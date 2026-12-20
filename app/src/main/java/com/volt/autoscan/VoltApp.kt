package com.volt.autoscan

import android.app.Application
import com.volt.autoscan.catalog.HttpsCatalogueProvider
import com.volt.autoscan.catalog.RoomCatalogueCacheStore
import com.volt.autoscan.catalog.VehicleCatalogueLoader
import com.volt.autoscan.catalog.VehicleCatalogueRepository
import com.volt.autoscan.data.VehicleEntity
import com.volt.autoscan.data.VoltDatabase
import com.volt.autoscan.data.VoltRepository
import com.volt.autoscan.obd.AdapterTarget
import com.volt.autoscan.obd.ObdError
import com.volt.autoscan.obd.ObdErrorType
import com.volt.autoscan.obd.ObdException
import com.volt.autoscan.obd.ObdSessionManager
import com.volt.autoscan.obd.ObdTransport
import com.volt.autoscan.obd.WifiEndpoint
import com.volt.autoscan.obdlink.AlertNotifier
import com.volt.autoscan.obdlink.BleFacade
import com.volt.autoscan.obdlink.BluetoothFacade
import com.volt.autoscan.obdlink.BluetoothPermissions
import com.volt.autoscan.obdlink.ObdMonitorService
import com.volt.autoscan.obdlink.UsbSerialFacade
import com.volt.autoscan.obdlink.WifiFacade
import com.volt.autoscan.store.SettingsStore
import com.volt.autoscan.telemetry.TelemetryCoordinator
import com.volt.autoscan.theme.ThemeController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manual dependency graph owned by the Application so monitoring survives Activity recreation.
 * When the process dies, the Room-backed active trip and history are recovered on next launch.
 * All physical transports feed the same adapter protocol driver and diagnostic engine.
 */
class AppGraph(private val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val database: VoltDatabase = VoltDatabase.build(app)
    val repository = VoltRepository(database)
    val settingsStore = SettingsStore(app)
    val themeController = ThemeController(settingsStore, scope)
    val bluetooth = BluetoothFacade(app)
    val ble = BleFacade(app)
    val wifi = WifiFacade(app)
    val usb = UsbSerialFacade(app)
    private val alertNotifier = AlertNotifier(app)

    /** Hybrid catalogue: bundled asset fallback, validated optional updates cached in Room v5. */
    val catalogueRepository = VehicleCatalogueRepository(
        bundledLoader = { VehicleCatalogueLoader.load(app) },
        cache = RoomCatalogueCacheStore(database.catalogueCacheDao()),
        provider = HttpsCatalogueProvider(),
    )

    val sessionManager = ObdSessionManager(
        transportFactory = { address -> bluetooth.transportFor(address) },
        targetTransportFactory = { target -> transportFor(target) },
        scope = scope,
        clock = { System.currentTimeMillis() },
    )

    val coordinator = TelemetryCoordinator(
        sessionManager = sessionManager,
        repository = repository,
        settingsStore = settingsStore,
        themeController = themeController,
        scope = scope,
        onAlertEvent = { alert, now ->
            alertNotifier.notifyAlert(alert, now)
            themeController.wake(alert.title)
        },
        onActiveAlertsChanged = { activeKeys ->
            alertNotifier.syncActiveAlerts(activeKeys)
        },
    )

    private val launchResumeAttempted = AtomicBoolean(false)

    /**
     * Loads Room before telemetry starts. v1 SharedPreferences vehicle settings are imported into
     * the seeded default vehicle exactly once, then marked complete so later Room edits win.
     */
    private val initJob: Job = scope.launch {
        try {
            repository.ensureInitialized()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
        try {
            migrateLegacyVehicleSettings()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
        coordinator.start()
    }

    init {
        // Keep the cached vehicle profile in step immediately when the garage switches the active
        // vehicle; the coordinator also reconciles on its next tick.
        scope.launch {
            initJob.join()
            try {
                repository.activeVehicleId.collect { id ->
                    val vehicle = runCatching { repository.getVehicle(id) }.getOrNull() ?: return@collect
                    settingsStore.syncVehicle(vehicle)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    private suspend fun migrateLegacyVehicleSettings() {
        if (!settingsStore.needsLegacyVehicleMigration()) {
            settingsStore.markLegacyVehicleMigrated()
            return
        }
        val seeded = repository.getVehicles().minByOrNull { it.id }
        if (seeded != null) {
            val legacy = settingsStore.settings.value
            repository.updateVehicle(legacy.applyToVehicle(seeded))
        }
        settingsStore.markLegacyVehicleMigrated()
    }

    /** Returns true once startup initialization has completed (used by UI/tests). */
    suspend fun awaitReady() {
        initJob.join()
    }

    private fun transportFor(target: AdapterTarget): ObdTransport = when (target) {
        is AdapterTarget.BluetoothClassic -> bluetooth.transportFor(target.address)
        is AdapterTarget.Ble -> ble.transportFor(target)
        is AdapterTarget.WifiTcp -> wifi.transportFor(target)
        is AdapterTarget.UsbSerial -> usb.transportFor(target)
    }

    /**
     * Checks that the selected transport is available and permitted before starting a session.
     * USB runtime permission is requested separately by the USB UI before this is called.
     */
    fun canConnectTarget(target: AdapterTarget): Boolean = when (target) {
        is AdapterTarget.BluetoothClassic ->
            BluetoothPermissions.hasConnect(app) && bluetooth.isSupported() && bluetooth.isEnabled()
        is AdapterTarget.Ble ->
            BluetoothPermissions.hasConnect(app) && ble.isSupported() && ble.isEnabled()
        is AdapterTarget.WifiTcp ->
            WifiEndpoint.isAllowedLocalHost(target.host) &&
                target.port in 1..65535 &&
                target.connectTimeoutMs in WifiEndpoint.MIN_TIMEOUT_MS..WifiEndpoint.MAX_TIMEOUT_MS
        is AdapterTarget.UsbSerial -> usb.canConnect(target)
    }

    /**
     * Connects any supported adapter target from a foreground UI action. Returns false when a
     * required permission or transport prerequisite is missing (the caller must request it).
     */
    fun connectAdapter(target: AdapterTarget): Boolean {
        if (!canConnectTarget(target)) return false
        // If Android refuses the foreground start, fail closed instead of claiming monitoring.
        if (!ObdMonitorService.start(app)) {
            settingsStore.clearAutoReconnect()
            sessionManager.disconnect()
            return false
        }
        settingsStore.rememberTarget(target)
        sessionManager.connect(target)
        return true
    }

    /** Bluetooth Classic compatibility wrapper; remembers the adapter for launch reconnect. */
    fun connectAdapter(address: String, name: String): Boolean =
        connectAdapter(AdapterTarget.BluetoothClassic(address, name))

    fun disconnectAdapter() {
        settingsStore.clearAutoReconnect()
        sessionManager.disconnect()
        ObdMonitorService.stop(app)
    }

    /** Called by the monitoring service if Android refuses or revokes foreground execution. */
    fun onMonitorServiceUnavailable() {
        settingsStore.clearAutoReconnect()
        sessionManager.disconnect()
    }

    /** Reconnects on launch at most once per process, only after Room/preferences are ready. */
    fun resumeOnLaunch() {
        scope.launch {
            initJob.join()
            if (!launchResumeAttempted.compareAndSet(false, true)) return@launch
            val s = settingsStore.settings.value
            if (!s.autoReconnect) return@launch
            val target = s.lastAdapterTarget() ?: return@launch
            if (!canConnectTarget(target)) return@launch
            if (sessionManager.isDesiredConnected) return@launch
            if (!ObdMonitorService.start(app)) {
                settingsStore.clearAutoReconnect()
                sessionManager.disconnect()
                return@launch
            }
            settingsStore.rememberTarget(target)
            sessionManager.connect(target)
        }
    }
}

class VoltApp : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
    }
}
