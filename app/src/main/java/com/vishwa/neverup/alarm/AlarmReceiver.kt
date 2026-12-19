package com.vishwa.neverup.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

/** Receives scheduled AlarmManager triggers, acquires a partial wake lock, and starts RingService. */
class AlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        WakeLockHolder.acquire(context, 60_000L)
        val serviceIntent = Intent(context.applicationContext, RingService::class.java).apply {
            action = RingService.ACTION_START
        }
        try {
            ContextCompat.startForegroundService(context.applicationContext, serviceIntent)
        } catch (_: Exception) {
            RingService.postFallbackAlarmNotification(context.applicationContext)
        }
    }

    companion object {
        const val ACTION_ALARM_TRIGGER = "com.vishwa.neverup.ACTION_ALARM_TRIGGER"
    }
}
