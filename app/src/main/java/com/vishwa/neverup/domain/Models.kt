package com.vishwa.neverup.domain

import java.util.Calendar

enum class AlarmMode {
    DISTANCE,
    SAVED_PLACE
}

enum class PaceMode(val minutesPerKm: Int, val label: String) {
    WALK(12, "Walk (12 min/km)"),
    RUN(6, "Run (6 min/km)");

    companion object {
        fun fromMinutes(minutes: Int): PaceMode =
            if (minutes == RUN.minutesPerKm) RUN else WALK
    }
}

data class LatLng(
    val latitude: Double,
    val longitude: Double
)

data class GpsPoint(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float,
    val timestampMs: Long,
    val provider: String = "gps",
    val speedMps: Float? = null
)

enum class GpsStatus {
    SEARCHING,
    ACTIVE,
    PAUSED_PERMISSION_MISSING,
    PAUSED_GPS_DISABLED,
    STALE_SIGNAL
}

enum class RejectionReason {
    INVALID_COORDINATES,
    POOR_ACCURACY,
    STALE_TIMESTAMP,
    DUPLICATE_OR_OLD_TIMESTAMP,
    GPS_JUMP,
    GAP_REANCHOR,
    DRIFT_OR_TOO_SMALL
}

enum class EtaSource {
    OSM_ROUTING,
    PACE_FALLBACK
}

data class RouteEtaResult(
    val distanceMeters: Double,
    val durationMinutes: Double,
    val source: EtaSource,
    val isFallback: Boolean,
    val polyline: List<LatLng> = emptyList(),
    val attribution: String? = null
)

enum class CompletionMethod {
    DISTANCE_GOAL,
    PLACE_ARRIVAL,
    EMERGENCY_WORDS
}

data class AlarmSettings(
    val enabled: Boolean = false,
    val hour: Int = 6,
    val minute: Int = 30,
    val repeatDays: Set<Int> = ALL_DAYS,
    val mode: AlarmMode = AlarmMode.DISTANCE,
    val targetKm: Int = 1,
    val paceMode: PaceMode = PaceMode.WALK,
    val bufferMinutes: Int = DEFAULT_BUFFER_MINUTES,
    val selectedPlaceId: String? = null
) {
    companion object {
        const val DEFAULT_BUFFER_MINUTES = 4
        val VALID_BUFFER_OPTIONS = listOf(3, 4)
        val ALL_DAYS: Set<Int> = setOf(
            Calendar.SUNDAY,
            Calendar.MONDAY,
            Calendar.TUESDAY,
            Calendar.WEDNESDAY,
            Calendar.THURSDAY,
            Calendar.FRIDAY,
            Calendar.SATURDAY
        )
    }
}

data class SavedPlace(
    val id: String,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val createdAtMs: Long,
    val source: String = "GPS",
    val accuracyMeters: Float? = null
)

data class ActiveSessionState(
    val sessionId: String,
    val dateKey: String,
    val startedAtMs: Long,
    val mode: AlarmMode,
    val paceMode: PaceMode,
    val targetMeters: Double,
    val bufferMinutes: Int,
    val selectedPlaceId: String?,
    val selectedPlaceName: String?,
    val selectedPlaceLat: Double?,
    val selectedPlaceLng: Double?,
    val travelledMeters: Double = 0.0,
    val initial100mCleared: Boolean = false,
    val phaseStartTravelledMeters: Double = 0.0,
    val isCountingDown: Boolean = false,
    val isRinging: Boolean = true,
    val deadlineMs: Long = 0L,
    val timeoutsCount: Int = 0,
    val lastEtaMinutes: Double = 0.0,
    val lastEtaIsFallback: Boolean = true,
    val routePoints: List<LatLng> = emptyList()
) {
    val remainingMeters: Double
        get() = (targetMeters - travelledMeters).coerceAtLeast(0.0)
}

data class SessionHistoryEntry(
    val id: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val mode: AlarmMode,
    val targetLabel: String,
    val targetMeters: Double,
    val completedMeters: Double,
    val completionMethod: CompletionMethod,
    val timeoutsCount: Int
)
