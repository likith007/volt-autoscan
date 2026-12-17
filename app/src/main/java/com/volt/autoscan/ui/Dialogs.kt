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
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import com.volt.autoscan.AppGraph
import com.volt.autoscan.lastAdapterTarget
import com.volt.autoscan.AppSettings
import com.volt.autoscan.RailSide
import com.volt.autoscan.ThemeMode
import com.volt.autoscan.data.AlertEventEntity
import com.volt.autoscan.data.MaintenanceItemEntity
import com.volt.autoscan.data.RefuelEntity
import com.volt.autoscan.fuel.Confidence
import com.volt.autoscan.fuel.FuelBlend
import com.volt.autoscan.fuel.HealthAssessment
import com.volt.autoscan.obdlink.BluetoothPermissions
import com.volt.autoscan.telemetry.ActiveAlert
import com.volt.autoscan.telemetry.AlertLevel
import com.volt.autoscan.telemetry.DiagnosticOutcome
import com.volt.autoscan.telemetry.SettingsValidator
import com.volt.autoscan.telemetry.TelemetryMapper
import com.volt.autoscan.theme.VoltPalette
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Quick-action dialogs. Every mutating dialog re-evaluates the safe-drive lock at open AND at
 * confirm time; the coordinator also enforces it for DTC clearing and session/totals resets.
 */
object Dialogs {
    private fun nowLock(graph: AppGraph) =
        TelemetryMapper.driveLock(graph.sessionManager.measurements.value, System.currentTimeMillis())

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
        val lock = nowLock(graph)
        if (lock.locked) {
            host.message(
                palette, "Refuelling locked",
                "Logging a refuel changes saved records and is only available while safely parked with a fresh 0–5 km/h speed reading.\n\n${lock.reason}",
                listOf(DialogAction("Close", true)),
            )
            return
        }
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
                    val current = nowLock(graph)
                    when {
                        current.locked -> {
                            revealError(activity, error, "Locked: ${current.reason}", palette.warning)
                        }
                        litres == null || !litres.isFinite() || litres <= 0.0 || litres > 500.0 -> {
                            revealError(activity, error, "Enter a valid amount between 0 and 500 litres.", palette.critical)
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
                            dialogRef?.dismiss()
                            activity.lifecycleScope.launch {
                                try {
                                    graph.repository.addRefuel(entity)
                                    toast(activity, "Refuel logged: ${fmt(litres, 2)} L (separate from trip fuel consumption)")
                                } catch (e: Exception) {
                                    toast(activity, "Could not save refuel: ${e.message ?: "storage error"}")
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
        val container = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        var job: Job? = null
        var latestActive: List<ActiveAlert> = emptyList()
        var latestEvents: List<AlertEventEntity> = emptyList()

        fun rebuild() {
            container.removeAllViews()
            val p = palette
            if (!BluetoothPermissions.hasNotifications(activity)) {
                container.addView(Ui.body(activity, p, "Notification permission is not granted, so alerts only appear inside the app. You can allow notifications in Android settings or with the button below.", 12f, p.warning))
                container.addView(Ui.wideButton(activity, p, "Allow notifications", primary = false) { onRequestNotificationPermission() })
            }
            container.addView(Ui.sectionTitle(activity, p, "Active now"))
            if (latestActive.isEmpty()) {
                container.addView(Ui.body(activity, p, "No active live alerts. Passive checks cover coolant temperature, charging voltage while the engine runs, engine speed and critical stored trouble codes.", 12f, p.textSecondary))
            } else {
                for (a in latestActive) {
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
                    container.addView(card)
                }
            }
            container.addView(Ui.sectionTitle(activity, p, "Recorded alert events (${latestEvents.size})"))
            if (latestEvents.isEmpty()) {
                container.addView(Ui.body(activity, p, "No alert events recorded yet. Alerts are recorded once per episode (edge-triggered with a short hold window) while connected.", 12f, p.textSecondary))
            } else {
                for (e in latestEvents.take(60)) {
                    val color = if (e.severity == "CRITICAL") p.critical else p.warning
                    val row = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                    row.addView(Ui.text(activity, p, "${e.title} · ${Ui.formatTime(e.timestampMs)}" + if (e.acknowledged) " · acknowledged" else "", 12f, if (e.acknowledged) p.textSecondary else color, bold = true))
                    row.addView(Ui.body(activity, p, e.message, 11f, p.textSecondary))
                    container.addView(row)
                }
                if (latestEvents.size > 60) container.addView(Ui.body(activity, p, "Showing the 60 most recent of ${latestEvents.size} events.", 11f, p.textSecondary))
            }
        }

        rebuild()
        val dialog = host.show(
            palette, "Alert centre", wide = true,
            actions = listOf(
                DialogAction("Acknowledge all", primary = false, dismissFirst = false) {
                    activity.lifecycleScope.launch { runCatching { graph.repository.acknowledgeAllAlerts() } }
                },
                DialogAction("Clear acknowledged", primary = false, dismissFirst = false) {
                    activity.lifecycleScope.launch { runCatching { graph.repository.clearAcknowledgedAlerts() } }
                },
                DialogAction("Close", primary = true),
            ),
            onDismiss = { job?.cancel() },
        ) { c -> c.addView(container) }

        job = activity.lifecycleScope.launch {
            launch {
                graph.coordinator.alerts.collect { list ->
                    latestActive = list
                    rebuild()
                }
            }
            launch {
                graph.repository.alertEvents.collect { list ->
                    latestEvents = list
                    rebuild()
                }
            }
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
            container.addView(Ui.text(activity, p, "${h.overall} / 100", 40f, when {
                h.criticalFaults.isNotEmpty() || h.overall < 50 -> p.critical
                h.overall < 75 -> p.warning
                else -> p.ok
            }, bold = true))
            container.addView(Ui.body(activity, p, "${h.confidence.label} confidence (${h.confidencePercent}%) · informational only, not a certified mechanical inspection", 12f, p.textSecondary))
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
                card.addView(Ui.text(activity, p, "${c.area.label} · ${c.score}/100", 14f, scoreColor, bold = true))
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
    // Settings
    // ---------------------------------------------------------------------------------------
    fun showSettings(activity: ComponentActivity, graph: AppGraph, palette: VoltPalette, host: DialogHost) {
        val s = graph.settingsStore.settings.value
        val lock = nowLock(graph)
        val fieldsEnabled = !lock.locked
        val p = palette

        val nameField = Ui.editText(activity, p, s.vehicleName, "Vehicle name").apply { isEnabled = fieldsEnabled; alpha = if (fieldsEnabled) 1f else 0.5f }
        val dispField = Ui.editText(activity, p, trimNum(s.displacementCc), "Displacement (cc)", decimal = true).apply { isEnabled = fieldsEnabled; alpha = if (fieldsEnabled) 1f else 0.5f }
        val cylField = Ui.editText(activity, p, s.cylinders.toString(), "Cylinders", numeric = true).apply { isEnabled = fieldsEnabled; alpha = if (fieldsEnabled) 1f else 0.5f }
        val blends = FuelBlend.entries
        val blendSpinner = Ui.spinner(activity, p, blends.map { it.label }, blends.indexOf(s.fuelBlend), fieldsEnabled)
        val veField = Ui.editText(activity, p, trimNum(Math.round(s.volumetricEfficiency * 1000.0) / 10.0), "Volumetric efficiency % (40–120)", decimal = true).apply { isEnabled = fieldsEnabled; alpha = if (fieldsEnabled) 1f else 0.5f }
        val calField = Ui.editText(activity, p, trimNum(s.calibrationFactor), "Calibration factor (0.5–1.5, 1.0 = none)", decimal = true).apply { isEnabled = fieldsEnabled; alpha = if (fieldsEnabled) 1f else 0.5f }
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

        val contentBuilder: (LinearLayout) -> Unit = { c ->
            if (lock.locked) {
                c.addView(Ui.body(activity, p, "LOCKED for vehicle edits. ${lock.reason}\nDisplay mode and rail side remain available while driving; vehicle, fuel and alert-threshold fields unlock once safely parked with a fresh speed reading.", 12f, p.warning))
            } else {
                c.addView(Ui.body(activity, p, "Vehicle and fuel fields are editable because the vehicle is parked (${lock.reason}).", 12f, p.ok))
            }

            c.addView(Ui.sectionTitle(activity, p, "Vehicle & fuel assumptions"))
            c.addView(fieldLabel(activity, p, "Vehicle name"))
            c.addView(nameField)
            c.addView(fieldLabel(activity, p, "Engine displacement (cc)"))
            c.addView(dispField)
            c.addView(fieldLabel(activity, p, "Cylinders"))
            c.addView(cylField)
            c.addView(fieldLabel(activity, p, "Fuel blend"))
            c.addView(blendSpinner)
            c.addView(fieldLabel(activity, p, "Volumetric efficiency (%) — default 2011 i20 1.2 Kappa: 82%"))
            c.addView(veField)
            c.addView(fieldLabel(activity, p, "Consumption calibration factor — applies to MAF and speed-density only, never to ECU PID 5E"))
            c.addView(calField)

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
            if (!fieldsEnabled) {
                c.addView(Ui.body(activity, p, "Threshold fields are disabled while driving/unknown speed; changes are rejected at save time too.", 11f, p.textSecondary))
            }

            c.addView(Ui.sectionTitle(activity, p, "Appearance (always available, even while driving)"))
            c.addView(Ui.body(activity, p, "NIGHT #0A0D12 · DAY #EEF2F6 · STEALTH uses about 35% emphasis and automatically wakes to full night contrast for ~15 s on Warning/Critical alerts.", 12f, p.textSecondary))
            val modeRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            for (mode in ThemeMode.entries) {
                val current = graph.settingsStore.settings.value.themeMode == mode
                modeRow.addView(Ui.button(activity, p, if (current) "${mode.label} ✓" else mode.label, primary = current) {
                    graph.themeController.setMode(mode)
                    toast(activity, "Display mode: ${mode.label}")
                })
            }
            c.addView(modeRow)
            val currentSide = graph.settingsStore.settings.value.railSide
            val nextSide = if (currentSide == RailSide.RIGHT) RailSide.LEFT else RailSide.RIGHT
            c.addView(Ui.wideButton(activity, p, "Navigation rail: ${currentSide.label} — switch to ${nextSide.label}", primary = false) {
                graph.settingsStore.setRailSide(nextSide)
                toast(activity, "Rail moved to ${nextSide.label}")
            })
            val remembered = s.lastAdapterTarget()
            val rememberedText = remembered?.let { "${it.displayName} — ${it.kind.label}" } ?: "none remembered"
            c.addView(Ui.body(activity, p, "Adapter: $rememberedText · auto-reconnect on launch: ${if (s.autoReconnect) "on" else "off"}. Background monitoring runs as a foreground service while connected; Android may still stop it under some OEM battery policies.", 11f, p.textSecondary))
            c.addView(Ui.wideButton(activity, p, "About & vehicle profile (facts vs assumptions)…", primary = false) {
                showAbout(activity, p, host)
            })
            c.addView(error)
        }

        dialogRef = host.show(
            p, "Settings", wide = true,
            actions = listOf(
                DialogAction("Cancel"),
                DialogAction(if (fieldsEnabled) "Save settings" else "Done", primary = true, dismissFirst = false) {
                    if (!fieldsEnabled) {
                        dialogRef?.dismiss()
                        return@DialogAction
                    }
                    val currentLock = nowLock(graph)
                    if (currentLock.locked) {
                        revealError(activity, error, "Vehicle is no longer confirmed parked, so calculation-affecting settings were not changed. ${currentLock.reason}", p.warning)
                        return@DialogAction
                    }
                    val name = nameField.text.toString().trim()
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
                    val problem = when {
                        name.isEmpty() -> "Vehicle name cannot be empty."
                        disp == null || !SettingsValidator.validDisplacement(disp) -> "Displacement must be between 50 and 10000 cc."
                        cyl == null || !SettingsValidator.validCylinders(cyl) -> "Cylinders must be a whole number from 1 to 16."
                        ve == null || !SettingsValidator.validVe(ve) -> "Volumetric efficiency must be between 40 and 120%."
                        cal == null || !SettingsValidator.validCalibration(cal) -> "Calibration factor must be between 0.5 and 1.5."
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
                    val next = graph.settingsStore.settings.value.copy(
                        vehicleName = name, displacementCc = disp!!, cylinders = cyl!!, fuelBlend = blend,
                        volumetricEfficiency = ve!!, calibrationFactor = cal!!,
                    )
                    graph.settingsStore.setVehicle(next)
                    graph.settingsStore.setFuelPrice(price!!, currency)
                    graph.settingsStore.setGaugeAndAlerts(gauge!!, cWarn!!, cCrit!!, vLow!!, vHigh!!, rpmHigh!!)
                    dialogRef?.dismiss()
                    toast(activity, "Settings saved")
                },
            ),
            build = contentBuilder,
        )
    }

    // ---------------------------------------------------------------------------------------
    // Reset Current Session
    // ---------------------------------------------------------------------------------------
    fun showResetCurrentSession(activity: ComponentActivity, graph: AppGraph, palette: VoltPalette, host: DialogHost) {
        val lock = nowLock(graph)
        if (lock.locked) {
            host.message(palette, "Reset locked", "The Current Session can only be reset while safely parked with a fresh 0–5 km/h speed reading.\n\n${lock.reason}", listOf(DialogAction("Close", true)))
            return
        }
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
        var lock = nowLock(graph)
        val titleField = Ui.editText(activity, p, "", "Title (e.g. Engine oil & filter)")
        val detailField = Ui.editText(activity, p, "", "Details / workshop notes (optional)")
        val dueDateField = Ui.editText(activity, p, "", "Due date YYYY-MM-DD (optional)")
        val dueOdoField = Ui.editText(activity, p, "", "Due odometer km (optional)", decimal = true)
        val error = errorLine(activity, p)
        val itemsContainer = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val infoLine = Ui.body(activity, p, "", 12f, p.textSecondary)
        var addButton: Button? = null
        var job: Job? = null

        fun applyLockToForm() {
            val enabled = !lock.locked
            for (v in listOf<View>(titleField, detailField, dueDateField, dueOdoField)) {
                v.isEnabled = enabled
                v.alpha = if (enabled) 1f else 0.5f
            }
            addButton?.isEnabled = enabled
            addButton?.alpha = if (enabled) 1f else 0.42f
            infoLine.text = if (enabled) {
                "Edits are allowed (${lock.reason}). Maintenance items are reminders only and never reset service intervals automatically."
            } else {
                "LOCKED: ${lock.reason} Maintenance editing unlocks while safely parked with a fresh speed reading."
            }
            infoLine.setTextColor(if (enabled) p.ok else p.warning)
        }

        fun showError(msg: String) {
            revealError(activity, error, msg, p.critical)
        }

        fun refreshLock() {
            lock = nowLock(graph)
            applyLockToForm()
        }

        fun actionsFor(item: MaintenanceItemEntity) {
            if (nowLock(graph).locked) {
                showError("Locked: ${nowLock(graph).reason}")
                return
            }
            activity.lifecycleScope.launch {
                runCatching {
                    if (item.completed) graph.repository.updateMaintenance(item.copy(completed = false, completedAtMs = null))
                    else graph.repository.updateMaintenance(item.copy(completed = true, completedAtMs = System.currentTimeMillis()))
                }.onFailure { showError("Could not update item: ${it.message ?: "storage error"}") }
            }
        }

        fun deleteItem(item: MaintenanceItemEntity) {
            if (nowLock(graph).locked) {
                showError("Locked: ${nowLock(graph).reason}")
                return
            }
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
                row.addView(Ui.button(activity, p, if (m.completed) "Reopen" else "Mark complete", primary = false, enabled = !lock.locked) { refreshLock(); actionsFor(m) })
                row.addView(Ui.button(activity, p, "Delete", primary = false, enabled = !lock.locked) { refreshLock(); deleteItem(m) })
                card.addView(row)
                itemsContainer.addView(card)
            }
        }

        applyLockToForm()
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
                refreshLock()
                if (lock.locked) {
                    showError("Locked: ${lock.reason}")
                    return@wideButton
                }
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
    fun showAbout(activity: ComponentActivity, palette: VoltPalette, host: DialogHost) {
        val p = palette
        val version = runCatching { com.volt.autoscan.BuildConfig.VERSION_NAME }.getOrDefault("1.0.1")
        val profile = com.volt.autoscan.VehicleProfiles.default
        host.show(
            p, "About VOLT AutoScan", wide = true,
            actions = listOf(
                DialogAction("Vehicle profile…") { showVehicleProfile(activity, p, host) },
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
            c.addView(Ui.body(activity, p, "Native Android app for Bluetooth Classic ELM327 OBD-II adapters. Everything runs on this device: no accounts, cloud service, ads, analytics or paid APIs. A network request is made only when you explicitly tap Check for updates.", 12f, p.textSecondary))
            c.addView(Ui.sectionTitle(activity, p, "Default vehicle profile"))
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
