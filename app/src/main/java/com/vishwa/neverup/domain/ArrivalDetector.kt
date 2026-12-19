package com.vishwa.neverup.domain

data class ArrivalStatus(
    val arrived: Boolean,
    val distanceMeters: Double?,
    val consecutiveInsideCount: Int,
    val requiredConsecutiveFixes: Int,
    val rejectedReason: RejectionReason? = null
)

/**
 * Confirms destination arrival within 20 m only after multiple consecutive accurate,
 * non-jump GPS fixes inside the destination radius.
 */
class ArrivalDetector(
    private val arrivalRadiusMeters: Double = ARRIVAL_RADIUS_METERS,
    private val maxAccuracyMeters: Float = MAX_ARRIVAL_ACCURACY_METERS,
    private val requiredConsecutiveFixes: Int = REQUIRED_CONSECUTIVE_FIXES,
    private val maxStaleAgeMs: Long = 15_000L,
    private val maxPlausibleSpeedMps: Double = 7.5
) {
    private var consecutiveInside = 0
    private var lastValidPoint: GpsPoint? = null

    fun evaluate(
        point: GpsPoint,
        destination: LatLng,
        nowMs: Long = point.timestampMs
    ): ArrivalStatus {
        if (!GpsDistanceTracker.isValidLatLng(point.latitude, point.longitude)) {
            return status(arrived = false, distance = null, reason = RejectionReason.INVALID_COORDINATES)
        }
        if (point.accuracyMeters <= 0f || point.accuracyMeters > maxAccuracyMeters) {
            return status(arrived = false, distance = null, reason = RejectionReason.POOR_ACCURACY)
        }
        if (nowMs - point.timestampMs > maxStaleAgeMs) {
            return status(arrived = false, distance = null, reason = RejectionReason.STALE_TIMESTAMP)
        }

        val prev = lastValidPoint
        if (prev != null) {
            val dtMs = point.timestampMs - prev.timestampMs
            if (dtMs <= 0L) {
                return status(arrived = false, distance = null, reason = RejectionReason.DUPLICATE_OR_OLD_TIMESTAMP)
            }
            val dtSec = dtMs / 1000.0
            val moveMeters = GpsDistanceTracker.haversineMeters(
                prev.latitude,
                prev.longitude,
                point.latitude,
                point.longitude
            )
            if (dtSec <= 20.0 && moveMeters / dtSec > maxPlausibleSpeedMps) {
                return status(arrived = false, distance = null, reason = RejectionReason.GPS_JUMP)
            }
        }

        lastValidPoint = point
        val distanceToDest = GpsDistanceTracker.haversineMeters(
            point.latitude,
            point.longitude,
            destination.latitude,
            destination.longitude
        )

        if (distanceToDest <= arrivalRadiusMeters) {
            consecutiveInside++
        } else {
            consecutiveInside = 0
        }

        return status(
            arrived = consecutiveInside >= requiredConsecutiveFixes,
            distance = distanceToDest,
            reason = null
        )
    }

    fun reset() {
        consecutiveInside = 0
        lastValidPoint = null
    }

    private fun status(arrived: Boolean, distance: Double?, reason: RejectionReason?): ArrivalStatus =
        ArrivalStatus(
            arrived = arrived,
            distanceMeters = distance,
            consecutiveInsideCount = consecutiveInside,
            requiredConsecutiveFixes = requiredConsecutiveFixes,
            rejectedReason = reason
        )

    companion object {
        const val ARRIVAL_RADIUS_METERS = 20.0
        const val MAX_ARRIVAL_ACCURACY_METERS = 25f
        const val REQUIRED_CONSECUTIVE_FIXES = 3
    }
}
