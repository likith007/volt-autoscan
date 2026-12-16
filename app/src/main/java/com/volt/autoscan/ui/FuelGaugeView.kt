package com.volt.autoscan.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import com.volt.autoscan.fuel.FuelProvenance
import com.volt.autoscan.telemetry.DisplayFormat
import com.volt.autoscan.telemetry.FuelUiState
import com.volt.autoscan.telemetry.Trend
import com.volt.autoscan.theme.VoltPalette
import kotlin.math.min

/**
 * Custom Canvas fuel gauge: 270° arc, large 88sp central value, 22sp "L/h" unit, provenance pill,
 * trend indicator and status lines. Missing data is shown as "--" — never a fabricated number.
 */
class FuelGaugeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var palette: VoltPalette = VoltPalette.Night
    private var state: FuelUiState = FuelUiState()
    private var maxLph: Double = 30.0

    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
    }
    private val smallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val pillTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
    }
    private val arcRect = RectF()

    fun render(state: FuelUiState, palette: VoltPalette, maxLph: Double) {
        this.state = state
        this.palette = palette
        this.maxLph = if (maxLph.isFinite() && maxLph > 0) maxLph else 30.0
        val valueText = DisplayFormat.fuelValue(state.fuel, state.smoothedLph)
        val prov = DisplayFormat.provenanceLabel(state.fuel)
        contentDescription = "Fuel consumption gauge: $valueText litres per hour, $prov. ${state.fuel.method.label}."
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cx = w / 2f
        val cy = h * 0.45f
        val radius = min(w * 0.30f, h * 0.335f).coerceAtLeast(40f * density)
        val stroke = 13f * density
        arcPaint.strokeWidth = stroke
        arcRect.set(cx - radius, cy - radius, cx + radius, cy + radius)

        val startAngle = 135f
        val sweepTotal = 270f

        // Track arc.
        arcPaint.color = palette.track
        canvas.drawArc(arcRect, startAngle, sweepTotal, false, arcPaint)

        // Progress arc.
        val value = state.smoothedLph
        val fraction = if (value != null && value.isFinite() && maxLph > 0) (value / maxLph).toFloat().coerceIn(0f, 1f) else 0f
        val activeColor = when {
            state.fuel.fuelCut -> palette.ok
            state.fuel.provenance == FuelProvenance.ECU_MEASURED -> palette.accent
            state.fuel.provenance == FuelProvenance.CALCULATED -> palette.ok
            state.fuel.provenance == FuelProvenance.ESTIMATED -> palette.warning
            else -> palette.track
        }
        if (fraction > 0f) {
            arcPaint.color = activeColor
            canvas.drawArc(arcRect, startAngle, sweepTotal * fraction, false, arcPaint)
        }

        // Scale ticks (11 marks, 0..max).
        tickPaint.strokeWidth = 2f * density
        tickPaint.color = palette.textSecondary
        for (i in 0..10) {
            val angle = Math.toRadians((startAngle + sweepTotal * i / 10f).toDouble())
            val cos = kotlin.math.cos(angle).toFloat()
            val sin = kotlin.math.sin(angle).toFloat()
            val r1 = radius + stroke * 0.62f
            val r2 = r1 + (if (i % 5 == 0) 8f else 5f) * density
            canvas.drawLine(cx + cos * r1, cy + sin * r1, cx + cos * r2, cy + sin * r2, tickPaint)
        }

        // Central value: 88sp, auto-fitted only if the widest possible text would clip on narrow phones.
        val valueText = DisplayFormat.fuelValue(state.fuel, state.smoothedLph)
        textPaint.color = if (state.fuel.available) palette.textPrimary else palette.textSecondary
        textPaint.textSize = 88f * scaledDensity
        val maxValueWidth = radius * 1.62f
        val measured = textPaint.measureText(if (valueText == "--") "--" else "88.88")
        if (textPaint.measureText("88.88") > maxValueWidth) {
            textPaint.textSize = 88f * scaledDensity * (maxValueWidth / textPaint.measureText("88.88"))
        }
        val valueBaseline = cy + textPaint.textSize * 0.16f
        canvas.drawText(valueText, cx, valueBaseline, textPaint)

        // Trend indicator to the right of the value.
        if (state.trend != Trend.NONE && state.fuel.available) {
            val arrow = when (state.trend) {
                Trend.RISING -> "▲"
                Trend.FALLING -> "▼"
                else -> "•"
            }
            smallPaint.color = when (state.trend) {
                Trend.RISING -> palette.warning
                Trend.FALLING -> palette.ok
                else -> palette.textSecondary
            }
            smallPaint.textSize = 18f * scaledDensity
            smallPaint.typeface = Typeface.create("sans-serif", Typeface.BOLD)
            val halfValue = textPaint.measureText("88.88") / 2f
            canvas.drawText(arrow, cx + min(halfValue, textPaint.measureText(valueText) / 2f) + 16f * density, valueBaseline - textPaint.textSize * 0.28f, smallPaint)
            smallPaint.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }

        // Unit: 22sp.
        smallPaint.color = palette.textSecondary
        smallPaint.textSize = 22f * scaledDensity
        smallPaint.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        val unitBaseline = valueBaseline + 32f * density
        canvas.drawText("L/h", cx, unitBaseline, smallPaint)
        smallPaint.typeface = Typeface.create("sans-serif", Typeface.NORMAL)

        // Provenance pill inside the lower arc gap.
        val provenance = DisplayFormat.provenanceLabel(state.fuel)
        pillTextPaint.textSize = 11f * scaledDensity
        val labelWidth = pillTextPaint.measureText(provenance)
        val pillW = labelWidth + 26f * density
        val pillH = 24f * density
        val pillCy = cy + radius * 0.80f
        val pillLeft = cx - pillW / 2f
        val pillTop = pillCy - pillH / 2f
        val pillColor = when (state.fuel.provenance) {
            FuelProvenance.ECU_MEASURED -> palette.accentSoft
            FuelProvenance.CALCULATED -> blend(palette.surfaceAlt, palette.ok, 0.28f)
            FuelProvenance.ESTIMATED -> blend(palette.surfaceAlt, palette.warning, 0.28f)
            FuelProvenance.UNAVAILABLE -> palette.surfaceAlt
        }
        pillPaint.color = pillColor
        canvas.drawRoundRect(pillLeft, pillTop, pillLeft + pillW, pillTop + pillH, pillH / 2f, pillH / 2f, pillPaint)
        pillTextPaint.color = when (state.fuel.provenance) {
            FuelProvenance.ECU_MEASURED -> palette.accent
            FuelProvenance.CALCULATED -> palette.ok
            FuelProvenance.ESTIMATED -> palette.warning
            FuelProvenance.UNAVAILABLE -> palette.textSecondary
        }
        val pillFm = pillTextPaint.fontMetrics
        val pillTextBaseline = pillCy - (pillFm.ascent + pillFm.descent) / 2f
        canvas.drawText(provenance, cx, pillTextBaseline, pillTextPaint)

        // Status lines below the arc.
        smallPaint.textSize = 12f * scaledDensity
        val line1: String
        val line2: String
        when {
            state.fuel.fuelCut -> {
                line1 = "Fuel cut · inferred deceleration (0.00 L/h)"
                line2 = "CONFIDENCE ${state.fuel.confidence.label.uppercase()} · ${state.fuel.method.label}"
            }
            state.fuel.idle -> {
                line1 = "IDLE · litres per hour (km/L is undefined while stationary)"
                line2 = "${state.fuel.method.label} · ${state.fuel.confidence.label.uppercase()} confidence"
            }
            state.fuel.available -> {
                line1 = "${DisplayFormat.kmPerL(state.kmPerL)} km/L · ${DisplayFormat.lPer100(state.lPer100Km)} L/100 km"
                line2 = "${state.fuel.method.label} · ${state.fuel.confidence.label.uppercase()} confidence"
            }
            else -> {
                line1 = if (state.staleKeys.isNotEmpty()) "Stale inputs: ${state.staleKeys.sorted().joinToString(", ")}" else "Waiting for reliable fuel data (PID 5E, MAF or MAP/IAT/RPM)"
                line2 = "Status ${provenance.lowercase()} — no value is estimated without verified inputs"
            }
        }
        smallPaint.color = palette.textSecondary
        val statusMaxWidth = w - 32f * density
        val fitted = fitText(line1, smallPaint, statusMaxWidth)
        var line1Baseline = min(h - 26f * density, cy + radius + 34f * density)
        val line2Baseline = min(h - 8f * density, line1Baseline + 18f * density)
        // If the arc is near the bottom, overlay status inside available space carefully.
        if (line1Baseline < cy + radius + 14f * density) line1Baseline = cy + radius + 14f * density
        canvas.drawText(fitted, cx, line1Baseline, smallPaint)
        smallPaint.color = if (state.fuel.available) activeColor else palette.textSecondary
        canvas.drawText(fitText(line2, smallPaint, statusMaxWidth), cx, line2Baseline, smallPaint)
    }

    private fun fitText(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 4 && paint.measureText(text.substring(0, end) + "…") > maxWidth) end--
        return text.substring(0, end) + "…"
    }

    private fun blend(from: Int, to: Int, fraction: Float): Int {
        fun ch(c: Int, shift: Int) = (c ushr shift) and 0xFF
        val f = fraction.coerceIn(0f, 1f)
        val a = ch(to, 24)
        val r = (ch(from, 16) + (ch(to, 16) - ch(from, 16)) * f).toInt().coerceIn(0, 255)
        val g = (ch(from, 8) + (ch(to, 8) - ch(from, 8)) * f).toInt().coerceIn(0, 255)
        val b = (ch(from, 0) + (ch(to, 0) - ch(from, 0)) * f).toInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }
}
