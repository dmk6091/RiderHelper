package com.riderhelper.app

import android.content.Intent
import android.widget.TextView
import android.content.res.ColorStateList
import android.provider.Settings
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import java.io.File
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton

class SettingsActivity : AppCompatActivity() {
    private lateinit var backupLauncher: androidx.activity.result.ActivityResultLauncher<String>
    private lateinit var restoreLauncher: androidx.activity.result.ActivityResultLauncher<Array<String>>
    private lateinit var folderLauncher: androidx.activity.result.ActivityResultLauncher<android.net.Uri?>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cfg = AppSettings(this)

        backupLauncher = registerForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/zip")
        ) { uri ->
            if (uri != null) {
                Thread {
                    val msg = try { Backup.export(applicationContext, uri) } catch (e: Exception) { "Backup failed: " + (e.message ?: e.javaClass.simpleName) }
                    runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
                }.start()
            }
        }
        folderLauncher = registerForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
        ) { uri ->
            if (uri != null) {
                try {
                    contentResolver.takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                } catch (e: Exception) {
                }
                cfg.autoBackupUri = uri.toString()
                Toast.makeText(this, "Backup folder: " + AutoBackup.folderLabel(this), Toast.LENGTH_LONG).show()
            }
        }
        restoreLauncher = registerForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri != null) {
                AlertDialog.Builder(this)
                    .setTitle("Restore this backup?")
                    .setMessage("This replaces the orders, shifts, fuel, earnings and settings on this phone with the ones in the file. It cannot be undone.")
                    .setPositiveButton("Restore") { _, _ ->
                        Thread {
                            val msg = try { Backup.restore(applicationContext, uri) } catch (e: Exception) { "Restore failed: " + (e.message ?: e.javaClass.simpleName) }
                            runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
                        }.start()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(16), dp(8), dp(16), dp(24))

        fun field(v: String, decimal: Boolean): EditText {
            val e = EditText(this)
            e.setText(v)
            e.setTextColor(col(R.color.text_primary))
            e.inputType = if (decimal) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            else InputType.TYPE_CLASS_NUMBER
            return e
        }

        fun section(title: String): LinearLayout {
            val c = card()
            (c.layoutParams as LinearLayout.LayoutParams).topMargin = dp(16)
            val head = tv("▸  $title", 15f, R.color.accent_text, true)
            head.setPadding(0, dp(6), 0, dp(6))
            val body = LinearLayout(this)
            body.orientation = LinearLayout.VERTICAL
            body.visibility = android.view.View.GONE
            head.setOnClickListener {
                val open = body.visibility != android.view.View.VISIBLE
                body.visibility = if (open) android.view.View.VISIBLE else android.view.View.GONE
                head.text = (if (open) "▾  " else "▸  ") + title
            }
            c.addView(head)
            c.addView(body)
            root.addView(c)
            return body
        }

        fun labeled(parent: LinearLayout, label: String, e: EditText) {
            val l = tv(label, 13f, R.color.text_secondary)
            l.setPadding(0, dp(12), 0, 0)
            parent.addView(l)
            parent.addView(e)
        }

        fun checkBox(parent: LinearLayout, label: String, checked: Boolean): CheckBox {
            val cb = CheckBox(this)
            cb.text = label
            cb.setTextColor(col(R.color.text_primary))
            cb.isChecked = checked
            parent.addView(cb)
            return cb
        }

        val selfBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
        selfBtn.text = "Self-check: is everything working?"
        selfBtn.setOnClickListener { startActivity(Intent(this, SelfCheckActivity::class.java)) }
        root.addView(selfBtn)
        fun updBtn(text: String, onClick: () -> Unit): MaterialButton {
            val b = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
            b.text = text
            b.setOnClickListener { onClick() }
            return b
        }
        val upd = section("App update")
        val updStatus = tv("Installed: " + Updater.installedName(this) + ". Tap Check to look for a newer version on GitHub.", 13f, R.color.text_secondary)
        upd.addView(updStatus)
        var found: Updater.Info? = null
        lateinit var updGo: MaterialButton
        val updCheck = updBtn("Check for updates") {
            updStatus.text = "Checking…"
            Thread {
                try {
                    val i = Updater.latest()
                    runOnUiThread {
                        if (i == null) { found = null; updGo.visibility = android.view.View.GONE; updStatus.text = "No published version found yet." }
                        else if (i.code > Updater.installedCode(this)) {
                            found = i; updGo.visibility = android.view.View.VISIBLE
                            updGo.text = "Download and install " + i.name
                            updStatus.text = "New version " + i.name + " is ready (" + String.format("%.1f", i.sizeMb) + " MB). Your data stays. Back up first if you like."
                        } else { found = null; updGo.visibility = android.view.View.GONE; updStatus.text = "You have the latest version (" + Updater.installedName(this) + ")." }
                    }
                } catch (e: Exception) { runOnUiThread { updStatus.text = "Could not check: " + (e.message ?: "no internet") } }
            }.start()
        }
        updGo = updBtn("Download and install") {
            val i = found
            if (i != null) {
                if (!Updater.canInstall(this)) {
                    updStatus.text = "Allow RiderHelper to install apps in the screen that opens, then come back and tap again."
                    startActivity(Updater.allowIntent(this))
                } else {
                    updGo.isEnabled = false
                    Thread {
                        try {
                            val f = Updater.download(this, i) { p -> runOnUiThread { updStatus.text = "Downloading… $p%" } }
                            runOnUiThread { updGo.isEnabled = true; updStatus.text = "Downloaded. Tap Install in the Android screen."; Updater.openInstaller(this, f) }
                        } catch (e: Exception) { runOnUiThread { updGo.isEnabled = true; updStatus.text = "Download failed: " + (e.message ?: "error") } }
                    }.start()
                }
            }
        }
        updGo.visibility = android.view.View.GONE
        upd.addView(updCheck)
        upd.addView(updGo)
        val fuel = section("Fuel")
        val mileage = field(cfg.mileageKmpl.toString(), true)
        labeled(fuel, "Bike mileage (km per litre)", mileage)
        val price = field(cfg.petrolPrice.toString(), true)
        labeled(fuel, "Petrol price (₹ per litre)", price)
        val auto = checkBox(fuel, "Update the price automatically (Pune), about once a day", cfg.autoPrice)
        val priceStatus = tv("", 12f, R.color.text_secondary)
        fun showPriceStatus() {
            val t = cfg.priceUpdatedMs
            priceStatus.text = if (t == 0L) "Not updated yet"
            else "Last update: " + Clock.fmt(this, "dd MMM, ")
                .format(java.util.Date(t)) + if (cfg.priceSourceCount > 0) " (${cfg.priceSourceCount} sources)" else ""
        }
        showPriceStatus()
        fuel.addView(priceStatus)
        val refresh = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
        refresh.text = "Refresh price now"
        refresh.setOnClickListener {
            Toast.makeText(this, "Checking the price...", Toast.LENGTH_SHORT).show()
            PetrolPrice.refresh(this) { msg ->
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                price.setText(cfg.petrolPrice.toString())
                showPriceStatus()
            }
        }
        fuel.addView(refresh)

        val goalCard = section("Earning goal")
        val goal = field(cfg.dailyGoal.toString(), false)
        labeled(goalCard, "Daily goal (₹)", goal)
        val net = checkBox(goalCard, "Count the goal after fuel (net)", cfg.goalNet)

        val breaks = section("Breaks")
        val reminders = checkBox(breaks, "Break reminders", cfg.remindersOn)
        val breakAtDelivery = checkBox(breaks, "Only remind me at a delivery: right after one, or when I am almost at the customer", cfg.breakAtDeliveryOnly)
        val breakIdle = checkBox(breaks, "If no order comes for a while, remind me once I stop (never while riding): no order means a free moment for a break", cfg.breakWhenIdleOn)
        val breakIdleMin = field(cfg.breakIdleMin.toString(), false)
        labeled(breaks, "Minutes without an order before that reminder (5 to 60)", breakIdleMin)
        val breakHeat = checkBox(breaks, "Remind sooner when it is hot (midday hours, or the battery near its warning temperature)", cfg.breakHeatOn)
        val interval = field(cfg.breakIntervalMin.toString(), false)
        labeled(breaks, "Remind me after this many minutes without a break", interval)
        val breakMin = field(cfg.breakMinMin.toString(), false)
        labeled(breaks, "A stop this long counts as a break (minutes)", breakMin)
        val maxH = field(cfg.maxShiftHours.toString(), false)
        labeled(breaks, "Long-day alert after (hours on shift)", maxH)

        // ---- Choice overlay ----
        val choice = section("Choice overlay")
        val svcStatus = tv("", 13f, R.color.text_primary)
        val appStatus = tv("", 13f, R.color.text_secondary)
        fun appLabel(p: String): String = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(p, 0)).toString() + " (" + p + ")"
        } catch (e: Exception) {
            p
        }
        fun refreshStatus() {
            svcStatus.text = if (ChoiceService.instance != null) "Accessibility service: ON" else "Accessibility service: OFF"
            val p = cfg.choicePkg
            appStatus.text = if (p == null) "Choice app: not chosen yet" else "Choice app: " + appLabel(p)
        }
        refreshStatus()
        choice.addView(svcStatus)
        choice.addView(appStatus)

        fun outlined(text: String, onClick: () -> Unit): MaterialButton {
            val b = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
            b.text = text
            b.setOnClickListener { onClick() }
            return b
        }

        choice.addView(outlined("Open accessibility settings") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        choice.addView(outlined("Pick the Choice app") {
            val apps = launcherApps(this)
            val filtered = apps.filter { it.second.contains("choice", true) }.ifEmpty { apps }
            AlertDialog.Builder(this)
                .setTitle("Which app is Choice?")
                .setItems(filtered.map { it.second + " (" + it.first + ")" }.toTypedArray()) { _, i ->
                    cfg.choicePkg = filtered[i].first
                    ChoiceService.instance?.reload()
                    refreshStatus()
                }
                .show()
        })

        val badges = checkBox(choice, "Show badges on the Choice screens", cfg.badgesOn)
        val toasts = checkBox(choice, "Show short messages for order events (started, picked up, delivered)", cfg.toastsOn)
        val green = field(cfg.greenKm.toString(), true)
        labeled(choice, "Green badge at or above (₹ per km)", green)
        val yellow = field(cfg.yellowKm.toString(), true)
        labeled(choice, "Yellow badge at or above (₹ per km)", yellow)

        val note = tv(
            "The service gets window-change signals from every app but only reads the Choice screen. " +
                "It has no permission to tap, scroll or type.",
            12f, R.color.text_secondary
        )
        note.setPadding(0, dp(12), 0, 0)
        choice.addView(note)

        val tools = section("Screen inspector (test mode)")
        val inspector = checkBox(tools, "Record the Choice screen layout to a file", cfg.inspectorOn)
        val mask = checkBox(tools, "Hide letters and digits in the file (recommended)", cfg.inspectorMask)
        val autoInsp = checkBox(tools, "Turn it on when a shift starts and off when it ends", cfg.inspectorAuto)
        tools.addView(outlined("Share the inspector file") {
            val f = File(filesDir, "inspector.txt")
            if (!f.exists()) {
                Toast.makeText(this, "Nothing recorded yet", Toast.LENGTH_SHORT).show()
            } else {
                val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
                val send = Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                startActivity(Intent.createChooser(send, "Share inspector file"))
            }
        })
        tools.addView(outlined("Clear the inspector file") {
            File(filesDir, "inspector.txt").delete()
            Toast.makeText(this, "Cleared", Toast.LENGTH_SHORT).show()
        })

        val check = section("Service check")
        val diagView: TextView = tv("", 13f, R.color.text_primary)
        fun diagText() = Diag.summary(ChoiceService.instance != null, cfg.choicePkg)
        diagView.text = diagText()
        check.addView(diagView)
        diagView.postDelayed(object : Runnable {
            override fun run() {
                diagView.text = diagText()
                if (diagView.isAttachedToWindow) diagView.postDelayed(this, 1500L)
            }
        }, 1500L)
        check.addView(outlined("Open app log") {
            startActivity(Intent(this, LogActivity::class.java))
        })
        check.addView(outlined("Test the overlay") {
            val svc = ChoiceService.instance
            if (svc == null) Toast.makeText(this, "The service is not running", Toast.LENGTH_SHORT).show()
            else svc.testOverlay()
        })

        val duty = section("Duty mode")
        val dutyOn = checkBox(duty, "Keep the screen on and very dim while waiting for orders, bright when offers arrive", cfg.dutyOn)
        val dim = field(cfg.dimPercent.toString(), false)
        labeled(duty, "Dim strength in % (higher is darker)", dim)
        val hold = field(cfg.brightHoldSec.toString(), false)
        labeled(duty, "Seconds the screen stays bright after you touch it", hold)
        val dutyNote = tv(
            "Works during a shift while Choice is on screen. Touch the dim screen once to brighten it; " +
                "that touch does not reach Choice.",
            12f, R.color.text_secondary
        )
        dutyNote.setPadding(0, dp(12), 0, 0)
        duty.addView(dutyNote)

        val back = section("Return to Choice")
        val returnOn = checkBox(back, "Bring Choice back to the front when I leave it during a shift", cfg.returnOn)
        val delay = field(cfg.returnDelaySec.toString(), false)
        labeled(back, "Seconds away from Choice before returning", delay)
        val backNote = tv(
            "Only between orders. It never interrupts Maps, calls or this app's own screens. " +
                "The shift notification has a button to pause it for 15 minutes.",
            12f, R.color.text_secondary
        )
        backNote.setPadding(0, dp(12), 0, 0)
        back.addView(backNote)
        back.addView(outlined("Pause returning for 15 minutes") {
            cfg.returnPausedUntil = System.currentTimeMillis() + 15 * 60_000L
            Toast.makeText(this, "Paused for 15 minutes", Toast.LENGTH_SHORT).show()
        })

        val coverProg = checkBox(choice, "Hide Choice's \"Today's progress\" card on Home (tap Show to see it for 10 seconds)", cfg.coverProgressOn)
        val ocrBox = checkBox(choice, "Read Choice from screenshots when it hides its screen from the helper (needs root; uses more battery)", cfg.ocrOn)
        val vol = section("Volume guard (Bluetooth neckband)")
        val volOn = checkBox(vol, "While Bluetooth audio is connected, keep alarm, ring and notification volume at or below the cap. Normal levels come back when it disconnects. Music is not touched.", cfg.volGuardOn)
        val volCap = field(cfg.volCapPct.toString(), false)
        labeled(vol, "Cap in percent of full volume (0 = silent)", volCap)
        val blockSec = section("Blocked places (no return orders)")
        blockSec.addView(tv("Far-off places where you ride back empty. Words on the drop address tag an offer; circles warn you on the map chip.", 12f, R.color.text_secondary))
        blockSec.addView(outlined("Open blocked places") { startActivity(Intent(this, BlockedPlacesActivity::class.java)) })
        val smart = section("Smart stats")
        val waitBadge = checkBox(smart, "Show the restaurant's usual wait on offer badges (after 2 or more visits)", cfg.waitBadgeOn)
        val etaBadge = checkBox(smart, "Show the usual trip time on offer badges, e.g. \"about 28 min\" (after 8 finished orders)", cfg.etaBadgeOn)
        val fastMin = field(cfg.waitFastMin.toString(), false)
        labeled(smart, "Average wait at or under this many minutes counts as fast", fastMin)
        val slowMin = field(cfg.waitSlowMin.toString(), false)
        labeled(smart, "Average wait at or over this many minutes counts as slow", slowMin)

        val snd = section("Offer sound")
        snd.addView(tv("Hear a new offer without looking at the phone. Off by default. It only plays sound; it never touches Choice. Needs the text-to-speech voice of your phone.", 12f, R.color.text_secondary))
        val speakOn = checkBox(snd, "Say new offers aloud (rupees, km, rupees per km)", cfg.speakOffersOn)
        val speakGreen = checkBox(snd, "Only green offers", cfg.speakGreenOnly)
        val speakBt = checkBox(snd, "Only through Bluetooth or a headset", cfg.speakBtOnly)
        val chimeOn = checkBox(snd, "Soft chime when a green offer appears", cfg.chimeGreenOn)

        val mot = section("Motivation")
        mot.addView(tv("Your own reasons, put in front of you at the right moments: on Home, when a shift starts, after each delivery, when you ride around without an order, and when you are about to end a shift early. It only reminds and asks. It never blocks anything, and it stays quiet when you are tired or the phone is hot.", 12f, R.color.text_secondary))
        val motOn = checkBox(mot, "Use motivation", cfg.motivationOn)
        fun textBox(v: String, hint: String): EditText {
            val e = EditText(this)
            e.setText(v)
            e.hint = hint
            e.setTextColor(col(R.color.text_primary))
            e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            e.minLines = 2
            e.gravity = android.view.Gravity.TOP
            return e
        }
        val whyBox = textBox(cfg.whyText, "Why am I doing this?")
        labeled(mot, "My reason (shown on Home, in nudges and before ending a shift early)", whyBox)
        val targetBox = field(cfg.orderTarget.toString(), false)
        labeled(mot, "Orders I want today (0 = no order target; the money goal still counts)", targetBox)
        val nudgeOnBox = checkBox(mot, "Nudge me when I ride around without an order", cfg.nudgeOn)
        val nudgeMinBox = field(cfg.nudgeMin.toString(), false)
        labeled(mot, "Minutes without an order before the first nudge (5 to 60)", nudgeMinBox)
        val frictionBox = checkBox(mot, "Ask once before I end a shift early (only if the goal or target is not reached)", cfg.quitFrictionOn)
        val countBox = textBox(cfg.countdownsRaw, "Python exam|26/10/2026")
        labeled(mot, "Dates to count down to on Home, one per line as name|day/month/year", countBox)
        mot.addView(outlined("Send a test nudge") {
            val app = applicationContext
            val m = cfg.nudgeMin
            Thread { Motivation.nudge(app, m, 1) }.start()
            Toast.makeText(this, "Test nudge sent", Toast.LENGTH_SHORT).show()
        })

        val temp = section("Phone temperature")
        val tempOn = checkBox(temp, "Warn me when the phone gets too hot", cfg.tempWarnOn)
        val tempC = field(cfg.tempWarnC.toString(), false)
        labeled(temp, "Warn at this battery temperature (°C). 42 is a good start", tempC)
        val rootToast = checkBox(temp, "Show a message when the app opens or a shift starts: \"Obtained superuser rights\"", cfg.rootToastOn)
        val rootTemp = checkBox(temp, "Also read the chip (CPU) temperature using root", cfg.rootTempOn)
        val cpuC = field(cfg.tempWarnCpuC.toString(), false)
        labeled(temp, "Warn at this chip temperature (°C). 75 is a good start", cpuC)
        val heatOn = checkBox(temp, "Black out the screen over the map when the phone is too hot (only while a map app is on top during an order). The map app keeps guiding by voice; double-tap the black screen to see it for 3 minutes", cfg.heatCoverOn)
        val heatBat = field(cfg.heatCoverBatC.toString(), false)
        labeled(temp, "Black out at this battery temperature (°C). 44 is a good start", heatBat)
        val heatCpu = field(cfg.heatCoverCpuC.toString(), false)
        labeled(temp, "Or at this chip temperature (°C, needs the root reading above). 70 is a good start", heatCpu)
        temp.addView(outlined("Test root temperature") {
            Toast.makeText(this, "Asking root...", Toast.LENGTH_SHORT).show()
            Thread {
                val v = TempMonitor.readRootCpu()
                runOnUiThread {
                    val msg = if (v == null) "No answer from root. Allow Rider Helper in your root manager, then try again."
                    else String.format(java.util.Locale.US, "Chip temperature %.0f °C (sensor: %s)", v, TempMonitor.lastZone)
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                }
            }.start()
        })
        temp.addView(tv("Root is used only to read the thermal sensors in /sys/class/thermal. It never writes anything or changes any setting.", 12f, R.color.text_secondary))
        temp.addView(tv("While a shift runs the app saves the battery temperature about once a minute, so summaries can show average and highest. Android reports the battery sensor, which runs a little cooler than the chip.", 12f, R.color.text_secondary))

        val bk = section("Backup and restore")
        bk.addView(tv("Saves your orders, shifts, fuel, earnings and settings to one file you choose, for example in Downloads. Keep a copy somewhere safe before reinstalling the app.", 12f, R.color.text_secondary))
        bk.addView(outlined("Back up now") { backupLauncher.launch("RiderHelper-backup-" + java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date()) + ".zip") })
        val autoB = checkBox(bk, "Back up automatically every week (keeps the last 4)", cfg.autoBackupOn)
        bk.addView(outlined("Choose the folder for automatic backups") { folderLauncher.launch(null) })
        bk.addView(tv(
            "Folder now: " + AutoBackup.folderLabel(this) + "\n" +
                (if (cfg.lastAutoBackupMs > 0) "Last automatic backup: " + java.text.SimpleDateFormat("dd MMM, HH:mm", java.util.Locale.US).format(java.util.Date(cfg.lastAutoBackupMs))
                else "No automatic backup yet"),
            12f, R.color.text_secondary
        ))
        bk.addView(outlined("Restore from a backup file") { restoreLauncher.launch(arrayOf("*/*")) })

        val extra = section("Corner chip, Home tag, summaries")
        val cornerOn = checkBox(extra, "Show restaurant name (then customer address) in a corner chip during an order", cfg.cornerOn)
        val mapsChip = checkBox(extra, "Keep the restaurant name / customer address on screen while a map app is open during an order", cfg.mapsChipOn)
        val mapsTop = checkBox(extra, "Put that chip at the top of the map instead of the bottom", cfg.mapsChipTop)
        val osmBtn = checkBox(extra, "Show an OSM button on the map chip that opens OsmAnd or Organic Maps with a search for the restaurant or customer", cfg.osmButtonOn)
        val photoOn = checkBox(extra, "Save the restaurant's storefront photo from the pickup screen and show it in the map chip", cfg.photoOn)
        extra.addView(outlined("Delete saved restaurant photos (" + PhotoStore.count(this) + ")") {
            PhotoStore.clear(this)
            android.widget.Toast.makeText(this, "Saved photos deleted", android.widget.Toast.LENGTH_SHORT).show()
        })
        val chipMove = checkBox(extra, "Let me drag the map chip anywhere on the screen (it then catches touches only on itself)", cfg.navChipMovable)
        val photoTap = checkBox(extra, "Tap the photo in the map chip to see it large", cfg.photoTapOn)
        extra.addView(outlined("Reset chip position") {
            cfg.navChipX = -1
            cfg.navChipY = -1
            android.widget.Toast.makeText(this, "Chip position reset", android.widget.Toast.LENGTH_SHORT).show()
        })
        val mapTiles = checkBox(extra, "Route maps: download the map background from OpenStreetMap (it sees which map squares you view, not your route). Off shows only squares already saved.", cfg.mapTilesOn)
        extra.addView(outlined("Delete saved map squares (" + RouteMapActivity.cacheMb(this) + " MB)") {
            RouteMapActivity.clearCache(this)
            android.widget.Toast.makeText(this, "Saved map squares deleted", android.widget.Toast.LENGTH_SHORT).show()
        })
        val haptics = checkBox(extra, "Soft tick feel when scrolling lists and pages", cfg.scrollHaptics)
        val homeKw = field(cfg.homeKeywords, false)
        homeKw.inputType = InputType.TYPE_CLASS_TEXT
        labeled(extra, "Home areas, comma separated (e.g. Baner, Aundh). Offers toward them get a HOME tag", homeKw)
        val shiftSum = checkBox(extra, "Notify a summary when I end a shift", cfg.shiftSummaryOn)
        val daySum = checkBox(extra, "Notify today's summary every night", cfg.daySummaryOn)
        val sumHour = field(cfg.daySummaryHour.toString(), false)
        labeled(extra, "Hour for the nightly summary (0 to 23, 23 means 11 pm)", sumHour)
        val goalN = checkBox(extra, "Notify when the daily goal is reached", cfg.goalNotifyOn)
        val extraNote = tv(
            "The customer address is read from the screen only to show it in the chip. It is never saved. " +
                "Summaries and the goal alert are normal notifications, so a paired watch shows them.",
            12f, R.color.text_secondary
        )
        extraNote.setPadding(0, dp(12), 0, 0)
        extra.addView(extraNote)

        val save = MaterialButton(this)
        save.text = "Save"
        save.textSize = 16f
        save.cornerRadius = dp(14)
        save.backgroundTintList = ColorStateList.valueOf(col(R.color.accent))
        save.setTextColor(col(R.color.accent_on))
        save.setOnClickListener {
            mileage.text.toString().toFloatOrNull()?.let { if (it > 0f) cfg.mileageKmpl = it }
            price.text.toString().toFloatOrNull()?.let {
                if (it > 0f && it != cfg.petrolPrice) {
                    cfg.petrolPrice = it
                    cfg.priceUpdatedMs = System.currentTimeMillis()
                }
            }
            cfg.autoPrice = auto.isChecked
            goal.text.toString().toIntOrNull()?.let { cfg.dailyGoal = it }
            cfg.goalNet = net.isChecked
            cfg.remindersOn = reminders.isChecked
            cfg.breakAtDeliveryOnly = breakAtDelivery.isChecked
            cfg.breakHeatOn = breakHeat.isChecked
            cfg.breakWhenIdleOn = breakIdle.isChecked
            breakIdleMin.text.toString().toIntOrNull()?.let { if (it in 5..60) cfg.breakIdleMin = it }
            interval.text.toString().toIntOrNull()?.let { if (it > 0) cfg.breakIntervalMin = it }
            breakMin.text.toString().toIntOrNull()?.let { if (it > 0) cfg.breakMinMin = it }
            maxH.text.toString().toIntOrNull()?.let { cfg.maxShiftHours = it }
            cfg.badgesOn = badges.isChecked
            cfg.toastsOn = toasts.isChecked
            green.text.toString().toFloatOrNull()?.let { if (it > 0f) cfg.greenKm = it }
            yellow.text.toString().toFloatOrNull()?.let { if (it > 0f) cfg.yellowKm = it }
            cfg.inspectorOn = inspector.isChecked
            cfg.inspectorMask = mask.isChecked
            cfg.inspectorAuto = autoInsp.isChecked
            cfg.dutyOn = dutyOn.isChecked
            dim.text.toString().toIntOrNull()?.let { if (it in 20..95) cfg.dimPercent = it }
            hold.text.toString().toIntOrNull()?.let { if (it > 0) cfg.brightHoldSec = it }
            cfg.returnOn = returnOn.isChecked
            delay.text.toString().toIntOrNull()?.let { if (it >= 10) cfg.returnDelaySec = it }
            cfg.cornerOn = cornerOn.isChecked
            cfg.scrollHaptics = haptics.isChecked
            cfg.waitBadgeOn = waitBadge.isChecked
            cfg.etaBadgeOn = etaBadge.isChecked
            cfg.coverProgressOn = coverProg.isChecked
            cfg.ocrOn = ocrBox.isChecked
            cfg.volGuardOn = volOn.isChecked
            volCap.text.toString().toIntOrNull()?.let { if (it in 0..100) cfg.volCapPct = it }
            cfg.speakOffersOn = speakOn.isChecked
            cfg.speakGreenOnly = speakGreen.isChecked
            cfg.speakBtOnly = speakBt.isChecked
            cfg.chimeGreenOn = chimeOn.isChecked
            cfg.tempWarnOn = tempOn.isChecked
            cfg.motivationOn = motOn.isChecked
            cfg.whyText = whyBox.text.toString().trim()
            targetBox.text.toString().toIntOrNull()?.let { if (it in 0..100) cfg.orderTarget = it }
            cfg.nudgeOn = nudgeOnBox.isChecked
            nudgeMinBox.text.toString().toIntOrNull()?.let { if (it in 5..60) cfg.nudgeMin = it }
            cfg.quitFrictionOn = frictionBox.isChecked
            cfg.countdownsRaw = countBox.text.toString().trim()
            cfg.heatCoverOn = heatOn.isChecked
            heatBat.text.toString().toIntOrNull()?.let { if (it in 35..60) cfg.heatCoverBatC = it }
            heatCpu.text.toString().toIntOrNull()?.let { if (it in 40..110) cfg.heatCoverCpuC = it }
            cfg.rootTempOn = rootTemp.isChecked
            cfg.rootToastOn = rootToast.isChecked
            cpuC.text.toString().toIntOrNull()?.let { if (it in 40..110) cfg.tempWarnCpuC = it }
            tempC.text.toString().toIntOrNull()?.let { if (it in 30..70) cfg.tempWarnC = it }
            fastMin.text.toString().toIntOrNull()?.let { if (it > 0) cfg.waitFastMin = it }
            slowMin.text.toString().toIntOrNull()?.let { if (it > 0) cfg.waitSlowMin = it }
            cfg.mapsChipOn = mapsChip.isChecked
            cfg.mapsChipTop = mapsTop.isChecked
            cfg.photoOn = photoOn.isChecked
            cfg.osmButtonOn = osmBtn.isChecked
            cfg.mapTilesOn = mapTiles.isChecked
            cfg.autoBackupOn = autoB.isChecked
            AutoBackup.schedule(applicationContext)
            cfg.navChipMovable = chipMove.isChecked
            cfg.photoTapOn = photoTap.isChecked
            cfg.homeKeywords = homeKw.text.toString().trim()
            cfg.shiftSummaryOn = shiftSum.isChecked
            cfg.daySummaryOn = daySum.isChecked
            sumHour.text.toString().toIntOrNull()?.let { if (it in 0..23) cfg.daySummaryHour = it }
            cfg.goalNotifyOn = goalN.isChecked
            Summary.schedule(applicationContext)
            Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
            finish()
        }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56))
        lp.topMargin = dp(8)
        root.addView(save, lp)

        val page = LinearLayout(this)
        page.orientation = LinearLayout.VERTICAL
        page.addView(banner("Settings", "Badges, goals and reminders"))
        page.addView(ScrollView(this).apply { addView(root) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(withNav(page, 3))
        scrollHaptics()
    }
}
