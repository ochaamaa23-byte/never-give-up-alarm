package com.vishwa.neverup.ui

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.vishwa.neverup.R
import com.vishwa.neverup.alarm.RingService
import com.vishwa.neverup.data.SettingsRepository
import com.vishwa.neverup.domain.AlarmMode

/** Active alarm screen shown over the lock screen while walking/running or completing Emergency. */
class RingActivity : AppCompatActivity() {

    private val sample =
        "Every morning is a new chance to stand up and begin again. " +
            "Small steps taken each day build a strong body and a strong mind. " +
            "Never ever give up on yourself, because the work you do today " +
            "shapes the person you will be tomorrow. Get up now and keep going."

    private lateinit var targetView: TextView
    private lateinit var travelledView: TextView
    private lateinit var remainingView: TextView
    private lateinit var timeInfo: TextView
    private lateinit var placesInfo: TextView
    private lateinit var tiredButton: Button
    private lateinit var sampleView: TextView
    private lateinit var typeBox: EditText
    private lateinit var wordCount: TextView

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

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // Prevent accidental back dismissal while alarm session is active.
            }
        })

        val scroll = ScrollView(this).apply { setBackgroundColor(UiHelpers.BG) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = UiHelpers.dp(this@RingActivity, 20)
            setPadding(pad, UiHelpers.dp(this@RingActivity, 40), pad, pad)
        }
        scroll.addView(root)

        root.addView(UiHelpers.makeTitle(this, getString(R.string.app_name), 24f))

        val statsCard = UiHelpers.makeCard(this, UiHelpers.RED)
        targetView = UiHelpers.makeTitle(this, "", 20f)
        travelledView = UiHelpers.makeTitle(this, "", 20f)
        remainingView = UiHelpers.makeTitle(this, "", 20f)
        timeInfo = UiHelpers.makeBody(this, "", UiHelpers.TEXT_PRIMARY, 16f)
        placesInfo = UiHelpers.makeBody(this, "", UiHelpers.TEXT_SECONDARY, 14f)

        statsCard.addView(targetView)
        statsCard.addView(travelledView, UiHelpers.marginTop(this, 6))
        statsCard.addView(remainingView, UiHelpers.marginTop(this, 6))
        statsCard.addView(timeInfo, UiHelpers.marginTop(this, 10))
        statsCard.addView(placesInfo, UiHelpers.marginTop(this, 6))
        root.addView(statsCard, UiHelpers.marginTop(this, 16))

        root.addView(
            UiHelpers.makeBody(this, getString(R.string.safety_disclaimer), UiHelpers.AMBER, 13f),
            UiHelpers.marginTop(this, 12)
        )

        tiredButton = UiHelpers.makeButton(this, "Emergency: I cannot get up", UiHelpers.CARD, UiHelpers.AMBER) {
            sampleView.visibility = View.VISIBLE
            typeBox.visibility = View.VISIBLE
            wordCount.visibility = View.VISIBLE
            tiredButton.visibility = View.GONE
        }
        root.addView(tiredButton, UiHelpers.marginTop(this, 16))

        sampleView = UiHelpers.makeBody(this, sample, UiHelpers.TEXT_PRIMARY, 16f).apply {
            visibility = View.GONE
        }
        root.addView(sampleView, UiHelpers.marginTop(this, 14))

        typeBox = EditText(this).apply {
            hint = "Type the 50 words above here"
            setTextColor(UiHelpers.TEXT_PRIMARY)
            setHintTextColor(UiHelpers.TEXT_SECONDARY)
            visibility = View.GONE
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    checkTyping(s?.toString().orEmpty())
                }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        root.addView(typeBox, UiHelpers.marginTop(this, 12))

        wordCount = UiHelpers.makeBody(this, "", UiHelpers.TEXT_SECONDARY, 14f).apply {
            visibility = View.GONE
        }
        root.addView(wordCount, UiHelpers.marginTop(this, 8))

        setContentView(scroll)
    }

    override fun onStart() {
        super.onStart()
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
        handler.post(ticker)
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        super.onPause()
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
        val p = getSharedPreferences(SettingsRepository.PREFS_NAME, Context.MODE_PRIVATE)
        if (!p.getBoolean(RingService.KEY_SESSION_ACTIVE, false)) {
            finish()
            return
        }

        val settings = SettingsRepository(this).load()
        if (settings.mode == AlarmMode.SAVED_PLACE) {
            targetView.text = "Mode: Reach Saved Place"
            travelledView.text = "Arrive within 20 m of destination"
            remainingView.text = ""
            timeInfo.text = ""
            val n = (p.getString("places", "") ?: "").split("\n").count { it.isNotBlank() }
            placesInfo.text = if (n == 0) "No saved places yet. Use Emergency to stop."
            else "You have $n saved place(s)."
            return
        }

        val targetMeters = settings.targetKm * 1000.0
        val walked = p.getFloat("walked", 0f).toDouble()
        val remaining = (targetMeters - walked).coerceAtLeast(0.0)

        targetView.text = "Target: ${UiHelpers.formatKm(targetMeters)}"
        travelledView.text = "Travelled: ${UiHelpers.formatKm(walked)}"
        remainingView.text = "Remaining: ${UiHelpers.formatKm(remaining)}"
        placesInfo.text = ""

        if (p.getBoolean("counting", false)) {
            val leftSec = ((p.getLong("deadline", 0L) - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
            timeInfo.text = "Time left: ${UiHelpers.formatClock(leftSec)}"
        } else {
            timeInfo.text = "Move 100 m to silence the sound"
        }
    }

    private fun words(text: String): List<String> =
        text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }

    private fun checkTyping(typedText: String) {
        val target = words(sample)
        val typed = words(typedText)
        wordCount.text = "${minOf(typed.size, target.size)} of ${target.size} words"
        if (typed.size >= target.size && typed.take(target.size) == target) {
            val stopIntent = Intent(this, RingService::class.java).apply {
                action = RingService.ACTION_STOP
            }
            startService(stopIntent)
            finish()
        }
    }
}
