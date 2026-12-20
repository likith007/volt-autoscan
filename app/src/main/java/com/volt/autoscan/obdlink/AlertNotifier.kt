package com.volt.autoscan.obdlink

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.volt.autoscan.MainActivity
import com.volt.autoscan.R
import com.volt.autoscan.telemetry.ActiveAlert
import com.volt.autoscan.telemetry.AlertLevel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Posts passive warning/critical alerts when notifications are permitted. Never throws to callers.
 * Each active alert key owns a stable notification id; when the coordinator reports that an alert
 * is no longer active the notification is cancelled, so a later episode of the same alert posts
 * and alerts again instead of being suppressed forever.
 */
class AlertNotifier(private val context: Context) {
    private val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val idsByKey = ConcurrentHashMap<String, Int>()
    private val nextId = AtomicInteger(ID_BASE)

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ALERTS, "Vehicle alerts", NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Coolant, charging voltage, RPM and critical trouble-code warnings"
                enableVibration(true)
            }
            manager.createNotificationChannel(channel)
        }
    }

    fun notifyAlert(alert: ActiveAlert, nowMs: Long) {
        if (!BluetoothPermissions.hasNotifications(context)) return
        val id = idsByKey.getOrPut(alert.key) { nextId.getAndIncrement() }
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN, MainActivity.EXTRA_OPEN_NOTIFICATIONS)
        }
        val pi = PendingIntent.getActivity(
            context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val priority = if (alert.level == AlertLevel.CRITICAL) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_HIGH
        val notification = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_volt)
            .setContentTitle("${alert.level.label}: ${alert.title}")
            .setContentText(alert.message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(alert.message))
            .setPriority(priority)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setColor(if (alert.level == AlertLevel.CRITICAL) 0xFFFF5C5C.toInt() else 0xFFFFB020.toInt())
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setWhen(nowMs)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (_: SecurityException) {
        }
    }

    /** Cancels notifications for alerts that are no longer active (including after vehicle switch). */
    fun syncActiveAlerts(activeKeys: Set<String>) {
        val iterator = idsByKey.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key !in activeKeys) {
                iterator.remove()
                try {
                    NotificationManagerCompat.from(context).cancel(entry.value)
                } catch (_: SecurityException) {
                } catch (_: Exception) {
                }
            }
        }
    }

    companion object {
        const val CHANNEL_ALERTS = "volt_alerts"
        private const val ID_BASE = 4300
    }
}
