package com.volt.autoscan.theme

import androidx.annotation.ColorInt
import com.volt.autoscan.AccentChoice
import com.volt.autoscan.ThemeMode
import kotlin.math.roundToInt

/**
 * Runtime palette for the three display modes.
 *
 * Royal Obsidian NIGHT uses #070B14 canvas, #0F172A cards, #1E293B borders, a #14FFFFFF top
 * highlight and Royal Champagne Gold #D4AF37 by default. Electric Sapphire is #38BDF8.
 * STEALTH is a fixed #030508 canvas with muted Deep Sapphire #1E3A8A and deliberately contains
 * no bright white; it never simply fades the night palette.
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
    @ColorInt val topHighlight: Int,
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
        const val DARK_ON_ACCENT = 0xFF070B14.toInt()
        const val LIGHT_ON_ACCENT = 0xFFF8FAFC.toInt()

        internal fun relativeLuminance(color: Int): Double {
            fun channel(shift: Int): Double {
                val c = ((color ushr shift) and 0xFF) / 255.0
                return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
            }
            return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
        }

        val Night = VoltPalette(
            background = 0xFF070B14.toInt(),
            surface = 0xFF0F172A.toInt(),
            surfaceAlt = 0xFF111C31.toInt(),
            textPrimary = 0xFFF8FAFC.toInt(),
            textSecondary = 0xFF94A3B8.toInt(),
            accent = 0xFFD4AF37.toInt(),
            accentSoft = 0xFF2A2414.toInt(),
            ok = 0xFF34D399.toInt(),
            warning = 0xFFF59E0B.toInt(),
            critical = 0xFFEF4444.toInt(),
            track = 0xFF1E293B.toInt(),
            outline = 0xFF1E293B.toInt(),
            topHighlight = 0x14FFFFFF,
            isLight = false,
            stealthDimmed = false,
        )

        /** Royal Obsidian with Electric Sapphire #38BDF8. */
        val SapphireNight = Night.copy(
            accent = 0xFF38BDF8.toInt(),
            accentSoft = 0xFF0C2A3D.toInt(),
        )

        val Day = VoltPalette(
            background = 0xFFF1F5F9.toInt(),
            surface = 0xFFFFFFFF.toInt(),
            surfaceAlt = 0xFFF8FAFC.toInt(),
            textPrimary = 0xFF0F172A.toInt(),
            textSecondary = 0xFF475569.toInt(),
            accent = 0xFF8A6A12.toInt(),
            accentSoft = 0xFFFEF3C7.toInt(),
            ok = 0xFF047857.toInt(),
            warning = 0xFFB45309.toInt(),
            critical = 0xFFDC2626.toInt(),
            track = 0xFFE2E8F0.toInt(),
            outline = 0xFFCBD5E1.toInt(),
            topHighlight = 0x14FFFFFF,
            isLight = true,
            stealthDimmed = false,
        )

        val DaySapphire = Day.copy(
            accent = 0xFF0369A1.toInt(),
            accentSoft = 0xFFE0F2FE.toInt(),
        )

        const val STEALTH_EMPHASIS = 0.35f

        /** Fixed low-emphasis palette: no bright white anywhere, muted deep sapphire accent. */
        val Stealth = VoltPalette(
            background = 0xFF030508.toInt(),
            surface = 0xFF070B14.toInt(),
            surfaceAlt = 0xFF0B1220.toInt(),
            textPrimary = 0xFF94A3B8.toInt(),
            textSecondary = 0xFF64748B.toInt(),
            accent = 0xFF1E3A8A.toInt(),
            accentSoft = 0xFF0B1733.toInt(),
            ok = 0xFF2F6B5A.toInt(),
            warning = 0xFF7C5A1E.toInt(),
            critical = 0xFF7F1D1D.toInt(),
            track = 0xFF0F172A.toInt(),
            outline = 0xFF172033.toInt(),
            topHighlight = 0x0AFFFFFF,
            isLight = false,
            stealthDimmed = true,
        )

        /** Kept for callers/tests that explicitly request a blended preview. */
        val StealthDimmed: VoltPalette = Stealth
        val SapphireStealthDimmed: VoltPalette = Stealth

        fun contrastRatio(a: Int, b: Int): Double {
            val la = relativeLuminance(a)
            val lb = relativeLuminance(b)
            val hi = maxOf(la, lb)
            val lo = minOf(la, lb)
            return (hi + 0.05) / (lo + 0.05)
        }

        fun dim(base: VoltPalette, emphasis: Float): VoltPalette {
            val f = emphasis.coerceIn(0f, 1f)
            val bg = base.background
            fun blend(from: Int, to: Int): Int {
                fun ch(c: Int, shift: Int) = (c ushr shift) and 0xFF
                val a = ch(to, 24)
                val r = (ch(from, 16) + (ch(to, 16) - ch(from, 16)) * f).roundToInt().coerceIn(0, 255)
                val g = (ch(from, 8) + (ch(to, 8) - ch(from, 8)) * f).roundToInt().coerceIn(0, 255)
                val b = (ch(from, 0) + (ch(to, 0) - ch(from, 0)) * f).roundToInt().coerceIn(0, 255)
                return (a shl 24) or (r shl 16) or (g shl 8) or b
            }
            return base.copy(
                surface = blend(bg, base.surface),
                surfaceAlt = blend(bg, base.surfaceAlt),
                accentSoft = blend(bg, base.accentSoft),
                track = blend(bg, base.track),
                outline = blend(bg, base.outline),
                stealthDimmed = true,
            )
        }

        fun baseFor(mode: ThemeMode): VoltPalette = when (mode) {
            ThemeMode.NIGHT -> Night
            ThemeMode.DAY -> Day
            ThemeMode.STEALTH -> Stealth
        }

        fun baseFor(mode: ThemeMode, accent: AccentChoice): VoltPalette {
            if (accent == AccentChoice.GOLD) return baseFor(mode)
            return when (mode) {
                ThemeMode.NIGHT -> SapphireNight
                ThemeMode.DAY -> DaySapphire
                ThemeMode.STEALTH -> Stealth
            }
        }
    }
}
