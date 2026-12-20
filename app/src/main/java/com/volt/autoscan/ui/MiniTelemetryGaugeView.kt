package com.volt.autoscan.ui

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import com.volt.autoscan.theme.VoltPalette
import java.util.Locale

/**
 * Micro-meter card for DRIVE (RPM / Coolant / Voltage / Engine Load) and the sensor-matched
 * ADVANCED gauges. Draws a 200° arc gauge on a hardware Canvas with an ArgbEvaluator coloured
 * severity sweep; callers can switch to the Minimal Numbers numeric fallback.
 * The pulse ValueAnimator runs only while the view is aggregated visible.
 */
class MiniTelemetryGaugeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    enum class GaugeMode { ARC, LINEAR, CENTER_ZERO }

    private var palette: VoltPalette = VoltPalette.Night
    private var title: String = ""
    private var status: String = "N/A"
    private var valueText: String = "--"
    private var unitText: String = ""
    private var fraction: Float = 0f
    private var gaugeColor: Int = VoltPalette.Night.ok
    private var minimal: Boolean = false
    private var criticalPulse: Boolean = false
    private var stale: Boolean = false
    private var mode: GaugeMode = GaugeMode.ARC
    private var showHeader: Boolean = true
    private var showCard: Boolean = true

    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity
    private val evaluator = ArgbEvaluator()

    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val arcTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        fontFeatureSettings = "tnum"
        textAlign = Paint.Align.CENTER
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        fontFeatureSettings = "tnum"
        textAlign = Paint.Align.CENTER
    }
    private val arcRect = RectF()
    private val rect = android.graphics.RectF()
    private var pulse: Float = 0.5f
    private var animator: ValueAnimator? = null

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        minimumHeight = (116 * density).toInt()
    }

    fun render(
        title: String,
        value: Double?,
        unit: String,
        palette: VoltPalette,
        min: Double,
        max: Double,
        decimals: Int = 0,
        warnFrom: Double? = null,
        criticalFrom: Double? = null,
        lowWarnBelow: Double? = null,
        lowCriticalBelow: Double? = null,
        offline: Boolean = false,
        stale: Boolean = false,
        minimal: Boolean = false,
        criticalPulse: Boolean = false,
        statusOverride: String? = null,
        mode: GaugeMode = GaugeMode.ARC,
        showHeader: Boolean = true,
        showCard: Boolean = true,
    ) {
        this.palette = palette
        this.mode = mode
        this.showHeader = showHeader
        this.showCard = showCard
        this.title = title
        this.unitText = unit
        this.stale = stale || offline || value == null || !value.isFinite()
        this.minimal = minimal
        this.criticalPulse = criticalPulse
        val span = (max - min).takeIf { it > 0.0 && it.isFinite() } ?: 1.0
        val valid = value != null && value.isFinite() && !offline && !stale
        this.fraction = if (valid) ((value!! - min) / span).coerceIn(0.0, 1.0).toFloat() else 0f
        this.valueText = if (valid) String.format(Locale.US, "%.${decimals.coerceIn(0, 3)}f", value) else "--"
        this.gaugeColor = when {
            !valid -> palette.textSecondary
            criticalFrom != null && value!! >= criticalFrom -> palette.critical
            lowCriticalBelow != null && value!! < lowCriticalBelow -> palette.critical
            warnFrom != null && value!! >= warnFrom -> blend(palette.warning, palette.critical, ((value - warnFrom) / ((criticalFrom ?: max) - warnFrom).coerceAtLeast(0.001)).coerceIn(0.0, 1.0))
            lowWarnBelow != null && value!! < lowWarnBelow -> blend(palette.warning, palette.critical, ((lowWarnBelow - value) / (lowWarnBelow - (lowCriticalBelow ?: (lowWarnBelow - 0.5))).coerceAtLeast(0.001)).coerceIn(0.0, 1.0))
            else -> palette.ok
        }
        this.status = statusOverride ?: when {
            offline -> "N/A"
            stale || value == null || !value.isFinite() -> "STALE"
            criticalFrom != null && value >= criticalFrom -> "HIGH"
            lowCriticalBelow != null && value < lowCriticalBelow -> "LOW"
            warnFrom != null && value >= warnFrom -> "WARM"
            lowWarnBelow != null && value < lowWarnBelow -> "LOW"
            else -> "OPTIMAL"
        }
        contentDescription = "$title: ${this.valueText} $unit, ${this.status}" + if (criticalPulse) ", critical alert" else ""
        invalidate()
    }

    /** Numeric fallback renderer used by Minimal Numbers mode. */
    fun renderNumeric(
        title: String,
        value: Double?,
        unit: String,
        palette: VoltPalette,
        min: Double,
        max: Double,
        decimals: Int = 0,
        warnFrom: Double? = null,
        criticalFrom: Double? = null,
        lowWarnBelow: Double? = null,
        lowCriticalBelow: Double? = null,
        offline: Boolean = false,
        stale: Boolean = false,
        criticalPulse: Boolean = false,
    ) = render(
        title, value, unit, palette, min, max, decimals, warnFrom, criticalFrom,
        lowWarnBelow, lowCriticalBelow, offline, stale, minimal = true,
        criticalPulse = criticalPulse,
    )

    private fun blend(from: Int, to: Int, f: Double): Int =
        evaluator.evaluate(f.coerceIn(0.0, 1.0).toFloat(), from, to) as Int

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible && criticalPulse) startPulse() else stopPulse()
    }

    override fun onDetachedFromWindow() {
        stopPulse()
        super.onDetachedFromWindow()
    }

    private fun startPulse() {
        if (animator?.isStarted == true) return
        animator = ValueAnimator.ofFloat(0.0f, 1.0f).apply {
            duration = 620L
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

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val p = palette
        val radius = 14f * density
        if (showCard) {
            cardPaint.color = p.surface
            canvas.drawRoundRect(0f, 0f, w, h, radius, radius, cardPaint)
            borderPaint.color = if (criticalPulse) {
                val alpha = (120 + 135 * pulse).toInt().coerceIn(0, 255)
                (p.critical and 0x00FFFFFF) or (alpha shl 24)
            } else p.outline
            borderPaint.strokeWidth = if (criticalPulse) 1.5f * density else 1f * density
            canvas.drawRoundRect(0.5f * density, 0.5f * density, w - 0.5f * density, h - 0.5f * density, radius, radius, borderPaint)
        }

        val pad = 10f * density
        val topOffset = if (showHeader) 0f else 4f * scaledDensity
        if (showHeader) {
            textPaint.textSize = 9f * scaledDensity
            textPaint.color = p.textSecondary
            textPaint.textAlign = Paint.Align.LEFT
            canvas.drawText(title.uppercase(Locale.US), pad, 16f * scaledDensity, textPaint)
            textPaint.textAlign = Paint.Align.RIGHT
            textPaint.color = when (status) {
                "OPTIMAL" -> p.ok
                "WARM", "STALE", "IDLE" -> p.warning
                "HIGH", "MAX", "CRITICAL" -> p.critical
                else -> p.textSecondary
            }
            canvas.drawText(status, w - pad, 16f * scaledDensity, textPaint)
        }

        if (!minimal) {
            if (mode == GaugeMode.ARC) {
                val stroke = 6f * density
                val arcSize = minOf(w - pad * 2f, (h - 34f * scaledDensity - topOffset).coerceAtLeast(stroke * 4f))
                val cx = w / 2f
                val cy = 18f * scaledDensity + (h - 22f * scaledDensity - topOffset) / 2f + 2f * density
                arcRect.set(cx - arcSize / 2f, cy - arcSize / 2f, cx + arcSize / 2f, cy + arcSize / 2f)
                arcTrackPaint.strokeWidth = stroke
                arcTrackPaint.color = p.track
                arcPaint.strokeWidth = stroke
                arcPaint.color = gaugeColor
                val start = 170f
                val sweep = 200f
                canvas.drawArc(arcRect, start, sweep, false, arcTrackPaint)
                if (fraction > 0.002f) {
                    if (criticalPulse) {
                        glowPaint.strokeWidth = stroke + 6f * density
                        glowPaint.color = (gaugeColor and 0x00FFFFFF) or (((60 + 90 * pulse).toInt().coerceIn(0, 255)) shl 24)
                        glowPaint.alpha = 255 // keep explicit alpha from color
                        canvas.drawArc(arcRect, start, sweep * fraction, false, glowPaint)
                    }
                    canvas.drawArc(arcRect, start, sweep * fraction, false, arcPaint)
                }
            } else {
                // Thermal / linear bar or center-zero balance bar (-25..+25%).
                rect.set(pad, h * 0.50f + topOffset, w - pad, h * 0.50f + topOffset + 8f * density)
                arcTrackPaint.strokeWidth = 0f
                cardPaint.color = p.track
                canvas.drawRoundRect(rect, 4f * density, 4f * density, cardPaint)
                if (mode == GaugeMode.LINEAR) {
                    if (fraction > 0.002f) {
                        rect.right = pad + (w - pad * 2f) * fraction
                        cardPaint.color = gaugeColor
                        canvas.drawRoundRect(rect, 4f * density, 4f * density, cardPaint)
                    }
                } else {
                    val mid = w / 2f
                    textPaint.textSize = 8f * scaledDensity
                    textPaint.color = p.textSecondary
                    textPaint.textAlign = Paint.Align.CENTER
                    canvas.drawLine(mid, rect.top - 2f * density, mid, rect.bottom + 2f * density, arcPaint.apply { color = p.outline; strokeWidth = 1f * density })
                    val f = 1f - fraction // fraction 0 = min (-25), 0.5 = 0, 1 = +25
                    if (kotlin.math.abs(f - 0.5f) > 0.01f) {
                        cardPaint.color = gaugeColor
                        if (f > 0.5f) {
                            rect.left = mid; rect.right = pad + (w - pad * 2f) * f
                        } else {
                            rect.left = pad + (w - pad * 2f) * f; rect.right = mid
                        }
                        canvas.drawRoundRect(rect, 4f * density, 4f * density, cardPaint)
                    }
                }
            }
        }

        valuePaint.textSize = if (minimal) 24f * scaledDensity else if (!showHeader) 20f * scaledDensity else 18f * scaledDensity
        valuePaint.color = if (stale) p.textSecondary else if (status == "HIGH" || status == "MAX" || status == "CRITICAL") p.critical else p.textPrimary
        val valueY = if (minimal) h * 0.62f else if (mode == GaugeMode.ARC) (if (showHeader) h * 0.66f else h * 0.64f) else h * 0.80f
        canvas.drawText(valueText, w / 2f, valueY, valuePaint)
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = 9f * scaledDensity
        textPaint.color = p.textSecondary
        canvas.drawText(unitText, w / 2f, valueY + 13f * scaledDensity, textPaint)
    }
}
