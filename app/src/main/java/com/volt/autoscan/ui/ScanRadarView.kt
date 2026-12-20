package com.volt.autoscan.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.provider.Settings
import android.util.AttributeSet
import android.view.View
import com.volt.autoscan.theme.VoltPalette

/** Respects the system animator scale / remove-animations accessibility choice. */
object Motion {
    fun animationsEnabled(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ValueAnimator.areAnimatorsEnabled()) return false
        return runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
        }.getOrDefault(true)
    }
}

/**
 * Lightweight Canvas brand mark: a 16-pin OBD-II connector inside a radar sweep, with a subtle
 * diagnostic pulse trace. It only animates while [setActive] is true (live ECU scan / splash);
 * when idle or when system animations are disabled it draws a single static frame. No timers or
 * background threads are used — frames are scheduled on the view's own animation callback.
 */
class ScanRadarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var active = false
    private var angle = 0f
    private var animationsEnabled = Motion.animationsEnabled(context)
    private var aggregatedVisible = true

    private val density = resources.displayMetrics.density
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFF334E8F.toInt()
        strokeWidth = 1.1f
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private val ringRect = RectF()
    private val connectorFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    // Preallocated draw objects: no shaders/paths/rects are created inside onDraw.
    private val sweepRect = RectF(24f, 23f, 84f, 83f)
    private val sweepPath = Path().apply {
        moveTo(54f, 53f)
        arcTo(sweepRect, -64f, 44f, false)
        close()
    }
    private val connectorPath = Path().apply {
        moveTo(33f, 41.5f); lineTo(75f, 41.5f); lineTo(68.2f, 66.5f); lineTo(39.8f, 66.5f); close()
    }
    private val innerPath = Path().apply {
        moveTo(38f, 45.6f); lineTo(70f, 45.6f); lineTo(65.1f, 62.4f); lineTo(42.9f, 62.4f); close()
    }
    private val pulsePath = Path().apply {
        moveTo(29f, 77.5f); lineTo(37.5f, 77.5f); lineTo(41.2f, 72.8f); lineTo(46.4f, 82.3f)
        lineTo(50.6f, 77.5f); lineTo(63.6f, 77.5f); lineTo(67.3f, 74.7f); lineTo(70.8f, 77.5f); lineTo(79f, 77.5f)
    }
    private val sweepShader: Shader = LinearGradient(
        54f, 53f, 83f, 41f,
        intArrayOf(0x8037DEFF.toInt(), 0x332B7BFF, 0x001E90FF), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP,
    )
    private val connectorShader: Shader = LinearGradient(
        33f, 41.5f, 70f, 67f,
        intArrayOf(0xFF7DF0FF.toInt(), 0xFF37D6FF.toInt(), 0xFF2B7BFF.toInt()),
        floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP,
    )
    private val blipX = 54f + 23.5f * kotlin.math.cos(Math.toRadians(-168.0)).toFloat()
    private val blipY = 53f + 23.5f * kotlin.math.sin(Math.toRadians(-168.0)).toFloat()
    private var badgeShader: Shader? = null
    private var glowShader: Shader? = null

    private val frame = object : Runnable {
        override fun run() {
            if (!canAnimate()) {
                removeCallbacks(this)
                return
            }
            if (!animationsEnabled) {
                invalidate()
                return
            }
            angle = (angle + 3.6f) % 360f
            invalidate()
            postOnAnimation(this)
        }
    }

    private fun canAnimate(): Boolean =
        active && animationsEnabled && isAttachedToWindow && isShown &&
            windowVisibility == VISIBLE && visibility == VISIBLE && aggregatedVisible

    private fun syncAnimation() {
        removeCallbacks(frame)
        if (canAnimate()) postOnAnimation(frame) else invalidate()
    }

    init {
        setWillNotDraw(false)
        isFocusable = false
        contentDescription = "VOLT AutoScan OBD-II diagnostic radar mark"
    }

    /** Starts/stops the restrained radar sweep. Static when inactive or reduced motion is on. */
    fun setActive(active: Boolean) {
        if (this.active == active) return
        this.active = active
        animationsEnabled = Motion.animationsEnabled(context)
        removeCallbacks(frame)
        if (active) {
            angle = 0f
            contentDescription = "VOLT AutoScan scanning vehicle ECU with OBD-II radar"
            if (canAnimate()) postOnAnimation(frame)
        } else {
            contentDescription = "VOLT AutoScan OBD-II diagnostic radar mark"
        }
        invalidate()
    }

    fun isActive(): Boolean = active

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        animationsEnabled = Motion.animationsEnabled(context)
        aggregatedVisible = true
        syncAnimation()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(frame)
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != VISIBLE) removeCallbacks(frame)
        else syncAnimation()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        syncAnimation()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        aggregatedVisible = isVisible
        if (!isVisible) removeCallbacks(frame) else syncAnimation()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        val size = minOf(w, h).toFloat()
        val left = (w - size) / 2f
        val top = (h - size) / 2f
        // Shaders are rebuilt here (only on real size changes), never in onDraw.
        badgeShader = LinearGradient(
            left, top, left + size, top + size,
            intArrayOf(0xFF132946.toInt(), 0xFF0B1628.toInt(), 0xFF050911.toInt()),
            floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP,
        )
        glowShader = RadialGradient(
            left + size * 0.66f, top + size * 0.22f, size * 0.62f,
            intArrayOf(0x4437D6FF, 0x001E9BFF), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val size = minOf(w, h)
        val left = (w - size) / 2f
        val top = (h - size) / 2f

        // Badge plate with deep graphite gradient, cyan glow and crisp rim. Shaders are built in
        // onSizeChanged so onDraw performs no allocations.
        val badge = badgeShader ?: return
        val glow = glowShader ?: return
        val round = size * 0.24f
        ringRect.set(left + size * 0.02f, top + size * 0.02f, left + size * 0.98f, top + size * 0.98f)
        badgePaint.shader = badge
        canvas.drawRoundRect(ringRect, round, round, badgePaint)
        glowPaint.shader = glow
        canvas.save()
        path.reset()
        path.addRoundRect(ringRect, round, round, Path.Direction.CW)
        canvas.clipPath(path)
        canvas.drawCircle(left + size * 0.66f, top + size * 0.22f, size * 0.62f, glowPaint)
        canvas.restore()
        if (size > 0f) {
            borderPaint.strokeWidth = (size * 0.022f).coerceAtLeast(1f)
            canvas.drawRoundRect(ringRect, round, round, borderPaint)
        }

        // Draw symbol in a 108x108 design space centered in the badge.
        val s = size / 108f
        canvas.save()
        canvas.translate(left, top)
        canvas.scale(s, s)

        // Segmented radar rings.
        val cx = 54f
        val cy = 53f
        val outer = 30f
        ringRect.set(cx - outer, cy - outer, cx + outer, cy + outer)
        ringPaint.color = 0xBF7FE9FF.toInt()
        ringPaint.strokeWidth = 1.7f
        canvas.drawArc(ringRect, -155f, 127f, false, ringPaint)
        ringPaint.color = 0xB338BDF8.toInt()
        canvas.drawArc(ringRect, 42f, 93f, false, ringPaint)
        ringRect.set(cx - 23.5f, cy - 23.5f, cx + 23.5f, cy + 23.5f)
        ringPaint.color = 0x8C38BDF8.toInt()
        ringPaint.strokeWidth = 1.1f
        canvas.drawArc(ringRect, -125f, 83f, false, ringPaint)
        ringPaint.color = 0x807FE9FF.toInt()
        canvas.drawArc(ringRect, 58f, 90f, false, ringPaint)

        // Rotating radar sweep + beam; static at fixed angle when reduced motion / idle.
        val sweepAngle = if (active && animationsEnabled) angle else 0f
        canvas.save()
        canvas.rotate(sweepAngle, cx, cy)
        fillPaint.shader = sweepShader
        canvas.drawPath(sweepPath, fillPaint)
        fillPaint.shader = null
        strokePaint.color = 0xE69BF2FF.toInt()
        strokePaint.strokeWidth = 1.35f
        canvas.drawLine(cx, cy, cx + outer * 0.94f, cy - outer * 0.34f, strokePaint)
        canvas.restore()

        // Radar blip.
        fillPaint.color = 0xF27DF3FF.toInt()
        canvas.drawCircle(blipX, blipY, 1.25f, fillPaint)

        // OBD-II 16-pin connector.
        strokePaint.color = 0x2438D6FF
        strokePaint.strokeWidth = 5.2f
        canvas.drawPath(connectorPath, strokePaint)
        connectorFill.color = 0xFF081220.toInt()
        canvas.drawPath(connectorPath, connectorFill)
        strokePaint.strokeWidth = 2.3f
        strokePaint.shader = connectorShader
        canvas.drawPath(connectorPath, strokePaint)
        strokePaint.shader = null

        innerPaint.color = 0xFF040910.toInt()
        canvas.drawPath(innerPath, innerPaint)
        strokePaint.color = 0xFF2C8FC4.toInt()
        strokePaint.strokeWidth = 0.95f
        canvas.drawPath(innerPath, strokePaint)

        // 16 pins in two staggered rows.
        fillPaint.color = 0xFFDDF8FF.toInt()
        for (i in 0..7) {
            val x = cx + (i - 3.5f) * 3.75f
            ringRect.set(x - 0.925f, 49.4f, x + 0.925f, 52.6f)
            canvas.drawRoundRect(ringRect, 0.925f, 0.925f, fillPaint)
        }
        fillPaint.color = 0xF54ADFFF.toInt()
        for (i in 0..7) {
            val x = cx + (i - 3.5f) * 3.25f
            ringRect.set(x - 0.875f, 56.2f, x + 0.875f, 59.3f)
            canvas.drawRoundRect(ringRect, 0.875f, 0.875f, fillPaint)
        }

        // Subtle diagnostic pulse trace below the connector.
        strokePaint.color = 0xC64DDCFF.toInt()
        strokePaint.strokeWidth = 1.5f
        canvas.drawPath(pulsePath, strokePaint)

        canvas.restore()
    }

    /** Exposed for palette-driven splash/headers; the badge remains dark in all palettes. */
    @Suppress("UNUSED_PARAMETER")
    fun applyPalette(palette: VoltPalette) {
        contentDescription = if (active) "VOLT AutoScan scanning vehicle ECU with OBD-II radar" else "VOLT AutoScan OBD-II diagnostic radar mark"
    }
}
