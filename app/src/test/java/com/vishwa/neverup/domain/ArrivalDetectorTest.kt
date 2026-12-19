package com.vishwa.neverup.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArrivalDetectorTest {

    private val dest = LatLng(13.0827, 80.2707)
    private val metersPerDegLat = 111_195.0

    private fun pointOffsetNorth(meters: Double, tMs: Long, accuracy: Float = 10f): GpsPoint =
        GpsPoint(
            latitude = dest.latitude + meters / metersPerDegLat,
            longitude = dest.longitude,
            accuracyMeters = accuracy,
            timestampMs = tMs
        )

    @Test
    fun `requires three consecutive accurate fixes within 20m`() {
        val detector = ArrivalDetector()
        val t0 = 1_000_000L

        val s1 = detector.evaluate(pointOffsetNorth(12.0, t0, 10f), dest, t0)
        assertFalse(s1.arrived)
        assertEquals(1, s1.consecutiveInsideCount)

        val s2 = detector.evaluate(pointOffsetNorth(10.0, t0 + 3_000L, 10f), dest, t0 + 3_000L)
        assertFalse(s2.arrived)
        assertEquals(2, s2.consecutiveInsideCount)

        val s3 = detector.evaluate(pointOffsetNorth(8.0, t0 + 6_000L, 10f), dest, t0 + 6_000L)
        assertTrue(s3.arrived)
        assertEquals(3, s3.consecutiveInsideCount)
    }

    @Test
    fun `poor accuracy fix and sudden GPS jump do not falsely trigger arrival`() {
        val detector = ArrivalDetector()
        val t0 = 1_000_000L

        // Start 200 m away
        val far = detector.evaluate(pointOffsetNorth(200.0, t0, 10f), dest, t0)
        assertFalse(far.arrived)

        // Sudden 200 m jump in 2 s inside radius
        val jump = detector.evaluate(pointOffsetNorth(5.0, t0 + 2_000L, 10f), dest, t0 + 2_000L)
        assertFalse(jump.arrived)
        assertEquals(RejectionReason.GPS_JUMP, jump.rejectedReason)

        // Inaccurate fix inside radius (accuracy 35 m > 25 m max)
        val inaccurate = detector.evaluate(pointOffsetNorth(5.0, t0 + 10_000L, 35f), dest, t0 + 10_000L)
        assertFalse(inaccurate.arrived)
        assertEquals(RejectionReason.POOR_ACCURACY, inaccurate.rejectedReason)
    }

    @Test
    fun `stepping outside 20m resets consecutive inside count`() {
        val detector = ArrivalDetector()
        val t0 = 1_000_000L

        detector.evaluate(pointOffsetNorth(12.0, t0, 8f), dest, t0)
        detector.evaluate(pointOffsetNorth(14.0, t0 + 3_000L, 8f), dest, t0 + 3_000L)
        val outside = detector.evaluate(pointOffsetNorth(28.0, t0 + 6_000L, 8f), dest, t0 + 6_000L)
        assertFalse(outside.arrived)
        assertEquals(0, outside.consecutiveInsideCount)
    }
}
