package com.volt.autoscan.ui

import android.content.Context
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.widget.LinearLayout
import androidx.core.widget.TextViewCompat
import com.volt.autoscan.databinding.ViewMetricCardBinding
import com.volt.autoscan.theme.VoltPalette

/** Bottom-strip metric card (RPM, Coolant, Voltage, Health). Shows "--" whenever data is missing. */
class MetricCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {

    private val binding = ViewMetricCardBinding.inflate(LayoutInflater.from(context), this)
    private var palette: VoltPalette = VoltPalette.Night
    private var paletteApplied = false

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        setPadding(context.dpInt(8), context.dpInt(6), context.dpInt(8), context.dpInt(6))
        minimumHeight = context.dpInt(88)
        binding.metricTitle.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        binding.metricValue.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
            binding.metricValue, 12, 26, 1, TypedValue.COMPLEX_UNIT_SP,
        )
        applyPalette(palette)
    }

    fun applyPalette(p: VoltPalette) {
        if (paletteApplied && p == palette) return
        palette = p
        paletteApplied = true
        background = Ui.ripple(Ui.rounded(p.surface, context.dp(14f), p.outline, context.dpInt(1)), p.accent, 0.14f)
        binding.metricTitle.setTextColor(p.textSecondary)
        binding.metricValue.setTextColor(p.textPrimary)
        binding.metricUnit.setTextColor(p.textSecondary)
        binding.metricSub.setTextColor(p.textSecondary)
    }

    fun setData(title: String, value: String, unit: String, subtitle: String, accent: Boolean = false, valueColor: Int? = null, onClick: (() -> Unit)? = null) {
        binding.metricTitle.text = title.uppercase(java.util.Locale.US)
        binding.metricValue.text = value
        binding.metricUnit.text = unit
        binding.metricUnit.visibility = if (unit.isBlank()) GONE else VISIBLE
        binding.metricSub.text = subtitle
        binding.metricValue.setTextColor(valueColor ?: if (accent) palette.accent else palette.textPrimary)
        // Auto-size keeps long values legible inside the card at every font scale.
        // Never clear a listener installed by the host: telemetry re-renders call setData() every tick.
        if (onClick != null) {
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
    }
}
