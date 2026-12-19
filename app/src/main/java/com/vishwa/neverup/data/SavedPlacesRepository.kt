package com.vishwa.neverup.data

import android.content.Context
import android.content.SharedPreferences
import com.vishwa.neverup.domain.GpsDistanceTracker
import com.vishwa.neverup.domain.JsonCodecs
import com.vishwa.neverup.domain.SavedPlace

sealed class SavePlaceOutcome {
    data class Success(val place: SavedPlace) : SavePlaceOutcome()
    data class Error(val reason: String) : SavePlaceOutcome()
}

/** Persistent storage for up to 5 named places across restarts and device reboots. */
class SavedPlacesRepository(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(SettingsRepository.PREFS_NAME, Context.MODE_PRIVATE)

    fun list(): List<SavedPlace> {
        val raw = prefs.getString(KEY_PLACES_V2, null)
        if (raw != null) {
            return JsonCodecs.decodeSavedPlaces(raw)
        }
        val legacy = prefs.getString(KEY_PLACES_LEGACY, null)
        if (!legacy.isNullOrBlank()) {
            val migrated = JsonCodecs.decodeLegacyPlaces(legacy).take(MAX_PLACES)
            saveAll(migrated)
            return migrated
        }
        return emptyList()
    }

    fun getById(id: String?): SavedPlace? {
        if (id.isNullOrBlank()) return null
        return list().firstOrNull { it.id == id }
    }

    fun add(place: SavedPlace): SavePlaceOutcome {
        val cleanName = place.name.trim()
        if (cleanName.isBlank()) {
            return SavePlaceOutcome.Error("Please enter a place name.")
        }
        if (!GpsDistanceTracker.isValidLatLng(place.latitude, place.longitude)) {
            return SavePlaceOutcome.Error("Location coordinates are invalid.")
        }
        val current = list().toMutableList()
        if (current.size >= MAX_PLACES) {
            return SavePlaceOutcome.Error("You can save up to $MAX_PLACES places. Delete one first.")
        }
        val sanitized = place.copy(name = cleanName)
        current.add(sanitized)
        saveAll(current)
        return SavePlaceOutcome.Success(sanitized)
    }

    fun rename(id: String, newName: String): Boolean {
        val clean = newName.trim()
        if (clean.isBlank()) return false
        val current = list()
        var changed = false
        val updated = current.map {
            if (it.id == id) {
                changed = true
                it.copy(name = clean)
            } else {
                it
            }
        }
        if (changed) saveAll(updated)
        return changed
    }

    fun delete(id: String): Boolean {
        val current = list()
        val updated = current.filterNot { it.id == id }
        if (updated.size == current.size) return false
        saveAll(updated)
        return true
    }

    fun clearAll() {
        prefs.edit()
            .putString(KEY_PLACES_V2, "[]")
            .remove(KEY_PLACES_LEGACY)
            .commit()
    }

    private fun saveAll(places: List<SavedPlace>) {
        prefs.edit()
            .putString(KEY_PLACES_V2, JsonCodecs.encodeSavedPlaces(places.take(MAX_PLACES)))
            .commit()
    }

    companion object {
        const val MAX_PLACES = 5
        private const val KEY_PLACES_V2 = "saved_places_v2"
        private const val KEY_PLACES_LEGACY = "places"
    }
}
