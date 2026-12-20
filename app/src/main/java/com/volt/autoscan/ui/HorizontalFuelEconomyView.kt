package com.volt.autoscan.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import com.volt.autoscan.telemetry.FuelUiState
import com.volt.autoscan.theme.VoltPalette
import java.util.Locale

/**
 * Horizontal DRIVE fuel-economy cluster on a hardware-accelerated Canvas.
 *
 * Shows a glowing emerald/sapphire/amber/crimson km/L scale (ticks 0/20/40/50 at the default
 * configurable 50 km/L maximum), a filled economy bar, an average triangle marker, the large
 * tabular value, remaining range, IDLE L/h at <= 2 km/h and a muted STANDBY state offline.
 * The glow animation uses an on-screen-only ValueAnimator and no blur/render-effect layers.
 */
class HorizontalFuelEconomyView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var palette: VoltPalette = VoltPalette.Night
    private var state: FuelUiState = FuelUiState()
    private var maxKmPerL: Double = 50.0
    private var rangeKm: Double? = null
    private var averageKmPerL: Double? = null
    private var offline: Boolean = true

    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity

    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val barTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val barFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        fontFeatureSettings = "tnum"
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        fontFeatureSettings = "tnum"
        textAlign = Paint.Align.LEFT
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        fontFeatureSettings = "tnum"
    }
    private val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val barRect = RectF()
    private val glowRect = RectF()
    private val fillRect = RectF()
    private var barShader: LinearGradient? = null
    private var barShaderKey: String? = null
    private val markerPath = Path()

    private var pulse: Float = 0.5f
    private var animator: ValueAnimator? = null

    init {
        // Hardware layer keeps the gradient/glow rendering on the GPU without software blur.
        setLayerType(LAYER_TYPE_HARDWARE, null)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        minimumHeight = (168 * density).toInt()
    }

    fun render(
        state: FuelUiState,
        palette: VoltPalette,
        maxKmPerL: Double = 50.0,
        rangeKm: Double? = null,
        averageKmPerL: Double? = null,
        offline: Boolean = state.speedKph == null && !state.telemetryFresh,
        maxLph: Double = 50.0,
    ) {
        this.state = state
        this.palette = palette
        this.maxKmPerL = if (maxKmPerL.isFinite() && maxKmPerL > 0.0) maxKmPerL else 50.0
        this.rangeKm = rangeKm?.takeIf { it.isFinite() && it >= 0.0 }
        this.averageKmPerL = averageKmPerL?.takeIf { it.isFinite() && it >= 0.0 }
        this.offline = offline
        val valueText = if (offline) "--.- km/L" else DisplayKm.formatKmPerL(state.kmPerL)
        val status = when {
            offline -> "STANDBY"
            state.fuel.idle || (state.speedKph != null && state.speedKph <= 2.0) ->
                "IDLE" + (state.smoothedLph ?: state.fuel.litresPerHour)?.let { String.format(Locale.US, " · %.1f L/h", it) }.orEmpty()
            else -> "LIVE"
        }
        contentDescription = "Fuel economy $valueText, $status, range ${rangeKm?.let { String.format(Locale.US, "%.0f km", it) } ?: "not available"}"
        invalidate()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) startPulse() else stopPulse()
    }

    override fun onDetachedFromWindow() {
        stopPulse()
        super.onDetachedFromWindow()
    }

    private fun startPulse() {
        if (animator?.isStarted == true) {
            if (animator?.isPaused == true) animator?.resume()
            return
        }
        animator = ValueAnimator.ofFloat(0.0f, 1.0f).apply {
            duration = 1900L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = LinearInterpolator()
            addUpdateListener {
                pulse = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stopPulse() {
        animator?.cancel()
        animator = null
    }

    @SuppressLint("DrawAllocation")
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val p = palette

        val radius = 16f * density
        cardPaint.color = p.surface
        canvas.drawRoundRect(0f, 0f, w, h, radius, radius, cardPaint)
        borderPaint.color = p.outline
        borderPaint.strokeWidth = 1f * density
        canvas.drawRoundRect(0.5f * density, 0.5f * density, w - 0.5f * density, h - 0.5f * density, radius, radius, borderPaint)

        val pad = 14f * density
        val top = 8f * density
        labelPaint.textSize = 10f * scaledDensity
        labelPaint.letterSpacing = 0.08f
        labelPaint.color = p.accent
        labelPaint.textAlign = Paint.Align.LEFT
        canvas.drawText("FUEL ECONOMY", pad, top + 10f * scaledDensity, labelPaint)

        // Status pill (top right): STANDBY / IDLE / LIVE.
        val speed = state.speedKph
        val idleNow = state.fuel.idle || (speed != null && speed <= 2.0)
        val status = when {
            offline -> "STANDBY"
            idleNow -> "IDLE"
            else -> "LIVE"
        }
        val statusColor = when {
            offline -> p.textSecondary
            idleNow -> p.warning
            else -> p.ok
        }
        labelPaint.textAlign = Paint.Align.RIGHT
        labelPaint.color = statusColor
        canvas.drawText(status, w - pad, top + 10f * scaledDensity, labelPaint)

        // Large tabular value.
        val valueText = if (offline) "--.-" else state.kmPerL?.let { String.format(Locale.US, "%.1f", it) } ?: "--.-"
        valuePaint.textSize = (30f * scaledDensity).coerceAtMost(h * 0.28f)
        valuePaint.color = if (offline) p.textSecondary else economyColor(state.kmPerL, p, maxKmPerL)
        canvas.drawText(valueText, pad, top + 48f * scaledDensity, valuePaint)
        val valueWidth = valuePaint.measureText(valueText)
        labelPaint.textAlign = Paint.Align.LEFT
        labelPaint.textSize = 10f * scaledDensity
        labelPaint.color = p.textSecondary
        canvas.drawText("km/L", pad + valueWidth + 6f * density, top + 46f * scaledDensity, labelPaint)

        // Economy bar geometry.
        val barTop = top + 76f * scaledDensity
        val barHeight = 12f * density
        val barLeft = pad
        val barRight = w - pad
        val barBottom = barTop + barHeight
        barRect.set(barLeft, barTop, barRight, barBottom)
        val barRadius = barHeight / 2f
        barTrackPaint.color = p.track
        canvas.drawRoundRect(barRect, barRadius, barRadius, barTrackPaint)

        val max = maxKmPerL.toFloat()
        val shaderKey = "${w.toInt()}|${p.name}|${p.isLight}"
        val shader = if (shaderKey == barShaderKey && barShader != null) {
            barShader!!
        } else {
            LinearGradient(
                barLeft, 0f, barRight, 0f,
                intArrayOf(
                    p.critical,
                    p.warning,
                    if (p.isLight) 0xFF0369A1.toInt() else 0xFF38BDF8.toInt(),
                    p.ok,
                ),
                floatArrayOf(0f, 0.28f, 0.58f, 0.85f),
                Shader.TileMode.CLAMP,
            ).also {
                barShader = it
                barShaderKey = shaderKey
            }
        }
        val fraction = state.kmPerL?.takeIf { it.isFinite() && !offline }?.let { (it / maxKmPerL).coerceIn(0.0, 1.0).toFloat() } ?: 0f
        if (fraction > 0.001f) {
            val fillRight = barLeft + (barRight - barLeft) * fraction
            glowRect.set(
                barLeft - 2f * density, barTop - (3f * density + 3f * density * pulse),
                fillRight + 2f * density, barBottom + (3f * density + 3f * density * pulse),
            )
            glowPaint.shader = shader
            glowPaint.alpha = (55 + (70 * (1f - pulse).coerceIn(0f, 1f))).toInt()
            canvas.drawRoundRect(glowRect, barRadius + 3f * density, barRadius + 3f * density, glowPaint)
            barFillPaint.shader = shader
            fillRect.set(barLeft, barTop, maxOf(fillRight, barLeft + barHeight), barBottom)
            canvas.drawRoundRect(fillRect, barRadius, barRadius, barFillPaint)
            // Active leading dot.
            markerPaint.color = Color.WHITE
            markerPaint.alpha = 210
            canvas.drawCircle(maxOf(fillRight, barLeft + barHeight), (barTop + barBottom) / 2f, 2.5f * density, markerPaint)
        }

        // Ticks 0 / 20 / 40 / 50 (scaled proportionally for a custom maximum).
        val tickValues = listOf(0.0, maxKmPerL * 0.4, maxKmPerL * 0.8, maxKmPerL)
        tickPaint.strokeWidth = 1.5f * density
        tickPaint.color = p.textSecondary
        textPaint.textSize = 9f * scaledDensity
        textPaint.color = p.textSecondary
        textPaint.textAlign = Paint.Align.CENTER
        for ((index, tick) in tickValues.withIndex()) {
            val f = (tick / maxKmPerL).toFloat().coerceIn(0f, 1f)
            val x = barLeft + (barRight - barLeft) * f
            canvas.drawLine(x, barBottom + 2f * density, x, barBottom + 6f * density, tickPaint)
            val label = String.format(Locale.US, "%.0f", tick)
            val labelX = when (index) {
                0 -> barLeft + textPaint.measureText(label) / 2f
                tickValues.lastIndex -> barRight - textPaint.measureText(label) / 2f
                else -> x
            }
            canvas.drawText(label, labelX, barBottom + 17f * scaledDensity, textPaint)
        }

        // Average triangle marker above the bar.
        averageKmPerL?.let { avg ->
            val f = (avg / max).coerceIn(0.0, 1.0).toFloat()
            val x = barLeft + (barRight - barLeft) * f
            val baseY = barTop - 4f * density
            markerPath.reset()
            markerPath.moveTo(x, baseY)
            markerPath.lineTo(x - 5f * density, baseY - 7f * density)
            markerPath.lineTo(x + 5f * density, baseY - 7f * density)
            markerPath.close()
            markerPaint.color = p.accent
            markerPaint.alpha = 235
            canvas.drawPath(markerPath, markerPaint)
        }

        // Footer: range, idle fuel rate or muted standby.
        val footerY = h - 12f * density
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = 11f * scaledDensity
        textPaint.color = if (offline) p.textSecondary else p.textPrimary
        val rangeText = when {
            offline -> "STANDBY · connect to read fuel data"
            rangeKm == null -> "Range -- km"
            else -> String.format(Locale.US, "Range %.0f km", rangeKm)
        }
        canvas.drawText(rangeText, pad, footerY, textPaint)
        val idleOrRate = when {
            offline -> "--"
            idleNow ->
                (state.smoothedLph ?: state.fuel.litresPerHour)?.let { String.format(Locale.US, "IDLE · %.1f L/h", it) } ?: "IDLE · -- L/h"
            else -> (state.smoothedLph ?: state.fuel.litresPerHour)?.let { String.format(Locale.US, "%.2f L/h", it) } ?: "-- L/h"
        }
        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.color = p.textSecondary
        canvas.drawText(idleOrRate, w - pad, footerY, textPaint)
    }

    private fun economyColor(kmPerL: Double?, p: VoltPalette, max: Double): Int {
        val v = kmPerL?.takeIf { it.isFinite() } ?: return p.textSecondary
        val f = (v / max).coerceIn(0.0, 1.0)
        return when {
            f < 0.25 -> p.critical
            f < 0.45 -> p.warning
            f < 0.70 -> if (p.isLight) 0xFF0369A1.toInt() else 0xFF38BDF8.toInt()
            else -> p.ok
        }
    }
}

private object DisplayKm {
    fun formatKmPerL(value: Double?): String =
        if (value == null || !value.isFinite()) "--.- km/L" else String.format(Locale.US, "%.1f km/L", value)
}
