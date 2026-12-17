package com.volt.autoscan

import android.app.Application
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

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
    )

    init {
        coordinator.start()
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
        settingsStore.rememberTarget(target)
        sessionManager.connect(target)
        ObdMonitorService.start(app)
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

    private var launchResumeAttempted = false

    /** Reconnects on launch at most once per process, only when the user left monitoring on. */
    fun resumeOnLaunch(): Boolean {
        if (launchResumeAttempted) return false
        launchResumeAttempted = true
        val s = settingsStore.settings.value
        if (!s.autoReconnect) return false
        val target = s.lastAdapterTarget() ?: return false
        if (!canConnectTarget(target)) return false
        if (sessionManager.isDesiredConnected) return false
        sessionManager.connect(target)
        ObdMonitorService.start(app)
        return true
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
