package com.volt.autoscan.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.volt.autoscan.theme.VoltPalette
import kotlin.math.min

/** Six primary destinations of the dock (no duplicated quick/mode slots). */
enum class DockDestination(val label: String, val icon: NavIcon) {
    DRIVE("Drive", NavIcon.DRIVE),
    HEALTH("Health", NavIcon.HEALTH),
    GARAGE("Garage", NavIcon.GARAGE),
    INSIGHTS("Insights", NavIcon.INSIGHTS),
    HISTORY("History", NavIcon.HISTORY),
    SETTINGS("Settings", NavIcon.SETTINGS),
}

/**
 * Obsidian bottom dock with a curved metallic gold top line, active warm translucent gold glass
 * and a raised gold-bezel "V" medallion. Wide (>=720dp) shows all six destinations around the
 * medallion; compact shows Drive/Health · V · Garage/Settings. The medallion opens the Command Hub.
 * Drawn with hardware Canvas gradients and low-alpha glow only — no blur or runtime allocations.
 */
class LuxuryGoldBottomDock @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : ViewGroup(context, attrs, defStyleAttr) {
    private var palette: VoltPalette = VoltPalette.Night
    private var selected: DockDestination? = DockDestination.DRIVE
    private var compact: Boolean = false
    private var builtKey: String? = null
    private val items = LinkedHashMap<DockDestination, LinearLayout>()
    private var medallion: MedallionView? = null
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = android.graphics.RectF()
    private val barGradientColors = IntArray(3)
    private val goldLineColors = intArrayOf(
        0xFF785314.toInt(), 0xFFF8D568.toInt(), 0xFFFFF3BD.toInt(), 0xFFF8D568.toInt(),
        0xFFD4AF37.toInt(), 0xFFF8D568.toInt(), 0xFF785314.toInt(),
    )
    private val goldLinePositions = floatArrayOf(0f, 0.16f, 0.36f, 0.5f, 0.66f, 0.84f, 1f)
    private var barShader: LinearGradient? = null
    private var goldLineShader: LinearGradient? = null
    private var shaderWidth = -1
    private var shaderHeight = -1
    private var shaderPaletteKey = ""

    var onDestinationSelected: ((DockDestination) -> Unit)? = null
    var onCenterClick: (() -> Unit)? = null

    init {
        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false
    }

    fun render(palette: VoltPalette, selected: DockDestination?, compact: Boolean) {
        this.palette = palette
        this.selected = selected
        val key = "${compact}|${palette.name}|${palette.accent}"
        if (compact != this.compact || key != builtKey) {
            this.compact = compact
            builtKey = key
            rebuild()
        } else {
            updateItems()
        }
        buildDockShaders(width, height)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        buildDockShaders(w, h)
    }

    /** Builds bar/top-line shaders only when size or palette changes — never during onDraw. */
    private fun buildDockShaders(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val key = "${palette.name}|${palette.accent}|${palette.glassTop}|${palette.glassBottom}|${palette.background}"
        if (w == shaderWidth && h == shaderHeight && key == shaderPaletteKey) return
        shaderWidth = w
        shaderHeight = h
        shaderPaletteKey = key
        val p = palette
        barGradientColors[0] = ColorUtils.blendARGB(p.glassTop, p.background, 0.25f)
        barGradientColors[1] = p.glassBottom
        barGradientColors[2] = p.background
        barShader = LinearGradient(
            0f, 0f, 0f, h.toFloat(), barGradientColors, floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP,
        )
        goldLineShader = LinearGradient(
            0f, 0f, w.toFloat(), 0f, goldLineColors, goldLinePositions, Shader.TileMode.CLAMP,
        )
    }

    private fun destinationsForLayout(): List<DockDestination?> = if (compact) {
        listOf(DockDestination.DRIVE, DockDestination.HEALTH, null, DockDestination.GARAGE, DockDestination.SETTINGS)
    } else {
        listOf(
            DockDestination.DRIVE, DockDestination.HEALTH, DockDestination.GARAGE,
            null, DockDestination.INSIGHTS, DockDestination.HISTORY, DockDestination.SETTINGS,
        )
    }

    private fun rebuild() {
        removeAllViews()
        items.clear()
        medallion = null
        for (dest in destinationsForLayout()) {
            if (dest == null) {
                val m = MedallionView(context).apply {
                    isClickable = true
                    isFocusable = true
                    contentDescription = "Open Command and Navigation Hub"
                    setOnClickListener { onCenterClick?.invoke() }
                }
                medallion = m
                addView(m)
            } else {
                val item = buildItem(dest)
                items[dest] = item
                addView(item)
            }
        }
        updateItems()
    }

    private fun buildItem(dest: DockDestination): LinearLayout {
        val ctx = context
        val item = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setPadding(ctx.dpInt(4), ctx.dpInt(6), ctx.dpInt(4), ctx.dpInt(8))
            setOnClickListener { onDestinationSelected?.invoke(dest) }
        }
        val icon = NavIconView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ctx.dpInt(25), ctx.dpInt(25))
        }
        val label = TextView(ctx).apply {
            text = dest.label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ctx.dpInt(3)
            }
        }
        item.addView(icon)
        item.addView(label)
        return item
    }

    private fun updateItems() {
        val p = palette
        val activeIcon = ColorUtils.blendARGB(p.accent, Color.WHITE, 0.35f)
        val inactiveIcon = ColorUtils.blendARGB(p.sapphire, p.textSecondary, 0.55f)
        for ((dest, view) in items) {
            val active = dest == selected
            val icon = view.getChildAt(0) as? NavIconView
            val label = view.getChildAt(1) as? TextView
            icon?.setIcon(dest.icon, if (active) activeIcon else inactiveIcon)
            label?.apply {
                text = dest.label
                setTextColor(if (active) Color.WHITE else p.textSecondary)
                typeface = Typeface.create("sans-serif", if (active) Typeface.BOLD else Typeface.NORMAL)
            }
            view.isSelected = active
            view.contentDescription = dest.label + if (active) ", selected" else ""
            view.background = if (active) {
                GradientDrawable().apply {
                    orientation = GradientDrawable.Orientation.TOP_BOTTOM
                    colors = intArrayOf(
                        ColorUtils.setAlphaComponent(p.accent, 92),
                        ColorUtils.setAlphaComponent(p.accent, 28),
                        ColorUtils.setAlphaComponent(p.accent, 8),
                    )
                    cornerRadius = context.dp(12f)
                    setStroke(context.dpInt(1), ColorUtils.setAlphaComponent(activeIcon, 180))
                }
            } else null
        }
        medallion?.apply {
            highlighted = selected == DockDestination.INSIGHTS || selected == DockDestination.HISTORY
            invalidate()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = resolveSize(context.dpInt(74), heightMeasureSpec)
        val slots = destinationsForLayout().size.coerceAtLeast(1)
        val slotW = w / slots
        val itemH = h - context.dpInt(4)
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child is MedallionView) {
                val size = context.dpInt(64)
                child.measure(MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY))
            } else {
                child.measure(MeasureSpec.makeMeasureSpec(slotW, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(itemH, MeasureSpec.EXACTLY))
            }
        }
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val h = b - t
        val slots = destinationsForLayout().size.coerceAtLeast(1)
        val slotW = w / slots
        val itemH = h - context.dpInt(4)
        var slotIndex = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            val slotLeft = slotIndex * slotW
            if (child is MedallionView) {
                val size = child.measuredWidth
                val left = slotLeft + (slotW - size) / 2
                val top = -context.dpInt(20)
                child.layout(left, top, left + size, top + size)
            } else {
                child.layout(slotLeft, context.dpInt(2), slotLeft + slotW, context.dpInt(2) + itemH)
            }
            slotIndex++
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val p = palette
        // Obsidian bar gradient.
        drawPaint.style = Paint.Style.FILL
        drawPaint.shader = barShader
        canvas.drawRoundRect(rect.apply { set(0f, 0f, w, h + context.dp(18)) }, context.dp(18f), context.dp(18f), drawPaint)
        drawPaint.shader = null

        // Vertical separators between slots.
        val slots = destinationsForLayout().size
        drawPaint.style = Paint.Style.STROKE
        drawPaint.strokeWidth = context.dp(1f)
        drawPaint.color = ColorUtils.setAlphaComponent(p.sapphire, 40)
        val itemH = h - context.dp(4)
        for (i in 1 until slots) {
            val x = i * w / slots
            canvas.drawLine(x, context.dp(26f), x, context.dp(2f) + itemH - context.dp(14f), drawPaint)
        }

        // Curved metallic gold top line with restrained glow.
        path.reset()
        path.moveTo(0f, context.dp(8f))
        path.cubicTo(w * 0.25f, context.dp(4f), w * 0.40f, context.dp(1f), w * 0.5f, context.dp(1f))
        path.cubicTo(w * 0.60f, context.dp(1f), w * 0.75f, context.dp(4f), w, context.dp(8f))
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeCap = Paint.Cap.ROUND
        linePaint.shader = goldLineShader
        linePaint.strokeWidth = context.dp(2.5f)
        linePaint.alpha = 255
        // glow layer
        linePaint.strokeWidth = context.dp(7f)
        linePaint.alpha = 34
        canvas.drawPath(path, linePaint)
        linePaint.strokeWidth = context.dp(2.5f)
        linePaint.alpha = 255
        canvas.drawPath(path, linePaint)
        linePaint.shader = null
    }

    /** Raised circular medallion with a gold bezel and central V. */
    private inner class MedallionView(context: Context) : View(context) {
        var highlighted: Boolean = false
            set(value) {
                if (field != value) {
                    field = value
                    buildMedallionShaders(width, height)
                    invalidate()
                }
            }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rectF = android.graphics.RectF()
        private val vPath = Path()
        private var glowShader: RadialGradient? = null
        private var bezelShader: LinearGradient? = null
        private var faceShader: RadialGradient? = null
        private var letterShader: LinearGradient? = null
        private var shaderSize = -1
        private var shaderHighlight = false

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            buildMedallionShaders(w, h)
        }

        /** Builds all medallion shaders only on size/highlight change — never during onDraw. */
        private fun buildMedallionShaders(w: Int, h: Int) {
            if (w <= 0 || h <= 0) return
            val sizeKey = min(w, h)
            if (sizeKey == shaderSize && highlighted == shaderHighlight && glowShader != null) return
            shaderSize = sizeKey
            shaderHighlight = highlighted
            val cx = w / 2f
            val cy = h / 2f
            val radius = min(w, h) / 2f
            val bezelR = radius * 0.86f
            glowShader = RadialGradient(cx, cy, radius, intArrayOf(
                Color.argb(if (highlighted) 150 else 85, 248, 213, 104),
                Color.argb(if (highlighted) 70 else 34, 212, 175, 55),
                Color.TRANSPARENT,
            ), floatArrayOf(0f, 0.72f, 1f), Shader.TileMode.CLAMP)
            bezelShader = LinearGradient(cx - bezelR, cy - bezelR, cx + bezelR, cy + bezelR, intArrayOf(
                0xFFFFF3BD.toInt(), 0xFFF8D568.toInt(), 0xFFD4AF37.toInt(), 0xFF785314.toInt(), 0xFFFFF3BD.toInt(),
            ), floatArrayOf(0f, 0.28f, 0.55f, 0.82f, 1f), Shader.TileMode.CLAMP)
            faceShader = RadialGradient(cx, cy - bezelR * 0.35f, bezelR, intArrayOf(
                if (highlighted) 0xFF2C3F63.toInt() else 0xFF1C2C49.toInt(),
                0xFF0A1426.toInt(), 0xFF03070F.toInt(),
            ), floatArrayOf(0f, 0.62f, 1f), Shader.TileMode.CLAMP)
            val vHalfW = radius * 0.30f
            val vTop = cy - radius * 0.28f
            val vBottom = cy + radius * 0.30f
            letterShader = LinearGradient(cx - vHalfW, vTop, cx + vHalfW, vBottom, intArrayOf(
                0xFFFFF3BD.toInt(), 0xFFF8D568.toInt(), 0xFFD4AF37.toInt(), 0xFF8A651B.toInt(),
            ), null, Shader.TileMode.CLAMP)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val cx = w / 2f
            val cy = h / 2f
            val radius = min(w, h) / 2f
            // Low-alpha outer glow.
            paint.style = Paint.Style.FILL
            paint.shader = glowShader
            canvas.drawCircle(cx, cy, radius, paint)
            paint.shader = null
            val bezelR = radius * 0.86f
            // Gold bezel ring.
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = radius * 0.14f
            paint.shader = bezelShader
            canvas.drawCircle(cx, cy, bezelR, paint)
            paint.shader = null
            // Dark obsidian inner face.
            paint.style = Paint.Style.FILL
            paint.shader = faceShader
            canvas.drawCircle(cx, cy, bezelR - radius * 0.07f, paint)
            paint.shader = null
            // Fine inner ring.
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = context.dp(1f)
            paint.color = Color.argb(120, 248, 213, 104)
            canvas.drawCircle(cx, cy, bezelR - radius * 0.16f, paint)
            // Gold V.
            val vHalfW = radius * 0.30f
            val vTop = cy - radius * 0.28f
            val vBottom = cy + radius * 0.30f
            paint.style = Paint.Style.FILL
            paint.shader = letterShader
            vPath.reset()
            vPath.moveTo(cx - vHalfW, vTop)
            vPath.lineTo(cx - vHalfW * 0.52f, vTop)
            vPath.lineTo(cx, cy + radius * 0.04f)
            vPath.lineTo(cx + vHalfW * 0.52f, vTop)
            vPath.lineTo(cx + vHalfW, vTop)
            vPath.lineTo(cx + radius * 0.07f, vBottom)
            vPath.lineTo(cx - radius * 0.07f, vBottom)
            vPath.close()
            canvas.drawPath(vPath, paint)
            paint.shader = null
            // Top sheen arc.
            rectF.set(cx - bezelR, cy - bezelR, cx + bezelR, cy + bezelR)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = context.dp(1.2f)
            paint.color = Color.argb(120, 255, 255, 255)
            canvas.drawArc(rectF, 205f, 130f, false, paint)
        }
    }
}
