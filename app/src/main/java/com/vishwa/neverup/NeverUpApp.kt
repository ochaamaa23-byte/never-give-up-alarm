package com.vishwa.neverup

import android.app.Application
import org.osmdroid.config.Configuration
import java.io.File

/** Application entry point configuring osmdroid tile cache and user agent per OSM policy. */
class NeverUpApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val cfg = Configuration.getInstance()
        cfg.userAgentValue = "NeverEverGiveUpAlarm/1.1 ($packageName)"
        val baseDir = File(cacheDir, "osmdroid").apply { mkdirs() }
        cfg.osmdroidBasePath = baseDir
        cfg.osmdroidTileCache = File(baseDir, "tiles").apply { mkdirs() }
    }
}
