package com.volt.autoscan.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.volt.autoscan.theme.VoltPalette

/** Exactly six primary destinations. No quick/mode pseudo-slots in the navigation. */
enum class NavIcon { DRIVE, HEALTH, GARAGE, INSIGHTS, HISTORY, SETTINGS }

/** Shared hand-drawn Canvas glyphs for the Luxury Gold Dock and legacy inline icon views. */
object NavIconPainter {
    fun draw(canvas: Canvas, icon: NavIcon, cx: Float, cy: Float, size: Float, color: Int) {
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = (size * 0.085f).coerceAtLeast(1.4f)
            this.color = color
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            this.color = color
        }
        val path = Path()
        val r = RectF()
        val s = size
        when (icon) {
            NavIcon.DRIVE -> {
                // Speedometer arc with needle and hub.
                r.set(cx - s * 0.42f, cy - s * 0.34f, cx + s * 0.42f, cy + s * 0.50f)
                canvas.drawArc(r, 200f, 140f, false, stroke)
                canvas.drawArc(r, 160f, 40f, false, stroke)
                val tipX = cx + s * 0.22f
                val tipY = cy - s * 0.22f
                canvas.drawLine(cx, cy + s * 0.15f, tipX, tipY, stroke)
                canvas.drawCircle(cx, cy + s * 0.15f, s * 0.09f, fill)
                canvas.drawLine(cx - s * 0.30f, cy + s * 0.37f, cx + s * 0.30f, cy + s * 0.37f, stroke)
            }
            NavIcon.HEALTH -> {
                // Shield with heartbeat.
                path.moveTo(cx, cy - s * 0.44f)
                path.lineTo(cx + s * 0.36f, cy - s * 0.28f)
                path.lineTo(cx + s * 0.32f, cy + s * 0.12f)
                path.quadTo(cx + s * 0.20f, cy + s * 0.38f, cx, cy + s * 0.48f)
                path.quadTo(cx - s * 0.20f, cy + s * 0.38f, cx - s * 0.32f, cy + s * 0.12f)
                path.lineTo(cx - s * 0.36f, cy - s * 0.28f)
                path.close()
                canvas.drawPath(path, stroke)
                val pulse = Path().apply {
                    moveTo(cx - s * 0.22f, cy + s * 0.02f)
                    lineTo(cx - s * 0.09f, cy + s * 0.02f)
                    lineTo(cx - s * 0.02f, cy - s * 0.14f)
                    lineTo(cx + s * 0.08f, cy + s * 0.15f)
                    lineTo(cx + s * 0.15f, cy + s * 0.02f)
                    lineTo(cx + s * 0.24f, cy + s * 0.02f)
                }
                canvas.drawPath(pulse, stroke)
            }
            NavIcon.GARAGE -> {
                // Car under a pitched garage roof.
                val roof = Path().apply {
                    moveTo(cx - s * 0.42f, cy - s * 0.10f)
                    lineTo(cx, cy - s * 0.46f)
                    lineTo(cx + s * 0.42f, cy - s * 0.10f)
                }
                canvas.drawPath(roof, stroke)
                canvas.drawLine(cx - s * 0.34f, cy - s * 0.12f, cx - s * 0.34f, cy + s * 0.34f, stroke)
                canvas.drawLine(cx + s * 0.34f, cy - s * 0.12f, cx + s * 0.34f, cy + s * 0.34f, stroke)
                r.set(cx - s * 0.30f, cy + s * 0.02f, cx + s * 0.30f, cy + s * 0.24f)
                canvas.drawRoundRect(r, s * 0.10f, s * 0.10f, stroke)
                canvas.drawLine(cx - s * 0.22f, cy + s * 0.26f, cx - s * 0.22f, cy + s * 0.38f, stroke)
                canvas.drawLine(cx + s * 0.22f, cy + s * 0.26f, cx + s * 0.22f, cy + s * 0.38f, stroke)
                canvas.drawLine(cx - s * 0.20f, cy + s * 0.11f, cx + s * 0.20f, cy + s * 0.11f, stroke)
            }
            NavIcon.INSIGHTS -> {
                // Ascending bars.
                val baseY = cy + s * 0.40f
                val heights = listOf(0.24f, 0.50f, 0.78f, 0.60f)
                val barW = s * 0.14f
                val gap = s * 0.075f
                val startX = cx - (heights.size * barW + (heights.size - 1) * gap) / 2f
                for ((i, h) in heights.withIndex()) {
                    val x = startX + i * (barW + gap)
                    r.set(x, baseY - s * h, x + barW, baseY)
                    canvas.drawRoundRect(r, barW * 0.35f, barW * 0.35f, fill)
                }
            }
            NavIcon.HISTORY -> {
                // Counter-clockwise history arrow around a clock hand.
                r.set(cx - s * 0.38f, cy - s * 0.38f, cx + s * 0.38f, cy + s * 0.38f)
                canvas.drawArc(r, -70f, 320f, false, stroke)
                val ax = cx - s * 0.28f
                val ay = cy - s * 0.30f
                val arrow = Path().apply {
                    moveTo(ax - s * 0.11f, ay + s * 0.02f)
                    lineTo(ax + s * 0.05f, ay - s * 0.14f)
                    lineTo(ax + s * 0.11f, ay + s * 0.11f)
                    close()
                }
                canvas.drawPath(arrow, fill)
                canvas.drawLine(cx, cy, cx, cy - s * 0.20f, stroke)
                canvas.drawLine(cx, cy, cx + s * 0.16f, cy + s * 0.08f, stroke)
            }
            NavIcon.SETTINGS -> {
                // Gear with eight teeth and open hub.
                canvas.drawCircle(cx, cy, s * 0.25f, stroke)
                canvas.drawCircle(cx, cy, s * 0.08f, fill)
                for (i in 0 until 8) {
                    val angle = Math.toRadians(i * 45.0)
                    val cos = kotlin.math.cos(angle).toFloat()
                    val sin = kotlin.math.sin(angle).toFloat()
                    canvas.drawLine(
                        cx + cos * s * 0.28f, cy + sin * s * 0.28f,
                        cx + cos * s * 0.42f, cy + sin * s * 0.42f,
                        stroke,
                    )
                }
            }
        }
    }
}

/** Small hand-drawn Canvas icon view (used by compact header chips and legacy call sites). */
class NavIconView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {
    private var icon: NavIcon = NavIcon.DRIVE
    private var color: Int = VoltPalette.Night.accent

    fun setIcon(icon: NavIcon, color: Int) {
        this.icon = icon
        this.color = color
        contentDescription = icon.name.lowercase()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        NavIconPainter.draw(canvas, icon, width / 2f, height / 2f, minOf(width, height) * 0.9f, color)
    }
}
