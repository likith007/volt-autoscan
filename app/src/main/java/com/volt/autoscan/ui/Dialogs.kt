package com.volt.autoscan.ui

import android.app.Activity
import androidx.activity.ComponentActivity
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import com.volt.autoscan.AppGraph
import com.volt.autoscan.VehicleFuelKind
import com.volt.autoscan.catalog.CatalogueBundle
import com.volt.autoscan.catalog.CatalogueEntry
import com.volt.autoscan.catalog.CatalogueUpdateResult
import com.volt.autoscan.lastAdapterTarget
import com.volt.autoscan.AppSettings
import com.volt.autoscan.DashboardStyle
import com.volt.autoscan.RailSide
import com.volt.autoscan.ThemeMode
import com.volt.autoscan.applyToVehicle
import com.volt.autoscan.data.AlertEventEntity
import com.volt.autoscan.data.MaintenanceItemEntity
import com.volt.autoscan.data.RefuelEntity
import com.volt.autoscan.data.VehicleEntity
import com.volt.autoscan.fuel.Confidence
import com.volt.autoscan.fuel.FuelBlend
import com.volt.autoscan.fuel.HealthAssessment
import com.volt.autoscan.obdlink.BluetoothPermissions
import com.volt.autoscan.telemetry.ActiveAlert
import com.volt.autoscan.telemetry.AlertLevel
import com.volt.autoscan.telemetry.DiagnosticOutcome
import com.volt.autoscan.telemetry.SettingsValidator
import com.volt.autoscan.theme.VoltPalette
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Quick-action dialogs. Vehicle management, refuelling, history edits and settings are never
 * blocked by speed. Only manual Mode 04 DTC clearing keeps the fresh-parked safety gate, enforced
 * again inside the diagnostic operation by the telemetry coordinator.
 */
object Dialogs {
    private fun fieldLabel(activity: Activity, p: VoltPalette, text: String): TextView =
        Ui.text(activity, p, text, 12f, p.textSecondary).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = activity.dpInt(8)
            }
        }

    private fun errorLine(activity: Activity, p: VoltPalette): TextView =
        Ui.text(activity, p, "", 12f, p.critical, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = activity.dpInt(8)
            }
        }

    private fun toast(activity: Activity, msg: String) {
        Toast.makeText(activity.applicationContext, msg, Toast.LENGTH_LONG).show()
    }

    /**
     * Shows a validation message on the inline error line, scrolls the dialog content to it so it
     * is never hidden below the fold of a long form, and echoes it as a toast for immediate feedback.
     */
    private fun revealError(activity: Activity, error: TextView, message: String, color: Int) {
        error.text = message
        error.setTextColor(color)
        var parent = error.parent
        while (parent != null) {
            if (parent is android.widget.ScrollView) {
                val scroll = parent
                scroll.post {
                    val content = scroll.getChildAt(0)
                    if (content != null && error.parent === content) {
                        scroll.smoothScrollTo(0, (error.top - error.context.dpInt(12)).coerceAtLeast(0))
                    }
                }
                break
            }
            parent = parent.parent
        }
        error.announceForAccessibility(message)
        Toast.makeText(activity.applicationContext, message, Toast.LENGTH_LONG).show()
    }

    // ---------------------------------------------------------------------------------------
    // Refuel
    // ---------------------------------------------------------------------------------------
    fun showRefuel(activity: ComponentActivity, graph: AppGraph, palette: VoltPalette, host: DialogHost) {
        val s = graph.settingsStore.settings.value
        val litresField = Ui.editText(activity, palette, "", "Litres (e.g. 32.5)", decimal = true)
        val priceField = Ui.editText(activity, palette, if (s.fuelPricePerLitre > 0) trimNum(s.fuelPricePerLitre) else "", "Price per litre (${s.currencySymbol})", decimal = true)
        val totalField = Ui.editText(activity, palette, "", "Total cost paid (optional, computed from litres × price)", decimal = true)
        val odoField = Ui.editText(activity, palette, "", "Odometer km (optional)", decimal = true)
        val stationField = Ui.editText(activity, palette, "", "Fuel station / brand (optional)")
        val notesField = Ui.editText(activity, palette, "", "Notes (optional)")
        val fullTank = Ui.checkBox(activity, palette, "Full tank fill", true)
        val error = errorLine(activity, palette)
        var dialogRef: AlertDialog? = null

        val contentBuilder: (LinearLayout) -> Unit = { c ->
            c.addView(Ui.body(activity, palette, "Refuelling is logged separately from fuel consumed by trips. Totals of consumed fuel and trip costs are not changed by a refuel entry.", 12f, palette.textSecondary))
            c.addView(fieldLabel(activity, palette, "Litres added *"))
            c.addView(litresField)
            c.addView(fieldLabel(activity, palette, "Price per litre (${s.currencySymbol})"))
            c.addView(priceField)
            c.addView(fieldLabel(activity, palette, "Total cost (${s.currencySymbol}) — optional"))
            c.addView(totalField)
            c.addView(fieldLabel(activity, palette, "Odometer (km) — optional"))
            c.addView(odoField)
            c.addView(fieldLabel(activity, palette, "Station — optional"))
            c.addView(stationField)
            c.addView(fieldLabel(activity, palette, "Notes — optional"))
            c.addView(notesField)
            c.addView(fullTank.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = activity.dpInt(8)
                }
            })
            c.addView(error)
        }

        dialogRef = host.show(
            palette, "Log refuel", cancelable = true,
            actions = listOf(
                DialogAction("Cancel"),
                DialogAction("Save refuel", primary = true, dismissFirst = false) {
                    val litres = litresField.text.toString().trim().replace(',', '.').toDoubleOrNull()
                    val priceText = priceField.text.toString().trim().replace(',', '.')
                    val price = if (priceText.isEmpty()) 0.0 else priceText.toDoubleOrNull()
                    val totalText = totalField.text.toString().trim().replace(',', '.')
                    val totalTyped = if (totalText.isEmpty()) null else totalText.toDoubleOrNull()
                    val odoText = odoField.text.toString().trim().replace(',', '.')
                    val odo = if (odoText.isEmpty()) null else odoText.toDoubleOrNull()
                    when {
                        litres == null || !litres.isFinite() || litres <= 0.0 || litres > 500.0 -> {
                            revealError(activity, error, "Enter a valid amount greater than 0 and at most 500 litres.", palette.critical)
                        }
                        price == null || !price.isFinite() || price < 0.0 || price > 1000.0 -> {
                            revealError(activity, error, "Price per litre must be a number between 0 and 1000 (or blank if unknown).", palette.critical)
                        }
                        odoText.isNotEmpty() && (odo == null || !odo.isFinite() || odo < 0.0 || odo > 3_000_000.0) -> {
                            revealError(activity, error, "Odometer must be a positive number in km (or left blank).", palette.critical)
                        }
                        totalText.isNotEmpty() && (totalTyped == null || !totalTyped.isFinite() || totalTyped < 0.0 || totalTyped > 1_000_000.0) -> {
                            revealError(activity, error, "Total cost must be a number between 0 and 1,000,000 (or left blank).", palette.critical)
                        }
                        else -> {
                            val total = totalTyped ?: run {
                                val calc = litres!! * price!!
                                if (calc.isFinite()) Math.round(calc * 100.0) / 100.0 else 0.0
                            }
                            val entity = RefuelEntity(
                                timestampMs = System.currentTimeMillis(),
                                litres = Math.round(litres * 1000.0) / 1000.0,
                                pricePerLitre = price,
                                totalCost = total,
                                odometerKm = odo,
                                station = stationField.text.toString().trim().take(80).ifBlank { null },
                                notes = notesField.text.toString().trim().take(500).ifBlank { null },
                                fullTank = fullTank.isChecked,
                            )
                            activity.lifecycleScope.launch {
                                try {
                                    graph.repository.addRefuel(entity)
                                    dialogRef?.dismiss()
                                    toast(activity, "Refuel logged: ${fmt(litres, 2)} L (separate from trip fuel consumption)")
                                } catch (e: Exception) {
                                    revealError(activity, error, "Could not save refuel: ${e.message ?: "storage error"}", palette.critical)
                                }
                            }
                        }
                    }
                },
            ),
            build = contentBuilder,
        )
    }

    private fun trimNum(v: Double): String {
        if (!v.isFinite()) return ""
        val asLong = v.toLong()
        return if (v == asLong.toDouble()) asLong.toString() else v.toString()
    }

    // ---------------------------------------------------------------------------------------
    // Notifications / alert centre
    // ---------------------------------------------------------------------------------------
    fun showNotifications(activity: ComponentActivity, graph: AppGraph, palette: VoltPalette, host: DialogHost, onRequestNotificationPermission: () -> Unit) {
        val p = palette
        val container = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        var job: Job? = null

        val permissionNote = Ui.body(activity, p, "", 12f, p.warning)
        val allowButton = Ui.wideButton(activity, p, "Allow notifications", primary = false) { onRequestNotificationPermission() }
        val activeTitle = Ui.sectionTitle(activity, p, "ACTIVE NOW (0)")
        val activeContainer = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val eventsTitle = Ui.sectionTitle(activity, p, "Recorded alert events")
        val eventsContainer = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

        fun updatePermission() {
            val allowed = BluetoothPermissions.hasNotifications(activity)
            permissionNote.visibility = if (allowed) View.GONE else View.VISIBLE
            allowButton.visibility = if (allowed) View.GONE else View.VISIBLE
            if (!allowed) {
                permissionNote.text = "Notification permission is not granted, so alerts only appear inside the app. You can allow notifications in Android settings or with the button below."
            }
        }

        fun renderActive(alerts: List<ActiveAlert>) {
            activeTitle.text = "ACTIVE NOW (${alerts.size})"
            activeContainer.removeAllViews()
            if (alerts.isEmpty()) {
                activeContainer.addView(Ui.body(activity, p, "No active live alerts. Passive checks cover coolant temperature, charging voltage while the engine runs, engine speed and critical stored trouble codes.", 12f, p.textSecondary))
                return
            }
            for (a in alerts) {
                val color = if (a.level == AlertLevel.CRITICAL) p.critical else p.warning
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(activity.dpInt(10), activity.dpInt(8), activity.dpInt(10), activity.dpInt(8))
                    background = Ui.rounded(p.surfaceAlt, activity.dp(12f), color, activity.dpInt(1))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = activity.dpInt(6)
                    }
                }
                card.addView(Ui.text(activity, p, "${a.level.label.uppercase(Locale.US)} · ${a.title}", 13f, color, bold = true))
                card.addView(Ui.body(activity, p, a.message, 12f, p.textPrimary))
                activeContainer.addView(card)
            }
        }

        fun renderEvents(events: List<AlertEventEntity>) {
            eventsTitle.text = "RECORDED ALERT EVENTS (${events.size})"
            eventsContainer.removeAllViews()
            if (events.isEmpty()) {
                eventsContainer.addView(Ui.body(activity, p, "No alert events recorded yet. Alerts are recorded once per episode (edge-triggered with a short hold window) while connected.", 12f, p.textSecondary))
                return
            }
            for (e in events.take(60)) {
                val color = if (e.severity == "CRITICAL") p.critical else p.warning
                val row = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                row.addView(Ui.text(activity, p, "${e.title} · ${Ui.formatTime(e.timestampMs)}" + if (e.acknowledged) " · acknowledged" else "", 12f, if (e.acknowledged) p.textSecondary else color, bold = true))
                row.addView(Ui.body(activity, p, e.message, 11f, p.textSecondary))
                eventsContainer.addView(row)
            }
            if (events.size > 60) eventsContainer.addView(Ui.body(activity, p, "Showing the 60 most recent of ${events.size} events.", 11f, p.textSecondary))
        }

        updatePermission()
        renderActive(emptyList())
        renderEvents(emptyList())
        val dialog = host.show(
            palette, "Alert centre", wide = true,
            actions = listOf(
                DialogAction("Acknowledge all", primary = false, dismissFirst = false) {
                    activity.lifecycleScope.launch {
                        runCatching { graph.repository.acknowledgeAllAlerts() }
                    }
                },
                DialogAction("Clear acknowledged", primary = false, dismissFirst = false) {
                    activity.lifecycleScope.launch {
                        runCatching { graph.repository.clearAcknowledgedAlerts() }
                    }
                },
                DialogAction("Close", primary = true),
            ),
            onDismiss = { job?.cancel() },
        ) { c ->
            c.addView(container)
            container.addView(permissionNote)
            container.addView(allowButton)
            container.addView(activeTitle)
            container.addView(activeContainer)
            container.addView(eventsTitle)
            container.addView(eventsContainer)
        }

        job = activity.lifecycleScope.launch {
            launch { graph.coordinator.alerts.collect { list -> renderActive(list) } }
            launch { graph.repository.alertEvents.collect { list -> renderEvents(list) } }
            // Permission can change in system settings while the centre is open; keep the banner honest.
            launch { while (true) { updatePermission(); delay(500L) } }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Vehicle Health
    // ---------------------------------------------------------------------------------------
    fun showVehicleHealth(activity: ComponentActivity, graph: AppGraph, palette: VoltPalette, host: DialogHost) {
        val container = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        var job: Job? = null

        fun rebuild(h: HealthAssessment?) {
            container.removeAllViews()
            val p = palette
            if (h == null) {
                container.addView(Ui.body(activity, p, "No health assessment is available yet. Connect an adapter with the ignition on, and optionally run a DTC scan. The score uses only validated live data and stored trouble codes; categories without information are marked as missing instead of being guessed.", 13f, p.textSecondary))
                return
            }
            val verified = h.verified
            container.addView(Ui.text(activity, p, if (verified) "${h.overall} / 100" else "-- / 100", 40f, when {
                !verified -> p.textSecondary
                h.criticalFaults.isNotEmpty() || h.overall < 50 -> p.critical
                h.overall < 75 -> p.warning
                else -> p.ok
            }, bold = true))
            container.addView(Ui.body(activity, p, "${h.evidenceLabel} · ${h.confidence.label} confidence (${h.confidencePercent}%) · informational only, not a certified mechanical inspection", 12f, p.textSecondary))
            if (h.criticalFaults.isNotEmpty()) {
                val crit = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(activity.dpInt(10), activity.dpInt(8), activity.dpInt(10), activity.dpInt(8))
                    background = Ui.rounded(p.surfaceAlt, activity.dp(12f), p.critical, activity.dpInt(1))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpInt(8) }
                }
                crit.addView(Ui.text(activity, p, "CRITICAL FAULTS — never hidden", 11f, p.critical, bold = true))
                for (f in h.criticalFaults) crit.addView(Ui.body(activity, p, "! $f", 12f, p.textPrimary))
                container.addView(crit)
            }
            container.addView(Ui.sectionTitle(activity, p, "Categories"))
            for (c in h.categories) {
                val scoreColor = when {
                    c.score < 50 -> p.critical
                    c.score < 75 -> p.warning
                    else -> p.ok
                }
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(activity.dpInt(10), activity.dpInt(8), activity.dpInt(10), activity.dpInt(8))
                    background = Ui.rounded(p.surfaceAlt, activity.dp(12f), p.outline, activity.dpInt(1))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpInt(6) }
                }
                card.addView(Ui.text(activity, p, "${c.area.label} · ${if (h.verified) "${c.score}/100" else "not verified"}", 14f, scoreColor, bold = true))
                card.addView(Ui.body(activity, p, "Weight ${c.weight}% of overall score", 11f, p.textSecondary))
                for (f in c.factors) card.addView(Ui.body(activity, p, "• $f", 12f, p.textPrimary))
                for (m in c.missing) card.addView(Ui.body(activity, p, "? Missing: $m", 11f, p.warning))
                container.addView(card)
            }
            if (h.missingInformation.isNotEmpty()) {
                container.addView(Ui.sectionTitle(activity, p, "Missing information"))
                for (m in h.missingInformation) container.addView(Ui.body(activity, p, "? $m", 12f, p.warning))
            }
            if (h.notes.isNotEmpty()) {
                container.addView(Ui.sectionTitle(activity, p, "Notes"))
                for (n in h.notes) container.addView(Ui.body(activity, p, "• $n", 12f, p.textSecondary))
            }
            container.addView(Ui.body(activity, p, h.disclaimer, 11f, p.textSecondary).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpInt(10) }
            })
        }

        rebuild(graph.coordinator.health.value)
        host.show(
            palette, "Vehicle health", wide = true,
            actions = listOf(DialogAction("Close", primary = true)),
            onDismiss = { job?.cancel() },
        ) { c -> c.addView(container) }
        job = activity.lifecycleScope.launch {
            graph.coordinator.health.collect { h -> rebuild(h) }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Garage / vehicles
    // ---------------------------------------------------------------------------------------
    private data class GarageState(val vehicles: List<VehicleEntity>, val activeId: Long)

    private fun vehicleSummary(v: VehicleEntity): String = buildString {
        val identity = if (v.brand.isNotBlank() && v.model.isNotBlank()) {
            "${if (v.modelYear > 0) "${v.modelYear} " else ""}${v.brand} ${v.model}"
        } else v.name
        append("$identity\n")
        val kind = VehicleFuelKind.from(v.fuelKind)
        val fuelLabel = if (kind == VehicleFuelKind.PETROL) "${kind.label} ${v.fuelBlend}" else kind.label
        append("${trimNum(v.displacementCc)} cc · ${v.cylinders} cyl · $fuelLabel · VE ${fmt(v.volumetricEfficiency * 100.0, 0)}% · cal ${fmt(v.calibrationFactor, 2)}\n")
        append("Provenance ${v.catalogueProvenance.ifBlank { "USER_ENTERED" }} · ${v.displacementSource}\n")
        append("Fuel price ${v.currencySymbol}${if (v.fuelPricePerLitre > 0.0) fmt(v.fuelPricePerLitre, 2) else "not set"} · Gauge max ${fmt(v.gaugeMaxLph, 0)} L/h\n")
        append("Coolant ${fmt(v.coolantWarnC, 0)}/${fmt(v.coolantCriticalC, 0)} °C · Voltage ${fmt(v.voltageLowV, 1)}/${fmt(v.voltageHighV, 1)} V · RPM ${fmt(v.rpmHigh, 0)}")
    }

    fun showGarage(activity: ComponentActivity, graph: AppGraph, palette: VoltPalette, host: DialogHost) {
        val p = palette
        val info = Ui.body(activity, p, "Loading garage…", 12f, p.textSecondary)
        val listContainer = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val addButton = Ui.wideButton(activity, p, "Add vehicle", primary = true) {
            showVehicleEditor(activity, graph, palette, host, null)
        }
        var job: Job? = null

        fun useVehicle(v: VehicleEntity) {
            activity.lifecycleScope.launch {
                val ok = runCatching { graph.coordinator.setActiveVehicle(v.id) }.getOrDefault(false)
                if (ok) {
                    toast(activity, "Active vehicle: ${v.name}")
                } else {
                    toast(activity, "Could not switch to ${v.name}; the vehicle no longer exists.")
                }
            }
        }

        fun confirmDelete(v: VehicleEntity, count: Int) {
            if (count <= 1) {
                toast(activity, "At least one vehicle must remain in the garage.")
                return
            }

            host.show(
                p, "Delete vehicle?",
                actions = listOf(
                    DialogAction("Cancel"),
                    DialogAction("Delete vehicle", primary = true) {
                        activity.lifecycleScope.launch {
                            try {
                                val deleted = graph.coordinator.deleteVehicle(v.id)
                                if (deleted) {
                                    toast(activity, "Deleted ${v.name} and its vehicle-specific history.")
                                } else {
                                    toast(activity, "This vehicle could not be deleted. At least one vehicle must remain.")
                                }
                            } catch (e: Exception) {
                                toast(activity, "Could not delete ${v.name}: ${e.message ?: "storage error"}")
                            }
                        }
                    },
                ),
            ) { c ->
                c.addView(Ui.body(activity, p, "Delete “${v.name}”?\n\n• Every trip, refuel, DTC scan, health snapshot, maintenance item, alert event and the current session belonging to this vehicle will be permanently removed.\n• Other vehicles and their history are not touched.\n• If this is the active vehicle, the earliest remaining vehicle becomes active.\n• The last remaining vehicle cannot be deleted.\n\nThis cannot be undone.", 13f, p.textSecondary))
            }
        }

        fun render(state: GarageState) {
            info.text = "Manage vehicles for this device. The active vehicle supplies fuel assumptions and alert thresholds, and scopes History, alerts and reports. Vehicle management is not blocked by vehicle speed."
            info.setTextColor(p.textSecondary)
            addButton.isEnabled = true
            addButton.alpha = 1f
            listContainer.removeAllViews()
            if (state.vehicles.isEmpty()) {
                listContainer.addView(Ui.body(activity, p, "No vehicles stored yet. Add a vehicle to begin.", 12f, p.textSecondary))
                return
            }
            for (v in state.vehicles) {
                val active = v.id == state.activeId
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(activity.dpInt(12), activity.dpInt(10), activity.dpInt(12), activity.dpInt(10))
                    background = Ui.rounded(p.surfaceAlt, activity.dp(14f), if (active) p.accent else p.outline, activity.dpInt(1))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = activity.dpInt(8)
                    }
                }
                card.addView(Ui.text(activity, p, (if (active) "✓ " else "") + v.name, 14f, if (active) p.accent else p.textPrimary, bold = true))
                if (active) card.addView(Ui.text(activity, p, "ACTIVE VEHICLE", 11f, p.ok, bold = true))
                card.addView(Ui.body(activity, p, vehicleSummary(v), 12f, p.textSecondary))
                val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
                if (!active) row.addView(Ui.button(activity, p, "Use", primary = true, enabled = true) { useVehicle(v) })
                row.addView(Ui.button(activity, p, "Edit", primary = false, enabled = true) {
                    showVehicleEditor(activity, graph, palette, host, v)
                })
                row.addView(Ui.button(activity, p, "Delete", primary = false, enabled = state.vehicles.size > 1) {
                    confirmDelete(v, state.vehicles.size)
                })
                card.addView(row)
                listContainer.addView(card)
            }
        }

        host.show(
            p, "Garage — vehicles", wide = true,
            actions = listOf(DialogAction("Close", primary = true)),
            onDismiss = { job?.cancel() },
        ) { c ->
            c.addView(info)
            c.addView(addButton)
            c.addView(listContainer)
        }
        job = activity.lifecycleScope.launch {
            combine(
                graph.repository.vehicles,
                graph.repository.activeVehicleId,
            ) { vehicles, activeId -> GarageState(vehicles, activeId) }
                .collect { state -> render(state) }
        }
    }

    private data class CataloguePick(
        val entry: CatalogueEntry?,
        val manual: Boolean = false,
        val customDisplacement: Boolean = false,
    )

    /** One visible "Fuel type" field; petrol keeps explicit blends, other kinds are honest identity only. */
    private data class FuelTypeOption(val kind: VehicleFuelKind, val blend: FuelBlend?, val label: String) {
        companion object {
            val ALL = listOf(
                FuelTypeOption(VehicleFuelKind.PETROL, FuelBlend.E0, "Petrol — E0"),
                FuelTypeOption(VehicleFuelKind.PETROL, FuelBlend.E10, "Petrol — E10"),
                FuelTypeOption(VehicleFuelKind.PETROL, FuelBlend.E20, "Petrol — E20"),
                FuelTypeOption(VehicleFuelKind.DIESEL, null, "Diesel"),
                FuelTypeOption(VehicleFuelKind.CNG, null, "CNG"),
                FuelTypeOption(VehicleFuelKind.LPG, null, "LPG"),
                FuelTypeOption(VehicleFuelKind.HYBRID, null, "Hybrid"),
                FuelTypeOption(VehicleFuelKind.ELECTRIC, null, "Electric"),
                FuelTypeOption(VehicleFuelKind.OTHER, null, "Other / unspecified"),
            )

            fun indexOf(kind: VehicleFuelKind, blend: FuelBlend?): Int =
                ALL.indexOfFirst { it.kind == kind && (blend == null || it.blend == blend) }
                    .takeIf { it >= 0 }
                    ?: ALL.indexOfFirst { it.kind == VehicleFuelKind.PETROL && it.blend == FuelBlend.E10 }

            fun at(position: Int): FuelTypeOption =
                ALL[position.coerceIn(ALL.indices)]
        }
    }

    /**
     * Hybrid catalogue picker: loads the validated cached provider update when present or the
     * bundled offline asset otherwise. Search covers brand/model/aliases/fuel/year/cc, with
     * popular and recent selections, then the Brand -> Model + Year -> Fuel -> Displacement ->
     * Confirm cascade. Manual entry is always available and no specification is invented.
     */
    private fun pickCatalogueEntry(
        activity: ComponentActivity,
        graph: AppGraph,
        p: VoltPalette,
        host: DialogHost,
        initial: VehicleEntity?,
        onPicked: (CataloguePick) -> Unit,
    ) {
        activity.lifecycleScope.launch {
            val bundle = runCatching { graph.catalogueRepository.current() }.getOrNull()
            if (bundle == null) {
                host.message(p, "Catalogue unavailable", "The bundled offline catalogue could not be read. You can still enter all four setup fields manually.", listOf(DialogAction("Continue manually", true)))
                onPicked(CataloguePick(null, manual = true))
                return@launch
            }
            val recentIds = runCatching { graph.catalogueRepository.recentIds() }.getOrDefault(emptyList())
            val recent = bundle.recentEntries(recentIds)
            showCataloguePicker(activity, graph, p, host, bundle, recent, onPicked)
        }
    }

    private fun showCataloguePicker(
        activity: ComponentActivity,
        graph: AppGraph,
        p: VoltPalette,
        host: DialogHost,
        bundle: CatalogueBundle,
        recent: List<CatalogueEntry>,
        onPicked: (CataloguePick) -> Unit,
    ) {
        val pickerDialogs = ArrayList<AlertDialog>()
        fun track(dialog: AlertDialog): AlertDialog {
            pickerDialogs.add(dialog)
            return dialog
        }
        fun closePicker() {
            for (dialog in pickerDialogs.toList()) runCatching { dialog.dismiss() }
            pickerDialogs.clear()
        }
        fun pickManual() {
            closePicker()
            onPicked(CataloguePick(null, manual = true))
        }
        fun recordAndPick(entry: CatalogueEntry?, pick: CataloguePick) {
            if (entry != null) {
                activity.lifecycleScope.launch { runCatching { graph.catalogueRepository.recordRecent(entry.id) } }
            }
            closePicker()
            onPicked(pick)
        }

        fun confirmEntry(entry: CatalogueEntry) {
            val d = host.show(p, "Add vehicle — confirm", wide = true, actions = listOf(DialogAction("Cancel", true))) { c ->
                c.addView(Ui.text(activity, p, entry.displayName, 15f, p.textPrimary, bold = true))
                val origin = entry.brand.country.ifBlank { "origin not stated" }
                val aliases = if (entry.model.aliases.isNotEmpty()) " · aliases: ${entry.model.aliases.joinToString(", ")}" else ""
                c.addView(Ui.body(activity, p,
                    "Brand: ${entry.brand.name} ($origin)\nModel: ${entry.model.name}$aliases\nYear: ${entry.year} · Fuel: ${entry.variant.fuel} · Displacement: ${entry.variant.cc} cc\nProvenance: ${entry.variant.provenance}${if (entry.variant.source.isNotBlank()) " · source: ${entry.variant.source}" else ""}\nStable ID: ${entry.id}",
                    12f, p.textSecondary))
                c.addView(Ui.body(activity, p, "Catalogue specifications are labelled third-party/compiled unless marked VERIFIED. Confirm against the vehicle's actual engine and fuel; the displacement can be overridden or entered manually.", 11f, p.textSecondary))
                c.addView(Ui.wideButton(activity, p, "Confirm and fill ${entry.year} ${entry.brand.name} ${entry.model.name}", primary = true) {
                    recordAndPick(entry, CataloguePick(entry))
                })
                c.addView(Ui.wideButton(activity, p, "Use identity, enter custom displacement", primary = false) {
                    recordAndPick(entry, CataloguePick(entry, customDisplacement = true))
                })
                c.addView(Ui.wideButton(activity, p, "Enter manually instead", primary = false) { pickManual() })
            }
            track(d)
        }

        fun chooseDisplacement(brandName: String, modelName: String, year: Int, fuel: String) {
            val variants = bundle.variantsFor(brandName, modelName, year).filter { it.fuel.equals(fuel, ignoreCase = true) }
            val d = host.show(p, "Add vehicle — 4/4 Engine displacement", wide = true, actions = listOf(DialogAction("Back", true))) { c ->
                c.addView(Ui.body(activity, p, "$year $brandName $modelName · $fuel", 13f, p.textSecondary))
                c.addView(Ui.body(activity, p, "Pick a catalogue displacement, then confirm provenance on the next step.", 11f, p.textSecondary))
                for (variant in variants) {
                    c.addView(Ui.wideButton(activity, p, "${variant.cc} cc · ${variant.provenance} · ${variant.source}", primary = false) {
                        val entry = bundle.match(brandName, modelName, year, fuel, variant.cc.toDouble())
                        if (entry != null) {
                            confirmEntry(entry)
                        } else {
                            host.message(p, "Catalogue entry unavailable", "That variant could not be resolved safely. Enter the displacement manually instead.", listOf(DialogAction("Enter manually", true) { pickManual() }))
                        }
                    })
                }
                c.addView(Ui.wideButton(activity, p, "Other / custom displacement", primary = true) {
                    val representative = variants.firstOrNull()
                    val entry = representative?.let { bundle.match(brandName, modelName, year, fuel, it.cc.toDouble()) }
                    if (entry != null) recordAndPick(entry, CataloguePick(entry, customDisplacement = true))
                    else pickManual()
                })
            }
            track(d)
        }

        fun chooseFuel(brandName: String, modelName: String, year: Int) {
            val variants = bundle.variantsFor(brandName, modelName, year)
            val d = host.show(p, "Add vehicle — 3/4 Fuel type", wide = true, actions = listOf(DialogAction("Back", true))) { c ->
                c.addView(Ui.body(activity, p, "$year $brandName $modelName", 13f, p.textSecondary))
                val fuels = variants.map { it.fuel }.distinct()
                for (fuel in fuels) c.addView(Ui.wideButton(activity, p, fuel, primary = false) { chooseDisplacement(brandName, modelName, year, fuel) })
                c.addView(Ui.wideButton(activity, p, "Other / enter manually", primary = true) { pickManual() })
            }
            track(d)
        }

        fun chooseModel(brandName: String) {
            val d = host.show(p, "Add vehicle — 2/4 Model + year", wide = true, actions = listOf(DialogAction("Back", true))) { c ->
                val filter = Ui.editText(activity, p, "", "Filter models or aliases (e.g. i20, Dzire)")
                val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                fun renderModels(query: String) {
                    list.removeAllViews()
                    val matches = bundle.modelsMatching(brandName, query)
                    if (matches.isEmpty()) {
                        list.addView(Ui.body(activity, p, "No matching model in this brand. Clear the filter or enter manually.", 12f, p.textSecondary))
                    }
                    for (model in matches) {
                        list.addView(Ui.text(activity, p, model.name + if (model.aliases.isNotEmpty()) " · ${model.aliases.take(2).joinToString(", ")}" else "", 13f, p.accent, bold = true))
                        if (model.bodyStyle.isNotBlank() || model.popularity > 0) {
                            list.addView(Ui.body(activity, p, listOfNotNull(
                                model.bodyStyle.takeIf { it.isNotBlank() }?.replaceFirstChar { it.uppercase() },
                                if (model.popularity > 0) "India popularity $model.popularity/100" else null,
                            ).joinToString(" · "), 10f, p.textSecondary))
                        }
                        val years = model.years.sortedDescending()
                        for (row in years.chunked(6)) {
                            val rowView = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                            for (year in row) {
                                rowView.addView(Ui.button(activity, p, year.toString(), primary = false) { chooseFuel(brandName, model.name, year) })
                            }
                            list.addView(rowView)
                        }
                    }
                }
                filter.addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: android.text.Editable?) { renderModels(s?.toString().orEmpty()) }
                })
                c.addView(filter)
                c.addView(list)
                renderModels("")
                c.addView(Ui.wideButton(activity, p, "Other / enter manually", primary = true) { pickManual() })
            }
            track(d)
        }

        val originText = if (bundle.provider == "volt-bundled") "Bundled offline catalogue" else "Cached validated catalogue update (${bundle.provider})"
        val metaLine = buildString {
            append(originText)
            if (bundle.version.isNotBlank()) append(" · v${bundle.version}")
            if (bundle.updatedAt.isNotBlank()) append(" · ${bundle.updatedAt}")
            append(" · ${bundle.brands.size} brands / ${bundle.brands.sumOf { it.models.size }} models / ${bundle.entries.size} entries")
        }
        val searchField = Ui.editText(activity, p, "", "Search brand, model or alias (e.g. i20 PB, Swift, Nexon)")
        val results = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        fun renderResults(query: String) {
            results.removeAllViews()
            val q = query.trim()
            if (q.isNotEmpty()) {
                val found = bundle.search(q, 40)
                results.addView(Ui.text(activity, p, "SEARCH RESULTS (${found.size})", 11f, p.accent, bold = true).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = activity.dpInt(8); bottomMargin = activity.dpInt(4)
                    }
                })
                if (found.isEmpty()) {
                    results.addView(Ui.body(activity, p, "No catalogue match for “$q”. Try an alias (for example “i20 PB” or “Dzire”), browse brands below, or enter manually. No entry is fabricated.", 12f, p.textSecondary))
                }
                for (entry in found) {
                    results.addView(Ui.wideButton(activity, p, "${entry.displayName} · ${entry.variant.provenance}", primary = false) {
                        confirmEntry(entry)
                    })
                }
                results.addView(Ui.wideButton(activity, p, "Show all brands", primary = false) { searchField.setText("") })
                return
            }
            if (recent.isNotEmpty()) {
                results.addView(Ui.text(activity, p, "RECENT", 11f, p.accent, bold = true).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpInt(8); bottomMargin = activity.dpInt(4) }
                })
                for (entry in recent) {
                    results.addView(Ui.wideButton(activity, p, "${entry.displayName} · ${entry.variant.provenance}", primary = false) { confirmEntry(entry) })
                }
            }
            val popular = bundle.popularEntries(10)
            if (popular.isNotEmpty()) {
                results.addView(Ui.text(activity, p, "POPULAR IN INDIA", 11f, p.accent, bold = true).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpInt(8); bottomMargin = activity.dpInt(4) }
                })
                for (entry in popular) {
                    results.addView(Ui.wideButton(activity, p, "${entry.displayName} · ${entry.variant.provenance}", primary = false) { confirmEntry(entry) })
                }
            }
            results.addView(Ui.text(activity, p, "ALL BRANDS (${bundle.brands.size}) · INDIA FIRST", 11f, p.accent, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpInt(8); bottomMargin = activity.dpInt(4) }
            })
            results.addView(Ui.body(activity, p, "Cascade: Brand → Model + Year → Fuel type → Engine displacement → Confirm. Specifications keep their provenance label; nothing is fetched by VIN and no network is needed for the bundled catalogue.", 11f, p.textSecondary))
            for (brand in bundle.brands) {
                results.addView(Ui.wideButton(activity, p, "${brand.name}${if (brand.country.isNotBlank()) " · ${brand.country}" else ""} (${brand.models.size} models)", primary = false) {
                    chooseModel(brand.name)
                })
            }
        }
        searchField.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { renderResults(s?.toString().orEmpty()) }
        })
        val rootDialog = host.show(p, "Add vehicle — choose from catalogue", wide = true, actions = listOf(DialogAction("Close", true))) { c ->
            c.addView(Ui.text(activity, p, metaLine, 12f, p.textPrimary, bold = true))
            c.addView(Ui.body(activity, p, "Searchable hybrid catalogue: validated optional updates cached on-device when present, otherwise the bundled offline catalogue. Specifications are third-party/compiled unless labelled VERIFIED; always confirm against the vehicle's actual engine and fuel. No account, VIN lookup or mandatory network is used.", 11f, p.textSecondary))
            c.addView(fieldLabel(activity, p, "Search"))
            c.addView(searchField)
            c.addView(results)
            c.addView(Ui.wideButton(activity, p, "Other / enter manually", primary = true) { pickManual() })
            renderResults("")
        }
        track(rootDialog)
        rootDialog.show()
    }

    /** Shows current catalogue provenance and performs an explicit, optional HTTPS refresh. */
    fun showCatalogueUpdate(activity: ComponentActivity, graph: AppGraph, palette: VoltPalette, host: DialogHost) {
        val p = palette
        activity.lifecycleScope.launch {
            val current = runCatching { graph.catalogueRepository.current() }.getOrNull()
            val cachedAt = runCatching { graph.catalogueRepository.cachedUpdatedAtMs() }.getOrNull()
            val recentIds = runCatching { graph.catalogueRepository.recentIds() }.getOrDefault(emptyList())
            host.show(p, "Vehicle catalogue update", wide = true, actions = listOf(DialogAction("Close", primary = true))) { c ->
                val origin = when {
                    current == null -> "Bundled catalogue unavailable"
                    current.provider == "volt-bundled" -> "Bundled offline catalogue"
                    else -> "Cached validated provider update"
                }
                c.addView(Ui.body(activity, p, buildString {
                    append("Current source: $origin\n")
                    append("Provider: ${current?.provider ?: "--"} · version ${current?.version?.ifBlank { "--" } ?: "--"} · schema ${current?.schema ?: "--"}\n")
                    append("Updated: ${current?.updatedAt?.ifBlank { "--" } ?: "--"}")
                    if (cachedAt != null) append(" · cached ${Ui.formatDate(cachedAt)} ${Ui.formatTimeOnly(cachedAt)}")
                    append("\nContents: ${current?.brands?.size ?: 0} brands · ${current?.brands?.sumOf { it.models.size } ?: 0} models · ${current?.entries?.size ?: 0} entries")
                }, 12f, p.textSecondary))
                c.addView(Ui.body(activity, p, "Updates are optional and run only when you tap Refresh. The URL must be HTTPS; payloads are capped at 2 MB and validated for schema v1–v2, provenance and unique stable IDs before being cached in Room. Failed or invalid updates never replace the bundled offline catalogue.", 12f, p.textSecondary))
                val urlField = Ui.editText(activity, p, "", "HTTPS catalogue URL (your optional provider)")
                c.addView(fieldLabel(activity, p, "Update URL"))
                c.addView(urlField)
                val status = Ui.body(activity, p, "Recent catalogue selections cached: ${recentIds.size}", 12f, p.textSecondary).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpInt(8) }
                }
                c.addView(Ui.wideButton(activity, p, "Refresh from HTTPS provider (validate & cache)", primary = true) {
                    val url = urlField.text.toString().trim()
                    status.text = "Fetching and validating…"
                    activity.lifecycleScope.launch {
                        when (val result = graph.catalogueRepository.refresh(url)) {
                            is CatalogueUpdateResult.Updated -> status.text = "Updated and cached: ${result.bundle.brands.size} brands / ${result.bundle.entries.size} entries (${result.bundle.provider} ${result.bundle.version}). The bundled fallback remains available."
                            CatalogueUpdateResult.NoProvider -> status.text = "Enter an HTTPS catalogue URL first. The bundled offline catalogue remains in use."
                            is CatalogueUpdateResult.Failed -> status.text = "${result.message} The previous or bundled catalogue is unchanged."
                        }
                    }
                })
                c.addView(status)
                c.addView(Ui.body(activity, p, "The bundled catalogue is always the offline fallback. Catalogue updates never modify or delete your vehicles, trips or history.", 11f, p.textSecondary))
            }
        }
    }

    /** Public so GARAGE and empty-state actions reuse the exact same vehicle editor. */
    fun showVehicleEditor(activity: ComponentActivity, graph: AppGraph, palette: VoltPalette, host: DialogHost, existing: VehicleEntity?) {
        val p = palette
        val now = System.currentTimeMillis()
        val initial = existing ?: VehicleEntity(name = "", profileId = "custom", createdAtMs = now, updatedAtMs = now)
        // Only four primary fields (brand, model + year, fuel type, displacement) are shown by
        // default; the legacy calculation assumptions live in the collapsible advanced section.
        val brandField = Ui.editText(activity, p, initial.brand, "Brand (e.g. Maruti Suzuki)")
        val modelField = Ui.editText(activity, p, initial.model, "Model (e.g. Swift)")
        val yearField = Ui.editText(activity, p, if (initial.modelYear > 0) initial.modelYear.toString() else "", "Model year (e.g. 2019)", numeric = true)
        val dispField = Ui.editText(activity, p, if (existing != null) trimNum(initial.displacementCc) else "", "Engine displacement (cc)", decimal = true)
        val initialKind = VehicleFuelKind.from(initial.fuelKind)
        val initialBlend = FuelBlend.entries.firstOrNull { it.name == initial.fuelBlend } ?: FuelBlend.E10
        val fuelSpinner = Ui.spinner(
            activity, p, FuelTypeOption.ALL.map { it.label },
            FuelTypeOption.indexOf(initialKind, initialBlend),
        )

        val nameField = Ui.editText(activity, p, initial.name, "Vehicle name (optional — generated from year, brand, model)")
        val cylField = Ui.editText(activity, p, initial.cylinders.toString(), "Cylinders (1–16)", numeric = true)
        val veField = Ui.editText(activity, p, trimNum(Math.round(initial.volumetricEfficiency * 1000.0) / 10.0), "Volumetric efficiency % (40–120)", decimal = true)
        val calField = Ui.editText(activity, p, trimNum(initial.calibrationFactor), "Consumption calibration (0.80–1.20, 1.00 = none)", decimal = true)
        val priceField = Ui.editText(activity, p, if (initial.fuelPricePerLitre > 0) trimNum(initial.fuelPricePerLitre) else "", "Fuel price per litre (0 = not estimated)", decimal = true)
        val currencyField = Ui.editText(activity, p, initial.currencySymbol, "Currency symbol (up to 4 chars)")
        val gaugeField = Ui.editText(activity, p, trimNum(initial.gaugeMaxLph), "Gauge maximum L/h (5–100)", decimal = true)
        val coolantWarnField = Ui.editText(activity, p, trimNum(initial.coolantWarnC), "Coolant warning °C (60–130)", decimal = true)
        val coolantCritField = Ui.editText(activity, p, trimNum(initial.coolantCriticalC), "Coolant critical °C (70–150)", decimal = true)
        val voltageLowField = Ui.editText(activity, p, trimNum(initial.voltageLowV), "Voltage low V (5–20)", decimal = true)
        val voltageHighField = Ui.editText(activity, p, trimNum(initial.voltageHighV), "Voltage high V (5–20)", decimal = true)
        val rpmField = Ui.editText(activity, p, trimNum(initial.rpmHigh), "RPM warning (1000–12000)", numeric = true)
        val error = errorLine(activity, p)
        var dialogRef: AlertDialog? = null
        var catalogueState = Triple(initial.catalogueVehicleId, initial.catalogueProvenance.ifBlank { "USER_ENTERED" }, initial.catalogueSource)
        var catalogueCcState = initial.catalogueDisplacementCc
        var dispSourceState = initial.displacementSource.ifBlank { "USER_ENTERED" }
        var customState = initial.isCustom

        fun parse(field: EditText): Double? = field.text.toString().trim().replace(',', '.').toDoubleOrNull()

        dialogRef = host.show(
            p, if (existing == null) "Add vehicle" else "Edit vehicle", wide = true,
            actions = listOf(
                DialogAction("Cancel"),
                DialogAction(if (existing == null) "Add vehicle" else "Save vehicle", primary = true, dismissFirst = false) {

                    val brand = brandField.text.toString().trim().ifBlank { "Other" }.take(40)
                    val model = modelField.text.toString().trim().ifBlank { "Other" }.take(40)
                    val year = yearField.text.toString().trim().toIntOrNull() ?: 0
                    val nameInput = nameField.text.toString().trim()
                    val name = nameInput.ifBlank {
                        (listOf(year.takeIf { it > 0 }?.toString(), brand, model).filterNotNull().joinToString(" ")).take(80)
                    }
                    val disp = parse(dispField)
                    val cyl = cylField.text.toString().trim().toIntOrNull()
                    val ve = parse(veField)?.let { it / 100.0 }
                    val cal = parse(calField)
                    val price = priceField.text.toString().trim().let { if (it.isEmpty()) 0.0 else it.replace(',', '.').toDoubleOrNull() }
                    val currency = currencyField.text.toString().trim().ifBlank { "₹" }.take(4)
                    val gauge = parse(gaugeField)
                    val cWarn = parse(coolantWarnField)
                    val cCrit = parse(coolantCritField)
                    val vLow = parse(voltageLowField)
                    val vHigh = parse(voltageHighField)
                    val rpmHigh = parse(rpmField)
                    val fuelOption = FuelTypeOption.at(fuelSpinner.selectedItemPosition)
                    val electricWithoutDisplacement = fuelOption.kind == VehicleFuelKind.ELECTRIC && (disp == 0.0 || disp == null)
                    val problem = when {
                        name.isEmpty() -> "Vehicle name could not be generated — enter brand/model or a name."
                        name.length > 80 -> "Vehicle name must be 80 characters or fewer."
                        year != 0 && year !in 1900..2100 -> "Model year must be between 1900 and 2100 (or blank)."
                        disp == null || (!SettingsValidator.validDisplacement(disp) && !electricWithoutDisplacement) ->
                            "Displacement must be between 50 and 10000 cc (0 is allowed for Electric vehicles)."
                        cyl == null || !SettingsValidator.validCylinders(cyl) -> "Cylinders must be a whole number from 1 to 16."
                        ve == null || !SettingsValidator.validVe(ve) -> "Volumetric efficiency must be between 40 and 120%."
                        cal == null || !SettingsValidator.validCalibration(cal) -> "Consumption calibration must be between 0.80 and 1.20 (−20% to +20%)."
                        price == null || !SettingsValidator.validPrice(price) -> "Fuel price must be between 0 and 1000 (or blank for 0)."
                        gauge == null || !SettingsValidator.validGaugeMax(gauge) -> "Gauge maximum must be between 5 and 100 L/h."
                        cWarn == null || !SettingsValidator.validCoolantWarn(cWarn) -> "Coolant warning must be between 60 and 130 °C."
                        cCrit == null || !SettingsValidator.validCoolantCritical(cCrit) -> "Coolant critical must be between 70 and 150 °C."
                        cCrit <= cWarn -> "Coolant critical must be above the coolant warning threshold."
                        vLow == null || !SettingsValidator.validVoltage(vLow) -> "Voltage low must be between 5 and 20 V."
                        vHigh == null || !SettingsValidator.validVoltage(vHigh) -> "Voltage high must be between 5 and 20 V."
                        vHigh <= vLow -> "Voltage high must be above voltage low."
                        rpmHigh == null || !SettingsValidator.validRpmHigh(rpmHigh) -> "RPM warning must be between 1000 and 12000."
                        else -> null
                    }
                    if (problem != null) {
                        revealError(activity, error, problem, p.critical)
                        return@DialogAction
                    }
                    val finalDisp = disp ?: 0.0
                    val blend = fuelOption.blend ?: FuelBlend.E10
                    activity.lifecycleScope.launch {
                        try {
                            val stamp = System.currentTimeMillis()
                            val base = existing ?: VehicleEntity(name = name, profileId = "custom", createdAtMs = stamp)
                            val vehicle = base.copy(
                                name = name, displacementCc = finalDisp, cylinders = cyl!!,
                                fuelBlend = blend.name, fuelKind = fuelOption.kind.name,
                                brand = brand, model = model, modelYear = year,
                                catalogueVehicleId = catalogueState.first,
                                catalogueProvenance = catalogueState.second.ifBlank { "USER_ENTERED" },
                                catalogueSource = catalogueState.third,
                                isCustom = customState || catalogueState.first.isBlank(),
                                displacementSource = dispSourceState,
                                catalogueDisplacementCc = catalogueCcState,
                                volumetricEfficiency = ve!!, calibrationFactor = cal!!,
                                fuelPricePerLitre = price!!, currencySymbol = currency,
                                gaugeMaxLph = gauge!!, coolantWarnC = cWarn!!, coolantCriticalC = cCrit!!,
                                voltageLowV = vLow!!, voltageHighV = vHigh!!, rpmHigh = rpmHigh!!,
                                updatedAtMs = stamp,
                            )
                            if (existing == null) graph.repository.addVehicle(vehicle)
                            else graph.repository.updateVehicle(vehicle)
                            if (existing == null || existing.id == graph.repository.activeVehicleId.value) {
                                graph.coordinator.reloadActiveVehicle()
                            }
                            dialogRef?.dismiss()
                            toast(activity, if (existing == null) "Vehicle added: $name" else "Vehicle updated: $name")
                        } catch (e: Exception) {
                            revealError(activity, error, "Could not save vehicle: ${e.message ?: "storage error"}", p.critical)
                        }
                    }
                },
            ),
        ) { c ->
            c.addView(Ui.body(activity, p, if (existing == null) "Four primary fields: Brand, Model + Year, Fuel Type and Engine Displacement. Pick from the offline catalogue or enter manually. Each vehicle's trips, scans and settings stay isolated." else "Edit this vehicle's identity. Existing history and other vehicles are not changed.", 12f, p.textSecondary))
            c.addView(Ui.wideButton(
                activity, p,
                if (initial.catalogueVehicleId.isNotBlank()) "Restore from offline catalogue (searchable)…"
                else "Choose from offline catalogue (searchable)…",
                primary = false,
            ) {
                pickCatalogueEntry(activity, graph, p, host, initial) { pick ->
                    val entry = pick.entry
                    if (entry != null) {
                        brandField.setText(entry.brand.name)
                        modelField.setText(entry.model.name)
                        yearField.setText(entry.year.toString())
                        nameField.setText(entry.displayName)
                        val kind = VehicleFuelKind.fromCatalogue(entry.variant.fuel)
                        fuelSpinner.setSelection(
                            FuelTypeOption.indexOf(kind, if (kind == VehicleFuelKind.PETROL) FuelBlend.E10 else null)
                        )
                        catalogueState = Triple(entry.id, entry.variant.provenance, entry.variant.source)
                        if (pick.customDisplacement) {
                            catalogueCcState = 0.0
                            dispSourceState = "USER_ENTERED"
                            customState = true
                            toast(activity, "Catalogue identity restored — enter the actual engine displacement.")
                        } else {
                            dispField.setText(entry.variant.cc.toString())
                            catalogueCcState = entry.variant.cc.toDouble()
                            dispSourceState = "CATALOGUE"
                            customState = false
                            toast(activity, "Catalogue selection: ${entry.displayName}")
                        }
                    } else if (pick.manual) {
                        customState = true
                        dispSourceState = "USER_ENTERED"
                        catalogueState = Triple("", "USER_ENTERED", "")
                        catalogueCcState = 0.0
                        toast(activity, "Manual entry: fill the four primary fields.")
                    }
                }
            })
            c.addView(fieldLabel(activity, p, "1. Brand")); c.addView(brandField)
            c.addView(fieldLabel(activity, p, "2. Model")); c.addView(modelField)
            c.addView(fieldLabel(activity, p, "2. Model year")); c.addView(yearField)
            c.addView(fieldLabel(activity, p, "3. Fuel type")); c.addView(fuelSpinner)
            c.addView(Ui.body(activity, p, "Non-petrol kinds are stored as vehicle identity; fuel-rate calculation is petrol-only until validated type-specific models exist.", 11f, p.textSecondary))
            c.addView(fieldLabel(activity, p, "4. Engine displacement (cc)")); c.addView(dispField)

            val advanced = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
            advanced.addView(fieldLabel(activity, p, "Vehicle name (optional)")); advanced.addView(nameField)
            advanced.addView(fieldLabel(activity, p, "Cylinders")); advanced.addView(cylField)
            advanced.addView(fieldLabel(activity, p, "Volumetric efficiency (%)")); advanced.addView(veField)
            advanced.addView(fieldLabel(activity, p, "Consumption calibration (0.80–1.20; MAF/speed-density only, never PID 5E)")); advanced.addView(calField)
            advanced.addView(fieldLabel(activity, p, "Price per litre (0 or blank = cost not estimated)")); advanced.addView(priceField)
            advanced.addView(fieldLabel(activity, p, "Currency symbol")); advanced.addView(currencyField)
            advanced.addView(fieldLabel(activity, p, "Gauge maximum (L/h)")); advanced.addView(gaugeField)
            advanced.addView(fieldLabel(activity, p, "Coolant warning (°C)")); advanced.addView(coolantWarnField)
            advanced.addView(fieldLabel(activity, p, "Coolant critical (°C)")); advanced.addView(coolantCritField)
            advanced.addView(fieldLabel(activity, p, "Charging voltage low (V)")); advanced.addView(voltageLowField)
            advanced.addView(fieldLabel(activity, p, "Charging voltage high (V)")); advanced.addView(voltageHighField)
            advanced.addView(fieldLabel(activity, p, "Engine speed warning (rpm)")); advanced.addView(rpmField)
            val advancedToggle = Ui.wideButton(activity, p, "Advanced assumptions (VE, calibration, thresholds) ▾", primary = false) {
                advanced.visibility = if (advanced.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            }
            c.addView(advancedToggle)
            c.addView(advanced)
            c.addView(error)
        }
    }

    // ---------------------------------------------------------------------------------------
    // Settings
    // ---------------------------------------------------------------------------------------
    fun showSettings(activity: ComponentActivity, graph: AppGraph, palette: VoltPalette, host: DialogHost) {
        val s = graph.settingsStore.settings.value
        // 2.1.0: vehicle/settings editing is not blocked by speed.
        val fieldsEnabled = true
        val p = palette

        val nameField = Ui.editText(activity, p, s.vehicleName, "Vehicle name").apply { isEnabled = fieldsEnabled; alpha = if (fieldsEnabled) 1f else 0.5f }
        val dispField = Ui.editText(activity, p, trimNum(s.displacementCc), "Displacement (cc)", decimal = true).apply { isEnabled = fieldsEnabled; alpha = if (fieldsEnabled) 1f else 0.5f }
        val cylField = Ui.editText(activity, p, s.cylinders.toString(), "Cylinders", numeric = true).apply { isEnabled = fieldsEnabled; alpha = if (fieldsEnabled) 1f else 0.5f }
        val blends = FuelBlend.entries
        val blendSpinner = Ui.spinner(activity, p, blends.map { it.label }, blends.indexOf(s.fuelBlend), fieldsEnabled)
        val veField = Ui.editText(activity, p, trimNum(Math.round(s.volumetricEfficiency * 1000.0) / 10.0), "Volumetric efficiency % (40–120)", decimal = true).apply { isEnabled = fieldsEnabled; alpha = if (fieldsEnabled) 1f else 0.5f }
        val calLabel = Ui.text(activity, p, "", 12f, p.textPrimary, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpInt(6) }
            fontFeatureSettings = "tnum"
        }
        val calSlider = SeekBar(activity).apply {
            max = 40
            progress = ((s.calibrationFactor - 0.80) * 100.0).toInt().coerceIn(0, 40)
            progressTintList = android.content.res.ColorStateList.valueOf(p.accent)
            thumbTintList = android.content.res.ColorStateList.valueOf(p.accent)
            contentDescription = "Consumption calibration from minus 20 to plus 20 percent"
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = activity.dpInt(2)
            }
        }
        fun sliderValue(): Double = 0.80 + calSlider.progress / 100.0
        fun refreshCalLabel() {
            val v = sliderValue()
            val pct = Math.round((v - 1.0) * 100.0)
            calLabel.text = "Fuel calibration: ${if (pct > 0) "+" else ""}$pct%  (${String.format(Locale.US, "%.2f", v)}×; applies to MAF/speed-density only, never PID 5E)"
        }
        calSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) { refreshCalLabel() }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        refreshCalLabel()
        val tankField = Ui.editText(activity, p, trimNum(s.tankCapacityL), "Tank capacity in litres (default 45, 20–150)", decimal = true)
        val priceField = Ui.editText(activity, p, if (s.fuelPricePerLitre > 0) trimNum(s.fuelPricePerLitre) else "", "Fuel price per litre (0 = cost not estimated)", decimal = true).apply { isEnabled = fieldsEnabled; alpha = if (fieldsEnabled) 1f else 0.5f }
        val currencyField = Ui.editText(activity, p, s.currencySymbol, "Currency symbol (up to 4 chars)").apply { isEnabled = fieldsEnabled; alpha = if (fieldsEnabled) 1f else 0.5f }
        val gaugeField = Ui.editText(activity, p, trimNum(s.gaugeMaxLph), "Gauge maximum L/h (5–100)", decimal = true).apply { isEnabled = fieldsEnabled; alpha = if (fieldsEnabled) 1f else 0.5f }
        val coolantWarnField = Ui.editText(activity, p, trimNum(s.coolantWarnC), "Coolant warning °C (60–130)", decimal = true).apply { isEnabled = fieldsEnabled; alpha = if (fieldsEnabled) 1f else 0.5f }
        val coolantCritField = Ui.editText(activity, p, trimNum(s.coolantCriticalC), "Coolant critical °C (70–150)", decimal = true).apply { isEnabled = fieldsEnabled; alpha = if (fieldsEnabled) 1f else 0.5f }
        val voltageLowField = Ui.editText(activity, p, trimNum(s.voltageLowV), "Voltage low V (5–20)", decimal = true).apply { isEnabled = fieldsEnabled; alpha = if (fieldsEnabled) 1f else 0.5f }
        val voltageHighField = Ui.editText(activity, p, trimNum(s.voltageHighV), "Voltage high V (5–20)", decimal = true).apply { isEnabled = fieldsEnabled; alpha = if (fieldsEnabled) 1f else 0.5f }
        val rpmField = Ui.editText(activity, p, trimNum(s.rpmHigh), "RPM warning (1000–12000)", numeric = true).apply { isEnabled = fieldsEnabled; alpha = if (fieldsEnabled) 1f else 0.5f }
        val error = errorLine(activity, p)
        var dialogRef: AlertDialog? = null

        fun parse(field: EditText): Double? = field.text.toString().trim().replace(',', '.').toDoubleOrNull()

        val modeRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val accentRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val dashboardRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        lateinit var railButton: Button
        fun refreshAppearance() {
            val currentSettings = graph.settingsStore.settings.value
            modeRow.removeAllViews()
            for (mode in ThemeMode.entries) {
                val selected = currentSettings.themeMode == mode
                modeRow.addView(Ui.button(activity, p, if (selected) "${mode.label} ✓" else mode.label, primary = selected) {
                    graph.themeController.setMode(mode)
                    refreshAppearance()
                    toast(activity, "Display mode: ${mode.label}")
                })
            }
            accentRow.removeAllViews()
            for (accent in com.volt.autoscan.AccentChoice.entries) {
                val selected = currentSettings.accentChoice == accent
                accentRow.addView(Ui.button(activity, p, if (selected) "${accent.label} ✓" else accent.label, primary = selected) {
                    graph.settingsStore.setAccentChoice(accent)
                    refreshAppearance()
                    toast(activity, "Accent: ${accent.label}")
                })
            }
            dashboardRow.removeAllViews()
            for (style in DashboardStyle.entries) {
                val selected = currentSettings.dashboardStyle == style
                dashboardRow.addView(Ui.button(activity, p, if (selected) "${style.label} ✓" else style.label, primary = selected) {
                    graph.settingsStore.setDashboardStyle(style)
                    refreshAppearance()
                    toast(activity, "Dashboard style: ${style.label}")
                })
            }
            val currentSide = currentSettings.railSide
            val nextSide = if (currentSide == RailSide.RIGHT) RailSide.LEFT else RailSide.RIGHT
            railButton.text = "Navigation rail: ${currentSide.label} — switch to ${nextSide.label}"
        }
        railButton = Ui.wideButton(activity, p, "", primary = false) {
            val nextSide = if (graph.settingsStore.settings.value.railSide == RailSide.RIGHT) RailSide.LEFT else RailSide.RIGHT
            graph.settingsStore.setRailSide(nextSide)
            refreshAppearance()
            toast(activity, "Rail moved to ${nextSide.label}")
        }
        refreshAppearance()
        val demoCheck = Ui.checkBox(activity, p, "Demo Mode — isolated simulation, no vehicle data, never writes Room", graph.settingsStore.settings.value.demoMode).apply {
            setOnCheckedChangeListener { _, checked ->
                graph.settingsStore.setDemoMode(checked)
                toast(activity, if (checked) "DEMO MODE on — simulated values only, nothing saved" else "DEMO MODE off")
            }
        }
        val chimeCheck = Ui.checkBox(activity, p, "Alert chime on new critical/warning alert", graph.settingsStore.settings.value.alertChime).apply {
            setOnCheckedChangeListener { _, checked ->
                graph.settingsStore.setAlertSound(checked, graph.settingsStore.settings.value.alertMuted)
            }
        }
        val muteCheck = Ui.checkBox(activity, p, "Mute alert chime (banner and notifications still appear)", graph.settingsStore.settings.value.alertMuted).apply {
            setOnCheckedChangeListener { _, checked ->
                graph.settingsStore.setAlertSound(graph.settingsStore.settings.value.alertChime, checked)
            }
        }

        val contentBuilder: (LinearLayout) -> Unit = { c ->
            c.addView(Ui.body(activity, p, "Vehicle and fuel fields are editable. Vehicle management is not blocked by speed; use care when editing while parked/stationary.", 12f, p.textSecondary))
            c.addView(Ui.body(activity, p, "Active fuel kind: ${s.fuelKind.label}. The petrol blend below only affects petrol calculations; non-petrol kinds report fuel rate as unavailable rather than applying petrol assumptions. Use Garage to change the vehicle identity or kind.", 11f, p.textSecondary))

            c.addView(Ui.sectionTitle(activity, p, "Vehicle & fuel assumptions"))
            c.addView(Ui.wideButton(activity, p, "Garage — add, edit, switch or delete vehicles…", primary = false) {
                showGarage(activity, graph, palette, host)
            })
            c.addView(fieldLabel(activity, p, "Vehicle name"))
            c.addView(nameField)
            c.addView(fieldLabel(activity, p, "Engine displacement (cc)"))
            c.addView(dispField)
            c.addView(fieldLabel(activity, p, "Cylinders"))
            c.addView(cylField)
            c.addView(fieldLabel(activity, p, "Fuel blend"))
            c.addView(blendSpinner)
            c.addView(fieldLabel(activity, p, "Volumetric efficiency (%) — internal assumption, stored separately from fuel blend AFR"))
            c.addView(veField)
            c.addView(fieldLabel(activity, p, "Fuel calibration — MAF and speed-density only, never ECU PID 5E"))
            c.addView(calLabel)
            c.addView(calSlider)
            c.addView(fieldLabel(activity, p, "Tank capacity (L) — used for remaining range estimate"))
            c.addView(tankField)

            c.addView(Ui.sectionTitle(activity, p, "Fuel price"))
            c.addView(fieldLabel(activity, p, "Price per litre"))
            c.addView(priceField)
            c.addView(fieldLabel(activity, p, "Currency symbol"))
            c.addView(currencyField)

            c.addView(Ui.sectionTitle(activity, p, "Gauge & passive alert thresholds"))
            c.addView(fieldLabel(activity, p, "Gauge maximum (L/h)"))
            c.addView(gaugeField)
            c.addView(fieldLabel(activity, p, "Coolant warning (°C)"))
            c.addView(coolantWarnField)
            c.addView(fieldLabel(activity, p, "Coolant critical (°C)"))
            c.addView(coolantCritField)
            c.addView(fieldLabel(activity, p, "Charging voltage low (V)"))
            c.addView(voltageLowField)
            c.addView(fieldLabel(activity, p, "Charging voltage high (V)"))
            c.addView(voltageHighField)
            c.addView(fieldLabel(activity, p, "Engine speed warning (rpm)"))
            c.addView(rpmField)


            c.addView(Ui.sectionTitle(activity, p, "Appearance (applies immediately, even while driving)"))
            c.addView(Ui.body(activity, p, "Royal Obsidian NIGHT: canvas #070B14, cards #0F172A, borders #1E293B, champagne-gold #D4AF37 (default) or Electric Sapphire #38BDF8. DAY: canvas #F1F5F9, white cards, #CBD5E1 borders, #0F172A text. STEALTH: fixed #030508 with muted Deep Sapphire #1E3A8A and no bright white; wakes for alerts.", 12f, p.textSecondary))
            c.addView(modeRow)
            c.addView(fieldLabel(activity, p, "Accent"))
            c.addView(accentRow)
            c.addView(railButton)
            c.addView(Ui.sectionTitle(activity, p, "Dashboard & Demo Mode"))
            c.addView(fieldLabel(activity, p, "DRIVE dashboard style"))
            c.addView(dashboardRow)
            c.addView(Ui.body(activity, p, "Royal Micro-Meters shows arc gauges for RPM, Coolant, Voltage and Engine Load; Minimal Numbers shows the large tabular numeric fallback only.", 11f, p.textSecondary))
            c.addView(demoCheck)
            c.addView(Ui.body(activity, p, "DEMO MODE produces clearly badged simulated telemetry with default assumptions. It ignores the vehicle profile, never writes trips, alerts, health snapshots or scans to Room, and disables real diagnostic scans until switched off.", 11f, p.warning))
            c.addView(Ui.sectionTitle(activity, p, "Alert sound"))
            c.addView(chimeCheck)
            c.addView(muteCheck)
            val remembered = s.lastAdapterTarget()
            val rememberedText = remembered?.let { "${it.displayName} — ${it.kind.label}" } ?: "none remembered"
            c.addView(Ui.body(activity, p, "Adapter: $rememberedText · auto-reconnect on launch: ${if (s.autoReconnect) "on" else "off"}. Background monitoring runs as a foreground service while connected; Android may still stop it under some OEM battery policies.", 11f, p.textSecondary))
            c.addView(Ui.wideButton(activity, p, "About & vehicle profile (facts vs assumptions)…", primary = false) {
                showAbout(activity, graph, p, host)
            })
            c.addView(error)
        }

        dialogRef = host.show(
            p, "Settings", wide = true,
            actions = listOf(
                DialogAction("Cancel"),
                DialogAction("Save settings", primary = true, dismissFirst = false) {
                    val name = nameField.text.toString().trim()
                    val disp = parse(dispField)
                    val cyl = cylField.text.toString().trim().toIntOrNull()
                    val ve = parse(veField)?.let { it / 100.0 }
                    val cal = sliderValue()
                    val tank = parse(tankField)
                    val price = priceField.text.toString().trim().let { if (it.isEmpty()) 0.0 else it.replace(',', '.').toDoubleOrNull() }
                    val currency = currencyField.text.toString().trim().ifBlank { "₹" }.take(4)
                    val gauge = parse(gaugeField)
                    val cWarn = parse(coolantWarnField)
                    val cCrit = parse(coolantCritField)
                    val vLow = parse(voltageLowField)
                    val vHigh = parse(voltageHighField)
                    val rpmHigh = parse(rpmField)
                    val problem = when {
                        name.isEmpty() -> "Vehicle name cannot be empty."
                        disp == null || !SettingsValidator.validDisplacement(disp) -> "Displacement must be between 50 and 10000 cc."
                        cyl == null || !SettingsValidator.validCylinders(cyl) -> "Cylinders must be a whole number from 1 to 16."
                        ve == null || !SettingsValidator.validVe(ve) -> "Volumetric efficiency must be between 40 and 120%."
                        !SettingsValidator.validCalibration(cal) -> "Fuel calibration must be between 0.80 and 1.20 (−20% to +20%)."
                        tank == null || !SettingsValidator.validTankCapacity(tank) -> "Tank capacity must be between 20 and 150 litres (default 45)."
                        price == null || !SettingsValidator.validPrice(price) -> "Fuel price must be between 0 and 1000 (or blank for 0)."
                        gauge == null || !SettingsValidator.validGaugeMax(gauge) -> "Gauge maximum must be between 5 and 100 L/h."
                        cWarn == null || !SettingsValidator.validCoolantWarn(cWarn) -> "Coolant warning must be between 60 and 130 °C."
                        cCrit == null || !SettingsValidator.validCoolantCritical(cCrit) -> "Coolant critical must be between 70 and 150 °C."
                        cCrit <= cWarn -> "Coolant critical must be above the coolant warning threshold."
                        vLow == null || !SettingsValidator.validVoltage(vLow) -> "Voltage low must be between 5 and 20 V."
                        vHigh == null || !SettingsValidator.validVoltage(vHigh) -> "Voltage high must be between 5 and 20 V."
                        vHigh <= vLow -> "Voltage high must be above voltage low."
                        rpmHigh == null || !SettingsValidator.validRpmHigh(rpmHigh) -> "RPM warning must be between 1000 and 12000."
                        else -> null
                    }
                    if (problem != null) {
                        revealError(activity, error, problem, p.critical)
                        return@DialogAction
                    }
                    val blend = blends[blendSpinner.selectedItemPosition.coerceIn(0, blends.size - 1)]
                    activity.lifecycleScope.launch {
                        try {
                            val activeId = graph.repository.activeVehicleId.value
                            val currentVehicle = graph.repository.getVehicle(activeId)
                            if (currentVehicle == null) {
                                revealError(activity, error, "No active vehicle is available to update.", p.critical)
                                return@launch
                            }
                            val updated = currentVehicle.copy(
                                name = name,
                                displacementCc = disp!!,
                                cylinders = cyl!!,
                                fuelBlend = blend.name,
                                volumetricEfficiency = ve!!,
                                calibrationFactor = cal!!,
                                fuelPricePerLitre = price!!,
                                currencySymbol = currency,
                                gaugeMaxLph = gauge!!,
                                coolantWarnC = cWarn!!,
                                coolantCriticalC = cCrit!!,
                                voltageLowV = vLow!!,
                                voltageHighV = vHigh!!,
                                rpmHigh = rpmHigh!!,
                            )
                            graph.repository.updateVehicle(updated)
                            graph.settingsStore.setTankCapacity(tank!!)
                            graph.coordinator.reloadActiveVehicle()
                            dialogRef?.dismiss()
                            toast(activity, "Settings saved for ${updated.name}")
                        } catch (e: Exception) {
                            revealError(activity, error, "Could not save settings: ${e.message ?: "storage error"}", p.critical)
                        }
                    }
                },
            ),
            build = contentBuilder,
        )
    }

    // ---------------------------------------------------------------------------------------
    // Reset Current Session
    // ---------------------------------------------------------------------------------------
    fun showResetCurrentSession(activity: ComponentActivity, graph: AppGraph, palette: VoltPalette, host: DialogHost) {
        val active = graph.coordinator.activeTrip.value
        if (active == null) {
            host.message(palette, "No active session", "There is no Current Session in progress to reset. Completed trips and totals are changed only through Reset Totals in HISTORY → Trips (deliberate, parked-only, history preserved).", listOf(DialogAction("Close", true)))
            return
        }
        host.show(palette, "Reset current session?", actions = listOf(
            DialogAction("Cancel"),
            DialogAction("Reset session", primary = true) {
                activity.lifecycleScope.launch {
                    val outcome = graph.coordinator.resetCurrentSession()
                    val msg = when (outcome) {
                        is DiagnosticOutcome.Success -> outcome.message
                        is DiagnosticOutcome.Failure -> outcome.message
                    }
                    host.message(palette, "Reset current session", msg, listOf(DialogAction("Close", true)))
                }
            },
        )) { c ->
            c.addView(Ui.body(activity, palette, "Discard the Current Session started at ${Ui.formatTime(active.startedAtMs)}?\n\n• The in-progress session (${fmt(active.distanceKm, 2)} km, ${fmt(active.fuelUsedL, 2)} L so far) will not be saved as a trip.\n• Completed trips, Totals, history, refuels, DTC scans, health snapshots and maintenance are NOT changed.\n• A new Current Session starts automatically the next time the engine runs.\n\nThis cannot be undone.", 13f, palette.textSecondary))
        }
    }

    // ---------------------------------------------------------------------------------------
    // Maintenance log & reminders
    // ---------------------------------------------------------------------------------------
    fun showMaintenance(activity: ComponentActivity, graph: AppGraph, palette: VoltPalette, host: DialogHost) {
        val p = palette
        val titleField = Ui.editText(activity, p, "", "Title (e.g. Engine oil & filter)")
        val detailField = Ui.editText(activity, p, "", "Details / workshop notes (optional)")
        val dueDateField = Ui.editText(activity, p, "", "Due date YYYY-MM-DD (optional)")
        val dueOdoField = Ui.editText(activity, p, "", "Due odometer km (optional)", decimal = true)
        val error = errorLine(activity, p)
        val itemsContainer = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val infoLine = Ui.body(activity, p, "", 12f, p.textSecondary)
        var addButton: Button? = null
        var job: Job? = null

        fun applyFormState() {
            for (v in listOf<View>(titleField, detailField, dueDateField, dueOdoField)) { v.isEnabled = true; v.alpha = 1f }
            addButton?.isEnabled = true
            addButton?.alpha = 1f
            infoLine.text = "Maintenance items are reminders only and never reset service intervals automatically. Editing is never blocked by vehicle speed."
            infoLine.setTextColor(p.textSecondary)
        }

        fun showError(msg: String) {
            revealError(activity, error, msg, p.critical)
        }

        fun actionsFor(item: MaintenanceItemEntity) {
            activity.lifecycleScope.launch {
                runCatching {
                    if (item.completed) graph.repository.updateMaintenance(item.copy(completed = false, completedAtMs = null))
                    else graph.repository.updateMaintenance(item.copy(completed = true, completedAtMs = System.currentTimeMillis()))
                }.onFailure { showError("Could not update item: ${it.message ?: "storage error"}") }
            }
        }

        fun deleteItem(item: MaintenanceItemEntity) {
            activity.lifecycleScope.launch {
                runCatching { graph.repository.deleteMaintenance(item.id) }
                    .onFailure { showError("Could not delete item: ${it.message ?: "storage error"}") }
            }
        }

        fun renderItems(items: List<MaintenanceItemEntity>) {
            itemsContainer.removeAllViews()
            if (items.isEmpty()) {
                itemsContainer.addView(Ui.body(activity, p, "No maintenance items recorded yet.", 12f, p.textSecondary))
                return
            }
            for (m in items) {
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(activity.dpInt(10), activity.dpInt(8), activity.dpInt(10), activity.dpInt(8))
                    background = Ui.rounded(p.surfaceAlt, activity.dp(12f), p.outline, activity.dpInt(1))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpInt(8) }
                }
                card.addView(Ui.text(activity, p, (if (m.completed) "✓ " else "") + m.title, 14f, if (m.completed) p.ok else p.textPrimary, bold = true))
                val dueAtMs = m.dueAtMs
                val dueOdo = m.dueOdometerKm
                val due = buildString {
                    if (dueAtMs != null) append("Due ${Ui.formatDate(dueAtMs)}")
                    if (dueOdo != null) {
                        if (isNotEmpty()) append(" · ")
                        append("at ${fmt(dueOdo, 0)} km")
                    }
                    if (m.completed) {
                        if (isNotEmpty()) append(" · ")
                        append("completed ${m.completedAtMs?.let { Ui.formatDate(it) } ?: ""}")
                    }
                }
                if (due.isNotBlank()) card.addView(Ui.body(activity, p, due, 11f, p.textSecondary))
                if (m.detail.isNotBlank()) card.addView(Ui.body(activity, p, m.detail, 12f, p.textSecondary))
                val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
                row.addView(Ui.button(activity, p, if (m.completed) "Reopen" else "Mark complete", primary = false, enabled = true) { actionsFor(m) })
                row.addView(Ui.button(activity, p, "Delete", primary = false, enabled = true) { deleteItem(m) })
                card.addView(row)
                itemsContainer.addView(card)
            }
        }

        applyFormState()
        host.show(p, "Maintenance log & reminders", wide = true, actions = listOf(DialogAction("Close", primary = true)), onDismiss = { job?.cancel() }) { c ->
            c.addView(infoLine)
            c.addView(Ui.sectionTitle(activity, p, "Items"))
            c.addView(itemsContainer)
            c.addView(Ui.sectionTitle(activity, p, "Add reminder"))
            c.addView(fieldLabel(activity, p, "Title *"))
            c.addView(titleField)
            c.addView(fieldLabel(activity, p, "Details"))
            c.addView(detailField)
            c.addView(fieldLabel(activity, p, "Due date (YYYY-MM-DD)"))
            c.addView(dueDateField)
            c.addView(fieldLabel(activity, p, "Due odometer (km)"))
            c.addView(dueOdoField)
            c.addView(error)
            addButton = Ui.wideButton(activity, p, "Add maintenance item", primary = true) {
                error.text = ""
                val title = titleField.text.toString().trim()
                if (title.isEmpty()) {
                    showError("Title is required.")
                    return@wideButton
                }
                val dueDateText = dueDateField.text.toString().trim()
                var dueAt: Long? = null
                if (dueDateText.isNotEmpty()) {
                    val fmtDate = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }
                    val parsed = try { fmtDate.parse(dueDateText) } catch (e: Exception) { null }
                    if (parsed == null) {
                        showError("Due date must be in YYYY-MM-DD format (e.g. 2026-03-31) or blank.")
                        return@wideButton
                    }
                    dueAt = parsed.time
                }
                val odoText = dueOdoField.text.toString().trim().replace(',', '.')
                val odo = if (odoText.isEmpty()) null else odoText.toDoubleOrNull()
                if (odoText.isNotEmpty() && (odo == null || !odo.isFinite() || odo < 0.0 || odo > 3_000_000.0)) {
                    showError("Due odometer must be a positive number in km, or blank.")
                    return@wideButton
                }
                val entity = MaintenanceItemEntity(
                    title = title.take(120), detail = detailField.text.toString().trim().take(1000),
                    dueAtMs = dueAt, dueOdometerKm = odo, completed = false,
                )
                titleField.setText(""); detailField.setText(""); dueDateField.setText(""); dueOdoField.setText("")
                activity.lifecycleScope.launch {
                    runCatching { graph.repository.addMaintenance(entity) }
                        .onFailure { showError("Could not add item: ${it.message ?: "storage error"}") }
                }
            }
            c.addView(addButton)
        }
        job = activity.lifecycleScope.launch {
            graph.repository.maintenanceItems.collect { items -> renderItems(items) }
        }
    }

    // ---------------------------------------------------------------------------------------
    // About & vehicle profile
    // ---------------------------------------------------------------------------------------
    fun showAbout(activity: ComponentActivity, graph: AppGraph, palette: VoltPalette, host: DialogHost) {
        val p = palette
        val version = runCatching { com.volt.autoscan.BuildConfig.VERSION_NAME }.getOrDefault("3.0.1")
        val profile = com.volt.autoscan.VehicleProfiles.default
        val active = graph.settingsStore.settings.value
        host.show(
            p, "About VOLT AutoScan", wide = true,
            actions = listOf(
                DialogAction("Garage…") { showGarage(activity, graph, palette, host) },
                DialogAction("Default profile…") { showVehicleProfile(activity, p, host) },
                DialogAction("Close", primary = true),
            ),
        ) { c ->
            c.addView(android.widget.ImageView(activity).apply {
                setImageResource(com.volt.autoscan.R.drawable.ic_brand_logo)
                adjustViewBounds = true
                scaleType = android.widget.ImageView.ScaleType.FIT_START
                contentDescription = "VOLT AutoScan logo"
                layoutParams = LinearLayout.LayoutParams(activity.dpInt(220), activity.dpInt(72)).apply {
                    topMargin = activity.dpInt(4)
                    bottomMargin = activity.dpInt(6)
                }
            })
            c.addView(Ui.text(activity, p, "Version $version · OBD-II Diagnostics & Vehicle Health", 13f, p.textPrimary, bold = true))
            c.addView(Ui.body(activity, p, "Scan · Monitor · Diagnose · Protect", 12f, p.accent).apply { letterSpacing = 0.04f })
            c.addView(Ui.body(activity, p, "Native Android app for ELM327-compatible OBD-II adapters over Bluetooth Classic, Bluetooth LE, Wi-Fi TCP and USB/OTG serial. Everything runs on this device: no accounts, cloud service, ads, analytics or paid APIs. A network request is made only when you explicitly tap Check for updates.", 12f, p.textSecondary))
            c.addView(Ui.sectionTitle(activity, p, "Active vehicle"))
            c.addView(Ui.text(activity, p, active.vehicleName, 13f, p.textPrimary, bold = true))
            c.addView(Ui.body(activity, p, "Vehicle-specific settings are stored per vehicle in the local Room garage; display mode and rail side are app-wide. History, alerts and reports cover the active vehicle only, while backups include the whole garage.", 12f, p.textSecondary))
            c.addView(Ui.sectionTitle(activity, p, "Default vehicle profile (seed)"))
            c.addView(Ui.text(activity, p, profile.displayName, 13f, p.textPrimary, bold = true))
            for (f in profile.facts) {
                c.addView(Ui.body(activity, p, "• ${f.label}: ${f.value}", 12f, p.textSecondary))
            }
            c.addView(Ui.body(activity, p, "Factory/identity data is kept separate from calculation assumptions. Starting assumptions (${profile.assumptions.joinToString { "${it.label} ${it.value}" }}); these are editable defaults, not measured or manufacturer-published constants.", 11f, p.textSecondary))
            c.addView(Ui.body(activity, p, "Original VOLT AutoScan identity: custom OBD-II connector, radar sweep and diagnostic pulse artwork. Not affiliated with or endorsed by any vehicle manufacturer.", 11f, p.textSecondary))
        }
    }

    fun showVehicleProfile(activity: ComponentActivity, palette: VoltPalette, host: DialogHost) {
        val p = palette
        val profile = com.volt.autoscan.VehicleProfiles.default
        host.show(p, "Vehicle profile", wide = true, actions = listOf(DialogAction("Close", primary = true))) { c ->
            c.addView(Ui.body(activity, p, "${profile.displayName} — identity/factory data and editable calculation assumptions are listed separately below.", 12f, p.textSecondary))
            c.addView(Ui.sectionTitle(activity, p, "Vehicle identity / factory specifications"))
            for (f in profile.facts) {
                c.addView(Ui.body(activity, p, "• ${f.label}: ${f.value}", 13f, p.textPrimary))
            }
            c.addView(Ui.sectionTitle(activity, p, "Calculation & alerting assumptions (editable)"))
            for (a in profile.assumptions) {
                c.addView(Ui.body(activity, p, "• ${a.label}: ${a.value}\n  ${a.note}", 12f, p.textPrimary))
            }
            c.addView(Ui.body(activity, p, "These defaults are starting points. Verify against the owner's manual or service data; tune them only while safely parked. No value here is presented as a measured result from your vehicle.", 11f, p.warning))
        }
    }

    private fun fmt(v: Double, decimals: Int): String =
        if (!v.isFinite()) "--" else String.format(Locale.US, "%.${decimals.coerceIn(0, 3)}f", v)
}
