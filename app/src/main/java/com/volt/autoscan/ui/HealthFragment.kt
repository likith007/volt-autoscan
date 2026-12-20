package com.volt.autoscan.ui

import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.volt.autoscan.R
import com.volt.autoscan.VoltApp
import com.volt.autoscan.databinding.FragmentHealthBinding
import com.volt.autoscan.theme.VoltPalette
import kotlinx.coroutines.launch

/**
 * HEALTH destination: wraps the pre-existing validated live-sensor list and diagnostics/health
 * panels behind one compact sub-switch, preserving each child fragment's state (scroll, rows,
 * scan state) when toggling or rotating. No data logic is duplicated here.
 */
class HealthFragment : Fragment() {
    private var _binding: FragmentHealthBinding? = null
    private val binding get() = _binding!!
    private val graph: com.volt.autoscan.AppGraph get() = (requireActivity().application as VoltApp).graph

    private enum class Section(val label: String) {
        SENSORS("LIVE SENSORS"),
        DIAGNOSTICS("DIAGNOSTICS"),
    }

    private var palette: VoltPalette = VoltPalette.Night
    private var section: Section = Section.SENSORS
    private var tabsPalette: VoltPalette? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentHealthBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        section = savedInstanceState?.getString(KEY_SECTION)?.let { name ->
            Section.entries.firstOrNull { it.name == name }
        } ?: Section.SENSORS
        binding.healthRoot.setBackgroundColor(palette.background)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                graph.themeController.palette.collect { p ->
                    palette = p
                    applyPalette()
                }
            }
        }
        applyPalette()
        showSection(section, force = true)
    }

    private fun applyPalette() {
        if (_binding == null) return
        val p = palette
        binding.healthRoot.setBackgroundColor(p.background)
        binding.healthTitle.setTextColor(p.accent)
        binding.healthSubtitle.setTextColor(p.textSecondary)
        renderTabs()
    }

    private fun renderTabs() {
        if (_binding == null) return
        val p = palette
        if (tabsPalette == p && binding.healthTabs.childCount == Section.entries.size) return
        tabsPalette = p
        binding.healthTabs.removeAllViews()
        val ctx = requireContext()
        for (s in Section.entries) {
            val selected = s == section
            val tv = TextView(ctx).apply {
                text = s.label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                setTextColor(if (selected) p.accent else p.textSecondary)
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                isSelected = selected
                minimumHeight = ctx.dpInt(48)
                setPadding(ctx.dpInt(16), ctx.dpInt(8), ctx.dpInt(16), ctx.dpInt(8))
                background = Ui.ripple(
                    Ui.rounded(
                        if (selected) p.accentSoft else p.surface,
                        ctx.dp(999f),
                        if (selected) p.accent else p.outline,
                        ctx.dpInt(1),
                    ),
                    p.accent,
                    0.18f,
                )
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = ctx.dpInt(8)
                }
                setOnClickListener { showSection(s) }
            }
            binding.healthTabs.addView(tv)
        }
    }

    private fun showSection(target: Section, force: Boolean = false) {
        if (!force && target == section) return
        section = target
        renderTabs()
        if (_binding == null) return
        val fm = childFragmentManager
        if (fm.isStateSaved) return
        val tx = fm.beginTransaction().setReorderingAllowed(true)
        for (s in Section.entries) {
            val tag = s.name
            if (s == target) {
                val existing = fm.findFragmentByTag(tag)
                if (existing == null) {
                    val created: Fragment = when (s) {
                        Section.SENSORS -> EngineFragment()
                        Section.DIAGNOSTICS -> AdvancedFragment()
                    }
                    tx.add(R.id.health_container, created, tag)
                } else {
                    tx.show(existing)
                }
            } else {
                fm.findFragmentByTag(tag)?.let { tx.hide(it) }
            }
        }
        tx.commitNowAllowingStateLoss()
        // Hide the child panel's redundant title (the HEALTH header + sub-tab already name it)
        // while keeping live status/subtitle lines.
        fm.findFragmentByTag(Section.SENSORS.name)?.view?.findViewById<View>(R.id.engine_title)?.visibility = View.GONE
        fm.findFragmentByTag(Section.DIAGNOSTICS.name)?.view?.findViewById<View>(R.id.advanced_title)?.visibility = View.GONE
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_SECTION, section.name)
    }

    override fun onDestroyView() {
        _binding = null
        tabsPalette = null
        super.onDestroyView()
    }

    private companion object {
        const val KEY_SECTION = "health_section"
    }
}
