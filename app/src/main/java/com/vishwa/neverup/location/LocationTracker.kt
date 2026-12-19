package com.vishwa.neverup.location

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationAvailability
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.vishwa.neverup.domain.GpsPoint
import com.vishwa.neverup.domain.GpsStatus

/**
 * Provides active high-accuracy location updates using FusedLocationProviderClient
 * with automatic fallback to Android LocationManager GPS_PROVIDER, and reports
 * GPS-disabled / permission-missing states without inventing distance.
 */
class LocationTracker(
    context: Context,
    private val onPoint: (GpsPoint) -> Unit,
    private val onStatusChange: (GpsStatus) -> Unit
) {
    private val appContext = context.applicationContext
    private val locationManager = appContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private var fusedClient: FusedLocationProviderClient? = null
    private var fusedCallback: LocationCallback? = null
    private var legacyListener: LocationListener? = null
    private var providerReceiverRegistered = false
    private var started = false

    private val providerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!started) return
            if (!isLocationEnabled()) {
                onStatusChange(GpsStatus.PAUSED_GPS_DISABLED)
            } else {
                onStatusChange(GpsStatus.SEARCHING)
            }
        }
    }

    fun isLocationEnabled(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            locationManager.isLocationEnabled
        } else {
            locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
        }
    }

    fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    fun start() {
        if (started) return
        val fine = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) {
            onStatusChange(GpsStatus.PAUSED_PERMISSION_MISSING)
            return
        }
        if (!isLocationEnabled()) {
            onStatusChange(GpsStatus.PAUSED_GPS_DISABLED)
        } else {
            onStatusChange(GpsStatus.SEARCHING)
        }

        registerProviderReceiver()
        started = true

        val playAvailable = try {
            GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(appContext) ==
                ConnectionResult.SUCCESS
        } catch (_: Exception) {
            false
        }

        if (playAvailable && startFused(fine, coarse)) {
            return
        }
        startLegacyGps(fine, coarse)
    }

    fun stop() {
        started = false
        unregisterProviderReceiver()
        fusedCallback?.let { cb ->
            try {
                fusedClient?.removeLocationUpdates(cb)
            } catch (_: Exception) {
            }
        }
        fusedCallback = null
        legacyListener?.let { listener ->
            try {
                locationManager.removeUpdates(listener)
            } catch (_: Exception) {
            }
        }
        legacyListener = null
    }

    private fun startFused(fine: Boolean, coarse: Boolean): Boolean {
        if (!fine && !coarse) return false
        return try {
            val client = LocationServices.getFusedLocationProviderClient(appContext)
            val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2000L)
                .setMinUpdateIntervalMillis(1500L)
                .setWaitForAccurateLocation(false)
                .build()
            val callback = object : LocationCallback() {
                override fun onLocationResult(result: LocationResult) {
                    val loc = result.lastLocation ?: return
                    emitLocation(loc)
                }

                override fun onLocationAvailability(availability: LocationAvailability) {
                    if (!availability.isLocationAvailable && !isLocationEnabled()) {
                        onStatusChange(GpsStatus.PAUSED_GPS_DISABLED)
                    }
                }
            }
            fusedClient = client
            fusedCallback = callback
            client.requestLocationUpdates(request, callback, Looper.getMainLooper())
            true
        } catch (_: SecurityException) {
            onStatusChange(GpsStatus.PAUSED_PERMISSION_MISSING)
            false
        } catch (_: Exception) {
            false
        }
    }

    private fun startLegacyGps(fine: Boolean, coarse: Boolean) {
        if (!fine && !coarse) return
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                emitLocation(location)
            }

            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}

            override fun onProviderEnabled(provider: String) {
                onStatusChange(GpsStatus.SEARCHING)
            }

            override fun onProviderDisabled(provider: String) {
                if (!isLocationEnabled()) {
                    onStatusChange(GpsStatus.PAUSED_GPS_DISABLED)
                }
            }
        }
        legacyListener = listener
        try {
            locationManager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                2000L,
                2f,
                listener,
                Looper.getMainLooper()
            )
        } catch (_: SecurityException) {
            onStatusChange(GpsStatus.PAUSED_PERMISSION_MISSING)
        } catch (_: Exception) {
        }
    }

    private fun emitLocation(loc: Location) {
        val accuracy = if (loc.hasAccuracy()) loc.accuracy else 999f
        val speed = if (loc.hasSpeed()) loc.speed else null
        val point = GpsPoint(
            latitude = loc.latitude,
            longitude = loc.longitude,
            accuracyMeters = accuracy,
            timestampMs = loc.time.takeIf { it > 0L } ?: System.currentTimeMillis(),
            provider = loc.provider ?: "gps",
            speedMps = speed
        )
        onPoint(point)
    }

    private fun registerProviderReceiver() {
        if (providerReceiverRegistered) return
        val filter = IntentFilter(LocationManager.PROVIDERS_CHANGED_ACTION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(providerReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            appContext.registerReceiver(providerReceiver, filter)
        }
        providerReceiverRegistered = true
    }

    private fun unregisterProviderReceiver() {
        if (!providerReceiverRegistered) return
        try {
            appContext.unregisterReceiver(providerReceiver)
        } catch (_: Exception) {
        }
        providerReceiverRegistered = false
    }
}
