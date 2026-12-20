package com.volt.autoscan.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.volt.autoscan.AppSettings
import com.volt.autoscan.MainActivity
import com.volt.autoscan.R
import com.volt.autoscan.VoltApp
import com.volt.autoscan.data.CustomPidEntity
import com.volt.autoscan.databinding.FragmentAdvancedBinding
import com.volt.autoscan.fuel.HealthAssessment
import com.volt.autoscan.inspection.InspectionStatus
import com.volt.autoscan.inspection.UsedCarInspection
import com.volt.autoscan.obd.AdapterBenchmark
import com.volt.autoscan.obd.AdapterBenchmarkResult
import com.volt.autoscan.obd.AdapterHealth
import com.volt.autoscan.obd.AdapterHealthReport
import com.volt.autoscan.obd.AdapterInfo
import com.volt.autoscan.obd.Measurement
import com.volt.autoscan.obd.Reliability
import com.volt.autoscan.obd.VehicleProtocol
import com.volt.autoscan.obd.CustomPidEngine
import com.volt.autoscan.obd.CustomPidReading
import com.volt.autoscan.obd.CustomPidSpec
import com.volt.autoscan.obd.DtcCatalog
import com.volt.autoscan.obd.DtcUrgency
import com.volt.autoscan.obd.RawTerminalPolicy
import com.volt.autoscan.obd.SensorRecord
import com.volt.autoscan.obd.SessionState
import com.volt.autoscan.telemetry.DemoTelemetry
import com.volt.autoscan.telemetry.DiagnosticOutcome
import com.volt.autoscan.telemetry.FuelUiState
import com.volt.autoscan.telemetry.ScanUiState
import com.volt.autoscan.telemetry.TelemetryMapper
import com.volt.autoscan.theme.VoltPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** ADVANCED: diagnostics (scan/clear/freeze frame), health assessment, maintenance and data actions. */
class AdvancedFragment : Fragment() {
    private var _binding: FragmentAdvancedBinding? = null
    private val binding get() = _binding!!
    private val graph: com.volt.autoscan.AppGraph get() = (requireActivity().application as VoltApp).graph

    private var palette: VoltPalette = VoltPalette.Night
    private var fuelUi: FuelUiState = FuelUiState()
    private var scanState: ScanUiState = ScanUiState()
    private var scanning = false
    private var health: HealthAssessment? = null
    private var sessionState: SessionState = SessionState.Disconnected
    private var settings: AppSettings = AppSettings()
    private var sensors: List<SensorRecord> = emptyList()
    private var measurements: Map<Int, Measurement> = emptyMap()
    private var adapterInfo: AdapterInfo? = null
    private var vehicleProtocol: VehicleProtocol? = null
    private var lastBenchmark: AdapterBenchmarkResult? = null
    private var customPids: List<CustomPidEntity> = emptyList()
    private var benchmarkRunning = false
    private var customPidBusyId: Long? = null
    private val customPidResults = HashMap<Long, CustomPidReading>()
    private var lastCustomPidSignature: String? = null
    private var liveGrid: LinearLayout? = null
    private var liveEmpty: TextView? = null
    private var liveGridKey: String? = null
    private var adapterHealthSummary: TextView? = null
    private var adapterHealthDetails: TextView? = null
    private var adapterChecklist: LinearLayout? = null
    private var adapterHealthSig: String? = null
    private var lastHealthReport: AdapterHealthReport? = null

    private data class LiveSlot(
        val gauge: MiniTelemetryGaugeView,
        val title: TextView,
        val badge: TextView,
    )

    private data class SensorSpec(
        val pid: Int,
        val label: String,
        val unit: String,
        val min: Double,
        val max: Double,
        val decimals: Int,
        val mode: MiniTelemetryGaugeView.GaugeMode,
        val icon: Int,
    )

    private val liveSlots = LinkedHashMap<Int, LiveSlot>()

    private var built = false
    private var builtPalette: VoltPalette? = null
    private lateinit var diagStatus: TextView
    private lateinit var scanIndicator: ScanRadarView
    private lateinit var scanButton: Button
    private lateinit var clearButton: Button
    private lateinit var inspectionButton: Button
    private lateinit var benchmarkButton: Button
    private lateinit var copyLogButton: Button
    private lateinit var terminalButton: Button
    private lateinit var maintenanceButton: Button
    private lateinit var scanSummary: TextView
    private lateinit var freezeFrameView: TextView
    private lateinit var codesContainer: LinearLayout
    private lateinit var healthScore: TextView
    private lateinit var healthSummary: TextView
    private lateinit var healthDetails: TextView
    private lateinit var addCustomPidButton: Button
    private lateinit var customPidsEmpty: TextView
    private lateinit var customPidsContainer: LinearLayout
    private lateinit var exportCsvButton: Button
    private lateinit var exportPdfButton: Button
    private lateinit var backupButton: Button
    private lateinit var restoreButton: Button
    private lateinit var updateButton: Button
    private lateinit var dataInfo: TextView
    private var lastScanSignature: String? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentAdvancedBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { graph.themeController.palette.collect { p -> palette = p; render() } }
                launch { graph.coordinator.fuelUi.collect { s -> fuelUi = s; render() } }
                launch { graph.coordinator.scan.collect { s -> scanState = s; render() } }
                launch { graph.coordinator.scanning.collect { s -> scanning = s; render() } }
                launch { graph.coordinator.health.collect { h -> health = h; render() } }
                launch { graph.sessionManager.state.collect { s ->
                    sessionState = s
                    if (s !is SessionState.Monitoring && customPidResults.isNotEmpty()) customPidResults.clear()
                    render()
                } }
                launch { graph.sessionManager.sensors.collect { s -> sensors = s; render() } }
                launch { graph.sessionManager.measurements.collect { m -> measurements = m; render() } }
                launch { graph.sessionManager.adapterInfo.collect { a -> adapterInfo = a; render() } }
                launch { graph.sessionManager.vehicleProtocol.collect { v -> vehicleProtocol = v; render() } }
                launch { graph.repository.customPids.collect { list ->
                    customPids = list
                    val ids = list.mapTo(HashSet()) { it.id }
                    customPidResults.keys.retainAll(ids)
                    render()
                } }
                launch { graph.settingsStore.settings.collect { s -> settings = s; render() } }
            }
        }
    }

    private fun buildIfNeeded() {
        if (built && builtPalette == palette) return
        if (built && builtPalette != palette) {
            binding.advancedContent.removeAllViews()
            lastScanSignature = null
            lastCustomPidSignature = null
        }
        built = true
        builtPalette = palette
        lastCustomPidSignature = null
        liveGridKey = null
        adapterHealthSig = null
        liveSlots.clear()
        val ctx = requireContext()
        val p = palette
        binding.advancedContent.removeAllViews()

        // --- Live sensors grid (2-col phone portrait / 3-col tablets & landscape) ---
        val liveCard = Ui.card(ctx, p)
        liveCard.addView(Ui.text(ctx, p, "LIVE SENSORS", 11f, p.accent, bold = true).apply { letterSpacing = 0.1f })
        liveEmpty = Ui.body(ctx, p, "", 12f, p.textSecondary)
        liveGrid = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        liveCard.addView(liveEmpty)
        liveCard.addView(liveGrid)
        binding.advancedContent.addView(liveCard)

        // --- Diagnostics card ---
        val diagCard = Ui.card(ctx, p)
        val diagHeader = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        diagHeader.addView(Ui.text(ctx, p, "DIAGNOSTICS", 11f, p.accent, bold = true).apply {
            letterSpacing = 0.1f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        scanIndicator = ScanRadarView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ctx.dpInt(52), ctx.dpInt(52))
        }
        diagHeader.addView(scanIndicator)
        diagCard.addView(diagHeader)
        diagStatus = Ui.body(ctx, p, "", 12f, p.textSecondary)
        diagCard.addView(diagStatus)
        scanButton = Ui.wideButton(ctx, p, "Scan trouble codes (Modes 03 / 07 / 0A / 02)", primary = true) { onScanClicked() }
        clearButton = Ui.wideButton(ctx, p, "Clear trouble codes (manual Mode 04)", primary = false) { onClearClicked() }
        inspectionButton = Ui.wideButton(ctx, p, "Used-car inspection checklist…", primary = false) { onInspectionClicked() }
        benchmarkButton = Ui.wideButton(ctx, p, "Benchmark adapter latency (~10 s, live link)", primary = false) { onBenchmarkClicked() }
        terminalButton = Ui.wideButton(ctx, p, "Safe raw terminal (read-only)…", primary = false) { onTerminalClicked() }
        maintenanceButton = Ui.wideButton(ctx, p, "Maintenance log & reminders…", primary = false) {
            (activity as? MainActivity)?.openMaintenance()
        }
        diagCard.addView(scanButton)
        diagCard.addView(clearButton)
        diagCard.addView(inspectionButton)
        diagCard.addView(benchmarkButton)
        diagCard.addView(terminalButton)
        diagCard.addView(maintenanceButton)
        scanSummary = Ui.text(ctx, p, "", 12f, p.textPrimary, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.dpInt(10) }
        }
        freezeFrameView = Ui.body(ctx, p, "", 12f, p.textSecondary)
        codesContainer = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        diagCard.addView(scanSummary)
        diagCard.addView(freezeFrameView)
        diagCard.addView(codesContainer)
        binding.advancedContent.addView(diagCard)

        // --- Health card ---
        val healthCard = Ui.card(ctx, p)
        healthCard.addView(Ui.text(ctx, p, "VEHICLE HEALTH", 11f, p.accent, bold = true).apply { letterSpacing = 0.1f })
        healthScore = Ui.text(ctx, p, "-- / 100", 34f, p.textPrimary, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.dpInt(4) }
        }
        healthSummary = Ui.text(ctx, p, "", 13f, p.textPrimary, bold = true)
        healthDetails = Ui.text(ctx, p, "", 12f, p.textSecondary).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.dpInt(6) }
            setLineSpacing(0f, 1.15f)
        }
        healthCard.addView(healthScore)
        healthCard.addView(healthSummary)
        healthCard.addView(healthDetails)
        healthCard.addView(Ui.wideButton(ctx, p, "Open detailed health view…", primary = false) {
            (activity as? MainActivity)?.openVehicleHealth()
        })
        binding.advancedContent.addView(healthCard)

        // --- Adapter & PID health card ---
        val adapterCard = Ui.card(ctx, p)
        adapterCard.addView(Ui.text(ctx, p, "ADAPTER & PID HEALTH", 11f, p.accent, bold = true).apply { letterSpacing = 0.1f })
        adapterHealthSummary = Ui.text(ctx, p, "", 13f, p.textPrimary, bold = true).apply {
            fontFeatureSettings = "tnum"
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.dpInt(4) }
        }
        adapterHealthDetails = Ui.body(ctx, p, "Firmware, protocol, average latency and the supported-PID checklist are read from the live adapter session. Offline values say Not connected / Not detected and are never invented.", 12f, p.textSecondary)
        adapterChecklist = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        copyLogButton = Ui.wideButton(ctx, p, "Copy diagnostic log (sanitized)", primary = false) { copyDiagnosticLog() }
        adapterCard.addView(adapterHealthSummary)
        adapterCard.addView(adapterHealthDetails)
        adapterCard.addView(adapterChecklist)
        adapterCard.addView(copyLogButton)
        binding.advancedContent.addView(adapterCard)

        // --- Custom manufacturer PIDs card ---
        val customCard = Ui.card(ctx, p)
        customCard.addView(Ui.text(ctx, p, "CUSTOM MANUFACTURER PIDS · MODE 21 / 22", 11f, p.accent, bold = true).apply { letterSpacing = 0.1f })
        customCard.addView(Ui.body(ctx, p, "Only Mode 21/22 read-data-by-identifier is supported. A value is shown only after a positive reply echoes the service and identifier bytes; reads are manual, one at a time, and never polled automatically or fabricated. Definitions are user-entered from trusted service information — the app does not supply manufacturer PIDs.", 12f, p.textSecondary))
        addCustomPidButton = Ui.wideButton(ctx, p, "Add custom PID…", primary = false) { showCustomPidEditor(null) }
        customCard.addView(addCustomPidButton)
        customPidsEmpty = Ui.body(ctx, p, "No custom PIDs saved for this vehicle.", 12f, p.textSecondary)
        customCard.addView(customPidsEmpty)
        customPidsContainer = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        customCard.addView(customPidsContainer)
        binding.advancedContent.addView(customCard)

        // --- Reports & data card ---
        val dataCard = Ui.card(ctx, p)
        dataCard.addView(Ui.text(ctx, p, "REPORTS, BACKUP & UPDATES", 11f, p.accent, bold = true).apply { letterSpacing = 0.1f })
        dataInfo = Ui.body(ctx, p, "All reports and backups are generated on this device. Sharing uses Android's share sheet; nothing is uploaded by VOLT AutoScan.", 12f, p.textSecondary)
        dataCard.addView(dataInfo)
        exportCsvButton = Ui.wideButton(ctx, p, "Export CSV report", primary = false) { (activity as? MainActivity)?.exportReport(MainActivity.ReportKind.CSV) }
        exportPdfButton = Ui.wideButton(ctx, p, "Export PDF report", primary = false) { (activity as? MainActivity)?.exportReport(MainActivity.ReportKind.PDF) }
        backupButton = Ui.wideButton(ctx, p, "Back up local data (.volt)", primary = false) { (activity as? MainActivity)?.startBackup() }
        restoreButton = Ui.wideButton(ctx, p, "Restore from backup (merge preview)…", primary = false) { (activity as? MainActivity)?.startRestore() }
        updateButton = Ui.wideButton(ctx, p, "Check for app updates (GitHub Releases)", primary = false) { (activity as? MainActivity)?.checkForUpdates() }
        dataCard.addView(exportCsvButton)
        dataCard.addView(exportPdfButton)
        dataCard.addView(backupButton)
        dataCard.addView(restoreButton)
        dataCard.addView(updateButton)
        binding.advancedContent.addView(dataCard)
    }

    /** Called by MainActivity when rotation / window resize changes the grid column count. */
    fun onHostConfigurationChanged() {
        if (_binding == null) return
        liveGridKey = null
        render()
    }

    private fun onScanClicked() {
        if (scanning) return
        val activity = activity ?: return
        val host = DialogHost(activity)
        if (sessionState !is SessionState.Monitoring) {
            host.message(palette, "Not connected", "Connect an ELM327 adapter with the ignition on before scanning. Supported diagnostic modes are 03 (stored), 07 (pending), 0A (permanent) and 02 (freeze frame).", listOf(DialogAction("Connection…", true) { (activity as? MainActivity)?.showConnectionDialog() }, DialogAction("Close")))
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val outcome = withContext(Dispatchers.IO) { graph.coordinator.scanDtc() }
            if (outcome is DiagnosticOutcome.Failure) host.message(palette, "Scan failed", outcome.message)
        }
    }

    private fun onClearClicked() {
        if (scanning) return
        val activity = activity ?: return
        val host = DialogHost(activity)
        if (sessionState !is SessionState.Monitoring) {
            host.message(palette, "Not connected", "Mode 04 clearing needs a live connection to the ECU.", listOf(DialogAction("Close")))
            return
        }
        val lock = fuelUi.driveLock
        if (lock.locked) {
            host.message(
                palette, "DTC clearing locked",
                "Trouble codes can only be cleared manually while safely parked with a fresh 0–5 km/h speed reading.\n\n${lock.reason}",
                listOf(DialogAction("Close")),
            )
            return
        }
        val warning = "This sends a manual Mode 04 clear request to the ECU. It is never done automatically.\n\n" +
            "• Stored and pending trouble codes will be erased, along with freeze-frame data and emission readiness monitor results.\n" +
            "• Permanent codes may remain until the ECU completes its own re-testing.\n" +
            "• Do not clear codes to hide a fault before an inspection or repair.\n" +
            "• Only continue if the vehicle is parked (${lock.reason.removePrefix("Parked (").removeSuffix(" — edits allowed.")})."
        host.show(palette, "Clear trouble codes?", actions = listOf(
            DialogAction("Cancel"),
            DialogAction("Clear codes (Mode 04)", primary = true) {
                viewLifecycleOwner.lifecycleScope.launch {
                    val outcome = withContext(Dispatchers.IO) { graph.coordinator.clearDtc() }
                    when (outcome) {
                        is DiagnosticOutcome.Success -> host.message(palette, "Mode 04 clear", outcome.message)
                        is DiagnosticOutcome.Failure -> host.message(palette, "Clear not completed", outcome.message)
                    }
                }
            },
        )) { c -> c.addView(Ui.body(activity, palette, warning, 13f, palette.textSecondary)) }
    }

    private fun render() {
        if (_binding == null) return
        buildIfNeeded()
        val p = palette
        val ctx = requireContext()
        binding.advancedRoot.setBackgroundColor(p.background)
        binding.advancedTitle.setTextColor(p.accent)
        binding.advancedSubtitle.setTextColor(p.textSecondary)
        binding.advancedSubtitle.text = when (val s = sessionState) {
            is SessionState.Monitoring -> "Connected to ${s.name} · ${s.protocol} · diagnostic operations are never automatic"
            is SessionState.Reconnecting -> "Reconnecting to ${s.name} (attempt ${s.attempt})"
            is SessionState.Failed -> "Connection failed: ${s.error.message}"
            is SessionState.Connecting, is SessionState.Initializing, is SessionState.Discovering -> "Connecting…"
            SessionState.Disconnected -> "Not connected — diagnostic actions need a live ECU link"
        }

        val lock = fuelUi.driveLock
        val connected = sessionState is SessionState.Monitoring
        val busy = scanning || benchmarkRunning || customPidBusyId != null
        scanIndicator.setActive(scanning || benchmarkRunning || customPidBusyId != null)
        scanIndicator.applyPalette(p)
        diagStatus.text = buildString {
            append("Scan modes: 03 stored · 07 pending · 0A permanent · 02 freeze frame. ")
            append("A scan records whatever the ECU reports, including unknown codes as raw codes; descriptions are never guessed.\n")
            append("Clear status: ").append(if (!connected) "needs connection" else if (lock.locked) "LOCKED — ${lock.reason}" else lock.reason)
        }
        diagStatus.setTextColor(p.textSecondary)

        scanButton.text = when {
            scanning -> "Diagnostic operation running…"
            benchmarkRunning -> "Adapter benchmark running (~10 s)…"
            customPidBusyId != null -> "Custom PID read running…"
            else -> "Scan trouble codes (Modes 03 / 07 / 0A / 02)"
        }
        style(scanButton, p, primary = true, enabled = !busy)
        style(clearButton, p, primary = false, enabled = !busy && connected && !lock.locked)
        clearButton.text = if (connected && lock.locked) "Clear trouble codes (locked while driving)" else "Clear trouble codes (manual Mode 04)"
        style(inspectionButton, p, primary = false, enabled = !busy)
        benchmarkButton.text = if (benchmarkRunning) "Benchmark running (~10 s)…" else "Benchmark adapter latency (~10 s, live link)"
        style(benchmarkButton, p, primary = false, enabled = !busy)
        style(terminalButton, p, primary = false, enabled = !busy)
        style(maintenanceButton, p, primary = false, enabled = !busy)

        // Latest scan summary + code cards.
        val latest = scanState.latestScanAtMs
        val sig = "${latest}|${scanState.records.size}|${scanState.lastClearAtMs}|${scanState.freezeFrameText}|${scanning}"
        if (sig != lastScanSignature) {
            lastScanSignature = sig
            codesContainer.removeAllViews()
            if (latest == null) {
                scanSummary.text = "No diagnostic scan stored yet."
                freezeFrameView.text = "Connect with the ignition on (engine may be off) and tap Scan. Stored, pending and permanent codes plus Mode 02 freeze frame are requested. Clearing is always a separate manual action."
                freezeFrameView.visibility = View.VISIBLE
            } else {
                val stored = scanState.records.count { it.status == "Stored" }
                val pending = scanState.records.count { it.status == "Pending" }
                val permanent = scanState.records.count { it.status == "Permanent" }
                scanSummary.text = "Latest scan: ${Ui.formatTime(latest)} · stored $stored · pending $pending · permanent $permanent" +
                    (scanState.lastClearAtMs?.let { "\nLast user-confirmed clear: ${Ui.formatTime(it)}" } ?: "")
                scanSummary.setTextColor(p.textPrimary)
                val ff = scanState.freezeFrameText
                freezeFrameView.visibility = if (ff != null || scanState.warnings.isNotBlank()) View.VISIBLE else View.GONE
                freezeFrameView.text = buildString {
                    if (ff != null) append("Freeze frame (Mode 02): $ff\n")
                    if (scanState.warnings.isNotBlank()) append("Adapter/ECU notes: ${scanState.warnings}")
                }.trim()
                freezeFrameView.setTextColor(p.textSecondary)
                if (scanState.records.isEmpty()) {
                    codesContainer.addView(Ui.body(ctx, p, "No stored, pending or permanent codes were returned by the ECU in the latest scan. If a mode was not answered, it is listed in the notes above.", 12f, p.textSecondary))
                } else {
                    for (rec in scanState.records) {
                        val card = LinearLayout(ctx).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(ctx.dpInt(10), ctx.dpInt(8), ctx.dpInt(10), ctx.dpInt(8))
                            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                                topMargin = ctx.dpInt(8)
                            }
                        }
                        val catalog = DtcCatalog.describe(rec.code)
                        val sevColor = when (rec.severity.uppercase(Locale.US)) {
                            "CRITICAL" -> p.critical
                            "WARNING" -> p.warning
                            "UNKNOWN" -> p.textSecondary
                            else -> p.accent
                        }
                        val urgencyColor = when (catalog.urgency) {
                            DtcUrgency.IMMEDIATE -> p.critical
                            DtcUrgency.SOON -> p.warning
                            DtcUrgency.MONITOR -> p.accent
                            DtcUrgency.UNKNOWN -> p.textSecondary
                        }
                        val strokeColor = if (catalog.urgency == DtcUrgency.IMMEDIATE) p.critical else sevColor
                        card.background = Ui.rounded(p.surfaceAlt, ctx.dp(12f), strokeColor, ctx.dpInt(1))
                        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                        val codeView = Ui.text(ctx, p, "${rec.code} · ${rec.status}", 15f, p.textPrimary, bold = true).apply {
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        }
                        val sevView = Ui.text(ctx, p, if (rec.known) rec.severity else "UNKNOWN", 10f, sevColor, bold = true)
                        head.addView(codeView)
                        head.addView(sevView)
                        card.addView(head)
                        card.addView(Ui.body(ctx, p, rec.description, 13f, p.textPrimary))
                        card.addView(Ui.body(ctx, p, "Urgency: ${catalog.urgency.label}", 11f, urgencyColor))
                        if (catalog.plainLanguage.isNotBlank()) card.addView(Ui.body(ctx, p, catalog.plainLanguage, 12f, p.textPrimary))
                        card.addView(Ui.body(ctx, p, "Category: ${rec.category} · ${if (rec.known) "verified local catalogue" else "not in local catalogue — description not guessed"}", 11f, p.textSecondary))
                        if (rec.likelyCauses.isNotBlank()) card.addView(Ui.body(ctx, p, "Likely causes: ${rec.likelyCauses}", 11f, p.textSecondary))
                        if (rec.nextChecks.isNotBlank()) card.addView(Ui.body(ctx, p, "Next checks: ${rec.nextChecks}", 11f, p.textSecondary))
                        codesContainer.addView(card)
                    }
                }
            }
        }
        scanSummary.setTextColor(p.textPrimary)
        freezeFrameView.setTextColor(p.textSecondary)

        // Health.
        val h = health
        if (h == null) {
            healthScore.text = "-- / 100"
            healthScore.setTextColor(p.textSecondary)
            healthSummary.text = "No health assessment yet"
            healthSummary.setTextColor(p.textSecondary)
            healthDetails.text = "Connect an adapter and/or run a DTC scan to build the Engine, Fuel, Cooling, Charging and Sensor reliability assessment. Missing information lowers confidence instead of inventing data."
        } else if (!h.verified) {
            healthScore.text = "--"
            healthScore.setTextColor(p.textSecondary)
            healthSummary.text = "${h.evidenceLabel} · ${h.confidence.label} confidence (${h.confidencePercent}%)"
            healthSummary.setTextColor(p.textSecondary)
        } else {
            healthScore.text = "${h.overall} / 100"
            healthScore.setTextColor(when {
                h.criticalFaults.isNotEmpty() || h.overall < 50 -> p.critical
                h.overall < 75 -> p.warning
                else -> p.ok
            })
            healthSummary.text = "${h.confidence.label} confidence (${h.confidencePercent}%) · ${if (h.criticalFaults.isEmpty()) "no critical faults" else "${h.criticalFaults.size} critical finding(s)"}"
            healthSummary.setTextColor(if (h.criticalFaults.isNotEmpty()) p.critical else p.textPrimary)
        }
        if (h != null) {
            val sb = StringBuilder()
            if (h.criticalFaults.isNotEmpty()) {
                sb.append("CRITICAL — never hidden:\n")
                h.criticalFaults.forEach { sb.append("  ! $it\n") }
            }
            for (c in h.categories) {
                sb.append("\n${c.area.label}: ${if (h.verified) "${c.score}/100" else "not verified"} (weight ${c.weight}%)")
                c.factors.forEach { sb.append("\n  • $it") }
                c.missing.forEach { sb.append("\n  ? missing: $it") }
            }
            if (h.missingInformation.isNotEmpty()) {
                sb.append("\n\nMissing information:\n")
                h.missingInformation.forEach { sb.append("  ? $it\n") }
            }
            if (h.notes.isNotEmpty()) {
                sb.append("\n")
                h.notes.forEach { sb.append("• $it\n") }
            }
            sb.append("\n${h.disclaimer}")
            healthDetails.text = sb.toString().trim()
            healthDetails.setTextColor(p.textSecondary)
        }

        updateLiveSensors()
        updateAdapterHealth()

        // Custom manufacturer PIDs (Mode 21/22, manual verified reads only).
        val cpSig = buildString {
            append(busy).append('|')
            for (pid in customPids) {
                val r = customPidResults[pid.id]
                append(pid.id).append(':').append(pid.updatedAtMs).append(':').append(pid.name).append(':')
                append(pid.mode).append(':').append(pid.pid).append(':').append(pid.formula).append(':')
                append(pid.unit).append(':').append(pid.enabled).append(':')
                append(customPidBusyId == pid.id).append(':')
                append(r?.display).append(':').append(r?.status).append(':').append(r?.verifiedReply).append('|')
            }
        }
        if (cpSig != lastCustomPidSignature) {
            lastCustomPidSignature = cpSig
            customPidsContainer.removeAllViews()
            customPidsEmpty.visibility = if (customPids.isEmpty()) View.VISIBLE else View.GONE
            for (pid in customPids) {
                customPidsContainer.addView(buildCustomPidRow(ctx, p, pid, busy))
            }
        }
        style(addCustomPidButton, p, primary = false, enabled = true)
        customPidsEmpty.setTextColor(p.textSecondary)

        // Restyle data buttons.
        for (b in listOf(exportCsvButton, exportPdfButton, backupButton, restoreButton, updateButton)) {
            style(b, p, primary = false, enabled = true)
        }
        dataInfo.setTextColor(p.textSecondary)
    }

    private fun sensorSpecs(): List<SensorSpec> = listOf(
        SensorSpec(TelemetryMapper.PID_RPM, "RPM", "rpm", 0.0, 8000.0, 0, MiniTelemetryGaugeView.GaugeMode.ARC, R.drawable.ic_sensor_rpm),
        SensorSpec(TelemetryMapper.PID_LOAD, "Engine load", "%", 0.0, 100.0, 0, MiniTelemetryGaugeView.GaugeMode.ARC, R.drawable.ic_sensor_flow),
        SensorSpec(TelemetryMapper.PID_THROTTLE, "Throttle", "%", 0.0, 100.0, 0, MiniTelemetryGaugeView.GaugeMode.ARC, R.drawable.ic_sensor_flow),
        SensorSpec(TelemetryMapper.PID_VOLTAGE, "Voltage", "V", 8.0, 16.0, 1, MiniTelemetryGaugeView.GaugeMode.ARC, R.drawable.ic_sensor_bolt),
        SensorSpec(TelemetryMapper.PID_COOLANT, "Coolant", "°C", -40.0, 130.0, 0, MiniTelemetryGaugeView.GaugeMode.LINEAR, R.drawable.ic_sensor_temp),
        SensorSpec(TelemetryMapper.PID_IAT, "Intake air", "°C", -40.0, 80.0, 0, MiniTelemetryGaugeView.GaugeMode.LINEAR, R.drawable.ic_sensor_temp),
        SensorSpec(TelemetryMapper.PID_MAP, "MAP", "kPa", 0.0, 250.0, 0, MiniTelemetryGaugeView.GaugeMode.LINEAR, R.drawable.ic_sensor_flow),
        SensorSpec(TelemetryMapper.PID_MAF, "MAF", "g/s", 0.0, 150.0, 1, MiniTelemetryGaugeView.GaugeMode.LINEAR, R.drawable.ic_sensor_flow),
        SensorSpec(TelemetryMapper.PID_STFT, "STFT", "%", -25.0, 25.0, 1, MiniTelemetryGaugeView.GaugeMode.CENTER_ZERO, R.drawable.ic_sensor_flow),
        SensorSpec(TelemetryMapper.PID_LTFT, "LTFT", "%", -25.0, 25.0, 1, MiniTelemetryGaugeView.GaugeMode.CENTER_ZERO, R.drawable.ic_sensor_flow),
    )

    private fun updateLiveSensors() {
        val ctx = requireContext()
        val p = palette
        val grid = liveGrid ?: return
        val empty = liveEmpty ?: return
        val demo = settings.demoMode
        val live = demo || sessionState is SessionState.Monitoring
        val byPid = sensors.associateBy { it.pid }
        val specs = sensorSpecs()
        val shown = if (demo) specs else specs.filter { spec ->
            val s = byPid[spec.pid]
            s != null && (s.advertised || s.status == Reliability.WORKING || s.status == Reliability.UNRELIABLE) &&
                s.status != Reliability.UNSUPPORTED && s.status != Reliability.NOT_TESTED
        }
        empty.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
        grid.visibility = if (shown.isEmpty()) View.GONE else View.VISIBLE
        empty.text = if (demo) {
            "DEMO MODE — simulated values, nothing saved."
        } else {
            "No supported live sensors yet. Connect an ELM327 adapter with the ignition on; advertised PIDs are validated before they appear here."
        }
        val config = resources.configuration
        val columns = if (config.smallestScreenWidthDp >= 600 || config.orientation == Configuration.ORIENTATION_LANDSCAPE) 3 else 2
        val key = "$columns|${p.name}|" + shown.joinToString(",") { "${it.pid}:${byPid[it.pid]?.status}:${byPid[it.pid]?.advertised}" }
        if (key != liveGridKey) {
            liveGridKey = key
            liveSlots.clear()
            grid.removeAllViews()
            for (rowSpecs in shown.chunked(columns)) {
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.dpInt(6) }
                }
                for ((index, spec) in rowSpecs.withIndex()) {
                    val cell = LinearLayout(ctx).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(ctx.dpInt(8), ctx.dpInt(6), ctx.dpInt(8), ctx.dpInt(4))
                        background = Ui.rounded(p.surfaceAlt, ctx.dp(12f), p.outline, ctx.dpInt(1))
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginStart = if (index == 0) 0 else ctx.dpInt(4)
                            marginEnd = if (index == rowSpecs.lastIndex) 0 else ctx.dpInt(4)
                        }
                    }
                    val head = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = android.view.Gravity.CENTER_VERTICAL
                    }
                    val icon = ImageView(ctx).apply {
                        setImageResource(spec.icon)
                        setColorFilter(p.accent)
                        layoutParams = LinearLayout.LayoutParams(ctx.dpInt(15), ctx.dpInt(15)).apply { marginEnd = ctx.dpInt(5) }
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }
                    val title = Ui.text(ctx, p, spec.label, 10f, p.textSecondary, bold = true).apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    }
                    val badge = Ui.text(ctx, p, "N/A", 8f, p.textSecondary, bold = true).apply {
                        gravity = android.view.Gravity.END
                    }
                    head.addView(icon)
                    head.addView(title)
                    head.addView(badge)
                    val gauge = MiniTelemetryGaugeView(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ctx.dpInt(76))
                        minimumHeight = ctx.dpInt(76)
                    }
                    cell.addView(head)
                    cell.addView(gauge)
                    row.addView(cell)
                    liveSlots[spec.pid] = LiveSlot(gauge, title, badge)
                }
                if (rowSpecs.size < columns) {
                    // Fill the remaining grid cells so the last row keeps equal column widths.
                    for (i in rowSpecs.size until columns) {
                        row.addView(View(ctx).apply {
                            layoutParams = LinearLayout.LayoutParams(0, 1, 1f).apply {
                                marginStart = ctx.dpInt(4)
                                marginEnd = if (i == columns - 1) 0 else ctx.dpInt(4)
                            }
                        })
                    }
                }
                grid.addView(row)
            }
        }
        val now = System.currentTimeMillis()
        val raw = if (demo) DemoTelemetry.measurements(now) else measurements
        val usable = TelemetryMapper.usable(raw, now)
        for (spec in shown) {
            val slot = liveSlots[spec.pid] ?: continue
            val rec = byPid[spec.pid]
            val v = usable.value(spec.pid)
            val offline = !live
            val valueKnown = v != null && v.isFinite()
            val status: String = when {
                offline -> "N/A"
                !valueKnown -> if (rec?.status == Reliability.UNSUPPORTED) "N/A" else "STALE"
                spec.pid == TelemetryMapper.PID_RPM -> when {
                    v!! >= settings.rpmHigh -> "HIGH"
                    v <= 1000.0 -> "IDLE"
                    else -> "OPTIMAL"
                }
                spec.pid == TelemetryMapper.PID_LOAD -> when {
                    v!! >= 90.0 -> "MAX"
                    v >= 80.0 -> "HIGH"
                    else -> "OPTIMAL"
                }
                spec.pid == TelemetryMapper.PID_THROTTLE -> if (v!! >= 85.0) "MAX" else "OPTIMAL"
                spec.pid == TelemetryMapper.PID_VOLTAGE -> when {
                    v!! < settings.voltageLowV -> "HIGH"
                    v < settings.voltageLowV + 0.6 -> "WARM"
                    v > settings.voltageHighV -> "HIGH"
                    else -> "OPTIMAL"
                }
                spec.pid == TelemetryMapper.PID_COOLANT -> when {
                    v!! >= settings.coolantCriticalC -> "HIGH"
                    v >= settings.coolantWarnC -> "WARM"
                    else -> "OPTIMAL"
                }
                spec.pid == TelemetryMapper.PID_IAT -> if (v!! >= 50.0) "WARM" else "OPTIMAL"
                spec.pid == TelemetryMapper.PID_MAP -> if (v!! >= 200.0) "HIGH" else "OPTIMAL"
                spec.pid == TelemetryMapper.PID_MAF -> if (v!! >= 120.0) "HIGH" else "OPTIMAL"
                spec.pid == TelemetryMapper.PID_STFT || spec.pid == TelemetryMapper.PID_LTFT -> when {
                    kotlin.math.abs(v!!) >= 20.0 -> "HIGH"
                    kotlin.math.abs(v) >= 10.0 -> "WARM"
                    else -> "OPTIMAL"
                }
                else -> "OPTIMAL"
            }
            val criticalPulse = live && valueKnown && (
                (spec.pid == TelemetryMapper.PID_COOLANT && v!! >= settings.coolantCriticalC) ||
                    (spec.pid == TelemetryMapper.PID_VOLTAGE && v!! < settings.voltageLowV)
                )
            val badgeColor = when (status) {
                "OPTIMAL" -> p.ok
                "WARM", "IDLE", "STALE" -> p.warning
                "HIGH", "MAX" -> p.critical
                else -> p.textSecondary
            }
            slot.title.setTextColor(p.textSecondary)
            slot.badge.text = status
            slot.badge.setTextColor(badgeColor)
            slot.gauge.render(
                title = spec.label,
                value = v,
                unit = spec.unit,
                palette = p,
                min = spec.min,
                max = spec.max,
                decimals = spec.decimals,
                warnFrom = when (spec.pid) {
                    TelemetryMapper.PID_COOLANT -> settings.coolantWarnC
                    TelemetryMapper.PID_LOAD -> 80.0
                    TelemetryMapper.PID_RPM -> settings.rpmHigh.toDouble()
                    else -> null
                },
                criticalFrom = when (spec.pid) {
                    TelemetryMapper.PID_COOLANT -> settings.coolantCriticalC
                    else -> null
                },
                lowWarnBelow = when (spec.pid) {
                    TelemetryMapper.PID_VOLTAGE -> settings.voltageLowV + 0.6
                    else -> null
                },
                lowCriticalBelow = when (spec.pid) {
                    TelemetryMapper.PID_VOLTAGE -> settings.voltageLowV
                    else -> null
                },
                offline = offline,
                stale = !offline && !valueKnown,
                criticalPulse = criticalPulse,
                statusOverride = status,
                mode = spec.mode,
                showHeader = false,
                showCard = false,
            )
        }
    }

    private fun updateAdapterHealth() {
        val ctx = requireContext()
        val p = palette
        val summary = adapterHealthSummary ?: return
        val details = adapterHealthDetails ?: return
        val checklist = adapterChecklist ?: return
        val connected = sessionState is SessionState.Monitoring
        val report = AdapterHealth.build(
            adapterInfo = adapterInfo,
            protocol = vehicleProtocol,
            sensors = sensors,
            benchmark = lastBenchmark,
            measurements = if (connected) measurements else emptyMap(),
            clockMs = if (connected) System.currentTimeMillis() else null,
        )
        lastHealthReport = report
        val latency = report.averageLatencyMs?.let { "$it ms" } ?: if (connected) "Not measured (run benchmark)" else "Not measured"
        summary.text = "Firmware: ${report.firmware}\nProtocol: ${report.protocol}${report.protocolCode?.let { " (code $it)" } ?: ""}\nAverage latency: $latency\nSupported PIDs: ${report.supportedCount}/${report.totalCount} · ECU verified: ${if (report.ecuVerified) "yes" else "no"} · Fast suffix: ${if (report.fastResponseSuffix) "on" else "off"}"
        summary.setTextColor(p.textPrimary)
        details.text = "Checklist: green = supported by the ECU in this session; grey = unsupported, not advertised or not tested. Copy Diagnostic Log exports a sanitized report with no VIN, vehicle profile, location, account or device address."
        details.setTextColor(p.textSecondary)
        val sig = buildString {
            append(report.firmware).append('|').append(report.protocol).append('|').append(report.supportedCount)
            append('|').append(connected).append('|').append(p.name)
            for (item in report.checklist) {
                append('|').append(item.pid).append(':').append(item.supported).append(':').append(item.working)
                append(':').append(item.status).append(':').append(item.latestValue)
            }
        }
        if (sig != adapterHealthSig) {
            adapterHealthSig = sig
            checklist.removeAllViews()
            if (report.checklist.isEmpty()) {
                checklist.addView(Ui.body(ctx, p, if (connected) "No supported PIDs discovered yet — discovery runs after connection." else "Not connected — no PID checklist available.", 12f, p.textSecondary))
            } else {
                for (item in report.checklist) {
                    val row = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = android.view.Gravity.CENTER_VERTICAL
                        setPadding(ctx.dpInt(10), ctx.dpInt(5), ctx.dpInt(10), ctx.dpInt(5))
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.dpInt(4) }
                        background = Ui.rounded(p.surfaceAlt, ctx.dp(10f), p.outline, ctx.dpInt(1))
                    }
                    val dot = Ui.text(ctx, p, "●", 12f, if (item.supported) p.ok else p.textSecondary, bold = true).apply {
                        layoutParams = LinearLayout.LayoutParams(ctx.dpInt(18), ViewGroup.LayoutParams.WRAP_CONTENT)
                    }
                    val name = Ui.text(ctx, p, "${item.code} ${item.name}", 11f, if (item.supported) p.textPrimary else p.textSecondary).apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    val valText = item.latestValue.takeIf { it.isNotBlank() && item.working } ?: item.status
                    val value = Ui.text(ctx, p, valText, 11f, if (item.working) p.ok else p.textSecondary, bold = item.working).apply {
                        fontFeatureSettings = "tnum"
                    }
                    row.addView(dot)
                    row.addView(name)
                    row.addView(value)
                    checklist.addView(row)
                }
            }
        }
        if (::copyLogButton.isInitialized) style(copyLogButton, p, primary = false, enabled = true)
    }

    private fun copyDiagnosticLog() {
        val activity = activity ?: return
        val report = lastHealthReport ?: AdapterHealth.build(
            adapterInfo = adapterInfo,
            protocol = vehicleProtocol,
            sensors = sensors,
            benchmark = lastBenchmark,
            measurements = if (sessionState is SessionState.Monitoring) measurements else emptyMap(),
            clockMs = if (sessionState is SessionState.Monitoring) System.currentTimeMillis() else null,
        )
        val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        if (clipboard == null) {
            Toast.makeText(activity, "Clipboard is unavailable on this device.", Toast.LENGTH_SHORT).show()
            return
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("VOLT AutoScan diagnostic log", report.logText))
        Toast.makeText(activity, "Sanitized diagnostic log copied — no VIN, profile, location, account or device address.", Toast.LENGTH_LONG).show()
    }

    private fun buildCustomPidRow(ctx: android.content.Context, p: VoltPalette, pid: CustomPidEntity, busy: Boolean): LinearLayout {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.dpInt(10), ctx.dpInt(8), ctx.dpInt(10), ctx.dpInt(8))
            background = Ui.rounded(p.surfaceAlt, ctx.dp(12f), p.outline, ctx.dpInt(1))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ctx.dpInt(8)
            }
        }
        val provider = pid.provenance.replace('_', ' ').lowercase(Locale.US).replaceFirstChar { it.uppercase() }
        row.addView(Ui.text(ctx, p, "${pid.name} · Mode ${pid.mode} ${pid.pid.uppercase(Locale.US)}", 14f, p.textPrimary, bold = true))
        val minV = pid.minValue
        val maxV = pid.maxValue
        val range = when {
            minV != null && maxV != null -> " · range ${numberText(minV)}–${numberText(maxV)}"
            minV != null -> " · min ${numberText(minV)}"
            maxV != null -> " · max ${numberText(maxV)}"
            else -> ""
        }
        val unitPart = if (pid.unit.isNotBlank()) " · ${pid.unit}" else ""
        row.addView(Ui.body(ctx, p, "Formula: ${pid.formula}$unitPart$range · $provider", 11f, p.textSecondary))
        if (pid.header.isNotBlank()) {
            row.addView(Ui.body(ctx, p, "Header \"${pid.header}\" is not sent by the safe reader — edit and clear it before reading.", 11f, p.warning))
        }
        val thisBusy = customPidBusyId == pid.id
        val result = customPidResults[pid.id]
        val statusText = when {
            thisBusy -> "Reading… waiting for a verified Mode ${pid.mode} reply."
            result == null -> if (!pid.enabled) "Disabled — not read." else "Not read in this session — tap Read (manual, never auto-polled)."
            else -> buildString {
                append(if (result.verifiedReply) "Verified reply: " else "Not verified: ")
                append(result.display)
                if (result.verifiedReply && pid.unit.isNotBlank()) append(" ${pid.unit}")
                append(" · ${result.status}")
                if (result.raw.isNotBlank()) append("\nRaw: ${result.raw.take(160)}")
            }
        }
        val statusColor = when {
            thisBusy -> p.accent
            result == null -> p.textSecondary
            result.verifiedReply -> p.ok
            else -> p.warning
        }
        row.addView(Ui.body(ctx, p, statusText, 12f, statusColor))

        val actions = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.END
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ctx.dpInt(2)
            }
        }
        val canRead = !busy && pid.enabled
        val readButton = Ui.button(ctx, p, if (thisBusy) "Reading…" else "Read", primary = true, enabled = canRead) { onReadCustomPid(pid) }
        val editButton = Ui.button(ctx, p, "Edit", primary = false, enabled = !busy) { showCustomPidEditor(pid) }
        val deleteButton = Ui.button(ctx, p, "Delete", primary = false, enabled = busy.not()) { confirmDeleteCustomPid(pid) }
        actions.addView(readButton)
        actions.addView(editButton)
        actions.addView(deleteButton)
        row.addView(actions)
        return row
    }

    private fun numberText(v: Double): String =
        if (v == Math.rint(v)) v.toLong().toString() else v.toString()

    private fun label(activity: Activity, p: VoltPalette, text: String): TextView =
        Ui.text(activity, p, text, 12f, p.textSecondary).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = activity.dpInt(8)
            }
        }

    private fun onInspectionClicked() {
        val activity = activity ?: return
        val p = palette
        val fuel = fuelUi.fuel
        val report = UsedCarInspection.build(
            health = health,
            latestScanAvailable = scanState.latestScanAvailable,
            dtcRecords = scanState.records,
            sensors = sensors,
            fuelAvailable = fuel.available,
            fuelReason = fuel.notes.joinToString(" ").takeIf { it.isNotBlank() },
        )
        DialogHost(activity).show(
            p, "Used-car inspection checklist", wide = true,
            actions = listOf(DialogAction("Close", primary = true)),
        ) { c ->
            c.addView(Ui.body(activity, p, "EVIDENCE OK ${report.passCount} · ATTENTION ${report.attentionCount} · NOT VERIFIED ${report.notVerifiedCount}", 14f, p.textPrimary))
            c.addView(Ui.body(activity, p, report.disclaimer, 12f, p.warning))
            for (item in report.items) {
                val color = when (item.status) {
                    InspectionStatus.PASS -> p.ok
                    InspectionStatus.ATTENTION -> p.warning
                    InspectionStatus.NOT_VERIFIED -> p.textSecondary
                }
                val itemCard = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(activity.dpInt(10), activity.dpInt(8), activity.dpInt(10), activity.dpInt(8))
                    background = Ui.rounded(p.surfaceAlt, activity.dp(12f), p.outline, activity.dpInt(1))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = activity.dpInt(8)
                    }
                }
                itemCard.addView(Ui.text(activity, p, item.status.label, 10f, color, bold = true))
                itemCard.addView(Ui.text(activity, p, item.title, 14f, p.textPrimary, bold = true))
                itemCard.addView(Ui.body(activity, p, "Evidence: ${item.evidence}", 12f, p.textSecondary))
                itemCard.addView(Ui.body(activity, p, "Check: ${item.advice}", 12f, p.textSecondary))
                c.addView(itemCard)
            }
        }
    }

    private fun onBenchmarkClicked() {
        if (benchmarkRunning || scanning || customPidBusyId != null) return
        val activity = activity ?: return
        val host = DialogHost(activity)
        if (sessionState !is SessionState.Monitoring) {
            host.message(
                palette, "Not connected",
                "Adapter benchmarking measures real round-trip command latency on a live link. Connect an ELM327 adapter with the ignition on first.",
            )
            return
        }
        benchmarkRunning = true
        render()
        viewLifecycleOwner.lifecycleScope.launch {
            var result: AdapterBenchmarkResult? = null
            var failure: String? = null
            try {
                result = withContext(Dispatchers.IO) {
                    graph.sessionManager.withDiagnostic { client ->
                        AdapterBenchmark.run(client, budgetMs = AdapterBenchmark.DEFAULT_BUDGET_MS)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = e.message ?: e.javaClass.simpleName
            } finally {
                benchmarkRunning = false
                if (_binding != null) render()
            }
            if (!isAdded) return@launch
            val r = result
            if (r != null) {
                lastBenchmark = r
                adapterHealthSig = null
                if (_binding != null) render()
                val p = palette
                DialogHost(activity).show(
                    p, "Adapter benchmark result", wide = true,
                    actions = listOf(DialogAction("Close", primary = true)),
                ) { c ->
                    val text = buildString {
                        append("Measured live for ${r.durationMs} ms (${r.attempted} command(s), probe 010C, single-flight).\n")
                        append("Successful: ${r.successful} · failed: ${r.failed} · timeouts: ${r.timeouts}\n")
                        append("Average latency: ${r.averageLatencyMs} ms · max: ${r.maxLatencyMs} ms\n")
                        append(String.format(Locale.US, "Throughput: %.1f commands/s (measured)\n", r.commandsPerSecond))
                        append("Status counts: ").append(r.statusCounts.entries.joinToString(", ") { "${it.key}=${it.value}" }.ifEmpty { "none" })
                        append("\nCompleted full window: ${if (r.completed) "yes" else "no (interrupted or partial window)"}")
                        if (r.notes.isNotEmpty()) {
                            append("\n\nNotes:\n")
                            r.notes.forEach { append("• $it\n") }
                        }
                        append("\n\nThese are point-in-time measurements for this adapter, vehicle, protocol and link — not a guarantee, and they do not verify vehicle compatibility.")
                    }.trim()
                    c.addView(Ui.body(activity, p, text, 13f, p.textSecondary))
                }
            } else if (failure != null) {
                host.message(palette, "Benchmark interrupted", failure ?: "Unknown error")
            }
        }
    }

    private fun onTerminalClicked() {
        val activity = activity ?: return
        val p = palette
        val host = DialogHost(activity)
        val input = Ui.editText(activity, p, "", "Command, e.g. 010C or ATI").apply {
            isSingleLine = true
            typeface = Typeface.MONOSPACE
        }
        val status = Ui.text(activity, p, "Read-only allowlist active · clear/actuation/write/adapter settings blocked", 11f, p.textSecondary).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = activity.dpInt(6)
            }
        }
        val output = Ui.text(activity, p, "", 12f, p.textSecondary).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = activity.dpInt(10)
            }
        }
        var job: Job? = null
        var running = false
        host.show(
            p, "Safe raw terminal (read-only)", wide = true,
            actions = listOf(
                DialogAction("Close"),
                DialogAction("Send", primary = true, dismissFirst = false) {
                    if (running) return@DialogAction
                    val verdict = RawTerminalPolicy.inspect(input.text.toString())
                    if (!verdict.allowed) {
                        status.text = "BLOCKED: ${verdict.reason ?: "Command is not allowlisted."}"
                        status.setTextColor(p.warning)
                        return@DialogAction
                    }
                    if (sessionState !is SessionState.Monitoring) {
                        status.text = "NOT CONNECTED: connect an ELM327 adapter with the ignition on first."
                        status.setTextColor(p.warning)
                        return@DialogAction
                    }
                    running = true
                    status.text = "Sending ${verdict.normalized}…"
                    status.setTextColor(p.accent)
                    job = viewLifecycleOwner.lifecycleScope.launch {
                        try {
                            val outcome = withContext(Dispatchers.IO) {
                                graph.sessionManager.withDiagnostic { client ->
                                    client.execute(verdict.normalized, timeoutMs = 2000L, retries = 0, adaptive = false)
                                }
                            }
                            val raw = outcome.raw.trim().ifEmpty { "(empty reply)" }
                            val normalized = outcome.normalized.trim()
                            output.text = buildString {
                                append("> ${verdict.normalized}\n")
                                append("Status: ${outcome.status} · ${outcome.elapsedMs} ms\n")
                                append("Raw: $raw")
                                if (normalized.isNotEmpty() && normalized != raw) append("\nNormalized: $normalized")
                            }
                            output.setTextColor(p.textPrimary)
                            status.text = "Completed (read-only command)."
                            status.setTextColor(p.ok)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            status.text = "FAILED: ${e.message ?: e.javaClass.simpleName}"
                            status.setTextColor(p.critical)
                        } finally {
                            running = false
                        }
                    }
                },
            ),
            onDismiss = { job?.cancel() },
        ) { c ->
            c.addView(Ui.body(activity, p, "Only read-only OBD services (01, 02, 03, 06, 07, 09, 0A, 21, 22) and adapter identity queries (ATI, ATRV, ATDP, ATDPN) are sent. Mode 04 clearing, actuator tests, writes, resets, adapter settings and multi-command input are blocked. Use the guarded Scan/Clear actions for diagnostics.", 12f, p.textSecondary))
            c.addView(label(activity, p, "Command"))
            c.addView(input)
            c.addView(status)
            c.addView(output)
        }
    }

    private fun showCustomPidEditor(existing: CustomPidEntity?) {
        val activity = activity ?: return
        val p = palette
        val host = DialogHost(activity)
        val nameField = Ui.editText(activity, p, existing?.name ?: "", "Name, e.g. Transmission temperature")
        val modeSpinner = Ui.spinner(
            activity, p,
            listOf("Mode 22 · read data by identifier (0x22)", "Mode 21 · read data by local identifier (0x21)"),
            if (existing?.mode == 21) 1 else 0,
        )
        val pidField = Ui.editText(activity, p, existing?.pid?.uppercase(Locale.US) ?: "", "Identifier bytes in hex, e.g. F190")
        val formulaField = Ui.editText(activity, p, existing?.formula ?: "A", "Formula using A,B,C,D, e.g. A-40 or A*256+B")
        val unitField = Ui.editText(activity, p, existing?.unit ?: "", "Unit (optional), e.g. °C")
        val signedDecimal = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
        val minField = Ui.editText(activity, p, existing?.minValue?.let { numberText(it) } ?: "", "Min plausible value (optional)", decimal = true).apply {
            inputType = signedDecimal
        }
        val maxField = Ui.editText(activity, p, existing?.maxValue?.let { numberText(it) } ?: "", "Max plausible value (optional)", decimal = true).apply {
            inputType = signedDecimal
        }
        val error = Ui.text(activity, p, "", 12f, p.critical, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = activity.dpInt(8)
            }
        }
        var dialog: AlertDialog? = null
        var saving = false
        dialog = host.show(
            p, if (existing == null) "Add custom PID" else "Edit custom PID", wide = true,
            actions = listOf(
                DialogAction("Cancel"),
                DialogAction("Save", primary = true, dismissFirst = false) {
                    if (saving) return@DialogAction
                    val minRaw = minField.text.toString().trim()
                    val maxRaw = maxField.text.toString().trim()
                    val min = minRaw.takeIf { it.isNotEmpty() }?.toDoubleOrNull()
                    val max = maxRaw.takeIf { it.isNotEmpty() }?.toDoubleOrNull()
                    if ((minRaw.isNotEmpty() && min == null) || (maxRaw.isNotEmpty() && max == null)) {
                        error.text = "Min/max must be decimal numbers when provided."
                        return@DialogAction
                    }
                    val mode = if (modeSpinner.selectedItemPosition == 1) 21 else 22
                    val spec = CustomPidSpec(
                        name = nameField.text.toString().trim(),
                        mode = mode,
                        pidHex = pidField.text.toString().trim(),
                        formula = formulaField.text.toString().trim(),
                        unit = unitField.text.toString().trim(),
                        header = "",
                        minValue = min,
                        maxValue = max,
                    )
                    val problem = CustomPidEngine.validate(spec)
                    if (problem != null) {
                        error.text = problem
                        return@DialogAction
                    }
                    saving = true
                    val now = System.currentTimeMillis()
                    val entity = (existing ?: CustomPidEntity(name = spec.name, pid = spec.pidHex, createdAtMs = now)).copy(
                        name = spec.name,
                        mode = spec.mode,
                        pid = spec.pidHex.uppercase(Locale.US),
                        header = "",
                        formula = spec.formula,
                        unit = spec.unit,
                        minValue = min,
                        maxValue = max,
                        enabled = true,
                        updatedAtMs = now,
                    )
                    viewLifecycleOwner.lifecycleScope.launch {
                        try {
                            if (existing == null) {
                                graph.repository.addCustomPid(entity, now)
                            } else {
                                graph.repository.updateCustomPid(entity, now)
                                customPidResults.remove(existing.id)
                            }
                            dialog?.dismiss()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            saving = false
                            error.text = "Could not save: ${e.message ?: "database error"}"
                        }
                    }
                },
            ),
        ) { c ->
            c.addView(Ui.body(activity, p, "Only Mode 21/22 read-data-by-identifier is supported. A value is shown only when the ECU's positive reply echoes the service (0x21+0x40 or 0x22+0x40) and every identifier byte. Reads are explicit and never polled automatically. Enter definitions from trusted service information for this vehicle; the app does not supply or guess manufacturer PIDs. Non-default headers are not sent.", 12f, p.textSecondary))
            c.addView(label(activity, p, "Name *"))
            c.addView(nameField)
            c.addView(label(activity, p, "Service *"))
            c.addView(modeSpinner)
            c.addView(label(activity, p, "Identifier / PID bytes (hex, 1–4 bytes) *"))
            c.addView(pidField)
            c.addView(label(activity, p, "Formula (A,B,C,D + - * / ( ) only) *"))
            c.addView(formulaField)
            c.addView(label(activity, p, "Unit (optional)"))
            c.addView(unitField)
            c.addView(label(activity, p, "Minimum plausible value (optional — out-of-range replies are rejected)"))
            c.addView(minField)
            c.addView(label(activity, p, "Maximum plausible value (optional)"))
            c.addView(maxField)
            c.addView(error)
        }
    }

    private fun onReadCustomPid(pid: CustomPidEntity) {
        if (benchmarkRunning || scanning || customPidBusyId != null) return
        val activity = activity ?: return
        if (sessionState !is SessionState.Monitoring) {
            DialogHost(activity).message(
                palette, "Not connected",
                "Reading a custom PID needs a live ECU connection. The app never polls custom PIDs automatically.",
            )
            return
        }
        val spec = CustomPidSpec(
            name = pid.name,
            mode = pid.mode,
            pidHex = pid.pid,
            formula = pid.formula,
            unit = pid.unit,
            header = pid.header,
            minValue = pid.minValue,
            maxValue = pid.maxValue,
        )
        customPidBusyId = pid.id
        render()
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val reading = withContext(Dispatchers.IO) {
                    graph.sessionManager.withDiagnostic { client -> CustomPidEngine.read(client, spec) }
                }
                customPidResults[pid.id] = reading
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                customPidResults[pid.id] = CustomPidReading(
                    value = null,
                    display = "--",
                    raw = "",
                    status = "READ FAILED: ${e.message ?: e.javaClass.simpleName}",
                    verifiedReply = false,
                )
            } finally {
                customPidBusyId = null
                if (_binding != null) render()
            }
        }
    }

    private fun confirmDeleteCustomPid(pid: CustomPidEntity) {
        val activity = activity ?: return
        val p = palette
        DialogHost(activity).show(
            p, "Delete custom PID?",
            actions = listOf(
                DialogAction("Cancel"),
                DialogAction("Delete", primary = true) {
                    viewLifecycleOwner.lifecycleScope.launch {
                        try {
                            graph.repository.deleteCustomPid(pid.id)
                            customPidResults.remove(pid.id)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Toast.makeText(activity.applicationContext, "Delete failed: ${e.message ?: "database error"}", Toast.LENGTH_LONG).show()
                        }
                    }
                },
            ),
        ) { c ->
            c.addView(Ui.body(activity, p, "\"${pid.name}\" (Mode ${pid.mode} ${pid.pid.uppercase(Locale.US)}) will be removed from this vehicle's saved custom PIDs. This never changes any ECU data or vehicle settings.", 13f, p.textSecondary))
        }
    }

    private fun style(b: Button, p: VoltPalette, primary: Boolean, enabled: Boolean) {
        b.isEnabled = enabled
        b.alpha = if (enabled) 1f else 0.42f
        b.setTextColor(if (primary) p.onAccent else p.accent)
        b.background = Ui.buttonBackground(requireContext(), p, primary)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        built = false
        builtPalette = null
        lastScanSignature = null
        lastCustomPidSignature = null
        liveGrid = null
        liveEmpty = null
        liveGridKey = null
        liveSlots.clear()
        adapterHealthSummary = null
        adapterHealthDetails = null
        adapterChecklist = null
        adapterHealthSig = null
        _binding = null
    }
}
