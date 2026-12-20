package com.volt.autoscan.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.volt.autoscan.AccentChoice
import com.volt.autoscan.AppSettings
import com.volt.autoscan.BuildConfig
import com.volt.autoscan.DashboardStyle
import com.volt.autoscan.MainActivity
import com.volt.autoscan.RailSide
import com.volt.autoscan.ThemeMode
import com.volt.autoscan.VoltApp
import com.volt.autoscan.databinding.FragmentSettingsBinding
import com.volt.autoscan.lastAdapterTarget
import com.volt.autoscan.obd.SessionState
import com.volt.autoscan.theme.VoltPalette
import kotlinx.coroutines.launch

/**
 * SETTINGS destination: connection, appearance, demo/sound, full vehicle/fuel assumptions
 * (reusing the single existing editor dialog), backup/restore, updates and about. No quick-drawer
 * duplicates; every control writes through the existing stores/controllers.
 */
class SettingsFragment : Fragment() {
    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!
    private val graph: com.volt.autoscan.AppGraph get() = (requireActivity().application as VoltApp).graph

    private var palette: VoltPalette = VoltPalette.Night
    private var settings: AppSettings = AppSettings()
    private var sessionState: SessionState = SessionState.Disconnected
    private var renderedKey: String? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { graph.themeController.palette.collect { p -> palette = p; rebuild() } }
                launch { graph.settingsStore.settings.collect { s -> settings = s; rebuild() } }
                launch { graph.sessionManager.state.collect { s -> sessionState = s; rebuild() } }
            }
        }
    }

    private fun describeState(): String = when (val s = sessionState) {
        SessionState.Disconnected -> "Not connected — values show as --"
        is SessionState.Connecting -> "Connecting…"
        is SessionState.Initializing -> "Initialising adapter…"
        is SessionState.Discovering -> "Discovering supported PIDs…"
        is SessionState.Monitoring -> "LIVE · ${s.name} · ${s.protocol} · ${s.workingSensors}/${s.advertisedSensors} sensors"
        is SessionState.Reconnecting -> "Reconnecting to ${s.name} (attempt ${s.attempt})…"
        is SessionState.Failed -> "Connection failed: ${s.error.message}"
    }

    private fun rebuild() {
        if (_binding == null) return
        val p = palette
        val ctx = requireContext()
        val activity = requireActivity()
        val s = settings
        binding.settingsRoot.setBackgroundColor(p.background)
        binding.settingsTitle.setTextColor(p.accent)
        binding.settingsSubtitle.setTextColor(p.textSecondary)

        val key = "${p.name}|${s.hashCode()}|${sessionState.javaClass.simpleName}|${sessionState is SessionState.Monitoring}"
        if (key == renderedKey) return
        renderedKey = key
        val scrollY = binding.settingsScroll.scrollY
        binding.settingsContent.removeAllViews()

        fun toast(text: String) = Toast.makeText(ctx, text, Toast.LENGTH_SHORT).show()

        // Connection card.
        val connCard = Ui.card(ctx, p).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        connCard.addView(Ui.text(ctx, p, "CONNECTION", 11f, p.accent, bold = true).apply { letterSpacing = 0.1f })
        connCard.addView(Ui.body(ctx, p, describeState(), 13f, if (sessionState is SessionState.Monitoring) p.ok else p.textPrimary).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ctx.dpInt(4)
            }
        })
        connCard.addView(Ui.body(ctx, p, "Bluetooth Classic SPP, USB serial and Wi-Fi TCP ELM327 adapters are supported. A connection is only reported LIVE after the adapter handshake and PID validation succeed.", 11f, p.textSecondary))
        connCard.addView(Ui.wideButton(ctx, p, "Manage / connect adapter…", primary = true) {
            (activity as? MainActivity)?.showConnectionDialog()
        })
        connCard.addView(Ui.wideButton(ctx, p, "Notifications & alert centre…", primary = false) {
            (activity as? MainActivity)?.openNotifications()
        })
        binding.settingsContent.addView(connCard)

        // Vehicle, fuel & thresholds card (reuses one full editor dialog).
        val vehicleCard = card(ctx, p)
        vehicleCard.addView(Ui.text(ctx, p, "VEHICLE, FUEL & ALERT THRESHOLDS", 11f, p.accent, bold = true).apply { letterSpacing = 0.1f })
        vehicleCard.addView(Ui.body(ctx, p, "Active fuel kind: ${s.fuelKind.label}. Petrol blend, volumetric efficiency, consumption calibration, fuel price, tank capacity and gauge/warning thresholds are stored per vehicle. Non-petrol kinds report fuel rate as unavailable instead of applying petrol assumptions.", 12f, p.textSecondary))
        vehicleCard.addView(Ui.wideButton(ctx, p, "Open vehicle, fuel & threshold settings…", primary = true) {
            Dialogs.showSettings(activity, graph, palette, DialogHost(activity))
        })
        vehicleCard.addView(Ui.wideButton(ctx, p, "Open Garage (add / edit / switch / delete)…", primary = false) {
            (activity as? MainActivity)?.openGarage()
        })
        vehicleCard.addView(Ui.wideButton(ctx, p, "Refuel log / add refuel…", primary = false) {
            (activity as? MainActivity)?.openRefuel()
        })
        binding.settingsContent.addView(vehicleCard)

        // Appearance card.
        val appearance = card(ctx, p)
        appearance.addView(Ui.text(ctx, p, "APPEARANCE", 11f, p.accent, bold = true).apply { letterSpacing = 0.1f })
        appearance.addView(Ui.body(ctx, p, "Royal Obsidian defaults to Night: obsidian canvas #070B14, navy cards #0F172A, champagne-gold #D4AF37 with sapphire accent option. Day, Night and Stealth switch immediately, even while driving.", 11f, p.textSecondary))
        appearance.addView(Ui.body(ctx, p, "Display mode", 11f, p.textSecondary).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.dpInt(8) }
        })
        appearance.addView(buttonFlow(ctx, p, ThemeMode.entries) { mode, selected ->
            Ui.button(ctx, p, if (selected) "${mode.label} ✓" else mode.label, primary = selected) {
                graph.themeController.setMode(mode)
                toast("Display mode: ${mode.label}")
            }
        })
        appearance.addView(Ui.body(ctx, p, "Accent", 11f, p.textSecondary).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.dpInt(8) }
        })
        appearance.addView(buttonFlow(ctx, p, AccentChoice.entries) { accent, selected ->
            Ui.button(ctx, p, if (selected) "${accent.label} ✓" else accent.label, primary = selected) {
                graph.settingsStore.setAccentChoice(accent)
                toast("Accent: ${accent.label}")
            }
        })
        appearance.addView(Ui.body(ctx, p, "DRIVE dashboard style", 11f, p.textSecondary).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.dpInt(8) }
        })
        appearance.addView(buttonFlow(ctx, p, DashboardStyle.entries) { style, selected ->
            Ui.button(ctx, p, if (selected) "${style.label} ✓" else style.label, primary = selected) {
                graph.settingsStore.setDashboardStyle(style)
                toast("Dashboard style: ${style.label}")
            }
        })
        appearance.addView(Ui.wideButton(ctx, p, "Navigation rail: ${s.railSide.label} — move to ${if (s.railSide == RailSide.RIGHT) RailSide.LEFT.label else RailSide.RIGHT.label}", primary = false) {
            val next = if (graph.settingsStore.settings.value.railSide == RailSide.RIGHT) RailSide.LEFT else RailSide.RIGHT
            graph.settingsStore.setRailSide(next)
            toast("Rail moved to ${next.label}")
        })
        appearance.addView(Ui.body(ctx, p, "Phone portrait uses the six-destination bottom navigation; landscape, tablets and head units use the left/right rail.", 11f, p.textSecondary))
        binding.settingsContent.addView(appearance)

        // Driving / demo / alert sound card.
        val driving = card(ctx, p)
        driving.addView(Ui.text(ctx, p, "DRIVING, DEMO & ALERT SOUND", 11f, p.accent, bold = true).apply { letterSpacing = 0.1f })
        val demoCheck = Ui.checkBox(ctx, p, "Demo Mode — isolated simulation, never writes Room", s.demoMode).apply {
            setOnCheckedChangeListener { _, checked -> graph.settingsStore.setDemoMode(checked) }
        }
        val chimeCheck = Ui.checkBox(ctx, p, "Alert chime on new warning / critical alert", s.alertChime).apply {
            setOnCheckedChangeListener { _, checked -> graph.settingsStore.setAlertSound(checked, graph.settingsStore.settings.value.alertMuted) }
        }
        val muteCheck = Ui.checkBox(ctx, p, "Mute alert chime (banner and notifications still appear)", s.alertMuted).apply {
            setOnCheckedChangeListener { _, checked -> graph.settingsStore.setAlertSound(graph.settingsStore.settings.value.alertChime, checked) }
        }
        driving.addView(demoCheck)
        driving.addView(Ui.body(ctx, p, "DEMO MODE shows clearly badged simulated telemetry with default assumptions, ignores the vehicle profile and disables real diagnostic scans until switched off.", 11f, p.warning))
        driving.addView(chimeCheck)
        driving.addView(muteCheck)
        val remembered = s.lastAdapterTarget()
        driving.addView(Ui.body(ctx, p, "Remembered adapter: ${remembered?.let { "${it.displayName} — ${it.kind.label}" } ?: "none"} · auto-reconnect on launch: ${if (s.autoReconnect) "on" else "off"}.", 11f, p.textSecondary))
        binding.settingsContent.addView(driving)

        // Data & backup card.
        val data = card(ctx, p)
        data.addView(Ui.text(ctx, p, "DATA, BACKUP & UPDATES", 11f, p.accent, bold = true).apply { letterSpacing = 0.1f })
        data.addView(Ui.wideButton(ctx, p, "Export CSV report", primary = false) {
            (activity as? MainActivity)?.exportReport(MainActivity.ReportKind.CSV)
        })
        data.addView(Ui.wideButton(ctx, p, "Export PDF report", primary = false) {
            (activity as? MainActivity)?.exportReport(MainActivity.ReportKind.PDF)
        })
        data.addView(Ui.wideButton(ctx, p, "Back up local data (.volt)", primary = true) {
            (activity as? MainActivity)?.startBackup()
        })
        data.addView(Ui.wideButton(ctx, p, "Restore from backup (merge preview)…", primary = false) {
            (activity as? MainActivity)?.startRestore()
        })
        data.addView(Ui.wideButton(ctx, p, "Check for app updates", primary = false) {
            (activity as? MainActivity)?.checkForUpdates()
        })
        data.addView(Ui.body(ctx, p, "All vehicle, trip, refuel, scan and health data stays in a local Room database. Android cloud backup is disabled; export a backup file yourself. No accounts, ads, analytics, tracking or cloud sync.", 11f, p.textSecondary))
        binding.settingsContent.addView(data)

        // About & catalogue card.
        val about = card(ctx, p)
        about.addView(Ui.text(ctx, p, "ABOUT & CATALOGUE", 11f, p.accent, bold = true).apply { letterSpacing = 0.1f })
        about.addView(Ui.body(ctx, p, "VOLT AutoScan ${BuildConfig.VERSION_NAME} · Royal Obsidian\nLocal-first OBD-II diagnostics, fuel economy and vehicle health. Original offline artwork and bundled India-first vehicle catalogue.", 12f, p.textPrimary))
        about.addView(Ui.wideButton(ctx, p, "About, defaults & vehicle profile…", primary = false) {
            (activity as? MainActivity)?.openAbout()
        })
        about.addView(Ui.wideButton(ctx, p, "Vehicle catalogue update (optional, HTTPS)…", primary = false) {
            Dialogs.showCatalogueUpdate(activity, graph, palette, DialogHost(activity))
        })
        binding.settingsContent.addView(about)

        binding.settingsContent.addView(
            Ui.body(ctx, p, "Settings and vehicle edits are never speed-locked. Only manual Mode 04 trouble-code clearing requires a fresh parked speed reading.", 11f, p.textSecondary).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.dpInt(10) }
            }
        )
        binding.settingsScroll.post { binding.settingsScroll.scrollTo(0, scrollY) }
    }

    private fun card(ctx: android.content.Context, p: VoltPalette): LinearLayout =
        Ui.card(ctx, p).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ctx.dpInt(8)
            }
        }

    /** Wraps choice buttons across multiple rows so labels never clip on narrow phones. */
    private fun <T> buttonFlow(
        ctx: android.content.Context,
        p: VoltPalette,
        items: List<T>,
        button: (T, Boolean) -> View,
    ): LinearLayout {
        val container = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        var row: LinearLayout? = null
        var used = 0
        val perRow = if (resources.configuration.smallestScreenWidthDp < 360) 2 else 3
        for (item in items) {
            if (row == null || used >= perRow) {
                row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                container.addView(row)
                used = 0
            }
            val selected = when (item) {
                is ThemeMode -> item == settings.themeMode
                is AccentChoice -> item == settings.accentChoice
                is DashboardStyle -> item == settings.dashboardStyle
                else -> false
            }
            val view = button(item, selected)
            view.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = ctx.dpInt(4)
                topMargin = ctx.dpInt(4)
            }
            row!!.addView(view)
            used++
        }
        return container
    }

    override fun onDestroyView() {
        _binding = null
        renderedKey = null
        super.onDestroyView()
    }
}
