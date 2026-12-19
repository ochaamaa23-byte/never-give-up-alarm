package com.vishwa.neverup.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.vishwa.neverup.domain.AlarmScheduleCalculator
import com.vishwa.neverup.domain.AlarmSettings
import com.vishwa.neverup.ui.MainActivity

data class ScheduleResult(
    val scheduled: Boolean,
    val exact: Boolean,
    val triggerAtMillis: Long?
)

/** Schedules and cancels the next daily/weekday alarm using AlarmManager.setAlarmClock. */
object AlarmScheduler {

    private const val ALARM_REQUEST_CODE = 100
    private const val SHOW_REQUEST_CODE = 101

    fun pendingAlarmIntent(context: Context): PendingIntent {
        val intent = Intent(context.applicationContext, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_ALARM_TRIGGER
        }
        return PendingIntent.getBroadcast(
            context.applicationContext,
            ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun showAppIntent(context: Context): PendingIntent {
        val intent = Intent(context.applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context.applicationContext,
            SHOW_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun canScheduleExact(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        return am.canScheduleExactAlarms()
    }

    fun scheduleNext(
        context: Context,
        settings: AlarmSettings,
        nowMillis: Long = System.currentTimeMillis()
    ): ScheduleResult {
        val appContext = context.applicationContext
        val am = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val operation = pendingAlarmIntent(appContext)
        am.cancel(operation)

        val triggerAt = AlarmScheduleCalculator.nextTriggerMillis(settings, nowMillis)
            ?: return ScheduleResult(scheduled = false, exact = false, triggerAtMillis = null)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, operation)
            return ScheduleResult(scheduled = true, exact = false, triggerAtMillis = triggerAt)
        }

        return try {
            val info = AlarmManager.AlarmClockInfo(triggerAt, showAppIntent(appContext))
            am.setAlarmClock(info, operation)
            ScheduleResult(scheduled = true, exact = true, triggerAtMillis = triggerAt)
        } catch (_: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, operation)
            ScheduleResult(scheduled = true, exact = false, triggerAtMillis = triggerAt)
        }
    }

    fun cancel(context: Context) {
        val appContext = context.applicationContext
        val am = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(pendingAlarmIntent(appContext))
    }
}
