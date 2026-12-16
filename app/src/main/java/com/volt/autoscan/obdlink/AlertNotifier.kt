package com.volt.autoscan.obdlink

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.volt.autoscan.MainActivity
import com.volt.autoscan.R
import com.volt.autoscan.telemetry.ActiveAlert
import com.volt.autoscan.telemetry.AlertLevel

/** Posts passive warning/critical alerts when notifications are permitted. Never throws to callers. */
class AlertNotifier(private val context: Context) {
    private val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    init {
        val channel = NotificationChannel(
            CHANNEL_ALERTS, "Vehicle alerts", NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Coolant, charging voltage, RPM and critical trouble-code warnings"
            enableVibration(true)
        }
        manager.createNotificationChannel(channel)
    }

    fun notifyAlert(alert: ActiveAlert, nowMs: Long) {
        if (!BluetoothPermissions.hasNotifications(context)) return
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN, MainActivity.EXTRA_OPEN_NOTIFICATIONS)
        }
        val pi = PendingIntent.getActivity(
            context, alert.key.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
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
            .setOnlyAlertOnce(true)
            .setWhen(nowMs)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(alert.key.hashCode(), notification)
        } catch (_: SecurityException) {
        }
    }

    companion object {
        const val CHANNEL_ALERTS = "volt_alerts"
    }
}
