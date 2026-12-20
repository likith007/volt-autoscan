package com.volt.autoscan.ui

import android.os.Bundle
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
import com.volt.autoscan.VehicleFuelKind
import com.volt.autoscan.VoltApp
import com.volt.autoscan.data.VehicleEntity
import com.volt.autoscan.databinding.FragmentGarageBinding
import com.volt.autoscan.theme.VoltPalette
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * GARAGE destination: inline add/edit/switch/delete for every vehicle. Nothing here is
 * speed-gated; only hazardous operations (manual Mode 04 DTC clear) require a parked reading.
 */
class GarageFragment : Fragment() {
    private var _binding: FragmentGarageBinding? = null
    private val binding get() = _binding!!
    private val graph: com.volt.autoscan.AppGraph get() = (requireActivity().application as VoltApp).graph

    private var palette: VoltPalette = VoltPalette.Night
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

    private fun summary(v: VehicleEntity): String = buildString {
        val identity = if (v.brand.isNotBlank() && v.model.isNotBlank()) {
            "${if (v.modelYear > 0) "${v.modelYear} " else ""}${v.brand} ${v.model}"
        } else v.name
        append("$identity\n")
        val kind = VehicleFuelKind.from(v.fuelKind)
        val fuelLabel = if (kind == VehicleFuelKind.PETROL) "${kind.label} ${v.fuelBlend}" else kind.label
        append("${fmt(v.displacementCc, 0)} cc · ${v.cylinders} cyl · $fuelLabel · VE ${fmt(v.volumetricEfficiency * 100.0, 0)}% · cal ${fmt(v.calibrationFactor, 2)}×\n")
        append("Identity source: ${v.catalogueProvenance.ifBlank { "USER_ENTERED" }} · displacement: ${v.displacementSource.ifBlank { "USER_ENTERED" }}\n")
        append("Fuel price: ${v.currencySymbol}${if (v.fuelPricePerLitre > 0.0) fmt(v.fuelPricePerLitre, 2) else "not set"} · Gauge max ${fmt(v.gaugeMaxLph, 0)} L/h\n")
        append("Coolant ${fmt(v.coolantWarnC, 0)}/${fmt(v.coolantCriticalC, 0)} °C · Voltage ${fmt(v.voltageLowV, 1)}/${fmt(v.voltageHighV, 1)} V · RPM ${fmt(v.rpmHigh, 0)}")
    }

    private fun render() {
        if (_binding == null) return
        val p = palette
        val ctx = requireContext()
        binding.garageRoot.setBackgroundColor(p.background)
        binding.garageTitle.setTextColor(p.accent)
        binding.garageSubtitle.setTextColor(p.textSecondary)

        val key = buildString {
            append(p.name); append('|'); append(activeId); append('|')
            for (v in vehicles) append(v.id).append(':').append(v.updatedAtMs).append(',')
        }
        if (key == renderedKey) return
        renderedKey = key
        scrollY = binding.garageScroll.scrollY
        binding.garageContent.removeAllViews()

        val info = Ui.body(
            ctx, p,
            "The active vehicle supplies fuel assumptions and alert thresholds, and scopes History, alerts and reports. Switching saves the current session before loading the selected vehicle's data. Vehicle management is never blocked by vehicle speed.",
            12f, p.textSecondary,
        )
        binding.garageContent.addView(info)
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
                setPadding(ctx.dpInt(12), ctx.dpInt(10), ctx.dpInt(12), ctx.dpInt(10))
                background = Ui.rounded(p.surfaceAlt, ctx.dp(14f), if (active) p.accent else p.outline, ctx.dpInt(1))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = ctx.dpInt(8)
                }
            }
            card.addView(Ui.text(ctx, p, (if (active) "✓ " else "") + v.name, 14f, if (active) p.accent else p.textPrimary, bold = true))
            if (active) card.addView(Ui.text(ctx, p, "ACTIVE VEHICLE", 11f, p.ok, bold = true))
            card.addView(Ui.body(ctx, p, summary(v), 12f, p.textSecondary))
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }
            if (!active) {
                row.addView(Ui.button(ctx, p, "Use", primary = true, enabled = true) {
                    viewLifecycleOwner.lifecycleScope.launch {
                        val ok = runCatching { graph.coordinator.setActiveVehicle(v.id) }.getOrDefault(false)
                        val msg = if (ok) "Active vehicle: ${v.name}" else "Could not switch to ${v.name}; the vehicle no longer exists."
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
                        val msg = if (deleted) "Deleted ${v.name} and its vehicle-specific history."
                        else "This vehicle could not be deleted. At least one vehicle must remain."
                        Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                    }
                },
            ),
        ) { c ->
            c.addView(
                Ui.body(
                    activity, p,
                    "Delete “${v.name}”?\n\n• Every trip, refuel, DTC scan, health snapshot, maintenance item, alert event and the current session belonging to this vehicle will be permanently removed.\n• Other vehicles and their history are not touched.\n• If this is the active vehicle, the earliest remaining vehicle becomes active.\n• The last remaining vehicle cannot be deleted.\n\nThis cannot be undone.",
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
