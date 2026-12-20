package com.riderhelper.app

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton

/** One list that says what works and what does not, with a button to fix each thing. Reads only; changes nothing by itself. */
class SelfCheckActivity : AppCompatActivity() {
    private class Row(val title: String, val ok: Boolean?, val detail: String, val fixLabel: String? = null, val fix: (() -> Unit)? = null)

    private lateinit var list: LinearLayout
    private var rootState: Boolean? = null
    private var rootAsked = false
    private var lastReport = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val scroll = ScrollView(this)
        scroll.setBackgroundColor(col(R.color.app_bg))
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(16), dp(12), dp(16), dp(24))
        root.addView(tv("Self-check", 22f, R.color.text_primary, true))
        root.addView(tv("✓ works   ✗ needs fixing   • for your information", 12f, R.color.text_secondary))
        list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        root.addView(list)

        fun btn(text: String, onClick: () -> Unit): MaterialButton {
            val b = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
            b.text = text
            b.setOnClickListener { onClick() }
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.topMargin = dp(8)
            b.layoutParams = lp
            return b
        }
        root.addView(btn("Check again") { rootAsked = false; refresh() })
        root.addView(btn("Back up now") {
            Toast.makeText(this, "Backing up...", Toast.LENGTH_SHORT).show()
            val app = applicationContext
            Thread {
                val m = AutoBackup.run(app)
                runOnUiThread {
                    Toast.makeText(this, m, Toast.LENGTH_LONG).show()
                    refresh()
                }
            }.start()
        })
        root.addView(btn("Copy this report") {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Rider Helper self-check", lastReport))
            Toast.makeText(this, "Copied. Paste it into the chat if something is wrong.", Toast.LENGTH_LONG).show()
        })
        scroll.addView(root)
        setContentView(scroll)
        scrollHaptics()
        refresh()
    }

    override fun onResume() {
        super.onResume()
        if (::list.isInitialized) refresh()
    }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun appSettings() = startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))

    private fun ago(ms: Long): String {
        if (ms <= 0) return "never"
        val s = (System.currentTimeMillis() - ms) / 1000
        return when {
            s < 60 -> "$s s ago"
            s < 3600 -> "${s / 60} min ago"
            s < 86400 -> "${s / 3600} h ago"
            else -> "${s / 86400} days ago"
        }
    }

    private fun installed(pkg: String): Boolean = try {
        packageManager.getPackageInfo(pkg, 0)
        true
    } catch (e: Exception) {
        false
    }

    private fun rows(): List<Row> {
        val cfg = AppSettings(this)
        val out = ArrayList<Row>()

        val fine = granted(Manifest.permission.ACCESS_FINE_LOCATION)
        out.add(Row("Location permission", fine, if (fine) "Allowed" else "Needed to track distance", "Open app settings") { appSettings() })

        val bg = Build.VERSION.SDK_INT < 29 || granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        out.add(Row("Location all the time", bg, if (bg) "Allowed" else "Choose 'Allow all the time', or tracking stops when the screen is off", "Open app settings") { appSettings() })

        val notif = Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS)
        out.add(Row("Notifications", notif, if (notif) "Allowed" else "Needed for summaries and the delivery question", "Open app settings") { appSettings() })

        val gps = try {
            val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
            if (Build.VERSION.SDK_INT >= 28) lm.isLocationEnabled else lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
        } catch (e: Exception) {
            true
        }
        out.add(Row("Phone location switch", gps, if (gps) "On" else "Location is switched off in the phone's quick settings", "Open location settings") {
            startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        })

        val bat = (getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)
        out.add(Row("Battery unrestricted", bat, if (bat) "Yes" else "Android may stop the app in the background", "Fix") {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        })

        val svc = ChoiceService.instance
        out.add(
            Row(
                "Choice overlay (accessibility)", svc != null,
                if (svc != null) "Connected. Last Choice screen read: " + ago(Diag.lastPassMs) else "Off. Badges and chips cannot show",
                "Open accessibility settings"
            ) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        )

        if (cfg.photoOn) {
            // 0x80 = can take screenshot; only set once the service was re-enabled after the update
            val shot = svc != null && Build.VERSION.SDK_INT >= 30 &&
                (svc.serviceInfo?.capabilities ?: 0) and 0x80 != 0
            out.add(
                Row(
                    "Restaurant photo (screenshot permission)", if (svc == null) null else shot,
                    when {
                        svc == null -> "Waiting for the overlay service"
                        Build.VERSION.SDK_INT < 30 -> "Needs Android 11 or newer"
                        shot -> "Allowed. Saved photos: " + PhotoStore.count(this)
                        else -> "Not allowed yet. Switch the Rider Helper accessibility service off and on once"
                    },
                    if (svc != null && !shot) "Open accessibility settings" else null
                ) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            )
        }

        out.add(
            Row(
                "Choice app", null,
                if (installed("in.swiggy.deliveryapp.choice")) "Installed" else "Not found on this phone"
            )
        )
        val maps = listOf(
            "Google Maps" to installed("com.google.android.apps.maps"),
            "OsmAnd" to (installed("net.osmand") || installed("net.osmand.plus")),
            "Organic Maps" to installed("app.organicmaps")
        ).filter { it.second }.joinToString(", ") { it.first }
        out.add(Row("Map apps the chip works over", null, if (maps.isEmpty()) "None found" else maps))

        out.add(
            Row(
                "Root (optional, for chip temperature)", if (rootState == null) null else rootState!!.let { if (it) true else null },
                when (rootState) {
                    null -> "Checking..."
                    true -> "Obtained superuser rights"
                    else -> "Not granted. Everything else works without it"
                }
            )
        )


        out.add(Row("Shift tracking", null, if (TrackingState.active) "Running" else "Not on a shift"))

        val last = cfg.lastAutoBackupMs
        val stale = last == 0L || System.currentTimeMillis() - last > 8L * 24 * 3600 * 1000
        out.add(
            Row(
                "Backup",
                if (!cfg.autoBackupOn) null else !stale,
                if (!cfg.autoBackupOn) "Automatic backup is off in Settings"
                else "Last: " + ago(last) + ", to " + AutoBackup.folderLabel(this) +
                    (if (cfg.lastAutoBackupNote.startsWith("Automatic backup failed")) "\n" + cfg.lastAutoBackupNote else ""),
                if (cfg.autoBackupOn && stale) "Back up now" else null
            ) {
                val app = applicationContext
                Thread {
                    val m = AutoBackup.run(app)
                    runOnUiThread {
                        Toast.makeText(this, m, Toast.LENGTH_LONG).show()
                        refresh()
                    }
                }.start()
            }
        )

        val db = Db(this)
        fun count(t: String) = try {
            db.readableDatabase.rawQuery("SELECT COUNT(*) FROM $t", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        } catch (e: Exception) {
            -1
        }
        val ver = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "?" }
        out.add(Row("Saved data", null, "App $ver. Orders ${count("orders")}, shifts ${count("shifts")}, earnings ${count("earnings")}, fuel ${count("fuel")}"))
        return out
    }

    private fun refresh() {
        if (!rootAsked) {
            rootAsked = true
            rootState = null
            Thread {
                val r = RootCheck.probe()
                runOnUiThread {
                    rootState = r
                    if (!isFinishing) draw()
                }
            }.start()
        }
        draw()
    }

    private fun draw() {
        list.removeAllViews()
        val sb = StringBuilder("Rider Helper self-check\n")
        for (r in rows()) {
            val mark = when (r.ok) { true -> "✓"; false -> "✗"; null -> "•" }
            val c = card()
            (c.layoutParams as LinearLayout.LayoutParams).topMargin = dp(10)
            val colour = when (r.ok) { true -> R.color.accent_text; false -> R.color.danger; null -> R.color.text_secondary }
            c.addView(tv("$mark  ${r.title}", 15f, colour, true))
            val d = tv(r.detail, 13f, R.color.text_primary)
            d.setPadding(0, dp(4), 0, 0)
            c.addView(d)
            if (r.fixLabel != null && r.fix != null) {
                val b = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
                b.text = r.fixLabel
                b.setOnClickListener { r.fix.invoke() }
                c.addView(b)
            }
            list.addView(c)
            sb.append("[$mark] ${r.title}: ${r.detail.replace('\n', ' ')}\n")
        }
        lastReport = sb.toString()
    }
}
