package com.volt.autoscan

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.volt.autoscan.data.backup.BackupCodec
import com.volt.autoscan.data.backup.BackupDocument
import com.volt.autoscan.data.backup.BackupException
import com.volt.autoscan.data.backup.BackupScan
import com.volt.autoscan.data.backup.EncryptedBackup
import com.volt.autoscan.data.report.CsvExporter
import com.volt.autoscan.data.report.ReportBuilder
import com.volt.autoscan.data.report.ReportFormat
import com.volt.autoscan.data.report.ReportPdf
import com.volt.autoscan.data.update.ReleaseJsonParser
import com.volt.autoscan.databinding.ActivityMainBinding
import com.volt.autoscan.obd.SessionState
import com.volt.autoscan.obdlink.BluetoothPermissions
import com.volt.autoscan.telemetry.ActiveAlert
import com.volt.autoscan.telemetry.DisplayFormat
import com.volt.autoscan.telemetry.FuelUiState
import com.volt.autoscan.telemetry.ScanUiState
import com.volt.autoscan.theme.VoltPalette
import com.volt.autoscan.ui.DialogAction
import com.volt.autoscan.ui.DialogHost
import com.volt.autoscan.ui.Dialogs
import com.volt.autoscan.ui.NavIcon
import com.volt.autoscan.ui.RailSlotView
import com.volt.autoscan.ui.Ui
import com.volt.autoscan.ui.AdvancedFragment
import com.volt.autoscan.ui.DashboardFragment
import com.volt.autoscan.ui.EngineFragment
import com.volt.autoscan.ui.HistoryFragment
import com.volt.autoscan.ui.dp
import com.volt.autoscan.ui.dpInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    enum class Tab(val label: String, val icon: NavIcon) {
        DRIVE("DRIVE", NavIcon.DRIVE),
        ENGINE("ENGINE", NavIcon.ENGINE),
        ADVANCED("ADVANCED", NavIcon.ADVANCED),
        HISTORY("HISTORY", NavIcon.HISTORY),
    }

    enum class ReportKind(val extension: String, val mime: String) { CSV("csv", "text/csv"), PDF("pdf", "application/pdf") }

    private lateinit var binding: ActivityMainBinding
    private val graph: AppGraph get() = (application as VoltApp).graph
    private lateinit var host: DialogHost

    private var palette: VoltPalette = VoltPalette.Night
    private var selectedTab: Tab = Tab.DRIVE
    private var railAttachedSide: RailSide? = null
    private var sessionState: SessionState = SessionState.Disconnected
    private var fuelUi: FuelUiState = FuelUiState()
    private var scanState: ScanUiState = ScanUiState()
    private var alertCount: Int = 0
    private var quickOpen: Boolean = false
    private var pendingBackupPassword: String? = null

    private val slots = LinkedHashMap<String, RailSlotView>()
    private var pendingPermissionAction: ((Boolean) -> Unit)? = null

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val action = pendingPermissionAction
        pendingPermissionAction = null
        action?.invoke(result.values.all { it })
    }

    private val createBackupLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) writeBackupToUri(uri) else pendingBackupPassword = null
    }

    private val openBackupLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) readAndPreviewRestore(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setupFullscreenWindow()
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        host = DialogHost(this)
        palette = graph.themeController.palette.value

        selectedTab = savedInstanceState?.getString(KEY_TAB)?.let { name ->
            Tab.entries.firstOrNull { it.name == name }
        } ?: Tab.DRIVE

        setupRails()
        binding.drawerLayout.setScrimColor(0x88000000.toInt())
        val screenWidth = resources.displayMetrics.widthPixels
        binding.quickDrawer.layoutParams = binding.quickDrawer.layoutParams.apply {
            width = minOf(dpInt(340), (screenWidth * 0.86f).toInt())
        }
        // DrawerLayout ignores padding on itself when laying out its children, so insets are
        // applied to the content row and the quick drawer (on top of their base padding).
        val mainBase = intArrayOf(
            binding.mainRow.paddingLeft, binding.mainRow.paddingTop,
            binding.mainRow.paddingRight, binding.mainRow.paddingBottom,
        )
        val quickBase = intArrayOf(
            binding.quickDrawer.paddingLeft, binding.quickDrawer.paddingTop,
            binding.quickDrawer.paddingRight, binding.quickDrawer.paddingBottom,
        )
        ViewCompat.setOnApplyWindowInsetsListener(binding.drawerLayout) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val bottom = maxOf(bars.bottom, ime.bottom)
            binding.mainRow.setPadding(
                mainBase[0] + bars.left, mainBase[1] + bars.top,
                mainBase[2] + bars.right, mainBase[3] + bottom,
            )
            // The quick drawer is anchored to the end edge, so only the end inset applies horizontally.
            binding.quickDrawer.setPadding(
                quickBase[0], quickBase[1] + bars.top,
                quickBase[2] + bars.right, quickBase[3] + bottom,
            )
            insets
        }
        ViewCompat.requestApplyInsets(binding.drawerLayout)
        binding.drawerLayout.addDrawerListener(object : DrawerLayout.SimpleDrawerListener() {
            override fun onDrawerOpened(drawerView: android.view.View) { quickOpen = true; renderRail() }
            override fun onDrawerClosed(drawerView: android.view.View) { quickOpen = false; renderRail() }
        })
        binding.quickClose.setOnClickListener { binding.drawerLayout.closeDrawer(GravityCompat.END) }
        showFragment(selectedTab)

        applyPalette(palette)
        attachRailIfNeeded()
        renderRail()
        buildQuickActions()
        Ui.applyWindow(window, palette)

        if (savedInstanceState == null) {
            graph.resumeOnLaunch()
        }
        handleOpenIntent(intent)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { graph.themeController.palette.collect { p -> applyPalette(p) } }
                launch {
                    graph.settingsStore.settings.collect {
                        attachRailIfNeeded()
                        renderRail()
                    }
                }
                launch { graph.sessionManager.state.collect { s -> sessionState = s; renderRail() } }
                launch { graph.coordinator.fuelUi.collect { f -> fuelUi = f; renderRail() } }
                launch { graph.coordinator.scan.collect { s -> scanState = s; renderRail() } }
                launch { graph.coordinator.alerts.collect { a: List<ActiveAlert> -> alertCount = a.size; renderRail() } }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        graph.sessionManager.onHostResume()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    /** Edge-to-edge, full-screen window: bars are transient and content is laid out behind them. */
    private fun setupFullscreenWindow() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.attributes = window.attributes.apply {
            @Suppress("DEPRECATION")
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        // minSdk is 29, so navigation/status bar contrast enforcement APIs are always available.
        window.isNavigationBarContrastEnforced = false
        window.isStatusBarContrastEnforced = false
    }

    private fun hideSystemBars() {
        if (!::binding.isInitialized) return
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOpenIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_TAB, selectedTab.name)
    }

    private fun handleOpenIntent(intent: Intent?) {
        val open = intent?.getStringExtra(EXTRA_OPEN) ?: return
        intent.removeExtra(EXTRA_OPEN)
        if (open == EXTRA_OPEN_NOTIFICATIONS) openNotifications()
    }

    // ---------------------------------------------------------------------------------------
    // Navigation rail
    // ---------------------------------------------------------------------------------------
    private fun setupRails() {
        fun makeSlot(id: String, label: String, icon: NavIcon, onClick: () -> Unit): RailSlotView {
            val view = RailSlotView(this).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                setOnClickListener { onClick() }
                contentDescription = label
            }
            slots[id] = view
            return view
        }
        makeSlot("DRIVE", "DRIVE", NavIcon.DRIVE) { selectTab(Tab.DRIVE) }
        makeSlot("ENGINE", "ENGINE", NavIcon.ENGINE) { selectTab(Tab.ENGINE) }
        makeSlot("ADVANCED", "ADVANCED", NavIcon.ADVANCED) { selectTab(Tab.ADVANCED) }
        makeSlot("HISTORY", "HISTORY", NavIcon.HISTORY) { selectTab(Tab.HISTORY) }
        makeSlot("QUICK", "QUICK", NavIcon.QUICK) { openQuickDrawer() }
        makeSlot("MODE", "MODE", NavIcon.MODE) { showModeDialog() }
    }

    private fun attachRailIfNeeded() {
        val side = graph.settingsStore.settings.value.railSide
        if (railAttachedSide == side) return
        railAttachedSide = side
        binding.railLeft.removeAllViews()
        binding.railRight.removeAllViews()
        val target = if (side == RailSide.RIGHT) binding.railRight else binding.railLeft
        binding.railLeft.visibility = if (side == RailSide.LEFT) ViewGroup.VISIBLE else ViewGroup.GONE
        binding.railRight.visibility = if (side == RailSide.RIGHT) ViewGroup.VISIBLE else ViewGroup.GONE
        for (slot in slots.values) {
            (slot.parent as? ViewGroup)?.removeView(slot)
            target.addView(slot)
        }
    }

    private fun renderRail() {
        if (!::binding.isInitialized) return
        val p = palette
        binding.railLeft.background = ColorDrawable(p.surface)
        binding.railRight.background = ColorDrawable(p.surface)
        val working = sessionState.let { if (it is SessionState.Monitoring) "LIVE" else "OFF" }
        val fuelBadge = if (sessionState is SessionState.Monitoring) DisplayFormat.fuelValue(fuelUi.fuel, fuelUi.smoothedLph) + " L/h" else "Not connected"
        val dtcCount = scanState.records.size
        val badges = mapOf(
            "DRIVE" to if (sessionState is SessionState.Monitoring) fuelBadge else "OFFLINE",
            "ENGINE" to working,
            "ADVANCED" to if (dtcCount > 0) "$dtcCount codes" else if (alertCount > 0) "$alertCount alerts" else "",
            "HISTORY" to "",
            "QUICK" to "",
            "MODE" to p.name + if (graph.themeController.stealthAwake.value) " · AWAKE" else "",
        )
        for ((id, slot) in slots) {
            val tab = Tab.entries.firstOrNull { it.name == id }
            val selected = (tab != null && tab == selectedTab) || (id == "QUICK" && quickOpen)
            val label = tab?.label ?: id
            val icon = tab?.icon ?: if (id == "QUICK") NavIcon.QUICK else NavIcon.MODE
            val badge = if (id == "QUICK") null else badges[id]?.ifBlank { null }
            slot.bind(label, icon, selected, p, badge)
        }
    }

    fun selectTab(tab: Tab) {
        if (selectedTab == tab && supportFragmentManager.findFragmentById(R.id.fragment_container) != null) {
            renderRail()
            return
        }
        selectedTab = tab
        showFragment(tab)
        renderRail()
    }

    private fun showFragment(tab: Tab) {
        val fragment = when (tab) {
            Tab.DRIVE -> DashboardFragment()
            Tab.ENGINE -> EngineFragment()
            Tab.ADVANCED -> AdvancedFragment()
            Tab.HISTORY -> HistoryFragment()
        }
        supportFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .replace(R.id.fragment_container, fragment, tab.name)
            .commit()
    }

    // ---------------------------------------------------------------------------------------
    // Quick drawer
    // ---------------------------------------------------------------------------------------
    private fun openQuickDrawer() {
        binding.drawerLayout.openDrawer(GravityCompat.END)
    }

    private fun closeQuickDrawer() {
        binding.drawerLayout.closeDrawer(GravityCompat.END)
    }

    private fun buildQuickActions() {
        val p = palette
        binding.quickDrawer.background = ColorDrawable(p.surface)
        binding.quickTitle.setTextColor(p.textPrimary)
        binding.quickSubtitle.setTextColor(p.textSecondary)
        binding.quickClose.setTextColor(p.accent)
        binding.quickActions.removeAllViews()
        val actions: List<Pair<String, () -> Unit>> = listOf(
            "Refuel" to { openRefuel() },
            "Notifications" to { openNotifications() },
            "Vehicle Health" to { openVehicleHealth() },
            "Connection" to { showConnectionDialog() },
            "Settings" to { openSettings() },
            "Reset Current Session" to { openResetCurrentSession() },
            "About VOLT AutoScan" to { openAbout() },
        )
        for ((label, action) in actions) {
            val b = Button(this).apply {
                text = label
                isAllCaps = false
                setTextColor(p.textPrimary)
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15f)
                background = Ui.ripple(Ui.rounded(p.surfaceAlt, dp(12f), p.outline, dpInt(1)), p.accent, 0.22f)
                stateListAnimator = null
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                setPadding(dpInt(16), 0, dpInt(16), 0)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpInt(48)).apply {
                    topMargin = dpInt(8)
                }
                setOnClickListener {
                    closeQuickDrawer()
                    action()
                }
            }
            binding.quickActions.addView(b)
        }
    }

    fun openRefuel() {
        closeQuickDrawer()
        Dialogs.showRefuel(this, graph, palette, host)
    }

    fun openNotifications() {
        closeQuickDrawer()
        Dialogs.showNotifications(this, graph, palette, host) { requestNotificationPermission() }
    }

    fun openVehicleHealth() {
        closeQuickDrawer()
        Dialogs.showVehicleHealth(this, graph, palette, host)
    }

    fun openSettings() {
        closeQuickDrawer()
        Dialogs.showSettings(this, graph, palette, host)
    }

    fun openResetCurrentSession() {
        closeQuickDrawer()
        Dialogs.showResetCurrentSession(this, graph, palette, host)
    }

    fun openMaintenance() {
        closeQuickDrawer()
        Dialogs.showMaintenance(this, graph, palette, host)
    }

    fun openAbout() {
        closeQuickDrawer()
        Dialogs.showAbout(this, palette, host)
    }

    fun showMessage(title: String, message: String, actions: List<DialogAction>? = null) {
        host.message(palette, title, message, actions ?: listOf(DialogAction("Close", true)))
    }

    // ---------------------------------------------------------------------------------------
    // Theme
    // ---------------------------------------------------------------------------------------
    private fun applyPalette(p: VoltPalette) {
        palette = p
        Ui.applyWindow(window, p)
        hideSystemBars()
        binding.root.setBackgroundColor(p.background)
        binding.mainRow.setBackgroundColor(p.background)
        buildQuickActions()
        renderRail()
    }

    private fun showModeDialog() {
        val p = palette
        var dialogRef: AlertDialog? = null
        val content: (LinearLayout) -> Unit = { c ->
            c.addView(Ui.body(this, p, "Display modes are always switchable, even while driving. STEALTH blends colours to about 35% emphasis against the night background and automatically wakes to the full NIGHT palette for about 15 seconds on Warning or Critical alerts (and stays awake while the alert persists).", 12f, p.textSecondary))
            for (mode in ThemeMode.entries) {
                val current = graph.themeController.mode == mode
                val desc = when (mode) {
                    ThemeMode.NIGHT -> "Deep night background #0A0D12, surface #131820, light text #DCE4EE."
                    ThemeMode.DAY -> "Light background #EEF2F6, white surfaces, dark text #0F172A."
                    ThemeMode.STEALTH -> "Low-emphasis night display with automatic alert wake."
                }
                c.addView(Ui.wideButton(this, p, (if (current) "✓ " else "") + mode.label, primary = current) {
                    graph.themeController.setMode(mode)
                    dialogRef?.dismiss()
                    Toast.makeText(applicationContext, "Display mode: ${mode.label}", Toast.LENGTH_SHORT).show()
                })
                c.addView(Ui.body(this, p, desc, 11f, p.textSecondary))
            }
            c.addView(Ui.sectionTitle(this, p, "Navigation rail"))
            c.addView(Ui.body(this, p, "Right rail is the default for right-hand-drive vehicles such as the K2501 head unit; switch to left if preferred.", 12f, p.textSecondary))
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (side in RailSide.entries) {
                val current = graph.settingsStore.settings.value.railSide == side
                row.addView(Ui.button(this, p, (if (current) "✓ " else "") + side.label, primary = current) {
                    graph.settingsStore.setRailSide(side)
                    attachRailIfNeeded()
                    renderRail()
                    Toast.makeText(applicationContext, "Rail: ${side.label}", Toast.LENGTH_SHORT).show()
                })
            }
            c.addView(row)
        }
        dialogRef = host.show(p, "Mode & rail", actions = listOf(DialogAction("Close")), build = content)
    }

    // ---------------------------------------------------------------------------------------
    // Permissions
    // ---------------------------------------------------------------------------------------
    private fun requestPermissions(perms: Array<String>, onResult: (Boolean) -> Unit) {
        val missing = BluetoothPermissions.missing(this, perms)
        if (missing.isEmpty()) {
            onResult(true)
            return
        }
        if (pendingPermissionAction != null) {
            onResult(false)
            return
        }
        pendingPermissionAction = onResult
        permissionLauncher.launch(missing)
    }

    private fun requestNotificationPermission() {
        requestPermissions(BluetoothPermissions.notificationPermissions()) { granted ->
            Toast.makeText(applicationContext, if (granted) "Notifications allowed" else "Notifications remain off — alerts still appear inside the app", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showPermissionDenied(what: String) {
        host.message(
            palette, "Permission needed",
            "$what requires a runtime permission that is currently denied. You can grant it in Android app settings and return to VOLT AutoScan. Nothing is read or connected without it.",
            listOf(
                DialogAction("Close"),
                DialogAction("App settings", primary = true) {
                    try {
                        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                    } catch (_: ActivityNotFoundException) {
                    }
                },
            ),
        )
    }

    private fun connectWithPermissions(address: String, name: String) {
        requestPermissions(BluetoothPermissions.connectPermissions()) { granted ->
            if (!granted) {
                showPermissionDenied("Connecting to a paired ELM327 adapter")
                return@requestPermissions
            }
            // POST_NOTIFICATIONS is optional: requested so monitoring/alert notifications are visible, never blocking connection.
            requestPermissions(BluetoothPermissions.notificationPermissions()) { _ ->
                if (!BluetoothPermissions.hasConnect(this)) {
                    showPermissionDenied("Connecting to a paired ELM327 adapter")
                    return@requestPermissions
                }
                val started = graph.connectAdapter(address, name)
                if (!started) {
                    showPermissionDenied("Connecting to a paired ELM327 adapter")
                } else {
                    Toast.makeText(applicationContext, "Connecting to $name… monitoring runs in a foreground service while connected.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Connection dialog
    // ---------------------------------------------------------------------------------------
    fun showConnectionDialog() {
        closeQuickDrawer()
        val p = palette
        val manager = graph.sessionManager
        val state = manager.state.value
        val adapter = graph.bluetooth.adapter

        if (!graph.bluetooth.isSupported() || adapter == null) {
            host.message(p, "Bluetooth unavailable", "This device does not report a Bluetooth Classic adapter. VOLT AutoScan needs Bluetooth Classic (SPP) to talk to an ELM327 adapter.", listOf(DialogAction("Close", true)))
            return
        }
        if (!BluetoothPermissions.hasConnect(this)) {
            host.message(
                p, "Bluetooth permission needed",
                "Android 12+ requires the Nearby devices / Bluetooth Connect permission to list paired adapters and connect. The permission is used only for the selected ELM327 adapter.",
                listOf(
                    DialogAction("Cancel"),
                    DialogAction("Grant permission", primary = true) {
                        requestPermissions(BluetoothPermissions.connectPermissions()) { granted ->
                            if (granted) showConnectionDialog() else showPermissionDenied("Connecting to a paired ELM327 adapter")
                        }
                    },
                ),
            )
            return
        }

        val enabled = graph.bluetooth.isEnabled()
        val transitioning = enabled && graph.bluetooth.isTransitioning()
        val desired = manager.isDesiredConnected
        val devices = if (enabled) graph.bluetooth.bondedDevices().filter { it.second.isNotBlank() } else emptyList()
        var dialogRef: AlertDialog? = null

        val content: (LinearLayout) -> Unit = { c ->
            val statusText = when (state) {
                SessionState.Disconnected -> if (desired) "Waiting for connection…" else "Not connected."
                is SessionState.Connecting -> "Connecting to ${state.name} (${state.address})…"
                is SessionState.Initializing -> "Initialising ELM327 on ${state.name}…\n${state.name} responded; setting protocol and echo options."
                is SessionState.Discovering -> "Discovering supported sensors on ${state.name}…\n${state.progress}"
                is SessionState.Monitoring -> "Connected and monitoring: ${state.name}\nProtocol: ${state.protocol}\nAdapter: ${state.adapterInfo.identity} (${state.adapterInfo.protocolDescription})\nSensors: ${state.workingSensors} live / ${state.advertisedSensors} advertised\nNote: PID 5E support depends on the vehicle ECU; it is used only after a verified reply."
                is SessionState.Reconnecting -> "Reconnecting to ${state.name} (attempt ${state.attempt}, next try in ${state.retryInMs / 1000}s)…\nLast error: ${state.lastError.message}. The Current Session is preserved while the link is down."
                is SessionState.Failed -> "Connection failed: ${state.name}\n${state.error.message}"
            }
            c.addView(Ui.body(this, p, statusText, 13f, if (state is SessionState.Monitoring) p.ok else p.textPrimary))

            if (desired) {
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(Ui.button(this, p, "Disconnect", primary = false) {
                    dialogRef?.dismiss()
                    graph.disconnectAdapter()
                    Toast.makeText(applicationContext, "Disconnected. The Current Session is kept until the engine stops or you reset it.", Toast.LENGTH_LONG).show()
                })
                row.addView(Ui.button(this, p, "Reconnect now", primary = true) {
                    dialogRef?.dismiss()
                    manager.reconnectNow()
                })
                c.addView(row)
            }

            if (!enabled) {
                c.addView(Ui.body(this, p, "Bluetooth is turned off. Enable Bluetooth in system settings, pair your ELM327 adapter, then return here.", 13f, p.warning))
                c.addView(Ui.wideButton(this, p, "Open Bluetooth settings", primary = true) {
                    try {
                        startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                    } catch (_: ActivityNotFoundException) {
                        try { startActivity(Intent(Settings.ACTION_SETTINGS)) } catch (_: ActivityNotFoundException) {}
                    }
                })
            } else {
                if (transitioning) {
                    c.addView(Ui.body(this, p, "Bluetooth is still starting or stopping on this device, so paired adapters may not be listed yet. Wait for Bluetooth to finish starting; if it stays in this state, restart the head unit or check Bluetooth in system settings.", 13f, p.warning))
                }
                c.addView(Ui.sectionTitle(this, p, if (desired) "Switch paired adapter" else "Paired adapters"))
                if (devices.isEmpty()) {
                    val emptyText = if (transitioning) {
                        "No paired Bluetooth devices are listed yet because Bluetooth has not finished starting. Wait for Bluetooth to start, then reopen this dialog. Pair your ELM327 adapter in Android Bluetooth settings (Settings → Bluetooth → Pair new device, PIN usually 1234 or 0000)."
                    } else {
                        "No paired Bluetooth devices found. Pair your ELM327 adapter in Android Bluetooth settings first (Settings → Bluetooth → Pair new device, PIN usually 1234 or 0000), then return here."
                    }
                    c.addView(Ui.body(this, p, emptyText, 13f, p.warning))
                    c.addView(Ui.wideButton(this, p, "Open Bluetooth settings", primary = false) {
                        try {
                            startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                        } catch (_: ActivityNotFoundException) {
                        }
                    })
                } else {
                    for ((address, name) in devices) {
                        val isCurrent = address == manager.connectedAddress
                        c.addView(Ui.wideButton(this, p, (if (isCurrent) "✓ " else "") + "$name · $address", primary = isCurrent) {
                            dialogRef?.dismiss()
                            connectWithPermissions(address, name)
                        })
                    }
                }
            }
            c.addView(Ui.body(this, p, "Pairing is done in Android settings; VOLT AutoScan lists bonded adapters and connects over Bluetooth Classic SPP (RFCOMM). While connected, monitoring runs in a foreground service with an ongoing notification and Disconnect action. Android and OEM battery policies may still stop background services — background operation is never guaranteed; reconnecting restores monitoring without discarding the Current Session.", 11f, p.textSecondary).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dpInt(12) }
            })
        }

        dialogRef = host.show(
            p, "ELM327 connection", wide = true,
            actions = listOf(DialogAction("Close", primary = true)),
            build = content,
        )
    }

    // ---------------------------------------------------------------------------------------
    // Reports
    // ---------------------------------------------------------------------------------------
    fun exportReport(kind: ReportKind) {
        closeQuickDrawer()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val now = System.currentTimeMillis()
                    val s = graph.settingsStore.settings.value
                    val data = ReportBuilder.build(
                        generatedAtMs = now,
                        vehicleLabel = s.vehicleName,
                        appVersion = BuildConfig.VERSION_NAME,
                        trips = graph.repository.getTrips(),
                        refuels = graph.repository.getRefuels(),
                        scans = graph.repository.getDtcScansWithRecords(),
                        health = graph.repository.getHealthSnapshots(),
                        maintenance = graph.repository.getMaintenanceItems(),
                    )
                    val dir = File(cacheDir, "exports").apply { mkdirs() }
                    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(now))
                    val file = File(dir, "volt-autoscan-report-$stamp.${kind.extension}")
                    if (kind == ReportKind.CSV) {
                        file.writeText(CsvExporter.export(data), Charsets.UTF_8)
                    } else {
                        file.writeBytes(ReportPdf.export(data))
                    }
                    file to data
                }
            }
            result.onSuccess { (file, data) ->
                val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.fileprovider", file)
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = kind.mime
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, "VOLT AutoScan ${kind.name} report — ${data.vehicleLabel}")
                    putExtra(Intent.EXTRA_TEXT, "VOLT AutoScan local ${kind.name} report generated ${ReportFormat.timestamp(data.generatedAtMs)}. Trips: ${data.totalTrips}, refuels: ${data.refuels.size}, DTC scans: ${data.scans.size}.")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    clipData = android.content.ClipData.newRawUri("report", uri)
                }
                try {
                    startActivity(Intent.createChooser(send, "Share ${kind.name} report"))
                } catch (e: ActivityNotFoundException) {
                    showMessage("Share unavailable", "The report was generated at ${file.absolutePath}, but no app is available to receive it.")
                }
            }.onFailure { e ->
                showMessage("Export failed", "Could not generate the ${kind.name} report: ${e.message ?: "unknown error"}")
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Backup / restore
    // ---------------------------------------------------------------------------------------
    fun startBackup() {
        closeQuickDrawer()
        val p = palette
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
        var dialogRef: AlertDialog? = null
        dialogRef = host.show(
            p, "Back up local data",
            actions = listOf(
                DialogAction("Cancel"),
                DialogAction("Plain JSON", dismissFirst = false) {
                    dialogRef?.dismiss()
                    launchBackupPicker(stamp, null)
                },
                DialogAction("Encrypted (password)", primary = true, dismissFirst = false) {
                    dialogRef?.dismiss()
                    promptBackupPassword(stamp)
                },
            ),
        ) { c ->
            c.addView(Ui.body(this, p, "Backups contain your trips, refuels, diagnostic scans, health snapshots, maintenance items, alert events and settings. The file is saved wherever you choose in the system document picker.", 12f, p.textSecondary))
            c.addView(Ui.body(this, p, "Encrypted backup wraps the same versioned document in AES-256-GCM with a fresh random salt and IV, using a key derived from your password (PBKDF2-HMAC-SHA256). The password is not stored: if you forget it the backup cannot be recovered. Plain JSON backups remain supported for backward compatibility but are not confidential.", 12f, p.textSecondary))
        }
    }

    private fun launchBackupPicker(stamp: String, password: String?) {
        pendingBackupPassword = password
        val suffix = if (password != null) "-encrypted" else ""
        try {
            createBackupLauncher.launch("volt-autoscan-backup-$stamp$suffix.json")
        } catch (e: Exception) {
            pendingBackupPassword = null
            showMessage("Backup unavailable", "No document picker is available on this device to choose a save location: ${e.message ?: "unknown error"}")
        }
    }

    private fun promptBackupPassword(stamp: String) {
        val p = palette
        val passwordField = Ui.editText(this, p, "", "Password (at least ${EncryptedBackup.MIN_PASSWORD_LENGTH} characters)").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val confirmField = Ui.editText(this, p, "", "Confirm password").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val error = Ui.text(this, p, "", 12f, p.critical, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dpInt(8)
            }
        }
        var dialogRef: AlertDialog? = null
        dialogRef = host.show(
            p, "Encrypt backup",
            actions = listOf(
                DialogAction("Cancel"),
                DialogAction("Continue", primary = true, dismissFirst = false) {
                    val pw = passwordField.text.toString()
                    val confirm = confirmField.text.toString()
                    val problem = when {
                        pw.length < EncryptedBackup.MIN_PASSWORD_LENGTH -> "Use a password of at least ${EncryptedBackup.MIN_PASSWORD_LENGTH} characters."
                        pw.length > 256 -> "Password is too long (maximum 256 characters)."
                        pw != confirm -> "The passwords do not match."
                        else -> null
                    }
                    if (problem != null) {
                        error.text = problem
                        error.announceForAccessibility(problem)
                        return@DialogAction
                    }
                    dialogRef?.dismiss()
                    launchBackupPicker(stamp, pw)
                },
            ),
        ) { c ->
            c.addView(Ui.body(this, p, "Choose a password for this backup file. It is never stored by the app and cannot be recovered if forgotten. You will need it to restore the file on any device.", 12f, p.textSecondary))
            c.addView(Ui.body(this, p, "Password", 11f, p.textSecondary).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dpInt(8) }
            })
            c.addView(passwordField)
            c.addView(Ui.body(this, p, "Confirm password", 11f, p.textSecondary).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dpInt(8) }
            })
            c.addView(confirmField)
            c.addView(error)
        }
    }

    private suspend fun buildBackupDocument(): BackupDocument {
        val s = graph.settingsStore.settings.value
        val scans = graph.repository.getDtcScansWithRecords().map { BackupScan(it.scan, it.records) }
        return BackupDocument(
            exportedAtMs = System.currentTimeMillis(),
            appVersion = BuildConfig.VERSION_NAME,
            vehicleLabel = s.vehicleName,
            trips = graph.repository.getTrips(),
            refuels = graph.repository.getRefuels(),
            scans = scans,
            healthSnapshots = graph.repository.getHealthSnapshots(),
            maintenance = graph.repository.getMaintenanceItems(),
            alertEvents = graph.repository.getAlertEvents(),
            settings = graph.settingsStore.backupMap(),
        )
    }

    private fun writeBackupToUri(uri: Uri) {
        val password = pendingBackupPassword
        pendingBackupPassword = null
        lifecycleScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                try {
                    val doc = buildBackupDocument()
                    val plainJson = BackupCodec.encode(doc)
                    val output = if (password != null) EncryptedBackup.encrypt(plainJson, password) else plainJson
                    val stream = contentResolver.openOutputStream(uri, "wt")
                        ?: return@withContext Result.failure<Pair<BackupDocument, Boolean>>(IOException("Could not open the selected file for writing"))
                    stream.use { it.write(output.toByteArray(Charsets.UTF_8)) }
                    Result.success(doc to (password != null))
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
            outcome.onSuccess { (doc, encrypted) ->
                val security = if (encrypted) {
                    "The file is password-encrypted (AES-256-GCM). The password is not stored — keep both the backup and password safe."
                } else {
                    "Keep the .json file safe; it is plain JSON and is not encrypted."
                }
                showMessage(
                    "Backup saved",
                    "Backup written with ${doc.trips.size} trip(s), ${doc.refuels.size} refuel(s), ${doc.scans.size} DTC scan(s), ${doc.healthSnapshots.size} health snapshot(s), ${doc.maintenance.size} maintenance item(s), ${doc.alertEvents.size} alert event(s) and settings. $security",
                )
            }.onFailure { e ->
                showMessage("Backup failed", "Could not write the backup: ${e.message ?: "unknown error"}")
            }
        }
    }

    fun startRestore() {
        closeQuickDrawer()
        try {
            openBackupLauncher.launch(arrayOf("application/json", "application/octet-stream", "text/plain", "*/*"))
        } catch (e: Exception) {
            showMessage("Restore unavailable", "No document picker is available on this device: ${e.message ?: "unknown error"}")
        }
    }

    private fun readLimitedText(uri: Uri, maxChars: Int = 20_000_000): String {
        val stream = contentResolver.openInputStream(uri) ?: throw IOException("Could not open the selected file")
        stream.use { input ->
            val reader = input.bufferedReader(Charsets.UTF_8)
            val sb = StringBuilder()
            val buf = CharArray(8192)
            while (true) {
                val n = reader.read(buf)
                if (n < 0) break
                if (sb.length + n > maxChars) throw IOException("File is too large to be a VOLT AutoScan backup (limit ${maxChars / 1_000_000} MB)")
                sb.append(buf, 0, n)
            }
            return sb.toString()
        }
    }

    private fun readAndPreviewRestore(uri: Uri) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val text = readLimitedText(uri)
                    text to EncryptedBackup.isEncrypted(text)
                }
            }
            result.onFailure { e ->
                showMessage("Restore failed", "${e.message ?: "Could not read the selected file."}\n\nNo data on this device was changed.")
            }
            result.onSuccess { (text, encrypted) ->
                if (encrypted) promptRestorePassword(text) else previewRestore(text, null)
            }
        }
    }

    private fun promptRestorePassword(text: String) {
        val p = palette
        val passwordField = Ui.editText(this, p, "", "Password for this encrypted backup").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val error = Ui.text(this, p, "", 12f, p.critical, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dpInt(8)
            }
        }
        var dialogRef: AlertDialog? = null
        dialogRef = host.show(
            p, "Encrypted backup",
            actions = listOf(
                DialogAction("Cancel"),
                DialogAction("Unlock & preview", primary = true, dismissFirst = false) {
                    val pw = passwordField.text.toString()
                    if (pw.isEmpty()) {
                        error.text = "Enter the backup password."
                        error.announceForAccessibility(error.text)
                        return@DialogAction
                    }
                    dialogRef?.dismiss()
                    previewRestore(text, pw)
                },
            ),
        ) { c ->
            c.addView(Ui.body(this, p, "This backup file is encrypted. Enter the password that was set when it was created. Decryption and integrity verification happen on this device; a wrong password or modified file is rejected before any data is read.", 12f, p.textSecondary))
            c.addView(Ui.body(this, p, "Password", 11f, p.textSecondary).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dpInt(8) }
            })
            c.addView(passwordField)
            c.addView(error)
        }
    }

    private fun previewRestore(text: String, password: String?) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val document = EncryptedBackup.decode(text, password)
                    graph.repository.planRestore(document, graph.settingsStore.backupMap())
                }
            }
            result.onFailure { e ->
                val msg = when (e) {
                    is BackupException -> e.message ?: "The backup file is not valid."
                    else -> e.message ?: "Could not read the selected file."
                }
                showMessage("Restore failed", "$msg\n\nNo data on this device was changed.")
            }
            result.onSuccess { plan -> showRestorePreview(plan) }
        }
    }

    private fun showRestorePreview(plan: com.volt.autoscan.data.backup.BackupMergePlan) {
        val p = graph.themeController.palette.value
        val pv = plan.preview
        if (!pv.hasChanges) {
            host.message(p, "Nothing new to restore", "This backup contains ${pv.duplicatesSkipped} row(s) already present and its settings match this device. Nothing was changed.", listOf(DialogAction("Close", true)))
            return
        }
        val text = buildString {
            append("Backup exported ${Ui.formatTime(pv.sourceExportedAtMs)} · app ${pv.sourceAppVersion.ifBlank { "unknown" }} · vehicle “${pv.sourceVehicleLabel.ifBlank { "unknown" }}”.\n\n")
            append("Merge preview (additive, nothing is deleted or overwritten):\n")
            append("  • Trips: +${pv.newTrips}\n")
            append("  • Refuels: +${pv.newRefuels}\n")
            append("  • DTC scans: +${pv.newScans} (${pv.newDtcRecords} code records)\n")
            append("  • Health snapshots: +${pv.newHealthSnapshots}\n")
            append("  • Maintenance items: +${pv.newMaintenance}\n")
            append("  • Alert events: +${pv.newAlertEvents}\n")
            append("  • Settings keys to update: ${pv.settingsChanges}\n")
            append("  • Duplicates skipped: ${pv.duplicatesSkipped}\n\n")
            append("Existing local rows are preserved. Only listed settings keys from the backup are applied. Rows are re-keyed with new local IDs inside a single database transaction.")
        }
        host.show(p, "Restore backup", wide = true, actions = listOf(
            DialogAction("Cancel"),
            DialogAction("Merge into this device", primary = true) {
                lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            graph.repository.restore(plan) { updates -> graph.settingsStore.applyBackupMap(updates) }
                        }
                    }
                    graph.coordinator.reloadScanState()
                    result.onSuccess { r ->
                        showMessage(
                            "Restore complete",
                            "Merged: ${r.tripsInserted} trip(s), ${r.refuelsInserted} refuel(s), ${r.scansInserted} DTC scan(s) (${r.dtcRecordsInserted} records), ${r.healthInserted} health snapshot(s), ${r.maintenanceInserted} maintenance item(s), ${r.alertsInserted} alert event(s), ${r.settingsApplied} setting(s). Existing data was not deleted.",
                        )
                    }.onFailure { e ->
                        showMessage("Restore failed", "The merge could not be completed and was rolled back: ${e.message ?: "storage error"}")
                    }
                }
            },
        )) { c -> c.addView(Ui.body(this, p, text, 13f, p.textSecondary)) }
    }

    // ---------------------------------------------------------------------------------------
    // Update checker (manual, GitHub Releases, opens browser only)
    // ---------------------------------------------------------------------------------------
    fun checkForUpdates() {
        closeQuickDrawer()
        val p = palette
        val checking = host.show(p, "Checking for updates", cancelable = false) { c ->
            c.addView(Ui.body(this, p, "Contacting GitHub Releases for likith007/volt-autoscan…", 13f, p.textSecondary))
        }
        lifecycleScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                try {
                    val conn = (URL(UPDATE_API_URL).openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 8000
                        readTimeout = 8000
                        setRequestProperty("Accept", "application/vnd.github+json")
                        setRequestProperty("User-Agent", "volt-autoscan/${BuildConfig.VERSION_NAME}")
                        setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                    }
                    try {
                        val code = conn.responseCode
                        if (code == 404) {
                            Result.failure<com.volt.autoscan.data.update.UpdateInfo?>(IOException("No published GitHub release was found yet for likith007/volt-autoscan."))
                        } else if (code !in 200..299) {
                            val msg = conn.errorStream?.bufferedReader()?.use { it.readText().take(200) }.orEmpty()
                            Result.failure(IOException("GitHub returned HTTP $code. ${if (code == 403) "Rate limit may be exceeded; try again later." else msg}"))
                        } else {
                            val body = conn.inputStream.bufferedReader().use { it.readText() }
                            val info = ReleaseJsonParser.parse(body)
                            Result.success(info)
                        }
                    } finally {
                        conn.disconnect()
                    }
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
            checking.dismiss()
            val nowPalette = palette
            outcome.onFailure { e ->
                showMessage("Update check failed", "${e.message ?: "Network error"}\n\nNo download was attempted. This check only runs when you tap it and requires an internet connection.")
            }
            outcome.onSuccess { info ->
                if (info == null) {
                    showMessage("No usable release", "The latest GitHub release is a draft/prerelease or has no version tag, so no update is offered. Open the releases page in a browser to check manually.", listOf(
                        DialogAction("Close"),
                        DialogAction("Open releases", primary = true) { openBrowser(RELEASES_PAGE) },
                    ))
                    return@onSuccess
                }
                val newer = info.isNewerThan(BuildConfig.VERSION_NAME)
                val notes = info.releaseNotes.trim().ifBlank { "(no release notes)" }.take(1500)
                val text = buildString {
                    append(if (newer) "An update is available.\n\n" else "You are up to date.\n\n")
                    append("Installed version: ${BuildConfig.VERSION_NAME}\nLatest release: ${info.latestVersion}\n")
                    if (info.publishedAt != null) append("Published: ${info.publishedAt}\n")
                    append("\nRelease notes:\n$notes\n\n")
                    append("VOLT AutoScan never downloads or installs updates silently. Buttons below open your browser on GitHub; you install any APK yourself.")
                }
                val actions = ArrayList<DialogAction>()
                val releaseUrl = info.releaseUrl.takeIf { isTrustedGithubUrl(it) }
                val apkUrl = info.apkAssetUrl?.takeIf { isTrustedGithubUrl(it) }
                if (apkUrl != null) actions.add(DialogAction(if (newer) "Download APK in browser" else "Open APK asset", primary = true) { openBrowser(apkUrl) })
                if (releaseUrl != null) actions.add(DialogAction("Open release page", primary = apkUrl == null) { openBrowser(releaseUrl) })
                actions.add(DialogAction("Close"))
                host.show(nowPalette, if (newer) "Update available" else "Up to date", actions = actions) { c ->
                    c.addView(Ui.body(this@MainActivity, nowPalette, text, 13f, nowPalette.textSecondary))
                }
            }
        }
    }

    private fun isTrustedGithubUrl(url: String): Boolean {
        if (!url.startsWith("https://github.com/likith007/volt-autoscan")) return false
        return try {
            val u = URL(url)
            u.protocol == "https" && u.host == "github.com"
        } catch (_: Exception) {
            false
        }
    }

    private fun openBrowser(url: String) {
        if (!isTrustedGithubUrl(url)) {
            showMessage("Blocked link", "The update link was not a trusted GitHub URL for this repository, so it was not opened.")
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            showMessage("No browser", "No browser is available to open $url")
        }
    }

    companion object {
        const val EXTRA_OPEN = "open"
        const val EXTRA_OPEN_NOTIFICATIONS = "notifications"
        private const val KEY_TAB = "selected_tab"
        private const val UPDATE_API_URL = "https://api.github.com/repos/likith007/volt-autoscan/releases/latest"
        private const val RELEASES_PAGE = "https://github.com/likith007/volt-autoscan/releases"
    }
}
