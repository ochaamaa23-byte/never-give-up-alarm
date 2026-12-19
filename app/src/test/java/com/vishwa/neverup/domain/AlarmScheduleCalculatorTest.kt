package com.vishwa.neverup.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class AlarmScheduleCalculatorTest {

    @Test
    fun `disabled alarm returns null`() {
        val settings = AlarmSettings(enabled = false, hour = 6, minute = 30)
        val now = calendarMillis(2026, Calendar.DECEMBER, 19, 6, 0)
        assertNull(AlarmScheduleCalculator.nextTriggerMillis(settings, now, TimeZone.getTimeZone("UTC")))
    }

    @Test
    fun `schedules same day when configured time is still ahead`() {
        val tz = TimeZone.getTimeZone("UTC")
        val now = calendarMillis(2026, Calendar.DECEMBER, 19, 6, 0, tz)
        val settings = AlarmSettings(enabled = true, hour = 6, minute = 30, repeatDays = AlarmSettings.ALL_DAYS)

        val next = AlarmScheduleCalculator.nextTriggerMillis(settings, now, tz)
        assertNotNull(next)
        val expected = calendarMillis(2026, Calendar.DECEMBER, 19, 6, 30, tz)
        assertEquals(expected, next)
    }

    @Test
    fun `schedules next valid weekday when today has passed and tomorrow is skipped`() {
        val tz = TimeZone.getTimeZone("UTC")
        // 2026-12-19 is a Saturday.
        val now = calendarMillis(2026, Calendar.DECEMBER, 19, 7, 0, tz)
        val settings = AlarmSettings(
            enabled = true,
            hour = 6,
            minute = 30,
            repeatDays = setOf(Calendar.MONDAY)
        )

        val next = AlarmScheduleCalculator.nextTriggerMillis(settings, now, tz)
        val expected = calendarMillis(2026, Calendar.DECEMBER, 21, 6, 30, tz)
        assertEquals(expected, next)
    }

    @Test
    fun `zeroes out seconds and milliseconds`() {
        val tz = TimeZone.getTimeZone("UTC")
        val cal = Calendar.getInstance(tz).apply {
            set(2026, Calendar.DECEMBER, 19, 6, 15, 42)
            set(Calendar.MILLISECOND, 789)
        }
        val settings = AlarmSettings(enabled = true, hour = 6, minute = 30)
        val next = AlarmScheduleCalculator.nextTriggerMillis(settings, cal.timeInMillis, tz)!!
        val out = Calendar.getInstance(tz).apply { timeInMillis = next }
        assertEquals(0, out.get(Calendar.SECOND))
        assertEquals(0, out.get(Calendar.MILLISECOND))
    }

    private fun calendarMillis(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
        tz: TimeZone = TimeZone.getTimeZone("UTC")
    ): Long = Calendar.getInstance(tz).apply {
        set(year, month, day, hour, minute, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}
