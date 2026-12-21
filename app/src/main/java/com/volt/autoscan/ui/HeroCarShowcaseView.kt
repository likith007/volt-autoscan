package com.volt.autoscan.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.util.AttributeSet
import android.view.View
import com.volt.autoscan.theme.VoltPalette
import java.util.Locale

/**
 * Original premium dark-studio vehicle artwork drawn on a hardware Canvas (never a crop of the
 * reference screenshot, no network image loading). Silhouette is chosen from brand/model/year ->
 * body style -> generic fallback, and an optional local Garage photo can replace the drawing.
 * A light-blue dynamic model plate (e.g. "i20") anchors the vehicle identity.
 *
 * All paths, paints and gradient shaders are preallocated or cached per size/body style, so
 * [onDraw] performs no allocations (no blur filters).
 */
class HeroCarShowcaseView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {
    private var palette: VoltPalette = VoltPalette.Night
    private var modelPlate: String = "i20"
    private var bodyStyle: BodyStyle = BodyStyle.HATCHBACK
    private var photo: Bitmap? = null
    private var photoUri: String? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private val bodyPath = Path()
    private val cabinPath = Path()
    private val grillePath = Path()
    private val lampPath = Path()
    private val rect = RectF()
    private val boldTypeface: Typeface = Typeface.create("sans-serif", Typeface.BOLD)

    // Cached shaders (rebuilt only on size/body-style change, never inside onDraw).
    private var haloShader: RadialGradient? = null
    private var bodyShader: LinearGradient? = null
    private var cabinShader: LinearGradient? = null
    private var glowLeftShader: RadialGradient? = null
    private var glowRightShader: RadialGradient? = null
    private var lampLeftShader: LinearGradient? = null
    private var lampRightShader: LinearGradient? = null
    private var plateShader: LinearGradient? = null
    private var photoShader: LinearGradient? = null
    private var shaderWidth = -1
    private var shaderHeight = -1
    private var shaderStyle: BodyStyle? = null
    private var shaderDensity = -1f

    enum class BodyStyle { HATCHBACK, SEDAN, SUV, COUPE, VAN, PICKUP, EV, MPV }

    fun render(
        brand: String,
        model: String,
        modelYear: Int,
        bodyStyleHint: String?,
        fuelKind: String,
        localPhotoUri: String?,
        palette: VoltPalette,
    ) {
        this.palette = palette
        this.modelPlate = plateFor(brand, model)
        this.bodyStyle = classify(brand, model, modelYear, bodyStyleHint, fuelKind)
        if (localPhotoUri != photoUri) {
            photoUri = localPhotoUri
            photo = loadLocalPhoto(localPhotoUri)
        }
        buildShaders(width, height, force = true)
        contentDescription = buildString {
            val name = listOf(brand.trim(), model.trim()).filter { it.isNotBlank() }.joinToString(" ")
            append(if (name.isBlank()) "VOLT default vehicle artwork" else "$name studio artwork")
            append(" · plate $modelPlate")
            if (photo != null) append(" · local garage photo")
        }
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        buildShaders(w, h, force = false)
    }

    private fun buildShaders(w: Int, h: Int, force: Boolean) {
        if (w <= 0 || h <= 0) return
        val density = resources.displayMetrics.density
        if (!force && w == shaderWidth && h == shaderHeight && bodyStyle == shaderStyle && density == shaderDensity) return
        shaderWidth = w
        shaderHeight = h
        shaderStyle = bodyStyle
        shaderDensity = density

        val cx = w * 0.50f
        val cy = h * 0.57f
        val carW = w * 0.88f
        val carH = minOf(h * 0.70f, carW * 0.66f)
        val scale = minOf(carW / 300f, carH / 190f)

        haloShader = RadialGradient(
            cx, cy + carH * 0.30f, carW * 0.60f,
            intArrayOf(
                Color.argb(120, 15, 74, 170), Color.argb(60, 15, 52, 130), Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP,
        )

        val topW = when (bodyStyle) { BodyStyle.SUV, BodyStyle.VAN, BodyStyle.MPV -> 0.64f; BodyStyle.COUPE -> 0.58f; else -> 0.62f }
        val roofH = when (bodyStyle) { BodyStyle.SUV, BodyStyle.VAN, BodyStyle.MPV -> 0.40f; BodyStyle.COUPE -> 0.30f; BodyStyle.PICKUP -> 0.36f; else -> 0.33f }
        val bodyTop = cy - carH * 0.30f
        val bodyBottom = cy + carH * 0.31f
        val left = cx - carW * 0.43f
        val right = cx + carW * 0.43f
        val halfTop = carW * topW * 0.5f

        bodyShader = LinearGradient(
            left, bodyTop, right, bodyBottom,
            intArrayOf(
                0xFF27364B.toInt(), 0xFF0E1725.toInt(), 0xFF1B2A3E.toInt(), 0xFF070C15.toInt(),
            ),
            floatArrayOf(0f, 0.34f, 0.62f, 1f), Shader.TileMode.CLAMP,
        )

        val roofTop = bodyTop - carH * (roofH - 0.02f)
        cabinShader = LinearGradient(
            cx, roofTop, cx, bodyTop + 22f * scale,
            intArrayOf(0xFF31445E.toInt(), 0xFF0A1524.toInt(), 0xFF030A14.toInt()),
            floatArrayOf(0f, 0.46f, 1f), Shader.TileMode.CLAMP,
        )

        val headY = bodyBottom - carH * 0.285f
        val hh = 17f * scale
        val glowColors = intArrayOf(Color.argb(115, 100, 185, 255), Color.argb(40, 41, 151, 255), Color.TRANSPARENT)
        val glowPositions = floatArrayOf(0f, 0.5f, 1f)
        glowLeftShader = RadialGradient(
            cx - carW * 0.30f, headY - 6f * scale + hh * 0.4f, 35f * scale,
            glowColors, glowPositions, Shader.TileMode.CLAMP,
        )
        glowRightShader = RadialGradient(
            cx + carW * 0.30f, headY - 6f * scale + hh * 0.4f, 35f * scale,
            glowColors, glowPositions, Shader.TileMode.CLAMP,
        )
        val lampColors = intArrayOf(
            0xFFDFF4FF.toInt(), 0xFF66CCFF.toInt(), 0xFF1C7DFF.toInt(), 0xFFDDF5FF.toInt(),
        )
        val lampPositions = floatArrayOf(0f, 0.34f, 0.68f, 1f)
        val lampW = carW * 0.18f
        val lampY = headY - 6f * scale
        lampLeftShader = LinearGradient(
            cx - carW * 0.395f, lampY, cx - carW * 0.395f + lampW, lampY + hh,
            lampColors, lampPositions, Shader.TileMode.CLAMP,
        )
        lampRightShader = LinearGradient(
            cx + carW * 0.215f, lampY, cx + carW * 0.215f + lampW, lampY + hh,
            lampColors, lampPositions, Shader.TileMode.CLAMP,
        )

        val plateW = 90f * scale
        plateShader = LinearGradient(
            cx - plateW / 2f, 0f, cx + plateW / 2f, 0f,
            intArrayOf(0xFF9EDFFF.toInt(), 0xFF64C8FF.toInt(), 0xFFB8E8FF.toInt()),
            null, Shader.TileMode.CLAMP,
        )

        val pad = context.dp(8f)
        val hF = h.toFloat()
        photoShader = LinearGradient(
            0f, pad, 0f, hF - pad, Color.TRANSPARENT, Color.argb(170, 2, 5, 11), Shader.TileMode.CLAMP,
        )
    }

    private fun plateFor(brand: String, model: String): String {
        val cleaned = model.trim().removeSuffix("(PB)").removeSuffix("PB").trim()
        val token = cleaned.split(Regex("[\\s/(),]+")).firstOrNull { it.isNotBlank() } ?: ""
        val plate = when {
            token.isNotBlank() -> token
            brand.isNotBlank() -> brand.take(8)
            else -> "VOLT"
        }
        return plate.take(10).uppercase(Locale.US).let { if (it == it.uppercase(Locale.US) && it.length <= 4) it.lowercase(Locale.US) else it }
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }.take(10)
    }

    private fun classify(brand: String, model: String, year: Int, hint: String?, fuelKind: String): BodyStyle {
        val raw = "${hint.orEmpty()} $brand $model".lowercase(Locale.US)
        if (fuelKind.contains("electric", true) || raw.contains(" ev") || raw.contains("electric") || raw.contains("nexon ev") || raw.contains("tata ev")) return BodyStyle.EV
        return when {
            raw.contains("suv") || raw.contains("creta") || raw.contains("seltos") || raw.contains("scorpio") ||
                raw.contains("thar") || raw.contains("nexon") || raw.contains("punch") || raw.contains("brezza") ||
                raw.contains("venue") || raw.contains("xuv") || raw.contains("fortuner") || raw.contains("harrier") -> BodyStyle.SUV
            raw.contains("pickup") || raw.contains("hilux") || raw.contains("isuzu") -> BodyStyle.PICKUP
            raw.contains("van") || raw.contains("innova") || raw.contains("ertiga") || raw.contains("traveller") || raw.contains("wagon") -> BodyStyle.VAN
            raw.contains("mpv") || raw.contains("multi purpose") -> BodyStyle.MPV
            raw.contains("sedan") || raw.contains("dzire") || raw.contains("city") || raw.contains("verna") || raw.contains("amaze") || raw.contains("slavia") || raw.contains("virtus") -> BodyStyle.SEDAN
            raw.contains("coupe") || raw.contains("sports") -> BodyStyle.COUPE
            else -> BodyStyle.HATCHBACK
        }
    }

    private fun loadLocalPhoto(uriText: String?): Bitmap? {
        val uri = uriText?.takeIf { it.isNotBlank() }?.let { runCatching { Uri.parse(it) }.getOrNull() } ?: return null
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                BitmapFactory.decodeStream(stream, null, opts)
            }
        }.getOrNull()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        if (photo != null) {
            drawPhoto(canvas, photo!!, w, h)
            return
        }
        val cx = w * 0.50f
        val cy = h * 0.57f
        val carW = w * 0.88f
        val carH = minOf(h * 0.70f, carW * 0.66f)
        val scale = minOf(carW / 300f, carH / 190f)

        // Dark studio floor / electric blue ambient halo. No blur, only low-alpha Canvas gradients.
        paint.style = Paint.Style.FILL
        paint.shader = haloShader
        rect.set(cx - carW * 0.68f, cy - carH * 0.34f, cx + carW * 0.68f, h + 2f)
        canvas.drawOval(rect, paint)
        paint.shader = null

        // Studio floor sheen streaks sweeping outward behind the car.
        for (i in 0..4) {
            val y = cy + carH * (0.30f + i * 0.055f)
            val spread = carW * (0.56f + i * 0.055f)
            stroke.strokeWidth = (1.1f + i * 0.35f) * scale
            stroke.color = Color.argb((105 - i * 16).coerceAtLeast(24), 56, 151, 255)
            canvas.drawLine(cx - spread, y, cx - carW * 0.26f, y - 10f * scale, stroke)
            canvas.drawLine(cx + carW * 0.26f, y - 10f * scale, cx + spread, y, stroke)
        }

        // Body silhouette base (front-facing, slightly aggressive stance).
        val topW = when (bodyStyle) { BodyStyle.SUV, BodyStyle.VAN, BodyStyle.MPV -> 0.64f; BodyStyle.COUPE -> 0.58f; else -> 0.62f }
        val roofH = when (bodyStyle) { BodyStyle.SUV, BodyStyle.VAN, BodyStyle.MPV -> 0.40f; BodyStyle.COUPE -> 0.30f; BodyStyle.PICKUP -> 0.36f; else -> 0.33f }
        val bodyTop = cy - carH * 0.30f
        val bodyBottom = cy + carH * 0.31f
        val left = cx - carW * 0.43f
        val right = cx + carW * 0.43f
        val halfTop = carW * topW * 0.5f

        // Shadow under car.
        paint.color = Color.argb(180, 0, 3, 10)
        rect.set(left - 8f * scale, bodyBottom - 20f * scale, right + 8f * scale, bodyBottom + 22f * scale)
        canvas.drawOval(rect, paint)

        // Tyres / arches.
        paint.color = 0xFF05080E.toInt()
        val archY = bodyBottom - 24f * scale
        for (si in 0..1) {
            val side = if (si == 0) -1f else 1f
            rect.set(
                cx + side * carW * 0.36f - 23f * scale, archY - 34f * scale,
                cx + side * carW * 0.36f + 23f * scale, archY + 14f * scale,
            )
            canvas.drawRoundRect(rect, 12f * scale, 12f * scale, paint)
        }

        // Main body gradient (graphite metallic).
        bodyPath.reset()
        bodyPath.moveTo(cx - halfTop, bodyTop + carH * roofH * 0.20f)
        bodyPath.lineTo(cx + halfTop, bodyTop + carH * roofH * 0.20f)
        bodyPath.quadTo(cx + carW * 0.40f, bodyTop + carH * 0.42f, right, bodyBottom - 24f * scale)
        bodyPath.quadTo(right + 5f * scale, bodyBottom, right - 18f * scale, bodyBottom + 2f * scale)
        bodyPath.lineTo(left + 18f * scale, bodyBottom + 2f * scale)
        bodyPath.quadTo(left - 5f * scale, bodyBottom, left, bodyBottom - 24f * scale)
        bodyPath.quadTo(cx - carW * 0.40f, bodyTop + carH * 0.42f, cx - halfTop, bodyTop + carH * roofH * 0.20f)
        bodyPath.close()
        paint.shader = bodyShader
        canvas.drawPath(bodyPath, paint)
        paint.shader = null

        // Roof + windshield.
        val roofTop = bodyTop - carH * (roofH - 0.02f)
        val roofHalf = halfTop * 0.80f
        cabinPath.reset()
        cabinPath.moveTo(cx - roofHalf, roofTop + 12f * scale)
        cabinPath.quadTo(cx, roofTop - 7f * scale, cx + roofHalf, roofTop + 12f * scale)
        cabinPath.lineTo(cx + halfTop * 0.93f, bodyTop + 20f * scale)
        cabinPath.lineTo(cx - halfTop * 0.93f, bodyTop + 20f * scale)
        cabinPath.close()
        paint.shader = cabinShader
        canvas.drawPath(cabinPath, paint)
        paint.shader = null
        stroke.strokeWidth = 1.3f * scale
        stroke.color = Color.argb(150, 125, 165, 210)
        canvas.drawPath(cabinPath, stroke)
        // Windshield reflective streak.
        paint.color = Color.argb(55, 130, 190, 255)
        path.reset()
        path.moveTo(cx - roofHalf * 0.56f, roofTop + 12f * scale)
        path.lineTo(cx - roofHalf * 0.22f, roofTop + 12f * scale)
        path.lineTo(cx - halfTop * 0.48f, bodyTop + 18f * scale)
        path.lineTo(cx - halfTop * 0.72f, bodyTop + 18f * scale)
        path.close()
        canvas.drawPath(path, paint)

        // Hood crease highlights.
        stroke.strokeWidth = 1.2f * scale
        stroke.color = Color.argb(130, 150, 185, 225)
        path.reset()
        path.moveTo(cx - halfTop * 0.72f, bodyTop + carH * 0.22f)
        path.lineTo(cx - halfTop * 0.62f, bodyTop + carH * 0.43f)
        path.moveTo(cx + halfTop * 0.72f, bodyTop + carH * 0.22f)
        path.lineTo(cx + halfTop * 0.62f, bodyTop + carH * 0.43f)
        canvas.drawPath(path, stroke)

        // Grille (hexagonal dark mesh with chrome surround).
        val grilleTop = bodyBottom - carH * 0.22f
        val grilleBottom = bodyBottom - carH * 0.055f
        val grilleHW = carW * 0.20f
        grillePath.reset()
        grillePath.moveTo(cx - grilleHW * 0.86f, grilleTop)
        grillePath.lineTo(cx + grilleHW * 0.86f, grilleTop)
        grillePath.lineTo(cx + grilleHW, grilleTop + 8f * scale)
        grillePath.lineTo(cx + grilleHW * 0.76f, grilleBottom)
        grillePath.lineTo(cx - grilleHW * 0.76f, grilleBottom)
        grillePath.lineTo(cx - grilleHW, grilleTop + 8f * scale)
        grillePath.close()
        paint.color = 0xFF040810.toInt()
        canvas.drawPath(grillePath, paint)
        stroke.strokeWidth = 1.8f * scale
        stroke.color = 0xFF5D7695.toInt()
        canvas.drawPath(grillePath, stroke)
        // Grille slats.
        stroke.strokeWidth = 0.8f * scale
        stroke.color = Color.argb(120, 70, 95, 130)
        for (row in 1..3) {
            val y = grilleTop + (grilleBottom - grilleTop) * row / 4f
            canvas.drawLine(cx - grilleHW * 0.83f, y, cx + grilleHW * 0.83f, y, stroke)
        }
        // Small emblem bar.
        paint.color = 0xFFA9C2DE.toInt()
        rect.set(cx - 13f * scale, grilleTop + 6f * scale, cx + 13f * scale, grilleTop + 13f * scale)
        canvas.drawRoundRect(rect, 4f * scale, 4f * scale, paint)

        // Headlights with electric-blue white glow.
        val headY = bodyBottom - carH * 0.285f
        for (si in 0..1) {
            val side = if (si == 0) -1f else 1f
            val innerX = cx + side * carW * 0.215f
            val outerX = cx + side * carW * 0.395f
            val hx = minOf(innerX, outerX)
            val hw = kotlin.math.abs(outerX - innerX)
            val hy = headY - 6f * scale
            val hh = 17f * scale
            paint.shader = if (side < 0f) glowLeftShader else glowRightShader
            canvas.drawCircle(cx + side * carW * 0.30f, hy + hh * 0.4f, 34f * scale, paint)
            paint.shader = null
            lampPath.reset()
            if (side < 0) {
                lampPath.moveTo(hx, hy + hh * 0.30f)
                lampPath.lineTo(hx + hw * 0.76f, hy)
                lampPath.lineTo(hx + hw, hy + hh * 0.64f)
                lampPath.lineTo(hx + hw * 0.18f, hy + hh)
            } else {
                lampPath.moveTo(hx + hw, hy + hh * 0.30f)
                lampPath.lineTo(hx + hw * 0.24f, hy)
                lampPath.lineTo(hx, hy + hh * 0.64f)
                lampPath.lineTo(hx + hw * 0.82f, hy + hh)
            }
            lampPath.close()
            paint.shader = if (side < 0f) lampLeftShader else lampRightShader
            canvas.drawPath(lampPath, paint)
            paint.shader = null
            stroke.strokeWidth = 1.2f * scale
            stroke.color = Color.argb(220, 195, 230, 255)
            canvas.drawPath(lampPath, stroke)
            // Inner LED strip.
            stroke.strokeWidth = 2.2f * scale
            stroke.color = Color.WHITE
            canvas.drawLine(
                cx + side * carW * 0.245f, hy + hh * 0.46f,
                cx + side * carW * 0.36f, hy + hh * 0.56f, stroke,
            )
        }

        // Lower bumper intakes + skid line.
        paint.color = 0xFF050A12.toInt()
        for (si in 0..1) {
            val side = if (si == 0) -1f else 1f
            rect.set(
                cx + side * carW * 0.31f - 23f * scale, bodyBottom - 28f * scale,
                cx + side * carW * 0.31f + 23f * scale, bodyBottom - 8f * scale,
            )
            canvas.drawRoundRect(rect, 7f * scale, 7f * scale, paint)
        }
        // Dynamic light-blue model plate.
        val plateW = 90f * scale
        val plateH = 27f * scale
        val plateTop = bodyBottom - 33f * scale
        rect.set(cx - plateW / 2f, plateTop, cx + plateW / 2f, plateTop + plateH)
        paint.shader = plateShader
        canvas.drawRoundRect(rect, 4f * scale, 4f * scale, paint)
        paint.shader = null
        stroke.strokeWidth = 1f * scale
        stroke.color = Color.argb(200, 220, 245, 255)
        canvas.drawRoundRect(rect, 4f * scale, 4f * scale, stroke)
        paint.style = Paint.Style.FILL
        paint.typeface = boldTypeface
        paint.textAlign = Paint.Align.CENTER
        paint.color = 0xFF071B33.toInt()
        paint.textSize = plateH * 0.62f
        val fm = paint.fontMetrics
        canvas.drawText(modelPlate, cx, plateTop + plateH / 2f - (fm.ascent + fm.descent) / 2f, paint)

        // Side mirror hints + headlight light streaks on floor.
        paint.color = 0xFF18283D.toInt()
        for (si in 0..1) {
            val side = if (si == 0) -1f else 1f
            rect.set(
                cx + side * carW * 0.44f - 10f * scale, bodyTop + 6f * scale,
                cx + side * carW * 0.44f + 10f * scale, bodyTop + 17f * scale,
            )
            canvas.drawRoundRect(rect, 4f * scale, 4f * scale, paint)
        }
        stroke.strokeWidth = 1.6f * scale
        stroke.color = Color.argb(90, 70, 170, 255)
        canvas.drawLine(left - 12f * scale, bodyBottom + 8f * scale, left + 38f * scale, bodyBottom + 3f * scale, stroke)
        canvas.drawLine(right - 38f * scale, bodyBottom + 3f * scale, right + 12f * scale, bodyBottom + 8f * scale, stroke)
        paint.style = Paint.Style.FILL
    }

    private fun drawPhoto(canvas: Canvas, bitmap: Bitmap, w: Float, h: Float) {
        val pad = context.dp(8f)
        val targetW = w - pad * 2f
        val targetH = h - pad * 2f
        val scale = maxOf(targetW / bitmap.width, targetH / bitmap.height)
        val dw = bitmap.width * scale
        val dh = bitmap.height * scale
        val left = (w - dw) / 2f
        val top = (h - dh) / 2f
        rect.set(pad, pad, w - pad, h - pad)
        canvas.save()
        path.reset()
        path.addRoundRect(rect, context.dp(16f), context.dp(16f), Path.Direction.CW)
        canvas.clipPath(path)
        canvas.drawBitmap(bitmap, left, top, null)
        paint.shader = photoShader
        canvas.drawRect(pad, pad, w - pad, h - pad, paint)
        paint.shader = null
        canvas.restore()
        // Identity plate stays visible over a local photo.
        val plateW = context.dp(60f)
        val plateH = context.dp(20f)
        val pl = w - pad - plateW - context.dp(8f)
        val pt = h - pad - plateH - context.dp(8f)
        rect.set(pl, pt, pl + plateW, pt + plateH)
        paint.color = Color.argb(225, 148, 214, 255)
        canvas.drawRoundRect(rect, context.dp(4f), context.dp(4f), paint)
        paint.typeface = boldTypeface
        paint.textAlign = Paint.Align.CENTER
        paint.color = 0xFF071B33.toInt()
        paint.textSize = context.dp(12f)
        val fm = paint.fontMetrics
        canvas.drawText(modelPlate, pl + plateW / 2f, pt + plateH / 2f - (fm.ascent + fm.descent) / 2f, paint)
    }
}
