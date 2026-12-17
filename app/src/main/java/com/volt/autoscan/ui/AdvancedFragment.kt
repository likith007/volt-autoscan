package com.volt.autoscan.ui

import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.volt.autoscan.AppSettings
import com.volt.autoscan.MainActivity
import com.volt.autoscan.VoltApp
import com.volt.autoscan.databinding.FragmentAdvancedBinding
import com.volt.autoscan.fuel.HealthAssessment
import com.volt.autoscan.obd.SessionState
import com.volt.autoscan.telemetry.DiagnosticOutcome
import com.volt.autoscan.telemetry.FuelUiState
import com.volt.autoscan.telemetry.ScanUiState
import com.volt.autoscan.theme.VoltPalette
import kotlinx.coroutines.launch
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

    private var built = false
    private var builtPalette: VoltPalette? = null
    private lateinit var diagStatus: TextView
    private lateinit var scanIndicator: ScanRadarView
    private lateinit var scanButton: Button
    private lateinit var clearButton: Button
    private lateinit var maintenanceButton: Button
    private lateinit var scanSummary: TextView
    private lateinit var freezeFrameView: TextView
    private lateinit var codesContainer: LinearLayout
    private lateinit var healthScore: TextView
    private lateinit var healthSummary: TextView
    private lateinit var healthDetails: TextView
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
                launch { graph.sessionManager.state.collect { s -> sessionState = s; render() } }
                launch { graph.settingsStore.settings.collect { s -> settings = s; render() } }
            }
        }
    }

    private fun buildIfNeeded() {
        if (built && builtPalette == palette) return
        if (built && builtPalette != palette) {
            binding.advancedContent.removeAllViews()
            lastScanSignature = null
        }
        built = true
        builtPalette = palette
        val ctx = requireContext()
        val p = palette
        binding.advancedContent.removeAllViews()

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
        maintenanceButton = Ui.wideButton(ctx, p, "Maintenance log & reminders…", primary = false) {
            (activity as? MainActivity)?.openMaintenance()
        }
        diagCard.addView(scanButton)
        diagCard.addView(clearButton)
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

        // --- Reports & data card ---
        val dataCard = Ui.card(ctx, p)
        dataCard.addView(Ui.text(ctx, p, "REPORTS, BACKUP & UPDATES", 11f, p.accent, bold = true).apply { letterSpacing = 0.1f })
        dataInfo = Ui.body(ctx, p, "All reports and backups are generated on this device. Sharing uses Android's share sheet; nothing is uploaded by VOLT AutoScan.", 12f, p.textSecondary)
        dataCard.addView(dataInfo)
        exportCsvButton = Ui.wideButton(ctx, p, "Export CSV report", primary = false) { (activity as? MainActivity)?.exportReport(MainActivity.ReportKind.CSV) }
        exportPdfButton = Ui.wideButton(ctx, p, "Export PDF report", primary = false) { (activity as? MainActivity)?.exportReport(MainActivity.ReportKind.PDF) }
        backupButton = Ui.wideButton(ctx, p, "Back up local data (.json)", primary = false) { (activity as? MainActivity)?.startBackup() }
        restoreButton = Ui.wideButton(ctx, p, "Restore from backup (merge preview)…", primary = false) { (activity as? MainActivity)?.startRestore() }
        updateButton = Ui.wideButton(ctx, p, "Check for app updates (GitHub Releases)", primary = false) { (activity as? MainActivity)?.checkForUpdates() }
        dataCard.addView(exportCsvButton)
        dataCard.addView(exportPdfButton)
        dataCard.addView(backupButton)
        dataCard.addView(restoreButton)
        dataCard.addView(updateButton)
        binding.advancedContent.addView(dataCard)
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
            val outcome = graph.coordinator.scanDtc()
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
                    val outcome = graph.coordinator.clearDtc()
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
        scanIndicator.setActive(scanning)
        scanIndicator.applyPalette(p)
        diagStatus.text = buildString {
            append("Scan modes: 03 stored · 07 pending · 0A permanent · 02 freeze frame. ")
            append("A scan records whatever the ECU reports, including unknown codes as raw codes; descriptions are never guessed.\n")
            append("Clear status: ").append(if (!connected) "needs connection" else if (lock.locked) "LOCKED — ${lock.reason}" else lock.reason)
        }
        diagStatus.setTextColor(p.textSecondary)

        scanButton.text = if (scanning) "Diagnostic operation running…" else "Scan trouble codes (Modes 03 / 07 / 0A / 02)"
        style(scanButton, p, primary = true, enabled = !scanning)
        style(clearButton, p, primary = false, enabled = !scanning && connected && !lock.locked)
        clearButton.text = if (connected && lock.locked) "Clear trouble codes (locked while driving)" else "Clear trouble codes (manual Mode 04)"
        style(maintenanceButton, p, primary = false, enabled = !scanning)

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
                        val sevColor = when (rec.severity.uppercase(Locale.US)) {
                            "CRITICAL" -> p.critical
                            "WARNING" -> p.warning
                            "UNKNOWN" -> p.textSecondary
                            else -> p.accent
                        }
                        card.background = Ui.rounded(p.surfaceAlt, ctx.dp(12f), sevColor, ctx.dpInt(1))
                        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                        val codeView = Ui.text(ctx, p, "${rec.code} · ${rec.status}", 15f, p.textPrimary, bold = true).apply {
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        }
                        val sevView = Ui.text(ctx, p, if (rec.known) rec.severity else "UNKNOWN", 10f, sevColor, bold = true)
                        head.addView(codeView)
                        head.addView(sevView)
                        card.addView(head)
                        card.addView(Ui.body(ctx, p, rec.description, 13f, p.textPrimary))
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
        } else {
            healthScore.text = "${h.overall} / 100"
            healthScore.setTextColor(when {
                h.criticalFaults.isNotEmpty() || h.overall < 50 -> p.critical
                h.overall < 75 -> p.warning
                else -> p.ok
            })
            healthSummary.text = "${h.confidence.label} confidence (${h.confidencePercent}%) · ${if (h.criticalFaults.isEmpty()) "no critical faults" else "${h.criticalFaults.size} critical finding(s)"}"
            healthSummary.setTextColor(if (h.criticalFaults.isNotEmpty()) p.critical else p.textPrimary)
            val sb = StringBuilder()
            if (h.criticalFaults.isNotEmpty()) {
                sb.append("CRITICAL — never hidden:\n")
                h.criticalFaults.forEach { sb.append("  ! $it\n") }
            }
            for (c in h.categories) {
                sb.append("\n${c.area.label}: ${c.score}/100 (weight ${c.weight}%)")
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

        // Restyle data buttons.
        for (b in listOf(exportCsvButton, exportPdfButton, backupButton, restoreButton, updateButton)) {
            style(b, p, primary = false, enabled = true)
        }
        dataInfo.setTextColor(p.textSecondary)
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
        _binding = null
    }
}
