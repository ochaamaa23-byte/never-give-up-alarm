package com.vishwa.neverup.ui

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.vishwa.neverup.R
import com.vishwa.neverup.alarm.RingService
import com.vishwa.neverup.data.ActiveSessionRepository
import com.vishwa.neverup.data.OsrmRouteEtaProvider
import com.vishwa.neverup.data.SettingsRepository
import com.vishwa.neverup.domain.ActiveSessionState
import com.vishwa.neverup.domain.AlarmMode
import com.vishwa.neverup.domain.EmergencyChallengeEvaluator
import com.vishwa.neverup.domain.GpsStatus
import com.vishwa.neverup.domain.LatLng
import kotlinx.coroutines.launch
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Polyline
import java.util.Locale

/**
 * Active alarm screen displayed over the lock screen showing live Target / Travelled / Remaining
 * distance, deadline countdown, GPS quality status, OpenStreetMap route trace, and Emergency flow.
 */
class RingActivity : AppCompatActivity() {

    private lateinit var activeSessionRepo: ActiveSessionRepository
    private lateinit var targetView: TextView
    private lateinit var travelledView: TextView
    private lateinit var remainingView: TextView
    private lateinit var timeInfo: TextView
    private lateinit var gpsStatusView: TextView
    private lateinit var fixGpsButton: Button
    private lateinit var mapHolder: OsmMapHolder
    private lateinit var tiredButton: Button
    private lateinit var sampleView: TextView
    private lateinit var typeBox: EditText
    private lateinit var wordCount: TextView
    private lateinit var mismatchHint: TextView

    private var routeOverlay: Polyline? = null
    private var plannedRouteOverlay: Polyline? = null
    private var currentMarker: Marker? = null
    private var destinationOverlayAdded = false
    private var plannedRouteRequested = false
    private var lastRenderedPointCount = -1

    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            updateStatus()
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyLockScreenFlags()
        activeSessionRepo = ActiveSessionRepository(this)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // Prevent accidental dismissal via system Back button.
            }
        })

        val scroll = ScrollView(this).apply { setBackgroundColor(UiHelpers.BG) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = UiHelpers.dp(this@RingActivity, 18)
            setPadding(pad, UiHelpers.dp(this@RingActivity, 32), pad, pad)
        }
        scroll.addView(root)

        root.addView(UiHelpers.makeTitle(this, getString(R.string.app_name), 23f))

        val statsCard = UiHelpers.makeCard(this, UiHelpers.RED)
        targetView = UiHelpers.makeTitle(this, "", 19f)
        travelledView = UiHelpers.makeTitle(this, "", 19f)
        remainingView = UiHelpers.makeTitle(this, "", 19f)
        timeInfo = UiHelpers.makeBody(this, "", UiHelpers.TEXT_PRIMARY, 16f)
        gpsStatusView = UiHelpers.makeBody(this, "", UiHelpers.TEXT_SECONDARY, 14f)
        fixGpsButton = UiHelpers.makeButton(this, "Restore GPS / Permissions", UiHelpers.AMBER, UiHelpers.AMBER) {
            openLocationOrPermissionSettings()
        }.apply { visibility = View.GONE }

        statsCard.addView(targetView)
        statsCard.addView(travelledView, UiHelpers.marginTop(this, 4))
        statsCard.addView(remainingView, UiHelpers.marginTop(this, 4))
        statsCard.addView(timeInfo, UiHelpers.marginTop(this, 10))
        statsCard.addView(gpsStatusView, UiHelpers.marginTop(this, 6))
        statsCard.addView(fixGpsButton, UiHelpers.marginTop(this, 10))
        root.addView(statsCard, UiHelpers.marginTop(this, 14))

        mapHolder = OsmMapHelper.createMap(this)
        val mapParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            UiHelpers.dp(this, 240)
        ).apply {
            topMargin = UiHelpers.dp(this@RingActivity, 14)
        }
        root.addView(mapHolder.container, mapParams)

        root.addView(
            UiHelpers.makeBody(this, getString(R.string.safety_disclaimer), UiHelpers.AMBER, 13f),
            UiHelpers.marginTop(this, 12)
        )

        tiredButton = UiHelpers.makeButton(this, "Emergency: I cannot get up", UiHelpers.CARD, UiHelpers.AMBER) {
            sampleView.visibility = View.VISIBLE
            typeBox.visibility = View.VISIBLE
            wordCount.visibility = View.VISIBLE
            mismatchHint.visibility = View.VISIBLE
            tiredButton.visibility = View.GONE
            evaluateEmergencyInput(typeBox.text?.toString().orEmpty())
        }
        root.addView(tiredButton, UiHelpers.marginTop(this, 14))

        sampleView = UiHelpers.makeBody(this, EmergencyChallengeEvaluator.PASSAGE, UiHelpers.TEXT_PRIMARY, 16f).apply {
            visibility = View.GONE
        }
        root.addView(sampleView, UiHelpers.marginTop(this, 12))

        typeBox = EditText(this).apply {
            hint = "Type the 50 words above (case-insensitive)"
            setTextColor(UiHelpers.TEXT_PRIMARY)
            setHintTextColor(UiHelpers.TEXT_SECONDARY)
            visibility = View.GONE
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    evaluateEmergencyInput(s?.toString().orEmpty())
                }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        root.addView(typeBox, UiHelpers.marginTop(this, 10))

        wordCount = UiHelpers.makeBody(this, "", UiHelpers.TEXT_SECONDARY, 14f).apply {
            visibility = View.GONE
        }
        root.addView(wordCount, UiHelpers.marginTop(this, 6))

        mismatchHint = UiHelpers.makeBody(this, "", UiHelpers.AMBER, 14f).apply {
            visibility = View.GONE
        }
        root.addView(mismatchHint, UiHelpers.marginTop(this, 4))

        setContentView(scroll)
    }

    override fun onStart() {
        super.onStart()
        if (activeSessionRepo.load() == null) {
            finish()
            return
        }
        val attachIntent = Intent(this, RingService::class.java).apply {
            action = RingService.ACTION_ATTACH_UI
        }
        try {
            ContextCompat.startForegroundService(this, attachIntent)
        } catch (_: Exception) {
        }
    }

    override fun onResume() {
        super.onResume()
        mapHolder.mapView.onResume()
        handler.post(ticker)
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        mapHolder.mapView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        mapHolder.mapView.onDetach()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun applyLockScreenFlags() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.addFlags(
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
    }

    private fun updateStatus() {
        val state = activeSessionRepo.load()
        if (state == null) {
            finish()
            return
        }

        val p = getSharedPreferences(SettingsRepository.PREFS_NAME, Context.MODE_PRIVATE)
        val statusName = p.getString(RingService.KEY_GPS_STATUS, GpsStatus.SEARCHING.name)
        val gpsStatus = runCatching { GpsStatus.valueOf(statusName ?: "") }
            .getOrDefault(GpsStatus.SEARCHING)
        val acc = p.getFloat(RingService.KEY_GPS_ACCURACY, -1f)

        if (state.mode == AlarmMode.SAVED_PLACE) {
            val placeTitle = state.selectedPlaceName ?: "No Saved Place"
            val destDist = p.getFloat(RingService.KEY_DEST_DISTANCE_METERS, -1f)
            val consecutive = p.getInt(RingService.KEY_ARRIVAL_CONSECUTIVE, 0)
            targetView.text = "Destination: $placeTitle"
            travelledView.text = "Travelled: ${UiHelpers.formatKm(state.travelledMeters)}"
            remainingView.text = if (destDist >= 0f) {
                "To Destination: ${destDist.toInt()} m (confirm $consecutive/3 inside 20 m)"
            } else {
                "Reach within 20 m of destination"
            }
        } else {
            targetView.text = "Target: ${UiHelpers.formatKm(state.targetMeters)}"
            travelledView.text = "Travelled: ${UiHelpers.formatKm(state.travelledMeters)}"
            remainingView.text = "Remaining: ${UiHelpers.formatKm(state.remainingMeters)}"
        }

        timeInfo.text = when {
            state.isCountingDown -> {
                val leftSec = ((state.deadlineMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
                val etaNote = if (state.lastEtaIsFallback) "Fallback pace" else "OSM route"
                "Time left: ${UiHelpers.formatClock(leftSec)} ($etaNote + ${state.bufferMinutes}m buffer)"
            }
            !state.initial100mCleared -> "Alarm ringing • Move 100 m to silence sound"
            else -> "Time expired • Move to resume and silence sound"
        }

        updateGpsBanner(gpsStatus, acc)
        updateMap(state)
    }

    private fun updateGpsBanner(status: GpsStatus, accuracyMeters: Float) {
        val accLabel = if (accuracyMeters > 0f) " (±${accuracyMeters.toInt()} m)" else ""
        when (status) {
            GpsStatus.ACTIVE -> {
                gpsStatusView.text = "[GPS Active]$accLabel • Tracking valid segments"
                gpsStatusView.setTextColor(UiHelpers.GREEN)
                fixGpsButton.visibility = View.GONE
            }
            GpsStatus.SEARCHING -> {
                gpsStatusView.text = "[Searching GPS] Step near a window or outdoors"
                gpsStatusView.setTextColor(UiHelpers.TEXT_SECONDARY)
                fixGpsButton.visibility = View.GONE
            }
            GpsStatus.STALE_SIGNAL -> {
                gpsStatusView.text = "[GPS Signal Weak] Distance paused until valid fix returns"
                gpsStatusView.setTextColor(UiHelpers.AMBER)
                fixGpsButton.visibility = View.GONE
            }
            GpsStatus.PAUSED_GPS_DISABLED -> {
                gpsStatusView.text = "[PAUSED: Location Off] Turn on phone Location/GPS to resume"
                gpsStatusView.setTextColor(UiHelpers.AMBER)
                fixGpsButton.visibility = View.VISIBLE
            }
            GpsStatus.PAUSED_PERMISSION_MISSING -> {
                gpsStatusView.text = "[PAUSED: Permission Missing] Grant Location permission to resume"
                gpsStatusView.setTextColor(UiHelpers.RED)
                fixGpsButton.visibility = View.VISIBLE
            }
        }
    }

    private fun updateMap(state: ActiveSessionState) {
        if (!destinationOverlayAdded &&
            state.mode == AlarmMode.SAVED_PLACE &&
            state.selectedPlaceLat != null &&
            state.selectedPlaceLng != null
        ) {
            val destGeo = GeoPoint(state.selectedPlaceLat, state.selectedPlaceLng)
            val destMarker = Marker(mapHolder.mapView).apply {
                position = destGeo
                title = state.selectedPlaceName ?: "Destination"
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            }
            val circle = Polygon(mapHolder.mapView).apply {
                points = Polygon.pointsAsCircle(destGeo, 20.0)
                fillPaint.color = Color.parseColor("#332EA043")
                outlinePaint.color = UiHelpers.GREEN
                outlinePaint.strokeWidth = 3f
            }
            mapHolder.mapView.overlays.add(circle)
            mapHolder.mapView.overlays.add(destMarker)
            mapHolder.mapView.controller.setCenter(destGeo)
            destinationOverlayAdded = true
        }

        val pts = state.routePoints
        if (pts.size != lastRenderedPointCount && pts.isNotEmpty()) {
            lastRenderedPointCount = pts.size
            val geoPoints = pts.map { GeoPoint(it.latitude, it.longitude) }
            val poly = routeOverlay ?: Polyline(mapHolder.mapView).also {
                it.outlinePaint.color = UiHelpers.RED
                it.outlinePaint.strokeWidth = 8f
                mapHolder.mapView.overlays.add(it)
                routeOverlay = it
            }
            poly.setPoints(geoPoints)

            val latest = geoPoints.last()
            val cur = currentMarker ?: Marker(mapHolder.mapView).also {
                it.title = "You"
                it.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                mapHolder.mapView.overlays.add(it)
                currentMarker = it
            }
            cur.position = latest
            mapHolder.mapView.controller.animateTo(latest)
            mapHolder.mapView.invalidate()

            if (!plannedRouteRequested &&
                state.mode == AlarmMode.SAVED_PLACE &&
                state.selectedPlaceLat != null &&
                state.selectedPlaceLng != null
            ) {
                plannedRouteRequested = true
                val origin = pts.last()
                val dest = LatLng(state.selectedPlaceLat, state.selectedPlaceLng)
                lifecycleScope.launch {
                    val eta = OsrmRouteEtaProvider().estimateRemaining(origin, dest, 0.0, state.paceMode)
                    if (eta.polyline.isNotEmpty() && !isFinishing && !isDestroyed) {
                        val line = plannedRouteOverlay ?: Polyline(mapHolder.mapView).also {
                            it.outlinePaint.color = Color.parseColor("#58A6FF")
                            it.outlinePaint.strokeWidth = 5f
                            mapHolder.mapView.overlays.add(0, it)
                            plannedRouteOverlay = it
                        }
                        line.setPoints(eta.polyline.map { GeoPoint(it.latitude, it.longitude) })
                        mapHolder.mapView.invalidate()
                    }
                }
            }
        }
    }

    private fun openLocationOrPermissionSettings() {
        val p = getSharedPreferences(SettingsRepository.PREFS_NAME, Context.MODE_PRIVATE)
        val statusName = p.getString(RingService.KEY_GPS_STATUS, "")
        if (statusName == GpsStatus.PAUSED_GPS_DISABLED.name) {
            startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        } else {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:$packageName")
                }
            )
        }
    }

    private fun evaluateEmergencyInput(typedText: String) {
        val eval = EmergencyChallengeEvaluator.evaluate(typedText)
        wordCount.text = "${eval.matchedWordsCount} / ${eval.totalWords} words matched"

        val passage = EmergencyChallengeEvaluator.PASSAGE
        val ssb = SpannableStringBuilder(passage)
        var cursor = 0
        for (i in 0 until eval.matchedWordsCount) {
            val rawWord = EmergencyChallengeEvaluator.rawTargetWords[i]
            val idx = passage.indexOf(rawWord, startIndex = cursor)
            if (idx >= 0) {
                cursor = idx + rawWord.length
            }
        }
        if (cursor > 0) {
            ssb.setSpan(
                ForegroundColorSpan(UiHelpers.GREEN),
                0,
                cursor,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        sampleView.text = ssb

        mismatchHint.text = if (eval.firstMismatchIndex != null && eval.expectedWord != null) {
            String.format(
                Locale.US,
                "Fix word #%d: expected '%s' (you typed '%s')",
                eval.firstMismatchIndex + 1,
                eval.expectedWord,
                eval.typedWord.orEmpty()
            )
        } else if (eval.firstMismatchIndex != null) {
            "Extra words typed after word 50 — remove extra words."
        } else {
            "Keep typing — previous matched words stay saved."
        }

        if (eval.isCompleted) {
            val stopIntent = Intent(this, RingService::class.java).apply {
                action = RingService.ACTION_STOP_EMERGENCY
            }
            startService(stopIntent)
            finish()
        }
    }
}
