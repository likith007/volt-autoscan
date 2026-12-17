package com.volt.autoscan.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.volt.autoscan.theme.VoltPalette

enum class NavIcon { DRIVE, ENGINE, ADVANCED, HISTORY, QUICK, MODE }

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
            NavIcon.ENGINE -> {
                rect.set(cx - r, cy - r * 0.62f, cx + r * 0.45f, cy + r * 0.62f)
                canvas.drawRoundRect(rect, s * 0.06f, s * 0.06f, paint)
                canvas.drawLine(cx - r * 0.35f, cy - r * 0.62f, cx - r * 0.35f, cy - r * 0.9f, paint)
                canvas.drawLine(cx - r * 0.6f, cy - r * 0.9f, cx - r * 0.1f, cy - r * 0.9f, paint)
                canvas.drawLine(cx + r * 0.45f, cy - r * 0.2f, cx + r * 0.9f, cy - r * 0.2f, paint)
                canvas.drawLine(cx + r * 0.45f, cy + r * 0.25f, cx + r * 0.9f, cy + r * 0.25f, paint)
                path.reset()
                path.moveTo(cx + r * 0.12f, cy - r * 0.45f)
                path.lineTo(cx - r * 0.25f, cy + r * 0.05f)
                path.lineTo(cx + r * 0.1f, cy + r * 0.05f)
                path.lineTo(cx - r * 0.08f, cy + r * 0.45f)
                canvas.drawPath(path, paint)
            }
            NavIcon.ADVANCED -> {
                path.reset()
                path.moveTo(cx - r, cy)
                path.lineTo(cx - r * 0.55f, cy)
                path.lineTo(cx - r * 0.3f, cy - r * 0.75f)
                path.lineTo(cx + r * 0.05f, cy + r * 0.75f)
                path.lineTo(cx + r * 0.35f, cy - r * 0.35f)
                path.lineTo(cx + r * 0.55f, cy)
                path.lineTo(cx + r, cy)
                canvas.drawPath(path, paint)
            }
            NavIcon.HISTORY -> {
                canvas.drawCircle(cx, cy, r, paint)
                canvas.drawLine(cx, cy, cx, cy - r * 0.62f, paint)
                canvas.drawLine(cx, cy, cx + r * 0.48f, cy + r * 0.22f, paint)
                // Arrow tick at top-left.
                canvas.drawLine(cx - r, cy - r * 0.2f, cx - r * 1.05f, cy - r * 0.72f, paint)
            }
            NavIcon.QUICK -> {
                val cell = r * 0.72f
                val gap = r * 0.28f
                for (dx in -1..1 step 2) for (dy in -1..1 step 2) {
                    rect.set(
                        cx + dx * (gap + cell / 2f) - cell / 2f, cy + dy * (gap + cell / 2f) - cell / 2f,
                        cx + dx * (gap + cell / 2f) + cell / 2f, cy + dy * (gap + cell / 2f) + cell / 2f,
                    )
                    canvas.drawRoundRect(rect, s * 0.06f, s * 0.06f, paint)
                }
            }
            NavIcon.MODE -> {
                canvas.drawCircle(cx, cy, r, paint)
                path.reset()
                rect.set(cx - r, cy - r, cx + r, cy + r)
                path.addArc(rect, -90f, 180f)
                path.close()
                canvas.drawPath(path, fill)
            }
        }
    }
}
