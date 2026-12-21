package com.volt.autoscan.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.volt.autoscan.AppSettings
import com.volt.autoscan.VoltApp
import com.volt.autoscan.databinding.FragmentHealthBinding
import com.volt.autoscan.fuel.HealthAssessment
import com.volt.autoscan.obd.AdapterBenchmarkResult
import com.volt.autoscan.obd.AdapterHealth
import com.volt.autoscan.obd.AdapterInfo
import com.volt.autoscan.obd.Measurement
import com.volt.autoscan.obd.Reliability
import com.volt.autoscan.obd.SensorRecord
import com.volt.autoscan.obd.SessionState
import com.volt.autoscan.obd.VehicleProtocol
import com.volt.autoscan.telemetry.DiagnosticOutcome
import com.volt.autoscan.telemetry.FuelUiState
import com.volt.autoscan.telemetry.ScanUiState
import com.volt.autoscan.theme.VoltPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * HEALTH destination in Royal Obsidian: premium glass hero with separate Score, Confidence and
 * Information Gaps zones, verified-only score display ("-- / Not Verified" when offline or
 * unverified), explicit-confirmation DTC actions and a dedicated Adapter & PID Health sheet.
 * Raw PID dumps are never embedded inline on the health page.
 */
class HealthFragment : Fragment() {
    private var _binding: FragmentHealthBinding? = null
    private val binding get() = _binding!!
    private val graph: com.volt.autoscan.AppGraph get() = (requireActivity().application as VoltApp).graph

    private var palette: VoltPalette = VoltPalette.Night
    private var settings: AppSettings = AppSettings()
    private var sessionState: SessionState = SessionState.Disconnected
    private var health: HealthAssessment? = null
    private var scanState: ScanUiState = ScanUiState()
    private var scanning = false
    private var fuelUi: FuelUiState = FuelUiState()
    private var sensors: List<SensorRecord> = emptyList()
    private var measurements: Map<Int, Measurement> = emptyMap()
    private var adapterInfo: AdapterInfo? = null
    private var vehicleProtocol: VehicleProtocol? = null
    private var lastBenchmark: AdapterBenchmarkResult? = null
    private var renderedKey: String? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentHealthBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { graph.themeController.palette.collect { p -> palette = p; render() } }
                launch { graph.settingsStore.settings.collect { s -> settings = s; render() } }
                launch { graph.sessionManager.state.collect { s -> sessionState = s; render() } }
                launch { graph.coordinator.health.collect { h -> health = h; render() } }
                launch { graph.coordinator.scan.collect { s -> scanState = s; render() } }
                launch { graph.coordinator.scanning.collect { s -> scanning = s; render() } }
                launch { graph.coordinator.fuelUi.collect { s -> fuelUi = s; render() } }
                launch { graph.sessionManager.sensors.collect { s -> sensors = s; render() } }
                launch { graph.sessionManager.measurements.collect { m -> measurements = m; render() } }
                launch { graph.sessionManager.adapterInfo.collect { a -> adapterInfo = a; render() } }
                launch { graph.sessionManager.vehicleProtocol.collect { v -> vehicleProtocol = v; render() } }
            }
        }
    }

    private fun render() {
        if (_binding == null) return
        val p = palette
        val ctx = requireContext()
        binding.healthRoot.setBackgroundColor(p.background)
        binding.healthTitle.setTextColor(p.accent)
        binding.healthSubtitle.setTextColor(p.textSecondary)
        binding.healthSubtitle.text = "Live validated evidence, diagnostics and adapter health"

        val live = sessionState is SessionState.Monitoring
        val demo = settings.demoMode
        val h = health
        val verified = h != null && h.verified && live && !demo
        val key = buildString {
            append(p.name).append('|').append(verified).append('|').append(h?.overall).append('|')
            append(h?.confidencePercent).append('|').append(h?.missingInformation?.size).append('|')
            append(scanState.latestScanAtMs).append('|').append(scanState.records.size).append('|')
            append(scanState.latestScanAvailable).append('|').append(live).append('|').append(demo).append('|')
            append(scanning).append('|').append(sessionState.javaClass.simpleName).append('|')
            append(h?.evidence).append('|').append(h?.categories?.joinToString { "${it.area}:${it.score}" })
        }
        if (key == renderedKey) return
        renderedKey = key
        val scrollY = binding.healthScroll.scrollY
        binding.healthContainer.removeAllViews()

        // ---- Health Hero (premium dark glass) ---------------------------------------------
        val hero = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(p.surface, p.glassBottom),
            ).apply {
                cornerRadius = ctx.dp(20f)
                setStroke(ctx.dpInt(1.2f).coerceAtLeast(1), p.glassBorder)
            }
            setPadding(ctx.dpInt(16), ctx.dpInt(14), ctx.dpInt(16), ctx.dpInt(14))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val heroHead = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val shield = RoyalIconView(ctx).apply { setIcon(RoyalIconKind.SHIELD, p.accent, p.sapphireBright) }
        heroHead.addView(shield, LinearLayout.LayoutParams(ctx.dpInt(22), ctx.dpInt(22)).apply { marginEnd = ctx.dpInt(8) })
        heroHead.addView(Ui.text(ctx, p, "VEHICLE HEALTH", 11f, p.accent, bold = true).apply { letterSpacing = 0.1f })
        hero.addView(heroHead)
        if (demo) {
            hero.addView(Ui.body(ctx, p, "DEMO MODE — simulated values, no vehicle data, health not verified.", 11f, p.warning))
        }

        // Three distinct zones: Score / Confidence / Information Gaps.
        val zones = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ctx.dpInt(10)
            }
        }
        fun zone(label: String, value: String, valueColor: Int, weight: Float, end: Boolean = false): LinearLayout {
            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(ctx.dpInt(4), ctx.dpInt(2), ctx.dpInt(4), ctx.dpInt(2))
            }
            col.addView(Ui.text(ctx, p, label, 9f, p.textMuted, bold = true).apply { letterSpacing = 0.06f })
            col.addView(Ui.text(ctx, p, value, 18f, valueColor, bold = true).apply {
                fontFeatureSettings = "tnum"
                gravity = Gravity.CENTER
                maxLines = 1
            })
            zones.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight))
            if (!end) {
                zones.addView(View(ctx).apply { setBackgroundColor(ColorUtils.setAlphaComponent(p.glassBorder, 150)) },
                    LinearLayout.LayoutParams(ctx.dpInt(1), ctx.dpInt(42)).apply { gravity = Gravity.CENTER_VERTICAL })
            }
            return col
        }
        val scoreText = if (verified) "${h!!.displayOverall}" else "--"
        val confidenceText = if (verified) h!!.confidence.label + " ${h!!.confidencePercent}%" else "Not Verified"
        val gapsText = if (verified) h!!.missingInformation.size.toString() else "--"
        zone("SCORE", if (verified) "$scoreText / 100" else "--", if (verified) p.textPrimary else p.textMuted, 1.1f)
        zone("CONFIDENCE", confidenceText, if (verified) p.ok else p.textMuted, 1.25f)
        zone("INFO GAPS", gapsText, if (verified && (h?.missingInformation?.isNotEmpty() == true)) p.warning else if (verified) p.ok else p.textMuted, 0.9f, end = true)
        hero.addView(zones)

        val statusLine = when {
            demo -> "Health assessment is disabled in Demo Mode and never saved."
            !live -> "Not connected — connect an adapter with ignition on for a verified live assessment."
            verified -> h!!.disclaimer
            else -> "Evidence is not yet sufficient for a verified score. " + (h?.disclaimer ?: "Run a DTC scan with live sensors to build confidence.")
        }
        hero.addView(Ui.body(ctx, p, statusLine, 11f, if (verified) p.textSecondary else p.textMuted).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.dpInt(8) }
        })
        // Separate information-gaps list only when verified, clearly labelled.
        if (verified && h!!.missingInformation.isNotEmpty()) {
            hero.addView(Ui.text(ctx, p, "Information gaps", 10f, p.warning, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.dpInt(8) }
            })
            for (gap in h.missingInformation.take(4)) {
                hero.addView(Ui.body(ctx, p, "• $gap", 11f, p.textSecondary))
            }
            if (h.missingInformation.size > 4) {
                hero.addView(Ui.body(ctx, p, "+${h.missingInformation.size - 4} more gaps", 10.5f, p.textMuted))
            }
        }
        if (verified && h!!.categories.isNotEmpty()) {
            hero.addView(Ui.text(ctx, p, "Area scores", 10f, p.accent, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.dpInt(10) }
            })
            for (cat in h.categories.take(5)) {
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.dpInt(4) }
                }
                row.addView(Ui.text(ctx, p, cat.area.label, 11.5f, p.textSecondary).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                row.addView(Ui.text(ctx, p, "${cat.score}", 12f, if (cat.score >= 80) p.ok else if (cat.score >= 50) p.warning else p.critical, bold = true).apply {
                    fontFeatureSettings = "tnum"
                })
                hero.addView(row)
            }
        }
        binding.healthContainer.addView(hero)

        // ---- Adapter & PID Health card ---------------------------------------------------
        val adapterCard = Ui.card(ctx, p)
        val aHead = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        aHead.addView(RoyalIconView(ctx).apply { setIcon(RoyalIconKind.BOLT, p.sapphireBright, p.accent) },
            LinearLayout.LayoutParams(ctx.dpInt(17), ctx.dpInt(17)).apply { marginEnd = ctx.dpInt(6) })
        aHead.addView(Ui.text(ctx, p, "ADAPTER & PID HEALTH", 11f, p.accent, bold = true).apply {
            letterSpacing = 0.1f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        adapterCard.addView(aHead)
        val report = buildReport()
        adapterCard.addView(Ui.body(
            ctx, p,
            "Firmware: ${report.firmware}\nProtocol: ${report.protocol}${report.protocolCode?.let { " ($it)" } ?: ""}\n" +
                "Supported PIDs: ${report.supportedCount}/${report.totalCount} · ECU verified: ${if (report.ecuVerified) "yes" else "no"}",
            11.5f, p.textSecondary,
        ))
        adapterCard.addView(Ui.wideButton(ctx, p, "Open Adapter & PID Health sheet…", primary = true) { showAdapterHealthSheet() })
        binding.healthContainer.addView(adapterCard)

        // ---- DTC diagnostics card --------------------------------------------------------
        val diagCard = Ui.card(ctx, p)
        diagCard.addView(Ui.text(ctx, p, "DTC DIAGNOSTICS", 11f, p.accent, bold = true).apply { letterSpacing = 0.1f })
        val latest = scanState.latestScanAvailable
        diagCard.addView(Ui.body(
            ctx, p,
            if (latest) {
                val whenText = scanState.latestScanAtMs?.let { "${Ui.formatDate(it)} ${Ui.formatTimeOnly(it)}" } ?: "saved scan"
                "Latest saved scan: $whenText · ${scanState.records.size} code(s). Freeze frame: ${if (scanState.freezeFrameAvailable) "available" else "not stored"}."
            } else "No DTC scan saved for this vehicle yet.",
            12f, p.textSecondary,
        ))
        val scanMsg = when {
            demo -> "DEMO MODE — scanning disabled until switched off."
            scanning -> "Diagnostic operation in progress…"
            !live -> "Not connected — scanning needs a live ECU link."
            else -> "Stored / pending / permanent codes are read only when you request a scan."
        }
        diagCard.addView(Ui.body(ctx, p, scanMsg, 11f, if (demo) p.warning else p.textMuted))
        val scanButton = Ui.wideButton(ctx, p, if (scanning) "Scan running…" else "Run DTC scan", primary = true) {
            if (!scanning) onScanClicked()
        }
        scanButton.isEnabled = !scanning && live && !demo
        scanButton.alpha = if (scanButton.isEnabled) 1f else 0.5f
        diagCard.addView(scanButton)
        val clearButton = Ui.wideButton(ctx, p, "Clear trouble codes (manual Mode 04)…", primary = false) {
            if (!scanning) onClearClicked()
        }
        clearButton.isEnabled = !scanning && live && !demo
        clearButton.alpha = if (clearButton.isEnabled) 1f else 0.5f
        diagCard.addView(clearButton)
        diagCard.addView(Ui.body(ctx, p, "Clearing codes requires a fresh parked speed reading, explicit confirmation and is never automatic. Permanent codes may remain until the ECU re-tests.", 10.5f, p.textMuted))
        diagCard.addView(Ui.wideButton(ctx, p, "Maintenance log & reminders…", primary = false) {
            (activity as? com.volt.autoscan.MainActivity)?.openMaintenance()
        })
        binding.healthContainer.addView(diagCard)

        binding.healthScroll.post { binding.healthScroll.scrollTo(0, scrollY) }
    }

    private fun buildReport() = AdapterHealth.build(
        adapterInfo = adapterInfo,
        protocol = vehicleProtocol,
        sensors = sensors,
        benchmark = lastBenchmark,
        measurements = if (sessionState is SessionState.Monitoring) measurements else emptyMap(),
        clockMs = if (sessionState is SessionState.Monitoring) System.currentTimeMillis() else null,
    )

    private fun showAdapterHealthSheet() {
        val activity = activity ?: return
        val p = palette
        val report = buildReport()
        val host = DialogHost(activity)
        host.show(
            p, "Adapter & PID Health", wide = true,
            actions = listOf(
                DialogAction("Copy sanitized log") {
                    val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    if (clipboard == null) Toast.makeText(activity, "Clipboard unavailable.", Toast.LENGTH_SHORT).show()
                    else {
                        clipboard.setPrimaryClip(ClipData.newPlainText("VOLT AutoScan diagnostic log", report.logText))
                        Toast.makeText(activity, "Sanitized diagnostic log copied.", Toast.LENGTH_SHORT).show()
                    }
                },
                DialogAction("Close", primary = true),
            ),
        ) { c ->
            c.addView(Ui.text(activity, p, "Summary", 11f, p.accent, bold = true))
            c.addView(Ui.body(
                activity, p,
                "Firmware: ${report.firmware}\nProtocol: ${report.protocol}${report.protocolCode?.let { " ($it)" } ?: ""}\n" +
                    "Average latency: ${report.averageLatencyMs?.let { "$it ms" } ?: "Not measured"}\n" +
                    "Supported PIDs: ${report.supportedCount}/${report.totalCount} · ECU verified: ${if (report.ecuVerified) "yes" else "no"} · Fast suffix: ${if (report.fastResponseSuffix) "on" else "off"}",
                12f, p.textPrimary,
            ))
            c.addView(Ui.body(activity, p, "Only a compact list of supported or working PIDs is shown here; unsupported and untested entries stay in the sanitized log instead of cluttering the health page.", 11f, p.textSecondary))

            val visible = report.checklist.filter { it.supported || it.working }
            if (visible.isEmpty()) {
                c.addView(Ui.body(
                    activity, p,
                    if (sessionState is SessionState.Monitoring) "No supported PIDs discovered yet — discovery runs after connection." else "Not connected — no live PID health available.",
                    12f, p.textSecondary,
                ))
            } else {
                for (item in visible) {
                    val row = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(activity.dpInt(10), activity.dpInt(6), activity.dpInt(10), activity.dpInt(6))
                        background = Ui.glass(activity, p, 10f)
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            topMargin = activity.dpInt(4)
                        }
                    }
                    row.addView(Ui.text(activity, p, "●", 11f, if (item.working) p.ok else if (item.supported) p.sapphireBright else p.textMuted, bold = true).apply {
                        layoutParams = LinearLayout.LayoutParams(activity.dpInt(16), ViewGroup.LayoutParams.WRAP_CONTENT)
                    })
                    row.addView(Ui.text(activity, p, item.name, 11.5f, if (item.supported) p.textPrimary else p.textSecondary).apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                    row.addView(Ui.text(
                        activity, p,
                        item.latestValue.takeIf { it.isNotBlank() && item.working } ?: item.status.lowercase(Locale.US).replace('_', ' '),
                        11f, if (item.working) p.ok else p.textMuted, bold = item.working,
                    ).apply { fontFeatureSettings = "tnum" })
                    c.addView(row)
                }
                val hidden = report.checklist.size - visible.size
                if (hidden > 0) {
                    c.addView(Ui.body(activity, p, "$hidden unsupported / not-tested PID(s) omitted from this sheet.", 10.5f, p.textMuted))
                }
            }
        }
    }

    private fun onScanClicked() {
        val activity = activity ?: return
        val host = DialogHost(activity)
        if (sessionState !is SessionState.Monitoring) {
            host.message(palette, "Not connected", "Connect an ELM327 adapter with the ignition on before scanning.", listOf(DialogAction("Close", true)))
            return
        }
        if (settings.demoMode) {
            host.message(palette, "Demo Mode", "DEMO MODE is active. Turn it off to scan a real vehicle.", listOf(DialogAction("Close", true)))
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val outcome = withContext(Dispatchers.IO) { graph.coordinator.scanDtc() }
            when (outcome) {
                is DiagnosticOutcome.Success -> host.message(palette, "DTC scan complete", outcome.message, listOf(DialogAction("Close", true)))
                is DiagnosticOutcome.Failure -> host.message(palette, "Scan not completed", outcome.message, listOf(DialogAction("Close", true)))
            }
        }
    }

    private fun onClearClicked() {
        val activity = activity ?: return
        val host = DialogHost(activity)
        if (sessionState !is SessionState.Monitoring) {
            host.message(palette, "Not connected", "Mode 04 clearing needs a live connection to the ECU.", listOf(DialogAction("Close", true)))
            return
        }
        if (settings.demoMode) {
            host.message(palette, "Demo Mode", "DEMO MODE is active. Turn it off to clear real trouble codes.", listOf(DialogAction("Close", true)))
            return
        }
        val lock = fuelUi.driveLock
        if (lock.locked) {
            host.message(palette, "DTC clearing locked", "Trouble codes can only be cleared while safely parked with a fresh 0–5 km/h speed reading.\n\n${lock.reason}", listOf(DialogAction("Close", true)))
            return
        }
        val warning = "This sends a manual Mode 04 clear request to the ECU. It is never automatic.\n\n" +
            "• Stored and pending trouble codes, freeze-frame data and emission readiness monitors will be erased.\n" +
            "• Permanent codes may remain until the ECU re-tests them.\n" +
            "• Do not clear codes to hide a fault before an inspection or repair.\n" +
            "• Only continue if the vehicle is safely parked (${lock.reason})."
        host.show(
            palette, "Clear trouble codes?", actions = listOf(
                DialogAction("Cancel"),
                DialogAction("Clear codes (Mode 04)", primary = true) {
                    viewLifecycleOwner.lifecycleScope.launch {
                        val outcome = withContext(Dispatchers.IO) { graph.coordinator.clearDtc() }
                        when (outcome) {
                            is DiagnosticOutcome.Success -> host.message(palette, "Mode 04 clear", outcome.message, listOf(DialogAction("Close", true)))
                            is DiagnosticOutcome.Failure -> host.message(palette, "Clear not completed", outcome.message, listOf(DialogAction("Close", true)))
                        }
                    }
                },
            ),
        ) { c -> c.addView(Ui.body(activity, palette, warning, 13f, palette.textSecondary)) }
    }

    override fun onDestroyView() {
        _binding = null
        renderedKey = null
        super.onDestroyView()
    }
}
