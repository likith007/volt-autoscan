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
import android.graphics.drawable.Drawable
import androidx.appcompat.content.res.AppCompatResources
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import com.volt.autoscan.fuel.FuelProvenance
import com.volt.autoscan.telemetry.DisplayFormat
import com.volt.autoscan.telemetry.FuelUiState
import com.volt.autoscan.theme.VoltPalette
import java.util.Locale

/**
 * Horizontal DRIVE fuel-economy cluster on a hardware-accelerated Canvas.
 *
 * Layout priority (top to bottom):
 *  1. title + honest data-status pill (LIVE / CALCULATED / ESTIMATED / STALE / DEMO / STANDBY /
 *     UNAVAILABLE — never shows simulated data as live);
 *  2. large instantaneous km/L with original bundled vehicle artwork on the right;
 *  3. 0–max km/L horizontal scale (default 0–50 km/L) with green/yellow/red/blue bands, filled
 *     instant-economy bar and average km/L triangle marker;
 *  4. two compact footer rows: reliable range + average km/L, trip distance + accumulated fuel +
 *     instant/idle L/h (all "--" when unavailable).
 *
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
    private var maxLph: Double = 50.0
    private var artworkResId: Int? = null
    private var artworkLabel: String = ""
    private var artworkDrawable: Drawable? = null
    private var artworkDrawableResId: Int = 0
    private var statusLabel: String? = null
    private var statusColorOverride: Int? = null
    private var tripDistanceKm: Double? = null
    private var tripFuelUsedL: Double? = null

    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity

    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val barTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val barFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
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
    private val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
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
        minimumHeight = (156 * density).toInt()
    }

    fun render(
        state: FuelUiState,
        palette: VoltPalette,
        maxKmPerL: Double = 50.0,
        rangeKm: Double? = null,
        averageKmPerL: Double? = null,
        offline: Boolean = state.speedKph == null && !state.telemetryFresh,
        maxLph: Double = 50.0,
        artworkResId: Int? = null,
        artworkLabel: String = "",
        statusLabel: String? = null,
        statusColor: Int? = null,
        tripDistanceKm: Double? = null,
        tripFuelUsedL: Double? = null,
    ) {
        this.state = state
        this.palette = palette
        this.maxKmPerL = if (maxKmPerL.isFinite() && maxKmPerL > 0.0) maxKmPerL else 50.0
        this.rangeKm = rangeKm?.takeIf { it.isFinite() && it >= 0.0 }
        this.averageKmPerL = averageKmPerL?.takeIf { it.isFinite() && it >= 0.0 }
        this.offline = offline
        this.maxLph = if (maxLph.isFinite() && maxLph > 0.0) maxLph else 50.0
        this.artworkResId = artworkResId
        this.artworkLabel = artworkLabel
        this.statusLabel = statusLabel
        this.statusColorOverride = statusColor
        this.tripDistanceKm = tripDistanceKm?.takeIf { it.isFinite() && it >= 0.0 }
        this.tripFuelUsedL = tripFuelUsedL?.takeIf { it.isFinite() && it >= 0.0 }

        val valueText = if (offline) "--.- km/L" else DisplayKm.formatKmPerL(state.kmPerL)
        val status = statusText()
        contentDescription = buildString {
            append("Fuel economy $valueText, status $status")
            append(", average ").append(averageKmPerL?.let { String.format(Locale.US, "%.1f km/L", it) } ?: "not available")
            append(", range ").append(rangeKm?.let { String.format(Locale.US, "%.0f km", it) } ?: "not available")
            append(", trip ").append(tripDistanceKm?.let { String.format(Locale.US, "%.1f km", it) } ?: "not available")
            append(", fuel used ").append(tripFuelUsedL?.let { String.format(Locale.US, "%.2f L", it) } ?: "not available")
            append(", source ").append(DisplayFormat.provenanceLabel(state.fuel))
            append(", ").append(DisplayFormat.confidenceLabel(state.fuel))
            if (artworkLabel.isNotBlank()) append(". Vehicle illustration: $artworkLabel")
        }
        invalidate()
    }

    private fun statusText(): String {
        val speedKph = state.speedKph
        return statusLabel?.takeIf { it.isNotBlank() } ?: when {
        offline -> "STANDBY"
        state.fuel.idle || (speedKph != null && speedKph <= 2.0) -> "IDLE"
        else -> when (state.fuel.provenance) {
            FuelProvenance.ECU_MEASURED -> "LIVE"
            FuelProvenance.CALCULATED -> "CALCULATED"
            FuelProvenance.ESTIMATED -> "ESTIMATED"
            FuelProvenance.MANUAL -> "MANUAL"
            FuelProvenance.UNAVAILABLE -> "UNAVAILABLE"
        }
        }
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
        val d = density
        val top = 8f * d

        // Card surface and hairline border.
        val radius = 16f * d
        cardPaint.color = p.surface
        canvas.drawRoundRect(0f, 0f, w, h, radius, radius, cardPaint)
        borderPaint.color = p.outline
        borderPaint.strokeWidth = 1f * d
        canvas.drawRoundRect(0.5f * d, 0.5f * d, w - 0.5f * d, h - 0.5f * d, radius, radius, borderPaint)

        val pad = 14f * d

        // Row 1: title + honest data-status pill.
        labelPaint.textSize = 9.5f * scaledDensity.coerceAtMost(11f * d)
        labelPaint.letterSpacing = 0.08f
        labelPaint.color = p.accent
        labelPaint.textAlign = Paint.Align.LEFT
        canvas.drawText("FUEL ECONOMY", pad, top + 10f * d, labelPaint)
        val status = statusText().uppercase(Locale.US)
        val statusColor = statusColorOverride ?: when {
            offline -> p.textSecondary
            status.startsWith("DEMO") -> p.accent
            status.startsWith("LIVE") || status.startsWith("CALCULATED") -> p.ok
            status.startsWith("ESTIMATED") || status.startsWith("STALE") -> p.warning
            else -> p.textSecondary
        }
        labelPaint.textAlign = Paint.Align.RIGHT
        labelPaint.color = statusColor
        canvas.drawText(status, w - pad, top + 10f * d, labelPaint)

        // Row 2: large instantaneous economy value + unit, artwork on the right.
        val valueText = if (offline) "--.-" else state.kmPerL?.let { String.format(Locale.US, "%.1f", it) } ?: "--.-"
        val valueSize = (29f * scaledDensity).coerceAtMost(31f * d)
        valuePaint.textSize = valueSize
        valuePaint.color = if (offline) p.textSecondary else economyColor(state.kmPerL, p, maxKmPerL)
        val valueBaseline = top + 44f * d
        // Keep the numeral inside the card even with large font scales.
        val valueTop = valueBaseline - valueSize * 0.78f
        val labelClear = top + 13f * d
        if (valueTop < labelClear) {
            valuePaint.textSize = (valueSize - (labelClear - valueTop)).coerceAtLeast(16f * d)
        }
        canvas.drawText(valueText, pad, valueBaseline, valuePaint)
        val valueWidth = valuePaint.measureText(valueText)
        labelPaint.textAlign = Paint.Align.LEFT
        labelPaint.textSize = 10f * scaledDensity.coerceAtMost(11.5f * d)
        labelPaint.color = p.textSecondary
        val unitX = pad + valueWidth + 6f * d
        canvas.drawText("km/L", unitX, valueBaseline - 4f * d, labelPaint)
        val valueEnd = unitX + labelPaint.measureText("km/L")

        // Row 3: 0..50 km/L horizontal economy scale.
        val barTop = top + 58f * d
        val barHeight = 12f * d
        val barLeft = pad
        val barRight = w - pad
        val barBottom = barTop + barHeight

        // Bundled original artwork fits in the free band above the bar on the right; it is
        // hidden on very narrow widths rather than overlapping the value, scale or status.
        val artRes = artworkResId ?: 0
        if (artRes != 0) {
            val availableW = (w - pad - valueEnd - 8f * d).coerceAtLeast(0f)
            val artH = minOf(26f * d, (barTop - (top + 20f * d) - 6f * d).coerceAtLeast(0f))
            val artW = minOf(artH * 160f / 72f, availableW)
            val drawable = if (artRes == artworkDrawableResId && artworkDrawable != null) {
                artworkDrawable
            } else {
                runCatching { AppCompatResources.getDrawable(context, artRes)?.mutate() }.getOrNull().also {
                    artworkDrawable = it
                    artworkDrawableResId = if (it != null) artRes else 0
                }
            }
            if (drawable != null && artW >= 44f * d && artH >= 18f * d) {
                val finalH = artW * 72f / 160f
                val left = w - pad - artW
                val topY = top + 20f * d + (artH - finalH) / 2f
                drawable.setTint(p.accent)
                drawable.alpha = if (offline) 110 else 220
                drawable.setBounds(left.toInt(), topY.toInt(), (left + artW).toInt(), (topY + finalH).toInt())
                drawable.draw(canvas)
            }
        }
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
                barLeft - 2f * d, barTop - (3f * d + 3f * d * pulse),
                fillRight + 2f * d, barBottom + (3f * d + 3f * d * pulse),
            )
            glowPaint.shader = shader
            glowPaint.alpha = (55 + (70 * (1f - pulse).coerceIn(0f, 1f))).toInt()
            canvas.drawRoundRect(glowRect, barRadius + 3f * d, barRadius + 3f * d, glowPaint)
            barFillPaint.shader = shader
            fillRect.set(barLeft, barTop, maxOf(fillRight, barLeft + barHeight), barBottom)
            canvas.drawRoundRect(fillRect, barRadius, barRadius, barFillPaint)
            markerPaint.color = Color.WHITE
            markerPaint.alpha = 210
            canvas.drawCircle(maxOf(fillRight, barLeft + barHeight), (barTop + barBottom) / 2f, 2.5f * d, markerPaint)
        }

        // Scale ticks and labels (0 / 20 / 40 / 50 at the default 50 km/L maximum).
        val tickValues = listOf(0.0, maxKmPerL * 0.4, maxKmPerL * 0.8, maxKmPerL)
        tickPaint.strokeWidth = 1.5f * d
        tickPaint.color = p.textSecondary
        textPaint.textSize = 9f * scaledDensity.coerceAtMost(10f * d)
        textPaint.color = p.textSecondary
        textPaint.textAlign = Paint.Align.CENTER
        val tickBaseline = barBottom + 12f * d
        for ((index, tick) in tickValues.withIndex()) {
            val f = (tick / maxKmPerL).toFloat().coerceIn(0f, 1f)
            val x = barLeft + (barRight - barLeft) * f
            canvas.drawLine(x, barBottom + 2f * d, x, barBottom + 5f * d, tickPaint)
            val label = String.format(Locale.US, "%.0f", tick)
            val labelX = when (index) {
                0 -> barLeft + textPaint.measureText(label) / 2f
                tickValues.lastIndex -> barRight - textPaint.measureText(label) / 2f
                else -> x
            }
            canvas.drawText(label, labelX, tickBaseline, textPaint)
        }

        // Average km/L triangle marker above the bar.
        averageKmPerL?.let { avg ->
            val f = (avg / max).coerceIn(0.0, 1.0).toFloat()
            val x = barLeft + (barRight - barLeft) * f
            val baseY = barTop - 4f * d
            markerPath.reset()
            markerPath.moveTo(x, baseY)
            markerPath.lineTo(x - 5f * d, baseY - 7f * d)
            markerPath.lineTo(x + 5f * d, baseY - 7f * d)
            markerPath.close()
            markerPaint.color = p.accent
            markerPaint.alpha = 235
            canvas.drawPath(markerPath, markerPaint)
        }

        // Hairline divider, then two compact footer rows.
        val footerDividerY = (h - 38f * d).coerceAtLeast(tickBaseline + 4f * d)
        dividerPaint.color = p.outline
        dividerPaint.strokeWidth = 1f * d
        canvas.drawLine(pad, footerDividerY, w - pad, footerDividerY, dividerPaint)

        val row1Y = h - 23f * d
        val row2Y = h - 7f * d
        textPaint.textSize = 10f * scaledDensity.coerceAtMost(11f * d)

        // Row 1 left: reliable range; row 1 right: average km/L.
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = if (offline || rangeKm == null) p.textSecondary else p.textPrimary
        val rangeText = when {
            offline -> "Range -- km"
            rangeKm == null -> "Range -- km"
            else -> String.format(Locale.US, "Range %.0f km", rangeKm)
        }
        canvas.drawText(rangeText, pad, row1Y, textPaint)
        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.color = if (averageKmPerL == null) p.textSecondary else p.accent
        val avgText = averageKmPerL?.let { String.format(Locale.US, "Avg %.1f km/L", it) } ?: "Avg -- km/L"
        canvas.drawText(avgText, w - pad, row1Y, textPaint)

        // Row 2 left: active trip distance + accumulated fuel; row 2 right: instant/idle L/h.
        val speedNow = state.speedKph
        val idleNow = state.fuel.idle || (speedNow != null && speedNow <= 2.0)
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = p.textSecondary
        val tripText = String.format(
            Locale.US, "Trip %s km · Fuel %s L",
            tripDistanceKm?.let { String.format(Locale.US, "%.1f", it) } ?: "--",
            tripFuelUsedL?.let { String.format(Locale.US, "%.2f", it) } ?: "--",
        )
        // Shrink slightly if both footer cells would collide on a very narrow card.
        textPaint.textAlign = Paint.Align.RIGHT
        val rate = if (offline) null else (state.smoothedLph ?: state.fuel.litresPerHour)
        val rateText = when {
            offline -> "-- L/h"
            idleNow -> rate?.let { String.format(Locale.US, "Idle %.1f L/h", it) } ?: "Idle -- L/h"
            else -> rate?.let { String.format(Locale.US, "Inst %.2f L/h", it) } ?: "Inst -- L/h"
        }
        val rateWidth = textPaint.measureText(rateText)
        val tripAvailable = (w - pad) - (pad + rateWidth + 8f * d)
        var tripShown = tripText
        if (textPaint.measureText(tripShown) > tripAvailable && tripAvailable > 0f) {
            tripShown = String.format(
                Locale.US, "Trip %s · %s L",
                tripDistanceKm?.let { String.format(Locale.US, "%.1f", it) } ?: "--",
                tripFuelUsedL?.let { String.format(Locale.US, "%.2f", it) } ?: "--",
            )
        }
        if (textPaint.measureText(tripShown) > tripAvailable && tripAvailable > 0f) {
            tripShown = "Trip -- km"
        }
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = p.textSecondary
        canvas.drawText(tripShown, pad, row2Y, textPaint)
        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.color = if (offline) p.textSecondary else if (idleNow) p.warning else p.textSecondary
        canvas.drawText(rateText, w - pad, row2Y, textPaint)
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
