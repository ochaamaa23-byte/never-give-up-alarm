package com.vishwa.neverup.data

import com.vishwa.neverup.domain.EtaSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class OsrmResponseParserTest {

    @Test
    fun `parses valid OSRM pedestrian GeoJSON response`() {
        val json = """
            {
              "code": "Ok",
              "routes": [
                {
                  "distance": 1900.0,
                  "duration": 1380.0,
                  "geometry": {
                    "type": "LineString",
                    "coordinates": [
                      [80.2707, 13.0827],
                      [80.2750, 13.0850],
                      [80.2807, 13.0877]
                    ]
                  }
                }
              ]
            }
        """.trimIndent()

        val result = OsrmResponseParser.parse(json)
        assertNotNull(result)
        assertEquals(EtaSource.OSM_ROUTING, result!!.source)
        assertFalse(result.isFallback)
        assertEquals(1900.0, result.distanceMeters, 0.1)
        assertEquals(23.0, result.durationMinutes, 0.1)
        assertEquals(3, result.polyline.size)
        assertEquals(13.0827, result.polyline[0].latitude, 0.0001)
    }

    @Test
    fun `rejects unrealistically fast car-profile durations`() {
        val carLikeJson = """
            {
              "code": "Ok",
              "routes": [
                {
                  "distance": 1841.3,
                  "duration": 151.3
                }
              ]
            }
        """.trimIndent()

        assertNull(OsrmResponseParser.parse(carLikeJson))
    }

    @Test
    fun `returns null on error response or invalid json`() {
        assertNull(OsrmResponseParser.parse("""{"code":"NoRoute","routes":[]}"""))
        assertNull(OsrmResponseParser.parse("not json"))
    }
}
