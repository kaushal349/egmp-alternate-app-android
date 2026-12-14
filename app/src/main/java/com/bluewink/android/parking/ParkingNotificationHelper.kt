package com.bluewink.android.parking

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
import com.bluewink.android.model.ParkedSpot

object ParkingNotificationHelper {
    const val EXTRA_OPEN_TAB = "bluewink_open_tab"
    const val TAB_PARKING = "parking"

    private const val CHANNEL_PARKING_ID = "bluewink_parking"
    private const val CHANNEL_TIMER_ID = "bluewink_parking_timer"
    private const val NOTIFICATION_ID_PARKED = 4101
    private const val NOTIFICATION_ID_TIMER = 4102

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val parkingChannel = NotificationChannel(
            CHANNEL_PARKING_ID,
            "Auto-Parking",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "Notifies when Bluewink automatically saves your parking spot"
        }

        val timerChannel = NotificationChannel(
            CHANNEL_TIMER_ID,
            "Parking Meter Timer",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Alerts when your parking meter timer is ending"
        }

        manager.createNotificationChannel(parkingChannel)
        manager.createNotificationChannel(timerChannel)
    }

    @SuppressLint("MissingPermission")
    fun showAutoParkedNotification(context: Context, spot: ParkedSpot) {
        if (!canPostNotifications(context)) return
        ensureChannels(context)

        val label = spot.deviceName?.takeIf { it.isNotBlank() } ?: "your car"
        val accuracyNote = spot.accuracyMeters?.let { " (±${it.toInt()} m)" }.orEmpty()
        val quickTimerIntent = Intent(context, ParkingQuickActionReceiver::class.java).apply {
            action = ParkingQuickActionReceiver.ACTION_SET_ONE_HOUR_TIMER
        }
        val quickTimerPi = PendingIntent.getBroadcast(
            context,
            1009,
            quickTimerIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_PARKING_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Parked $label")
            .setContentText("Spot saved offline$accuracyNote • Tap to add level or photo")
            .setAutoCancel(true)
            .setContentIntent(createOpenParkingPendingIntent(context, requestCode = 1001))
            .addAction(0, "+1h Timer", quickTimerPi)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID_PARKED, notification)
        }
    }

    @SuppressLint("MissingPermission")
    fun showLocationUnavailableNotification(context: Context, deviceName: String?) {
        if (!canPostNotifications(context)) return
        ensureChannels(context)

        val label = deviceName?.takeIf { it.isNotBlank() } ?: "your car"
        val notification = NotificationCompat.Builder(context, CHANNEL_PARKING_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Disconnected from $label")
            .setContentText("GPS signal was weak (indoor garage?). Tap to pin your spot & floor.")
            .setAutoCancel(true)
            .setContentIntent(createOpenParkingPendingIntent(context, requestCode = 1002))
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID_PARKED, notification)
        }
    }

    @SuppressLint("MissingPermission")
    fun showTimerFinishedNotification(context: Context, label: String?) {
        if (!canPostNotifications(context)) return
        ensureChannels(context)

        val detail = if (!label.isNullOrBlank()) " ($label)" else ""
        val notification = NotificationCompat.Builder(context, CHANNEL_TIMER_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Parking timer is up")
            .setContentText("Time to head back to your car$detail. Tap for offline directions.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(createOpenParkingPendingIntent(context, requestCode = 1003))
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID_TIMER, notification)
        }
    }

    fun cancelParkedNotification(context: Context) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID_PARKED)
        }
    }

    fun cancelTimerNotification(context: Context) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID_TIMER)
        }
    }

    private fun createOpenParkingPendingIntent(context: Context, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_TAB, TAB_PARKING)
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }
}
