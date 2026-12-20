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
import com.volt.autoscan.AppSettings
import com.volt.autoscan.VoltApp
import com.volt.autoscan.databinding.FragmentEngineBinding
import com.volt.autoscan.obd.Measurement
import com.volt.autoscan.obd.PidCatalog
import com.volt.autoscan.obd.Reliability
import com.volt.autoscan.obd.SensorRecord
import com.volt.autoscan.obd.SessionState
import com.volt.autoscan.telemetry.DisplayFormat
import com.volt.autoscan.telemetry.FuelUiState
import com.volt.autoscan.telemetry.TelemetryMapper
import com.volt.autoscan.theme.VoltPalette
import kotlinx.coroutines.launch
import java.util.Locale

/** ENGINE: live validated sensor list with reliability/provenance plus fuel calculation transparency. */
class EngineFragment : Fragment() {
    private var _binding: FragmentEngineBinding? = null
    private val binding get() = _binding!!
    private val graph: com.volt.autoscan.AppGraph get() = (requireActivity().application as VoltApp).graph

    private class SensorRow(
        val container: LinearLayout,
        val name: TextView,
        val status: TextView,
        val value: TextView,
        val unit: TextView,
        val sparkline: SparklineView,
        val sparkData: SparklineBuffer,
    )

    private val rows = LinkedHashMap<Int, SensorRow>()
    private lateinit var fuelCard: LinearLayout
    private lateinit var fuelHeader: TextView
    private lateinit var fuelSummary: TextView
    private lateinit var fuelDetails: TextView
    private lateinit var sensorSection: TextView
    private lateinit var emptyNote: TextView

    private var palette: VoltPalette = VoltPalette.Night
    private var fuelUi: FuelUiState = FuelUiState()
    private var settings: AppSettings = AppSettings()
    private var measurements: Map<Int, Measurement> = emptyMap()
    private var sensors: List<SensorRecord> = emptyList()
    private var sessionState: SessionState = SessionState.Disconnected
    private var built = false
    private var builtPalette: VoltPalette? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentEngineBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { graph.themeController.palette.collect { p -> palette = p; render() } }
                launch { graph.coordinator.fuelUi.collect { s -> fuelUi = s; render() } }
                launch { graph.settingsStore.settings.collect { s -> settings = s; render() } }
                launch { graph.sessionManager.measurements.collect { m -> measurements = m; render() } }
                launch { graph.sessionManager.sensors.collect { s -> sensors = s; render() } }
                launch { graph.sessionManager.state.collect { s -> sessionState = s; render() } }
            }
        }
    }

    private fun buildIfNeeded() {
        if (built && builtPalette == palette) return
        val restoreScrollY = if (built) binding.engineScroll.scrollY else 0
        if (built && builtPalette != palette) {
            rows.clear()
            binding.engineContent.removeAllViews()
        }
        built = true
        builtPalette = palette
        val ctx = requireContext()
        val p = palette
        if (!built || binding.engineContent.childCount > 0) binding.engineContent.removeAllViews()

        fuelCard = Ui.card(ctx, p)
        fuelHeader = Ui.text(ctx, p, "FUEL CALCULATION", 11f, p.accent, bold = true).apply { letterSpacing = 0.1f }
        fuelSummary = Ui.text(ctx, p, "", 15f, p.textPrimary, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.dpInt(4) }
        }
        fuelDetails = Ui.text(ctx, p, "", 12f, p.textSecondary).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.dpInt(6) }
            setLineSpacing(0f, 1.15f)
        }
        fuelCard.addView(fuelHeader)
        fuelCard.addView(fuelSummary)
        fuelCard.addView(fuelDetails)
        binding.engineContent.addView(fuelCard)

        sensorSection = Ui.sectionTitle(ctx, p, "Live sensors (only fresh, validated readings)")
        sensorSection.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = ctx.dpInt(12); bottomMargin = ctx.dpInt(4)
        }
        binding.engineContent.addView(sensorSection)

        emptyNote = Ui.body(ctx, p, "No sensors advertised or discovered yet. Connect an ELM327 adapter with the ignition on; supported PIDs are discovered from ECU bitmaps and live-validated.", 12f, p.textSecondary)
        binding.engineContent.addView(emptyNote)

        for (def in PidCatalog.all) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ctx.dpInt(12), ctx.dpInt(8), ctx.dpInt(12), ctx.dpInt(8))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = ctx.dpInt(6)
                }
            }
            val mainLine = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val left = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val name = Ui.text(ctx, p, def.shortName, 14f, p.textPrimary, bold = true)
            val status = Ui.text(ctx, p, "Not tested", 10f, p.textSecondary)
            left.addView(name)
            left.addView(status)
            val right = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.BOTTOM
            }
            val value = TextView(ctx).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                text = "--"
                setTextColor(p.textSecondary)
                gravity = Gravity.END
            }
            val unit = TextView(ctx).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                text = def.unit
                setTextColor(p.textSecondary)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = ctx.dpInt(4); bottomMargin = ctx.dpInt(3)
                }
            }
            right.addView(value)
            right.addView(unit)
            mainLine.addView(left)
            mainLine.addView(right)
            row.addView(mainLine)
            val sparkline = SparklineView(ctx).apply {
                applyPalette(p)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ctx.dpInt(30)).apply {
                    topMargin = ctx.dpInt(5)
                }
                visibility = View.GONE
            }
            row.addView(sparkline)
            binding.engineContent.addView(row)
            rows[def.pid] = SensorRow(row, name, status, value, unit, sparkline, SparklineBuffer())
        }
        if (restoreScrollY > 0) {
            binding.engineScroll.post { binding.engineScroll.scrollTo(0, restoreScrollY) }
        }
    }

    private fun render() {
        if (_binding == null) return
        buildIfNeeded()
        val p = palette
        val ctx = requireContext()
        binding.engineRoot.setBackgroundColor(p.background)
        binding.engineTitle.setTextColor(p.accent)
        binding.engineSubtitle.setTextColor(p.textSecondary)
        val live = sessionState is SessionState.Monitoring
        binding.engineSubtitle.text = when (val s = sessionState) {
            is SessionState.Monitoring -> "${s.name} · ${s.protocol} · ${s.workingSensors}/${s.advertisedSensors} sensors live"
            is SessionState.Reconnecting -> "Reconnecting to ${s.name} (attempt ${s.attempt})"
            is SessionState.Failed -> "Connection failed: ${s.error.message}"
            is SessionState.Connecting, is SessionState.Initializing, is SessionState.Discovering -> "Connecting…"
            SessionState.Disconnected -> "Not connected — values shown as --"
        }

        // Fuel calculation card.
        fuelCard.background = Ui.rounded(p.surface, ctx.dp(16f), p.outline, ctx.dpInt(1))
        fuelHeader.setTextColor(p.accent)
        val f = fuelUi.fuel
        fuelSummary.text = "${DisplayFormat.fuelValue(f, fuelUi.smoothedLph)} L/h · ${DisplayFormat.provenanceLabel(f)} · ${f.confidence.label.uppercase()} confidence"
        fuelSummary.setTextColor(
            when (f.provenance) {
                com.volt.autoscan.fuel.FuelProvenance.ECU_MEASURED -> p.accent
                com.volt.autoscan.fuel.FuelProvenance.CALCULATED -> p.ok
                com.volt.autoscan.fuel.FuelProvenance.ESTIMATED -> p.warning
                com.volt.autoscan.fuel.FuelProvenance.MANUAL, com.volt.autoscan.fuel.FuelProvenance.UNAVAILABLE -> p.textSecondary
                else -> p.textSecondary
            }
        )
        val detail = buildString {
            append("Method: ${f.method.label}\n")
            if (fuelUi.staleKeys.isNotEmpty()) append("Excluded stale/unreliable sensors: ${fuelUi.staleKeys.sorted().joinToString(", ")}\n")
            if (f.assumptionsUsed.isNotEmpty()) {
                append("Assumptions used:\n")
                f.assumptionsUsed.forEach { append("  • $it\n") }
            }
            if (f.notes.isNotEmpty()) {
                append("Notes:\n")
                f.notes.forEach { append("  • $it\n") }
            }
            append("Configuration: ${String.format(Locale.US, "%.0f", settings.displacementCc)} cc, ${settings.cylinders} cyl, ${settings.fuelBlend.label}, VE ${String.format(Locale.US, "%.0f", settings.volumetricEfficiency * 100)}%, calibration ×${String.format(Locale.US, "%.2f", settings.calibrationFactor)}.")
        }.trim()
        fuelDetails.text = detail
        fuelDetails.setTextColor(p.textSecondary)

        // Sensor rows.
        val now = System.currentTimeMillis()
        val byPid = sensors.associateBy { it.pid }
        var visible = 0
        sensorSection.setTextColor(p.accent)
        emptyNote.setTextColor(p.textSecondary)
        for (def in PidCatalog.all) {
            val holder = rows[def.pid] ?: continue
            val rec = byPid[def.pid]
            val m = measurements[def.pid]
            val show = live && (rec?.advertised == true || rec?.status == Reliability.WORKING || rec?.status == Reliability.UNRELIABLE || m != null)
            holder.container.visibility = if (show) View.VISIBLE else View.GONE
            if (!live) {
                holder.sparkData.clear()
                holder.sparkline.visibility = View.GONE
            }
            if (!show) continue
            visible++
            holder.container.background = Ui.rounded(p.surface, ctx.dp(12f), p.outline, ctx.dpInt(1))
            holder.name.setTextColor(p.textPrimary)
            holder.name.text = def.name
            val liveMeasurement = m?.takeIf { TelemetryMapper.isFresh(it, now) }
            val (valueText, color, statusText) = when {
                liveMeasurement != null -> {
                    val v = liveMeasurement.formatted(def.decimals)
                    Triple("$v".let { if (v == "--") "--" else v }, p.textPrimary, "LIVE · ${liveMeasurement.source} · ${liveMeasurement.provenance.name.replace('_', ' ')}")
                }
                rec?.status == Reliability.UNRELIABLE || (m != null && m.reliability == Reliability.UNRELIABLE) -> Triple(
                    "--", p.warning,
                    "UNRELIABLE" + ((m?.detail ?: rec?.lastError)?.let { " · ${it.take(70)}" } ?: "")
                )
                m != null && m.value != null -> Triple("--", p.textSecondary, "STALE · last update ${((now - m.timestampMs) / 1000).coerceAtLeast(0)} s ago")
                else -> Triple("--", p.textSecondary, "Working — waiting for reading")
            }
            holder.value.text = valueText
            holder.value.setTextColor(color)
            holder.unit.setTextColor(p.textSecondary)
            holder.status.text = statusText
            holder.status.setTextColor(if (liveMeasurement != null) p.ok else if (rec?.status == Reliability.UNRELIABLE) p.warning else p.textSecondary)
            holder.container.contentDescription = "${def.name}: $valueText ${def.unit}, $statusText"
            val point = liveMeasurement?.value
            if (liveMeasurement != null && point != null) {
                holder.sparkData.add(liveMeasurement.timestampMs, point)
                val samples = holder.sparkData.snapshot(now)
                if (samples.size >= 2) {
                    holder.sparkline.applyPalette(p)
                    holder.sparkline.update(samples, now, SparklineBuffer.DEFAULT_WINDOW_MS)
                    holder.sparkline.visibility = View.VISIBLE
                } else {
                    holder.sparkline.visibility = View.GONE
                }
            } else {
                holder.sparkline.visibility = View.GONE
            }
        }
        emptyNote.visibility = if (visible == 0) View.VISIBLE else View.GONE
    }

    override fun onDestroyView() {
        super.onDestroyView()
        rows.clear()
        built = false
        builtPalette = null
        _binding = null
    }
}
