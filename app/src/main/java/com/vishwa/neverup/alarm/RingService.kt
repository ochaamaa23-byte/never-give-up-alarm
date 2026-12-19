package com.vishwa.neverup.alarm

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.content.ContextCompat
import com.vishwa.neverup.R
import com.vishwa.neverup.data.SettingsRepository
import com.vishwa.neverup.domain.AlarmMode
import com.vishwa.neverup.ui.RingActivity

/**
 * Foreground service handling active alarm playback, lock-screen alert notification,
 * Android 14 FGS-safe location upgrade, and session lifecycle.
 */
class RingService : Service(), LocationListener {

    private val prefs: SharedPreferences by lazy {
        getSharedPreferences(SettingsRepository.PREFS_NAME, Context.MODE_PRIVATE)
    }
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var alarmPlayer: AlarmPlayer
    private var locationManager: LocationManager? = null
    private var lastLocation: Location? = null
    private var uiAttached = false
    private var locationTrackingStarted = false

    private val deadlineCheck = object : Runnable {
        override fun run() {
            val counting = prefs.getBoolean("counting", false)
            val deadline = prefs.getLong("deadline", 0L)
            if (counting && System.currentTimeMillis() > deadline) {
                val walked = prefs.getFloat("walked", 0f)
                prefs.edit()
                    .putBoolean("counting", false)
                    .putFloat("phase_start_walked", walked)
                    .apply()
                alarmPlayer.start()
                updateNotification("Time expired. Alarm ringing again. Keep moving.")
            }
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        alarmPlayer = AlarmPlayer(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                finishAlarm()
                return START_NOT_STICKY
            }
            ACTION_ATTACH_UI -> {
                uiAttached = true
                promoteForegroundAndTrack(ringIfNeeded = false)
                return START_STICKY
            }
            ACTION_RESTORE -> {
                beginOrRestoreAlarm(isRestore = true)
                return START_STICKY
            }
            else -> {
                beginOrRestoreAlarm(isRestore = false)
                return START_STICKY
            }
        }
    }

    private fun beginOrRestoreAlarm(isRestore: Boolean) {
        WakeLockHolder.acquire(this, 15 * 60_000L)
        createChannel(this)

        val settings = SettingsRepository(this).load()
        if (!isRestore) {
            prefs.edit()
                .putBoolean(KEY_SESSION_ACTIVE, true)
                .putBoolean("counting", false)
                .putFloat("walked", 0f)
                .putFloat("phase_start_walked", 0f)
                .putBoolean("initial_100m_cleared", false)
                .apply()
            lastLocation = null

            if (settings.enabled) {
                AlarmScheduler.scheduleNext(this, settings, System.currentTimeMillis() + 60_000L)
            }
        } else if (!prefs.getBoolean(KEY_SESSION_ACTIVE, false)) {
            stopSelf()
            return
        }

        promoteForegroundAndTrack(ringIfNeeded = true)

        handler.removeCallbacks(deadlineCheck)
        handler.post(deadlineCheck)

        val ringIntent = Intent(this, RingActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        try {
            startActivity(ringIntent)
        } catch (_: Exception) {
        }
    }

    private fun promoteForegroundAndTrack(ringIfNeeded: Boolean) {
        val notification = buildNotification(
            this,
            if (alarmPlayer.isPlaying) "Alarm ringing. Move 100 m to silence sound."
            else "Alarm active. Complete your goal to dismiss."
        )

        val hasFine = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasBg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val canIncludeLocationFgs = (hasFine || hasCoarse) && (hasBg || uiAttached)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var started = tryStartForeground(
                notification,
                if (canIncludeLocationFgs) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                } else {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                }
            )
            if (!started && canIncludeLocationFgs) {
                started = tryStartForeground(notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            }
            if (!started) {
                postFallbackAlarmNotification(this)
            }
        } else {
            startForeground(NOTIF_ID, notification)
        }

        if (ringIfNeeded && !prefs.getBoolean("counting", false)) {
            alarmPlayer.start()
        }

        if (canIncludeLocationFgs) {
            startTracking()
        }
    }

    private fun tryStartForeground(notification: Notification, type: Int): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                startForeground(NOTIF_ID, notification, type)
                true
            } catch (_: SecurityException) {
                false
            } catch (_: IllegalStateException) {
                false
            }
        } else {
            startForeground(NOTIF_ID, notification)
            true
        }
    }

    private fun startTracking() {
        if (locationTrackingStarted) return
        val fineGranted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarseGranted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!fineGranted && !coarseGranted) return

        try {
            val manager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
            locationManager = manager
            manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000L, 2f, this)
            locationTrackingStarted = true
        } catch (_: SecurityException) {
        } catch (_: Exception) {
        }
    }

    override fun onLocationChanged(loc: Location) {
        if (loc.hasAccuracy() && loc.accuracy > 35f) return

        val settings = SettingsRepository(this).load()
        if (settings.mode == AlarmMode.SAVED_PLACE) {
            checkPlaces(loc)
            return
        }

        val last = lastLocation
        lastLocation = loc
        if (last == null) return
        val step = last.distanceTo(loc)
        if (step < 3f || step > 60f) return

        val walked = prefs.getFloat("walked", 0f) + step
        prefs.edit().putFloat("walked", walked).apply()

        val targetMeters = settings.targetKm * 1000f
        if (walked >= targetMeters) {
            finishAlarm()
            return
        }

        val initialCleared = prefs.getBoolean("initial_100m_cleared", false)
        val phaseStart = prefs.getFloat("phase_start_walked", 0f)
        val remainingMeters = (targetMeters - walked).coerceAtLeast(0f)
        val neededToSilence = if (!initialCleared) {
            MOVE_START_METERS
        } else {
            minOf(50f, remainingMeters)
        }
        val movedThisPhase = if (!initialCleared) walked else (walked - phaseStart)

        if (alarmPlayer.isPlaying && movedThisPhase >= neededToSilence) {
            alarmPlayer.stop()
            val remainingKm = remainingMeters / 1000f
            val minutes = remainingKm * settings.paceMode.minutesPerKm + settings.bufferMinutes
            val deadline = System.currentTimeMillis() + (minutes * 60_000f).toLong()
            prefs.edit()
                .putBoolean("initial_100m_cleared", true)
                .putBoolean("counting", true)
                .putLong("deadline", deadline)
                .apply()
            updateNotification("Sound paused. Complete remaining distance before deadline.")
        }
    }

    private fun checkPlaces(loc: Location) {
        val raw = prefs.getString("places", "") ?: ""
        for (line in raw.split("\n")) {
            val p = line.split("|")
            if (p.size < 3) continue
            val lat = p[1].toDoubleOrNull() ?: continue
            val lng = p[2].toDoubleOrNull() ?: continue
            val place = Location("saved").apply {
                latitude = lat
                longitude = lng
            }
            if (loc.distanceTo(place) <= PLACE_RADIUS_METERS) {
                finishAlarm()
                return
            }
        }
    }

    private fun finishAlarm() {
        handler.removeCallbacks(deadlineCheck)
        alarmPlayer.stop()
        locationManager?.removeUpdates(this)
        locationTrackingStarted = false
        prefs.edit()
            .putBoolean(KEY_SESSION_ACTIVE, false)
            .putBoolean("counting", false)
            .putBoolean("initial_100m_cleared", false)
            .putFloat("walked", 0f)
            .putFloat("phase_start_walked", 0f)
            .apply()
        WakeLockHolder.release()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification(this, text))
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
    override fun onProviderEnabled(p: String) {}
    override fun onProviderDisabled(p: String) {}

    override fun onDestroy() {
        handler.removeCallbacks(deadlineCheck)
        locationManager?.removeUpdates(this)
        locationTrackingStarted = false
        alarmPlayer.stop()
        WakeLockHolder.release()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.vishwa.neverup.ACTION_START"
        const val ACTION_RESTORE = "com.vishwa.neverup.ACTION_RESTORE"
        const val ACTION_ATTACH_UI = "com.vishwa.neverup.ACTION_ATTACH_UI"
        const val ACTION_STOP = "com.vishwa.neverup.ACTION_STOP"
        const val KEY_SESSION_ACTIVE = "session_active"
        const val CHANNEL_ID = "never_up_alarm_v2"
        const val NOTIF_ID = 42
        const val MOVE_START_METERS = 100f
        const val PLACE_RADIUS_METERS = 20f

        fun createChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(NotificationManager::class.java)
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Never Ever Give Up Alarm",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Active alarm ringing and distance tracking alerts"
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    setBypassDnd(true)
                    setSound(null, null)
                    enableVibration(false)
                }
                nm.createNotificationChannel(channel)
            }
        }

        fun buildNotification(context: Context, text: String): Notification {
            val open = Intent(context, RingActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val pi = PendingIntent.getActivity(
                context,
                200,
                open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            return Notification.Builder(context, CHANNEL_ID)
                .setContentTitle(context.getString(R.string.app_name))
                .setContentText(text)
                .setSmallIcon(R.drawable.ic_alarm_notif)
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setFullScreenIntent(pi, true)
                .setContentIntent(pi)
                .build()
        }

        fun postFallbackAlarmNotification(context: Context) {
            createChannel(context)
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.notify(NOTIF_ID, buildNotification(context, "Alarm triggered. Tap to open and start."))
        }
    }
}
