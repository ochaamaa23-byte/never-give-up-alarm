package com.vishwa.neverup.alarm

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings

/** Plays looping alarm audio on USAGE_ALARM with AudioFocus and ToneGenerator fallback. */
class AlarmPlayer(context: Context) {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val handler = Handler(Looper.getMainLooper())

    private var player: MediaPlayer? = null
    private var focusRequest: AudioFocusRequest? = null
    private var toneGenerator: ToneGenerator? = null
    private var fallbackActive = false
    private var vibrator: Vibrator? = null

    var isPlaying: Boolean = false
        private set

    private val fallbackLoop = object : Runnable {
        override fun run() {
            if (!fallbackActive) return
            try {
                toneGenerator?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 700)
            } catch (_: Exception) {
            }
            handler.postDelayed(this, 1100L)
        }
    }

    fun start() {
        if (isPlaying) return
        isPlaying = true
        requestFocus()
        startAudio()
        startVibration()
    }

    fun stop() {
        isPlaying = false
        fallbackActive = false
        handler.removeCallbacks(fallbackLoop)

        try {
            player?.stop()
        } catch (_: Exception) {
        }
        try {
            player?.release()
        } catch (_: Exception) {
        }
        player = null

        try {
            toneGenerator?.release()
        } catch (_: Exception) {
        }
        toneGenerator = null

        try {
            vibrator?.cancel()
        } catch (_: Exception) {
        }
        vibrator = null
        abandonFocus()
    }

    private fun startAudio() {
        val candidates = listOfNotNull(
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
            Settings.System.DEFAULT_ALARM_ALERT_URI
        ).distinct()

        for (uri in candidates) {
            if (tryStartMediaPlayer(uri)) return
        }
        startFallbackTone()
    }

    private fun tryStartMediaPlayer(uri: Uri): Boolean {
        val mp = MediaPlayer()
        return try {
            mp.setAudioAttributes(alarmAudioAttributes())
            mp.setDataSource(appContext, uri)
            mp.isLooping = true
            mp.prepare()
            mp.start()
            player = mp
            true
        } catch (_: Exception) {
            try {
                mp.release()
            } catch (_: Exception) {
            }
            false
        }
    }

    private fun startFallbackTone() {
        try {
            toneGenerator = ToneGenerator(AudioManager.STREAM_ALARM, 100)
            fallbackActive = true
            handler.post(fallbackLoop)
        } catch (_: Exception) {
        }
    }

    private fun startVibration() {
        val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            vm.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            appContext.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        vibrator = vib
        val pattern = longArrayOf(0, 700, 500)
        val effect = VibrationEffect.createWaveform(pattern, 0)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val attrs = VibrationAttributes.Builder()
                    .setUsage(VibrationAttributes.USAGE_ALARM)
                    .build()
                vib.vibrate(effect, attrs)
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(effect, alarmAudioAttributes())
            }
        } catch (_: Exception) {
        }
    }

    private fun requestFocus() {
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(alarmAudioAttributes())
            .setOnAudioFocusChangeListener { }
            .build()
        focusRequest = request
        try {
            audioManager.requestAudioFocus(request)
        } catch (_: Exception) {
        }
    }

    private fun abandonFocus() {
        val req = focusRequest ?: return
        try {
            audioManager.abandonAudioFocusRequest(req)
        } catch (_: Exception) {
        }
        focusRequest = null
    }

    private fun alarmAudioAttributes(): AudioAttributes =
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
}
