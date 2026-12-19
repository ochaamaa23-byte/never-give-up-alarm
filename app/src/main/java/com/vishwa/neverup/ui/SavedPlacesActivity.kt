package com.vishwa.neverup.ui

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.vishwa.neverup.data.OsrmRouteEtaProvider
import com.vishwa.neverup.data.SavePlaceOutcome
import com.vishwa.neverup.data.SavedPlacesRepository
import com.vishwa.neverup.data.SettingsRepository
import com.vishwa.neverup.domain.AlarmMode
import com.vishwa.neverup.domain.LatLng
import com.vishwa.neverup.domain.SavedPlace
import com.vishwa.neverup.location.CurrentFixHelper
import com.vishwa.neverup.location.CurrentFixResult
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

/** Manages up to 5 named saved destinations using active GPS fixes or map picking. */
class SavedPlacesActivity : AppCompatActivity() {

    private lateinit var placesRepo: SavedPlacesRepository
    private lateinit var settingsRepo: SettingsRepository
    private lateinit var statusLine: TextView
    private lateinit var listContainer: LinearLayout
    private val etaProvider = OsrmRouteEtaProvider()

    private var currentOrigin: LatLng? = null
    private val etaCache = mutableMapOf<String, com.vishwa.neverup.domain.RouteEtaResult>()

    private val mapPickLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val lat = result.data!!.getDoubleExtra(MapPickerActivity.RESULT_LAT, Double.NaN)
            val lng = result.data!!.getDoubleExtra(MapPickerActivity.RESULT_LNG, Double.NaN)
            if (!lat.isNaN() && !lng.isNaN()) {
                promptNameAndSave(lat, lng, source = "MAP", accuracy = null)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        placesRepo = SavedPlacesRepository(this)
        settingsRepo = SettingsRepository(this)

        val scroll = ScrollView(this).apply { setBackgroundColor(UiHelpers.BG) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = UiHelpers.dp(this@SavedPlacesActivity, 20)
            setPadding(pad, UiHelpers.dp(this@SavedPlacesActivity, 32), pad, pad)
        }
        scroll.addView(root)

        root.addView(UiHelpers.makeTitle(this, "Saved Places (Max 5)"))
        statusLine = UiHelpers.makeBody(
            this,
            "Save up to 5 destinations. Stand at a spot or pick on OpenStreetMap.",
            UiHelpers.TEXT_SECONDARY,
            14f
        )
        root.addView(statusLine, UiHelpers.marginTop(this, 8))

        root.addView(
            UiHelpers.makeButton(this, "Stand & Save Current GPS Location", UiHelpers.RED, UiHelpers.RED) {
                saveCurrentLocation()
            },
            UiHelpers.marginTop(this, 14)
        )

        root.addView(
            UiHelpers.makeButton(this, "Pick Location on Map") {
                if (placesRepo.list().size >= SavedPlacesRepository.MAX_PLACES) {
                    Toast.makeText(this, "Maximum 5 places saved. Delete one first.", Toast.LENGTH_LONG).show()
                    return@makeButton
                }
                mapPickLauncher.launch(
                    Intent(this, MapPickerActivity::class.java).apply {
                        putExtra(MapPickerActivity.EXTRA_MODE, MapPickerActivity.MODE_PICK)
                    }
                )
            },
            UiHelpers.marginTop(this, 10)
        )

        listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(listContainer, UiHelpers.marginTop(this, 16))

        root.addView(
            UiHelpers.makeButton(this, "Back") { finish() },
            UiHelpers.marginTop(this, 16)
        )

        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        renderPlaces()
        refreshOriginAndEtas()
    }

    private fun saveCurrentLocation() {
        if (placesRepo.list().size >= SavedPlacesRepository.MAX_PLACES) {
            Toast.makeText(this, "Maximum 5 places saved. Delete one first.", Toast.LENGTH_LONG).show()
            return
        }
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!fine) {
            Toast.makeText(this, "Grant Precise Location in Permissions first.", Toast.LENGTH_LONG).show()
            startActivity(Intent(this, PermissionsActivity::class.java))
            return
        }

        statusLine.text = "Acquiring live GPS fix..."
        lifecycleScope.launch {
            when (val res = CurrentFixHelper.fetchFreshFix(this@SavedPlacesActivity, timeoutMs = 15_000L)) {
                is CurrentFixResult.Success -> {
                    val p = res.point
                    currentOrigin = LatLng(p.latitude, p.longitude)
                    statusLine.text = String.format(
                        Locale.US,
                        "GPS fix ready (±%.0f m)",
                        p.accuracyMeters
                    )
                    promptNameAndSave(p.latitude, p.longitude, source = "GPS", accuracy = p.accuracyMeters)
                }
                is CurrentFixResult.Error -> {
                    statusLine.text = res.message
                    Toast.makeText(this@SavedPlacesActivity, res.message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun promptNameAndSave(lat: Double, lng: Double, source: String, accuracy: Float?) {
        val input = EditText(this).apply {
            hint = "e.g. Marina Park, Main Road"
            setText("Place ${placesRepo.list().size + 1}")
            setSelectAllOnFocus(true)
        }
        AlertDialog.Builder(this)
            .setTitle("Name This Place")
            .setMessage(String.format(Locale.US, "Coordinates: %.5f, %.5f", lat, lng))
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val name = input.text.toString().trim()
                val place = SavedPlace(
                    id = UUID.randomUUID().toString(),
                    name = name,
                    latitude = lat,
                    longitude = lng,
                    createdAtMs = System.currentTimeMillis(),
                    source = source,
                    accuracyMeters = accuracy
                )
                when (val outcome = placesRepo.add(place)) {
                    is SavePlaceOutcome.Success -> {
                        val settings = settingsRepo.load()
                        if (settings.selectedPlaceId == null) {
                            settingsRepo.save(settings.copy(selectedPlaceId = outcome.place.id))
                        }
                        Toast.makeText(this, "Saved '${outcome.place.name}'", Toast.LENGTH_SHORT).show()
                        renderPlaces()
                        refreshOriginAndEtas()
                    }
                    is SavePlaceOutcome.Error -> {
                        Toast.makeText(this, outcome.reason, Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun refreshOriginAndEtas() {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!fine || placesRepo.list().isEmpty()) return

        lifecycleScope.launch {
            val res = CurrentFixHelper.fetchFreshFix(this@SavedPlacesActivity, timeoutMs = 8_000L)
            if (res is CurrentFixResult.Success) {
                currentOrigin = LatLng(res.point.latitude, res.point.longitude)
                renderPlaces()
            }
        }
    }

    private fun renderPlaces() {
        listContainer.removeAllViews()
        val places = placesRepo.list()
        val settings = settingsRepo.load()

        if (places.isEmpty()) {
            listContainer.addView(
                UiHelpers.makeBody(this, "No places saved yet.", UiHelpers.TEXT_SECONDARY, 15f)
            )
            return
        }

        val origin = currentOrigin
        for (place in places) {
            val isSelected = settings.selectedPlaceId == place.id ||
                (settings.selectedPlaceId == null && place == places.first())
            val card = UiHelpers.makeCard(this, if (isSelected) UiHelpers.GREEN else UiHelpers.BORDER)
            val titlePrefix = if (isSelected) "[Selected Target] " else ""
            card.addView(UiHelpers.makeTitle(this, "$titlePrefix${place.name}", 17f))

            val coordsText = String.format(
                Locale.US,
                "%.5f, %.5f • Saved via %s",
                place.latitude,
                place.longitude,
                place.source
            )
            card.addView(UiHelpers.makeBody(this, coordsText, UiHelpers.TEXT_SECONDARY, 13f), UiHelpers.marginTop(this, 4))

            val etaView = UiHelpers.makeBody(
                this,
                if (origin == null) "Waiting for GPS to preview route distance & ETA..."
                else "Calculating route estimate...",
                UiHelpers.TEXT_PRIMARY,
                14f
            )
            card.addView(etaView, UiHelpers.marginTop(this, 6))

            if (origin != null) {
                val dest = LatLng(place.latitude, place.longitude)
                val cacheKey = String.format(
                    Locale.US,
                    "%.4f,%.4f->%s:%s",
                    origin.latitude,
                    origin.longitude,
                    place.id,
                    settings.paceMode.name
                )
                val cached = etaCache[cacheKey]
                if (cached != null) {
                    etaView.text = formatEtaLine(cached, settings.bufferMinutes)
                } else {
                    lifecycleScope.launch {
                        val eta = etaProvider.estimateRemaining(origin, dest, 0.0, settings.paceMode)
                        etaCache[cacheKey] = eta
                        etaView.text = formatEtaLine(eta, settings.bufferMinutes)
                    }
                }
            }

            card.addView(
                UiHelpers.makeButton(
                    this,
                    if (isSelected) "Selected for Saved Place Alarm" else "Select as Alarm Target",
                    if (isSelected) UiHelpers.GREEN else UiHelpers.CARD,
                    if (isSelected) UiHelpers.GREEN else UiHelpers.BORDER
                ) {
                    settingsRepo.save(
                        settingsRepo.load().copy(
                            mode = AlarmMode.SAVED_PLACE,
                            selectedPlaceId = place.id
                        )
                    )
                    Toast.makeText(this, "Selected '${place.name}' (Saved Place Mode)", Toast.LENGTH_SHORT).show()
                    renderPlaces()
                },
                UiHelpers.marginTop(this, 10)
            )

            card.addView(
                UiHelpers.makeButton(this, "Open on Map & Route Preview") {
                    startActivity(
                        Intent(this, MapPickerActivity::class.java).apply {
                            putExtra(MapPickerActivity.EXTRA_MODE, MapPickerActivity.MODE_VIEW)
                            putExtra(MapPickerActivity.EXTRA_PLACE_ID, place.id)
                        }
                    )
                },
                UiHelpers.marginTop(this, 8)
            )

            card.addView(
                UiHelpers.makeButton(this, "Rename / Delete") {
                    showEditDialog(place)
                },
                UiHelpers.marginTop(this, 8)
            )

            listContainer.addView(card, UiHelpers.marginTop(this, 12))
        }
    }

    private fun formatEtaLine(eta: com.vishwa.neverup.domain.RouteEtaResult, bufferMin: Int): String {
        val tag = if (eta.isFallback) "Fallback pace" else "OSM Route"
        return String.format(
            Locale.US,
            "Distance: %s • Est. time: ~%.0f min (+%d min buffer) [%s]",
            UiHelpers.formatKm(eta.distanceMeters),
            eta.durationMinutes,
            bufferMin,
            tag
        )
    }

    private fun showEditDialog(place: SavedPlace) {
        val options = arrayOf("Rename place", "Delete place")
        AlertDialog.Builder(this)
            .setTitle(place.name)
            .setItems(options) { _, which ->
                if (which == 0) {
                    val input = EditText(this).apply { setText(place.name) }
                    AlertDialog.Builder(this)
                        .setTitle("Rename Place")
                        .setView(input)
                        .setPositiveButton("Save") { _, _ ->
                            if (placesRepo.rename(place.id, input.text.toString())) {
                                renderPlaces()
                            } else {
                                Toast.makeText(this, "Name cannot be blank.", Toast.LENGTH_SHORT).show()
                            }
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                } else {
                    AlertDialog.Builder(this)
                        .setTitle("Delete '${place.name}'?")
                        .setPositiveButton("Delete") { _, _ ->
                            placesRepo.delete(place.id)
                            val s = settingsRepo.load()
                            if (s.selectedPlaceId == place.id) {
                                settingsRepo.save(s.copy(selectedPlaceId = placesRepo.list().firstOrNull()?.id))
                            }
                            renderPlaces()
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            }
            .show()
    }
}
