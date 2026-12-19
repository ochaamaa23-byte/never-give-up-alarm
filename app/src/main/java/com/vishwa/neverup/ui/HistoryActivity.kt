package com.vishwa.neverup.ui

import android.app.AlertDialog
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatActivity
import com.vishwa.neverup.data.HistoryRepository
import com.vishwa.neverup.domain.CompletionMethod
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Displays past alarm sessions with delete and clear-all options. */
class HistoryActivity : AppCompatActivity() {

    private lateinit var historyRepo: HistoryRepository
    private lateinit var listContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        historyRepo = HistoryRepository(this)

        val scroll = ScrollView(this).apply { setBackgroundColor(UiHelpers.BG) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = UiHelpers.dp(this@HistoryActivity, 20)
            setPadding(pad, UiHelpers.dp(this@HistoryActivity, 32), pad, pad)
        }
        scroll.addView(root)

        root.addView(UiHelpers.makeTitle(this, "Session History"))
        root.addView(
            UiHelpers.makeBody(
                this,
                "Stored only on your device. Each day's alarm always starts from 0.00 km.",
                UiHelpers.TEXT_SECONDARY,
                14f
            ),
            UiHelpers.marginTop(this, 6)
        )

        listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(listContainer, UiHelpers.marginTop(this, 16))

        root.addView(
            UiHelpers.makeButton(this, "Clear All History", UiHelpers.CARD, UiHelpers.AMBER) {
                AlertDialog.Builder(this)
                    .setTitle("Clear all history?")
                    .setMessage("This removes all saved session history entries from this device.")
                    .setPositiveButton("Clear") { _, _ ->
                        historyRepo.clearAll()
                        renderHistory()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            },
            UiHelpers.marginTop(this, 16)
        )

        root.addView(
            UiHelpers.makeButton(this, "Back") { finish() },
            UiHelpers.marginTop(this, 10)
        )

        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        renderHistory()
    }

    private fun renderHistory() {
        listContainer.removeAllViews()
        val entries = historyRepo.list()
        if (entries.isEmpty()) {
            listContainer.addView(UiHelpers.makeBody(this, "No completed alarm sessions yet."))
            return
        }

        val fmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm", Locale.getDefault())
        for (entry in entries) {
            val methodLabel = when (entry.completionMethod) {
                CompletionMethod.DISTANCE_GOAL -> "Distance Goal Reached"
                CompletionMethod.PLACE_ARRIVAL -> "Arrived at Saved Place"
                CompletionMethod.EMERGENCY_WORDS -> "Emergency 50-Word Dismiss"
            }
            val durationMin = ((entry.endedAtMs - entry.startedAtMs).coerceAtLeast(0L) / 60_000L)
            val card = UiHelpers.makeCard(
                this,
                if (entry.completionMethod == CompletionMethod.EMERGENCY_WORDS) UiHelpers.AMBER else UiHelpers.GREEN
            )
            card.addView(UiHelpers.makeTitle(this, fmt.format(Date(entry.startedAtMs)), 16f))
            val summary = buildString {
                append("Goal: ").append(entry.targetLabel).append('\n')
                append("Travelled: ").append(UiHelpers.formatKm(entry.completedMeters)).append('\n')
                append("Duration: ").append(durationMin).append(" min")
                if (entry.timeoutsCount > 0) {
                    append(" • Timeouts: ").append(entry.timeoutsCount)
                }
                append('\n').append("Method: ").append(methodLabel)
            }
            card.addView(UiHelpers.makeBody(this, summary, UiHelpers.TEXT_PRIMARY, 14f), UiHelpers.marginTop(this, 6))
            card.addView(
                UiHelpers.makeButton(this, "Delete Entry") {
                    historyRepo.delete(entry.id)
                    renderHistory()
                },
                UiHelpers.marginTop(this, 10)
            )
            listContainer.addView(card, UiHelpers.marginTop(this, 12))
        }
    }
}
