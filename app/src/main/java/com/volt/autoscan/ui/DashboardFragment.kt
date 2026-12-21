package com.volt.autoscan.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.volt.autoscan.AppSettings
import com.volt.autoscan.MainActivity
import com.volt.autoscan.VehicleFuelKind
import com.volt.autoscan.VoltApp
import com.volt.autoscan.catalog.CatalogueBundle
import com.volt.autoscan.data.VehicleEntity
import com.volt.autoscan.fuel.CompletedTrip
import com.volt.autoscan.fuel.FuelCalculator
import com.volt.autoscan.fuel.TripState
import com.volt.autoscan.fuel.TripStatus
import com.volt.autoscan.obd.Measurement
import com.volt.autoscan.obd.SessionState
import com.volt.autoscan.obd.TransportKind
import com.volt.autoscan.obd.AdapterTarget
import com.volt.autoscan.telemetry.ActiveAlert
import com.volt.autoscan.telemetry.AlertLevel
import com.volt.autoscan.telemetry.DemoTelemetry
import com.volt.autoscan.telemetry.FuelUiState
import com.volt.autoscan.telemetry.TelemetryMapper
import com.volt.autoscan.telemetry.TripPersistence
import com.volt.autoscan.theme.VoltPalette
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * DRIVE destination for v4.0 "Royal Obsidian". Wide layout reproduces the approved cockpit:
 * 56dp TopStatusBar, gold hairline, 3-zone HeroFuelEconomyCard (arc / scale + split card / car
 * showcase), 80dp four-card TelemetryStripRow and the pinned LuxuryGoldBottomDock (owned by the
 * Activity). Compact portrait uses a scrollable stacked composition with a 2x2 telemetry grid.
 *
 * Every live value comes only from validated, fresh telemetry. DEMO MODE is clearly labelled and
 * isolated, showing the reference simulation values without writing to Room or claiming a real
 * adapter connection.
 */
class DashboardFragment : Fragment() {
    private val graph: com.volt.autoscan.AppGraph get() = (requireActivity().application as VoltApp).graph

    private var palette: VoltPalette = VoltPalette.Night
    private var fuelUi: FuelUiState = FuelUiState()
    private var settings: AppSettings = AppSettings()
    private var sessionState: SessionState = SessionState.Disconnected
    private var alerts: List<ActiveAlert> = emptyList()
    private var measurements: Map<Int, Measurement> = emptyMap()
    private var vehicles: List<VehicleEntity> = emptyList()
    private var activeVehicleId: Long = 0L
    private var activeTrip: TripState? = null
    private var catalogueBundle: CatalogueBundle? = null

    private var built = false
    private var wide = true
    private var lastBackgroundKey: String? = null
    private var dismissedAlertKey: String? = null
    private var pulseAnimator: ValueAnimator? = null
    private var summaryClearJob: Job? = null
    private var summaryCard: LinearLayout? = null
    private var summaryTrip: CompletedTrip? = null
    private var started = false

    // Root + chrome.
    private lateinit var dashboardRoot: FrameLayout
    private lateinit var bodyFrame: FrameLayout
    private lateinit var connDot: View
    private lateinit var connTitle: TextView
    private lateinit var connSub: TextView
    private lateinit var connBox: LinearLayout
    private lateinit var vehiclePill: LinearLayout
    private lateinit var vehicleName: TextView
    private lateinit var demoBadge: TextView
    private lateinit var tempText: TextView
    private lateinit var clockText: TextView
    private lateinit var dateText: TextView
    private lateinit var bannerBox: LinearLayout
    private lateinit var bannerText: TextView

    // Hero.
    private lateinit var arcView: AverageEconomyArcView
    private lateinit var scaleView: FuelEconomyScaleView
    private lateinit var carView: HeroCarShowcaseView
    private lateinit var rangeTitle: TextView
    private lateinit var rangeValue: TextView
    private lateinit var rangeIcon: RoyalIconView
    private lateinit var instantTitle: TextView
    private lateinit var instantValue: TextView
    private lateinit var instantSub: TextView
    private lateinit var instantIcon: RoyalIconView

    // Telemetry strip.
    private lateinit var tripCard: TelemetryCard
    private lateinit var fuelCard: TelemetryCard
    private lateinit var rpmCard: TelemetryCard
    private lateinit var coolantCard: TelemetryCard

    private data class TelemetryCard(
        val card: LinearLayout,
        val icon: RoyalIconView,
        val iconWrap: FrameLayout,
        val label: TextView,
        val value: TextView,
    )

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        dashboardRoot = FrameLayout(requireContext()).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            clipChildren = false
            clipToPadding = false
        }
        buildUi()
        return dashboardRoot
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { graph.themeController.palette.collect { p -> palette = p; render() } }
                launch { graph.coordinator.fuelUi.collect { s -> fuelUi = s; render() } }
                launch { graph.settingsStore.settings.collect { s -> settings = s; render() } }
                launch { graph.coordinator.alerts.collect { a -> alerts = a; render() } }
                launch { graph.sessionManager.state.collect { s -> sessionState = s; render() } }
                launch { graph.sessionManager.measurements.collect { m -> measurements = m; render() } }
                launch { graph.repository.vehicles.collect { v -> vehicles = v; render() } }
                launch { graph.repository.activeVehicleId.collect { id -> activeVehicleId = id; render() } }
                launch { graph.coordinator.activeTrip.collect { t -> activeTrip = t; render() } }
                launch { graph.coordinator.tripSummary.collect { t -> onTripSummary(t) } }
                launch {
                    catalogueBundle = runCatching { graph.catalogueRepository.current() }.getOrNull()
                    render()
                }
                launch {
                    // Live clock and date: aligns to the next second, paused when the fragment is hidden.
                    while (true) {
                        renderClock()
                        delay(1_000L - (System.currentTimeMillis() % 1_000L))
                    }
                }
                launch {
                    // Demo curves stay visibly alive even if no other flow re-emits.
                    while (true) {
                        delay(250L)
                        if (settings.demoMode) render()
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        started = true
        updatePulse()
    }

    override fun onStop() {
        started = false
        stopPulse()
        super.onStop()
    }

    override fun onDestroyView() {
        summaryClearJob?.cancel()
        summaryClearJob = null
        stopPulse()
        summaryCard = null
        summaryTrip = null
        built = false
        super.onDestroyView()
    }

    /** Called by MainActivity when rotation / window resize changes the wide or compact layout. */
    fun onHostConfigurationChanged() {
        if (view == null) return
        buildUi()
        render()
    }

    // ---------------------------------------------------------------------------------------
    // Layout construction
    // ---------------------------------------------------------------------------------------
    private fun buildUi() {
        val ctx = requireContext()
        dashboardRoot.removeAllViews()
        if (summaryCard != null) {
            (summaryCard?.parent as? ViewGroup)?.removeView(summaryCard)
        }
        summaryCard = null
        wide = !(resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT &&
            resources.configuration.screenWidthDp < 720)

        val column = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        dashboardRoot.addView(column)

        // ---- TopStatusBar (56dp) -----------------------------------------------------------
        val topBar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        column.addView(topBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ctx.dpInt(56)))
        val logo = VoltBrandLogoView(ctx).apply {
            contentDescription = "VOLT AutoScan"
        }
        topBar.setPadding(if (wide) ctx.dpInt(16) else ctx.dpInt(8), 0, if (wide) ctx.dpInt(16) else ctx.dpInt(8), 0)
        topBar.addView(logo, LinearLayout.LayoutParams(if (wide) ctx.dpInt(116) else ctx.dpInt(84), if (wide) ctx.dpInt(48) else ctx.dpInt(44)).apply {
            marginEnd = if (wide) ctx.dpInt(8) else ctx.dpInt(2)
        })

        connBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(ctx.dpInt(10), ctx.dpInt(3), ctx.dpInt(8), ctx.dpInt(3))
            setOnClickListener { (activity as? MainActivity)?.showConnectionDialog() }
        }
        val connRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        connDot = View(ctx).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF64748B.toInt()) }
        }
        connRow.addView(connDot, LinearLayout.LayoutParams(ctx.dpInt(8), ctx.dpInt(8)).apply { marginEnd = ctx.dpInt(6) })
        connTitle = textView(ctx, 11.5f, palette.textPrimary, bold = true, maxLines = 1)
        connRow.addView(connTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        connBox.addView(connRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        connSub = textView(ctx, 9.5f, palette.textSecondary, maxLines = 1)
        connSub.ellipsize = TextUtils.TruncateAt.END
        connBox.addView(connSub, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        topBar.addView(connBox, LinearLayout.LayoutParams(0, ctx.dpInt(44), 1f).apply {
            marginEnd = if (wide) ctx.dpInt(10) else ctx.dpInt(4)
        })

        // Vehicle pill.
        vehiclePill = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = androidx.core.content.res.ResourcesCompat.getDrawable(resources, com.volt.autoscan.R.drawable.bg_vehicle_pill, null)
            isClickable = true
            isFocusable = true
            minimumHeight = ctx.dpInt(38)
            setPadding(if (wide) ctx.dpInt(12) else ctx.dpInt(8), 0, if (wide) ctx.dpInt(10) else ctx.dpInt(6), 0)
            setOnClickListener { showVehicleSwitcher() }
        }
        val carIcon = RoyalIconView(ctx).apply { setIcon(RoyalIconKind.CAR, 0xFFF8D568.toInt(), 0xFFD4AF37.toInt()) }
        vehiclePill.addView(carIcon, LinearLayout.LayoutParams(ctx.dpInt(18), ctx.dpInt(18)).apply { marginEnd = ctx.dpInt(6) })
        vehicleName = textView(ctx, if (wide) 12.5f else 10.5f, palette.textPrimary, bold = true, maxLines = 1)
        vehicleName.ellipsize = TextUtils.TruncateAt.END
        vehicleName.maxWidth = if (wide) ctx.dpInt(150) else ctx.dpInt(78)
        vehiclePill.addView(vehicleName, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        demoBadge = textView(ctx, 8.5f, palette.accent, bold = true, maxLines = 1).apply {
            text = "DEMO"
            letterSpacing = 0.08f
            background = androidx.core.content.res.ResourcesCompat.getDrawable(resources, com.volt.autoscan.R.drawable.bg_demo_badge, null)
            setPadding(ctx.dpInt(5), ctx.dpInt(1), ctx.dpInt(5), ctx.dpInt(1))
            visibility = View.GONE
        }
        vehiclePill.addView(demoBadge, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = ctx.dpInt(5)
        })
        val chevron = textView(ctx, 15f, palette.textMuted, bold = false, maxLines = 1).apply { text = "›" }
        vehiclePill.addView(chevron, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = ctx.dpInt(4)
        })
        topBar.addView(vehiclePill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ctx.dpInt(38)).apply {
            marginEnd = if (wide) ctx.dpInt(14) else ctx.dpInt(4)
        })

        // Outside temperature + live clock/short date.
        val info = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
        }
        val infoTop = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tempText = textView(ctx, if (wide) 14f else 11.5f, palette.textPrimary, bold = true, maxLines = 1).apply {
            fontFeatureSettings = "tnum"
            gravity = Gravity.END
        }
        infoTop.addView(tempText)
        clockText = textView(ctx, if (wide) 13f else 10.5f, palette.textPrimary, bold = true, maxLines = 1).apply {
            fontFeatureSettings = "tnum"
        }
        infoTop.addView(clockText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = if (wide) ctx.dpInt(10) else ctx.dpInt(5)
        })
        info.addView(infoTop)
        dateText = textView(ctx, if (wide) 9.5f else 8f, palette.textMuted, maxLines = 1).apply {
            gravity = Gravity.END
        }
        info.addView(dateText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        topBar.addView(info, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ctx.dpInt(44)))

        // Gold hairline (2dp, full width).
        column.addView(View(ctx).apply {
            background = androidx.core.content.res.ResourcesCompat.getDrawable(resources, com.volt.autoscan.R.drawable.bg_gold_hairline, null)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ctx.dpInt(2)))

        // ---- Body --------------------------------------------------------------------------
        bodyFrame = FrameLayout(ctx).apply {
            clipChildren = false
            clipToPadding = false
        }
        column.addView(bodyFrame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        if (wide) buildWideBody(ctx, bodyFrame) else buildCompactBody(ctx, bodyFrame)

        // Alert / informational banner overlay (hidden unless needed).
        bannerBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setPadding(ctx.dpInt(12), ctx.dpInt(8), ctx.dpInt(12), ctx.dpInt(8))
            elevation = ctx.dp(6f)
        }
        bannerText = textView(ctx, 11.5f, palette.textPrimary, bold = true, maxLines = 2)
        bannerText.ellipsize = TextUtils.TruncateAt.END
        bannerBox.addView(bannerText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        bodyFrame.addView(bannerBox, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP).apply {
            marginStart = ctx.dpInt(16)
            marginEnd = ctx.dpInt(16)
            topMargin = ctx.dpInt(8)
        })

        // Trip summary overlay (Royal Gold, ~8s auto-dismiss).
        summaryCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.dpInt(18), ctx.dpInt(16), ctx.dpInt(18), ctx.dpInt(14))
            visibility = View.GONE
            elevation = ctx.dp(10f)
            setOnClickListener { dismissTripSummary() }
        }
        dashboardRoot.addView(summaryCard, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER,
        ).apply {
            marginStart = ctx.dpInt(24)
            marginEnd = ctx.dpInt(24)
        })

        built = true
        lastBackgroundKey = null
        renderChromeStatic()
        render()
        updatePulse()
    }

    private fun buildWideBody(ctx: Context, parent: FrameLayout) {
        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        parent.addView(content)

        // HeroFuelEconomyCard: 3 zones (28 / 44 / 28), margins 16dp, min height 230dp.
        val hero = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            background = androidx.core.content.res.ResourcesCompat.getDrawable(resources, com.volt.autoscan.R.drawable.bg_glass_hero, null)
            minimumHeight = ctx.dpInt(230)
            isBaselineAligned = false
            setPadding(ctx.dpInt(6), ctx.dpInt(6), ctx.dpInt(6), ctx.dpInt(8))
            clipChildren = false
        }
        content.addView(hero, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
            marginStart = ctx.dpInt(16)
            marginEnd = ctx.dpInt(16)
            topMargin = ctx.dpInt(16)
            bottomMargin = ctx.dpInt(10)
        })

        val arcZone = FrameLayout(ctx).apply { clipChildren = false }
        arcView = AverageEconomyArcView(ctx).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        arcZone.addView(arcView)
        hero.addView(arcZone, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.28f))

        val center = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.dpInt(2), ctx.dpInt(4), ctx.dpInt(2), ctx.dpInt(2))
        }
        scaleView = FuelEconomyScaleView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        center.addView(scaleView)
        center.addView(buildSplitCard(ctx, 76), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ctx.dpInt(76)).apply {
            topMargin = ctx.dpInt(4)
        })
        hero.addView(center, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.44f))

        val carZone = FrameLayout(ctx).apply { clipChildren = false }
        carView = HeroCarShowcaseView(ctx).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        carZone.addView(carView)
        hero.addView(carZone, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.28f))

        // TelemetryStripRow: 80dp, 4 equal glass cards, gap 12dp.
        val strip = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
        }
        content.addView(strip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ctx.dpInt(80)).apply {
            marginStart = ctx.dpInt(16)
            marginEnd = ctx.dpInt(16)
            bottomMargin = ctx.dpInt(12)
        })
        tripCard = createTelemetryCard(ctx, "Current Trip", RoyalIconKind.PIN, RoyalIconKind.PIN.let { 0xFF38BDF8.toInt() }, 18f)
        fuelCard = createTelemetryCard(ctx, "Fuel Consumed", RoyalIconKind.DROP, 0xFF38BDF8.toInt(), 18f)
        rpmCard = createTelemetryCard(ctx, "Engine RPM", RoyalIconKind.RPM, 0xFFF8D568.toInt(), 18f)
        coolantCard = createTelemetryCard(ctx, "Coolant Temp", RoyalIconKind.COOLANT, 0xFF38BDF8.toInt(), 18f)
        val cards = listOf(tripCard, fuelCard, rpmCard, coolantCard)
        for ((i, item) in cards.withIndex()) {
            strip.addView(item.card, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                if (i > 0) marginStart = ctx.dpInt(6)
                if (i < cards.lastIndex) marginEnd = ctx.dpInt(6)
            })
        }
    }

    private fun buildCompactBody(ctx: Context, parent: FrameLayout) {
        val scroll = ScrollView(ctx).apply {
            isFillViewport = true
            clipToPadding = false
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        parent.addView(scroll)
        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, ctx.dpInt(14))
        }
        scroll.addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // Stacked hero top row: Arc 52% / Car 48%.
        val heroTop = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            background = androidx.core.content.res.ResourcesCompat.getDrawable(resources, com.volt.autoscan.R.drawable.bg_glass_hero, null)
            isBaselineAligned = false
            setPadding(ctx.dpInt(4), ctx.dpInt(4), ctx.dpInt(4), ctx.dpInt(4))
        }
        content.addView(heroTop, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ctx.dpInt(214)).apply {
            marginStart = ctx.dpInt(12)
            marginEnd = ctx.dpInt(12)
            topMargin = ctx.dpInt(10)
        })
        val arcZone = FrameLayout(ctx)
        arcView = AverageEconomyArcView(ctx).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        arcZone.addView(arcView)
        heroTop.addView(arcZone, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.52f))
        val carZone = FrameLayout(ctx)
        carView = HeroCarShowcaseView(ctx).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        carZone.addView(carView)
        heroTop.addView(carZone, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.48f))

        // FuelEconomyScale.
        val scaleCard = FrameLayout(ctx).apply {
            background = androidx.core.content.res.ResourcesCompat.getDrawable(resources, com.volt.autoscan.R.drawable.bg_glass_card, null)
            setPadding(ctx.dpInt(4), ctx.dpInt(2), ctx.dpInt(4), ctx.dpInt(2))
        }
        scaleView = FuelEconomyScaleView(ctx).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        scaleCard.addView(scaleView)
        content.addView(scaleCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ctx.dpInt(148)).apply {
            marginStart = ctx.dpInt(12)
            marginEnd = ctx.dpInt(12)
            topMargin = ctx.dpInt(10)
        })

        // Split Range / Instant card.
        content.addView(buildSplitCard(ctx, 78), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ctx.dpInt(78)).apply {
            marginStart = ctx.dpInt(12)
            marginEnd = ctx.dpInt(12)
            topMargin = ctx.dpInt(10)
        })

        // 2x2 telemetry grid, ~82dp rows.
        tripCard = createTelemetryCard(ctx, "Current Trip", RoyalIconKind.PIN, 0xFF38BDF8.toInt(), 16f)
        fuelCard = createTelemetryCard(ctx, "Fuel Consumed", RoyalIconKind.DROP, 0xFF38BDF8.toInt(), 16f)
        rpmCard = createTelemetryCard(ctx, "Engine RPM", RoyalIconKind.RPM, 0xFFF8D568.toInt(), 16f)
        coolantCard = createTelemetryCard(ctx, "Coolant Temp", RoyalIconKind.COOLANT, 0xFF38BDF8.toInt(), 16f)
        val rows = listOf(listOf(tripCard, fuelCard), listOf(rpmCard, coolantCard))
        for ((rowIndex, rowCards) in rows.withIndex()) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                isBaselineAligned = false
            }
            content.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ctx.dpInt(82)).apply {
                marginStart = ctx.dpInt(12)
                marginEnd = ctx.dpInt(12)
                topMargin = ctx.dpInt(10)
                if (rowIndex == rows.lastIndex) bottomMargin = ctx.dpInt(4)
            })
            for ((i, card) in rowCards.withIndex()) {
                row.addView(card.card, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (i == 0) marginEnd = ctx.dpInt(6) else marginStart = ctx.dpInt(6)
                })
            }
        }
    }

    /** Split glass sub-card: Driving Range (blue highway icon) + Instant Economy (gold pump icon). */
    private fun buildSplitCard(ctx: Context, heightDp: Int): LinearLayout {
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            background = androidx.core.content.res.ResourcesCompat.getDrawable(resources, com.volt.autoscan.R.drawable.bg_glass_subcard, null)
            isBaselineAligned = false
            minimumHeight = ctx.dpInt(heightDp)
        }
        fun half(title: String, iconKind: RoyalIconKind, tint: Int): Triple<LinearLayout, RoyalIconView, Triple<TextView, TextView, TextView>> {
            val halfRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(ctx.dpInt(8), ctx.dpInt(4), ctx.dpInt(4), ctx.dpInt(4))
            }
            val icon = RoyalIconView(ctx).apply { setIcon(iconKind, tint, tint) }
            halfRow.addView(icon, LinearLayout.LayoutParams(ctx.dpInt(24), ctx.dpInt(24)).apply { marginEnd = ctx.dpInt(7) })
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            val titleView = textView(ctx, 9.5f, 0xFFCBD5E1.toInt(), maxLines = 1).apply { text = title }
            val valueView = textView(ctx, 15.5f, 0xFFFFFFFF.toInt(), bold = true, maxLines = 1).apply {
                fontFeatureSettings = "tnum"
                ellipsize = TextUtils.TruncateAt.END
            }
            val subView = textView(ctx, 8.5f, 0xFF94A3B8.toInt(), maxLines = 1).apply {
                visibility = View.GONE
                ellipsize = TextUtils.TruncateAt.END
            }
            col.addView(titleView)
            col.addView(valueView)
            col.addView(subView)
            halfRow.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            return Triple(halfRow, icon, Triple(titleView, valueView, subView))
        }
        val range = half("Driving Range", RoyalIconKind.RANGE, 0xFF38BDF8.toInt())
        rangeTitle = range.third.first
        rangeValue = range.third.second
        rangeIcon = range.second
        val instant = half("Instant Economy", RoyalIconKind.PUMP, 0xFFF8D568.toInt())
        instantTitle = instant.third.first
        instantValue = instant.third.second
        instantSub = instant.third.third
        instantIcon = instant.second

        card.addView(range.first, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        card.addView(View(ctx).apply { setBackgroundColor(ColorUtils.setAlphaComponent(0xFF2E4E7E.toInt(), 150)) },
            LinearLayout.LayoutParams(ctx.dpInt(1), ViewGroup.LayoutParams.MATCH_PARENT).apply {
                topMargin = ctx.dpInt(10); bottomMargin = ctx.dpInt(10)
            })
        card.addView(instant.first, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        return card
    }

    private fun createTelemetryCard(ctx: Context, label: String, iconKind: RoyalIconKind, tint: Int, valueSp: Float): TelemetryCard {
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = androidx.core.content.res.ResourcesCompat.getDrawable(resources, com.volt.autoscan.R.drawable.bg_glass_card, null)
            setPadding(ctx.dpInt(12), ctx.dpInt(8), ctx.dpInt(10), ctx.dpInt(8))
            minimumHeight = ctx.dpInt(78)
        }
        val iconWrap = FrameLayout(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ColorUtils.setAlphaComponent(tint, 26))
                setStroke(ctx.dpInt(1), ColorUtils.setAlphaComponent(tint, 70))
            }
        }
        val icon = RoyalIconView(ctx).apply { setIcon(iconKind, tint, tint) }
        iconWrap.addView(icon, FrameLayout.LayoutParams(ctx.dpInt(20), ctx.dpInt(20), Gravity.CENTER))
        card.addView(iconWrap, LinearLayout.LayoutParams(ctx.dpInt(36), ctx.dpInt(36)).apply { marginEnd = ctx.dpInt(9) })
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val labelView = textView(ctx, 10f, 0xFFCBD5E1.toInt(), maxLines = 1).apply {
            text = label
            ellipsize = TextUtils.TruncateAt.END
        }
        val valueView = textView(ctx, valueSp, 0xFFFFFFFF.toInt(), bold = true, maxLines = 1).apply {
            text = "--"
            fontFeatureSettings = "tnum"
            ellipsize = TextUtils.TruncateAt.END
        }
        col.addView(labelView)
        col.addView(valueView)
        card.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return TelemetryCard(card, icon, iconWrap, labelView, valueView)
    }

    private fun textView(ctx: Context, sp: Float, color: Int, bold: Boolean = false, maxLines: Int = 1): TextView =
        TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            setTextColor(color)
            if (bold) typeface = Typeface.create("sans-serif", Typeface.BOLD)
            this.maxLines = maxLines
            includeFontPadding = false
        }

    // ---------------------------------------------------------------------------------------
    // Rendering
    // ---------------------------------------------------------------------------------------
    private fun renderChromeStatic() {
        val ctx = requireContext()
        connDot.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF64748B.toInt()) }
        connBox.minimumHeight = ctx.dpInt(44)
        vehiclePill.minimumHeight = ctx.dpInt(38)
    }

    private fun renderClock() {
        if (!built) return
        val now = Date()
        clockText.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(now)
        dateText.text = SimpleDateFormat("EEE, d MMM", Locale.getDefault()).format(now)
    }

    private fun render() {
        if (!built) return
        val ctx = requireContext()
        val p = palette
        val demo = settings.demoMode
        val eff = if (demo) AppSettings() else settings
        val live = demo || sessionState is SessionState.Monitoring
        val now = System.currentTimeMillis()

        // Background gradient (allocated only when palette changes).
        val bgKey = "${p.name}:${p.accent}"
        if (bgKey != lastBackgroundKey) {
            lastBackgroundKey = bgKey
            dashboardRoot.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(p.gradientTop, p.gradientMid, p.gradientBottom),
            )
        }

        // ---- Active vehicle display (demo shows the garage vehicle for context only) -------
        val activeVehicle = vehicles.firstOrNull { it.id == activeVehicleId }
        val displayBrand = when {
            activeVehicle != null && (activeVehicle.brand.isNotBlank() || activeVehicle.model.isNotBlank()) -> activeVehicle.brand
            activeVehicle != null -> activeVehicle.name.substringBefore(' ')
            else -> "Hyundai"
        }
        val displayModel = when {
            activeVehicle != null && (activeVehicle.brand.isNotBlank() || activeVehicle.model.isNotBlank()) -> activeVehicle.model
            activeVehicle != null -> activeVehicle.name.substringAfter(' ', "")
            else -> "i20"
        }
        val displayYear = activeVehicle?.modelYear ?: 2020
        val displayFuelKind = if (activeVehicle != null) activeVehicle.fuelKind else VehicleFuelKind.PETROL.name
        val vehicleLabel = buildString {
            val b = displayBrand.trim()
            val m = displayModel.trim()
            if (m.isNotEmpty() && b.isNotEmpty() && !m.startsWith(b, ignoreCase = true)) append("$b $m")
            else if (m.isNotEmpty()) append(m)
            else if (b.isNotEmpty()) append(b)
            else append("Hyundai i20")
        }
        vehicleName.text = vehicleLabel
        vehicleName.setTextColor(p.textPrimary)
        demoBadge.visibility = if (demo) View.VISIBLE else View.GONE
        demoBadge.setTextColor(p.accent)
        vehiclePill.contentDescription = "Active vehicle $vehicleLabel. Tap to switch or manage vehicles."

        // ---- TopStatusBar: connection indicator / outside temp / clock --------------------
        val (dotColor, title, sub) = when {
            demo -> Triple(p.accent, "DEMO · SIMULATED", "Simulated telemetry · Tap to connect")
            else -> when (val s = sessionState) {
                SessionState.Disconnected -> Triple(0xFF64748B.toInt(), "Not connected", "Offline · Tap to connect")
                is SessionState.Connecting -> Triple(0xFFF59E0B.toInt(), "Connecting…", s.name + " · Tap to connect")
                is SessionState.Initializing -> Triple(0xFFF59E0B.toInt(), "Connecting…", s.name + " · initialising · Tap to connect")
                is SessionState.Discovering -> Triple(0xFFF59E0B.toInt(), "Connecting…", s.name + " · discovering · Tap to connect")
                is SessionState.Monitoring -> {
                    val transport = when (s.target) {
                        is AdapterTarget.BluetoothClassic -> "Bluetooth Classic"
                        is AdapterTarget.Ble -> "BLE"
                        is AdapterTarget.WifiTcp -> "Wi-Fi TCP"
                        is AdapterTarget.UsbSerial -> "USB Serial"
                        null -> "OBD-II"
                    }
                    Triple(p.ok, "Connected", "${s.name} · $transport · Tap to connect")
                }
                is SessionState.Reconnecting -> Triple(0xFFF59E0B.toInt(), "Reconnecting…", s.name + " · Tap to connect")
                is SessionState.Failed -> Triple(0xFF64748B.toInt(), "Connection failed", s.name + " · Tap to connect")
            }
        }
        (connDot.background as? GradientDrawable)?.setColor(dotColor)
        connTitle.text = title
        connTitle.setTextColor(if (demo) p.accent else if (sessionState is SessionState.Monitoring && !demo) p.ok else p.textPrimary)
        connSub.text = sub
        connSub.setTextColor(p.textSecondary)
        connBox.background = GradientDrawable().apply {
            cornerRadius = ctx.dp(12f)
            setColor(ColorUtils.setAlphaComponent(p.surface, if (demo) 200 else 120))
            setStroke(ctx.dpInt(1), ColorUtils.setAlphaComponent(if (demo) p.accent else p.glassBorder, 120))
        }
        connBox.contentDescription = "Connection: $title, $sub"
        val connecting = !demo && (sessionState is SessionState.Connecting || sessionState is SessionState.Initializing ||
            sessionState is SessionState.Discovering || sessionState is SessionState.Reconnecting)
        if (connecting) startPulse() else stopPulse()

        val usable = TelemetryMapper.usable(if (demo) DemoTelemetry.measurements(now) else measurements, now)
        val outsideC = when {
            demo -> DemoTelemetry.OUTSIDE_C
            live -> usable.value(PID_AMBIENT_TEMP)
            else -> null
        }
        tempText.text = if (outsideC != null && outsideC.isFinite()) String.format(Locale.US, "%.0f°C", outsideC) else "--°C"
        tempText.setTextColor(if (outsideC != null && live) p.textPrimary else p.textMuted)
        tempText.contentDescription = if (outsideC != null) "Outside air temperature" else "Outside air temperature unavailable"
        clockText.setTextColor(p.textPrimary)
        dateText.setTextColor(p.textMuted)
        renderClock()

        // ---- Common validated readings ---------------------------------------------------
        val speedKph = if (demo) 42.0 else if (live) usable.value(TelemetryMapper.PID_SPEED) else null
        val rpm = when {
            demo -> DemoTelemetry.RPM
            live -> usable.value(TelemetryMapper.PID_RPM)
            else -> null
        }
        val coolantC = when {
            demo -> DemoTelemetry.COOLANT_C
            live -> usable.value(TelemetryMapper.PID_COOLANT)
            else -> null
        }

        // Average economy (same value for the arc and the scale fill/marker).
        val avgKmPerL = when {
            demo -> DemoTelemetry.AVG_KM_PER_L
            live -> activeTrip?.avgKmPerL()?.takeIf { it.isFinite() && it > 0.0 }
                ?: fuelUi.kmPerL?.takeIf { it.isFinite() && it > 0.0 && fuelUi.telemetryFresh && !fuelUi.fuel.idle }
            else -> null
        }
        val maxScale = eff.economyScaleMaxKmPerL.takeIf { it.isFinite() && it in 10.0..100.0 } ?: 50.0
        arcView.render(avgKmPerL, p, maxScale)
        scaleView.render(avgKmPerL, maxScale, p)

        // Driving range: only with valid PID 012F level + reliable consumption info.
        val rangeKm = when {
            demo -> DemoTelemetry.RANGE_KM
            live -> FuelCalculator.remainingRangeKm(
                fuelLevelPercent = fuelUi.fuelLevelPercent,
                tankCapacityL = eff.tankCapacityL,
                liveKmPerL = fuelUi.kmPerL?.takeIf { fuelUi.telemetryFresh && !fuelUi.fuel.idle },
                tripDistanceKm = activeTrip?.distanceKm,
                tripFuelUsedL = activeTrip?.fuelUsedL,
                tripCost = activeTrip?.estimatedCost,
                fuelPricePerLitre = eff.fuelPricePerLitre,
            )
            else -> null
        }
        rangeValue.text = if (rangeKm != null && rangeKm.isFinite()) String.format(Locale.US, "%.0f km", rangeKm) else "--"
        rangeTitle.setTextColor(p.textSecondary)
        rangeValue.setTextColor(if (rangeKm != null) p.textPrimary else p.textMuted)
        rangeIcon.setIcon(RoyalIconKind.RANGE, p.sapphireBright, p.sapphire)

        // Instant economy / idle burn.
        val idle = speedKph != null && speedKph <= 2.0
        val instantLph = if (!demo && live && idle && fuelUi.telemetryFresh && fuelUi.fuel.available) {
            fuelUi.fuel.litresPerHour ?: fuelUi.smoothedLph
        } else null
        val instantKmPerL = if (!demo && live && !idle && fuelUi.telemetryFresh && !fuelUi.fuel.idle) {
            fuelUi.kmPerL?.takeIf { it.isFinite() && it > 0.0 && it <= 60.0 }
        } else null
        instantTitle.text = if (!demo && live && idle) "Idle Burn" else "Instant Economy"
        instantTitle.setTextColor(p.textSecondary)
        when {
            !demo && live && idle && instantLph != null -> {
                instantValue.text = String.format(Locale.US, "%.2f L/h", instantLph)
                instantValue.setTextColor(p.textPrimary)
                instantSub.visibility = View.VISIBLE
                instantSub.text = "Speed ≤ 2 km/h"
            }
            !demo && live && idle -> {
                instantValue.text = "-- L/h"
                instantValue.setTextColor(p.textMuted)
                instantSub.visibility = View.VISIBLE
                instantSub.text = "Speed ≤ 2 km/h"
            }
            instantKmPerL != null -> {
                instantValue.text = String.format(Locale.US, "%.1f km/L", instantKmPerL)
                instantValue.setTextColor(p.textPrimary)
                instantSub.visibility = View.GONE
            }
            else -> {
                instantValue.text = "-- km/L"
                instantValue.setTextColor(p.textMuted)
                instantSub.visibility = View.GONE
            }
        }
        instantIcon.setIcon(RoyalIconKind.PUMP, p.accent, p.accent)

        // Vehicle showcase artwork (offline original Canvas; local garage photo optional).
        val bodyStyle = catalogueBundle?.bodyStyleFor(displayBrand, displayModel)
        carView.render(
            brand = displayBrand,
            model = displayModel,
            modelYear = displayYear,
            bodyStyleHint = bodyStyle,
            fuelKind = displayFuelKind,
            localPhotoUri = if (demo) null else activeVehicle?.localPhotoUri,
            palette = p,
        )

        // ---- Telemetry strip -------------------------------------------------------------
        val tripKm = when {
            demo -> DemoTelemetry.TRIP_DISTANCE_KM
            live -> activeTrip?.distanceKm
            else -> null
        }
        val fuelUsedL = when {
            demo -> DemoTelemetry.FUEL_CONSUMED_L
            live -> activeTrip?.fuelUsedL
            else -> null
        }
        val verifiedWarn = eff.verifiedCoolantWarnC
        val verifiedCrit = eff.verifiedCoolantCriticalC
        val verifiedRedline = eff.verifiedRedlineRpm
        val coolantVerifiedWarn = live && coolantC != null && verifiedWarn != null && coolantC >= verifiedWarn
        val coolantVerifiedCritical = live && coolantC != null && verifiedCrit != null && coolantC >= verifiedCrit
        val coolantColor = when {
            !live || coolantC == null -> p.textMuted
            coolantVerifiedCritical -> p.critical
            coolantVerifiedWarn -> p.warning
            else -> p.textPrimary
        }
        val rpmColor = when {
            !live || rpm == null -> p.textMuted
            verifiedRedline != null && rpm > verifiedRedline -> p.critical
            else -> p.textPrimary
        }
        bindTelemetry(tripCard, if (tripKm != null && tripKm.isFinite()) String.format(Locale.US, "%.1f km", tripKm) else "--", if (tripKm != null) p.textPrimary else p.textMuted, p.sapphire)
        bindTelemetry(fuelCard, if (fuelUsedL != null && fuelUsedL.isFinite()) String.format(Locale.US, "%.1f L", fuelUsedL) else "--", if (fuelUsedL != null) p.textPrimary else p.textMuted, p.sapphire)
        bindTelemetry(rpmCard, if (rpm != null && rpm.isFinite()) String.format(Locale.US, "%.0f rpm", rpm) else "--", rpmColor, if (rpmColor == p.critical) p.critical else p.accent)
        bindTelemetry(coolantCard, if (coolantC != null && coolantC.isFinite()) String.format(Locale.US, "%.0f °C", coolantC) else "--", coolantColor, if (coolantColor == p.critical) p.critical else if (coolantColor == p.warning) p.warning else p.sapphire)

        // ---- Alerts & informational coolant notice ---------------------------------------
        renderBanner(p, live, demo, coolantC, verifiedWarn, alerts)
    }

    private fun bindTelemetry(card: TelemetryCard, value: String, valueColor: Int, tint: Int) {
        card.value.text = value
        card.value.setTextColor(valueColor)
        card.icon.setIcon(
            when (card) {
                tripCard -> RoyalIconKind.PIN
                fuelCard -> RoyalIconKind.DROP
                rpmCard -> RoyalIconKind.RPM
                coolantCard -> RoyalIconKind.COOLANT
                else -> RoyalIconKind.GAUGE
            },
            tint, tint,
        )
        card.label.setTextColor(palette.textSecondary)
        (card.iconWrap.background as? GradientDrawable)?.let {
            it.setColor(ColorUtils.setAlphaComponent(tint, 26))
            it.setStroke(requireContext().dpInt(1), ColorUtils.setAlphaComponent(tint, 70))
        }
        card.card.contentDescription = "${card.label.text}: $value"
    }

    private fun renderBanner(
        p: VoltPalette,
        live: Boolean,
        demo: Boolean,
        coolantC: Double?,
        verifiedWarn: Int?,
        alerts: List<ActiveAlert>,
    ) {
        val worst = if (demo) null else alerts.firstOrNull()
        val ctx = requireContext()
        if (worst != null && dismissedAlertKey != worst.key) {
            val color = if (worst.level == AlertLevel.CRITICAL) p.critical else p.warning
            val extra = if (alerts.size > 1) "  (+${alerts.size - 1} more)" else ""
            bannerText.text = "${worst.title}: ${worst.message}$extra · Tap for alerts"
            bannerText.setTextColor(color)
            bannerBox.background = GradientDrawable().apply {
                cornerRadius = ctx.dp(12f)
                setColor(ColorUtils.setAlphaComponent(p.surface, 240))
                setStroke(ctx.dpInt(1), color)
            }
            bannerBox.visibility = View.VISIBLE
            bannerBox.setOnClickListener {
                dismissedAlertKey = worst.key
                (activity as? MainActivity)?.openNotifications()
                render()
            }
            return
        }
        // Unverified, elevated coolant is informational only — never a confirmed fault.
        if (live && !demo && coolantC != null && coolantC >= 100.0 && verifiedWarn == null) {
            bannerText.text = "Coolant elevated — verify vehicle spec · Tap for Garage"
            bannerText.setTextColor(p.sapphire)
            bannerBox.background = GradientDrawable().apply {
                cornerRadius = ctx.dp(12f)
                setColor(ColorUtils.setAlphaComponent(p.surface, 235))
                setStroke(ctx.dpInt(1), ColorUtils.setAlphaComponent(p.sapphire, 180))
            }
            bannerBox.visibility = View.VISIBLE
            bannerBox.setOnClickListener { (activity as? MainActivity)?.openGarage() }
            return
        }
        bannerBox.visibility = View.GONE
    }

    // ---------------------------------------------------------------------------------------
    // Connection pulse (paused when hidden/backgrounded)
    // ---------------------------------------------------------------------------------------
    private fun startPulse() {
        if (!started || pulseAnimator?.isStarted == true) return
        pulseAnimator = ValueAnimator.ofFloat(1f, 0.35f).apply {
            duration = 700L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            addUpdateListener { if (built) connDot.alpha = it.animatedValue as Float }
            start()
        }
    }

    private fun stopPulse() {
        pulseAnimator?.cancel()
        pulseAnimator = null
        if (built) connDot.alpha = 1f
    }

    private fun updatePulse() {
        if (!built) return
        val connecting = !settings.demoMode && (sessionState is SessionState.Connecting ||
            sessionState is SessionState.Initializing || sessionState is SessionState.Discovering ||
            sessionState is SessionState.Reconnecting)
        if (connecting) startPulse() else stopPulse()
    }

    // ---------------------------------------------------------------------------------------
    // Vehicle switcher (never speed-locked)
    // ---------------------------------------------------------------------------------------
    private fun showVehicleSwitcher() {
        val activity = activity ?: return
        val host = DialogHost(activity)
        host.show(palette, "Switch vehicle", wide = true, actions = listOf(DialogAction("Close", true))) { c ->
            c.addView(Ui.body(activity, palette, "The current session is saved to the previous vehicle before the selected vehicle's trips, scans and settings are loaded. Data is never mixed between vehicles.", 12f, palette.textSecondary))
            for (v in vehicles.sortedBy { it.id }) {
                c.addView(Ui.wideButton(activity, palette, vehicleLabel(v), primary = v.id == activeVehicleId) {
                    if (v.id == activeVehicleId) {
                        host.message(palette, "Already active", "${v.name} is already the active vehicle.", listOf(DialogAction("Close", true)))
                    } else {
                        viewLifecycleOwner.lifecycleScope.launch {
                            val ok = graph.repository.setActiveVehicle(v.id)
                            if (ok) {
                                graph.coordinator.reloadActiveVehicle()
                                host.message(palette, "Vehicle switched", "Active vehicle: ${v.name}. Existing data for other vehicles is unchanged.", listOf(DialogAction("Close", true)))
                            }
                        }
                    }
                })
            }
            c.addView(Ui.wideButton(activity, palette, "Manage vehicles / add new…", primary = false) {
                (activity as? MainActivity)?.openGarage()
            })
        }
    }

    private fun vehicleLabel(v: VehicleEntity): String = buildString {
        if (v.brand.isNotBlank() || v.model.isNotBlank()) {
            append(if (v.modelYear > 0) "${v.modelYear} " else "")
            append(listOf(v.brand, v.model).filter { it.isNotBlank() }.joinToString(" "))
        } else append(v.name)
        val kind = VehicleFuelKind.from(v.fuelKind)
        append(" · ${if (kind == VehicleFuelKind.PETROL) "${v.fuelBlend} " else ""}${kind.label}")
    }

    // ---------------------------------------------------------------------------------------
    // Post-drive Trip Summary (shown only after durable Room persistence, ~8s auto-dismiss)
    // ---------------------------------------------------------------------------------------
    private fun onTripSummary(trip: CompletedTrip?) {
        summaryTrip = trip
        summaryClearJob?.cancel()
        summaryClearJob = null
        val card = summaryCard
        if (trip == null || card == null || !built || settings.demoMode) {
            card?.visibility = View.GONE
            return
        }
        val ctx = requireContext()
        val p = palette
        card.removeAllViews()
        card.background = GradientDrawable().apply {
            cornerRadius = ctx.dp(18f)
            setColor(p.surface)
            setStroke(ctx.dpInt(2), p.accent)
        }
        val title = textView(ctx, 12f, p.accent, bold = true, maxLines = 1).apply {
            text = "ROYAL GOLD TRIP SUMMARY" + if (trip.status == TripStatus.INTERRUPTED) " · INTERRUPTED" else ""
            letterSpacing = 0.08f
        }
        card.addView(title)
        val eff = if (settings.demoMode) AppSettings() else settings
        fun row(label: String, value: String) {
            val r = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            r.addView(textView(ctx, 12.5f, p.textSecondary, maxLines = 1).apply { text = label },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            r.addView(textView(ctx, 14.5f, p.textPrimary, bold = true, maxLines = 1).apply {
                text = value
                fontFeatureSettings = "tnum"
                gravity = Gravity.END
            })
            card.addView(r, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ctx.dpInt(6)
            })
        }
        row("Distance", String.format(Locale.US, "%.2f km", trip.distanceKm))
        row("Duration", formatDuration(trip.durationSec))
        row("Average", trip.avgKmPerL?.let { String.format(Locale.US, "%.1f km/L", it) } ?: "-- km/L")
        row("Fuel used", String.format(Locale.US, "%.2f L", trip.fuelUsedL))
        row("Trip cost", if (trip.estimatedCost > 0.0) String.format(Locale.US, "%s%.2f", eff.currencySymbol, trip.estimatedCost) else "--")
        card.addView(textView(ctx, 10.5f, p.textSecondary, maxLines = 1).apply {
            text = "Tap to dismiss · saved automatically to History"
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = ctx.dpInt(10)
        })
        card.visibility = View.VISIBLE
        summaryClearJob = viewLifecycleOwner.lifecycleScope.launch {
            delay(8_000L)
            dismissTripSummary()
        }
    }

    private fun dismissTripSummary() {
        summaryClearJob?.cancel()
        summaryClearJob = null
        summaryCard?.visibility = View.GONE
        if (summaryTrip != null) {
            summaryTrip = null
            graph.coordinator.clearTripSummary()
        }
    }

    private fun formatDuration(seconds: Double): String {
        val total = seconds.coerceAtLeast(0.0).toLong()
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
    }

    companion object {
        /** PID 0x46 = ambient air temperature (never PID 0x0F intake air temperature). */
        const val PID_AMBIENT_TEMP = 0x46
    }
}
