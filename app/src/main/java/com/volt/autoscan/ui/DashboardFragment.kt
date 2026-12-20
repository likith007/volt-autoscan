package com.volt.autoscan.ui

import android.animation.ValueAnimator
import android.graphics.Typeface
import android.os.Bundle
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
import com.volt.autoscan.AppSettings
import com.volt.autoscan.DashboardStyle
import com.volt.autoscan.MainActivity
import com.volt.autoscan.VehicleFuelKind
import com.volt.autoscan.VoltApp
import com.volt.autoscan.artwork.VehicleArtworkResolver
import com.volt.autoscan.catalog.CatalogueBundle
import com.volt.autoscan.data.VehicleEntity
import com.volt.autoscan.databinding.FragmentDashboardBinding
import com.volt.autoscan.fuel.CompletedTrip
import com.volt.autoscan.fuel.FuelCalculator
import com.volt.autoscan.fuel.FuelProvenance
import com.volt.autoscan.fuel.TripState
import com.volt.autoscan.fuel.TripStatus
import com.volt.autoscan.obd.Measurement
import com.volt.autoscan.obd.SessionState
import com.volt.autoscan.telemetry.ActiveAlert
import com.volt.autoscan.telemetry.AlertLevel
import com.volt.autoscan.telemetry.DemoTelemetry
import com.volt.autoscan.telemetry.DisplayFormat
import com.volt.autoscan.telemetry.FuelUiState
import com.volt.autoscan.telemetry.TelemetryMapper
import com.volt.autoscan.theme.VoltPalette
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * DRIVE dashboard for v3.0 “Royal Obsidian”: Horizontal fuel-economy cluster, a 2×2 portrait /
 * 4-across landscape strip of micro-meter cards (RPM, Coolant, Voltage, Engine Load) with a
 * Minimal Numbers fallback, a clearly badged isolated DEMO mode, pulsing critical alerts with a
 * dismissible banner and a post-drive Trip Summary shown only after the trip is persisted to Room.
 */
class DashboardFragment : Fragment() {
    private var _binding: FragmentDashboardBinding? = null
    private val binding get() = _binding!!

    private val graph: com.volt.autoscan.AppGraph get() = (requireActivity().application as VoltApp).graph

    private var palette: VoltPalette = VoltPalette.Night
    private var fuelUi: FuelUiState = FuelUiState()
    private var settings: AppSettings = AppSettings()
    private var sessionState: SessionState = SessionState.Disconnected
    private var alerts: List<ActiveAlert> = emptyList()
    private var measurements: Map<Int, Measurement> = emptyMap()
    private var vehicles: List<VehicleEntity> = emptyList()
    private var activeVehicleId: Long = 0L
    private var activeTrip: TripState? = null

    private var gaugeRpm: MiniTelemetryGaugeView? = null
    private var gaugeCoolant: MiniTelemetryGaugeView? = null
    private var gaugeVoltage: MiniTelemetryGaugeView? = null
    private var gaugeLoad: MiniTelemetryGaugeView? = null
    private var gaugesKey: String? = null

    private var dismissedAlertKey: String? = null
    private var pillAnimator: ValueAnimator? = null
    private var bannerAnimator: ValueAnimator? = null
    private var summaryClearJob: Job? = null
    private var summaryCard: LinearLayout? = null
    private var summaryTrip: CompletedTrip? = null
    private var catalogueBundle: CatalogueBundle? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentDashboardBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        binding.connectionPill.setOnClickListener { (activity as? MainActivity)?.showConnectionDialog() }
        binding.alertBanner.setOnClickListener { (activity as? MainActivity)?.openNotifications() }
        binding.alertPill.setOnClickListener { (activity as? MainActivity)?.openNotifications() }
        binding.alertDismiss.setOnClickListener {
            dismissedAlertKey = alerts.firstOrNull()?.key
            render()
        }
        binding.vehicleSwitchButton.setOnClickListener { showVehicleSwitcher() }
        binding.vehicleManageButton.setOnClickListener { (activity as? MainActivity)?.openGarage() }
        binding.lockPill.setOnClickListener {
            (activity as? MainActivity)?.showMessage(
                "Trouble-code clearing safety",
                "Vehicle management, garage, settings and history edits are never blocked by speed. " +
                    "Only manual Mode 04 DTC clearing requires a fresh parked speed reading. " +
                    graph.coordinator.fuelUi.value.driveLock.reason,
            )
        }
        // Tabular numerals on live numeric text.
        for (tv in listOf(binding.speedText, binding.vehicleSub)) {
            tv.fontFeatureSettings = "tnum"
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { graph.themeController.palette.collect { p -> palette = p; render() } }
                launch { graph.coordinator.fuelUi.collect { s -> fuelUi = s; render() } }
                launch { graph.settingsStore.settings.collect { s -> settings = s; render() } }
                launch { graph.coordinator.alerts.collect { a -> alerts = a; render() } }
                launch { graph.sessionManager.state.collect { s -> sessionState = s; render() } }
                launch { graph.sessionManager.measurements.collect { m -> measurements = m; render() } }
                launch { graph.repository.vehicles.collect { v -> vehicles = v; render() } }
                launch { graph.repository.activeVehicleId.collect { id -> activeVehicleId = id; render() } }
                launch { graph.coordinator.activeTrip.collect { t -> activeTrip = t; render() } }
                launch { graph.coordinator.tripSummary.collect { t -> onTripSummary(t) } }
                launch {
                    catalogueBundle = runCatching { graph.catalogueRepository.current() }.getOrNull()
                    render()
                }
            }
        }
    }

    private fun vehicleLabel(v: VehicleEntity): String = buildString {
        if (v.brand.isNotBlank() || v.model.isNotBlank()) {
            append(if (v.modelYear > 0) "${v.modelYear} " else "")
            append(listOf(v.brand, v.model).filter { it.isNotBlank() }.joinToString(" "))
        } else append(v.name)
        val kind = VehicleFuelKind.from(v.fuelKind)
        append(" · ${if (kind == VehicleFuelKind.PETROL) "${v.fuelBlend} " else ""}${kind.label}")
    }

    /** Switching is never speed-gated. The coordinator saves the old session before swapping state. */
    private fun showVehicleSwitcher() {
        val activity = activity ?: return
        val host = DialogHost(activity)
        host.show(palette, "Switch vehicle", wide = true, actions = listOf(DialogAction("Close", true))) { c ->
            c.addView(Ui.body(activity, palette, "The current session is saved to the previous vehicle before the selected vehicle's trips, scans and settings are loaded. Data is never mixed between vehicles.", 12f, palette.textSecondary))
            for (v in vehicles.sortedBy { it.id }) {
                c.addView(Ui.wideButton(activity, palette, vehicleLabel(v), primary = v.id == activeVehicleId) {
                    if (v.id == activeVehicleId) {
                        host.message(palette, "Already active", "${v.name} is already the active vehicle.", listOf(DialogAction("Close", true)))
                    } else {
                        viewLifecycleOwner.lifecycleScope.launch {
                            val ok = graph.repository.setActiveVehicle(v.id)
                            if (ok) {
                                graph.coordinator.reloadActiveVehicle()
                                host.message(palette, "Vehicle switched", "Active vehicle: ${v.name}. Existing data for other vehicles is unchanged.", listOf(DialogAction("Close", true)))
                            }
                        }
                    }
                })
            }
            c.addView(Ui.wideButton(activity, palette, "Manage vehicles / add new…", primary = false) {
                (activity as? MainActivity)?.openGarage()
            })
        }
    }

    private fun ensureGauges() {
        val ctx = requireContext()
        val p = palette
        val landscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val key = "${if (landscape) "land" else "port"}|${p.name}"
        if (gaugesKey == key && gaugeRpm != null) return
        gaugesKey = key
        binding.gaugesContainer.removeAllViews()
        fun makeGauge(): MiniTelemetryGaugeView = MiniTelemetryGaugeView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = ctx.dpInt(3)
                marginEnd = ctx.dpInt(3)
                topMargin = ctx.dpInt(3)
                bottomMargin = ctx.dpInt(3)
            }
            minimumHeight = ctx.dpInt(if (landscape) 112 else 104)
        }
        gaugeRpm = makeGauge()
        gaugeCoolant = makeGauge()
        gaugeVoltage = makeGauge()
        gaugeLoad = makeGauge()
        val list = listOf(gaugeRpm!!, gaugeCoolant!!, gaugeVoltage!!, gaugeLoad!!)
        if (landscape) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            for (g in list) row.addView(g)
            binding.gaugesContainer.addView(row)
        } else {
            for (chunk in list.chunked(2)) {
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                }
                for (g in chunk) row.addView(g)
                binding.gaugesContainer.addView(row)
            }
        }
    }

    private fun render() {
        if (_binding == null) return
        val p = palette
        val ctx = requireContext()
        binding.dashboardRoot.setBackgroundColor(p.background)
        val demo = settings.demoMode
        // Demo mode never uses the stored vehicle profile for display or calculations.
        val eff = if (demo) AppSettings() else settings
        val live = demo || sessionState is SessionState.Monitoring

        // Top strip.
        binding.vehicleName.setTextColor(p.textPrimary)
        binding.vehicleSub.setTextColor(p.textSecondary)
        binding.demoBadge.visibility = if (demo) View.VISIBLE else View.GONE
        binding.demoBadge.setTextColor(p.accent)
        binding.demoBadge.background = Ui.rounded(p.accentSoft, ctx.dp(999f), p.accent, ctx.dpInt(1))
        if (demo) {
            binding.vehicleName.text = "DEMO MODE"
            binding.vehicleSub.text = "Simulated telemetry · no vehicle data · nothing saved"
            binding.vehicleSwitchButton.visibility = View.GONE
        } else {
            binding.vehicleSwitchButton.visibility = View.VISIBLE
            binding.vehicleName.text = eff.vehicleName
            val kind = eff.fuelKind
            val fuelLabel = if (kind == VehicleFuelKind.PETROL) eff.fuelBlend.label else kind.label
            binding.vehicleSub.text = String.format(
                Locale.US, "%.0f cc · %d cyl · %s · %s",
                eff.displacementCc, eff.cylinders, fuelLabel, p.name,
            )
        }
        binding.vehicleSwitchButton.text = "Switch (${vehicles.size})"
        binding.vehicleSwitchButton.setTextColor(p.accent)
        binding.vehicleSwitchButton.background = Ui.rounded(p.surfaceAlt, ctx.dp(999f), p.outline, ctx.dpInt(1))
        binding.vehicleSwitchButton.contentDescription = "Switch active vehicle. ${vehicles.size} vehicle(s) in the garage."
        binding.vehicleManageButton.setTextColor(p.accent)
        binding.vehicleManageButton.background = Ui.rounded(p.surfaceAlt, ctx.dp(999f), p.outline, ctx.dpInt(1))
        binding.vehicleManageButton.contentDescription = "Manage vehicles: add, edit or delete vehicles."

        val connecting = demo.not() && (sessionState is SessionState.Connecting ||
            sessionState is SessionState.Initializing ||
            sessionState is SessionState.Discovering ||
            sessionState is SessionState.Reconnecting)
        val (connLabel, connColor) = if (demo) {
            "DEMO · SIMULATED" to p.accent
        } else when (val s = sessionState) {
            SessionState.Disconnected -> "OFFLINE" to p.textSecondary
            is SessionState.Connecting -> "CONNECTING" to p.warning
            is SessionState.Initializing -> "INITIALISING" to p.warning
            is SessionState.Discovering -> "DISCOVERING" to p.warning
            is SessionState.Monitoring -> "LIVE · ${s.name.take(12)}" to p.ok
            is SessionState.Reconnecting -> "RETRY ${s.attempt}" to p.warning
            is SessionState.Failed -> "FAILED" to p.critical
        }
        binding.connectionPill.text = connLabel
        binding.connectionPill.setTextColor(connColor)
        binding.connectionPill.background = Ui.rounded(p.surfaceAlt, ctx.dp(999f), connColor, ctx.dpInt(1))
        binding.connectionPill.contentDescription = "Connection: $connLabel. Tap to manage connection."
        if (connecting) startPillPulse() else stopPillPulse()

        val speed = fuelUi.speedKph
        binding.speedText.text = if (speed != null) String.format(Locale.US, "%.0f km/h", speed) else "-- km/h"
        binding.speedText.setTextColor(if (speed != null) p.textPrimary else p.textSecondary)

        val lock = fuelUi.driveLock
        binding.lockPill.text = if (lock.locked) "CLEAR: PARK" else "CLEAR: READY"
        binding.lockPill.setTextColor(if (lock.locked) p.warning else p.ok)
        binding.lockPill.background = Ui.rounded(p.surfaceAlt, ctx.dp(999f), if (lock.locked) p.warning else p.ok, ctx.dpInt(1))
        binding.lockPill.contentDescription = "Trouble-code clearing safety: ${if (lock.locked) "requires a fresh parked reading" else "ready"}. Vehicle management is never speed-locked. Tap for details."

        // Passive alerts: pulsing crimson + dismissible banner.
        val worst = alerts.firstOrNull()
        val critical = alerts.any { it.level == AlertLevel.CRITICAL }
        val showBanner = worst != null && dismissedAlertKey != worst.key
        if (worst == null) {
            binding.alertPill.visibility = View.GONE
            binding.alertRow.visibility = View.GONE
            stopBannerPulse()
        } else {
            val color = if (critical) p.critical else p.warning
            binding.alertPill.visibility = View.VISIBLE
            binding.alertPill.text = if (critical) "CRITICAL" else "WARNING"
            binding.alertPill.setTextColor(color)
            binding.alertPill.background = Ui.rounded(p.surfaceAlt, ctx.dp(999f), color, ctx.dpInt(1))
            binding.alertRow.visibility = if (showBanner) View.VISIBLE else View.GONE
            binding.alertBanner.setTextColor(color)
            binding.alertBanner.background = Ui.rounded(p.surfaceAlt, ctx.dp(10f), color, ctx.dpInt(1))
            binding.alertDismiss.setTextColor(p.accent)
            binding.alertDismiss.background = Ui.rounded(p.surfaceAlt, ctx.dp(10f), p.outline, ctx.dpInt(1))
            binding.alertDismiss.layoutParams = (binding.alertDismiss.layoutParams as LinearLayout.LayoutParams).apply {
                marginStart = ctx.dpInt(6)
            }
            val extra = if (alerts.size > 1) "  (+${alerts.size - 1} more)" else ""
            binding.alertBanner.text = "${worst.title}: ${worst.message}$extra  ·  Tap for alert centre"
            if (showBanner && critical) startBannerPulse() else stopBannerPulse()
        }
        binding.alertPill.contentDescription = if (worst == null) "" else "${worst.level.label} alert. Tap for alert centre."

        // Fuel economy cluster.
        val fuelLevel = fuelUi.fuelLevelPercent
        val rangeKm = FuelCalculator.remainingRangeKm(
            fuelLevelPercent = fuelLevel,
            tankCapacityL = eff.tankCapacityL,
            liveKmPerL = fuelUi.kmPerL,
            tripDistanceKm = activeTrip?.distanceKm,
            tripFuelUsedL = activeTrip?.fuelUsedL,
            tripCost = activeTrip?.estimatedCost,
            fuelPricePerLitre = eff.fuelPricePerLitre,
        )
        val avgKmPerL = activeTrip?.avgKmPerL()?.takeIf { it > 0.0 } ?: fuelUi.kmPerL
        val bodyStyle = catalogueBundle?.bodyStyleFor(eff.brand, eff.model)
        val artwork = VehicleArtworkResolver.resolve(
            brand = eff.brand,
            model = eff.model,
            modelYear = eff.modelYear,
            bodyStyleHint = bodyStyle,
            fuelKind = eff.fuelKind,
        )
        val artworkLabel = buildString {
            val name = listOf(eff.brand, eff.model).filter { it.isNotBlank() }.joinToString(" ")
            if (name.isNotBlank()) {
                if (eff.modelYear > 0) append(eff.modelYear).append(' ')
                append(name)
            } else {
                append("VOLT default")
            }
            append(" · ${artwork.tier.label}")
        }
        // Honest data status for the cluster: never label simulated, stale or calculated data LIVE.
        val fuelOffline = demo.not() && sessionState !is SessionState.Monitoring
        val (fuelStatusLabel, fuelStatusColor) = when {
            demo -> "DEMO · SIMULATED" to p.accent
            sessionState !is SessionState.Monitoring -> "STANDBY" to p.textSecondary
            !fuelUi.telemetryFresh -> "STALE" to p.warning
            else -> when (fuelUi.fuel.provenance) {
                FuelProvenance.ECU_MEASURED -> "LIVE · ECU" to p.ok
                FuelProvenance.CALCULATED -> "CALCULATED" to p.accent
                FuelProvenance.ESTIMATED -> "ESTIMATED" to p.warning
                FuelProvenance.MANUAL -> "MANUAL" to p.textSecondary
                FuelProvenance.UNAVAILABLE -> "UNAVAILABLE" to p.textSecondary
            }
        }
        binding.fuelEconomy.render(
            state = fuelUi,
            palette = p,
            maxKmPerL = 50.0,
            rangeKm = rangeKm,
            averageKmPerL = avgKmPerL,
            offline = fuelOffline,
            maxLph = eff.gaugeMaxLph.takeIf { it > 0.0 } ?: 30.0,
            artworkResId = artwork.resId,
            artworkLabel = artworkLabel,
            statusLabel = fuelStatusLabel,
            statusColor = fuelStatusColor,
            tripDistanceKm = if (demo) null else activeTrip?.distanceKm,
            tripFuelUsedL = if (demo) null else activeTrip?.fuelUsedL,
        )

        // Micro-meter strip: RPM / Coolant / Voltage / Engine Load (HEALTH is no longer here).
        ensureGauges()
        val now = System.currentTimeMillis()
        val rawMeasurements = if (demo) DemoTelemetry.measurements(now) else measurements
        val usable = TelemetryMapper.usable(rawMeasurements, now)
        val minimal = eff.dashboardStyle == DashboardStyle.MINIMAL_NUMBERS
        val offline = !live
        val rpm = usable.value(TelemetryMapper.PID_RPM)
        val coolant = usable.value(TelemetryMapper.PID_COOLANT)
        val voltage = usable.value(TelemetryMapper.PID_VOLTAGE)
        val load = usable.value(TelemetryMapper.PID_LOAD)
        val coolantCritical = live && coolant != null && coolant >= eff.coolantCriticalC
        val voltageCritical = live && voltage != null && voltage < eff.voltageLowV

        gaugeRpm?.render(
            title = "RPM", value = rpm, unit = "rpm", palette = p,
            min = 0.0, max = 8000.0, decimals = 0,
            warnFrom = eff.rpmHigh,
            offline = offline, minimal = minimal,
        )
        gaugeCoolant?.render(
            title = "Coolant", value = coolant, unit = "°C", palette = p,
            min = -40.0, max = 130.0, decimals = 0,
            warnFrom = eff.coolantWarnC, criticalFrom = eff.coolantCriticalC,
            offline = offline, minimal = minimal, criticalPulse = coolantCritical,
            statusOverride = when {
                offline -> "N/A"
                coolant == null -> "STALE"
                coolant >= eff.coolantCriticalC -> "HIGH"
                coolant >= eff.coolantWarnC -> "WARM"
                else -> "OPTIMAL"
            },
        )
        gaugeVoltage?.render(
            title = "Voltage", value = voltage, unit = "V", palette = p,
            min = 8.0, max = 16.0, decimals = 1,
            warnFrom = eff.voltageHighV,
            lowWarnBelow = eff.voltageLowV + 0.6,
            lowCriticalBelow = eff.voltageLowV,
            offline = offline, minimal = minimal, criticalPulse = voltageCritical,
            statusOverride = when {
                offline -> "N/A"
                voltage == null -> "STALE"
                voltage < eff.voltageLowV -> "LOW"
                voltage < eff.voltageLowV + 0.6 -> "LOW"
                voltage > eff.voltageHighV -> "HIGH"
                else -> "OPTIMAL"
            },
        )
        gaugeLoad?.render(
            title = "Engine Load", value = load, unit = "%", palette = p,
            min = 0.0, max = 100.0, decimals = 0,
            warnFrom = 85.0,
            offline = offline, minimal = minimal,
        )
    }

    /** Called by MainActivity when rotation / window resize changes the wide or compact layout. */
    fun onHostConfigurationChanged() {
        if (_binding == null) return
        gaugesKey = null
        render()
    }

    private fun startPillPulse() {
        if (pillAnimator?.isStarted == true) return
        pillAnimator = ValueAnimator.ofFloat(1f, 0.45f).apply {
            duration = 650L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            addUpdateListener { binding.connectionPill.alpha = it.animatedValue as Float }
            start()
        }
    }

    private fun stopPillPulse() {
        pillAnimator?.cancel()
        pillAnimator = null
        if (_binding != null) binding.connectionPill.alpha = 1f
    }

    private fun startBannerPulse() {
        if (bannerAnimator?.isStarted == true) return
        bannerAnimator = ValueAnimator.ofFloat(1f, 0.55f).apply {
            duration = 620L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            addUpdateListener {
                if (_binding != null) binding.alertBanner.alpha = it.animatedValue as Float
            }
            start()
        }
    }

    private fun stopBannerPulse() {
        bannerAnimator?.cancel()
        bannerAnimator = null
        if (_binding != null) binding.alertBanner.alpha = 1f
    }

    // -------------------------------------------------------------------------------------
    // Post-drive Trip Summary (shown only after durable Room persistence)
    // -------------------------------------------------------------------------------------
    private fun onTripSummary(trip: CompletedTrip?) {
        summaryTrip = trip
        summaryClearJob?.cancel()
        summaryClearJob = null
        if (trip == null || _binding == null) {
            summaryCard?.visibility = View.GONE
            return
        }
        val card = ensureSummaryCard()
        val p = palette
        card.removeAllViews()
        card.background = Ui.rounded(p.surface, requireContext().dp(18f), p.accent, requireContext().dpInt(2))
        val title = Ui.text(requireContext(), p, "TRIP SUMMARY" + if (trip.status == TripStatus.INTERRUPTED) " · INTERRUPTED" else "", 12f, p.accent, bold = true).apply {
            letterSpacing = 0.08f
        }
        card.addView(title)
        val eff = if (settings.demoMode) AppSettings() else settings
        fun row(label: String, value: String) {
            val r = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = requireContext().dpInt(6)
                }
            }
            r.addView(Ui.text(requireContext(), p, label, 13f, p.textSecondary).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            r.addView(Ui.text(requireContext(), p, value, 15f, p.textPrimary, bold = true).apply {
                fontFeatureSettings = "tnum"
                gravity = Gravity.END
            })
            card.addView(r)
        }
        row("Distance", String.format(Locale.US, "%.2f km", trip.distanceKm))
        row("Duration", formatDuration(trip.durationSec))
        row("Average", trip.avgKmPerL?.let { String.format(Locale.US, "%.1f km/L", it) } ?: "-- km/L")
        row("Fuel used", String.format(Locale.US, "%.2f L", trip.fuelUsedL))
        row("Trip cost", if (trip.estimatedCost > 0.0) String.format(Locale.US, "%s%.2f", eff.currencySymbol, trip.estimatedCost) else "--")
        card.addView(Ui.body(requireContext(), p, "Tap to dismiss · saves automatically to History", 11f, p.textSecondary).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = requireContext().dpInt(10)
            }
        })
        card.visibility = View.VISIBLE
        summaryClearJob = viewLifecycleOwner.lifecycleScope.launch {
            delay(8_000L)
            dismissTripSummary()
        }
    }

    private fun ensureSummaryCard(): LinearLayout {
        summaryCard?.let { return it }
        val ctx = requireContext()
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.dpInt(18), ctx.dpInt(16), ctx.dpInt(18), ctx.dpInt(14))
            layoutParams = android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            ).apply {
                marginStart = ctx.dpInt(20)
                marginEnd = ctx.dpInt(20)
            }
            elevation = ctx.dp(8f)
            setOnClickListener { dismissTripSummary() }
            visibility = View.GONE
        }
        binding.dashboardRoot.addView(card)
        summaryCard = card
        return card
    }

    private fun dismissTripSummary() {
        summaryClearJob?.cancel()
        summaryClearJob = null
        summaryCard?.visibility = View.GONE
        if (summaryTrip != null) {
            summaryTrip = null
            graph.coordinator.clearTripSummary()
        }
    }

    private fun formatDuration(seconds: Double): String {
        val total = seconds.coerceAtLeast(0.0).toLong()
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
    }

    override fun onDestroyView() {
        summaryClearJob?.cancel()
        summaryClearJob = null
        stopPillPulse()
        stopBannerPulse()
        gaugeRpm = null
        gaugeCoolant = null
        gaugeVoltage = null
        gaugeLoad = null
        gaugesKey = null
        summaryCard = null
        summaryTrip = null
        super.onDestroyView()
        _binding = null
    }
}
