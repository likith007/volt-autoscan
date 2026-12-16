package com.volt.autoscan.ui

import android.content.Context
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.widget.LinearLayout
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

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        setPadding(context.dpInt(8), context.dpInt(6), context.dpInt(8), context.dpInt(6))
        binding.metricTitle.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        binding.metricValue.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        applyPalette(palette)
    }

    fun applyPalette(p: VoltPalette) {
        palette = p
        background = Ui.rounded(p.surface, context.dp(14f), p.outline, context.dpInt(1))
        binding.metricTitle.setTextColor(p.textSecondary)
        binding.metricValue.setTextColor(p.textPrimary)
        binding.metricUnit.setTextColor(p.textSecondary)
        binding.metricSub.setTextColor(p.textSecondary)
    }

    fun setData(title: String, value: String, unit: String, subtitle: String, accent: Boolean = false, valueColor: Int? = null, onClick: (() -> Unit)? = null) {
        binding.metricTitle.text = title.uppercase()
        binding.metricValue.text = value
        binding.metricUnit.text = unit
        binding.metricUnit.visibility = if (unit.isBlank()) GONE else VISIBLE
        binding.metricSub.text = subtitle
        binding.metricValue.setTextColor(valueColor ?: if (accent) palette.accent else palette.textPrimary)
        binding.metricValue.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (value.length > 4) 21f else 26f)
        if (onClick != null) {
            isClickable = true
            setOnClickListener { onClick() }
        } else {
            isClickable = false
            setOnClickListener(null)
        }
    }
}
