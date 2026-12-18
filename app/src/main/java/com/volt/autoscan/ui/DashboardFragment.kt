package com.volt.autoscan.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.volt.autoscan.AppSettings
import com.volt.autoscan.MainActivity
import com.volt.autoscan.VehicleFuelKind
import com.volt.autoscan.VoltApp
import com.volt.autoscan.data.VehicleEntity
import com.volt.autoscan.databinding.FragmentDashboardBinding
import com.volt.autoscan.fuel.HealthAssessment
import com.volt.autoscan.obd.SessionState
import com.volt.autoscan.telemetry.ActiveAlert
import com.volt.autoscan.telemetry.AlertLevel
import com.volt.autoscan.telemetry.DisplayFormat
import com.volt.autoscan.telemetry.FuelUiState
import com.volt.autoscan.telemetry.TelemetryMapper
import com.volt.autoscan.theme.VoltPalette
import kotlinx.coroutines.launch
import java.util.Locale

/** DRIVE dashboard: 72dp top strip, Canvas fuel gauge hero and 92dp bottom metric strip. */
class DashboardFragment : Fragment() {
    private var _binding: FragmentDashboardBinding? = null
    private val binding get() = _binding!!

    private val graph: com.volt.autoscan.AppGraph get() = (requireActivity().application as VoltApp).graph

    private var palette: VoltPalette = VoltPalette.Night
    private var fuelUi: FuelUiState = FuelUiState()
    private var settings: AppSettings = AppSettings()
    private var health: HealthAssessment? = null
    private var sessionState: SessionState = SessionState.Disconnected
    private var alerts: List<ActiveAlert> = emptyList()
    private var measurements: Map<Int, com.volt.autoscan.obd.Measurement> = emptyMap()
    private var vehicles: List<VehicleEntity> = emptyList()
    private var activeVehicleId: Long = 0L

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentDashboardBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        binding.connectionPill.setOnClickListener { (activity as? MainActivity)?.showConnectionDialog() }
        binding.alertBanner.setOnClickListener { (activity as? MainActivity)?.openNotifications() }
        binding.alertPill.setOnClickListener { (activity as? MainActivity)?.openNotifications() }
        binding.cardHealth.setOnClickListener { (activity as? MainActivity)?.openVehicleHealth() }
        binding.cardRpm.setOnClickListener {
            (activity as? MainActivity)?.selectTab(MainActivity.Tab.ENGINE)
        }
        binding.cardCoolant.setOnClickListener {
            (activity as? MainActivity)?.selectTab(MainActivity.Tab.ENGINE)
        }
        binding.cardVoltage.setOnClickListener {
            (activity as? MainActivity)?.selectTab(MainActivity.Tab.ENGINE)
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

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { graph.themeController.palette.collect { p -> palette = p; render() } }
                launch { graph.coordinator.fuelUi.collect { s -> fuelUi = s; render() } }
                launch { graph.settingsStore.settings.collect { s -> settings = s; render() } }
                launch { graph.coordinator.health.collect { h -> health = h; render() } }
                launch { graph.coordinator.alerts.collect { a -> alerts = a; render() } }
                launch { graph.sessionManager.state.collect { s -> sessionState = s; render() } }
                launch { graph.sessionManager.measurements.collect { m -> measurements = m; render() } }
                launch { graph.repository.vehicles.collect { v -> vehicles = v; render() } }
                launch { graph.repository.activeVehicleId.collect { id -> activeVehicleId = id; render() } }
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

    private fun render() {
        if (_binding == null) return
        val p = palette
        val ctx = requireContext()
        binding.dashboardRoot.setBackgroundColor(p.background)

        // Top strip.
        binding.vehicleName.text = settings.vehicleName
        binding.vehicleName.setTextColor(p.textPrimary)
        binding.vehicleSub.setTextColor(p.textSecondary)
        val kind = settings.fuelKind
        val fuelLabel = if (kind == VehicleFuelKind.PETROL) settings.fuelBlend.label else kind.label
        binding.vehicleSub.text = String.format(
            Locale.US, "%.0f cc · %d cyl · %s · %s",
            settings.displacementCc, settings.cylinders, fuelLabel, p.name,
        )
        binding.vehicleSwitchButton.text = "Switch (${vehicles.size})"
        binding.vehicleSwitchButton.setTextColor(p.accent)
        binding.vehicleSwitchButton.background = Ui.rounded(p.surfaceAlt, ctx.dp(999f), p.outline, ctx.dpInt(1))
        binding.vehicleSwitchButton.contentDescription = "Switch active vehicle. ${vehicles.size} vehicle(s) in the garage."
        binding.vehicleManageButton.setTextColor(p.accent)
        binding.vehicleManageButton.background = Ui.rounded(p.surfaceAlt, ctx.dp(999f), p.outline, ctx.dpInt(1))
        binding.vehicleManageButton.contentDescription = "Manage vehicles: add, edit or delete vehicles."

        val (connLabel, connColor) = when (val s = sessionState) {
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

        val speed = fuelUi.speedKph
        binding.speedText.text = if (speed != null) String.format(Locale.US, "%.0f km/h", speed) else "-- km/h"
        binding.speedText.setTextColor(if (speed != null) p.textPrimary else p.textSecondary)

        val lock = fuelUi.driveLock
        binding.lockPill.text = if (lock.locked) "CLEAR: PARK" else "CLEAR: READY"
        binding.lockPill.setTextColor(if (lock.locked) p.warning else p.ok)
        binding.lockPill.background = Ui.rounded(p.surfaceAlt, ctx.dp(999f), if (lock.locked) p.warning else p.ok, ctx.dpInt(1))
        binding.lockPill.contentDescription = "Trouble-code clearing safety: ${if (lock.locked) "requires a fresh parked reading" else "ready"}. Vehicle management is never speed-locked. Tap for details."

        // Passive alert indicator.
        if (alerts.isEmpty()) {
            binding.alertPill.visibility = View.GONE
            binding.alertBanner.visibility = View.GONE
        } else {
            val worst = alerts.first()
            val critical = alerts.any { it.level == AlertLevel.CRITICAL }
            val color = if (critical) p.critical else p.warning
            binding.alertPill.visibility = View.VISIBLE
            binding.alertPill.text = if (critical) "CRITICAL" else "WARNING"
            binding.alertPill.setTextColor(color)
            binding.alertPill.background = Ui.rounded(p.surfaceAlt, ctx.dp(999f), color, ctx.dpInt(1))
            binding.alertBanner.visibility = View.VISIBLE
            binding.alertBanner.setTextColor(color)
            binding.alertBanner.background = Ui.rounded(p.surfaceAlt, ctx.dp(10f), color, ctx.dpInt(1))
            val extra = if (alerts.size > 1) "  (+${alerts.size - 1} more)" else ""
            binding.alertBanner.text = "${worst.title}: ${worst.message}$extra  ·  Tap for alert centre"
        }

        binding.alertPill.contentDescription = if (alerts.isEmpty()) "" else "${alerts.first().level.label} alert. Tap for alert centre."

        // Hero gauge.
        binding.fuelGauge.render(fuelUi, p, settings.gaugeMaxLph)

        // Bottom strip cards — only fresh, validated values are displayed.
        val now = System.currentTimeMillis()
        val usable = TelemetryMapper.usable(measurements, now)
        val live = sessionState is SessionState.Monitoring

        binding.cardRpm.applyPalette(p)
        val rpm = usable.value(TelemetryMapper.PID_RPM)
        val rpmValue = if (live && rpm != null) String.format(Locale.US, "%.0f", rpm) else "--"
        binding.cardRpm.setData(
            title = "RPM", value = rpmValue,
            unit = "rpm",
            subtitle = when {
                !live -> "not connected"
                rpm == null -> "waiting / stale"
                else -> "engine speed"
            },
            valueColor = if (live && rpm != null) p.textPrimary else p.textSecondary,
        )
        binding.cardRpm.contentDescription = "Engine speed $rpmValue rpm. Tap for live engine sensors."

        binding.cardCoolant.applyPalette(p)
        val coolant = usable.value(TelemetryMapper.PID_COOLANT)
        val coolantColor = when {
            !live || coolant == null -> p.textSecondary
            coolant >= settings.coolantCriticalC -> p.critical
            coolant >= settings.coolantWarnC -> p.warning
            else -> p.textPrimary
        }
        val coolantSub = when {
            !live -> "not connected"
            coolant == null -> "waiting / stale"
            coolant >= settings.coolantCriticalC -> "CRITICAL"
            coolant >= settings.coolantWarnC -> "high"
            else -> "normal"
        }
        val coolantValue = if (live && coolant != null) String.format(Locale.US, "%.0f", coolant) else "--"
        binding.cardCoolant.setData(
            title = "Coolant", value = coolantValue,
            unit = "°C",
            subtitle = coolantSub,
            valueColor = coolantColor,
        )
        binding.cardCoolant.contentDescription = "Coolant temperature $coolantValue degrees Celsius, $coolantSub. Tap for live engine sensors."

        binding.cardVoltage.applyPalette(p)
        val voltage = usable.value(TelemetryMapper.PID_VOLTAGE)
        val voltageColor = when {
            !live || voltage == null -> p.textSecondary
            voltage < settings.voltageLowV || voltage > settings.voltageHighV -> p.warning
            else -> p.textPrimary
        }
        val voltageSub = when {
            !live -> "not connected"
            voltage == null -> "waiting / stale"
            voltage < settings.voltageLowV -> "low"
            voltage > settings.voltageHighV -> "high"
            else -> "charging range"
        }
        val voltageValue = if (live && voltage != null) String.format(Locale.US, "%.1f", voltage) else "--"
        binding.cardVoltage.setData(
            title = "Voltage", value = voltageValue,
            unit = "V",
            subtitle = voltageSub,
            valueColor = voltageColor,
        )
        binding.cardVoltage.contentDescription = "Battery voltage $voltageValue volts, $voltageSub. Tap for live engine sensors."

        binding.cardHealth.applyPalette(p)
        val h = health
        val healthColor = when {
            h == null -> p.textSecondary
            h.criticalFaults.isNotEmpty() || h.overall < 50 -> p.critical
            h.overall < 75 -> p.warning
            else -> p.ok
        }
        val healthValue = h?.overall?.toString() ?: "--"
        val healthSub = if (h != null) "${h.confidence.label} confidence · ${h.criticalFaults.size} critical" else "no assessment yet"
        binding.cardHealth.setData(
            title = "Health",
            value = healthValue,
            unit = "/100",
            subtitle = healthSub,
            valueColor = healthColor,
        )
        binding.cardHealth.contentDescription = "Vehicle health $healthValue out of 100, $healthSub. Tap for detailed health."
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
