package com.volt.autoscan.ui

import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.volt.autoscan.AppSettings
import com.volt.autoscan.VehicleFuelKind
import com.volt.autoscan.VoltApp
import com.volt.autoscan.data.AlertEventEntity
import com.volt.autoscan.data.DtcScanWithRecords
import com.volt.autoscan.data.HealthSnapshotEntity
import com.volt.autoscan.data.MaintenanceItemEntity
import com.volt.autoscan.data.RefuelEntity
import com.volt.autoscan.data.TripEntity
import com.volt.autoscan.data.VehicleEntity
import com.volt.autoscan.databinding.FragmentInsightsBinding
import com.volt.autoscan.insights.InsightsAggregator
import com.volt.autoscan.obd.Measurement
import com.volt.autoscan.obd.SessionState
import com.volt.autoscan.telemetry.DemoTelemetry
import com.volt.autoscan.telemetry.TelemetryMapper
import com.volt.autoscan.theme.VoltPalette
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * INSIGHTS destination: a responsive Royal Obsidian live-meter grid plus read-only local
 * aggregates over the active vehicle's persisted rows. HIGH/WARM badges are only produced from
 * vehicle-verified limits or documented charging defaults; unverified limits show N/A rather
 * than guessing a redline or overheating threshold.
 */
class InsightsFragment : Fragment() {
    private var _binding: FragmentInsightsBinding? = null
    private val binding get() = _binding!!
    private val graph: com.volt.autoscan.AppGraph get() = (requireActivity().application as VoltApp).graph

    private var palette: VoltPalette = VoltPalette.Night
    private var settings: AppSettings = AppSettings()
    private var trips: List<TripEntity> = emptyList()
    private var refuels: List<RefuelEntity> = emptyList()
    private var scans: List<DtcScanWithRecords> = emptyList()
    private var snapshots: List<HealthSnapshotEntity> = emptyList()
    private var maintenance: List<MaintenanceItemEntity> = emptyList()
    private var alerts: List<AlertEventEntity> = emptyList()
    private var vehicles: List<VehicleEntity> = emptyList()
    private var activeVehicleId: Long = 0L
    private var measurements: Map<Int, Measurement> = emptyMap()
    private var sessionState: SessionState = SessionState.Disconnected
    private var lastSummaryKey: String? = null
    private var metersBuilt = false

    private data class MeterSlot(
        val card: LinearLayout,
        val icon: RoyalIconView,
        val label: TextView,
        val badge: TextView,
        val value: TextView,
        val unit: TextView,
        val gauge: MiniTelemetryGaugeView? = null,
        val trimGauge: CenterZeroTrimGaugeView? = null,
    )

    private val meterSlots = LinkedHashMap<String, MeterSlot>()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentInsightsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { graph.themeController.palette.collect { p -> palette = p; render(force = true) } }
                launch { graph.settingsStore.settings.collect { s -> settings = s; render(force = true) } }
                launch { graph.repository.trips.collect { v -> trips = v; render() } }
                launch { graph.repository.refuels.collect { v -> refuels = v; render() } }
                launch { graph.repository.dtcScans.collect { v -> scans = v; render() } }
                launch { graph.repository.healthSnapshots.collect { v -> snapshots = v; render() } }
                launch { graph.repository.maintenanceItems.collect { v -> maintenance = v; render() } }
                launch { graph.repository.alertEvents.collect { v -> alerts = v; render() } }
                launch { graph.repository.vehicles.collect { v -> vehicles = v; render() } }
                launch { graph.repository.activeVehicleId.collect { id -> activeVehicleId = id; updateMeters() } }
                launch { graph.sessionManager.measurements.collect { m -> measurements = m; updateMeters() } }
                launch { graph.sessionManager.state.collect { s -> sessionState = s; updateMeters() } }
            }
        }
    }

    private fun fmt(value: Double?, decimals: Int, suffix: String = ""): String =
        if (value == null || !value.isFinite()) "--" else String.format(Locale.US, "%.${decimals}f%s", value, suffix)

    private fun columns(): Int {
        val cfg = resources.configuration
        return if (cfg.screenWidthDp >= 600 || cfg.orientation == Configuration.ORIENTATION_LANDSCAPE) 3 else 2
    }

    private fun render(force: Boolean = false) {
        if (_binding == null) return
        val p = palette
        val ctx = requireContext()
        binding.insightsRoot.setBackgroundColor(p.background)
        binding.insightsTitle.setTextColor(p.accent)
        binding.insightsSubtitle.setTextColor(p.textSecondary)

        val now = System.currentTimeMillis()
        val summary = InsightsAggregator.summarize(trips, refuels, scans, snapshots, maintenance, alerts, now)
        val key = buildString {
            append(p.name).append('|').append(settings.currencySymbol).append('|')
            append(summary.hashCode()).append('|').append(resources.configuration.orientation).append('|')
            append(resources.configuration.screenWidthDp).append('|').append(trips.size).append('|')
            append(refuels.size).append('|').append(scans.size).append('|').append(snapshots.size)
            append('|').append(maintenance.size).append('|').append(alerts.size)
        }
        if (!force && key == lastSummaryKey) return
        lastSummaryKey = key
        val scrollY = binding.insightsScroll.scrollY
        binding.insightsContent.removeAllViews()
        meterSlots.clear()
        metersBuilt = false

        // ---- Live multi-meter grid ---------------------------------------------------------
        val meterCard = Ui.card(ctx, p)
        val heading = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val headingIcon = RoyalIconView(ctx).apply {
            setIcon(RoyalIconKind.GAUGE, p.sapphireBright, p.accent)
        }
        heading.addView(headingIcon, LinearLayout.LayoutParams(ctx.dpInt(18), ctx.dpInt(18)).apply { marginEnd = ctx.dpInt(6) })
        heading.addView(Ui.text(ctx, p, "LIVE METERS", 11f, p.accent, bold = true).apply {
            letterSpacing = 0.1f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val demoTag = Ui.text(ctx, p, if (settings.demoMode) "DEMO · SIMULATED" else "LOCAL", 9f, if (settings.demoMode) p.warning else p.textMuted, bold = true)
        heading.addView(demoTag)
        meterCard.addView(heading)
        meterCard.addView(Ui.body(ctx, p, "HIGH/WARM badges require verified vehicle limits or documented charging defaults; unverified limits show N/A instead of guessing.", 10.5f, p.textMuted))

        val cols = columns()
        val specs = listOf(
            MeterSpec("rpm", "Engine RPM", "rpm", RoyalIconKind.RPM, p.accent, 0.0, 8000.0, 0, true),
            MeterSpec("coolant", "Coolant Temp", "°C", RoyalIconKind.COOLANT, p.sapphireBright, -40.0, 130.0, 0, false),
            MeterSpec("load", "Engine Load", "%", RoyalIconKind.GAUGE, p.accent, 0.0, 100.0, 0, false),
            MeterSpec("voltage", "Battery Voltage", "V", RoyalIconKind.BOLT, p.sapphireBright, 8.0, 16.0, 1, false),
            MeterSpec("stft", "Short Fuel Trim", "%", RoyalIconKind.DROP, p.sapphireBright, -25.0, 25.0, 1, false),
            MeterSpec("ltft", "Long Fuel Trim", "%", RoyalIconKind.DROP, p.accent, -25.0, 25.0, 1, false),
        )
        val grid = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        meterCard.addView(grid, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = ctx.dpInt(4)
        })
        for (rowSpecs in specs.chunked(cols)) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                isBaselineAligned = false
            }
            grid.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ctx.dpInt(6)
            })
            for ((i, spec) in rowSpecs.withIndex()) {
                val cell = buildMeterCell(ctx, p, spec)
                row.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (rowSpecs.size < cols) {
                        if (i == 0) marginEnd = ctx.dpInt(6)
                    } else {
                        if (i > 0) marginStart = ctx.dpInt(4)
                        if (i < rowSpecs.lastIndex) marginEnd = ctx.dpInt(4)
                    }
                })
            }
            if (rowSpecs.size < cols) {
                for (i in rowSpecs.size until cols) {
                    row.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f).apply {
                        if (i > rowSpecs.size) marginStart = ctx.dpInt(8)
                        marginEnd = if (i == cols - 1) 0 else ctx.dpInt(8)
                    })
                }
            }
        }
        binding.insightsContent.addView(meterCard)
        metersBuilt = true
        updateMeters()

        if (trips.isEmpty() && refuels.isEmpty() && scans.isEmpty() && snapshots.isEmpty() && maintenance.isEmpty()) {
            binding.insightsContent.addView(
                Ui.body(
                    ctx, p,
                    "No persisted data yet for this vehicle. Insights appear after trips finish, refuels/checks are logged or scans are saved. Values stay \"--\" until real local rows exist.",
                    12f, p.textSecondary,
                )
            )
        }

        val currency = settings.currencySymbol

        // Trips & economy card.
        val tripsCard = Ui.card(ctx, p)
        tripsCard.addView(Ui.text(ctx, p, "TRIPS & ECONOMY", 11f, p.accent, bold = true).apply { letterSpacing = 0.1f })
        tripsCard.addView(metric(ctx, p, "Counted trips", summary.trips.tripsCounted.toString(), p.textPrimary))
        tripsCard.addView(metric(ctx, p, "Distance", fmt(summary.trips.totalDistanceKm, 2, " km"), p.textPrimary))
        tripsCard.addView(metric(ctx, p, "Fuel used", fmt(summary.trips.totalFuelL, 2, " L"), p.textPrimary))
        tripsCard.addView(metric(ctx, p, "Fuel cost", if (summary.trips.totalCost > 0.0) String.format(Locale.US, "%s%.2f", currency, summary.trips.totalCost) else "--", p.textPrimary))
        tripsCard.addView(metric(ctx, p, "Average economy (distance-weighted)", fmt(summary.trips.averageKmPerL, 1, " km/L"), p.accent))
        tripsCard.addView(metric(ctx, p, "Best / worst trip", "${fmt(summary.trips.bestTripKmPerL, 1)} / ${fmt(summary.trips.worstTripKmPerL, 1)} km/L", p.textSecondary))
        binding.insightsContent.addView(tripsCard)

        // Refuels card.
        val refuelCard = Ui.card(ctx, p)
        refuelCard.addView(Ui.text(ctx, p, "REFUELS", 11f, p.accent, bold = true).apply { letterSpacing = 0.1f })
        refuelCard.addView(metric(ctx, p, "Entries", summary.refuels.count.toString(), p.textPrimary))
        refuelCard.addView(metric(ctx, p, "Litres logged", fmt(summary.refuels.totalLitres, 2, " L"), p.textPrimary))
        refuelCard.addView(metric(ctx, p, "Cost logged", if (summary.refuels.totalCost > 0.0) String.format(Locale.US, "%s%.2f", currency, summary.refuels.totalCost) else "--", p.textPrimary))
        refuelCard.addView(metric(ctx, p, "Average price", if (summary.refuels.averagePricePerLitre != null) String.format(Locale.US, "%s%.2f/L", currency, summary.refuels.averagePricePerLitre) else "--", p.textSecondary))
        binding.insightsContent.addView(refuelCard)

        // Diagnostics card.
        val diagCard = Ui.card(ctx, p)
        diagCard.addView(Ui.text(ctx, p, "DIAGNOSTICS", 11f, p.accent, bold = true).apply { letterSpacing = 0.1f })
        diagCard.addView(metric(ctx, p, "Saved scans", summary.diagnostics.scanCount.toString(), p.textPrimary))
        diagCard.addView(metric(ctx, p, "Latest scan (S/P/PERM)", "${summary.diagnostics.latestStored} / ${summary.diagnostics.latestPending} / ${summary.diagnostics.latestPermanent}", p.textPrimary))
        diagCard.addView(metric(ctx, p, "All-time codes seen (S/P/PERM)", "${summary.diagnostics.storedCodes} / ${summary.diagnostics.pendingCodes} / ${summary.diagnostics.permanentCodes}", p.textSecondary))
        if (summary.diagnostics.latestScanAtMs != null) {
            val whenText = "${Ui.formatDate(summary.diagnostics.latestScanAtMs)} ${Ui.formatTimeOnly(summary.diagnostics.latestScanAtMs)}" +
                if (summary.diagnostics.latestClearEvent) " · includes clear event" else ""
            diagCard.addView(Ui.body(ctx, p, "Latest scan: $whenText", 11f, p.textSecondary))
        } else {
            diagCard.addView(Ui.body(ctx, p, "No DTC scan has been saved for this vehicle yet.", 11f, p.textSecondary))
        }
        binding.insightsContent.addView(diagCard)

        // Health card.
        val healthCard = Ui.card(ctx, p)
        healthCard.addView(Ui.text(ctx, p, "HEALTH SNAPSHOTS", 11f, p.accent, bold = true).apply { letterSpacing = 0.1f })
        healthCard.addView(metric(ctx, p, "Latest score", summary.health.latestScore?.let { "$it / 100" } ?: "--", p.textPrimary))
        healthCard.addView(metric(ctx, p, "Snapshots saved", summary.health.snapshotCount.toString(), p.textPrimary))
        healthCard.addView(metric(ctx, p, "Lowest / highest", "${summary.health.lowestScore ?: "--"} / ${summary.health.highestScore ?: "--"}", p.textSecondary))
        if (summary.health.latestSummary.isNotBlank()) {
            healthCard.addView(Ui.body(ctx, p, summary.health.latestSummary, 12f, p.textSecondary))
        }
        binding.insightsContent.addView(healthCard)

        // Maintenance & alerts card.
        val careCard = Ui.card(ctx, p)
        careCard.addView(Ui.text(ctx, p, "MAINTENANCE & ALERTS", 11f, p.accent, bold = true).apply { letterSpacing = 0.1f })
        careCard.addView(metric(ctx, p, "Maintenance open / done", "${summary.maintenance.open} / ${summary.maintenance.completed}", p.textPrimary))
        careCard.addView(metric(ctx, p, "Overdue open reminders", summary.maintenance.overdueOpen.toString(), if (summary.maintenance.overdueOpen > 0) p.warning else p.textSecondary))
        careCard.addView(metric(ctx, p, "Alert events recorded", summary.alerts.recorded.toString(), p.textPrimary))
        careCard.addView(metric(ctx, p, "Unacknowledged alerts", summary.alerts.unacknowledged.toString(), if (summary.alerts.unacknowledged > 0) p.warning else p.textSecondary))
        binding.insightsContent.addView(careCard)

        binding.insightsContent.addView(
            Ui.body(
                ctx, p,
                "All figures are derived on-device from the active vehicle's stored rows. Demo Mode values are never persisted and never included. Missing readings show \"--\" rather than an estimate.",
                11f, p.textSecondary,
            ).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = ctx.dpInt(10)
                }
            }
        )
        binding.insightsScroll.post { binding.insightsScroll.scrollTo(0, scrollY) }
    }

    private data class MeterSpec(
        val key: String,
        val label: String,
        val unit: String,
        val icon: RoyalIconKind,
        val tint: Int,
        val min: Double,
        val max: Double,
        val decimals: Int,
        val arc: Boolean,
    )

    private fun buildMeterCell(ctx: Context, p: VoltPalette, spec: MeterSpec): View {
        if (spec.key == "stft" || spec.key == "ltft") {
            val trim = CenterZeroTrimGaugeView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ctx.dpInt(104))
                minimumHeight = ctx.dpInt(104)
            }
            meterSlots[spec.key] = MeterSlot(
                card = LinearLayout(ctx), icon = RoyalIconView(ctx), label = TextView(ctx), badge = TextView(ctx),
                value = TextView(ctx), unit = TextView(ctx), trimGauge = trim,
            )
            return trim
        }
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.glass(ctx, p, 12f)
            setPadding(ctx.dpInt(8), ctx.dpInt(7), ctx.dpInt(8), ctx.dpInt(6))
            minimumHeight = ctx.dpInt(104)
        }
        val head = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val icon = RoyalIconView(ctx).apply { setIcon(spec.icon, spec.tint, p.accent) }
        head.addView(icon, LinearLayout.LayoutParams(ctx.dpInt(15), ctx.dpInt(15)).apply { marginEnd = ctx.dpInt(5) })
        val label = TextView(ctx).apply {
            text = spec.label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            setTextColor(p.textSecondary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        head.addView(label)
        val badge = TextView(ctx).apply {
            text = "N/A"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 8f)
            setTextColor(p.textMuted)
            gravity = Gravity.END
        }
        head.addView(badge)
        card.addView(head)
        val gauge = MiniTelemetryGaugeView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ctx.dpInt(74))
            minimumHeight = ctx.dpInt(74)
        }
        card.addView(gauge)
        val value = TextView(ctx).apply { visibility = View.GONE }
        val unit = TextView(ctx).apply { visibility = View.GONE }
        meterSlots[spec.key] = MeterSlot(card, icon, label, badge, value, unit, gauge = gauge)
        return card
    }

    private fun updateMeters() {
        if (!metersBuilt || _binding == null) return
        val ctx = requireContext()
        val p = palette
        val now = System.currentTimeMillis()
        val demo = settings.demoMode
        val live = demo || sessionState is SessionState.Monitoring
        val raw = if (demo) DemoTelemetry.measurements(now) else measurements
        val usable = TelemetryMapper.usable(raw, now)
        val activeVehicle = vehicles.firstOrNull { it.id == activeVehicleId }
        val verifiedRedline = activeVehicle?.verifiedRedlineRpm ?: settings.verifiedRedlineRpm
        val verifiedWarn = activeVehicle?.verifiedCoolantWarnC ?: settings.verifiedCoolantWarnC
        val verifiedCrit = activeVehicle?.verifiedCoolantCriticalC ?: settings.verifiedCoolantCriticalC
        val speed = if (demo) 42.0 else usable.value(TelemetryMapper.PID_SPEED)

        fun value(pid: Int): Double? = if (live) usable.value(pid) else null

        // RPM
        meterSlots["rpm"]?.let { slot ->
            val v = value(TelemetryMapper.PID_RPM)
            val status = when {
                v == null -> "N/A"
                speed != null && speed <= 2.0 && v < 1200.0 -> "IDLE"
                verifiedRedline != null && v > verifiedRedline -> "HIGH"
                verifiedRedline != null -> "OPTIMAL"
                else -> "N/A"
            }
            bindMeter(slot, "Engine RPM", "rpm", v, status, p, 0.0, 8000.0, 0, arc = true, offline = !live)
        }
        // Coolant
        meterSlots["coolant"]?.let { slot ->
            val v = value(TelemetryMapper.PID_COOLANT)
            val status = when {
                v == null -> "N/A"
                verifiedCrit != null && v >= verifiedCrit -> "HIGH"
                verifiedWarn != null && v >= verifiedWarn -> "WARM"
                verifiedWarn != null || verifiedCrit != null -> "OPTIMAL"
                else -> "N/A"
            }
            bindMeter(slot, "Coolant Temp", "°C", v, status, p, -40.0, 130.0, 0, arc = false, offline = !live)
        }
        // Engine load
        meterSlots["load"]?.let { slot ->
            val v = value(TelemetryMapper.PID_LOAD)
            bindMeter(slot, "Engine Load", "%", v, if (v == null) "N/A" else "OPTIMAL", p, 0.0, 100.0, 0, arc = false, offline = !live)
        }
        // Voltage
        meterSlots["voltage"]?.let { slot ->
            val v = value(TelemetryMapper.PID_VOLTAGE)
            val status = when {
                v == null -> "N/A"
                v < settings.voltageLowV || v > settings.voltageHighV -> "HIGH"
                v < settings.voltageLowV + 0.4 -> "WARM"
                else -> "OPTIMAL"
            }
            bindMeter(slot, "Battery Voltage", "V", v, status, p, 8.0, 16.0, 1, arc = false, offline = !live)
        }
        // Fuel trims — centred zero, no invented thresholds.
        meterSlots["stft"]?.trimGauge?.render("Short Fuel Trim", value(TelemetryMapper.PID_STFT), p)
        meterSlots["ltft"]?.trimGauge?.render("Long Fuel Trim", value(TelemetryMapper.PID_LTFT), p)

        // Keep header status tag in sync with demo/live state on next rebuild only.
        if (!live && !demo) {
            // nothing else to do; badges already N/A
        }
    }

    private fun bindMeter(
        slot: MeterSlot,
        title: String,
        unit: String,
        v: Double?,
        status: String,
        p: VoltPalette,
        min: Double,
        max: Double,
        decimals: Int,
        arc: Boolean,
        offline: Boolean,
    ) {
        val valid = v != null && v.isFinite() && !offline
        slot.badge.text = if (valid) status else "N/A"
        slot.badge.setTextColor(
            when (slot.badge.text.toString()) {
                "OPTIMAL" -> p.ok
                "WARM", "IDLE" -> p.warning
                "HIGH" -> p.critical
                else -> p.textMuted
            }
        )
        slot.label.setTextColor(p.textSecondary)
        slot.gauge?.render(
            title = title,
            value = if (offline) null else v,
            unit = unit,
            palette = p,
            min = min,
            max = max,
            decimals = decimals,
            offline = offline,
            statusOverride = if (valid) status else "N/A",
            mode = if (arc) MiniTelemetryGaugeView.GaugeMode.ARC else MiniTelemetryGaugeView.GaugeMode.LINEAR,
            showHeader = false,
            showCard = false,
        )
    }

    private fun metric(ctx: Context, p: VoltPalette, label: String, value: String, valueColor: Int): LinearLayout {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ctx.dpInt(6)
            }
        }
        row.addView(Ui.text(ctx, p, label, 12f, p.textSecondary).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(Ui.text(ctx, p, value, 14f, valueColor, bold = true).apply {
            fontFeatureSettings = "tnum"
            gravity = Gravity.END
        })
        return row
    }

    override fun onDestroyView() {
        _binding = null
        lastSummaryKey = null
        meterSlots.clear()
        metersBuilt = false
        super.onDestroyView()
    }
}
