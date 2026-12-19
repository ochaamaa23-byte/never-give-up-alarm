package com.vishwa.neverup.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GpsDistanceTrackerTest {

    // Base point around Chennai (13.0827, 80.2707). 1 degree latitude ~ 111,195 m.
    private val baseLat = 13.0827
    private val baseLng = 80.2707
    private val metersPerDegLat = 111_195.0

    private fun pointAtNorthMeters(metersNorth: Double, tMs: Long, accuracy: Float = 8f): GpsPoint =
        GpsPoint(
            latitude = baseLat + (metersNorth / metersPerDegLat),
            longitude = baseLng,
            accuracyMeters = accuracy,
            timestampMs = tMs
        )

    @Test
    fun `valid 1 km walking route completes 1 km target within tight tolerance`() {
        val tracker = GpsDistanceTracker()
        var t = 1_000_000L
        // 100 steps of 10 m every 7 s (~1.43 m/s) = 1000 m total
        for (step in 0..100) {
            tracker.processPoint(pointAtNorthMeters(step * 10.0, t, accuracy = 8f), nowMs = t)
            t += 7_000L
        }
        assertEquals(1000.0, tracker.travelledMeters, 3.0)
        assertTrue(tracker.routePoints.size >= 100)
    }

    @Test
    fun `sudden GPS jump from 900m to 1100m does not complete 1km goal`() {
        val tracker = GpsDistanceTracker()
        var t = 1_000_000L
        for (step in 0..90) {
            tracker.processPoint(pointAtNorthMeters(step * 10.0, t, accuracy = 8f), nowMs = t)
            t += 7_000L
        }
        assertEquals(900.0, tracker.travelledMeters, 3.0)

        // Sudden 200 m jump in 2 seconds (100 m/s)
        val jumpOutcome = tracker.processPoint(pointAtNorthMeters(1100.0, t + 2_000L, accuracy = 10f), nowMs = t + 2_000L)
        assertFalse(jumpOutcome.accepted)
        assertEquals(RejectionReason.GPS_JUMP, jumpOutcome.rejectionReason)
        assertTrue(tracker.travelledMeters < 1000.0)
    }

    @Test
    fun `stationary GPS drift does not accumulate walking distance`() {
        val tracker = GpsDistanceTracker()
        var t = 1_000_000L
        // Anchor at 0m
        tracker.processPoint(pointAtNorthMeters(0.0, t, accuracy = 15f), nowMs = t)

        // Jitter +/- 4 m with 15 m accuracy (drift threshold ~8.25 m)
        val offsets = listOf(3.0, -2.5, 4.0, -3.5, 2.0, -4.0, 3.5, 0.0)
        for (offset in offsets) {
            t += 3_000L
            val out = tracker.processPoint(pointAtNorthMeters(offset, t, accuracy = 15f), nowMs = t)
            assertFalse(out.accepted)
        }
        assertEquals(0.0, tracker.travelledMeters, 0.001)
    }

    @Test
    fun `real turn-around backtracking path counts total path travelled`() {
        val tracker = GpsDistanceTracker()
        var t = 1_000_000L
        // Walk 500 m north
        for (step in 0..50) {
            tracker.processPoint(pointAtNorthMeters(step * 10.0, t, accuracy = 6f), nowMs = t)
            t += 7_000L
        }
        // Turn around and walk 500 m south back to start
        for (step in 49 downTo 0) {
            tracker.processPoint(pointAtNorthMeters(step * 10.0, t, accuracy = 6f), nowMs = t)
            t += 7_000L
        }
        assertEquals(1000.0, tracker.travelledMeters, 5.0)
    }

    @Test
    fun `temporary GPS loss preserves accumulated distance and does not fabricate across gap`() {
        val tracker = GpsDistanceTracker()
        var t = 1_000_000L
        for (step in 0..30) {
            tracker.processPoint(pointAtNorthMeters(step * 10.0, t, accuracy = 8f), nowMs = t)
            t += 7_000L
        }
        val beforeGap = tracker.travelledMeters
        assertEquals(300.0, beforeGap, 2.0)

        // 45-second GPS dropout while moving 150 m away
        t += 45_000L
        val reanchor = tracker.processPoint(pointAtNorthMeters(450.0, t, accuracy = 8f), nowMs = t)
        assertEquals(RejectionReason.GAP_REANCHOR, reanchor.rejectionReason)
        assertEquals(beforeGap, tracker.travelledMeters, 0.001)

        // Subsequent valid 10 m step continues from re-anchored point
        t += 7_000L
        val afterGap = tracker.processPoint(pointAtNorthMeters(460.0, t, accuracy = 8f), nowMs = t)
        assertTrue(afterGap.accepted)
        assertEquals(beforeGap + 10.0, tracker.travelledMeters, 1.0)
    }

    @Test
    fun `rejects poor accuracy and stale timestamps`() {
        val tracker = GpsDistanceTracker()
        val now = 2_000_000L
        val badAcc = tracker.processPoint(pointAtNorthMeters(0.0, now, accuracy = 65f), nowMs = now)
        assertFalse(badAcc.accepted)
        assertEquals(RejectionReason.POOR_ACCURACY, badAcc.rejectionReason)

        val stale = tracker.processPoint(pointAtNorthMeters(0.0, now - 25_000L, accuracy = 8f), nowMs = now)
        assertFalse(stale.accepted)
        assertEquals(RejectionReason.STALE_TIMESTAMP, stale.rejectionReason)
    }
}
