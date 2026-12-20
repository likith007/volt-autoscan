package com.volt.autoscan.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.volt.autoscan.AppSettings
import com.volt.autoscan.VoltApp
import com.volt.autoscan.data.AlertEventEntity
import com.volt.autoscan.data.DtcScanWithRecords
import com.volt.autoscan.data.HealthSnapshotEntity
import com.volt.autoscan.data.MaintenanceItemEntity
import com.volt.autoscan.data.RefuelEntity
import com.volt.autoscan.data.TripEntity
import com.volt.autoscan.databinding.FragmentInsightsBinding
import com.volt.autoscan.insights.InsightsAggregator
import com.volt.autoscan.insights.InsightsSummary
import com.volt.autoscan.theme.VoltPalette
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * INSIGHTS destination: read-only, local aggregates over the active vehicle's persisted rows.
 * Nothing is fabricated: empty/unavailable values render as "--" with an explanatory line.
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
    private var lastSummaryKey: String? = null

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
            }
        }
    }

    private fun fmt(value: Double?, decimals: Int, suffix: String = ""): String =
        if (value == null || !value.isFinite()) "--" else String.format(Locale.US, "%.${decimals}f%s", value, suffix)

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
            append(p.name); append('|'); append(settings.currencySymbol); append('|')
            append(summary.hashCode()); append('|'); append(trips.size); append('|'); append(refuels.size)
            append('|'); append(scans.size); append('|'); append(snapshots.size); append('|'); append(maintenance.size)
        }
        if (!force && key == lastSummaryKey) return
        lastSummaryKey = key
        val scrollY = binding.insightsScroll.scrollY
        binding.insightsContent.removeAllViews()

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
        val tripsCard = Ui.card(ctx, p).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ctx.dpInt(8)
            }
        }
        tripsCard.addView(Ui.text(ctx, p, "TRIPS & ECONOMY", 11f, p.accent, bold = true).apply { letterSpacing = 0.1f })
        tripsCard.addView(metric(ctx, p, "Counted trips", summary.trips.tripsCounted.toString(), p.textPrimary))
        tripsCard.addView(metric(ctx, p, "Distance", fmt(summary.trips.totalDistanceKm, 2, " km"), p.textPrimary))
        tripsCard.addView(metric(ctx, p, "Fuel used", fmt(summary.trips.totalFuelL, 2, " L"), p.textPrimary))
        tripsCard.addView(metric(ctx, p, "Fuel cost", if (summary.trips.totalCost > 0.0) String.format(Locale.US, "%s%.2f", currency, summary.trips.totalCost) else "--", p.textPrimary))
        tripsCard.addView(metric(ctx, p, "Average economy (distance-weighted)", fmt(summary.trips.averageKmPerL, 1, " km/L"), p.accent))
        tripsCard.addView(metric(ctx, p, "Best / worst trip", "${fmt(summary.trips.bestTripKmPerL, 1)} / ${fmt(summary.trips.worstTripKmPerL, 1)} km/L", p.textSecondary))
        binding.insightsContent.addView(tripsCard)

        // Refuels card.
        val refuelCard = card(ctx, p)
        refuelCard.addView(Ui.text(ctx, p, "REFUELS", 11f, p.accent, bold = true).apply { letterSpacing = 0.1f })
        refuelCard.addView(metric(ctx, p, "Entries", summary.refuels.count.toString(), p.textPrimary))
        refuelCard.addView(metric(ctx, p, "Litres logged", fmt(summary.refuels.totalLitres, 2, " L"), p.textPrimary))
        refuelCard.addView(metric(ctx, p, "Cost logged", if (summary.refuels.totalCost > 0.0) String.format(Locale.US, "%s%.2f", currency, summary.refuels.totalCost) else "--", p.textPrimary))
        refuelCard.addView(metric(ctx, p, "Average price", if (summary.refuels.averagePricePerLitre != null) String.format(Locale.US, "%s%.2f/L", currency, summary.refuels.averagePricePerLitre) else "--", p.textSecondary))
        binding.insightsContent.addView(refuelCard)

        // Diagnostics card.
        val diagCard = card(ctx, p)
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
        val healthCard = card(ctx, p)
        healthCard.addView(Ui.text(ctx, p, "HEALTH SNAPSHOTS", 11f, p.accent, bold = true).apply { letterSpacing = 0.1f })
        healthCard.addView(metric(ctx, p, "Latest score", summary.health.latestScore?.let { "$it / 100" } ?: "--", p.textPrimary))
        healthCard.addView(metric(ctx, p, "Snapshots saved", summary.health.snapshotCount.toString(), p.textPrimary))
        healthCard.addView(metric(ctx, p, "Lowest / highest", "${summary.health.lowestScore ?: "--"} / ${summary.health.highestScore ?: "--"}", p.textSecondary))
        if (summary.health.latestSummary.isNotBlank()) {
            healthCard.addView(Ui.body(ctx, p, summary.health.latestSummary, 12f, p.textSecondary))
        }
        binding.insightsContent.addView(healthCard)

        // Maintenance & alerts card.
        val careCard = card(ctx, p)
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

    private fun card(ctx: android.content.Context, p: VoltPalette): LinearLayout =
        Ui.card(ctx, p).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ctx.dpInt(8)
            }
        }

    private fun metric(ctx: android.content.Context, p: VoltPalette, label: String, value: String, valueColor: Int): LinearLayout {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ctx.dpInt(6)
            }
        }
        row.addView(Ui.text(ctx, p, label, 12f, p.textSecondary).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(Ui.text(ctx, p, value, 14f, valueColor, bold = true).apply {
            fontFeatureSettings = "tnum"
            gravity = android.view.Gravity.END
        })
        return row
    }

    override fun onDestroyView() {
        _binding = null
        lastSummaryKey = null
        super.onDestroyView()
    }
}
