package com.vishwa.neverup.domain

/** Pure timing and phase transition calculations for post-100m silencing and timeout allowances. */
object DeadlineCalculator {

    const val INITIAL_SILENCE_METERS = 100.0
    const val TIMEOUT_RESUME_METERS = 50.0

    /**
     * Returns true when sound should be silenced because movement threshold was reached.
     * Initial 100 m triggers only once; after a timeout, requires resuming movement without
     * exceeding remaining distance.
     */
    fun shouldSilenceSound(state: ActiveSessionState): Boolean {
        if (!state.isRinging) return false
        if (!state.initial100mCleared) {
            return state.travelledMeters >= INITIAL_SILENCE_METERS
        }
        val movedSinceTimeout = (state.travelledMeters - state.phaseStartTravelledMeters).coerceAtLeast(0.0)
        val requiredResume = minOf(TIMEOUT_RESUME_METERS, state.remainingMeters)
        return movedSinceTimeout >= requiredResume
    }

    /** Computes deadline duration in milliseconds from remaining distance ETA plus buffer (3 or 4 min). */
    fun computeAllowanceMillis(
        remainingMeters: Double,
        paceMode: PaceMode,
        bufferMinutes: Int,
        routeEta: RouteEtaResult? = null
    ): Long {
        val safeRemainingKm = (remainingMeters / 1000.0).coerceAtLeast(0.0)
        val etaMinutes = when {
            routeEta != null && !routeEta.isFallback && paceMode == PaceMode.WALK ->
                routeEta.durationMinutes.coerceAtLeast(0.0)
            routeEta != null && !routeEta.isFallback && paceMode == PaceMode.RUN ->
                minOf(
                    routeEta.durationMinutes.coerceAtLeast(0.0),
                    (routeEta.distanceMeters / 1000.0).coerceAtLeast(0.0) * paceMode.minutesPerKm
                )
            else -> safeRemainingKm * paceMode.minutesPerKm
        }
        val safeBuffer = if (bufferMinutes in AlarmSettings.VALID_BUFFER_OPTIONS) {
            bufferMinutes
        } else {
            AlarmSettings.DEFAULT_BUFFER_MINUTES
        }
        val totalMinutes = etaMinutes + safeBuffer
        return (totalMinutes * 60_000.0).toLong().coerceAtLeast(safeBuffer * 60_000L)
    }

    /** Transitions state when sound is silenced and post-movement deadline begins. */
    fun onSoundSilenced(
        state: ActiveSessionState,
        nowMs: Long,
        routeEta: RouteEtaResult? = null
    ): ActiveSessionState {
        val etaBasisMeters = if (state.mode == AlarmMode.SAVED_PLACE && routeEta != null) {
            routeEta.distanceMeters
        } else {
            state.remainingMeters
        }
        val allowanceMs = computeAllowanceMillis(
            remainingMeters = etaBasisMeters,
            paceMode = state.paceMode,
            bufferMinutes = state.bufferMinutes,
            routeEta = routeEta
        )
        val etaMinutesUsed = (allowanceMs / 60_000.0) - state.bufferMinutes
        return state.copy(
            initial100mCleared = true,
            isRinging = false,
            isCountingDown = true,
            deadlineMs = nowMs + allowanceMs,
            lastEtaMinutes = etaMinutesUsed.coerceAtLeast(0.0),
            lastEtaIsFallback = routeEta?.isFallback ?: true
        )
    }

    /**
     * Transitions state when deadline expires before completion:
     * preserves [ActiveSessionState.travelledMeters] untouched and re-rings.
     */
    fun onTimeoutExpired(state: ActiveSessionState): ActiveSessionState =
        state.copy(
            isCountingDown = false,
            isRinging = true,
            deadlineMs = 0L,
            phaseStartTravelledMeters = state.travelledMeters,
            timeoutsCount = state.timeoutsCount + 1
        )
}
