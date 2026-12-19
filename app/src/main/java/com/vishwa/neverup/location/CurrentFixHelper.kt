package com.vishwa.neverup.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.os.CancellationSignal
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.vishwa.neverup.domain.GpsPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

sealed class CurrentFixResult {
    data class Success(val point: GpsPoint) : CurrentFixResult()
    data class Error(val message: String) : CurrentFixResult()
}

/**
 * Actively requests a fresh high-accuracy location fix for saving places or computing route ETAs,
 * rather than failing when cached getLastKnownLocation() is null.
 */
object CurrentFixHelper {

    suspend fun fetchFreshFix(context: Context, timeoutMs: Long = 15_000L): CurrentFixResult {
        val appContext = context.applicationContext
        val fine = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) {
            return CurrentFixResult.Error("Location permission is not granted.")
        }

        val lm = appContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val locationOn = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lm.isLocationEnabled
        } else {
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }
        if (!locationOn) {
            return CurrentFixResult.Error("Phone Location / GPS is turned off. Turn on Location and retry.")
        }

        val playAvailable = try {
            GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(appContext) ==
                ConnectionResult.SUCCESS
        } catch (_: Exception) {
            false
        }

        if (playAvailable) {
            val fusedPoint = withTimeoutOrNull(timeoutMs) {
                requestFusedCurrent(appContext, fine, coarse)
            }
            if (fusedPoint != null) {
                return CurrentFixResult.Success(fusedPoint)
            }
        }

        val lmPoint = withTimeoutOrNull(timeoutMs) {
            requestLocationManagerFix(appContext, lm, fine, coarse)
        }
        if (lmPoint != null) {
            return CurrentFixResult.Success(lmPoint)
        }

        // Last resort: check if a recent (< 2 min) last-known fix exists.
        val recent = recentLastKnown(lm, fine, coarse)
        if (recent != null) {
            return CurrentFixResult.Success(recent)
        }

        return CurrentFixResult.Error(
            "Could not get a GPS fix in ${timeoutMs / 1000}s. Step near a window or outdoors, or pick the spot on the map."
        )
    }

    private suspend fun requestFusedCurrent(
        context: Context,
        fine: Boolean,
        coarse: Boolean
    ): GpsPoint? = suspendCancellableCoroutine { cont ->
        if (!fine && !coarse) {
            cont.resume(null)
            return@suspendCancellableCoroutine
        }
        val client = LocationServices.getFusedLocationProviderClient(context)
        val cts = CancellationTokenSource()
        cont.invokeOnCancellation { cts.cancel() }
        try {
            client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
                .addOnSuccessListener { loc ->
                    if (cont.isActive) {
                        cont.resume(loc?.toGpsPoint())
                    }
                }
                .addOnFailureListener {
                    if (cont.isActive) cont.resume(null)
                }
        } catch (_: SecurityException) {
            if (cont.isActive) cont.resume(null)
        }
    }

    private suspend fun requestLocationManagerFix(
        context: Context,
        lm: LocationManager,
        fine: Boolean,
        coarse: Boolean
    ): GpsPoint? = withContext(Dispatchers.Main) {
        if (!fine && !coarse) return@withContext null
        suspendCancellableCoroutine { cont ->
            val provider = when {
                fine && lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
                lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
                else -> LocationManager.GPS_PROVIDER
            }
            val signal = CancellationSignal()
            var finished = false

            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    if (!finished && cont.isActive) {
                        finished = true
                        try {
                            lm.removeUpdates(this)
                        } catch (_: Exception) {
                        }
                        cont.resume(location.toGpsPoint())
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onStatusChanged(p: String?, status: Int, extras: Bundle?) {}
            }

            cont.invokeOnCancellation {
                signal.cancel()
                try {
                    lm.removeUpdates(listener)
                } catch (_: Exception) {
                }
            }

            try {
                LocationManagerCompat.getCurrentLocation(
                    lm,
                    provider,
                    signal,
                    ContextCompat.getMainExecutor(context)
                ) { loc ->
                    if (!finished && cont.isActive) {
                        finished = true
                        cont.resume(loc?.toGpsPoint())
                    }
                }
            } catch (_: SecurityException) {
                if (!finished && cont.isActive) {
                    finished = true
                    cont.resume(null)
                }
            } catch (_: Exception) {
                try {
                    lm.requestLocationUpdates(provider, 1000L, 0f, listener, Looper.getMainLooper())
                } catch (_: Exception) {
                    if (!finished && cont.isActive) {
                        finished = true
                        cont.resume(null)
                    }
                }
            }
        }
    }

    private fun recentLastKnown(lm: LocationManager, fine: Boolean, coarse: Boolean): GpsPoint? {
        if (!fine && !coarse) return null
        val now = System.currentTimeMillis()
        val gps = try {
            if (fine) lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) else null
        } catch (_: SecurityException) {
            null
        }
        val net = try {
            lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        } catch (_: SecurityException) {
            null
        }
        val best = listOfNotNull(gps, net)
            .filter { now - it.time <= 120_000L }
            .minByOrNull { if (it.hasAccuracy()) it.accuracy else 999f }
        return best?.toGpsPoint()
    }

    private fun Location.toGpsPoint(): GpsPoint = GpsPoint(
        latitude = latitude,
        longitude = longitude,
        accuracyMeters = if (hasAccuracy()) accuracy else 50f,
        timestampMs = time.takeIf { it > 0L } ?: System.currentTimeMillis(),
        provider = provider ?: "gps",
        speedMps = if (hasSpeed()) speed else null
    )
}
