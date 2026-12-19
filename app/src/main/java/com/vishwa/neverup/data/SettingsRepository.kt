package com.vishwa.neverup.data

import android.content.Context
import android.content.SharedPreferences
import com.vishwa.neverup.domain.AlarmMode
import com.vishwa.neverup.domain.AlarmSettings
import com.vishwa.neverup.domain.PaceMode
import org.json.JSONArray
import org.json.JSONObject

/** Persists alarm configuration in SharedPreferences with migration from v1 keys. */
class SettingsRepository(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): AlarmSettings {
        val rawJson = prefs.getString(KEY_SETTINGS_JSON, null)
        if (!rawJson.isNullOrBlank()) {
            return parseSettings(rawJson)
        }
        return loadLegacyV1Settings()
    }

    fun save(settings: AlarmSettings) {
        val obj = JSONObject().apply {
            put("enabled", settings.enabled)
            put("hour", settings.hour)
            put("minute", settings.minute)
            put("repeatDays", JSONArray(settings.repeatDays.sorted()))
            put("mode", settings.mode.name)
            put("targetKm", settings.targetKm.coerceIn(1, 10))
            put("paceMode", settings.paceMode.name)
            put("bufferMinutes", settings.bufferMinutes)
            if (settings.selectedPlaceId != null) {
                put("selectedPlaceId", settings.selectedPlaceId)
            }
        }
        prefs.edit().putString(KEY_SETTINGS_JSON, obj.toString()).commit()
    }

    private fun parseSettings(raw: String): AlarmSettings {
        return try {
            val obj = JSONObject(raw)
            val daysArray = obj.optJSONArray("repeatDays")
            val days = mutableSetOf<Int>()
            if (daysArray != null) {
                for (i in 0 until daysArray.length()) {
                    days.add(daysArray.optInt(i))
                }
            } else {
                days.addAll(AlarmSettings.ALL_DAYS)
            }
            val modeName = obj.optString("mode", AlarmMode.DISTANCE.name)
            val paceName = obj.optString("paceMode", PaceMode.WALK.name)
            val buffer = obj.optInt("bufferMinutes", AlarmSettings.DEFAULT_BUFFER_MINUTES)
            AlarmSettings(
                enabled = obj.optBoolean("enabled", false),
                hour = obj.optInt("hour", 6).coerceIn(0, 23),
                minute = obj.optInt("minute", 30).coerceIn(0, 59),
                repeatDays = days,
                mode = runCatching { AlarmMode.valueOf(modeName) }.getOrDefault(AlarmMode.DISTANCE),
                targetKm = obj.optInt("targetKm", 1).coerceIn(1, 10),
                paceMode = runCatching { PaceMode.valueOf(paceName) }.getOrDefault(PaceMode.WALK),
                bufferMinutes = if (buffer in AlarmSettings.VALID_BUFFER_OPTIONS) buffer else AlarmSettings.DEFAULT_BUFFER_MINUTES,
                selectedPlaceId = obj.optString("selectedPlaceId", "").takeIf { it.isNotBlank() }
            )
        } catch (_: Exception) {
            AlarmSettings()
        }
    }

    private fun loadLegacyV1Settings(): AlarmSettings {
        val legacyHour = prefs.getInt("hour", -1)
        val legacyMinute = prefs.getInt("minute", 0)
        val legacyKm = prefs.getFloat("km", 1f).toInt().coerceIn(1, 10)
        val legacyPace = prefs.getInt("pace", 12)
        val legacyMode = prefs.getInt("mode", 0)
        return AlarmSettings(
            enabled = legacyHour in 0..23,
            hour = if (legacyHour in 0..23) legacyHour else 6,
            minute = legacyMinute.coerceIn(0, 59),
            repeatDays = AlarmSettings.ALL_DAYS,
            mode = if (legacyMode == 1) AlarmMode.SAVED_PLACE else AlarmMode.DISTANCE,
            targetKm = legacyKm,
            paceMode = PaceMode.fromMinutes(legacyPace),
            bufferMinutes = AlarmSettings.DEFAULT_BUFFER_MINUTES
        )
    }

    companion object {
        const val PREFS_NAME = "alarm"
        private const val KEY_SETTINGS_JSON = "alarm_settings_v2"
    }
}
