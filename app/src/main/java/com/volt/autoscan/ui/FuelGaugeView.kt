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
        val padX = 16f * density
        val padTop = 4f * density
        val padBottom = 6f * density
        val stroke = (13f * density).coerceAtMost(minOf(w, h) * 0.07f).coerceAtLeast(3f * density)
        val tickMajor = 8f * density
        val tickMinor = 5f * density
        val tickStart = stroke * 0.62f
        val tickPad = 2f * density

        val valueText = DisplayFormat.fuelValue(state.fuel, state.smoothedLph)
        val provenance = DisplayFormat.provenanceLabel(state.fuel)
        val activeColor = when {
            state.fuel.fuelCut -> palette.ok
            state.fuel.provenance == FuelProvenance.ECU_MEASURED -> palette.accent
            state.fuel.provenance == FuelProvenance.CALCULATED -> palette.ok
            state.fuel.provenance == FuelProvenance.ESTIMATED -> palette.warning
            else -> palette.track
        }

        // Bottom text blocks size and measure first so gauge geometry can reserve exactly the space
        // the current font scale and view height need instead of assuming fixed baselines.
        smallPaint.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        val statusSize = minOf(12f * scaledDensity, maxOf(10f * density, h * 0.075f))
        smallPaint.textSize = statusSize
        val statusFm = smallPaint.fontMetrics
        val statusLineH = statusFm.descent - statusFm.ascent
        val statusLineGap = maxOf(2f * density, statusSize * 0.15f)
        val statusBlockH = statusLineH * 2f + statusLineGap

        val pillTextSize = minOf(11f * scaledDensity, maxOf(9f * density, h * 0.07f))
        pillTextPaint.textSize = pillTextSize
        val pillFm = pillTextPaint.fontMetrics
        val pillTextH = pillFm.descent - pillFm.ascent
        val pillH = maxOf(24f * density, pillTextH + 8f * density)
        val pillW = minOf(w - 2f * padX, pillTextPaint.measureText(provenance) + 26f * density)
        val pillGap = 5f * density
        val statusGap = 5f * density

        val bottomReserved = pillGap + pillH + statusGap + statusBlockH + padBottom
        val topInset = padTop + tickStart + tickMajor + tickPad
        val maxRadiusByHeight = (h - topInset - stroke / 2f - bottomReserved) / 2f
        val maxRadiusByWidth = w / 2f - padX - stroke / 2f - tickMajor
        val radius = minOf(maxRadiusByWidth, maxRadiusByHeight)
            .coerceAtLeast(minOf(12f * density, minOf(w, h) * 0.10f))
        val cy = topInset + radius
        arcRect.set(cx - radius, cy - radius, cx + radius, cy + radius)

        val startAngle = 135f
        val sweepTotal = 270f

        // Track arc.
        arcPaint.strokeWidth = stroke
        arcPaint.color = palette.track
        canvas.drawArc(arcRect, startAngle, sweepTotal, false, arcPaint)

        // Progress arc.
        val value = state.smoothedLph
        val fraction = if (value != null && value.isFinite() && maxLph > 0) (value / maxLph).toFloat().coerceIn(0f, 1f) else 0f
        if (fraction > 0f) {
            arcPaint.color = activeColor
            canvas.drawArc(arcRect, startAngle, sweepTotal * fraction, false, arcPaint)
        }

        // Scale ticks (11 marks, 0..max).
        tickPaint.strokeWidth = maxOf(1.5f * density, stroke * 0.16f)
        tickPaint.color = palette.textSecondary
        for (i in 0..10) {
            val angle = Math.toRadians((startAngle + sweepTotal * i / 10f).toDouble())
            val cos = kotlin.math.cos(angle).toFloat()
            val sin = kotlin.math.sin(angle).toFloat()
            val r1 = radius + tickStart
            val r2 = r1 + (if (i % 5 == 0) tickMajor else tickMinor) * 0.75f
            canvas.drawLine(cx + cos * r1, cy + sin * r1, cx + cos * r2, cy + sin * r2, tickPaint)
        }

        // Central value and unit: shrink to fit both the inner arc width and the height band.
        var valueSize = minOf(88f * scaledDensity, maxOf(14f * density, h * 0.24f))
        var unitSize = minOf(22f * scaledDensity, maxOf(10f * density, h * 0.11f))
        textPaint.textSize = valueSize
        val referenceWidth = maxOf(textPaint.measureText("88.88"), textPaint.measureText(valueText))
        val maxValueWidth = radius * 1.55f
        if (referenceWidth > maxValueWidth && referenceWidth > 0f) {
            valueSize = maxOf(10f * density, valueSize * (maxValueWidth / referenceWidth))
        }
        smallPaint.textSize = unitSize
        val unitWidth = smallPaint.measureText("L/h")
        val maxUnitWidth = radius * 1.35f
        if (unitWidth > maxUnitWidth && unitWidth > 0f) {
            unitSize = maxOf(8f * density, unitSize * (maxUnitWidth / unitWidth))
        }
        textPaint.textSize = valueSize
        val valueFm = textPaint.fontMetrics
        val valueH = valueFm.descent - valueFm.ascent
        smallPaint.textSize = unitSize
        val unitFm = smallPaint.fontMetrics
        val unitH = unitFm.descent - unitFm.ascent
        val unitGap = maxOf(2f * density, unitSize * 0.30f)
        val maxCentralH = radius * 1.45f
        val naturalCentralH = valueH + unitGap + unitH
        if (naturalCentralH > maxCentralH && naturalCentralH > 0f) {
            val scale = (maxCentralH / naturalCentralH).coerceAtMost(1f)
            valueSize = maxOf(10f * density, valueSize * scale)
            unitSize = maxOf(8f * density, unitSize * scale)
            textPaint.textSize = valueSize
            smallPaint.textSize = unitSize
        }
        val finalValueFm = textPaint.fontMetrics
        val finalUnitFm = smallPaint.fontMetrics
        val finalValueH = finalValueFm.descent - finalValueFm.ascent
        val finalUnitH = finalUnitFm.descent - finalUnitFm.ascent
        val finalUnitGap = maxOf(2f * density, unitSize * 0.30f)
        val totalH = finalValueH + finalUnitGap + finalUnitH
        val contentCenterY = cy - radius * 0.02f
        val minTop = cy - radius * 0.78f
        val maxTop = cy + radius * 0.72f - totalH
        val contentTop = (contentCenterY - totalH / 2f).coerceIn(minTop, maxOf(minTop, maxTop))
        val valueBaseline = contentTop - finalValueFm.ascent
        val unitTop = contentTop + finalValueH + finalUnitGap
        val unitBaseline = unitTop - finalUnitFm.ascent

        textPaint.color = if (state.fuel.available) palette.textPrimary else palette.textSecondary
        textPaint.textSize = valueSize
        canvas.drawText(valueText, cx, valueBaseline, textPaint)

        // Trend indicator to the right of the value, clamped inside the gauge.
        if (state.trend != Trend.NONE && state.fuel.available) {
            val arrow = when (state.trend) {
                Trend.RISING -> "▲"
                Trend.FALLING -> "▼"
                else -> "•"
            }
            val arrowSize = minOf(18f * scaledDensity, valueSize * 0.42f)
            smallPaint.typeface = Typeface.create("sans-serif", Typeface.BOLD)
            smallPaint.textSize = arrowSize
            val arrowFm = smallPaint.fontMetrics
            val arrowWidth = smallPaint.measureText(arrow)
            val valueWidth = textPaint.measureText(valueText)
            val desiredX = cx + valueWidth / 2f + 8f * density + arrowWidth / 2f
            val maxX = cx + radius * 0.94f - arrowWidth / 2f
            val arrowX = desiredX.coerceAtMost(maxX)
            if (arrowX - arrowWidth / 2f >= cx + valueWidth / 2f + 2f * density) {
                smallPaint.color = when (state.trend) {
                    Trend.RISING -> palette.warning
                    Trend.FALLING -> palette.ok
                    else -> palette.textSecondary
                }
                val valueCenterY = valueBaseline + (finalValueFm.ascent + finalValueFm.descent) / 2f
                val arrowBaseline = valueCenterY - (arrowFm.ascent + arrowFm.descent) / 2f
                canvas.drawText(arrow, arrowX, arrowBaseline, smallPaint)
            }
            smallPaint.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }

        // Unit: L/h.
        smallPaint.color = palette.textSecondary
        smallPaint.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        smallPaint.textSize = unitSize
        canvas.drawText("L/h", cx, unitBaseline, smallPaint)
        smallPaint.typeface = Typeface.create("sans-serif", Typeface.NORMAL)

        // Provenance pill below the arc.
        val arcBottom = cy + radius + stroke / 2f
        val pillCy = arcBottom + pillGap + pillH / 2f
        val pillLeft = cx - pillW / 2f
        val pillTop = pillCy - pillH / 2f
        val pillColor = when (state.fuel.provenance) {
            FuelProvenance.ECU_MEASURED -> palette.accentSoft
            FuelProvenance.CALCULATED -> blend(palette.surfaceAlt, palette.ok, 0.28f)
            FuelProvenance.ESTIMATED -> blend(palette.surfaceAlt, palette.warning, 0.28f)
            FuelProvenance.MANUAL, FuelProvenance.UNAVAILABLE -> palette.surfaceAlt
        }
        pillPaint.color = pillColor
        canvas.drawRoundRect(pillLeft, pillTop, pillLeft + pillW, pillTop + pillH, pillH / 2f, pillH / 2f, pillPaint)
        pillTextPaint.color = when (state.fuel.provenance) {
            FuelProvenance.ECU_MEASURED -> palette.accent
            FuelProvenance.CALCULATED -> palette.ok
            FuelProvenance.ESTIMATED -> palette.warning
            FuelProvenance.MANUAL, FuelProvenance.UNAVAILABLE -> palette.textSecondary
        }
        pillTextPaint.textSize = pillTextSize
        val pillBaseline = pillCy - (pillFm.ascent + pillFm.descent) / 2f
        canvas.drawText(provenance, cx, pillBaseline, pillTextPaint)

        // Status lines below the pill, fitted horizontally to the view width.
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
        smallPaint.textSize = statusSize
        smallPaint.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        val statusMaxWidth = w - 2f * padX
        val statusTop = pillTop + pillH + statusGap
        smallPaint.color = palette.textSecondary
        canvas.drawText(fitText(line1, smallPaint, statusMaxWidth), cx, statusTop - statusFm.ascent, smallPaint)
        smallPaint.color = if (state.fuel.available) activeColor else palette.textSecondary
        val line2Top = statusTop + statusLineH + statusLineGap
        canvas.drawText(fitText(line2, smallPaint, statusMaxWidth), cx, line2Top - statusFm.ascent, smallPaint)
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
