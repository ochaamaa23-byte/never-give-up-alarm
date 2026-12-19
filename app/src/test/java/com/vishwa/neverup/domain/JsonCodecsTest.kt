package com.vishwa.neverup.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class JsonCodecsTest {

    @Test
    fun `saved places round trip and legacy migration preserve data`() {
        val places = listOf(
            SavedPlace("id-1", "Marina Park", 13.05, 80.28, 1234L, "GPS", 7.5f),
            SavedPlace("id-2", "Main Street", 13.06, 80.27, 5678L, "MAP", null)
        )
        val decoded = JsonCodecs.decodeSavedPlaces(JsonCodecs.encodeSavedPlaces(places))
        assertEquals(2, decoded.size)
        assertEquals("Marina Park", decoded[0].name)
        assertEquals(7.5f, decoded[0].accuracyMeters)
        assertEquals("MAP", decoded[1].source)

        val legacy = JsonCodecs.decodeLegacyPlaces("Place 1|13.0827|80.2707\nPlace 2|13.09|80.28")
        assertEquals(2, legacy.size)
        assertEquals("Place 1", legacy[0].name)
        assertEquals(13.0827, legacy[0].latitude, 0.0001)
    }

    @Test
    fun `active session round trip preserves travelled distance and route trace`() {
        val session = ActiveSessionState(
            sessionId = "sess-1",
            dateKey = "2026-12-19",
            startedAtMs = 1000L,
            mode = AlarmMode.DISTANCE,
            paceMode = PaceMode.RUN,
            targetMeters = 3000.0,
            bufferMinutes = 3,
            selectedPlaceId = null,
            selectedPlaceName = null,
            selectedPlaceLat = null,
            selectedPlaceLng = null,
            travelledMeters = 850.5,
            initial100mCleared = true,
            phaseStartTravelledMeters = 850.5,
            isCountingDown = false,
            isRinging = true,
            deadlineMs = 0L,
            timeoutsCount = 1,
            lastEtaMinutes = 12.0,
            lastEtaIsFallback = true,
            routePoints = listOf(LatLng(13.0827, 80.2707), LatLng(13.0835, 80.2710))
        )
        val decoded = JsonCodecs.decodeActiveSession(JsonCodecs.encodeActiveSession(session))
        assertNotNull(decoded)
        assertEquals(850.5, decoded!!.travelledMeters, 0.001)
        assertEquals(1, decoded.timeoutsCount)
        assertEquals(2, decoded.routePoints.size)
    }

    @Test
    fun `history entries round trip preserves completion method`() {
        val history = listOf(
            SessionHistoryEntry(
                id = "h1",
                startedAtMs = 1000L,
                endedAtMs = 61_000L,
                mode = AlarmMode.SAVED_PLACE,
                targetLabel = "Park",
                targetMeters = 500.0,
                completedMeters = 520.0,
                completionMethod = CompletionMethod.PLACE_ARRIVAL,
                timeoutsCount = 0
            )
        )
        val decoded = JsonCodecs.decodeHistory(JsonCodecs.encodeHistory(history))
        assertEquals(1, decoded.size)
        assertEquals(CompletionMethod.PLACE_ARRIVAL, decoded[0].completionMethod)
        assertEquals("Park", decoded[0].targetLabel)
    }
}
