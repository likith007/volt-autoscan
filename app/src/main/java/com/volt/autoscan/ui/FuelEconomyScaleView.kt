package com.volt.autoscan.ui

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
import com.volt.autoscan.theme.VoltPalette
import java.util.Locale

/**
 * Centre hero meter: ascending-bars icon, "Fuel Economy", 0..max scale (default 50 km/L) with
 * major labels 0/20/40/max and minor ticks 10/30, rounded glass track with an emerald->lime fill
 * and a white triangle marker locked to the exact same value as the fill. Shaders and paths are
 * preallocated; onDraw performs no allocations.
 */
class FuelEconomyScaleView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {
    private var valueKmPerL: Double? = null
    private var maxKmPerL: Double = 50.0
    private var palette: VoltPalette = VoltPalette.Night
    private var animatedFraction: Float = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val path = Path()
    private val boldTypeface: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
    private val normalTypeface: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    private val fillColors = intArrayOf(
        0xFF00E676.toInt(), 0xFF32E65C.toInt(), 0xFFE6FF2E.toInt(), 0xFFF8D568.toInt(),
    )
    private val fillPositions = floatArrayOf(0f, 0.42f, 0.82f, 1f)
    private val barHeights = floatArrayOf(8f, 16f, 24f)
    private var fillShader: LinearGradient? = null
    private var shaderWidth = -1
    private var shaderDensity = -1f

    fun render(valueKmPerL: Double?, maxKmPerL: Double, palette: VoltPalette) {
        this.valueKmPerL = valueKmPerL?.takeIf { it.isFinite() && it >= 0.0 }
        this.maxKmPerL = maxKmPerL.coerceIn(10.0, 100.0)
        this.palette = palette
        val target = ((this.valueKmPerL ?: 0.0) / this.maxKmPerL).coerceIn(0.0, 1.0).toFloat()
        if (kotlin.math.abs(animatedFraction - target) > 0.0005f) {
            animatedFraction = target
            invalidate()
        }
        contentDescription = if (valueKmPerL == null) "Fuel economy meter, value unavailable, scale 0 to ${maxKmPerL.toInt()} kilometres per litre"
        else "Fuel economy meter ${String.format(Locale.US, "%.1f", valueKmPerL)} kilometres per litre on a 0 to ${maxKmPerL.toInt()} scale"
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        buildShader(w)
    }

    private fun buildShader(w: Int) {
        if (w <= 0) return
        val density = resources.displayMetrics.density
        if (w == shaderWidth && density == shaderDensity && fillShader != null) return
        shaderWidth = w
        shaderDensity = density
        val left = context.dp(18f)
        val right = w - context.dp(18f)
        fillShader = LinearGradient(
            left, 0f, right, 0f, fillColors, fillPositions, Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // Ascending gold bars + title centred across the top.
        paint.typeface = boldTypeface
        paint.textAlign = Paint.Align.LEFT
        paint.textSize = context.dp(17f)
        val title = "Fuel Economy"
        val titleW = paint.measureText(title)
        val barsW = context.dp(24f)
        val gap = context.dp(8f)
        val startX = (w - (titleW + gap + barsW)) / 2f
        val baseY = context.dp(26f)
        val barColor = 0xFFF8D568.toInt()
        paint.color = barColor
        val barW = context.dp(4.5f)
        for (i in 0..2) {
            val x = startX + i * (barW + context.dp(2.5f))
            rect.set(x, baseY - context.dp(barHeights[i]), x + barW, baseY)
            canvas.drawRoundRect(rect, barW * 0.3f, barW * 0.3f, paint)
        }
        paint.color = palette.textPrimary
        canvas.drawText(title, startX + barsW + gap, context.dp(24f), paint)

        // Divider below header.
        paint.color = Color.argb(120, 43, 74, 120)
        paint.strokeWidth = context.dp(1f)
        val divY = context.dp(36f)
        canvas.drawLine(context.dp(8f), divY, w - context.dp(8f), divY, paint)

        // Scale geometry.
        val left = context.dp(18f)
        val right = w - context.dp(18f)
        val barTop = divY + context.dp(42f)
        val barH = context.dp(26f)
        val barBottom = barTop + barH
        val barY = barTop + barH / 2f

        // Labels and ticks.
        val tickStep = if (maxKmPerL >= 50.0) 10.0 else maxKmPerL / 5.0
        val steps = (maxKmPerL / tickStep).toInt().coerceAtLeast(1)
        paint.typeface = normalTypeface
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = context.dp(11.5f)
        for (i in 0..steps) {
            val v = tickStep * i
            val frac = (v / maxKmPerL).coerceIn(0.0, 1.0).toFloat()
            val x = left + (right - left) * frac
            val major = i == 0 || i == steps || kotlin.math.abs(v % 20.0) < 0.001
            paint.color = palette.textSecondary
            paint.strokeWidth = if (major) context.dp(1.5f) else context.dp(1f)
            canvas.drawLine(x, barTop - context.dp(if (major) 10f else 7f), x, barTop - context.dp(1f), paint)
            if (major) {
                val label = if (i == steps) "${trim(maxKmPerL)} km/L" else trim(v)
                paint.color = if (i == 0) palette.textSecondary else palette.textSecondary
                val labelY = barTop - context.dp(15f)
                if (i == 0) {
                    paint.textAlign = Paint.Align.LEFT
                    canvas.drawText(label, x - context.dp(4f), labelY, paint)
                } else if (i == steps) {
                    paint.textAlign = Paint.Align.RIGHT
                    canvas.drawText(label, right, labelY, paint)
                } else {
                    paint.textAlign = Paint.Align.CENTER
                    canvas.drawText(label, x, labelY, paint)
                }
            }
        }
        // Individually match the reference scale ticks/labels when max is 50 (0, 20, 40, 50 km/L; minor 10, 30).
        paint.textAlign = Paint.Align.LEFT

        // Track with faint border.
        rect.set(left, barTop, right, barBottom)
        paint.style = Paint.Style.FILL
        paint.color = 0xFF0E1A2C.toInt()
        canvas.drawRoundRect(rect, context.dp(13f), context.dp(13f), paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = context.dp(1.2f)
        paint.color = 0xFF263B59.toInt()
        canvas.drawRoundRect(rect, context.dp(13f), context.dp(13f), paint)

        // Gradient portion equal to the value, plus a restrained glow.
        val progress = (animatedFraction.coerceIn(0f, 1f))
        if (progress > 0.002f) {
            val fillRight = left + (right - left) * progress
            val inset = context.dp(1.5f)
            rect.set(left + inset, barTop + inset, right - inset, barBottom - inset)
            canvas.save()
            canvas.clipRect(left, barTop, fillRight.coerceAtLeast(left + context.dp(1f)), barBottom)
            paint.style = Paint.Style.FILL
            paint.color = Color.argb(50, 50, 230, 92)
            canvas.drawRoundRect(rect, context.dp(12f), context.dp(12f), paint)
            paint.shader = fillShader
            canvas.drawRoundRect(rect, context.dp(12f), context.dp(12f), paint)
            paint.shader = null
            canvas.restore()
        }

        // White triangle marker positioned at exactly the same fraction as the fill.
        val markerX = left + (right - left) * progress
        val triHalf = context.dp(11f)
        val triTop = barBottom + context.dp(8f)
        val triH = context.dp(18f)
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(40, 255, 255, 255)
        path.reset()
        path.moveTo(markerX, triTop + triH + context.dp(4f))
        path.lineTo(markerX - triHalf - context.dp(3f), triTop - context.dp(2f))
        path.lineTo(markerX + triHalf + context.dp(3f), triTop - context.dp(2f))
        path.close()
        canvas.drawPath(path, paint)
        paint.color = Color.WHITE
        path.reset()
        path.moveTo(markerX, triTop + triH)
        path.lineTo(markerX - triHalf, triTop)
        path.lineTo(markerX + triHalf, triTop)
        path.close()
        canvas.drawPath(path, paint)
    }

    private fun trim(v: Double): String =
        if (v == v.toLong().toDouble()) v.toLong().toString() else String.format(Locale.US, "%.1f", v)
}
