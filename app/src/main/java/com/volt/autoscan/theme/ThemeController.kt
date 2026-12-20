package com.volt.autoscan.theme

import com.volt.autoscan.AccentChoice
import com.volt.autoscan.ThemeMode
import com.volt.autoscan.store.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Owns the active palette. Switching modes is always allowed (even while driving). In STEALTH
 * mode, [wake] temporarily restores full night contrast for alerts; if the condition persists the
 * coordinator calls wake again so the display stays awake until the alert clears.
 */
class ThemeController(
    private val store: SettingsStore,
    private val scope: CoroutineScope,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val wakeDurationMs: Long = 15_000L,
) {
    private val lock = Any()
    private val _palette = MutableStateFlow(
        paletteFor(store.settings.value.themeMode, store.settings.value.accentChoice, awake = false)
    )
    val palette: StateFlow<VoltPalette> = _palette.asStateFlow()

    private val _stealthAwake = MutableStateFlow(false)
    val stealthAwake: StateFlow<Boolean> = _stealthAwake.asStateFlow()

    private var wakeJob: Job? = null
    private var lastWakeAtMs: Long = 0L
    private var generation: Long = 0L
    private var lastMode: ThemeMode? = null
    private var lastAccent: AccentChoice? = null

    init {
        scope.launch {
            store.settings.collect { s ->
                synchronized(lock) {
                    if (s.themeMode == lastMode && s.accentChoice == lastAccent) return@synchronized
                    lastMode = s.themeMode
                    lastAccent = s.accentChoice
                    generation++
                    wakeJob?.cancel()
                    wakeJob = null
                    _stealthAwake.value = false
                    _palette.value = paletteFor(s.themeMode, s.accentChoice, awake = false)
                }
            }
        }
    }

    val mode: ThemeMode get() = store.settings.value.themeMode

    fun setMode(mode: ThemeMode) {
        store.setThemeMode(mode)
    }

    fun cycleMode(): ThemeMode {
        val next = when (store.settings.value.themeMode) {
            ThemeMode.NIGHT -> ThemeMode.DAY
            ThemeMode.DAY -> ThemeMode.STEALTH
            ThemeMode.STEALTH -> ThemeMode.NIGHT
        }
        setMode(next)
        return next
    }

    /** Called for WARNING/CRITICAL alerts. No-op outside STEALTH. Throttled so it does not spam. */
    fun wake(reason: String = "") {
        synchronized(lock) {
            if (store.settings.value.themeMode != ThemeMode.STEALTH) return
            val now = clock()
            if (_stealthAwake.value && now - lastWakeAtMs < 5_000L) return
            lastWakeAtMs = now
            _stealthAwake.value = true
            val accent = store.settings.value.accentChoice
            _palette.value = VoltPalette.baseFor(ThemeMode.NIGHT, accent)
            wakeJob?.cancel()
            val token = ++generation
            wakeJob = scope.launch {
                delay(wakeDurationMs)
                synchronized(lock) {
                    if (token == generation && store.settings.value.themeMode == ThemeMode.STEALTH) {
                        _stealthAwake.value = false
                        _palette.value = paletteFor(ThemeMode.STEALTH, store.settings.value.accentChoice, awake = false)
                    }
                }
            }
        }
    }

    private fun paletteFor(mode: ThemeMode, accent: AccentChoice, awake: Boolean): VoltPalette = when (mode) {
        ThemeMode.STEALTH -> if (awake) VoltPalette.baseFor(ThemeMode.NIGHT, accent) else VoltPalette.baseFor(mode, accent)
        else -> VoltPalette.baseFor(mode, accent)
    }
}
