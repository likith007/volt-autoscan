package com.volt.autoscan.theme

import androidx.annotation.ColorInt
import com.volt.autoscan.ThemeMode
import kotlin.math.roundToInt

/**
 * Runtime palette for the three display modes. STEALTH uses ~35% emphasis against the night
 * background and is temporarily replaced with the full night palette when an alert wakes it.
 */
data class VoltPalette(
    @ColorInt val background: Int,
    @ColorInt val surface: Int,
    @ColorInt val surfaceAlt: Int,
    @ColorInt val textPrimary: Int,
    @ColorInt val textSecondary: Int,
    @ColorInt val accent: Int,
    @ColorInt val accentSoft: Int,
    @ColorInt val ok: Int,
    @ColorInt val warning: Int,
    @ColorInt val critical: Int,
    @ColorInt val track: Int,
    @ColorInt val outline: Int,
    val isLight: Boolean,
    val stealthDimmed: Boolean,
) {
    val name: String
        get() = when {
            stealthDimmed -> "STEALTH"
            isLight -> "DAY"
            else -> "NIGHT"
        }

    /** Text/icon colour placed on top of an accent-filled control, chosen by contrast (WCAG relative luminance). */
    val onAccent: Int
        get() = if (relativeLuminance(accent) > 0.179f) DARK_ON_ACCENT else LIGHT_ON_ACCENT

    companion object {
        const val DARK_ON_ACCENT = 0xFF0A0D12.toInt()
        const val LIGHT_ON_ACCENT = 0xFFFFFFFF.toInt()

        internal fun relativeLuminance(color: Int): Double {
            fun channel(shift: Int): Double {
                val c = ((color ushr shift) and 0xFF) / 255.0
                return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
            }
            return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
        }
        val Night = VoltPalette(
            background = 0xFF0A0D12.toInt(),
            surface = 0xFF131820.toInt(),
            surfaceAlt = 0xFF1B2330.toInt(),
            textPrimary = 0xFFDCE4EE.toInt(),
            textSecondary = 0xFF9AA9BD.toInt(),
            accent = 0xFF58ABFF.toInt(),
            accentSoft = 0xFF17304D.toInt(),
            ok = 0xFF39D98A.toInt(),
            warning = 0xFFFFB020.toInt(),
            critical = 0xFFFF6B6B.toInt(),
            track = 0xFF202A38.toInt(),
            outline = 0xFF2A3546.toInt(),
            isLight = false,
            stealthDimmed = false,
        )

        val Day = VoltPalette(
            background = 0xFFEEF2F6.toInt(),
            surface = 0xFFFFFFFF.toInt(),
            surfaceAlt = 0xFFE3E9F1.toInt(),
            textPrimary = 0xFF0F172A.toInt(),
            textSecondary = 0xFF4F5D70.toInt(),
            accent = 0xFF075CA8.toInt(),
            accentSoft = 0xFFD7E8FB.toInt(),
            ok = 0xFF0A6B42.toInt(),
            warning = 0xFF8A4F00.toInt(),
            critical = 0xFFB71C1C.toInt(),
            track = 0xFFD8E0EA.toInt(),
            outline = 0xFFC9D4E1.toInt(),
            isLight = true,
            stealthDimmed = false,
        )

        const val STEALTH_EMPHASIS = 0.35f

        /** Blends surfaces toward the night background while keeping text/status colours >= 4.5:1. */
        val StealthDimmed: VoltPalette = dim(Night, STEALTH_EMPHASIS)

        fun contrastRatio(a: Int, b: Int): Double {
            val la = relativeLuminance(a)
            val lb = relativeLuminance(b)
            val hi = maxOf(la, lb)
            val lo = minOf(la, lb)
            return (hi + 0.05) / (lo + 0.05)
        }

        /**
         * Surfaces fade toward the night background by [emphasis]; foreground text, status and
         * accent colours start at that blend and are raised only as far as needed to keep at least
         * WCAG AA 4.5:1 contrast on every stealth surface (including accentSoft controls).
         */
        fun dim(base: VoltPalette, emphasis: Float): VoltPalette {
            val f = emphasis.coerceIn(0f, 1f)
            val bg = base.background
            val surface = blend(bg, base.surface, f)
            val surfaceAlt = blend(bg, base.surfaceAlt, f)
            val accentSoft = blend(bg, base.accentSoft, f)
            val track = blend(bg, base.track, f)
            val outline = blend(bg, base.outline, f)
            val surfaces = intArrayOf(bg, surface, surfaceAlt, accentSoft)
            fun ensureText(color: Int): Int {
                var frac = f
                var candidate = blend(bg, color, frac)
                var steps = 0
                while (steps < 60 && surfaces.minOf { contrastRatio(candidate, it) } < 4.5) {
                    frac = (frac + 0.01f).coerceAtMost(1f)
                    candidate = blend(bg, color, frac)
                    steps++
                }
                return candidate
            }
            return base.copy(
                surface = surface,
                surfaceAlt = surfaceAlt,
                accentSoft = accentSoft,
                textPrimary = ensureText(base.textPrimary),
                textSecondary = ensureText(base.textSecondary),
                accent = ensureText(base.accent),
                ok = ensureText(base.ok),
                warning = ensureText(base.warning),
                critical = ensureText(base.critical),
                track = track,
                outline = outline,
                stealthDimmed = true,
            )
        }

        private fun blend(from: Int, to: Int, fraction: Float): Int {
            val f = fraction.coerceIn(0f, 1f)
            fun ch(c: Int, shift: Int) = (c ushr shift) and 0xFF
            val a = ch(to, 24)
            val r = (ch(from, 16) + (ch(to, 16) - ch(from, 16)) * f).roundToInt().coerceIn(0, 255)
            val g = (ch(from, 8) + (ch(to, 8) - ch(from, 8)) * f).roundToInt().coerceIn(0, 255)
            val b = (ch(from, 0) + (ch(to, 0) - ch(from, 0)) * f).roundToInt().coerceIn(0, 255)
            return (a shl 24) or (r shl 16) or (g shl 8) or b
        }

        fun baseFor(mode: ThemeMode): VoltPalette = when (mode) {
            ThemeMode.NIGHT -> Night
            ThemeMode.DAY -> Day
            ThemeMode.STEALTH -> StealthDimmed
        }
    }
}
