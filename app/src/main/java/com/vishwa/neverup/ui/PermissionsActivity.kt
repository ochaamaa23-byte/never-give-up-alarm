package com.vishwa.neverup.ui

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.vishwa.neverup.alarm.AlarmScheduler

/** Explains required permissions and links directly to Android system settings when needed. */
class PermissionsActivity : AppCompatActivity() {

    private lateinit var listContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val scroll = ScrollView(this).apply { setBackgroundColor(UiHelpers.BG) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = UiHelpers.dp(this@PermissionsActivity, 20)
            setPadding(pad, UiHelpers.dp(this@PermissionsActivity, 32), pad, pad)
        }
        scroll.addView(root)

        root.addView(UiHelpers.makeTitle(this, "Permissions & Reliability"))
        root.addView(
            UiHelpers.makeBody(
                this,
                "Each permission below keeps the alarm working when your screen is locked or the app is closed."
            ),
            UiHelpers.marginTop(this, 8)
        )

        listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(listContainer, UiHelpers.marginTop(this, 16))

        val oemCard = UiHelpers.makeCard(this, UiHelpers.AMBER).apply {
            addView(UiHelpers.makeTitle(this@PermissionsActivity, "Phone Manufacturer Caveats", 16f))
            addView(
                UiHelpers.makeBody(
                    this@PermissionsActivity,
                    "On Xiaomi, Samsung, Oppo, Vivo, or OnePlus phones, also set Battery usage to Unrestricted and allow Auto-start in phone settings. Android manufacturer restrictions vary by model, so no app can promise 100% bypass on every device.",
                    UiHelpers.TEXT_SECONDARY,
                    14f
                ),
                UiHelpers.marginTop(this@PermissionsActivity, 6)
            )
        }
        root.addView(oemCard, UiHelpers.marginTop(this, 16))

        root.addView(
            UiHelpers.makeButton(this, "Open App Info Settings") {
                openAppSettings()
            },
            UiHelpers.marginTop(this, 16)
        )

        root.addView(
            UiHelpers.makeButton(this, "Back", UiHelpers.CARD, UiHelpers.RED) {
                finish()
            },
            UiHelpers.marginTop(this, 12)
        )

        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        renderChecks()
    }

    private fun renderChecks() {
        listContainer.removeAllViews()

        val notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        addCheckCard(
            title = "1. Notifications",
            ok = notifGranted,
            detail = if (notifGranted) "[OK] Notifications enabled for lock-screen alarm alerts."
            else "[Needed] Required to show alarm and GPS tracking alerts.",
            actionLabel = if (notifGranted) null else "Allow Notifications"
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }

        val fineGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        addCheckCard(
            title = "2. Precise GPS Location",
            ok = fineGranted,
            detail = if (fineGranted) "[OK] Precise location allowed for walking distance and saved places."
            else "[Needed] Required to measure GPS distance accurately.",
            actionLabel = if (fineGranted) null else "Allow Precise Location"
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                102
            )
        }

        val bgGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        addCheckCard(
            title = "3. Background Location (Allow all the time)",
            ok = bgGranted,
            detail = if (bgGranted) "[OK] GPS can start tracking immediately when the phone is locked."
            else "[Recommended] Without 'Allow all the time', the alarm still rings when locked, and GPS starts as soon as the alarm screen opens.",
            actionLabel = if (bgGranted || !fineGranted || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) null
            else "Allow Background Location"
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION),
                    103
                )
            }
        }

        val exactOk = AlarmScheduler.canScheduleExact(this)
        addCheckCard(
            title = "4. Exact Alarms & Reminders",
            ok = exactOk,
            detail = if (exactOk) "[OK] Exact alarms can wake the phone at your chosen time."
            else "[Needed] Turn on Alarms & reminders so Android does not delay your wake-up alarm.",
            actionLabel = if (exactOk || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) null else "Open Exact Alarm Setting"
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                startActivity(
                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                        data = Uri.parse("package:$packageName")
                    }
                )
            }
        }

        val fullScreenOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.canUseFullScreenIntent()
        } else {
            true
        }
        addCheckCard(
            title = "5. Lock-Screen Full-Screen Alert",
            ok = fullScreenOk,
            detail = if (fullScreenOk) "[OK] Alarm screen can appear over the lock screen."
            else "[Needed] Enable Full-screen notifications so the alarm opens on the lock screen.",
            actionLabel = if (fullScreenOk || Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) null
            else "Allow Full-Screen Intent"
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                        data = Uri.parse("package:$packageName")
                    }
                )
            }
        }

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val batteryUnrestricted = pm.isIgnoringBatteryOptimizations(packageName)
        addCheckCard(
            title = "6. Battery Optimization",
            ok = batteryUnrestricted,
            detail = if (batteryUnrestricted) "[OK] Battery optimization is Unrestricted for this app."
            else "[Recommended] Set Battery usage to Unrestricted so Android does not stop tracking mid-walk.",
            actionLabel = if (batteryUnrestricted) null else "Open Battery Optimization List"
        ) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun addCheckCard(
        title: String,
        ok: Boolean,
        detail: String,
        actionLabel: String?,
        onAction: () -> Unit
    ) {
        val card = UiHelpers.makeCard(this, if (ok) UiHelpers.GREEN else UiHelpers.AMBER)
        card.addView(UiHelpers.makeTitle(this, title, 16f))
        val statusText = TextView(this).apply {
            text = detail
            textSize = 14f
            setTextColor(if (ok) UiHelpers.TEXT_PRIMARY else UiHelpers.TEXT_SECONDARY)
        }
        card.addView(statusText, UiHelpers.marginTop(this, 6))
        if (actionLabel != null) {
            card.addView(
                UiHelpers.makeButton(this, actionLabel, UiHelpers.RED, UiHelpers.RED) {
                    onAction()
                },
                UiHelpers.marginTop(this, 10)
            )
        }
        listContainer.addView(card, UiHelpers.marginTop(this, 12))
    }

    private fun openAppSettings() {
        startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$packageName")
            }
        )
    }

    companion object {
        fun areCorePermissionsReady(context: Context): Boolean {
            val notifOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
            val fineOk = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            val exactOk = AlarmScheduler.canScheduleExact(context)
            val fullScreenOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
            } else {
                true
            }
            return notifOk && fineOk && exactOk && fullScreenOk
        }
    }
}
