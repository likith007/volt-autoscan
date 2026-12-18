package com.volt.autoscan.ui

import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.volt.autoscan.AppGraph
import com.volt.autoscan.AppSettings
import com.volt.autoscan.MainActivity
import com.volt.autoscan.VoltApp
import com.volt.autoscan.data.AlertEventEntity
import com.volt.autoscan.data.DtcScanWithRecords
import com.volt.autoscan.data.HealthSnapshotEntity
import com.volt.autoscan.data.MaintenanceItemEntity
import com.volt.autoscan.data.RefuelEntity
import com.volt.autoscan.data.TripEntity
import com.volt.autoscan.databinding.FragmentHistoryBinding
import com.volt.autoscan.databinding.ItemHistoryRowBinding
import com.volt.autoscan.fuel.TripState
import com.volt.autoscan.telemetry.DisplayFormat
import com.volt.autoscan.telemetry.FuelUiState
import com.volt.autoscan.telemetry.TelemetryMapper
import com.volt.autoscan.theme.VoltPalette
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.util.Locale

data class HistoryRow(
    val title: String,
    val badge: String = "",
    val badgeColorKey: Int = 0, // 0 neutral, 1 accent, 2 ok, 3 warning, 4 critical
    val subtitle: String = "",
    val body: String = "",
    val actions: List<Pair<String, () -> Unit>> = emptyList(),
)

/** HISTORY: Trips, Refuels, DTC, Health, Maintenance and Data (exports/backup/update). */
class HistoryFragment : Fragment() {
    private var _binding: FragmentHistoryBinding? = null
    private val binding get() = _binding!!
    private val graph: AppGraph get() = (requireActivity().application as VoltApp).graph

    private enum class Tab(val label: String) {
        TRIPS("Trips"), REFUELS("Refuels"), DTC("DTC"), HEALTH("Health"), MAINTENANCE("Maintenance"), DATA("Data")
    }

    private var palette: VoltPalette = VoltPalette.Night
    private var settings: AppSettings = AppSettings()
    private var fuelUi: FuelUiState = FuelUiState()
    private var trips: List<TripEntity> = emptyList()
    private var refuels: List<RefuelEntity> = emptyList()
    private var scans: List<DtcScanWithRecords> = emptyList()
    private var healthSnapshots: List<HealthSnapshotEntity> = emptyList()
    private var maintenance: List<MaintenanceItemEntity> = emptyList()
    private var alerts: List<AlertEventEntity> = emptyList()
    private var activeTrip: TripState? = null

    private var tab: Tab = Tab.TRIPS
    private var tabsPalette: VoltPalette? = null
    private var tabsSelected: Tab? = null
    private var dataPanelPalette: VoltPalette? = null
    private var dataCountsView: TextView? = null
    private lateinit var adapter: HistoryAdapter
    private var lastActiveBucket = -1L

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentHistoryBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        adapter = HistoryAdapter { palette }
        binding.historyList.layoutManager = LinearLayoutManager(requireContext())
        binding.historyList.adapter = adapter
        binding.resetTotalsButton.setOnClickListener { onResetTotals() }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { graph.themeController.palette.collect { p -> palette = p; renderAll() } }
                launch { graph.settingsStore.settings.collect { s -> settings = s; renderContent() } }
                launch {
                    graph.coordinator.fuelUi.collect { s ->
                        val lockChanged = fuelUi.driveLock != s.driveLock
                        fuelUi = s
                        // Re-render only when lock state/reason changes so maintenance rows update
                        // without rebuilding the list on every fuel tick.
                        if (lockChanged) renderContent()
                    }
                }
                launch { graph.repository.trips.collect { v -> trips = v; renderContent() } }
                launch { graph.repository.refuels.collect { v -> refuels = v; renderContent() } }
                launch { graph.repository.dtcScans.collect { v -> scans = v; renderContent() } }
                launch { graph.repository.healthSnapshots.collect { v -> healthSnapshots = v; renderContent() } }
                launch { graph.repository.maintenanceItems.collect { v -> maintenance = v; renderContent() } }
                launch { graph.repository.alertEvents.collect { v -> alerts = v; renderContent() } }
                launch {
                    graph.coordinator.activeTrip.collect { t ->
                        activeTrip = t
                        val bucket = (t?.updatedAtMs ?: -1L) / 1000L
                        if (bucket != lastActiveBucket) {
                            lastActiveBucket = bucket
                            renderContent()
                        }
                    }
                }
            }
        }
    }

    private fun renderAll() {
        if (_binding == null) return
        renderTabs()
        renderContent()
    }

    private fun renderTabs() {
        val p = palette
        binding.historyRoot.setBackgroundColor(p.background)
        binding.historyTitle.setTextColor(p.accent)
        binding.historySubtitle.setTextColor(p.textSecondary)
        binding.historySubtitle.text = "Local history of trips, refuels, diagnostics, health snapshots and maintenance"
        if (tabsPalette == p && tabsSelected == tab && binding.historyTabs.childCount == Tab.entries.size) return
        tabsPalette = p
        tabsSelected = tab
        binding.historyTabs.removeAllViews()
        val ctx = requireContext()
        for (t in Tab.entries) {
            val selected = t == tab
            val tv = TextView(ctx).apply {
                text = t.label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                setTextColor(if (selected) p.accent else p.textSecondary)
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                isSelected = selected
                minimumHeight = ctx.dpInt(48)
                setPadding(ctx.dpInt(14), ctx.dpInt(8), ctx.dpInt(14), ctx.dpInt(8))
                background = Ui.ripple(
                    Ui.rounded(
                        if (selected) p.accentSoft else p.surface,
                        ctx.dp(999f),
                        if (selected) p.accent else p.outline,
                        ctx.dpInt(1),
                    ),
                    p.accent,
                    0.18f,
                )
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = ctx.dpInt(6)
                }
                contentDescription = if (selected) "${t.label}, selected" else t.label
                setOnClickListener { selectTab(t) }
            }
            binding.historyTabs.addView(tv)
        }
    }

    private fun selectTab(t: Tab) {
        if (tab == t) return
        tab = t
        renderAll()
    }

    private fun freshLock() = TelemetryMapper.driveLock(
        graph.sessionManager.measurements.value,
        System.currentTimeMillis(),
    )

    /**
     * Re-evaluates the parked lock immediately before a history write; if it changed since the
     * button/dialog opened, the write is refused and the user is told why.
     */
    private fun guardedWrite(actionName: String, write: suspend () -> Unit) {
        viewLifecycleOwner.lifecycleScope.launch {
            val act = activity ?: return@launch
            val lock = freshLock()
            if (lock.locked) {
                DialogHost(act).message(
                    palette, "$actionName locked",
                    "This change needs the vehicle safely parked with a fresh 0–5 km/h speed reading.\n\n${lock.reason}",
                    listOf(DialogAction("Close", true)),
                )
                return@launch
            }
            try {
                write()
            } catch (e: Exception) {
                if (activity != null) {
                    DialogHost(act).message(
                        palette, "$actionName failed",
                        "The change could not be saved: ${e.message ?: "storage error"}",
                        listOf(DialogAction("Close", true)),
                    )
                }
            }
        }
    }

    private fun onResetTotals() {
        val activity = activity ?: return
        val host = DialogHost(activity)
        val lock = freshLock()
        if (lock.locked) {
            host.message(palette, "Reset Totals locked", "Totals can only be reset while safely parked with a fresh 0–5 km/h speed reading.\n\n${lock.reason}", listOf(DialogAction("Close")))
            return
        }
        val note = "Totals currently sum ${trips.count { it.includedInTotals }} included trip(s).\n\nReset Totals deliberately:\n" +
            "• keeps every trip row in History (and in exports/backups),\n" +
            "• marks existing trips as excluded from future totals,\n" +
            "• starts totals fresh with trips completed from now on,\n" +
            "• does not delete refuels, scans, health snapshots, maintenance or alert events.\n\nThis cannot be undone."
        host.show(palette, "Reset totals?", actions = listOf(
            DialogAction("Cancel"),
            DialogAction("Reset totals", primary = true) {
                viewLifecycleOwner.lifecycleScope.launch {
                    val outcome = graph.coordinator.resetTotals()
                    val msg = when (outcome) {
                        is com.volt.autoscan.telemetry.DiagnosticOutcome.Success -> outcome.message
                        is com.volt.autoscan.telemetry.DiagnosticOutcome.Failure -> outcome.message
                    }
                    host.message(palette, "Reset totals", msg, listOf(DialogAction("Close", true)))
                }
            },
        )) { c -> c.addView(Ui.body(activity, palette, note, 13f, palette.textSecondary)) }
    }

    private fun parkedOrExplain(actionName: String): Boolean {
        val activity = activity ?: return false
        val lock = freshLock()
        if (!lock.locked) return true
        DialogHost(activity).message(palette, "$actionName locked", "This change needs the vehicle safely parked with a fresh 0–5 km/h speed reading.\n\n${lock.reason}", listOf(DialogAction("Close")))
        return false
    }

    private fun renderContent() {
        if (_binding == null) return
        val p = palette
        val ctx = requireContext()
        binding.historyTotals.setTextColor(p.textSecondary)
        binding.resetTotalsButton.setTextColor(p.accent)
        binding.historyEmpty.setTextColor(p.textSecondary)

        binding.resetTotalsButton.background = Ui.ripple(
            Ui.rounded(p.accentSoft, ctx.dp(10f), p.accent, ctx.dpInt(1)),
            p.accent,
            0.18f,
        )
        binding.resetTotalsButton.text = "Reset totals"
        val isData = tab == Tab.DATA
        binding.historyList.visibility = if (isData) View.GONE else View.VISIBLE
        binding.historyDataScroll.visibility = if (isData) View.VISIBLE else View.GONE
        binding.historyTotalsRow.visibility = if (isData) View.GONE else View.VISIBLE
        binding.resetTotalsButton.visibility = if (tab == Tab.TRIPS) View.VISIBLE else View.GONE
        binding.resetTotalsButton.isEnabled = tab == Tab.TRIPS && trips.any { it.includedInTotals }
        binding.resetTotalsButton.alpha = if (binding.resetTotalsButton.isEnabled) 1f else 0.4f

        if (isData) {
            binding.historyEmpty.visibility = View.GONE
            if (dataPanelPalette != p) buildDataPanel(p)
            updateDataCounts()
            return
        }

        val included = trips.filter { it.includedInTotals }
        val excluded = trips.size - included.size
        binding.historyTotals.text = buildString {
            append("Totals: ${included.size} trips · ${fmt(included.sumOf { it.distanceKm }, 1)} km · ${fmt(included.sumOf { it.fuelUsedL }, 2)} L")
            val cost = included.sumOf { it.estimatedCost }
            if (cost > 0.0) append(" · ${settings.currencySymbol}${fmt(cost, 2)}")
            val dist = included.sumOf { it.distanceKm }
            val fuel = included.sumOf { it.fuelUsedL }
            if (dist > 0.01 && fuel > 0.001) append(" · ${fmt(dist / fuel, 1)} km/L")
            if (excluded > 0) append(" · $excluded excluded after Reset Totals")
        }

        val rows: List<HistoryRow> = when (tab) {
            Tab.TRIPS -> buildTripRows()
            Tab.REFUELS -> buildRefuelRows()
            Tab.DTC -> buildDtcRows()
            Tab.HEALTH -> buildHealthRows()
            Tab.MAINTENANCE -> buildMaintenanceRows()
            Tab.DATA -> emptyList()
        }
        adapter.submit(rows)
        if (rows.isEmpty()) {
            binding.historyEmpty.visibility = View.VISIBLE
            binding.historyEmpty.text = when (tab) {
                Tab.TRIPS -> "No trips recorded yet. Trips start automatically after the engine runs for ~0.7 s while connected and finish after ~4 s of engine-off, or when a new ignition begins."
                Tab.REFUELS -> "No refuels logged yet. Use QUICK → Refuel while parked. Refuelling is tracked separately from fuel consumed by trips."
                Tab.DTC -> "No diagnostic scans stored yet. Go to ADVANCED → Scan trouble codes while connected."
                Tab.HEALTH -> "No health snapshots saved yet. Snapshots are recorded when an assessment is available and changes (or at most every 60 s)."
                Tab.MAINTENANCE -> "No maintenance items yet. Use ADVANCED → Maintenance log & reminders."
                Tab.DATA -> ""
            }
        } else {
            binding.historyEmpty.visibility = View.GONE
        }
    }

    private fun buildTripRows(): List<HistoryRow> {
        val out = ArrayList<HistoryRow>()
        activeTrip?.let { t ->
            out.add(
                HistoryRow(
                    title = "Current session (in progress)",
                    badge = "LIVE",
                    badgeColorKey = 1,
                    subtitle = "Started ${Ui.formatTime(t.startedAtMs)} · ${DisplayFormat.duration((t.updatedAtMs - t.startedAtMs) / 1000.0)} elapsed",
                    body = buildString {
                        append("Driving ${DisplayFormat.duration(t.drivingSec)} · Idle ${DisplayFormat.duration(t.idleSec)} · Distance ${fmt(t.distanceKm, 2)} km\n")
                        append("Fuel ${fmt(t.fuelUsedL, 3)} L (idle ${fmt(t.idleFuelL, 3)} L) · ${t.estimatedProvenance().name} · interruptions ${t.interruptions}\n")
                        append("Not part of Totals until finished. Temporary disconnections pause integration but never split or discard this session.")
                    },
                )
            )
        }
        for (t in trips) {
            out.add(
                HistoryRow(
                    title = "Trip · ${Ui.formatDate(t.startedAtMs)}",
                    badge = t.fuelProvenance.replace('_', ' ') + if (!t.includedInTotals) " · EXCLUDED" else "",
                    badgeColorKey = provenanceColorKey(t.fuelProvenance),
                    subtitle = "${Ui.formatTimeOnly(t.startedAtMs)} → ${Ui.formatTimeOnly(t.endedAtMs)} (${fmt(t.durationSec / 60.0, 1)} min) · ${fmt(t.distanceKm, 2)} km · ${fmt(t.fuelUsedL, 2)} L",
                    body = buildString {
                        append("Avg speed ${fmt(t.avgSpeedKph, 1)} km/h · Max ${fmt(t.maxSpeedKph, 0)} km/h · Avg ${DisplayFormat.kmPerL(t.avgKmPerL)} km/L\n")
                        append("Driving ${fmt(t.drivingSec / 60.0, 1)} min · Idle ${fmt(t.idleSec / 60.0, 1)} min · Idle fuel ${fmt(t.idleFuelL, 2)} L\n")
                        append("Method ${t.fuelMethod.replace('_', ' ').lowercase()} · ${t.confidence} confidence · valid fuel data ${fmt(t.fuelValidFraction * 100, 0)}%\n")
                        if (t.estimatedCost > 0) append("Estimated fuel cost ${settings.currencySymbol}${fmt(t.estimatedCost, 2)}\n")
                        append("Connection interruptions: ${t.connectionInterruptions} · ${t.dataQualityNote}")
                        if (!t.includedInTotals) append("\nExcluded from Totals by a deliberate Reset Totals; row retained in history and exports.")
                    },
                )
            )
        }
        return out
    }

    private fun buildRefuelRows(): List<HistoryRow> {
        val out = ArrayList<HistoryRow>()
        for (r in refuels) {
            out.add(
                HistoryRow(
                    title = "${fmt(r.litres, 2)} L · ${r.station?.takeIf { it.isNotBlank() } ?: "Refuel"}",
                    badge = if (r.fullTank) "FULL TANK" else "PARTIAL",
                    badgeColorKey = if (r.fullTank) 2 else 0,
                    subtitle = Ui.formatTime(r.timestampMs),
                    body = buildString {
                        append("Price ${settings.currencySymbol}${fmt(r.pricePerLitre, 2)}/L · Total ${settings.currencySymbol}${fmt(r.totalCost, 2)}")
                        if (r.odometerKm != null) append(" · Odometer ${fmt(r.odometerKm, 0)} km")
                        if (!r.notes.isNullOrBlank()) append("\nNote: ${r.notes}")
                        append("\nLogged refuelling is kept separate from fuel consumed and estimated by trips.")
                    },
                    actions = listOf("Delete" to { confirmDeleteRefuel(r) }),
                )
            )
        }
        return out
    }

    private fun confirmDeleteRefuel(r: RefuelEntity) {
        if (!parkedOrExplain("Delete refuel")) return
        val activity = activity ?: return
        val host = DialogHost(activity)
        host.show(palette, "Delete refuel entry?", actions = listOf(
            DialogAction("Cancel"),
            DialogAction("Delete", primary = true) {
                guardedWrite("Delete refuel") { graph.repository.deleteRefuel(r.id) }
            },
        )) { c -> c.addView(Ui.body(activity, palette, "${fmt(r.litres, 2)} L on ${Ui.formatTime(r.timestampMs)} will be removed from refuel history. Fuel used by trips and totals is not affected.", 13f, palette.textSecondary)) }
    }

    private fun buildDtcRows(): List<HistoryRow> {
        val out = ArrayList<HistoryRow>()
        for (s in scans) {
            val scan = s.scan
            if (scan.clearEvent) {
                out.add(
                    HistoryRow(
                        title = "Mode 04 clear event",
                        badge = "USER CONFIRMED",
                        badgeColorKey = 3,
                        subtitle = Ui.formatTime(scan.timestampMs),
                        body = scan.warnings.ifBlank { "Manual clear request accepted by the ECU." },
                    )
                )
                continue
            }
            val counts = "S${scan.storedCount} · P${scan.pendingCount} · 0A${scan.permanentCount}"
            val body = buildString {
                if (scan.freezeFrameAvailable) append("Freeze frame (Mode 02) captured.\n")
                if (s.records.isEmpty()) append("No codes returned in this scan.")
                for ((i, r) in s.records.withIndex()) {
                    if (i > 0) append("\n")
                    append("${r.code} [${r.status} · ${if (r.known) r.severity else "UNKNOWN"}] ${r.description}")
                }
                if (scan.warnings.isNotBlank()) append("\nNotes: ${scan.warnings}")
            }
            out.add(
                HistoryRow(
                    title = "DTC scan · ${Ui.formatTime(scan.timestampMs)}",
                    badge = counts,
                    badgeColorKey = if (scan.storedCount + scan.pendingCount + scan.permanentCount > 0) 3 else 2,
                    subtitle = "Stored ${scan.storedCount} · Pending ${scan.pendingCount} · Permanent ${scan.permanentCount}",
                    body = body,
                )
            )
        }
        return out
    }

    private fun buildHealthRows(): List<HistoryRow> {
        val out = ArrayList<HistoryRow>()
        for (h in healthSnapshots) {
            val cats = ArrayList<String>()
            try {
                val arr = JSONArray(h.categoriesJson)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    cats.add("${o.optString("label")} ${o.optInt("score", 100)}/100")
                }
            } catch (_: Exception) {
            }
            val critical = ArrayList<String>()
            try {
                val arr = JSONArray(h.criticalJson)
                for (i in 0 until arr.length()) critical.add(arr.optString(i))
            } catch (_: Exception) {
            }
            out.add(
                HistoryRow(
                    title = "Health ${h.overall}/100",
                    badge = "${h.confidence} · ${h.confidencePercent}%",
                    badgeColorKey = when {
                        h.criticalCount > 0 || h.overall < 50 -> 4
                        h.overall < 75 -> 3
                        else -> 2
                    },
                    subtitle = Ui.formatTime(h.timestampMs),
                    body = buildString {
                        append(h.summary)
                        if (critical.isNotEmpty()) append("\nCritical: ${critical.joinToString("; ")}")
                        if (cats.isNotEmpty()) append("\nCategories: ${cats.joinToString(" · ")}")
                        append("\nInformational assessment only — not a certified mechanical inspection.")
                    },
                )
            )
        }
        return out
    }

    private fun buildMaintenanceRows(): List<HistoryRow> {
        val out = ArrayList<HistoryRow>()
        for (m in maintenance) {
            val locked = fuelUi.driveLock.locked
            val dueAtMs = m.dueAtMs
            val dueOdo = m.dueOdometerKm
            val due = buildString {
                if (dueAtMs != null) append("Due ${Ui.formatDate(dueAtMs)}")
                if (dueOdo != null) {
                    if (isNotEmpty()) append(" · ")
                    append("at ${fmt(dueOdo, 0)} km")
                }
            }
            val actions = ArrayList<Pair<String, () -> Unit>>()
            actions.add((if (m.completed) "Reopen" else "Mark complete") to {
                if (parkedOrExplain("Maintenance edit")) {
                    guardedWrite("Maintenance edit") {
                        if (m.completed) graph.repository.updateMaintenance(m.copy(completed = false, completedAtMs = null))
                        else graph.repository.updateMaintenance(m.copy(completed = true, completedAtMs = System.currentTimeMillis()))
                    }
                }
            })
            actions.add("Delete" to delete@{
                if (!parkedOrExplain("Maintenance edit")) return@delete
                val activity = activity ?: return@delete
                val host = DialogHost(activity)
                host.show(palette, "Delete maintenance item?", actions = listOf(
                    DialogAction("Cancel"),
                    DialogAction("Delete", primary = true) {
                        guardedWrite("Maintenance edit") { graph.repository.deleteMaintenance(m.id) }
                    },
                )) { c -> c.addView(Ui.body(activity, palette, m.title, 13f, palette.textSecondary)) }
            })
            out.add(
                HistoryRow(
                    title = m.title,
                    badge = if (m.completed) "COMPLETED" else if (due.isNotBlank()) "DUE" else "OPEN",
                    badgeColorKey = if (m.completed) 2 else if (due.isNotBlank()) 3 else 0,
                    subtitle = (if (m.completed) "Completed${m.completedAtMs?.let { " ${Ui.formatDate(it)}" }.orEmpty()}" + (if (due.isNotBlank()) " · was $due" else "") else due.ifBlank { "No due date or odometer set" }) + if (locked) " · edits locked" else "",
                    body = m.detail.ifBlank { " " }.trim(),
                    actions = actions,
                )
            )
        }
        return out
    }

    private fun buildDataPanel(p: VoltPalette) {
        dataPanelPalette = p
        val ctx = requireContext()
        binding.historyDataPanel.removeAllViews()
        val card = Ui.card(ctx, p)
        card.addView(Ui.text(ctx, p, "LOCAL DATA", 11f, p.accent, bold = true).apply { letterSpacing = 0.1f })
        val counts = Ui.body(ctx, p, "Reading local storage…", 12f, p.textSecondary)
        dataCountsView = counts
        card.addView(counts)
        card.addView(Ui.wideButton(ctx, p, "Open alert centre", primary = false) { (activity as? MainActivity)?.openNotifications() })
        card.addView(Ui.wideButton(ctx, p, "Export CSV report", primary = false) { (activity as? MainActivity)?.exportReport(MainActivity.ReportKind.CSV) })
        card.addView(Ui.wideButton(ctx, p, "Export PDF report", primary = false) { (activity as? MainActivity)?.exportReport(MainActivity.ReportKind.PDF) })
        card.addView(Ui.wideButton(ctx, p, "Back up local data (.json)", primary = true) { (activity as? MainActivity)?.startBackup() })
        card.addView(Ui.wideButton(ctx, p, "Restore from backup (merge preview)…", primary = false) { (activity as? MainActivity)?.startRestore() })
        card.addView(Ui.wideButton(ctx, p, "Check for app updates", primary = false) { (activity as? MainActivity)?.checkForUpdates() })
        binding.historyDataPanel.addView(card)

        val info = Ui.card(ctx, p)
        info.addView(Ui.text(ctx, p, "PRIVACY & STORAGE", 11f, p.accent, bold = true).apply { letterSpacing = 0.1f })
        info.addView(Ui.body(ctx, p, "VOLT AutoScan stores trips, refuels, diagnostic scans, health snapshots, maintenance items and alert events in a local Room database on this device. Nothing is uploaded. There are no accounts, ads, analytics or cloud services. App updates are checked only when you tap the button, using GitHub's public Releases API; downloading an APK opens your browser.", 12f, p.textSecondary))
        info.addView(Ui.body(ctx, p, "Android cloud backup is disabled for this app. Export a backup file yourself to move data to another device. Uninstalling or clearing app storage permanently deletes local data.", 12f, p.textSecondary))
        binding.historyDataPanel.addView(info)
    }

    private fun updateDataCounts() {
        val excluded = trips.count { !it.includedInTotals }
        dataCountsView?.text = "Trips: ${trips.size} ($excluded excluded from totals) · Refuels: ${refuels.size} · DTC scans: ${scans.size} (${scans.sumOf { it.records.size }} code records) · Health snapshots: ${healthSnapshots.size} · Maintenance: ${maintenance.size} · Alert events: ${alerts.size} (${alerts.count { !it.acknowledged }} unacknowledged)"
        dataCountsView?.setTextColor(palette.textSecondary)
    }

    private fun provenanceColorKey(prov: String): Int = when (prov.uppercase(Locale.US)) {
        "ECU_MEASURED" -> 1
        "CALCULATED" -> 2
        "ESTIMATED" -> 3
        else -> 0
    }

    private fun fmt(v: Double?, decimals: Int): String =
        if (v == null || !v.isFinite()) "--" else String.format(Locale.US, "%.${decimals.coerceIn(0, 3)}f", v)

    override fun onDestroyView() {
        super.onDestroyView()
        tabsPalette = null
        tabsSelected = null
        dataPanelPalette = null
        dataCountsView = null
        lastActiveBucket = -1L
        _binding = null
    }
}

/** RecyclerView adapter for history rows with palette-aware badges and inline actions. */
class HistoryAdapter(private val paletteProvider: () -> VoltPalette) : RecyclerView.Adapter<HistoryAdapter.Holder>() {
    private var rows: List<HistoryRow> = emptyList()

    fun submit(newRows: List<HistoryRow>) {
        rows = newRows
        @Suppress("NotifyDataSetChanged")
        notifyDataSetChanged()
    }

    class Holder(val binding: ItemHistoryRowBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(ItemHistoryRowBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun getItemCount(): Int = rows.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val row = rows[position]
        val p = paletteProvider()
        val ctx = holder.binding.root.context
        val badgeColor = when (row.badgeColorKey) {
            1 -> p.accent
            2 -> p.ok
            3 -> p.warning
            4 -> p.critical
            else -> p.textSecondary
        }
        holder.binding.root.background = Ui.rounded(p.surface, ctx.dp(14f), p.outline, ctx.dpInt(1))
        holder.binding.rowTitle.text = row.title
        holder.binding.rowTitle.setTextColor(p.textPrimary)
        if (row.badge.isBlank()) {
            holder.binding.rowBadge.visibility = View.GONE
        } else {
            holder.binding.rowBadge.visibility = View.VISIBLE
            holder.binding.rowBadge.text = row.badge
            holder.binding.rowBadge.setTextColor(badgeColor)
            holder.binding.rowBadge.background = Ui.rounded(p.surfaceAlt, ctx.dp(999f), badgeColor, ctx.dpInt(1))
        }
        holder.binding.rowSubtitle.text = row.subtitle
        holder.binding.rowSubtitle.setTextColor(p.textSecondary)
        holder.binding.rowSubtitle.visibility = if (row.subtitle.isBlank()) View.GONE else View.VISIBLE
        holder.binding.rowBody.text = row.body
        holder.binding.rowBody.setTextColor(p.textSecondary)
        holder.binding.rowBody.visibility = if (row.body.isBlank()) View.GONE else View.VISIBLE
        holder.binding.rowActions.removeAllViews()
        if (row.actions.isEmpty()) {
            holder.binding.rowActions.visibility = View.GONE
        } else {
            holder.binding.rowActions.visibility = View.VISIBLE
            for ((label, action) in row.actions) {
                val tv = TextView(ctx).apply {
                    text = label
                    contentDescription = label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    setTextColor(p.accent)
                    gravity = Gravity.CENTER
                    minHeight = ctx.dpInt(48)
                    minimumHeight = ctx.dpInt(48)
                    isClickable = true
                    isFocusable = true
                    setPadding(ctx.dpInt(14), 0, ctx.dpInt(14), 0)
                    background = Ui.ripple(Ui.rounded(p.accentSoft, ctx.dp(10f), p.accent, ctx.dpInt(1)), p.accent, 0.20f)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ctx.dpInt(48)).apply {
                        topMargin = ctx.dpInt(4)
                    }
                    setOnClickListener { action() }
                }
                holder.binding.rowActions.addView(tv)
            }
        }
    }
}
