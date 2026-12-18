package com.volt.autoscan.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.Gravity
import android.view.LayoutInflater
import android.widget.LinearLayout
import com.volt.autoscan.databinding.ViewRailSlotBinding
import com.volt.autoscan.theme.VoltPalette

/** One rail slot: Canvas icon + uppercase label + optional badge. Equally weighted inside the rail. */
class RailSlotView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {

    private val binding = ViewRailSlotBinding.inflate(LayoutInflater.from(context), this)
    private var selected = false
    private var palette: VoltPalette = VoltPalette.Night

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        minimumHeight = context.dpInt(56)
        setPadding(context.dpInt(3), context.dpInt(5), context.dpInt(3), context.dpInt(5))
        binding.slotLabel.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        binding.slotBadge.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun bind(label: String, icon: NavIcon, selected: Boolean, palette: VoltPalette, badge: String? = null) {
        this.selected = selected
        this.palette = palette
        isSelected = selected
        binding.slotLabel.isSelected = selected
        binding.slotIcon.isSelected = selected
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
            binding.slotBadge.visibility = GONE
        } else {
            binding.slotBadge.visibility = VISIBLE
            binding.slotBadge.text = badge
            binding.slotBadge.setTextColor(if (selected) palette.accent else palette.textSecondary)
        }
        contentDescription = buildString {
            append(label)
            if (!badge.isNullOrBlank()) append(", ").append(badge)
            if (selected) append(", selected")
        }
    }
}
