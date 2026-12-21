package com.volt.autoscan.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View

/**
 * Original Royal Obsidian brand lockup: a gold sports-car roof swoosh above a white "VOLT"
 * wordmark with "AutoScan" centred below. Drawn on Canvas — no logo assets from third parties.
 * The gradient shader and path are cached per width, so onDraw allocates nothing.
 */
class VoltBrandLogoView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val boldTypeface: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
    private val goldColors = intArrayOf(
        0xFF785314.toInt(), 0xFFF8D568.toInt(), 0xFFFFF3BD.toInt(), 0xFFD4AF37.toInt(), 0xFF785314.toInt(),
    )
    private val goldPositions = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)
    private var goldShader: LinearGradient? = null
    private var shaderWidth = -1

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        buildShader(w)
    }

    private fun buildShader(w: Int) {
        if (w <= 0 || w == shaderWidth) return
        shaderWidth = w
        goldShader = LinearGradient(0f, 0f, w.toFloat(), 0f, goldColors, goldPositions, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w / 2f

        // Gold roof / hood swoosh with subtle glow.
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.shader = goldShader
        roofPath(cx, h)
        // Glow pass.
        paint.strokeWidth = context.dp(4.2f)
        paint.alpha = 55
        canvas.drawPath(path, paint)
        paint.alpha = 255
        paint.strokeWidth = context.dp(1.8f)
        canvas.drawPath(path, paint)
        // Body lower swoosh.
        paint.strokeWidth = context.dp(1.2f)
        paint.alpha = 190
        path.reset()
        path.moveTo(cx - w * 0.38f, h * 0.30f)
        path.cubicTo(cx - w * 0.22f, h * 0.20f, cx + w * 0.16f, h * 0.17f, cx + w * 0.36f, h * 0.20f)
        canvas.drawPath(path, paint)
        paint.alpha = 255
        paint.shader = null

        // VOLT wordmark.
        paint.style = Paint.Style.FILL
        paint.typeface = boldTypeface
        paint.textAlign = Paint.Align.CENTER
        paint.color = Color.WHITE
        paint.textSize = context.dp(20f)
        canvas.drawText("VOLT", cx + context.dp(1f), h * 0.70f, paint)
        // AutoScan subline.
        paint.color = 0xFFE2E8F0.toInt()
        paint.textSize = context.dp(9.5f)
        paint.letterSpacing = 0.04f
        canvas.drawText("AutoScan", cx + context.dp(1f), h * 0.93f, paint)
        paint.letterSpacing = 0f
    }

    /** Fills the shared [path] with the roof silhouette (no allocation). */
    private fun roofPath(cx: Float, h: Float) {
        val w = width.toFloat()
        path.reset()
        path.moveTo(cx - w * 0.42f, h * 0.27f)
        path.cubicTo(cx - w * 0.24f, h * 0.13f, cx - w * 0.06f, h * 0.02f, cx + w * 0.10f, h * 0.06f)
        path.cubicTo(cx + w * 0.25f, h * 0.09f, cx + w * 0.35f, h * 0.17f, cx + w * 0.43f, h * 0.23f)
    }
}
