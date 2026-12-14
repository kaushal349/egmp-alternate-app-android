package com.bluewink.android.insights

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.bluewink.android.MainActivity
import com.bluewink.android.R
import com.bluewink.android.parking.ParkingNotificationHelper

object WatchdogNotificationHelper {
    const val TAB_STATUS = "status"
    const val TAB_DRIVE = "drive"
    const val TAB_DRIVE_HEALTH = "drive_health"

    private const val CHANNEL_WATCHDOG_ID = "bluewink_watchdogs"
    private const val NOTIFICATION_ID_LOCK = 4201
    private const val NOTIFICATION_ID_CHARGE = 4202
    private const val NOTIFICATION_ID_12V = 4203

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_WATCHDOG_ID,
            "Vehicle Watchdogs",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Alerts for unlocked doors, charging target/faults, and 12V battery health"
        }
        manager.createNotificationChannel(channel)
    }

    fun showLockWatchdogAlert(context: Context, carName: String, issues: List<String>) {
        if (issues.isEmpty() || !canPost(context)) return
        ensureChannel(context)
        val body = issues.joinToString(" • ")
        notify(
            context = context,
            id = NOTIFICATION_ID_LOCK,
            title = "Check $carName",
            body = body,
            targetTab = TAB_STATUS,
            requestCode = 2001,
        )
    }

    fun showChargeAlert(context: Context, carName: String, title: String, message: String) {
        if (!canPost(context)) return
        ensureChannel(context)
        notify(
            context = context,
            id = NOTIFICATION_ID_CHARGE,
            title = "$carName: $title",
            body = message,
            targetTab = TAB_STATUS,
            requestCode = 2002,
        )
    }

    fun showTwelveVoltAlert(context: Context, carName: String, message: String) {
        if (!canPost(context)) return
        ensureChannel(context)
        notify(
            context = context,
            id = NOTIFICATION_ID_12V,
            title = "$carName 12V Battery Alert",
            body = message,
            targetTab = TAB_DRIVE_HEALTH,
            requestCode = 2003,
        )
    }

    @SuppressLint("MissingPermission")
    private fun notify(
        context: Context,
        id: Int,
        title: String,
        body: String,
        targetTab: String,
        requestCode: Int,
    ) {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(ParkingNotificationHelper.EXTRA_OPEN_TAB, targetTab)
        }
        val pi = PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_WATCHDOG_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(id, notification)
        }
    }

    private fun canPost(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }
}
