package com.vishwa.neverup.domain

import java.util.Calendar
import java.util.TimeZone

/** Pure schedule calculation for repeating daily or selected-weekday alarms. */
object AlarmScheduleCalculator {

    /**
     * Returns the next trigger epoch millis strictly after [nowMillis], or null if alarm is disabled
     * or time is invalid. If [repeatDays] is empty, schedules the single next occurrence.
     */
    fun nextTriggerMillis(
        settings: AlarmSettings,
        nowMillis: Long,
        timeZone: TimeZone = TimeZone.getDefault()
    ): Long? {
        if (!settings.enabled) return null
        if (settings.hour !in 0..23 || settings.minute !in 0..59) return null

        val cal = Calendar.getInstance(timeZone).apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, settings.hour)
            set(Calendar.MINUTE, settings.minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        if (cal.timeInMillis <= nowMillis) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }

        if (settings.repeatDays.isEmpty()) {
            return cal.timeInMillis
        }

        for (offset in 0 until 8) {
            val dayOfWeek = cal.get(Calendar.DAY_OF_WEEK)
            if (dayOfWeek in settings.repeatDays) {
                return cal.timeInMillis
            }
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }

        return null
    }

    /** Formats active repeat days in short human-readable form. */
    fun formatRepeatDays(repeatDays: Set<Int>): String {
        if (repeatDays.isEmpty()) return "Once"
        if (repeatDays.size == 7) return "Every day"
        val ordered = listOf(
            Calendar.MONDAY to "Mon",
            Calendar.TUESDAY to "Tue",
            Calendar.WEDNESDAY to "Wed",
            Calendar.THURSDAY to "Thu",
            Calendar.FRIDAY to "Fri",
            Calendar.SATURDAY to "Sat",
            Calendar.SUNDAY to "Sun"
        )
        return ordered.filter { it.first in repeatDays }.joinToString(", ") { it.second }
    }
}
