package com.volt.autoscan.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.widget.LinearLayout
import android.widget.TextView
import com.volt.autoscan.databinding.ViewRailSlotBinding
import com.volt.autoscan.theme.VoltPalette

/**
 * One rail slot: Canvas icon + uppercase label + optional badge. Equally weighted inside the rail.
 * Label and badge are single-line and shrink to fit the slot width so long status strings
 * ("Not connected", "Royal Obsidian · AWAKE") never clip at the rail edge on either side.
 */
class RailSlotView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {

    private val binding = ViewRailSlotBinding.inflate(LayoutInflater.from(context), this)
    private var selected = false
    private var palette: VoltPalette = VoltPalette.Night
    private var labelText: String = ""
    private var badgeText: String = ""

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        minimumHeight = context.dpInt(56)
        setPadding(context.dpInt(3), context.dpInt(4), context.dpInt(3), context.dpInt(4))
        binding.slotLabel.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        binding.slotBadge.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        binding.slotLabel.isSingleLine = true
        binding.slotBadge.isSingleLine = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fitTexts()
    }

    fun bind(label: String, icon: NavIcon, selected: Boolean, palette: VoltPalette, badge: String? = null) {
        this.selected = selected
        this.palette = palette
        isSelected = selected
        binding.slotLabel.isSelected = selected
        binding.slotIcon.isSelected = selected
        labelText = label
        binding.slotLabel.text = label
        binding.slotLabel.setTextColor(if (selected) palette.accent else palette.textSecondary)
        binding.slotLabel.contentDescription = null
        binding.slotIcon.setIcon(icon, if (selected) palette.accent else palette.textSecondary)
        val fill = if (selected) palette.accentSoft else Color.TRANSPARENT
        val stroke = if (selected) palette.accent else null
        background = Ui.ripple(
            Ui.rounded(fill, context.dp(14f), stroke, if (selected) context.dpInt(1) else 0),
            palette.accent,
            0.18f,
        )
        if (badge.isNullOrBlank()) {
            badgeText = ""
            binding.slotBadge.visibility = GONE
        } else {
            badgeText = badge
            binding.slotBadge.visibility = VISIBLE
            binding.slotBadge.text = badge
            binding.slotBadge.setTextColor(if (selected) palette.accent else palette.textSecondary)
        }
        fitTexts()
        contentDescription = buildString {
            append(label)
            if (!badge.isNullOrBlank()) append(", ").append(badge)
            if (selected) append(", selected")
        }
    }

    private fun fitTexts() {
        val available = width - paddingLeft - paddingRight
        if (available <= 0) return
        fitSingleLine(binding.slotLabel, labelText, maxSp = 11f, minSp = 7f, availablePx = available.toFloat())
        if (badgeText.isNotEmpty()) {
            fitSingleLine(binding.slotBadge, badgeText, maxSp = 10f, minSp = 6.5f, availablePx = available.toFloat())
        }
    }

    /** Reduces the font size in 0.5sp steps until the whole string fits the slot width. */
    private fun fitSingleLine(view: TextView, text: String, maxSp: Float, minSp: Float, availablePx: Float) {
        if (text.isEmpty()) return
        var sizeSp = maxSp
        val paint = view.paint
        while (sizeSp > minSp) {
            paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sizeSp, resources.displayMetrics)
            val measured = paint.measureText(text) * 1.05f + text.length * 0.35f
            if (measured <= availablePx) break
            sizeSp -= 0.5f
        }
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp.coerceAtLeast(minSp))
    }
}
