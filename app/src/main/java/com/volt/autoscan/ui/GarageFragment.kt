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
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.volt.autoscan.AppSettings
import com.volt.autoscan.VehicleFuelKind
import com.volt.autoscan.VoltApp
import com.volt.autoscan.data.VehicleEntity
import com.volt.autoscan.databinding.FragmentGarageBinding
import com.volt.autoscan.theme.VoltPalette
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

/**
 * GARAGE destination: premium Royal Obsidian vehicle cards with a gold active border, clean
 * identity/fuel/calibration facts, verified-limit status and local photo indicator. Vehicle
 * management is never speed-gated; only manual Mode 04 clearing remains parked-speed locked.
 */
class GarageFragment : Fragment() {
    private var _binding: FragmentGarageBinding? = null
    private val binding get() = _binding!!
    private val graph: com.volt.autoscan.AppGraph get() = (requireActivity().application as VoltApp).graph

    private var palette: VoltPalette = VoltPalette.Night
    private var settings: AppSettings = AppSettings()
    private var vehicles: List<VehicleEntity> = emptyList()
    private var activeId: Long = 0L
    private var renderedKey: String? = null
    private var scrollY: Int = 0

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentGarageBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { graph.themeController.palette.collect { p -> palette = p; render() } }
                launch { graph.settingsStore.settings.collect { s -> settings = s; render() } }
                launch {
                    graph.repository.vehicles.collect { list ->
                        vehicles = list.sortedBy { it.id }
                        render()
                    }
                }
                launch {
                    graph.repository.activeVehicleId.collect { id ->
                        activeId = id
                        render()
                    }
                }
            }
        }
    }

    private fun fmt(value: Double, decimals: Int): String =
        if (!value.isFinite()) "--" else String.format(Locale.US, "%.${decimals}f", value)

    private fun fmtInt(value: Double): String =
        if (!value.isFinite()) "--" else NumberFormat.getIntegerInstance(Locale.US).format(value.toLong())

    private fun identity(v: VehicleEntity): String {
        val brand = v.brand.trim()
        val model = v.model.trim()
        val year = if (v.modelYear > 0) v.modelYear.toString() else ""
        val parts = listOf(year, brand, model).filter { it.isNotBlank() }
        return if (parts.isNotEmpty()) parts.joinToString(" ") else v.name.ifBlank { "Vehicle" }
    }

    private fun fuelLine(v: VehicleEntity): String {
        val kind = VehicleFuelKind.from(v.fuelKind)
        return if (kind == VehicleFuelKind.PETROL) "${kind.label} · ${v.fuelBlend}" else kind.label
    }

    private fun limitsLine(v: VehicleEntity): String {
        val parts = ArrayList<String>()
        v.verifiedRedlineRpm?.let { parts += "Redline $it rpm" }
        v.verifiedCoolantWarnC?.let { parts += "Coolant warn $it °C" }
        v.verifiedCoolantCriticalC?.let { parts += "Coolant critical $it °C" }
        return if (parts.isEmpty()) "Verified limits: not set — no redline or coolant alarms are invented" else "Verified limits: " + parts.joinToString(" · ")
    }

    private fun render() {
        if (_binding == null) return
        val p = palette
        val ctx = requireContext()
        binding.garageRoot.setBackgroundColor(p.background)
        binding.garageTitle.setTextColor(p.accent)
        binding.garageSubtitle.setTextColor(p.textSecondary)
        binding.garageSubtitle.text = "Offline vehicle profiles, fuel calibration and verified safety limits"

        val key = buildString {
            append(p.name); append('|'); append(activeId); append('|'); append(settings.tankCapacityL); append('|')
            for (v in vehicles) append(v.id).append(':').append(v.updatedAtMs).append(',')
        }
        if (key == renderedKey) return
        renderedKey = key
        scrollY = binding.garageScroll.scrollY
        binding.garageContent.removeAllViews()

        binding.garageContent.addView(
            Ui.body(
                ctx, p,
                "The active vehicle supplies fuel assumptions and verified alert limits, and scopes History, alerts and reports. Vehicle management is never blocked by vehicle speed.",
                12f, p.textSecondary,
            ).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = ctx.dpInt(6)
                }
            }
        )
        binding.garageContent.addView(Ui.wideButton(ctx, p, "Add vehicle", primary = true) {
            Dialogs.showVehicleEditor(requireActivity(), graph, palette, DialogHost(requireActivity()), null)
        })

        if (vehicles.isEmpty()) {
            binding.garageContent.addView(Ui.body(ctx, p, "No vehicles stored yet. Add a vehicle to begin.", 12f, p.textSecondary))
        }
        for (v in vehicles) {
            val active = v.id == activeId
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ctx.dpInt(14), ctx.dpInt(12), ctx.dpInt(14), ctx.dpInt(12))
                background = if (active) {
                    android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                        intArrayOf(p.glassTop, p.glassBottom),
                    ).apply {
                        cornerRadius = ctx.dp(16f)
                        setStroke(ctx.dpInt(1.8f).coerceAtLeast(1), p.accent)
                    }
                } else Ui.glass(ctx, p, 14f)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = ctx.dpInt(10)
                }
            }
            val head = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val carIcon = RoyalIconView(ctx).apply { setIcon(RoyalIconKind.CAR, if (active) p.accent else p.sapphireBright, p.sapphire) }
            head.addView(carIcon, LinearLayout.LayoutParams(ctx.dpInt(22), ctx.dpInt(22)).apply { marginEnd = ctx.dpInt(8) })
            val titleCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            titleCol.addView(Ui.text(ctx, p, identity(v), 15f, if (active) p.accent else p.textPrimary, bold = true))
            if (v.name.isNotBlank() && v.name != identity(v)) {
                titleCol.addView(Ui.text(ctx, p, v.name, 10.5f, p.textSecondary).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            }
            head.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (active) {
                val badge = Ui.text(ctx, p, "ACTIVE", 9f, p.onAccent, bold = true).apply {
                    letterSpacing = 0.08f
                    setPadding(ctx.dpInt(8), ctx.dpInt(3), ctx.dpInt(8), ctx.dpInt(3))
                    background = Ui.rounded(p.accent, ctx.dp(999f))
                }
                head.addView(badge)
            }
            card.addView(head)

            val dispText = if (v.displacementCc > 0.0) "${fmtInt(v.displacementCc)} cc" else "Displacement not set"
            card.addView(Ui.body(ctx, p, "$dispText · ${v.cylinders} cyl · ${fuelLine(v)}", 12.5f, p.textPrimary).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = ctx.dpInt(8)
                }
            })
            val calPct = Math.round((v.calibrationFactor - 1.0) * 100.0)
            val priceText = if (v.fuelPricePerLitre > 0.0) String.format(Locale.US, "%s%.2f/L", v.currencySymbol, v.fuelPricePerLitre) else "price not set"
            val economyHint = String.format(
                Locale.US, "Calibration %s%d%% (%.2f×) · VE %.0f%% · %s",
                if (calPct > 0) "+" else "", calPct, v.calibrationFactor, v.volumetricEfficiency * 100.0, priceText,
            )
            card.addView(Ui.body(ctx, p, economyHint, 11f, p.textSecondary))
            card.addView(Ui.body(ctx, p, limitsLine(v), 11f, if (v.verifiedRedlineRpm != null || v.verifiedCoolantWarnC != null || v.verifiedCoolantCriticalC != null) p.sapphireBright else p.textMuted))
            if (!v.localPhotoUri.isNullOrBlank()) {
                card.addView(Ui.body(ctx, p, "Local garage photo attached", 10.5f, p.textMuted))
            }

            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = ctx.dpInt(8)
                }
            }
            if (!active) {
                row.addView(Ui.button(ctx, p, "Use", primary = true, enabled = true) {
                    viewLifecycleOwner.lifecycleScope.launch {
                        val ok = runCatching { graph.coordinator.setActiveVehicle(v.id) }.getOrDefault(false)
                        val msg = if (ok) "Active vehicle: ${identity(v)}" else "Could not switch to ${identity(v)}; the vehicle no longer exists."
                        Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                    }
                })
            }
            row.addView(Ui.button(ctx, p, "Edit", primary = false, enabled = true) {
                Dialogs.showVehicleEditor(requireActivity(), graph, palette, DialogHost(requireActivity()), v)
            })
            row.addView(Ui.button(ctx, p, "Delete", primary = false, enabled = vehicles.size > 1) {
                confirmDelete(v)
            })
            card.addView(row)
            binding.garageContent.addView(card)
        }
        binding.garageContent.addView(
            Ui.body(ctx, p, "Tank capacity is currently ${fmt(settings.tankCapacityL, 0)} L (edit it in a vehicle profile or Settings). Only explicitly verified redline/coolant limits trigger warn or critical badges and alerts.", 11f, p.textMuted).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.dpInt(10) }
            }
        )
        binding.garageScroll.post { binding.garageScroll.scrollTo(0, scrollY) }
    }

    private fun confirmDelete(v: VehicleEntity) {
        if (vehicles.size <= 1) {
            Toast.makeText(requireContext(), "At least one vehicle must remain in the garage.", Toast.LENGTH_SHORT).show()
            return
        }
        val activity = requireActivity()
        val p = palette
        DialogHost(activity).show(
            p, "Delete vehicle?",
            actions = listOf(
                DialogAction("Cancel"),
                DialogAction("Delete vehicle", primary = true) {
                    activity.lifecycleScope.launch {
                        val deleted = runCatching { graph.coordinator.deleteVehicle(v.id) }.getOrDefault(false)
                        val msg = if (deleted) "Deleted ${identity(v)} and its vehicle-specific history."
                        else "This vehicle could not be deleted. At least one vehicle must remain."
                        Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                    }
                },
            ),
        ) { c ->
            c.addView(
                Ui.body(
                    activity, p,
                    "Delete “${identity(v)}”?\n\n• Every trip, refuel, DTC scan, health snapshot, maintenance item, alert event and the current session belonging to this vehicle will be permanently removed.\n• Other vehicles and their history are not touched.\n• If this is the active vehicle, the earliest remaining vehicle becomes active.\n• The last remaining vehicle cannot be deleted.\n\nThis cannot be undone.",
                    13f, p.textSecondary,
                )
            )
        }
    }

    override fun onDestroyView() {
        _binding = null
        renderedKey = null
        super.onDestroyView()
    }
}
