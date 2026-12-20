package com.volt.autoscan.obdlink

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.volt.autoscan.AppGraph
import com.volt.autoscan.MainActivity
import com.volt.autoscan.R
import com.volt.autoscan.VoltApp
import com.volt.autoscan.obd.SessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground service of type connectedDevice that keeps OBD monitoring alive while the app is
 * not in the foreground. It is started only from foreground UI after the user connects, catches
 * start restrictions, and never claims a guarantee: Android may still stop it under OEM policies.
 */
class ObdMonitorService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observing = false
    private val graph: AppGraph get() = (application as VoltApp).graph
    private lateinit var manager: NotificationManager

    override fun onCreate() {
        super.onCreate()
        manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_MONITOR, "OBD monitoring", NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Ongoing connection status for the OBD-II adapter (no sound)"
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISCONNECT -> {
                graph.disconnectAdapter()
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
        }
        if (!graph.sessionManager.isDesiredConnected) {
            stopSelf()
            return START_NOT_STICKY
        }
        val notification = buildNotification(graph.sessionManager.state.value)
        val started = try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
            true
        } catch (e: Exception) {
            // SecurityException / ForegroundServiceStartNotAllowedException / OEM restriction.
            false
        }
        if (!started) {
            // Foreground execution was refused by Android/OEM policy. Fail closed so UI state
            // never claims monitoring is running and auto-reconnect is not kept on.
            runCatching { graph.onMonitorServiceUnavailable() }
            runCatching { stopForegroundCompat() }
            stopSelf()
            return START_NOT_STICKY
        }
        observeState()
        return START_STICKY
    }

    private fun stopForegroundCompat() {
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
    }

    private fun observeState() {
        if (observing) return
        observing = true
        serviceScope.launch {
            graph.sessionManager.state.collect { state ->
                if (!graph.sessionManager.isDesiredConnected && state is SessionState.Disconnected) {
                    stopForegroundCompat()
                    stopSelf()
                    return@collect
                }
                updateNotification(state)
            }
        }
    }

    private fun updateNotification(state: SessionState) {
        if (!BluetoothPermissions.hasNotifications(this)) {
            // Foreground notification still exists in the task manager; the drawer copy is hidden.
            return
        }
        try {
            NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, buildNotification(state))
        } catch (_: SecurityException) {
        }
    }

    private fun buildNotification(state: SessionState): Notification {
        val (title, text) = describe(state)
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val disconnectIntent = Intent(this, ObdMonitorService::class.java).apply { action = ACTION_DISCONNECT }
        val disconnectPi = PendingIntent.getService(
            this, 1, disconnectIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_MONITOR)
            .setSmallIcon(R.drawable.ic_stat_volt)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(contentIntent)
            .addAction(0, "Disconnect", disconnectPi)
            .build()
    }

    private fun describe(state: SessionState): Pair<String, String> = when (state) {
        is SessionState.Disconnected -> "VOLT AutoScan · Disconnected" to "No adapter connected"
        is SessionState.Connecting -> "VOLT AutoScan · Connecting" to "${state.name} (${state.address}) — ${state.stage.label}"
        is SessionState.Initializing -> "VOLT AutoScan · Initialising adapter" to "${state.name} — ${state.stage.label}"
        is SessionState.Discovering -> "VOLT AutoScan · Discovering sensors" to "${state.name} — ${state.progress}"
        is SessionState.Monitoring -> "VOLT AutoScan · Monitoring live" to
            "${state.name} · ${state.vehicleProtocol?.standard?.takeIf { it.isNotBlank() } ?: state.protocol} · ${state.workingSensors} live / ${state.advertisedSensors} advertised sensors"
        is SessionState.Reconnecting -> "VOLT AutoScan · Reconnecting" to
            "${state.name} — attempt ${state.attempt} in ${state.retryInMs / 1000}s (${state.lastError.message})"
        is SessionState.Failed -> "VOLT AutoScan · Connection failed" to "${state.name} — ${state.error.message}${state.error.recovery?.let { " · $it" } ?: ""}"
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CHANNEL_MONITOR = "volt_monitor"
        const val NOTIFICATION_ID = 4201
        const val ACTION_DISCONNECT = "com.volt.autoscan.action.DISCONNECT"
        const val ACTION_STOP = "com.volt.autoscan.action.STOP"

        /** Must be called from a foreground UI path. Returns false if the OS refuses the foreground start. */
        fun start(context: Context): Boolean = try {
            ContextCompat.startForegroundService(context.applicationContext, Intent(context.applicationContext, ObdMonitorService::class.java))
            true
        } catch (e: Exception) {
            false
        }

        fun stop(context: Context) {
            runCatching { context.applicationContext.stopService(Intent(context.applicationContext, ObdMonitorService::class.java)) }
        }
    }
}
