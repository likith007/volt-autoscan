package com.volt.autoscan.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import com.volt.autoscan.theme.VoltPalette
import java.util.Locale

/**
 * Lightweight hardware-Canvas gauge for fuel-trim style signed percentages on a fixed
 * [-25%, +25%] scale centred on 0. No alert thresholds are invented: the caller may pass
 * vehicle-verified thresholds, otherwise a valid reading is simply OPTIMAL and missing data N/A.
 */
class CenterZeroTrimGaugeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {
    private var palette: VoltPalette = VoltPalette.Night
    private var label: String = ""
    private var value: Double? = null
    private var status: String = "N/A"
    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        textAlign = Paint.Align.LEFT
    }
    private val strong = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        fontFeatureSettings = "tnum"
        textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()

    init {
        minimumHeight = (92 * density).toInt()
        setLayerType(LAYER_TYPE_HARDWARE, null)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun render(
        label: String,
        value: Double?,
        palette: VoltPalette,
        warmAbs: Double? = null,
        highAbs: Double? = null,
    ) {
        this.palette = palette
        this.label = label
        val valid = value != null && value.isFinite()
        this.value = if (valid) value else null
        this.status = when {
            !valid -> "N/A"
            highAbs != null && kotlin.math.abs(value!!) >= highAbs -> "HIGH"
            warmAbs != null && kotlin.math.abs(value!!) >= warmAbs -> "WARM"
            else -> "OPTIMAL"
        }
        contentDescription = "$label: " + if (valid) String.format(Locale.US, "%+.1f%%", value) else "--" + ", $status"
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val p = palette
        val pad = 10f * density
        val radius = 12f * density

        // Glass card body.
        fill.color = p.glassTop
        canvas.drawRoundRect(0f, 0f, w, h, radius, radius, fill)
        stroke.color = p.glassBorder
        stroke.strokeWidth = 1f * density
        canvas.drawRoundRect(0.5f * density, 0.5f * density, w - 0.5f * density, h - 0.5f * density, radius, radius, stroke)

        // Header label + status badge.
        text.textSize = 9f * scaledDensity
        text.color = p.textSecondary
        canvas.drawText(label.uppercase(Locale.US), pad, 17f * scaledDensity, text)
        text.textAlign = Paint.Align.RIGHT
        text.color = when (status) {
            "OPTIMAL" -> p.ok
            "WARM" -> p.warning
            "HIGH" -> p.critical
            else -> p.textMuted
        }
        canvas.drawText(status, w - pad, 17f * scaledDensity, text)
        text.textAlign = Paint.Align.LEFT

        // Centred scale bar around zero.
        val barLeft = pad + 12f * density
        val barRight = w - pad - 12f * density
        val barTop = h * 0.47f
        val barBottom = barTop + 9f * density
        val mid = (barLeft + barRight) / 2f
        rect.set(barLeft, barTop, barRight, barBottom)
        fill.color = p.track
        canvas.drawRoundRect(rect, 4.5f * density, 4.5f * density, fill)
        stroke.color = p.outline
        stroke.strokeWidth = 1f * density
        canvas.drawLine(mid, barTop - 4f * density, mid, barBottom + 4f * density, stroke)

        // Tick labels -25 / 0 / +25.
        text.textSize = 7.5f * scaledDensity
        text.color = p.textMuted
        text.textAlign = Paint.Align.LEFT
        canvas.drawText("-25", barLeft, h - 10f * density, text)
        text.textAlign = Paint.Align.CENTER
        canvas.drawText("0", mid, h - 10f * density, text)
        text.textAlign = Paint.Align.RIGHT
        canvas.drawText("+25", barRight, h - 10f * density, text)

        val v = value
        if (v != null) {
            val frac = ((v.coerceIn(-25.0, 25.0)) / 25.0).toFloat()
            val endX = mid + frac * (barRight - mid)
            val color = when {
                status == "HIGH" -> p.critical
                status == "WARM" -> p.warning
                else -> if (v >= 0) p.accent else p.sapphire
            }
            rect.set(minOf(mid, endX), barTop, maxOf(mid, endX), barBottom)
            fill.color = color
            canvas.drawRoundRect(rect, 4.5f * density, 4.5f * density, fill)
            fill.color = color
            canvas.drawCircle(endX, barTop + 4.5f * density, 5.5f * density, fill)
        }

        // Large tabular numeric value.
        strong.textSize = 20f * scaledDensity
        strong.color = if (value == null) p.textMuted else p.textPrimary
        strong.textAlign = Paint.Align.CENTER
        val shown = value?.let { String.format(Locale.US, "%+.1f%%", it) } ?: "--"
        canvas.drawText(shown, w / 2f, h * 0.33f, strong)
    }
}
