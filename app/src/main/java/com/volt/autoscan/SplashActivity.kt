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
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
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

        val root = FrameLayout(this).apply {
            setBackgroundResource(R.drawable.bg_splash)
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setPadding(dpInt(24), dpInt(24), dpInt(24), dpInt(24))
        }
        radar = ScanRadarView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dpInt(148), dpInt(148))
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
            layoutParams = LinearLayout.LayoutParams(dpInt(196), dpInt(84))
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
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        })
        column.addView(TextView(this).apply {
            text = "OBD-II Diagnostics & Vehicle Health"
            setTextColor(p.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dpInt(6)
                gravity = Gravity.CENTER_HORIZONTAL
            }
        })
        root.addView(column)
        setContentView(root)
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
                    root.viewTreeObserver.removeOnPreDrawListener(this)
                    preDrawListener = null
                    handler.postDelayed(navigateRunnable, delay)
                    return true
                }
            }
            preDrawListener = listener
            root.viewTreeObserver.addOnPreDrawListener(listener)
        }
    }

    private fun setupWindow() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.attributes = window.attributes.apply {
            @Suppress("DEPRECATION")
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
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
