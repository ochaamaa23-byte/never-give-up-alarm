package com.vishwa.neverup.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.vishwa.neverup.data.OsrmRouteEtaProvider
import com.vishwa.neverup.data.SavedPlacesRepository
import com.vishwa.neverup.data.SettingsRepository
import com.vishwa.neverup.domain.LatLng
import com.vishwa.neverup.location.CurrentFixHelper
import com.vishwa.neverup.location.CurrentFixResult
import kotlinx.coroutines.launch
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Polyline
import java.util.Locale

/**
 * Interactive OpenStreetMap view supporting both:
 * 1. Picking a custom place on the map (EXTRA_MODE = MODE_PICK)
 * 2. Viewing a saved place + 20m arrival radius + OSRM pedestrian route ETA (EXTRA_MODE = MODE_VIEW)
 */
class MapPickerActivity : AppCompatActivity() {

    private lateinit var mapHolder: OsmMapHolder
    private lateinit var infoBanner: TextView
    private lateinit var confirmBtn: Button

    private var pickedPoint: GeoPoint? = null
    private var pickedMarker: Marker? = null
    private var currentMarker: Marker? = null
    private var routeLine: Polyline? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_PICK
        val viewPlaceId = intent.getStringExtra(EXTRA_PLACE_ID)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(UiHelpers.BG)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = UiHelpers.dp(this@MapPickerActivity, 14)
            setPadding(pad, UiHelpers.dp(this@MapPickerActivity, 28), pad, pad)
        }
        val titleText = if (mode == MODE_VIEW) "Saved Place & Route Preview" else "Tap Map to Pick Place"
        header.addView(UiHelpers.makeTitle(this, titleText, 20f))
        infoBanner = UiHelpers.makeBody(
            this,
            if (mode == MODE_VIEW) "Loading location and route estimate..."
            else "Tap anywhere on the OpenStreetMap map to place a pin.",
            UiHelpers.TEXT_SECONDARY,
            14f
        )
        header.addView(infoBanner, UiHelpers.marginTop(this, 6))
        root.addView(header)

        mapHolder = OsmMapHelper.createMap(this)
        val mapParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        root.addView(mapHolder.container, mapParams)

        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val pad = UiHelpers.dp(this@MapPickerActivity, 12)
            setPadding(pad, pad, pad, pad)
        }

        val backBtn = UiHelpers.makeButton(this, "Back", UiHelpers.CARD, UiHelpers.BORDER) {
            finish()
        }
        footer.addView(backBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        confirmBtn = UiHelpers.makeButton(this, "Use Selected Point", UiHelpers.RED, UiHelpers.RED) {
            val pt = pickedPoint
            if (pt == null) {
                Toast.makeText(this, "Tap on the map first.", Toast.LENGTH_SHORT).show()
                return@makeButton
            }
            setResult(
                Activity.RESULT_OK,
                Intent().apply {
                    putExtra(RESULT_LAT, pt.latitude)
                    putExtra(RESULT_LNG, pt.longitude)
                }
            )
            finish()
        }
        if (mode == MODE_VIEW) {
            confirmBtn.visibility = View.GONE
        } else {
            val p = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = UiHelpers.dp(this@MapPickerActivity, 10)
            }
            footer.addView(confirmBtn, p)
        }
        root.addView(footer)
        setContentView(root)

        val savedRepo = SavedPlacesRepository(this)
        val savedPlaces = savedRepo.list()
        for (place in savedPlaces) {
            val m = Marker(mapHolder.mapView).apply {
                position = GeoPoint(place.latitude, place.longitude)
                title = place.name
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            }
            mapHolder.mapView.overlays.add(m)
        }

        if (mode == MODE_VIEW) {
            val targetPlace = savedRepo.getById(viewPlaceId) ?: savedPlaces.firstOrNull()
            if (targetPlace != null) {
                val destGeo = GeoPoint(targetPlace.latitude, targetPlace.longitude)
                val circle = Polygon(mapHolder.mapView).apply {
                    points = Polygon.pointsAsCircle(destGeo, 20.0)
                    fillPaint.color = Color.parseColor("#332EA043")
                    outlinePaint.color = UiHelpers.GREEN
                    outlinePaint.strokeWidth = 3f
                }
                mapHolder.mapView.overlays.add(circle)
                mapHolder.mapView.controller.setZoom(16.5)
                mapHolder.mapView.controller.setCenter(destGeo)
                loadRoutePreview(LatLng(targetPlace.latitude, targetPlace.longitude), targetPlace.name)
            } else {
                infoBanner.text = "Place not found."
            }
        } else {
            val events = MapEventsOverlay(object : MapEventsReceiver {
                override fun singleTapConfirmedHelper(p: GeoPoint): Boolean {
                    setPickedLocation(p)
                    return true
                }

                override fun longPressHelper(p: GeoPoint): Boolean {
                    setPickedLocation(p)
                    return true
                }
            })
            mapHolder.mapView.overlays.add(0, events)

            val initialCenter = savedPlaces.firstOrNull()?.let {
                GeoPoint(it.latitude, it.longitude)
            } ?: GeoPoint(13.0827, 80.2707)
            mapHolder.mapView.controller.setZoom(15.0)
            mapHolder.mapView.controller.setCenter(initialCenter)
            centerOnUserFix()
        }
    }

    private fun setPickedLocation(point: GeoPoint) {
        pickedPoint = point
        val marker = pickedMarker ?: Marker(mapHolder.mapView).also {
            it.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            it.title = "Selected Spot"
            mapHolder.mapView.overlays.add(it)
            pickedMarker = it
        }
        marker.position = point
        infoBanner.text = String.format(
            Locale.US,
            "Selected: %.5f, %.5f (tap Use Selected Point)",
            point.latitude,
            point.longitude
        )
        mapHolder.mapView.invalidate()
    }

    private fun centerOnUserFix() {
        lifecycleScope.launch {
            when (val res = CurrentFixHelper.fetchFreshFix(this@MapPickerActivity, timeoutMs = 8_000L)) {
                is CurrentFixResult.Success -> {
                    val userGeo = GeoPoint(res.point.latitude, res.point.longitude)
                    val marker = currentMarker ?: Marker(mapHolder.mapView).also {
                        it.title = "You (±${res.point.accuracyMeters.toInt()} m)"
                        it.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                        mapHolder.mapView.overlays.add(it)
                        currentMarker = it
                    }
                    marker.position = userGeo
                    if (pickedPoint == null) {
                        mapHolder.mapView.controller.setZoom(16.5)
                        mapHolder.mapView.controller.animateTo(userGeo)
                    }
                    mapHolder.mapView.invalidate()
                }
                is CurrentFixResult.Error -> Unit
            }
        }
    }

    private fun loadRoutePreview(dest: LatLng, placeName: String) {
        val settings = SettingsRepository(this).load()
        val provider = OsrmRouteEtaProvider()
        lifecycleScope.launch {
            when (val res = CurrentFixHelper.fetchFreshFix(this@MapPickerActivity, timeoutMs = 10_000L)) {
                is CurrentFixResult.Success -> {
                    val origin = LatLng(res.point.latitude, res.point.longitude)
                    val originGeo = GeoPoint(origin.latitude, origin.longitude)
                    val marker = Marker(mapHolder.mapView).apply {
                        position = originGeo
                        title = "You"
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    }
                    mapHolder.mapView.overlays.add(marker)

                    val eta = provider.estimateRemaining(origin, dest, 0.0, settings.paceMode)
                    if (eta.polyline.isNotEmpty()) {
                        val line = Polyline(mapHolder.mapView).apply {
                            setPoints(eta.polyline.map { GeoPoint(it.latitude, it.longitude) })
                            outlinePaint.color = UiHelpers.RED
                            outlinePaint.strokeWidth = 7f
                        }
                        mapHolder.mapView.overlays.add(line)
                        routeLine = line
                    }
                    val sourceLabel = if (eta.isFallback) "Fallback pace" else "OSM Route"
                    infoBanner.text = String.format(
                        Locale.US,
                        "%s • %s • ~%.0f min (+%d min buffer) [%s]",
                        placeName,
                        UiHelpers.formatKm(eta.distanceMeters),
                        eta.durationMinutes,
                        settings.bufferMinutes,
                        sourceLabel
                    )
                    mapHolder.mapView.invalidate()
                }
                is CurrentFixResult.Error -> {
                    infoBanner.text = "$placeName • Could not get your current GPS fix for route ETA (${res.message})"
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        mapHolder.mapView.onResume()
    }

    override fun onPause() {
        mapHolder.mapView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        mapHolder.mapView.onDetach()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_MODE = "mode"
        const val EXTRA_PLACE_ID = "place_id"
        const val MODE_PICK = "pick"
        const val MODE_VIEW = "view"
        const val RESULT_LAT = "lat"
        const val RESULT_LNG = "lng"
    }
}
