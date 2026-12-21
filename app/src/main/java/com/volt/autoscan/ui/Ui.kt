package com.volt.autoscan.ui

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.volt.autoscan.theme.VoltPalette
import java.util.Locale

/** Density helpers available throughout the ui package. */
fun Context.dp(value: Number): Float = value.toFloat() * resources.displayMetrics.density
fun Context.dpInt(value: Number): Int = dp(value).toInt()

/** Colour, typography and layout helpers shared by programmatic UI and custom Canvas views. */
object Ui {

    fun rounded(color: Int, radiusPx: Float, strokeColor: Int? = null, strokePx: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(color)
            cornerRadius = radiusPx
            if (strokeColor != null && strokePx > 0) setStroke(strokePx, strokeColor)
        }

    /** Royal Obsidian glass surface with a bounded top-to-bottom navy gradient and hairline border. */
    fun glass(context: Context, palette: VoltPalette, radiusDp: Float = 14f, hero: Boolean = false): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(if (hero) palette.surface else palette.glassTop, palette.glassBottom),
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = context.dp(radiusDp)
            setStroke(context.dpInt(1.2f).coerceAtLeast(1), palette.glassBorder)
        }

    /** Raised royal-gold CTA background. */
    fun goldBackground(context: Context, palette: VoltPalette): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(lighten(palette.accent, 0.16f), palette.accent, darken(palette.accent, 0.28f)),
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = context.dp(12f)
            setStroke(context.dpInt(1f).coerceAtLeast(1), lighten(palette.accent, 0.32f))
        }

    private fun lighten(color: Int, amount: Float): Int = ColorUtils.blendARGB(color, Color.WHITE, amount.coerceIn(0f, 1f))
    private fun darken(color: Int, amount: Float): Int = ColorUtils.blendARGB(color, Color.BLACK, amount.coerceIn(0f, 1f))

    fun circle(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }

    /** Wraps a rounded shape with a bounded ripple so taps give visible feedback in every palette. */
    fun ripple(background: GradientDrawable, rippleColor: Int, alpha: Float = 0.18f): RippleDrawable =
        RippleDrawable(
            ColorStateList.valueOf(ColorUtils.setAlphaComponent(rippleColor, (alpha.coerceIn(0f, 1f) * 255f).toInt())),
            background,
            null,
        )

    fun buttonBackground(context: Context, palette: VoltPalette, primary: Boolean): RippleDrawable =
        if (primary) ripple(goldBackground(context, palette), palette.onAccent, 0.24f)
        else ripple(glass(context, palette, 12f), palette.accent, 0.20f)

    fun text(context: Context, palette: VoltPalette, value: String = "", sizeSp: Float = 14f, color: Int = palette.textPrimary, bold: Boolean = false): TextView =
        TextView(context).apply {
            text = value
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            setTextColor(color)
            if (bold) typeface = Typeface.create("sans-serif", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

    fun spacer(context: Context, heightDp: Int): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(1, context.dpInt(heightDp))
    }

    fun sectionTitle(context: Context, palette: VoltPalette, title: String): TextView =
        text(context, palette, title.uppercase(Locale.US), 11f, palette.accent, bold = true).apply {
            letterSpacing = 0.1f
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = context.dpInt(14)
                bottomMargin = context.dpInt(4)
            }
        }

    fun body(context: Context, palette: VoltPalette, value: String, sizeSp: Float = 13f, color: Int = palette.textPrimary): TextView =
        text(context, palette, value, sizeSp, color).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = context.dpInt(2)
            }
            setLineSpacing(0f, 1.15f)
        }

    fun editText(context: Context, palette: VoltPalette, value: String = "", hint: String = "", numeric: Boolean = false, decimal: Boolean = false): EditText =
        EditText(context).apply {
            setText(value)
            this.hint = hint
            setHintTextColor(palette.textSecondary)
            setTextColor(palette.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = glass(context, palette, 10f)
            setPadding(context.dpInt(12), context.dpInt(10), context.dpInt(12), context.dpInt(10))
            minHeight = context.dpInt(48)
            minimumHeight = context.dpInt(48)
            gravity = Gravity.CENTER_VERTICAL
            inputType = when {
                decimal -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                numeric -> InputType.TYPE_CLASS_NUMBER
                else -> InputType.TYPE_CLASS_TEXT
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = context.dpInt(4)
            }
        }

    fun checkBox(context: Context, palette: VoltPalette, label: String, checked: Boolean): CheckBox =
        CheckBox(context).apply {
            text = label
            isChecked = checked
            setTextColor(palette.textPrimary)
            buttonTintList = ColorStateList.valueOf(palette.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dpInt(4), context.dpInt(8), context.dpInt(4), context.dpInt(8))
            minHeight = context.dpInt(48)
            minimumHeight = context.dpInt(48)
            minWidth = context.dpInt(48)
        }

    fun button(context: Context, palette: VoltPalette, label: String, primary: Boolean = false, enabled: Boolean = true, onClick: () -> Unit): Button =
        Button(context).apply {
            text = label
            isAllCaps = false
            isEnabled = enabled
            alpha = if (enabled) 1f else 0.42f
            setTextColor(if (primary) palette.onAccent else palette.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            background = buttonBackground(context, palette, primary)
            isFocusable = true
            stateListAnimator = null
            minHeight = context.dpInt(48)
            minimumHeight = context.dpInt(48)
            gravity = Gravity.CENTER
            setPadding(context.dpInt(14), context.dpInt(8), context.dpInt(14), context.dpInt(8))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = context.dpInt(6)
                topMargin = context.dpInt(6)
            }
            setOnClickListener { onClick() }
        }

    /** Full-width action button for panels and drawers. */
    fun wideButton(context: Context, palette: VoltPalette, label: String, primary: Boolean = false, onClick: () -> Unit): Button =
        button(context, palette, label, primary, true, onClick).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = context.dpInt(8)
            }
        }

    fun spinner(context: Context, palette: VoltPalette, items: List<String>, selectedIndex: Int, enabled: Boolean = true): Spinner =
        Spinner(context).apply {
            adapter = object : ArrayAdapter<String>(context, android.R.layout.simple_spinner_item, items) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val v = (convertView as? TextView ?: TextView(context).apply {
                        minHeight = context.dpInt(48)
                        gravity = Gravity.CENTER_VERTICAL
                    })
                    v.setPadding(context.dpInt(12), context.dpInt(10), context.dpInt(36), context.dpInt(10))
                    v.text = getItem(position) ?: ""
                    v.setTextColor(palette.textPrimary)
                    v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    return v
                }

                override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val v = (convertView as? TextView ?: TextView(context).apply {
                        setPadding(context.dpInt(14), context.dpInt(12), context.dpInt(14), context.dpInt(12))
                        setBackgroundColor(palette.glassTop)
                    })
                    v.text = getItem(position) ?: ""
                    v.setTextColor(palette.textPrimary)
                    v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    return v
                }
            }
            setSelection(selectedIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0)))
            isEnabled = enabled
            alpha = if (enabled) 1f else 0.5f
            background = dropdownBackground(context, palette)
            minimumHeight = context.dpInt(48)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = context.dpInt(4)
            }
        }

    /** Rounded field background with a visible dropdown chevron on the end edge. */
    private fun dropdownBackground(context: Context, palette: VoltPalette): android.graphics.drawable.LayerDrawable {
        val box = glass(context, palette, 10f)
        val arrow = androidx.appcompat.content.res.AppCompatResources.getDrawable(context, com.volt.autoscan.R.drawable.ic_arrow_drop_down)?.mutate()?.apply {
            setTint(palette.textSecondary)
        } ?: return android.graphics.drawable.LayerDrawable(arrayOf(box))
        return android.graphics.drawable.LayerDrawable(arrayOf(box, arrow)).apply {
            setLayerGravity(1, Gravity.END or Gravity.CENTER_VERTICAL)
            setLayerInset(1, 0, 0, context.dpInt(10), 0)
        }
    }

    fun card(context: Context, palette: VoltPalette): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = glass(context, palette, 14f)
            setPadding(context.dpInt(14), context.dpInt(12), context.dpInt(14), context.dpInt(12))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = context.dpInt(10)
            }
        }

    fun applyWindow(window: Window, palette: VoltPalette) {
        window.decorView.setBackgroundColor(palette.background)
        applyImmersiveBars(window, palette)
    }

    /** Transparent, transient system bars for immersive screens and dialogs (no window background change). */
    fun applyImmersiveBars(window: Window, palette: VoltPalette) {
        // Glass bars over an edge-to-edge, immersive window; the content background shows through.
        @Suppress("DEPRECATION")
        run {
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT
        }
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = palette.isLight
        controller.isAppearanceLightNavigationBars = palette.isLight
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    fun formatTime(ms: Long): String {
        val fmt = java.text.SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault())
        return fmt.format(java.util.Date(ms))
    }

    fun formatDate(ms: Long): String {
        val fmt = java.text.SimpleDateFormat("dd MMM yyyy", Locale.getDefault())
        return fmt.format(java.util.Date(ms))
    }

    fun formatTimeOnly(ms: Long): String {
        val fmt = java.text.SimpleDateFormat("HH:mm", Locale.getDefault())
        return fmt.format(java.util.Date(ms))
    }
}

data class DialogAction(
    val label: String,
    val primary: Boolean = false,
    val enabled: Boolean = true,
    val dismissFirst: Boolean = true,
    val onClick: () -> Unit = {},
)

/**
 * Palette-aware dialog helper built on AlertDialog with a custom rounded surface so text stays
 * readable in DAY, NIGHT and STEALTH modes without relying on theme defaults.
 */
class DialogHost(private val activity: Activity) {
    fun show(
        palette: VoltPalette,
        title: String,
        wide: Boolean = false,
        cancelable: Boolean = true,
        actions: List<DialogAction> = emptyList(),
        onDismiss: (() -> Unit)? = null,
        build: (LinearLayout) -> Unit,
    ): AlertDialog {
        val ctx = activity
        val dm = ctx.resources.displayMetrics
        val width = minOf((dm.widthPixels * (if (wide) 0.94f else 0.92f)).toInt(), ctx.dpInt(760))
            .coerceAtLeast(minOf(ctx.dpInt(240), dm.widthPixels))
        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.dpInt(20), ctx.dpInt(4), ctx.dpInt(20), ctx.dpInt(14))
        }
        val surface = CappedDialogPanel(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.glass(ctx, palette, 18f, hero = true)
            maxHeightPx = (dm.heightPixels * 0.85f).toInt()
        }
        val titleView = Ui.text(ctx, palette, title, 18f, palette.textPrimary, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            ViewCompat.setAccessibilityHeading(this, true)
        }
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.dpInt(20), ctx.dpInt(18), ctx.dpInt(20), ctx.dpInt(8))
        }
        header.addView(titleView)
        surface.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // Header -> scrollable body with weight 1 -> pinned footer outside the ScrollView.
        build(content)
        val scroll = ScrollView(ctx).apply {
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        surface.addView(
            scroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
        )

        val dialogRef = arrayOfNulls<AlertDialog>(1)
        val footer: LinearLayout? = if (actions.isNotEmpty()) {
            LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ctx.dpInt(20), ctx.dpInt(4), ctx.dpInt(20), ctx.dpInt(14))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
        } else null
        if (footer != null) {
            val actionArea = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            val availableWidth = (width - ctx.dpInt(40)).coerceAtLeast(ctx.dpInt(120))
            val buttons = actions.map { a ->
                Ui.button(ctx, palette, a.label, a.primary, a.enabled) {
                    if (a.dismissFirst) dialogRef[0]?.dismiss()
                    a.onClick()
                }.apply {
                    measure(
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    )
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = ctx.dpInt(6)
                    }
                }
            }
            // Pack actions into right-aligned rows so long labels never clip on narrow phones.
            var row: LinearLayout? = null
            var rowUsed = 0
            for (b in buttons) {
                val needed = b.measuredWidth + ctx.dpInt(6)
                if (row == null || rowUsed + needed > availableWidth) {
                    row = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.END
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    }
                    actionArea.addView(row)
                    rowUsed = 0
                }
                b.layoutParams = (b.layoutParams as LinearLayout.LayoutParams).apply {
                    marginStart = if (rowUsed == 0) 0 else ctx.dpInt(6)
                }
                row.addView(b)
                rowUsed += needed
            }
            footer.addView(actionArea)
            surface.addView(footer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        // Outer layer handles system-bar/cutout/IME insets. The panel height is capped (~85% of
        // the screen) by CappedDialogPanel while the footer stays pinned below the weighted scroll.
        val outer = FrameLayout(ctx).apply {
            setBackgroundColor(Color.TRANSPARENT)
            addView(surface, FrameLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
        val baseCap = (dm.heightPixels * 0.85f).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(outer) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val bottom = maxOf(bars.bottom, ime.bottom)
            v.setPadding(bars.left, bars.top, bars.right, bottom)
            val available = (dm.heightPixels - bars.top - bottom - ctx.dpInt(8)).coerceAtLeast(ctx.dpInt(160))
            surface.maxHeightPx = minOf(baseCap, available)
            insets
        }
        val dialog = AlertDialog.Builder(ctx).setView(outer).setCancelable(cancelable).create()
        dialogRef[0] = dialog
        dialog.setOnDismissListener { onDismiss?.invoke() }
        dialog.show()
        dialog.window?.let { w ->
            w.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            w.setLayout(width, ViewGroup.LayoutParams.MATCH_PARENT)
            // Dialogs take window focus; keep the barless full-screen layout on the K2501 head unit
            // so opening a dialog never uncovers the system bars behind it.
            WindowCompat.setDecorFitsSystemWindows(w, false)
            Ui.applyImmersiveBars(w, palette)
        }
        ViewCompat.requestApplyInsets(outer)
        return dialog
    }

    fun message(
        palette: VoltPalette,
        title: String,
        message: String,
        actions: List<DialogAction> = emptyList(),
    ): AlertDialog = show(palette, title, actions = actions) { c ->
        c.addView(Ui.body(activity, palette, message, 14f, palette.textSecondary))
    }

    fun closeDialogs() { /* dialogs are owned by callers; placeholder for symmetry */ }
}

/**
 * Dialog panel with a vertical LinearLayout body: header (wrap), weighted ScrollView (height 0,
 * weight 1) and pinned footer (wrap). It is measured at most at [maxHeightPx] (~85% screen) and
 * shrinks to natural content height when the content is shorter.
 */
private class CappedDialogPanel(context: Context) : LinearLayout(context) {
    var maxHeightPx: Int = Int.MAX_VALUE
        set(value) {
            if (field != value) {
                field = value
                requestLayout()
            }
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (maxHeightPx == Int.MAX_VALUE) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        val mode = MeasureSpec.getMode(heightMeasureSpec)
        val cap = if (mode == MeasureSpec.UNSPECIFIED) maxHeightPx else minOf(MeasureSpec.getSize(heightMeasureSpec), maxHeightPx)
        val cappedSpec = MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST)
        super.onMeasure(widthMeasureSpec, cappedSpec)
        // Find the weighted scroll child; shrink the panel to chrome + natural content if shorter.
        var weighted: View? = null
        for (i in 0 until childCount) {
            val lp = getChildAt(i).layoutParams as? LayoutParams
            if (lp != null && lp.weight > 0f) { weighted = getChildAt(i); break }
        }
        val content = (weighted as? ScrollView)?.getChildAt(0)
        if (weighted != null && content != null) {
            val chrome = measuredHeight - weighted.measuredHeight
            val desired = (chrome + content.measuredHeight).coerceIn(0, cap)
            if (desired < measuredHeight) {
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(desired, MeasureSpec.EXACTLY))
            }
        }
    }
}
