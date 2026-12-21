package com.volt.autoscan.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import com.volt.autoscan.theme.VoltPalette
import java.util.Locale

/**
 * Hero average-economy 270-degree open arc (start 135 degrees). Gradient runs
 * emerald -> lime -> gold -> bronze, with a restrained glow, gold pump icon, large tabular
 * white value and "--.-" when no verified average exists. All shaders/paints/paths are
 * preallocated so live 4 Hz updates never allocate during draw.
 */
class AverageEconomyArcView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {
    private var averageKmPerL: Double? = null
    private var maxKmPerL: Double = 50.0
    private var unitLabel: String = "km/L"
    private var palette: VoltPalette = VoltPalette.Night
    private var animatedFraction: Float = 0f

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pumpPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val glyphPath = Path()
    private val matrix = Matrix()
    private val sweepColors = intArrayOf(
        0xFF00E676.toInt(), 0xFF32E65C.toInt(), 0xFFE6FF2E.toInt(),
        0xFFFFD54F.toInt(), 0xFFF8D568.toInt(), 0xFFD4AF37.toInt(), 0xFF785314.toInt(),
    )
    private val sweepPositions = floatArrayOf(0f, 0.20f, 0.45f, 0.62f, 0.78f, 0.90f, 1f)
    private var sweepShader: SweepGradient? = null
    private var shaderWidth = -1
    private var shaderHeight = -1
    private val boldTypeface: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
    private val normalTypeface: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)

    fun render(averageKmPerL: Double?, palette: VoltPalette, maxKmPerL: Double = 50.0) {
        this.averageKmPerL = averageKmPerL?.takeIf { it.isFinite() && it >= 0.0 }
        this.palette = palette
        this.maxKmPerL = maxKmPerL.coerceIn(10.0, 100.0)
        val target = ((this.averageKmPerL ?: 0.0) / this.maxKmPerL).coerceIn(0.0, 1.0).toFloat()
        // Keep the Canvas view allocation-free during live 4 Hz updates; snap to the measured value.
        if (kotlin.math.abs(animatedFraction - target) > 0.0005f) {
            animatedFraction = target
            invalidate()
        }
        contentDescription = if (averageKmPerL == null) "Average fuel economy unavailable"
        else "Average fuel economy ${String.format(Locale.US, "%.1f", averageKmPerL)} kilometres per litre"
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        buildShader(w, h)
    }

    private fun buildShader(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        if (w == shaderWidth && h == shaderHeight && sweepShader != null) return
        shaderWidth = w
        shaderHeight = h
        val cx = w * 0.5f
        val cy = h * 0.43f
        sweepShader = SweepGradient(cx, cy, sweepColors, sweepPositions).apply {
            matrix.setRotate(START_ANGLE, cx, cy)
            setLocalMatrix(matrix)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w * 0.5f
        val cy = h * 0.43f
        val radius = minOf(w * 0.345f, h * 0.33f)
        val strokeW = (radius * 0.155f).coerceIn(context.dp(11f), context.dp(16f))
        val left = cx - radius
        val top = cy - radius
        val right = cx + radius
        val bottom = cy + radius
        rect.set(left, top, right, bottom)

        // Track.
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = strokeW
        paint.color = palette.track
        canvas.drawArc(rect, START_ANGLE, SWEEP_ANGLE, false, paint)

        // Restrained low-alpha glow behind the measured portion.
        if (animatedFraction > 0.001f) {
            paint.color = Color.argb(46, 248, 213, 104)
            paint.strokeWidth = strokeW + context.dp(9f)
            canvas.drawArc(rect, START_ANGLE, SWEEP_ANGLE * animatedFraction, false, paint)
        }

        // Gradient metering: emerald -> green -> lime -> gold -> bronze.
        paint.shader = sweepShader
        paint.strokeWidth = strokeW
        if (animatedFraction > 0.001f) {
            canvas.drawArc(rect, START_ANGLE, SWEEP_ANGLE * animatedFraction, false, paint)
        }
        paint.shader = null

        // Gold pump glyph above the value.
        val iconSize = radius * 0.36f
        paint.style = Paint.Style.FILL
        paint.color = 0xFFF8D568.toInt()
        drawFuelPump(canvas, cx, cy - radius * 0.38f, iconSize)

        // Value + unit.
        paint.typeface = boldTypeface
        paint.textAlign = Paint.Align.CENTER
        paint.fontFeatureSettings = "tnum"
        paint.color = palette.textPrimary
        val valueText = averageKmPerL?.let { String.format(Locale.US, "%.1f", it) } ?: "--.-"
        paint.textSize = radius * 0.54f
        canvas.drawText(valueText, cx, cy + radius * 0.34f, paint)
        paint.typeface = normalTypeface
        paint.color = palette.textSecondary
        paint.textSize = radius * 0.215f
        canvas.drawText(unitLabel, cx, cy + radius * 0.57f, paint)

        // Caption below the arc.
        paint.color = palette.textSecondary
        paint.textSize = (radius * 0.155f).coerceIn(context.dp(9.5f), context.dp(13f))
        canvas.drawText("Average Fuel Economy", cx, (h - context.dp(10f)).coerceAtLeast(cy + radius + strokeW * 0.5f + context.dp(16f)), paint)
    }

    private fun drawFuelPump(canvas: Canvas, cx: Float, cy: Float, size: Float) {
        val p = pumpPaint
        p.style = Paint.Style.FILL
        p.color = 0xFFF8D568.toInt()
        val bodyW = size * 0.48f
        val bodyH = size * 0.72f
        val bodyLeft = cx - size * 0.34f
        val bodyTop = cy - bodyH * 0.42f
        rect.set(bodyLeft, bodyTop, bodyLeft + bodyW, bodyTop + bodyH)
        canvas.drawRoundRect(rect, size * 0.07f, size * 0.07f, p)
        // Window cut-out.
        p.color = 0xFF0A1526.toInt()
        val win = size * 0.16f
        rect.set(bodyLeft + bodyW * 0.22f, bodyTop + bodyH * 0.16f, bodyLeft + bodyW * 0.22f + win * 2.2f, bodyTop + bodyH * 0.16f + win * 2.1f)
        canvas.drawRoundRect(rect, size * 0.03f, size * 0.03f, p)
        // Hose + nozzle.
        p.color = 0xFFF8D568.toInt()
        p.style = Paint.Style.STROKE
        p.strokeWidth = size * 0.095f
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        glyphPath.reset()
        val hoseStartX = bodyLeft + bodyW
        glyphPath.moveTo(hoseStartX, bodyTop + bodyH * 0.24f)
        glyphPath.lineTo(hoseStartX + size * 0.19f, bodyTop + bodyH * 0.24f)
        glyphPath.quadTo(hoseStartX + size * 0.31f, bodyTop + bodyH * 0.30f, hoseStartX + size * 0.30f, bodyTop + bodyH * 0.58f)
        glyphPath.lineTo(hoseStartX + size * 0.38f, bodyTop + bodyH * 0.66f)
        glyphPath.lineTo(hoseStartX + size * 0.38f, bodyTop + bodyH * 0.86f)
        canvas.drawPath(glyphPath, p)
        p.style = Paint.Style.FILL
        rect.set(bodyLeft - bodyW * 0.18f, bodyTop + bodyH, bodyLeft + bodyW + bodyW * 0.18f, bodyTop + bodyH + size * 0.10f)
        canvas.drawRoundRect(rect, size * 0.04f, size * 0.04f, p)
    }

    companion object {
        const val START_ANGLE = 135f
        const val SWEEP_ANGLE = 270f
    }
}
