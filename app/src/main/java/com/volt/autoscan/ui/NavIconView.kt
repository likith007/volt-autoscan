package com.volt.autoscan.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.volt.autoscan.theme.VoltPalette

/** Exactly six primary destinations. No quick/mode pseudo-slots in the navigation rail. */
enum class NavIcon { DRIVE, HEALTH, GARAGE, INSIGHTS, HISTORY, SETTINGS }

/** Small hand-drawn Canvas icons used by the rail (no external icon library). */
class NavIconView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {
    private var icon: NavIcon = NavIcon.DRIVE
    private var color: Int = VoltPalette.Night.accent
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val path = Path()
    private val rect = RectF()

    fun setIcon(icon: NavIcon, color: Int) {
        this.icon = icon
        this.color = color
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val s = minOf(w, h)
        val cx = w / 2f
        val cy = h / 2f
        paint.color = color
        paint.strokeWidth = s * 0.075f
        fill.color = color
        val r = s * 0.36f
        when (icon) {
            NavIcon.DRIVE -> {
                rect.set(cx - r, cy - r, cx + r, cy + r)
                canvas.drawArc(rect, 150f, 240f, false, paint)
                val angle = Math.toRadians(225.0)
                val nx = cx + (r * 0.62f) * kotlin.math.cos(angle).toFloat()
                val ny = cy + (r * 0.62f) * kotlin.math.sin(angle).toFloat()
                canvas.drawLine(cx, cy, nx, ny, paint)
                canvas.drawCircle(cx, cy, s * 0.075f, fill)
            }
            NavIcon.HEALTH -> {
                // Heartbeat / pulse trace: live validated sensor health.
                path.reset()
                path.moveTo(cx - r, cy)
                path.lineTo(cx - r * 0.48f, cy)
                path.lineTo(cx - r * 0.24f, cy - r * 0.72f)
                path.lineTo(cx + r * 0.1f, cy + r * 0.78f)
                path.lineTo(cx + r * 0.36f, cy)
                path.lineTo(cx + r, cy)
                canvas.drawPath(path, paint)
                canvas.drawLine(cx - r * 0.05f, cy - r * 0.92f, cx + r * 0.62f, cy - r * 0.92f, paint)
            }
            NavIcon.GARAGE -> {
                // Garage outline with door slats.
                path.reset()
                path.moveTo(cx - r, cy - r * 0.12f)
                path.lineTo(cx - r, cy - r * 0.55f)
                path.lineTo(cx, cy - r)
                path.lineTo(cx + r, cy - r * 0.55f)
                path.lineTo(cx + r, cy - r * 0.12f)
                path.lineTo(cx + r, cy + r * 0.8f)
                path.lineTo(cx - r, cy + r * 0.8f)
                path.close()
                canvas.drawPath(path, paint)
                canvas.drawLine(cx - r * 0.52f, cy + r * 0.16f, cx + r * 0.52f, cy + r * 0.16f, paint)
                canvas.drawLine(cx - r * 0.52f, cy + r * 0.48f, cx + r * 0.52f, cy + r * 0.48f, paint)
            }
            NavIcon.INSIGHTS -> {
                // Trend line over three bars.
                canvas.drawLine(cx - r * 0.82f, cy + r * 0.72f, cx - r * 0.82f, cy + r * 0.15f, paint)
                canvas.drawLine(cx - r * 0.1f, cy + r * 0.72f, cx - r * 0.1f, cy - r * 0.22f, paint)
                canvas.drawLine(cx + r * 0.62f, cy + r * 0.72f, cx + r * 0.62f, cy - r * 0.52f, paint)
                path.reset()
                path.moveTo(cx - r, cy + r * 0.42f)
                path.lineTo(cx - r * 0.1f, cy - r * 0.06f)
                path.lineTo(cx + r * 0.38f, cy - r * 0.4f)
                path.lineTo(cx + r * 0.86f, cy - r * 0.86f)
                canvas.drawPath(path, paint)
                canvas.drawLine(cx + r * 0.86f, cy - r * 0.86f, cx + r * 0.44f, cy - r * 0.88f, paint)
            }
            NavIcon.HISTORY -> {
                canvas.drawCircle(cx, cy, r, paint)
                canvas.drawLine(cx, cy, cx, cy - r * 0.62f, paint)
                canvas.drawLine(cx, cy, cx + r * 0.48f, cy + r * 0.22f, paint)
                // Arrow tick at top-left.
                canvas.drawLine(cx - r, cy - r * 0.2f, cx - r * 1.05f, cy - r * 0.72f, paint)
            }
            NavIcon.SETTINGS -> {
                // Gear: hub, ring and eight teeth.
                canvas.drawCircle(cx, cy, r * 0.62f, paint)
                canvas.drawCircle(cx, cy, r * 0.2f, fill)
                val outer = r * 0.94f
                val inner = r * 0.72f
                for (i in 0 until 8) {
                    val a = Math.toRadians(i * 45.0)
                    val cos = kotlin.math.cos(a).toFloat()
                    val sin = kotlin.math.sin(a).toFloat()
                    canvas.drawLine(cx + inner * cos, cy + inner * sin, cx + outer * cos, cy + outer * sin, paint)
                }
            }
        }
    }
}
