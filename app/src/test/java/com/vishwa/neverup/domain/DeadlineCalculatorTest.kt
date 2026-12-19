package com.vishwa.neverup.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeadlineCalculatorTest {

    private fun baseSession(
        targetMeters: Double = 2000.0,
        travelledMeters: Double = 0.0,
        bufferMinutes: Int = 4
    ) = ActiveSessionState(
        sessionId = "s1",
        dateKey = "2026-12-19",
        startedAtMs = 1_000L,
        mode = AlarmMode.DISTANCE,
        paceMode = PaceMode.WALK,
        targetMeters = targetMeters,
        bufferMinutes = bufferMinutes,
        selectedPlaceId = null,
        selectedPlaceName = null,
        selectedPlaceLat = null,
        selectedPlaceLng = null,
        travelledMeters = travelledMeters
    )

    @Test
    fun `initial 100m threshold triggers sound silence only once`() {
        val s0 = baseSession(travelledMeters = 99.0)
        assertFalse(DeadlineCalculator.shouldSilenceSound(s0))

        val s100 = baseSession(travelledMeters = 100.0)
        assertTrue(DeadlineCalculator.shouldSilenceSound(s100))

        val silenced = DeadlineCalculator.onSoundSilenced(s100, nowMs = 10_000L)
        assertTrue(silenced.initial100mCleared)
        assertFalse(silenced.isRinging)
        assertTrue(silenced.isCountingDown)

        // Timeout preserves 100m+ walked distance and re-rings until user resumes movement
        val afterMove = silenced.copy(travelledMeters = 600.0)
        val timedOut = DeadlineCalculator.onTimeoutExpired(afterMove)
        assertEquals(600.0, timedOut.travelledMeters, 0.001)
        assertTrue(timedOut.isRinging)
        assertFalse(DeadlineCalculator.shouldSilenceSound(timedOut))

        // Resuming 50 m silences timeout alarm without resetting 600 m progress
        val resumed = timedOut.copy(travelledMeters = 650.0)
        assertTrue(DeadlineCalculator.shouldSilenceSound(resumed))
    }

    @Test
    fun `computes allowance using routing ETA plus 3 or 4 minute buffer`() {
        val routeEta = RouteEtaResult(
            distanceMeters = 1900.0,
            durationMinutes = 23.0,
            source = EtaSource.OSM_ROUTING,
            isFallback = false
        )
        val allowance4 = DeadlineCalculator.computeAllowanceMillis(
            remainingMeters = 1900.0,
            paceMode = PaceMode.WALK,
            bufferMinutes = 4,
            routeEta = routeEta
        )
        assertEquals(27 * 60_000L, allowance4)

        val allowance3 = DeadlineCalculator.computeAllowanceMillis(
            remainingMeters = 1900.0,
            paceMode = PaceMode.WALK,
            bufferMinutes = 3,
            routeEta = routeEta
        )
        assertEquals(26 * 60_000L, allowance3)
    }

    @Test
    fun `uses remaining distance and fallback pace after timeout`() {
        val s = baseSession(targetMeters = 2000.0, travelledMeters = 1500.0, bufferMinutes = 4)
            .copy(initial100mCleared = true, phaseStartTravelledMeters = 1450.0)
        val next = DeadlineCalculator.onSoundSilenced(s, nowMs = 100_000L, routeEta = null)
        // Remaining = 0.50 km * 12 min/km = 6 min + 4 min buffer = 10 min
        assertEquals(10 * 60_000L, next.deadlineMs - 100_000L)
        assertTrue(next.lastEtaIsFallback)
        assertEquals(1500.0, next.travelledMeters, 0.001)
    }

    @Test
    fun `saved place mode uses route ETA distance instead of distance target`() {
        val savedSession = baseSession(targetMeters = 1000.0, travelledMeters = 120.0, bufferMinutes = 4)
            .copy(
                mode = AlarmMode.SAVED_PLACE,
                selectedPlaceId = "p1",
                selectedPlaceName = "Park",
                selectedPlaceLat = 13.10,
                selectedPlaceLng = 80.28
            )
        val osmEta = RouteEtaResult(
            distanceMeters = 2500.0,
            durationMinutes = 30.0,
            source = EtaSource.OSM_ROUTING,
            isFallback = false
        )
        val next = DeadlineCalculator.onSoundSilenced(savedSession, nowMs = 50_000L, routeEta = osmEta)
        // 30 min OSM route + 4 min buffer = 34 min
        assertEquals(34 * 60_000L, next.deadlineMs - 50_000L)
        assertFalse(next.lastEtaIsFallback)
    }
}
