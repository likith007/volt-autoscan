package com.volt.autoscan

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.volt.autoscan.theme.VoltPalette
import com.volt.autoscan.ui.Motion
import com.volt.autoscan.ui.ScanRadarView
import com.volt.autoscan.ui.Ui
import com.volt.autoscan.ui.dp
import com.volt.autoscan.ui.dpInt

/**
 * Lightweight branded launch screen. Shows the redesigned OBD-II radar mark with a restrained
 * sweep, then opens [MainActivity]. Motion is skipped/shortened when system animations are off
 * (reduced motion); navigation is single-shot and cleaned up on destroy.
 */
@SuppressLint("CustomSplashScreen")
class SplashActivity : AppCompatActivity() {
    private val handler = Handler(Looper.getMainLooper())
    private var navigated = false
    private var radar: ScanRadarView? = null
    private val navigateRunnable = Runnable { navigateToMain() }
    private var preDrawListener: ViewTreeObserver.OnPreDrawListener? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setupWindow()
        val p = VoltPalette.Night
        val animate = Motion.animationsEnabled(this)
        val dm = resources.displayMetrics
        val radarSize = minOf(dp(148f), dm.widthPixels * 0.36f, dm.heightPixels * 0.34f)
            .coerceAtLeast(minOf(dp(96f), dm.widthPixels * 0.24f))
        val wordmarkWidth = minOf(dp(196f), dm.widthPixels * 0.68f)
            .coerceAtLeast(minOf(dp(128f), dm.widthPixels * 0.42f))
        val wordmarkHeight = wordmarkWidth * (84f / 196f)

        val scroll = ScrollView(this).apply {
            setBackgroundResource(R.drawable.bg_splash)
            isFillViewport = true
            clipToPadding = false
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setPadding(dpInt(24), dpInt(24), dpInt(24), dpInt(24))
        }
        val basePadding = intArrayOf(column.paddingLeft, column.paddingTop, column.paddingRight, column.paddingBottom)
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            column.setPadding(
                basePadding[0] + bars.left, basePadding[1] + bars.top,
                basePadding[2] + bars.right, basePadding[3] + bars.bottom,
            )
            insets
        }
        radar = ScanRadarView(this).apply {
            layoutParams = LinearLayout.LayoutParams(radarSize.toInt(), radarSize.toInt())
            setActive(animate)
        }
        column.addView(radar)
        column.addView(android.view.View(this).apply {
            layoutParams = LinearLayout.LayoutParams(1, dpInt(14))
        })
        column.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_brand_wordmark)
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "VOLT AutoScan"
            layoutParams = LinearLayout.LayoutParams(wordmarkWidth.toInt(), wordmarkHeight.toInt())
        })
        column.addView(android.view.View(this).apply {
            layoutParams = LinearLayout.LayoutParams(1, dpInt(10))
        })
        column.addView(TextView(this).apply {
            text = getString(R.string.app_tagline)
            setTextColor(0xFF4EDCFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            letterSpacing = 0.14f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        column.addView(TextView(this).apply {
            text = "OBD-II Diagnostics & Vehicle Health"
            setTextColor(p.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dpInt(6)
            }
        })
        scroll.addView(column)
        setContentView(scroll)
        ViewCompat.requestApplyInsets(scroll)
        Ui.applyWindow(window, p)

        // Recreations (rotation / theme change) should not replay the splash pause. Otherwise start
        // the visible dwell only once the first frame is actually drawn, so a slow cold start
        // never skips the splash entirely.
        val delay = when {
            savedInstanceState != null -> 0L
            animate -> 1150L
            else -> 280L
        }
        if (delay == 0L) {
            handler.post(navigateRunnable)
        } else {
            val listener = object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    scroll.viewTreeObserver.removeOnPreDrawListener(this)
                    preDrawListener = null
                    handler.postDelayed(navigateRunnable, delay)
                    return true
                }
            }
            preDrawListener = listener
            scroll.viewTreeObserver.addOnPreDrawListener(listener)
        }
    }

    private fun setupWindow() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                @Suppress("DEPRECATION")
                layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
        }
    }

    private fun navigateToMain() {
        if (navigated || isFinishing || isDestroyed) return
        navigated = true
        radar?.setActive(false)
        startActivity(
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtras(intent)
            }
        )
        finish()
        if (Motion.animationsEnabled(this)) {
            @Suppress("DEPRECATION")
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(navigateRunnable)
        preDrawListener?.let { listener ->
            window.decorView.viewTreeObserver.removeOnPreDrawListener(listener)
        }
        preDrawListener = null
        radar?.setActive(false)
        super.onDestroy()
    }
}
