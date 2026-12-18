package com.vishwa.neverevergiveup

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val serviceIntent = Intent(context, RingService::class.java)
        serviceIntent.action = RingService.ACTION_START
        ContextCompat.startForegroundService(context, serviceIntent)
    }
}
