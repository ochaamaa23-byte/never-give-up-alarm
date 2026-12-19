package com.vishwa.neverup.data

import android.content.Context
import android.content.SharedPreferences
import com.vishwa.neverup.domain.JsonCodecs
import com.vishwa.neverup.domain.SessionHistoryEntry

/** Stores completed alarm session history locally. */
class HistoryRepository(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(SettingsRepository.PREFS_NAME, Context.MODE_PRIVATE)

    fun list(): List<SessionHistoryEntry> =
        JsonCodecs.decodeHistory(prefs.getString(KEY_HISTORY_V2, null))

    fun prepend(entry: SessionHistoryEntry) {
        val updated = (listOf(entry) + list()).take(MAX_HISTORY_ITEMS)
        prefs.edit().putString(KEY_HISTORY_V2, JsonCodecs.encodeHistory(updated)).commit()
    }

    fun delete(id: String) {
        val updated = list().filterNot { it.id == id }
        prefs.edit().putString(KEY_HISTORY_V2, JsonCodecs.encodeHistory(updated)).commit()
    }

    fun clearAll() {
        prefs.edit().putString(KEY_HISTORY_V2, "[]").commit()
    }

    companion object {
        private const val KEY_HISTORY_V2 = "session_history_v2"
        private const val MAX_HISTORY_ITEMS = 200
    }
}
