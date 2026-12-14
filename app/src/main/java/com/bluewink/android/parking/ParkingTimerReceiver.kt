package com.bluewink.android.parking

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.bluewink.android.storage.BluewinkStorage

class ParkingTimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        val active = runCatching {
            BluewinkStorage.getInstance(appContext).loadActiveParkedSpot()
        }.getOrNull() ?: return
        if (active.timerEndAtMs == null) return

        val label = listOfNotNull(
            active.floorLevel.takeIf { it.isNotBlank() },
            active.note.takeIf { it.isNotBlank() },
        ).joinToString(" • ").ifBlank { active.deviceName }

        ParkingNotificationHelper.showTimerFinishedNotification(appContext, label)
    }
}

object ParkingTimerScheduler {
    private const val REQUEST_CODE = 4199

    fun schedule(context: Context, triggerAtMs: Long) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = createPendingIntent(context)
        runCatching {
            // setAndAllowWhileIdle works offline and does not require special exact-alarm permissions
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pendingIntent)
        }
    }

    fun cancel(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        runCatching {
            alarmManager.cancel(createPendingIntent(context))
        }
        ParkingNotificationHelper.cancelTimerNotification(context)
    }

    private fun createPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, ParkingTimerReceiver::class.java)
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
