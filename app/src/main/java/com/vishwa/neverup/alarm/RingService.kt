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
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.content.ContextCompat
import com.vishwa.neverup.R
import com.vishwa.neverup.data.ActiveSessionRepository
import com.vishwa.neverup.data.HistoryRepository
import com.vishwa.neverup.data.OsrmRouteEtaProvider
import com.vishwa.neverup.data.RouteEtaProvider
import com.vishwa.neverup.data.SavedPlacesRepository
import com.vishwa.neverup.data.SettingsRepository
import com.vishwa.neverup.domain.ActiveSessionState
import com.vishwa.neverup.domain.AlarmMode
import com.vishwa.neverup.domain.ArrivalDetector
import com.vishwa.neverup.domain.CompletionMethod
import com.vishwa.neverup.domain.DeadlineCalculator
import com.vishwa.neverup.domain.EtaSource
import com.vishwa.neverup.domain.GpsDistanceTracker
import com.vishwa.neverup.domain.GpsPoint
import com.vishwa.neverup.domain.GpsStatus
import com.vishwa.neverup.domain.LatLng
import com.vishwa.neverup.domain.RouteEtaResult
import com.vishwa.neverup.domain.SessionHistoryEntry
import com.vishwa.neverup.location.LocationTracker
import com.vishwa.neverup.ui.RingActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Foreground service coordinating alarm playback, validated GPS path accumulation,
 * post-100m routing/fallback deadlines, 20m destination arrival confirmation,
 * and durable session restoration across process death and reboot.
 */
class RingService : Service() {

    private val prefs: SharedPreferences by lazy {
        getSharedPreferences(SettingsRepository.PREFS_NAME, Context.MODE_PRIVATE)
    }
    private lateinit var activeSessionRepo: ActiveSessionRepository
    private lateinit var historyRepo: HistoryRepository
    private lateinit var settingsRepo: SettingsRepository
    private lateinit var savedPlacesRepo: SavedPlacesRepository
    private lateinit var alarmPlayer: AlarmPlayer
    private lateinit var locationTracker: LocationTracker
    private val routeEtaProvider: RouteEtaProvider = OsrmRouteEtaProvider()

    private val handler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var session: ActiveSessionState? = null
    private var distanceTracker = GpsDistanceTracker()
    private val arrivalDetector = ArrivalDetector()
    private var uiAttached = false
    private var trackingActive = false
    private var lastFixAtMs = 0L
    private var lastGpsPoint: GpsPoint? = null

    private val ticker = object : Runnable {
        override fun run() {
            val current = session
            if (current != null) {
                val now = System.currentTimeMillis()
                if (current.isCountingDown && now > current.deadlineMs) {
                    val timedOut = DeadlineCalculator.onTimeoutExpired(current)
                    session = timedOut
                    activeSessionRepo.save(timedOut)
                    alarmPlayer.start()
                    updateNotification("Time expired. Alarm ringing again. Resume moving.")
                }

                // Check GPS availability / staleness without inventing distance.
                if (trackingActive) {
                    when {
                        !locationTracker.hasLocationPermission() ->
                            publishGpsStatus(GpsStatus.PAUSED_PERMISSION_MISSING, null)
                        !locationTracker.isLocationEnabled() ->
                            publishGpsStatus(GpsStatus.PAUSED_GPS_DISABLED, null)
                        lastFixAtMs > 0L && now - lastFixAtMs > STALE_FIX_WARN_MS ->
                            publishGpsStatus(GpsStatus.STALE_SIGNAL, distanceTracker.lastAccuracyMeters)
                    }
                }
            }
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        activeSessionRepo = ActiveSessionRepository(this)
        historyRepo = HistoryRepository(this)
        settingsRepo = SettingsRepository(this)
        savedPlacesRepo = SavedPlacesRepository(this)
        alarmPlayer = AlarmPlayer(this)
        locationTracker = LocationTracker(
            context = this,
            onPoint = ::onGpsPointReceived,
            onStatusChange = { status -> publishGpsStatus(status, distanceTracker.lastAccuracyMeters) }
        )
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_EMERGENCY -> {
                completeSession(CompletionMethod.EMERGENCY_WORDS)
                return START_NOT_STICKY
            }
            ACTION_ATTACH_UI -> {
                uiAttached = true
                if (session == null) {
                    session = activeSessionRepo.load()
                    restoreTrackerFromSession(session)
                }
                if (session == null) {
                    val emptyNotif = buildNotification(this, "Alarm session ended.")
                    val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    } else {
                        0
                    }
                    tryStartForeground(emptyNotif, type)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return START_NOT_STICKY
                }
                promoteForegroundAndTrack(ringIfNeeded = false)
                return START_STICKY
            }
            ACTION_RESTORE -> {
                beginOrRestoreAlarm(isRestore = true)
                return START_STICKY
            }
            null -> {
                // Sticky service restarted by OS after process death.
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
        WakeLockHolder.acquire(this, 20 * 60_000L)
        createChannel(this)

        val now = System.currentTimeMillis()
        val settings = settingsRepo.load()

        if (!isRestore) {
            // New alarm session always starts at 0.0 m; never add previous day's distance.
            val places = savedPlacesRepo.list()
            val chosenPlace = savedPlacesRepo.getById(settings.selectedPlaceId) ?: places.firstOrNull()
            val fresh = ActiveSessionState(
                sessionId = UUID.randomUUID().toString(),
                dateKey = ActiveSessionRepository.dateKeyFor(now),
                startedAtMs = now,
                mode = settings.mode,
                paceMode = settings.paceMode,
                targetMeters = settings.targetKm * 1000.0,
                bufferMinutes = settings.bufferMinutes,
                selectedPlaceId = chosenPlace?.id,
                selectedPlaceName = chosenPlace?.name,
                selectedPlaceLat = chosenPlace?.latitude,
                selectedPlaceLng = chosenPlace?.longitude
            )
            session = fresh
            distanceTracker = GpsDistanceTracker()
            arrivalDetector.reset()
            lastFixAtMs = 0L
            lastGpsPoint = null
            activeSessionRepo.save(fresh)

            if (settings.enabled) {
                if (settings.repeatDays.isEmpty()) {
                    settingsRepo.save(settings.copy(enabled = false))
                    AlarmScheduler.cancel(this)
                } else {
                    AlarmScheduler.scheduleNext(this, settings, now + 60_000L)
                }
            }
        } else {
            var existing = activeSessionRepo.load()
            if (existing == null) {
                stopSelf()
                return
            }
            if (existing.isCountingDown && now > existing.deadlineMs) {
                existing = DeadlineCalculator.onTimeoutExpired(existing)
                activeSessionRepo.save(existing)
            }
            session = existing
            restoreTrackerFromSession(existing)
            arrivalDetector.reset()
        }

        publishGpsStatus(GpsStatus.SEARCHING, null)
        promoteForegroundAndTrack(ringIfNeeded = true)

        handler.removeCallbacks(ticker)
        handler.post(ticker)

        if (!isRestore || session?.isRinging == true) {
            val ringIntent = Intent(this, RingActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            try {
                startActivity(ringIntent)
            } catch (_: Exception) {
            }
        }
    }

    private fun restoreTrackerFromSession(state: ActiveSessionState?) {
        if (state == null) return
        distanceTracker = GpsDistanceTracker(
            initialTravelledMeters = state.travelledMeters,
            initialRoutePoints = state.routePoints
        )
    }

    private fun promoteForegroundAndTrack(ringIfNeeded: Boolean) {
        val current = session
        val notifText = when {
            current?.isRinging == true -> "Alarm ringing. Move 100 m to silence sound."
            current?.mode == AlarmMode.SAVED_PLACE -> "Go to ${current.selectedPlaceName ?: "saved place"}."
            else -> "Keep moving to finish remaining distance."
        }
        val notification = buildNotification(this, notifText)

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

        if (ringIfNeeded && current?.isRinging == true) {
            alarmPlayer.start()
        }

        if (canIncludeLocationFgs && !trackingActive) {
            locationTracker.start()
            trackingActive = true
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

    private fun onGpsPointReceived(point: GpsPoint) {
        val current = session ?: return
        val now = System.currentTimeMillis()
        lastFixAtMs = now
        lastGpsPoint = point
        publishGpsStatus(GpsStatus.ACTIVE, point.accuracyMeters)

        val outcome = distanceTracker.processPoint(point, now)
        var updated = if (outcome.accepted) {
            current.copy(
                travelledMeters = distanceTracker.travelledMeters,
                routePoints = distanceTracker.routePoints
            )
        } else {
            current
        }

        if (updated.mode == AlarmMode.DISTANCE && updated.travelledMeters >= updated.targetMeters) {
            session = updated
            activeSessionRepo.save(updated)
            completeSession(CompletionMethod.DISTANCE_GOAL)
            return
        }

        if (updated.mode == AlarmMode.SAVED_PLACE &&
            updated.selectedPlaceLat != null &&
            updated.selectedPlaceLng != null
        ) {
            val dest = LatLng(updated.selectedPlaceLat, updated.selectedPlaceLng)
            val arrival = arrivalDetector.evaluate(point, dest, now)
            prefs.edit()
                .putInt(KEY_ARRIVAL_CONSECUTIVE, arrival.consecutiveInsideCount)
                .putFloat(KEY_DEST_DISTANCE_METERS, (arrival.distanceMeters ?: -1.0).toFloat())
                .apply()

            if (arrival.arrived) {
                session = updated
                activeSessionRepo.save(updated)
                completeSession(CompletionMethod.PLACE_ARRIVAL)
                return
            }
        }

        if (DeadlineCalculator.shouldSilenceSound(updated)) {
            alarmPlayer.stop()
            val silenceStartMs = now
            val provisionalEta = if (
                updated.mode == AlarmMode.SAVED_PLACE &&
                updated.selectedPlaceLat != null &&
                updated.selectedPlaceLng != null
            ) {
                val straightMeters = GpsDistanceTracker.haversineMeters(
                    point.latitude,
                    point.longitude,
                    updated.selectedPlaceLat,
                    updated.selectedPlaceLng
                )
                RouteEtaResult(
                    distanceMeters = straightMeters,
                    durationMinutes = (straightMeters / 1000.0) * updated.paceMode.minutesPerKm,
                    source = EtaSource.PACE_FALLBACK,
                    isFallback = true
                )
            } else {
                null
            }
            updated = DeadlineCalculator.onSoundSilenced(updated, silenceStartMs, routeEta = provisionalEta)
            session = updated
            activeSessionRepo.save(updated)
            updateNotification("Sound paused. Complete goal before deadline.")

            if (updated.mode == AlarmMode.SAVED_PLACE &&
                updated.selectedPlaceLat != null &&
                updated.selectedPlaceLng != null
            ) {
                val origin = LatLng(point.latitude, point.longitude)
                val dest = LatLng(updated.selectedPlaceLat, updated.selectedPlaceLng)
                val snapSessionId = updated.sessionId
                val snapTimeouts = updated.timeoutsCount
                serviceScope.launch {
                    val routeEta = routeEtaProvider.estimateRemaining(
                        origin = origin,
                        destination = dest,
                        remainingMeters = updated.remainingMeters,
                        paceMode = updated.paceMode
                    )
                    val latest = session ?: return@launch
                    if (latest.sessionId == snapSessionId &&
                        latest.isCountingDown &&
                        latest.timeoutsCount == snapTimeouts
                    ) {
                        val refined = DeadlineCalculator.onSoundSilenced(
                            latest,
                            silenceStartMs,
                            routeEta = routeEta
                        )
                        session = refined
                        activeSessionRepo.save(refined)
                    }
                }
            }
        } else if (outcome.accepted) {
            session = updated
            activeSessionRepo.save(updated)
        }
    }

    private fun completeSession(method: CompletionMethod) {
        handler.removeCallbacks(ticker)
        alarmPlayer.stop()
        locationTracker.stop()
        trackingActive = false

        val finished = session ?: activeSessionRepo.load()
        if (finished != null) {
            val targetLabel = if (finished.mode == AlarmMode.SAVED_PLACE) {
                finished.selectedPlaceName ?: "Saved Place"
            } else {
                String.format(
                    java.util.Locale.US,
                    "%.2f km (%s)",
                    finished.targetMeters / 1000.0,
                    if (finished.paceMode.minutesPerKm == 6) "Run" else "Walk"
                )
            }
            historyRepo.prepend(
                SessionHistoryEntry(
                    id = finished.sessionId,
                    startedAtMs = finished.startedAtMs,
                    endedAtMs = System.currentTimeMillis(),
                    mode = finished.mode,
                    targetLabel = targetLabel,
                    targetMeters = finished.targetMeters,
                    completedMeters = finished.travelledMeters,
                    completionMethod = method,
                    timeoutsCount = finished.timeoutsCount
                )
            )
        }

        session = null
        activeSessionRepo.clear()
        prefs.edit()
            .remove(KEY_GPS_STATUS)
            .remove(KEY_GPS_ACCURACY)
            .remove(KEY_ARRIVAL_CONSECUTIVE)
            .remove(KEY_DEST_DISTANCE_METERS)
            .apply()

        WakeLockHolder.release()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun publishGpsStatus(status: GpsStatus, accuracyMeters: Float?) {
        prefs.edit()
            .putString(KEY_GPS_STATUS, status.name)
            .putFloat(KEY_GPS_ACCURACY, accuracyMeters ?: -1f)
            .apply()
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification(this, text))
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        serviceScope.cancel()
        locationTracker.stop()
        trackingActive = false
        alarmPlayer.stop()
        WakeLockHolder.release()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.vishwa.neverup.ACTION_START"
        const val ACTION_RESTORE = "com.vishwa.neverup.ACTION_RESTORE"
        const val ACTION_ATTACH_UI = "com.vishwa.neverup.ACTION_ATTACH_UI"
        const val ACTION_STOP_EMERGENCY = "com.vishwa.neverup.ACTION_STOP_EMERGENCY"

        const val KEY_GPS_STATUS = "gps_status"
        const val KEY_GPS_ACCURACY = "gps_accuracy"
        const val KEY_ARRIVAL_CONSECUTIVE = "arrival_consecutive"
        const val KEY_DEST_DISTANCE_METERS = "dest_distance_meters"

        const val CHANNEL_ID = "never_up_alarm_v2"
        const val NOTIF_ID = 42
        private const val STALE_FIX_WARN_MS = 20_000L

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
