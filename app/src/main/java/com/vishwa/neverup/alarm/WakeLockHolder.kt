package com.vishwa.neverup.alarm

import android.content.Context
import android.os.PowerManager

/** Manages a shared partial wake lock across AlarmReceiver -> RingService handoff. */
object WakeLockHolder {

    private const val TAG = "NeverUp:AlarmWakeLock"
    private var wakeLock: PowerManager.WakeLock? = null

    @Synchronized
    fun acquire(context: Context, timeoutMs: Long) {
        val pm = context.applicationContext.getSystemService(Context.POWER_SERVICE) as PowerManager
        val lock = wakeLock ?: pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, TAG).apply {
            setReferenceCounted(false)
            wakeLock = this
        }
        lock.acquire(timeoutMs)
    }

    @Synchronized
    fun release() {
        val lock = wakeLock ?: return
        if (lock.isHeld) {
            try {
                lock.release()
            } catch (_: Exception) {
            }
        }
    }
}
