package com.volt.autoscan

import android.app.Application
import com.volt.autoscan.data.VoltDatabase
import com.volt.autoscan.data.VoltRepository
import com.volt.autoscan.obd.ObdSessionManager
import com.volt.autoscan.obdlink.AlertNotifier
import com.volt.autoscan.obdlink.BluetoothFacade
import com.volt.autoscan.obdlink.BluetoothPermissions
import com.volt.autoscan.obdlink.ObdMonitorService
import com.volt.autoscan.store.SettingsStore
import com.volt.autoscan.telemetry.TelemetryCoordinator
import com.volt.autoscan.theme.ThemeController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Manual dependency graph owned by the Application so monitoring survives Activity recreation.
 * When the process dies, the Room-backed active trip and history are recovered on next launch.
 */
class AppGraph(private val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val database: VoltDatabase = VoltDatabase.build(app)
    val repository = VoltRepository(database)
    val settingsStore = SettingsStore(app)
    val themeController = ThemeController(settingsStore, scope)
    val bluetooth = BluetoothFacade(app)
    private val alertNotifier = AlertNotifier(app)

    val sessionManager = ObdSessionManager(
        transportFactory = { address -> bluetooth.transportFor(address) },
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

    /**
     * Connect from a foreground UI action. Returns false when the Bluetooth connect permission is
     * missing (the caller must request it first). Remembering the adapter enables launch reconnect.
     */
    fun connectAdapter(address: String, name: String): Boolean {
        if (!BluetoothPermissions.hasConnect(app)) return false
        settingsStore.rememberAdapter(address, name)
        sessionManager.connect(address, name)
        val fgsStarted = ObdMonitorService.start(app)
        if (!fgsStarted) {
            // Monitoring still works while the Activity is alive; the UI reports that background
            // monitoring could not be started instead of promising it.
        }
        return true
    }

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
        val address = s.lastAdapterAddress ?: return false
        if (!BluetoothPermissions.hasConnect(app)) return false
        if (!bluetooth.isEnabled()) return false
        if (sessionManager.isDesiredConnected) return false
        val name = s.lastAdapterName ?: address
        sessionManager.connect(address, name)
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
