package com.vishwa.neverup.data

import com.vishwa.neverup.domain.EtaSource
import com.vishwa.neverup.domain.GpsDistanceTracker
import com.vishwa.neverup.domain.LatLng
import com.vishwa.neverup.domain.PaceMode
import com.vishwa.neverup.domain.RouteEtaResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/** Replaceable abstraction for estimating remaining walking/running time and optional route geometry. */
interface RouteEtaProvider {
    suspend fun estimateRemaining(
        origin: LatLng?,
        destination: LatLng?,
        remainingMeters: Double,
        paceMode: PaceMode
    ): RouteEtaResult
}

/** Deterministic fallback ETA using 12 min/km (walk) or 6 min/km (run). */
class PaceFallbackRouteEtaProvider : RouteEtaProvider {
    override suspend fun estimateRemaining(
        origin: LatLng?,
        destination: LatLng?,
        remainingMeters: Double,
        paceMode: PaceMode
    ): RouteEtaResult {
        val distance = if (origin != null && destination != null) {
            GpsDistanceTracker.haversineMeters(
                origin.latitude,
                origin.longitude,
                destination.latitude,
                destination.longitude
            )
        } else {
            remainingMeters.coerceAtLeast(0.0)
        }
        val durationMin = (distance / 1000.0) * paceMode.minutesPerKm
        return RouteEtaResult(
            distanceMeters = distance,
            durationMinutes = durationMin,
            source = EtaSource.PACE_FALLBACK,
            isFallback = true,
            polyline = emptyList(),
            attribution = "Fallback pace (${paceMode.minutesPerKm} min/km)"
        )
    }
}

/** Pure JSON parser for OSRM GeoJSON route responses, unit-tested without network access. */
object OsrmResponseParser {
    private const val MIN_PLAUSIBLE_WALK_MIN_PER_KM = 3.0

    fun parse(jsonBody: String): RouteEtaResult? {
        return try {
            val root = JSONObject(jsonBody)
            if (root.optString("code") != "Ok") return null
            val routes = root.optJSONArray("routes") ?: return null
            if (routes.length() == 0) return null
            val route = routes.getJSONObject(0)
            val distanceMeters = route.optDouble("distance", -1.0)
            val durationSeconds = route.optDouble("duration", -1.0)
            if (distanceMeters <= 0.0 || durationSeconds <= 0.0) return null

            val durationMinutes = durationSeconds / 60.0
            val km = distanceMeters / 1000.0
            // Reject obviously non-pedestrian responses (e.g. car speed < 3 min/km on routes > 200m).
            if (distanceMeters > 200.0 && (durationMinutes / km) < MIN_PLAUSIBLE_WALK_MIN_PER_KM) {
                return null
            }

            val polylinePoints = mutableListOf<LatLng>()
            val geom = route.optJSONObject("geometry")
            val coords = geom?.optJSONArray("coordinates")
            if (coords != null) {
                for (i in 0 until coords.length()) {
                    val pair = coords.optJSONArray(i) ?: continue
                    if (pair.length() < 2) continue
                    val lng = pair.optDouble(0, Double.NaN)
                    val lat = pair.optDouble(1, Double.NaN)
                    if (GpsDistanceTracker.isValidLatLng(lat, lng)) {
                        polylinePoints.add(LatLng(lat, lng))
                    }
                }
            }

            RouteEtaResult(
                distanceMeters = distanceMeters,
                durationMinutes = durationMinutes,
                source = EtaSource.OSM_ROUTING,
                isFallback = false,
                polyline = polylinePoints,
                attribution = "OpenStreetMap / FOSSGIS OSRM foot routing"
            )
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * OpenStreetMap pedestrian routing ETA provider using FOSSGIS OSRM routed-foot,
 * gracefully falling back to [PaceFallbackRouteEtaProvider] when offline, unroutable, or rate-limited.
 */
class OsrmRouteEtaProvider(
    private val fallback: RouteEtaProvider = PaceFallbackRouteEtaProvider(),
    private val userAgent: String = "NeverEverGiveUpAlarm/1.1 (com.vishwa.neverup)"
) : RouteEtaProvider {

    override suspend fun estimateRemaining(
        origin: LatLng?,
        destination: LatLng?,
        remainingMeters: Double,
        paceMode: PaceMode
    ): RouteEtaResult {
        if (origin == null || destination == null) {
            return fallback.estimateRemaining(origin, destination, remainingMeters, paceMode)
        }
        val directMeters = GpsDistanceTracker.haversineMeters(
            origin.latitude,
            origin.longitude,
            destination.latitude,
            destination.longitude
        )
        if (directMeters < 15.0) {
            return fallback.estimateRemaining(origin, destination, directMeters, paceMode)
        }

        val remote = withContext(Dispatchers.IO) {
            fetchOsrmFootRoute(origin, destination)
        }
        return remote ?: fallback.estimateRemaining(origin, destination, remainingMeters, paceMode)
    }

    private fun fetchOsrmFootRoute(origin: LatLng, destination: LatLng): RouteEtaResult? {
        val urlStr =
            "https://routing.openstreetmap.de/routed-foot/route/v1/foot/" +
                "${origin.longitude},${origin.latitude};${destination.longitude},${destination.latitude}" +
                "?overview=full&geometries=geojson"
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5000
                readTimeout = 6000
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                return null
            }
            val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
            OsrmResponseParser.parse(body)
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
