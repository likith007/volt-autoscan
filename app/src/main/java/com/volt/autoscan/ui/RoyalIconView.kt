package com.volt.autoscan.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View

/** Hand-drawn semantic icon set used by the Royal Obsidian HUD. */
enum class RoyalIconKind { CAR, PIN, DROP, RPM, COOLANT, RANGE, PUMP, TEMP, SHIELD, BOLT, GAUGE }

class RoyalIconView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {
    private var kind: RoyalIconKind = RoyalIconKind.CAR
    private var tint: Int = 0xFFF8D568.toInt()
    private var tint2: Int = 0xFF38BDF8.toInt()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()

    fun setIcon(kind: RoyalIconKind, @androidx.annotation.ColorInt color: Int, @androidx.annotation.ColorInt secondary: Int? = null) {
        this.kind = kind
        this.tint = color
        if (secondary != null) this.tint2 = secondary
        contentDescription = kind.name.lowercase()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w / 2f
        val cy = h / 2f
        val s = minOf(w, h)
        p.shader = null
        p.style = Paint.Style.FILL
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        when (kind) {
            RoyalIconKind.CAR -> drawCar(canvas, cx, cy, s)
            RoyalIconKind.PIN -> drawPin(canvas, cx, cy, s)
            RoyalIconKind.DROP -> drawDrop(canvas, cx, cy, s)
            RoyalIconKind.RPM -> drawRpm(canvas, cx, cy, s)
            RoyalIconKind.COOLANT -> drawCoolant(canvas, cx, cy, s)
            RoyalIconKind.RANGE -> drawRange(canvas, cx, cy, s)
            RoyalIconKind.PUMP -> drawPump(canvas, cx, cy, s)
            RoyalIconKind.TEMP -> drawTemp(canvas, cx, cy, s)
            RoyalIconKind.SHIELD -> drawShield(canvas, cx, cy, s)
            RoyalIconKind.BOLT -> drawBolt(canvas, cx, cy, s)
            RoyalIconKind.GAUGE -> drawRpm(canvas, cx, cy, s)
        }
    }

    private fun drawCar(c: Canvas, cx: Float, cy: Float, s: Float) {
        p.style = Paint.Style.FILL
        p.color = tint
        // Roof + cabin.
        path.reset()
        path.moveTo(cx - s * 0.33f, cy - s * 0.03f)
        path.quadTo(cx - s * 0.20f, cy - s * 0.30f, cx - s * 0.02f, cy - s * 0.30f)
        path.quadTo(cx + s * 0.18f, cy - s * 0.30f, cx + s * 0.30f, cy - s * 0.04f)
        path.close()
        c.drawPath(path, p)
        // Body.
        rect.set(cx - s * 0.44f, cy - s * 0.10f, cx + s * 0.44f, cy + s * 0.20f)
        c.drawRoundRect(rect, s * 0.09f, s * 0.09f, p)
        // Windows cut-out.
        p.color = Color.argb(210, 8, 18, 36)
        path.reset()
        path.moveTo(cx - s * 0.23f, cy - s * 0.06f)
        path.quadTo(cx - s * 0.13f, cy - s * 0.21f, cx - s * 0.01f, cy - s * 0.21f)
        path.quadTo(cx + s * 0.11f, cy - s * 0.21f, cx + s * 0.20f, cy - s * 0.06f)
        path.close()
        c.drawPath(path, p)
        // Headlights.
        p.color = tint
        c.drawCircle(cx - s * 0.29f, cy + s * 0.06f, s * 0.045f, p)
        c.drawCircle(cx + s * 0.29f, cy + s * 0.06f, s * 0.045f, p)
        // Wheels.
        p.color = Color.argb(255, 6, 12, 22)
        rect.set(cx - s * 0.42f, cy + s * 0.13f, cx - s * 0.22f, cy + s * 0.33f)
        c.drawRoundRect(rect, s * 0.05f, s * 0.05f, p)
        rect.set(cx + s * 0.22f, cy + s * 0.13f, cx + s * 0.42f, cy + s * 0.33f)
        c.drawRoundRect(rect, s * 0.05f, s * 0.05f, p)
    }

    private fun drawPin(c: Canvas, cx: Float, cy: Float, s: Float) {
        p.color = tint
        path.reset()
        path.moveTo(cx, cy + s * 0.42f)
        path.cubicTo(cx - s * 0.34f, cy + s * 0.12f, cx - s * 0.32f, cy - s * 0.36f, cx, cy - s * 0.36f)
        path.cubicTo(cx + s * 0.32f, cy - s * 0.36f, cx + s * 0.34f, cy + s * 0.12f, cx, cy + s * 0.42f)
        path.close()
        c.drawPath(path, p)
        p.color = Color.argb(255, 7, 18, 38)
        c.drawCircle(cx, cy - s * 0.08f, s * 0.115f, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = s * 0.055f
        p.color = tint
        rect.set(cx - s * 0.34f, cy + s * 0.17f, cx - s * 0.02f, cy + s * 0.45f)
        c.drawArc(rect, 25f, 120f, false, p)
    }

    private fun drawDrop(c: Canvas, cx: Float, cy: Float, s: Float) {
        p.style = Paint.Style.FILL
        path.reset()
        path.moveTo(cx, cy - s * 0.44f)
        path.cubicTo(cx + s * 0.12f, cy - s * 0.22f, cx + s * 0.33f, cy + s * 0.04f, cx + s * 0.31f, cy + s * 0.20f)
        path.cubicTo(cx + s * 0.29f, cy + s * 0.40f, cx - s * 0.29f, cy + s * 0.40f, cx - s * 0.31f, cy + s * 0.20f)
        path.cubicTo(cx - s * 0.33f, cy + s * 0.04f, cx - s * 0.12f, cy - s * 0.22f, cx, cy - s * 0.44f)
        path.close()
        p.shader = LinearGradient(cx, cy - s * 0.4f, cx, cy + s * 0.4f,
            intArrayOf(0xFF8FE4FF.toInt(), tint, 0xFF1D6BFF.toInt()), null, Shader.TileMode.CLAMP)
        c.drawPath(path, p)
        p.shader = null
        p.color = Color.argb(150, 255, 255, 255)
        rect.set(cx - s * 0.17f, cy + s * 0.02f, cx - s * 0.07f, cy + s * 0.24f)
        c.drawOval(rect, p)
    }

    private fun drawRpm(c: Canvas, cx: Float, cy: Float, s: Float) {
        p.style = Paint.Style.STROKE
        p.strokeWidth = s * 0.095f
        p.color = tint
        rect.set(cx - s * 0.37f, cy - s * 0.31f, cx + s * 0.37f, cy + s * 0.43f)
        c.drawArc(rect, 165f, 210f, false, p)
        // ticks
        p.strokeWidth = s * 0.04f
        for (angle in listOf(190f, 235f, 280f, 325f)) {
            val a = Math.toRadians(angle.toDouble())
            val x1 = cx + kotlin.math.cos(a).toFloat() * s * 0.27f
            val y1 = cy + s * 0.06f + kotlin.math.sin(a).toFloat() * s * 0.27f
            val x2 = cx + kotlin.math.cos(a).toFloat() * s * 0.18f
            val y2 = cy + s * 0.06f + kotlin.math.sin(a).toFloat() * s * 0.18f
            c.drawLine(x1, y1, x2, y2, p)
        }
        p.style = Paint.Style.FILL
        c.drawCircle(cx, cy + s * 0.06f, s * 0.075f, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = s * 0.065f
        c.drawLine(cx, cy + s * 0.06f, cx + s * 0.20f, cy - s * 0.16f, p)
        p.style = Paint.Style.FILL
        p.textSize = s * 0.19f
        p.textAlign = Paint.Align.CENTER
        p.typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
        c.drawText("RPM", cx, cy + s * 0.43f, p)
    }

    private fun drawCoolant(c: Canvas, cx: Float, cy: Float, s: Float) {
        // Thermometer body in sapphire, waves in matching blue.
        p.color = tint
        p.style = Paint.Style.FILL
        rect.set(cx - s * 0.085f, cy - s * 0.42f, cx + s * 0.085f, cy + s * 0.20f)
        c.drawRoundRect(rect, s * 0.085f, s * 0.085f, p)
        c.drawCircle(cx, cy + s * 0.28f, s * 0.16f, p)
        p.color = Color.argb(240, 6, 14, 30)
        rect.set(cx - s * 0.04f, cy - s * 0.30f, cx + s * 0.04f, cy + s * 0.18f)
        c.drawRoundRect(rect, s * 0.04f, s * 0.04f, p)
        p.color = tint
        c.drawCircle(cx, cy + s * 0.28f, s * 0.09f, p)
        // Heat waves.
        p.style = Paint.Style.STROKE
        p.strokeWidth = s * 0.06f
        p.color = tint2
        for (row in 0..1) {
            val y = cy + s * (0.39f + row * 0.10f).coerceAtMost(0.47f)
            path.reset()
            path.moveTo(cx - s * 0.40f, y)
            path.cubicTo(cx - s * 0.28f, y - s * 0.10f, cx - s * 0.20f, y + s * 0.08f, cx - s * 0.08f, y)
            path.cubicTo(cx + s * 0.04f, y - s * 0.08f, cx + s * 0.14f, y + s * 0.08f, cx + s * 0.28f, y)
            path.cubicTo(cx + s * 0.36f, y - s * 0.05f, cx + s * 0.40f, y, cx + s * 0.43f, y - s * 0.02f)
            c.drawPath(path, p)
        }
        p.style = Paint.Style.FILL
    }

    private fun drawRange(c: Canvas, cx: Float, cy: Float, s: Float) {
        p.style = Paint.Style.STROKE
        p.strokeWidth = s * 0.11f
        p.shader = LinearGradient(cx - s * 0.3f, cy + s * 0.4f, cx + s * 0.3f, cy - s * 0.4f,
            intArrayOf(0xFF7FE9FF.toInt(), tint, 0xFF1D6BFF.toInt()), null, Shader.TileMode.CLAMP)
        // Highway "A" with lane dashes.
        path.reset()
        path.moveTo(cx - s * 0.30f, cy + s * 0.36f)
        path.lineTo(cx - s * 0.05f, cy - s * 0.38f)
        path.lineTo(cx + s * 0.05f, cy - s * 0.38f)
        path.lineTo(cx + s * 0.30f, cy + s * 0.36f)
        c.drawPath(path, p)
        p.shader = null
        p.strokeWidth = s * 0.07f
        p.color = tint2
        c.drawLine(cx, cy - s * 0.16f, cx, cy - s * 0.01f, p)
        c.drawLine(cx, cy + s * 0.12f, cx, cy + s * 0.26f, p)
        p.style = Paint.Style.FILL
    }

    private fun drawPump(c: Canvas, cx: Float, cy: Float, s: Float) {
        p.style = Paint.Style.FILL
        p.color = tint
        rect.set(cx - s * 0.30f, cy - s * 0.38f, cx + s * 0.12f, cy + s * 0.30f)
        c.drawRoundRect(rect, s * 0.06f, s * 0.06f, p)
        // base
        rect.set(cx - s * 0.38f, cy + s * 0.30f, cx + s * 0.20f, cy + s * 0.40f)
        c.drawRoundRect(rect, s * 0.04f, s * 0.04f, p)
        // window
        p.color = Color.argb(255, 8, 18, 36)
        rect.set(cx - s * 0.21f, cy - s * 0.28f, cx - s * 0.02f, cy - s * 0.04f)
        c.drawRoundRect(rect, s * 0.035f, s * 0.035f, p)
        // hose
        p.style = Paint.Style.STROKE
        p.strokeWidth = s * 0.085f
        p.color = tint
        path.reset()
        path.moveTo(cx + s * 0.10f, cy - s * 0.15f)
        path.lineTo(cx + s * 0.22f, cy - s * 0.15f)
        path.quadTo(cx + s * 0.35f, cy - s * 0.08f, cx + s * 0.32f, cy + s * 0.10f)
        path.lineTo(cx + s * 0.42f, cy + s * 0.20f)
        c.drawPath(path, p)
        p.style = Paint.Style.FILL
    }

    private fun drawTemp(c: Canvas, cx: Float, cy: Float, s: Float) {
        p.color = tint
        p.style = Paint.Style.FILL
        rect.set(cx - s * 0.10f, cy - s * 0.42f, cx + s * 0.10f, cy + s * 0.22f)
        c.drawRoundRect(rect, s * 0.10f, s * 0.10f, p)
        c.drawCircle(cx, cy + s * 0.30f, s * 0.17f, p)
        p.color = Color.argb(255, 8, 18, 36)
        rect.set(cx - s * 0.045f, cy - s * 0.31f, cx + s * 0.045f, cy + s * 0.19f)
        c.drawRoundRect(rect, s * 0.045f, s * 0.045f, p)
        p.color = tint
        c.drawCircle(cx, cy + s * 0.30f, s * 0.095f, p)
        // scale ticks
        p.style = Paint.Style.STROKE
        p.strokeWidth = s * 0.05f
        p.strokeCap = Paint.Cap.ROUND
        for (i in 0..2) {
            val y = cy - s * 0.25f + i * s * 0.13f
            c.drawLine(cx + s * 0.16f, y, cx + s * 0.27f, y, p)
        }
        p.style = Paint.Style.FILL
    }

    private fun drawShield(c: Canvas, cx: Float, cy: Float, s: Float) {
        p.style = Paint.Style.STROKE
        p.strokeWidth = s * 0.075f
        p.color = tint
        path.reset()
        path.moveTo(cx, cy - s * 0.42f)
        path.lineTo(cx + s * 0.33f, cy - s * 0.26f)
        path.lineTo(cx + s * 0.30f, cy + s * 0.12f)
        path.quadTo(cx + s * 0.18f, cy + s * 0.36f, cx, cy + s * 0.44f)
        path.quadTo(cx - s * 0.18f, cy + s * 0.36f, cx - s * 0.30f, cy + s * 0.12f)
        path.lineTo(cx - s * 0.33f, cy - s * 0.26f)
        path.close()
        c.drawPath(path, p)
        path.reset()
        path.moveTo(cx - s * 0.21f, cy + s * 0.02f)
        path.lineTo(cx - s * 0.08f, cy + s * 0.02f)
        path.lineTo(cx - s * 0.02f, cy - s * 0.12f)
        path.lineTo(cx + s * 0.07f, cy + s * 0.14f)
        path.lineTo(cx + s * 0.13f, cy + s * 0.02f)
        path.lineTo(cx + s * 0.22f, cy + s * 0.02f)
        c.drawPath(path, p)
        p.style = Paint.Style.FILL
    }

    private fun drawBolt(c: Canvas, cx: Float, cy: Float, s: Float) {
        p.style = Paint.Style.FILL
        p.color = tint
        path.reset()
        path.moveTo(cx + s * 0.06f, cy - s * 0.44f)
        path.lineTo(cx - s * 0.28f, cy + s * 0.04f)
        path.lineTo(cx - s * 0.04f, cy + s * 0.04f)
        path.lineTo(cx - s * 0.12f, cy + s * 0.44f)
        path.lineTo(cx + s * 0.28f, cy - s * 0.08f)
        path.lineTo(cx + s * 0.04f, cy - s * 0.08f)
        path.close()
        c.drawPath(path, p)
    }
}
