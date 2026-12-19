package com.vishwa.neverup.domain

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class GpsFilterConfig(
    val maxAccuracyMeters: Float = 35f,
    val maxStaleAgeMs: Long = 15_000L,
    val maxGapSeconds: Double = 30.0,
    val maxPlausibleSpeedMps: Double = 7.5,
    val jumpDistanceMeters: Double = 60.0,
    val jumpWindowSeconds: Double = 5.0,
    val minSegmentMeters: Double = 5.0,
    val accuracyDriftFactor: Double = 0.55,
    val maxDriftGateMeters: Double = 15.0,
    val minPlausibleSpeedMps: Double = 0.45
)

data class GpsProcessOutcome(
    val accepted: Boolean,
    val addedMeters: Double,
    val totalTravelledMeters: Double,
    val rejectionReason: RejectionReason? = null
)

/**
 * Stateful GPS distance validator and accumulator.
 * Rejects stale, inaccurate, teleport/jump, and stationary-drift fixes while preserving
 * genuine walking/running path segments including turn-arounds.
 */
class GpsDistanceTracker(
    private val config: GpsFilterConfig = GpsFilterConfig(),
    initialTravelledMeters: Double = 0.0,
    initialLastAccepted: GpsPoint? = null,
    initialRoutePoints: List<LatLng> = emptyList()
) {
    var travelledMeters: Double = initialTravelledMeters
        private set

    var lastAcceptedPoint: GpsPoint? = initialLastAccepted
        private set

    private val _routePoints = initialRoutePoints.toMutableList()
    val routePoints: List<LatLng>
        get() = _routePoints.toList()

    var rawCount: Int = 0
        private set

    var acceptedCount: Int = 0
        private set

    var lastAccuracyMeters: Float? = null
        private set

    var lastRejectionReason: RejectionReason? = null
        private set

    private val _rejectionCounts = mutableMapOf<RejectionReason, Int>()
    val rejectionCounts: Map<RejectionReason, Int>
        get() = _rejectionCounts.toMap()

    fun processPoint(point: GpsPoint, nowMs: Long = point.timestampMs): GpsProcessOutcome {
        rawCount++
        lastAccuracyMeters = point.accuracyMeters

        if (!isValidLatLng(point.latitude, point.longitude)) {
            return reject(RejectionReason.INVALID_COORDINATES)
        }
        if (point.accuracyMeters <= 0f || point.accuracyMeters > config.maxAccuracyMeters) {
            return reject(RejectionReason.POOR_ACCURACY)
        }
        if (nowMs - point.timestampMs > config.maxStaleAgeMs) {
            return reject(RejectionReason.STALE_TIMESTAMP)
        }

        val previous = lastAcceptedPoint
        if (previous == null) {
            acceptAnchor(point)
            return GpsProcessOutcome(
                accepted = true,
                addedMeters = 0.0,
                totalTravelledMeters = travelledMeters
            )
        }

        val dtMs = point.timestampMs - previous.timestampMs
        if (dtMs <= 0L) {
            return reject(RejectionReason.DUPLICATE_OR_OLD_TIMESTAMP)
        }
        val dtSeconds = dtMs / 1000.0
        val segmentMeters = haversineMeters(
            previous.latitude,
            previous.longitude,
            point.latitude,
            point.longitude
        )

        // After a prolonged GPS dropout, re-anchor without fabricating distance across the gap.
        if (dtSeconds > config.maxGapSeconds) {
            lastAcceptedPoint = point
            acceptedCount++
            _routePoints.add(LatLng(point.latitude, point.longitude))
            recordRejection(RejectionReason.GAP_REANCHOR)
            return GpsProcessOutcome(
                accepted = true,
                addedMeters = 0.0,
                totalTravelledMeters = travelledMeters,
                rejectionReason = RejectionReason.GAP_REANCHOR
            )
        }

        val impliedSpeedMps = segmentMeters / dtSeconds
        if (impliedSpeedMps > config.maxPlausibleSpeedMps ||
            (segmentMeters > config.jumpDistanceMeters && dtSeconds < config.jumpWindowSeconds)
        ) {
            return reject(RejectionReason.GPS_JUMP)
        }

        val avgAccuracy = (previous.accuracyMeters + point.accuracyMeters) / 2.0
        val driftThreshold = max(
            config.minSegmentMeters,
            min(config.maxDriftGateMeters, avgAccuracy * config.accuracyDriftFactor)
        )
        if (segmentMeters < driftThreshold || impliedSpeedMps < config.minPlausibleSpeedMps) {
            return reject(RejectionReason.DRIFT_OR_TOO_SMALL)
        }

        // If reported hardware speed is explicitly near zero and movement isn't decisively outside
        // the accuracy circle, avoid accumulating stationary drift.
        val hardwareSpeed = point.speedMps
        if (hardwareSpeed != null && hardwareSpeed in 0f..0.25f && segmentMeters < avgAccuracy * 0.9) {
            return reject(RejectionReason.DRIFT_OR_TOO_SMALL)
        }

        travelledMeters += segmentMeters
        lastAcceptedPoint = point
        acceptedCount++
        lastRejectionReason = null
        _routePoints.add(LatLng(point.latitude, point.longitude))

        return GpsProcessOutcome(
            accepted = true,
            addedMeters = segmentMeters,
            totalTravelledMeters = travelledMeters
        )
    }

    private fun acceptAnchor(point: GpsPoint) {
        lastAcceptedPoint = point
        acceptedCount++
        lastRejectionReason = null
        _routePoints.add(LatLng(point.latitude, point.longitude))
    }

    private fun reject(reason: RejectionReason): GpsProcessOutcome {
        recordRejection(reason)
        return GpsProcessOutcome(
            accepted = false,
            addedMeters = 0.0,
            totalTravelledMeters = travelledMeters,
            rejectionReason = reason
        )
    }

    private fun recordRejection(reason: RejectionReason) {
        lastRejectionReason = reason
        _rejectionCounts[reason] = (_rejectionCounts[reason] ?: 0) + 1
    }

    companion object {
        private const val EARTH_RADIUS_METERS = 6_371_000.0

        fun isValidLatLng(lat: Double, lng: Double): Boolean {
            if (lat.isNaN() || lng.isNaN() || lat.isInfinite() || lng.isInfinite()) return false
            if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return false
            if (lat == 0.0 && lng == 0.0) return false
            return true
        }

        fun haversineMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
            val dLat = Math.toRadians(lat2 - lat1)
            val dLng = Math.toRadians(lng2 - lng1)
            val a = sin(dLat / 2.0) * sin(dLat / 2.0) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
                sin(dLng / 2.0) * sin(dLng / 2.0)
            val c = 2.0 * atan2(sqrt(a), sqrt(1.0 - a))
            return EARTH_RADIUS_METERS * c
        }
    }
}
