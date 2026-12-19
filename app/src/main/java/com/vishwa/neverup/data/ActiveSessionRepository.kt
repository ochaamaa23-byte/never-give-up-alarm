package com.vishwa.neverup.data

import android.content.Context
import android.content.SharedPreferences
import com.vishwa.neverup.domain.ActiveSessionState
import com.vishwa.neverup.domain.JsonCodecs
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Persists the current in-progress alarm session across timeouts, process death, and reboot. */
class ActiveSessionRepository(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(SettingsRepository.PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): ActiveSessionState? =
        JsonCodecs.decodeActiveSession(prefs.getString(KEY_ACTIVE_SESSION, null))

    fun save(state: ActiveSessionState) {
        prefs.edit()
            .putString(KEY_ACTIVE_SESSION, JsonCodecs.encodeActiveSession(state))
            .putBoolean(KEY_SESSION_ACTIVE_FLAG, true)
            .commit()
    }

    fun clear() {
        prefs.edit()
            .remove(KEY_ACTIVE_SESSION)
            .putBoolean(KEY_SESSION_ACTIVE_FLAG, false)
            .commit()
    }

    companion object {
        private const val KEY_ACTIVE_SESSION = "active_session_v2"
        const val KEY_SESSION_ACTIVE_FLAG = "session_active"

        fun dateKeyFor(timestampMs: Long): String =
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(timestampMs))
    }
}
