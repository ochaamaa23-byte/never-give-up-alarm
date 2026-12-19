package com.vishwa.neverup.domain

import org.json.JSONArray
import org.json.JSONObject

/** Pure-Kotlin JSON encoders/decoders for saved places, active session, and history. */
object JsonCodecs {

    fun encodeSavedPlaces(places: List<SavedPlace>): String {
        val array = JSONArray()
        for (p in places) {
            array.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("latitude", p.latitude)
                    put("longitude", p.longitude)
                    put("createdAtMs", p.createdAtMs)
                    put("source", p.source)
                    if (p.accuracyMeters != null) {
                        put("accuracyMeters", p.accuracyMeters.toDouble())
                    }
                }
            )
        }
        return array.toString()
    }

    fun decodeSavedPlaces(rawJson: String?): List<SavedPlace> {
        if (rawJson.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(rawJson)
            buildList {
                for (i in 0 until array.length()) {
                    val o = array.optJSONObject(i) ?: continue
                    val id = o.optString("id", "")
                    val name = o.optString("name", "")
                    val lat = o.optDouble("latitude", Double.NaN)
                    val lng = o.optDouble("longitude", Double.NaN)
                    if (id.isBlank() || name.isBlank() || !GpsDistanceTracker.isValidLatLng(lat, lng)) {
                        continue
                    }
                    val acc = if (o.has("accuracyMeters") && !o.isNull("accuracyMeters")) {
                        o.optDouble("accuracyMeters").toFloat()
                    } else {
                        null
                    }
                    add(
                        SavedPlace(
                            id = id,
                            name = name,
                            latitude = lat,
                            longitude = lng,
                            createdAtMs = o.optLong("createdAtMs", 0L),
                            source = o.optString("source", "GPS"),
                            accuracyMeters = acc
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun decodeLegacyPlaces(rawLegacy: String?): List<SavedPlace> {
        if (rawLegacy.isNullOrBlank()) return emptyList()
        return rawLegacy.split("\n").mapIndexedNotNull { idx, line ->
            val parts = line.split("|")
            if (parts.size < 3) return@mapIndexedNotNull null
            val name = parts[0].trim().ifBlank { "Place ${idx + 1}" }
            val lat = parts[1].toDoubleOrNull() ?: return@mapIndexedNotNull null
            val lng = parts[2].toDoubleOrNull() ?: return@mapIndexedNotNull null
            if (!GpsDistanceTracker.isValidLatLng(lat, lng)) return@mapIndexedNotNull null
            SavedPlace(
                id = "legacy-$idx-${lat.hashCode()}-${lng.hashCode()}",
                name = name,
                latitude = lat,
                longitude = lng,
                createdAtMs = 0L,
                source = "LEGACY"
            )
        }
    }

    fun encodeActiveSession(state: ActiveSessionState): String {
        val routeArray = JSONArray()
        for (pt in state.routePoints) {
            routeArray.put(
                JSONObject().apply {
                    put("lat", pt.latitude)
                    put("lng", pt.longitude)
                }
            )
        }
        return JSONObject().apply {
            put("sessionId", state.sessionId)
            put("dateKey", state.dateKey)
            put("startedAtMs", state.startedAtMs)
            put("mode", state.mode.name)
            put("paceMode", state.paceMode.name)
            put("targetMeters", state.targetMeters)
            put("bufferMinutes", state.bufferMinutes)
            if (state.selectedPlaceId != null) put("selectedPlaceId", state.selectedPlaceId)
            if (state.selectedPlaceName != null) put("selectedPlaceName", state.selectedPlaceName)
            if (state.selectedPlaceLat != null) put("selectedPlaceLat", state.selectedPlaceLat)
            if (state.selectedPlaceLng != null) put("selectedPlaceLng", state.selectedPlaceLng)
            put("travelledMeters", state.travelledMeters)
            put("initial100mCleared", state.initial100mCleared)
            put("phaseStartTravelledMeters", state.phaseStartTravelledMeters)
            put("isCountingDown", state.isCountingDown)
            put("isRinging", state.isRinging)
            put("deadlineMs", state.deadlineMs)
            put("timeoutsCount", state.timeoutsCount)
            put("lastEtaMinutes", state.lastEtaMinutes)
            put("lastEtaIsFallback", state.lastEtaIsFallback)
            put("routePoints", routeArray)
        }.toString()
    }

    fun decodeActiveSession(rawJson: String?): ActiveSessionState? {
        if (rawJson.isNullOrBlank()) return null
        return try {
            val o = JSONObject(rawJson)
            val routeArray = o.optJSONArray("routePoints")
            val points = buildList {
                if (routeArray != null) {
                    for (i in 0 until routeArray.length()) {
                        val pt = routeArray.optJSONObject(i) ?: continue
                        val lat = pt.optDouble("lat", Double.NaN)
                        val lng = pt.optDouble("lng", Double.NaN)
                        if (GpsDistanceTracker.isValidLatLng(lat, lng)) {
                            add(LatLng(lat, lng))
                        }
                    }
                }
            }
            ActiveSessionState(
                sessionId = o.optString("sessionId", ""),
                dateKey = o.optString("dateKey", ""),
                startedAtMs = o.optLong("startedAtMs", 0L),
                mode = AlarmMode.valueOf(o.optString("mode", AlarmMode.DISTANCE.name)),
                paceMode = PaceMode.valueOf(o.optString("paceMode", PaceMode.WALK.name)),
                targetMeters = o.optDouble("targetMeters", 1000.0),
                bufferMinutes = o.optInt("bufferMinutes", AlarmSettings.DEFAULT_BUFFER_MINUTES),
                selectedPlaceId = o.optString("selectedPlaceId", "").takeIf { it.isNotBlank() },
                selectedPlaceName = o.optString("selectedPlaceName", "").takeIf { it.isNotBlank() },
                selectedPlaceLat = if (o.has("selectedPlaceLat") && !o.isNull("selectedPlaceLat")) {
                    o.optDouble("selectedPlaceLat")
                } else null,
                selectedPlaceLng = if (o.has("selectedPlaceLng") && !o.isNull("selectedPlaceLng")) {
                    o.optDouble("selectedPlaceLng")
                } else null,
                travelledMeters = o.optDouble("travelledMeters", 0.0),
                initial100mCleared = o.optBoolean("initial100mCleared", false),
                phaseStartTravelledMeters = o.optDouble("phaseStartTravelledMeters", 0.0),
                isCountingDown = o.optBoolean("isCountingDown", false),
                isRinging = o.optBoolean("isRinging", true),
                deadlineMs = o.optLong("deadlineMs", 0L),
                timeoutsCount = o.optInt("timeoutsCount", 0),
                lastEtaMinutes = o.optDouble("lastEtaMinutes", 0.0),
                lastEtaIsFallback = o.optBoolean("lastEtaIsFallback", true),
                routePoints = points
            ).takeIf { it.sessionId.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    fun encodeHistory(entries: List<SessionHistoryEntry>): String {
        val array = JSONArray()
        for (e in entries) {
            array.put(
                JSONObject().apply {
                    put("id", e.id)
                    put("startedAtMs", e.startedAtMs)
                    put("endedAtMs", e.endedAtMs)
                    put("mode", e.mode.name)
                    put("targetLabel", e.targetLabel)
                    put("targetMeters", e.targetMeters)
                    put("completedMeters", e.completedMeters)
                    put("completionMethod", e.completionMethod.name)
                    put("timeoutsCount", e.timeoutsCount)
                }
            )
        }
        return array.toString()
    }

    fun decodeHistory(rawJson: String?): List<SessionHistoryEntry> {
        if (rawJson.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(rawJson)
            buildList {
                for (i in 0 until array.length()) {
                    val o = array.optJSONObject(i) ?: continue
                    val id = o.optString("id", "")
                    if (id.isBlank()) continue
                    add(
                        SessionHistoryEntry(
                            id = id,
                            startedAtMs = o.optLong("startedAtMs", 0L),
                            endedAtMs = o.optLong("endedAtMs", 0L),
                            mode = runCatching { AlarmMode.valueOf(o.optString("mode")) }
                                .getOrDefault(AlarmMode.DISTANCE),
                            targetLabel = o.optString("targetLabel", ""),
                            targetMeters = o.optDouble("targetMeters", 0.0),
                            completedMeters = o.optDouble("completedMeters", 0.0),
                            completionMethod = runCatching {
                                CompletionMethod.valueOf(o.optString("completionMethod"))
                            }.getOrDefault(CompletionMethod.DISTANCE_GOAL),
                            timeoutsCount = o.optInt("timeoutsCount", 0)
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
