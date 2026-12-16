package com.volt.autoscan.ui

import android.content.Context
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
        setPadding(context.dpInt(4), context.dpInt(6), context.dpInt(4), context.dpInt(6))
        binding.slotLabel.typeface = Typeface.create("sans-serif", Typeface.BOLD)
    }

    fun bind(label: String, icon: NavIcon, selected: Boolean, palette: VoltPalette, badge: String? = null) {
        this.selected = selected
        this.palette = palette
        binding.slotLabel.text = label
        binding.slotLabel.setTextColor(if (selected) palette.accent else palette.textSecondary)
        binding.slotLabel.contentDescription = label
        binding.slotIcon.setIcon(icon, if (selected) palette.accent else palette.textSecondary)
        background = if (selected) Ui.rounded(palette.accentSoft, context.dp(14f), palette.accent, context.dpInt(1)) else null
        if (badge.isNullOrBlank()) {
            binding.slotBadge.visibility = GONE
        } else {
            binding.slotBadge.visibility = VISIBLE
            binding.slotBadge.text = badge
            binding.slotBadge.setTextColor(palette.textSecondary)
        }
        contentDescription = if (badge.isNullOrBlank()) label else "$label, $badge"
    }
}
