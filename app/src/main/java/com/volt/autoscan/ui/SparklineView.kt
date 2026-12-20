package com.volt.autoscan.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import com.volt.autoscan.theme.VoltPalette
import kotlin.math.abs
import kotlin.math.max

/**
 * Lightweight Canvas sparkline for the last 60 seconds of a live sensor. No labels, axes, shadows
 * or animations: the normalised trace scrolls right-to-left on a true time axis (newest sample at
 * the right edge) using the palette accent, with a faint baseline for context. It renders nothing
 * beyond a baseline until at least two fresh samples exist.
 */
class SparklineView(context: Context) : View(context) {
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 1.8f * resources.displayMetrics.density
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * resources.displayMetrics.density
    }
    private val path = Path()
    private val fillPath = Path()

    private var points: List<SparkPoint> = emptyList()
    private var nowMs: Long = 0L
    private var windowMs: Long = SparklineBuffer.DEFAULT_WINDOW_MS
    private var accent: Int = VoltPalette.Night.accent
    private var outline: Int = VoltPalette.Night.outline

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        applyPalette(VoltPalette.Night)
    }

    fun applyPalette(palette: VoltPalette) {
        accent = palette.accent
        outline = palette.outline
        invalidate()
    }

    fun update(samples: List<SparkPoint>, nowMs: Long, windowMs: Long = SparklineBuffer.DEFAULT_WINDOW_MS) {
        this.points = samples
        this.nowMs = nowMs
        this.windowMs = windowMs.coerceAtLeast(1_000L)
        contentDescription = if (samples.size < 2) {
            "60 second trend: waiting for samples"
        } else {
            "60 second trend: ${samples.size} samples"
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val pad = 2f * resources.displayMetrics.density
        val bottom = h - pad
        val top = pad
        basePaint.color = Color.argb(70, Color.red(outline), Color.green(outline), Color.blue(outline))
        canvas.drawLine(pad, bottom, w - pad, bottom, basePaint)
        if (points.isEmpty()) return

        val drawable = points.filter { val age = nowMs - it.timestampMs; age in 0..windowMs }
        if (drawable.isEmpty()) return
        val minV = drawable.minOf { it.value }
        val maxV = drawable.maxOf { it.value }
        val span = (maxV - minV).takeIf { it > 1e-9 } ?: max(abs(maxV) * 0.02, 1.0)
        val usableH = (bottom - top).coerceAtLeast(1f)
        val plotW = (w - 2f * pad).coerceAtLeast(1f)
        val right = w - pad
        val density = resources.displayMetrics.density

        path.reset()
        fillPath.reset()
        var lastX = right
        var lastY = bottom
        for ((i, point) in drawable.withIndex()) {
            val age = (nowMs - point.timestampMs).coerceAtLeast(0L)
            val x = right - (age.toFloat() / windowMs.toFloat()) * plotW
            val norm = ((point.value - minV) / span).toFloat()
            val y = bottom - norm * usableH
            if (i == 0) {
                path.moveTo(x, y)
                fillPath.moveTo(x, bottom)
                fillPath.lineTo(x, y)
            } else {
                path.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
            lastX = x
            lastY = y
        }

        if (drawable.size >= 2) {
            linePaint.color = accent
            canvas.drawPath(path, linePaint)
            fillPath.lineTo(lastX, bottom)
            fillPath.close()
            fillPaint.color = Color.argb(38, Color.red(accent), Color.green(accent), Color.blue(accent))
            canvas.drawPath(fillPath, fillPaint)
            dotPaint.color = accent
            canvas.drawCircle(lastX, lastY, 2.2f * density, dotPaint)
        } else {
            dotPaint.color = accent
            canvas.drawCircle(lastX, lastY, 2.0f * density, dotPaint)
        }
    }
}
