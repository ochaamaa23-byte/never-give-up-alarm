package com.vishwa.neverup.ui

import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.vishwa.neverup.R
import com.vishwa.neverup.alarm.AlarmScheduler
import com.vishwa.neverup.alarm.RingService
import com.vishwa.neverup.data.ActiveSessionRepository
import com.vishwa.neverup.data.SavedPlacesRepository
import com.vishwa.neverup.data.SettingsRepository
import com.vishwa.neverup.domain.AlarmMode
import com.vishwa.neverup.domain.AlarmScheduleCalculator
import com.vishwa.neverup.domain.AlarmSettings
import com.vishwa.neverup.domain.PaceMode
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Home and Alarm Setup screen. */
class MainActivity : AppCompatActivity() {

    private lateinit var settingsRepo: SettingsRepository
    private lateinit var placesRepo: SavedPlacesRepository
    private lateinit var activeSessionRepo: ActiveSessionRepository

    private lateinit var statusCardTitle: TextView
    private lateinit var statusCardSummary: TextView
    private lateinit var readinessBanner: TextView
    private lateinit var toggleAlarmBtn: Button
    private lateinit var resumeActiveBtn: Button
    private lateinit var savedPlacesBtn: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settingsRepo = SettingsRepository(this)
        placesRepo = SavedPlacesRepository(this)
        activeSessionRepo = ActiveSessionRepository(this)

        val scroll = ScrollView(this).apply { setBackgroundColor(UiHelpers.BG) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = UiHelpers.dp(this@MainActivity, 20)
            setPadding(pad, UiHelpers.dp(this@MainActivity, 32), pad, pad)
        }
        scroll.addView(root)

        val title = UiHelpers.makeTitle(this, getString(R.string.app_name), 24f).apply {
            gravity = Gravity.CENTER
        }
        root.addView(title)

        val card = UiHelpers.makeCard(this, UiHelpers.RED)
        statusCardTitle = UiHelpers.makeTitle(this, "", 21f).apply { gravity = Gravity.CENTER }
        statusCardSummary = UiHelpers.makeBody(this, "", UiHelpers.TEXT_SECONDARY, 15f).apply {
            gravity = Gravity.CENTER
        }
        readinessBanner = UiHelpers.makeBody(this, "", UiHelpers.AMBER, 14f).apply {
            gravity = Gravity.CENTER
        }
        card.addView(statusCardTitle)
        card.addView(statusCardSummary, UiHelpers.marginTop(this, 8))
        card.addView(readinessBanner, UiHelpers.marginTop(this, 8))
        root.addView(card, UiHelpers.marginTop(this, 14))

        resumeActiveBtn = UiHelpers.makeButton(
            this,
            "Open Active Alarm Session",
            UiHelpers.AMBER,
            UiHelpers.AMBER
        ) {
            val restore = Intent(this, RingService::class.java).apply {
                action = RingService.ACTION_RESTORE
            }
            try {
                ContextCompat.startForegroundService(this, restore)
            } catch (_: Exception) {
            }
            startActivity(Intent(this, RingActivity::class.java))
        }
        root.addView(resumeActiveBtn, UiHelpers.marginTop(this, 12))

        toggleAlarmBtn = UiHelpers.makeButton(this, "", UiHelpers.RED, UiHelpers.RED) {
            toggleAlarmEnabled()
        }
        root.addView(toggleAlarmBtn, UiHelpers.marginTop(this, 14))

        root.addView(
            UiHelpers.makeButton(this, "Set Alarm Time") { pickTime() },
            UiHelpers.marginTop(this, 10)
        )
        root.addView(
            UiHelpers.makeButton(this, "Repeat Days") { chooseRepeatDays() },
            UiHelpers.marginTop(this, 10)
        )
        root.addView(
            UiHelpers.makeButton(this, "Stop Mode: Distance or Saved Place") { chooseMode() },
            UiHelpers.marginTop(this, 10)
        )
        root.addView(
            UiHelpers.makeButton(this, "Target Distance (1 to 10 km)") { chooseDistance() },
            UiHelpers.marginTop(this, 10)
        )
        root.addView(
            UiHelpers.makeButton(this, "Walk or Run Pace") { choosePace() },
            UiHelpers.marginTop(this, 10)
        )
        root.addView(
            UiHelpers.makeButton(this, "Post-100m Time Buffer (3 or 4 min)") { chooseBuffer() },
            UiHelpers.marginTop(this, 10)
        )

        savedPlacesBtn = UiHelpers.makeButton(this, "Saved Places (0 / 5)") {
            startActivity(Intent(this, SavedPlacesActivity::class.java))
        }
        root.addView(savedPlacesBtn, UiHelpers.marginTop(this, 10))

        root.addView(
            UiHelpers.makeButton(this, "Session History") {
                startActivity(Intent(this, HistoryActivity::class.java))
            },
            UiHelpers.marginTop(this, 10)
        )
        root.addView(
            UiHelpers.makeButton(this, "Permissions & Reliability Status") {
                startActivity(Intent(this, PermissionsActivity::class.java))
            },
            UiHelpers.marginTop(this, 10)
        )

        root.addView(
            UiHelpers.makeBody(this, getString(R.string.safety_disclaimer), UiHelpers.TEXT_SECONDARY, 12f),
            UiHelpers.marginTop(this, 14)
        )

        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun saveAndReschedule(updated: AlarmSettings) {
        settingsRepo.save(updated)
        if (updated.enabled) {
            val result = AlarmScheduler.scheduleNext(this, updated)
            if (result.scheduled && !result.exact) {
                Toast.makeText(
                    this,
                    "Scheduled without Exact Alarm permission. Check Permissions & Reliability.",
                    Toast.LENGTH_LONG
                ).show()
            }
        } else {
            AlarmScheduler.cancel(this)
        }
        refresh()
    }

    private fun toggleAlarmEnabled() {
        val current = settingsRepo.load()
        if (!current.enabled && current.mode == AlarmMode.SAVED_PLACE && placesRepo.list().isEmpty()) {
            Toast.makeText(
                this,
                "Save at least one place first, or switch to Distance mode.",
                Toast.LENGTH_LONG
            ).show()
        }
        saveAndReschedule(current.copy(enabled = !current.enabled))
    }

    private fun pickTime() {
        val current = settingsRepo.load()
        TimePickerDialog(
            this,
            { _, h, m ->
                saveAndReschedule(current.copy(enabled = true, hour = h, minute = m))
            },
            current.hour,
            current.minute,
            true
        ).show()
    }

    private fun chooseRepeatDays() {
        val current = settingsRepo.load()
        val days = listOf(
            Calendar.MONDAY to "Monday",
            Calendar.TUESDAY to "Tuesday",
            Calendar.WEDNESDAY to "Wednesday",
            Calendar.THURSDAY to "Thursday",
            Calendar.FRIDAY to "Friday",
            Calendar.SATURDAY to "Saturday",
            Calendar.SUNDAY to "Sunday"
        )
        val labels = days.map { it.second }.toTypedArray()
        val checked = BooleanArray(days.size) { days[it].first in current.repeatDays }

        AlertDialog.Builder(this)
            .setTitle("Repeat Days (uncheck all for Once)")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setPositiveButton("Save") { _, _ ->
                val selected = days.indices
                    .filter { checked[it] }
                    .map { days[it].first }
                    .toSet()
                saveAndReschedule(current.copy(repeatDays = selected))
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun chooseMode() {
        val current = settingsRepo.load()
        val items = arrayOf("Distance Goal (1–10 km)", "Reach a Saved Place")
        AlertDialog.Builder(this)
            .setTitle("How to Dismiss Alarm")
            .setSingleChoiceItems(items, if (current.mode == AlarmMode.DISTANCE) 0 else 1) { dialog, which ->
                val mode = if (which == 0) AlarmMode.DISTANCE else AlarmMode.SAVED_PLACE
                saveAndReschedule(current.copy(mode = mode))
                dialog.dismiss()
                if (mode == AlarmMode.SAVED_PLACE && placesRepo.list().isEmpty()) {
                    startActivity(Intent(this, SavedPlacesActivity::class.java))
                }
            }
            .show()
    }

    private fun chooseDistance() {
        val current = settingsRepo.load()
        val items = Array(10) { "${it + 1} km" }
        AlertDialog.Builder(this)
            .setTitle("Target Distance")
            .setSingleChoiceItems(items, (current.targetKm - 1).coerceIn(0, 9)) { dialog, which ->
                saveAndReschedule(current.copy(targetKm = which + 1))
                dialog.dismiss()
            }
            .show()
    }

    private fun choosePace() {
        val current = settingsRepo.load()
        val items = arrayOf(PaceMode.WALK.label, PaceMode.RUN.label)
        AlertDialog.Builder(this)
            .setTitle("Walk or Run Pace")
            .setSingleChoiceItems(items, if (current.paceMode == PaceMode.WALK) 0 else 1) { dialog, which ->
                val pace = if (which == 0) PaceMode.WALK else PaceMode.RUN
                saveAndReschedule(current.copy(paceMode = pace))
                dialog.dismiss()
            }
            .show()
    }

    private fun chooseBuffer() {
        val current = settingsRepo.load()
        val items = arrayOf("3 minutes extra buffer", "4 minutes extra buffer (Default)")
        val selected = if (current.bufferMinutes == 3) 0 else 1
        AlertDialog.Builder(this)
            .setTitle("Extra Time Buffer After 100 m")
            .setSingleChoiceItems(items, selected) { dialog, which ->
                val buf = if (which == 0) 3 else 4
                saveAndReschedule(current.copy(bufferMinutes = buf))
                dialog.dismiss()
            }
            .show()
    }

    private fun refresh() {
        val s = settingsRepo.load()
        val places = placesRepo.list()
        val selectedPlace = placesRepo.getById(s.selectedPlaceId) ?: places.firstOrNull()

        val timeText = String.format(Locale.US, "%02d:%02d", s.hour, s.minute)
        val repeatText = AlarmScheduleCalculator.formatRepeatDays(s.repeatDays)

        if (s.enabled) {
            val nextMs = AlarmScheduleCalculator.nextTriggerMillis(s, System.currentTimeMillis())
            val nextFormatted = if (nextMs != null) {
                SimpleDateFormat("EEE, HH:mm", Locale.getDefault()).format(Date(nextMs))
            } else {
                timeText
            }
            statusCardTitle.text = "Alarm ON • $timeText"
            statusCardSummary.text = "Next: $nextFormatted ($repeatText)"
            toggleAlarmBtn.text = "Turn Alarm OFF"
        } else {
            statusCardTitle.text = "Alarm OFF ($timeText)"
            statusCardSummary.text = "Schedule: $repeatText"
            toggleAlarmBtn.text = "Turn Alarm ON"
        }

        val modeDetails = if (s.mode == AlarmMode.DISTANCE) {
            val fallbackMins = s.targetKm * s.paceMode.minutesPerKm + s.bufferMinutes
            "Goal: ${s.targetKm}.00 km • ${s.paceMode.label} • +${s.bufferMinutes} min buffer (~$fallbackMins min)"
        } else {
            val placeText = selectedPlace?.name ?: "None selected"
            "Goal: Reach '$placeText' (within 20 m) • +${s.bufferMinutes} min buffer"
        }
        statusCardSummary.text = "${statusCardSummary.text}\n$modeDetails"

        savedPlacesBtn.text = "Saved Places (${places.size} / ${SavedPlacesRepository.MAX_PLACES})"
        resumeActiveBtn.visibility = if (activeSessionRepo.load() != null) {
            android.view.View.VISIBLE
        } else {
            android.view.View.GONE
        }

        val ready = PermissionsActivity.areCorePermissionsReady(this)
        if (ready) {
            readinessBanner.text = "[OK] Core alarm permissions ready"
            readinessBanner.setTextColor(UiHelpers.GREEN)
        } else {
            readinessBanner.text = "[Action Needed] Open Permissions & Reliability before relying on alarm"
            readinessBanner.setTextColor(UiHelpers.AMBER)
        }
    }
}
