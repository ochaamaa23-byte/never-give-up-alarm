package com.vishwa.neverup.alarm

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.vishwa.neverup.data.SettingsRepository

/** Restores scheduled daily alarms and interrupted active sessions across reboot and time changes. */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in SUPPORTED_ACTIONS) return

        val appContext = context.applicationContext
        val settings = SettingsRepository(appContext).load()
        if (settings.enabled) {
            AlarmScheduler.scheduleNext(appContext, settings)
        }

        val alarmPrefs = appContext.getSharedPreferences(SettingsRepository.PREFS_NAME, Context.MODE_PRIVATE)
        val sessionActive = alarmPrefs.getBoolean(RingService.KEY_SESSION_ACTIVE, false)
        if (sessionActive) {
            WakeLockHolder.acquire(appContext, 60_000L)
            val resumeIntent = Intent(appContext, RingService::class.java).apply {
                this.action = RingService.ACTION_RESTORE
            }
            try {
                ContextCompat.startForegroundService(appContext, resumeIntent)
            } catch (_: Exception) {
                RingService.postFallbackAlarmNotification(appContext)
            }
        }
    }

    companion object {
        private val SUPPORTED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        )
    }
}
