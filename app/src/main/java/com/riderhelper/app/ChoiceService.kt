package com.riderhelper.app

import android.accessibilityservice.AccessibilityService
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SeenOffer(val offer: Offer, var lastSeen: Long, var hits: Int = 1)

class ActiveOrder(
    val id: Long,
    val acceptMs: Long,
    var restaurant: String,
    var offer: Offer?,
    val distBase: Double
) {
    var reachedPickupMs = 0L
    var readyByMs = 0L
    var lastWaitSec = -1
    var pickupDoneMs = 0L
    var distAtPickupM = -1.0
    var reachedCustMs = 0L
    var waitRestSec = 0
    var waitCustSec = 0
    var payout = 0.0
    var distKm = 0.0
    var finished = false
    var lastCustSeenMs = 0L
    var lastSeenSaved = 0L
    var asked = false
}

/**
 * Reads the Choice app screens (it never taps, scrolls or types), shows per-km badges,
 * and logs each order from accept to delivery. It has no gesture permission at all.
 */
class ChoiceService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: ChoiceService? = null
    }

    private lateinit var cfg: AppSettings
    private lateinit var db: Db
    private val handler = Handler(Looper.getMainLooper())
    private var overlay: OverlayLayer? = null
    private var pkg: String? = null
    private var scheduled = false

    private val seen = LinkedHashMap<String, SeenOffer>()
    /** best guess of the offers' order in the list, top to bottom, to point an arrow at the best one */
    private val listOrder = ArrayList<String>()
    private val homeAlerted = HashSet<String>()
    private val addrLogged = HashSet<String>()
    private var active: ActiveOrder? = null

    private var lastDump = 0L
    private var lastSig = ""
    private var loggedScreen = ""
    private var loggedOffers = -1
    private var loggedNote = ""

    private var idleSince = 0L
    private var brightUntil = 0L
    private var fgPkg: String? = null
    private var fgSince = 0L
    private var lastReturnMs = 0L
    private var lastBusyMs = 0L

    /** what the chip says while a map app is in front; held in memory only, never saved or logged */
    private var navLines: List<String> = emptyList()
    private var navPhase = -1
        set(v) {
            field = v
            NavInfo.phase = v
            if (v < 0) {
                NavInfo.restaurantAddr = ""
                NavInfo.restaurant = ""
                NavInfo.addr = emptyList()
            }
        }
    private var navPhoto: android.graphics.Bitmap? = null
    private var photoTryMs = 0L
    private var photoBusy = false
    private val photoTries = HashMap<String, Int>()
    private var navShown = ""
    private var offOrderSince = 0L
    private var timeModel: Insights.TimeModel? = null
    private var timeModelMs = 0L
    private val sound by lazy { OfferSound(this) }
    private val soundAt = HashMap<String, Long>()
    private var restCache: Map<String, RStat> = emptyMap()
    private var restCacheMs = 0L

    private val pass = Runnable { runPass() }
    private var volGuard: VolumeGuard? = null
    private var blockPanel: BlockPanel? = null
    private val blockMemo = HashMap<String, Pair<Int, Db.BlockedRow?>>()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        cfg = AppSettings(this)
        db = Db(this)
        reload()
        Diag.connectedMs = System.currentTimeMillis()
        RootCheck.checkAndToast(this, 60_000L)
        Diag.ctx = applicationContext
        try { PhotoStore.prune(this) } catch (e: Exception) {}
        Diag.log("Service connected")
        try { Blocked.reload(db) } catch (e: Exception) { }
        try { volGuard?.stop(); volGuard = VolumeGuard(applicationContext, cfg).also { it.start() } } catch (e: Exception) { Diag.log("Volume guard failed: " + e.message) }
        Toast.makeText(applicationContext, "Rider Helper service is on", Toast.LENGTH_SHORT).show()
        if (Build.VERSION.SDK_INT >= 26) {
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(
                NotificationChannel("return", "Back to Choice", NotificationManager.IMPORTANCE_HIGH)
            )
        }
        handler.postDelayed(watchdog, 5000L)
        handler.postDelayed(poll, 1000L)
    }

    /** A short message at the bottom of the screen, for order events. */
    private fun toast(msg: String, long: Boolean = false) {
        if (!cfg.toastsOn) return
        val text = msg + "  ·  " + Clock.time(applicationContext, System.currentTimeMillis())
        handler.post {
            try {
                Toast.makeText(applicationContext, text, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
            }
        }
    }

    fun reload() {
        pkg = cfg.choicePkg ?: autoDetect()
    }

    private fun autoDetect(): String? {
        val c = launcherApps(this).filter { it.second.contains("choice", true) }
        if (c.size == 1) {
            cfg.choicePkg = c[0].first
            return c[0].first
        }
        return null
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val p = event.packageName?.toString() ?: return
        Diag.eventsTotal++
        Diag.pkgCounts[p] = (Diag.pkgCounts[p] ?: 0) + 1
        Diag.lastEventPkg = p
        Diag.lastEventMs = System.currentTimeMillis()
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && countsAsForeground(p, event)) {
            fgPkg = p
            fgSince = System.currentTimeMillis()
        }
        if (p == packageName) return
        val target = pkg
        if (target == null) Diag.lastNote = "no Choice app chosen: pick it in Settings"
        if (target == null || p != target) {
            // Another app came to the front: take the badges and the dimming away.
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                p != "com.android.systemui" && p != "android"
            ) {
                ocrFront = false
                ocrFrontAt = System.currentTimeMillis()
                if (!showNavChip(System.currentTimeMillis())) {
                    navShown = ""
                    overlay?.clear()
                }
                overlay?.setMode(false, false, 0)
                idleSince = 0L
            }
            return
        }
        Diag.choiceEvents++
        try {
            val src = event.source
            Diag.probe = "Choice event source: " + (if (src == null) "null" else "ok, children=" + src.childCount) +
                ", caps=" + (serviceInfo?.capabilities ?: -1) + ", flags=" + (serviceInfo?.flags ?: -1)
        } catch (e: Exception) {
            Diag.probe = "probe failed: " + e.javaClass.simpleName
        }
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            handler.postDelayed(pass, 500L)
            handler.postDelayed(pass, 1500L)
        }
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            // Hide badges while the list moves, redraw once it settles.
            overlay?.clear()
            handler.removeCallbacks(pass)
            scheduled = true
            handler.postDelayed(pass, 300L)
        } else if (!scheduled) {
            scheduled = true
            handler.postDelayed(pass, 150L)
        }
    }

    private fun countsAsForeground(p: String, event: AccessibilityEvent): Boolean {
        if (p == packageName) return event.className?.toString()?.startsWith(packageName) == true
        if (p == "com.android.systemui" || p == "android") return false
        val l = p.lowercase()
        return !(l.contains("inputmethod") || l.contains("keyboard"))
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        handler.removeCallbacksAndMessages(null)
        try { volGuard?.stop() } catch (e: Exception) { }
        volGuard = null
        try { blockPanel?.hide() } catch (e: Exception) { }
        overlay?.setMode(false, false, 0)
        navWin?.hide()
        heat?.hide()
        progCover?.hide()
        overlay?.detach()
        overlay = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        handler.removeCallbacksAndMessages(null)
        navWin?.hide()
        heat?.hide()
        progCover?.hide()
        overlay?.detach()
        try { sound.shutdown() } catch (e: Exception) { }
        super.onDestroy()
    }

    /** Shows a badge for a few seconds so you can see whether the overlay window works at all. */
    fun testOverlay() {
        val ov = ensureOverlay()
        ov.show(listOf(OverlayItem(listOf("Rider Helper overlay works"), Style.GOOD, top = dp(120), centerX = true)))
        handler.postDelayed({ ov.clear() }, 4000L)
    }

    // ---- one reading of the screen ----

    private fun runPass() {
        scheduled = false
        Diag.polls++
        var root: android.view.accessibility.AccessibilityNodeInfo? = null
        var seen = 0
        var total = 0
        try {
            for (w in windows) {
                total++
                val r = w.root ?: continue
                seen++
                if (r.packageName?.toString() == pkg) { root = r; break }
            }
        } catch (e: Exception) {
        }
        if (root == null) {
            val a = rootInActiveWindow
            if (a == null) {
                if (ocrWanted()) return
                Diag.lastNote = "no window content (windows: $total, with content: $seen, active root null)"
                // still keep the map chip right, even when the screen text cannot be read
                showNavChip(System.currentTimeMillis())
                return
            }
            Diag.lastRootPkg = a.packageName?.toString() ?: ""
            if (a.packageName?.toString() != pkg) {
                if (ocrWanted()) return
                Diag.lastNote = "Choice window not found (windows: $total, with content: $seen, active: ${Diag.lastRootPkg})"
                if (!showNavChip(System.currentTimeMillis())) {
                    navShown = ""
                    overlay?.clear()
                }
                overlay?.setMode(false, false, 0)
                progCover?.hide()
                return
            }
            root = a
        }
        Diag.lastRootPkg = pkg ?: ""
        navWin?.hide()
        heat?.hide()
        val dm = resources.displayMetrics
        val nodes = ScreenReader.collect(root, dm.widthPixels, dm.heightPixels)
        processScreen(root, nodes)
    }

    private fun processScreen(root: android.view.accessibility.AccessibilityNodeInfo?, nodes: List<TextNode>) {
        val dm = resources.displayMetrics
        val screen = ScreenReader.classify(nodes)
        try { updateProgressCover(nodes, dm.widthPixels, dm.heightPixels) } catch (e: Exception) { }
        val now = System.currentTimeMillis()
        Diag.lastPassMs = now
        Diag.lastNodes = nodes.size
        Diag.lastScreen = screen.name
        Diag.lastNote = if (cfg.badgesOn) "" else "badges are switched off in Settings"
        if (Diag.lastNote != loggedNote) {
            if (Diag.lastNote.isNotEmpty()) Diag.log("Note: ${Diag.lastNote}")
            loggedNote = Diag.lastNote
        }
        if (nodes.isEmpty()) Diag.lastNote = "Choice exposed no text: it may be hiding its screen from accessibility"
        if (screen.name != loggedScreen) {
            Diag.log("Choice screen: ${screen.name} (${nodes.size} text items)")
            loggedScreen = screen.name
        }

        if (cfg.inspectorOn && root != null) {
            val sig = screen.name + nodes.size
            if (sig != lastSig || now - lastDump > 8000) {
                lastSig = sig
                lastDump = now
                try {
                    Inspector.dump(this, root, screen.name, cfg.inspectorMask)
                } catch (e: Exception) {
                }
            }
        }

        when (screen) {
            Screen.TO_PICKUP, Screen.AT_PICKUP, Screen.TO_CUSTOMER, Screen.AT_CUSTOMER -> lastBusyMs = now
            Screen.IDLE, Screen.OFFERS, Screen.DELIVERED -> {
                lastBusyMs = 0L
                navLines = emptyList()
                navPhase = -1
                navPhoto = null
            }
            else -> {}
        }
        navShown = ""
        checkMissedDelivery(screen, now)
        if ((screen == Screen.IDLE || screen == Screen.OFFERS) && now - lastAskCheck > 60_000L) {
            lastAskCheck = now
            val appCtx = applicationContext
            Thread { try { Ask.maybeNotify(appCtx) } catch (e: Exception) { } }.start()
        }
        val items = ArrayList<OverlayItem>()
        if (screen == Screen.OFFERS) handleOffers(nodes, now, items) else handleOrder(screen, nodes, now, items)

        val ov = ensureOverlay()
        if (cfg.badgesOn) ov.show(items) else ov.clear()
        if (screen == Screen.OFFERS) {
            if (offersSinceMs == 0L) offersSinceMs = now
            if (!badgeTimed && items.isNotEmpty()) {
                badgeTimed = true
                Diag.log("Badge drawn " + (System.currentTimeMillis() - offersSinceMs) + " ms after the offers screen was first read (one read takes " + ScreenOcr.lastMs + " ms)")
            }
        } else { offersSinceMs = 0L; badgeTimed = false }
        applyDuty(screen, now, ov)
    }

    /** One line for the Home screen about the order in progress. No customer details. */
    fun orderLine(): String? {
        val a = active ?: return null
        if (a.finished || !TrackingState.orderOpenNow(System.currentTimeMillis())) return null
        val stage = when {
            a.reachedCustMs > 0 -> "at the customer"
            a.pickupDoneMs > 0 -> "going to the customer"
            a.reachedPickupMs > 0 -> "at the restaurant"
            else -> "going to the restaurant"
        }
        val name = if (ScreenReader.looksLikeName(a.restaurant)) a.restaurant else "Order"
        val pay = a.offer?.let { String.format(Locale.US, "  |  ₹%d", it.payout) } ?: ""
        return "$name\n$stage$pay"
    }

    /**
     * On the pickup screen Choice shows photos of the restaurant. Take one snapshot of what is on
     * screen, keep only the first thumbnail (cropped) in the app's private folder, and drop the rest.
     */
    private fun maybeCapturePhoto(a: ActiveOrder, nodes: List<TextNode>, now: Long) {
        if (Build.VERSION.SDK_INT < 30 || photoBusy || !cfg.photoOn) return
        val name = a.restaurant
        if (name.isBlank() || PhotoStore.has(this, name)) return
        if (now - photoTryMs < 4000L) return
        if (nodes.any { it.text.contains("photo helpful", true) }) return
        val k = name.lowercase()
        val tries = photoTries[k] ?: 0
        if (tries >= 6) return
        val pd = ScreenReader.find(nodes, "Pickup Details") ?: return
        val nm = nodes.firstOrNull { it.t > pd.b && it.text.trim().equals(name, true) } ?: return
        val dm = resources.displayMetrics
        val size = (dm.widthPixels * 0.18).toInt()
        val bottom = nm.t - (dm.widthPixels * 0.045).toInt()
        val top = bottom - size
        val left = nm.l.coerceAtLeast(0)
        if (top <= pd.b || bottom + 4 > dm.heightPixels * 0.9 || left + size > dm.widthPixels) return
        photoBusy = true
        photoTryMs = now
        photoTries[k] = tries + 1
        try {
            takeScreenshot(android.view.Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(r: ScreenshotResult) {
                    try {
                        val hb = r.hardwareBuffer
                        val hw = android.graphics.Bitmap.wrapHardwareBuffer(hb, r.colorSpace)
                        val full = hw?.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                        hb.close()
                        if (full != null) {
                            val sc = full.width.toFloat() / dm.widthPixels
                            val x = (left * sc).toInt().coerceIn(0, full.width - 2)
                            val y = (top * sc).toInt().coerceIn(0, full.height - 2)
                            val w = (size * sc).toInt().coerceAtMost(full.width - x)
                            val h = (size * sc).toInt().coerceAtMost(full.height - y)
                            val crop = android.graphics.Bitmap.createBitmap(full, x, y, w, h)
                            full.recycle()
                            if (PhotoStore.looksReal(crop)) {
                                val small = android.graphics.Bitmap.createScaledBitmap(crop, 220, 220, true)
                                PhotoStore.save(this@ChoiceService, name, small)
                                navPhoto = small
                                navShown = ""
                                Diag.log("Restaurant photo saved ($x,$y ${w}x$h)")
                                toast("Saved restaurant photo")
                            } else {
                                Diag.log("Restaurant photo not clear yet ($x,$y ${w}x$h)")
                            }
                        }
                    } catch (e: Exception) {
                        Diag.log("Photo capture error: " + e.javaClass.simpleName)
                    }
                    photoBusy = false
                }

                override fun onFailure(code: Int) {
                    Diag.log("Photo capture failed, code $code")
                    photoBusy = false
                }
            })
        } catch (e: Exception) {
            photoBusy = false
        }
    }

    private fun isMapApp(p: String?): Boolean =
        p != null && (p == "com.google.android.apps.maps" || p.startsWith("net.osmand") ||
            p == "app.organicmaps" || p.startsWith("com.mapswithme"))

    /**
     * While a map app is in front during an open order, keep a small chip with the restaurant name
     * (before pickup) or the customer address (after pickup). Returns true when the chip is on screen.
     */
    private var navWin: NavChip? = null
    private var progCover: ProgressCover? = null

    /**
     * Finds Choice's "Today's progress" card (by its heading, or by its Earnings / Online time / Trips row
     * when the heading is hidden under the cover) and covers it. While the cover is up, the card under it
     * cannot be read, so the cover stays as long as Choice is still on its Home screen.
     */
    private fun updateProgressCover(nodes: List<TextNode>, w: Int, h: Int) {
        if (!cfg.coverProgressOn) { progCover?.hide(); return }
        val pc = progCover ?: ProgressCover(this).also { progCover = it }
        val s = w / 1189f
        val head = nodes.firstOrNull { it.text.lowercase().replace('\u2019', '\'').contains("today's progress") }
        // the Earnings / Online time / Trips row: at least two of the three words on one line of text
        val words = setOf("earnings", "online time", "trips")
        val cand = nodes.filter { it.text.trim().lowercase() in words && it.t > h * 0.3f && it.b < h * 0.88f }
        var rowTop = -1
        var rowBottom = -1
        for (c in cand) {
            val same = cand.filter { Math.abs(it.t - c.t) < 25 * s }
            if (same.map { it.text.trim().lowercase() }.toSet().size >= 2) {
                rowTop = same.minOf { it.t }
                rowBottom = same.maxOf { it.b }
                break
            }
        }
        if (head == null && rowTop < 0) {
            val sosWord = Regex("\\bsos\\b", RegexOption.IGNORE_CASE)
            val home = nodes.any {
                val l = it.text.lowercase()
                l.contains("go online now") || l.contains("offline") || l.contains("invite a friend") ||
                    l.contains("searching for") || l.contains("deliver now") || l.contains("check now") ||
                    (it.t < h * 0.2f && sosWord.containsMatchIn(l))
            }
            val onHome = ScreenReader.classify(nodes) == Screen.UNKNOWN && home
            if (onHome && pc.rect() != null) return          // still covered and still on Home: keep it
            progMiss++
            if (progMiss >= 2 || !onHome) pc.update(null)
            return
        }
        progMiss = 0
        val top = if (head != null) head.t - (57 * s).toInt() else rowTop - (227 * s).toInt()
        val bottom = if (rowBottom > 0) rowBottom + (58 * s).toInt() else top + (324 * s).toInt()
        val card = android.graphics.Rect((47 * s).toInt() - 2, top, w - (47 * s).toInt() + 2, bottom)
        if (progLogged != top / 40) { progLogged = top / 40; Diag.log("Today's progress card found at y=${card.top}-${card.bottom}") }
        pc.update(card)
    }
    private var progMiss = 0
    private var offersSinceMs = 0L
    private var badgeTimed = false
    private var progLogged = -1

    private var heat: HeatCover? = null
    private var lastAskCheck = 0L

    private fun isOsmApp(p: String?): Boolean =
        p != null && (p.startsWith("net.osmand") || p == "app.organicmaps" || p.startsWith("com.mapswithme"))

    /** The restaurant's own address under "Pickup Details". Business address, kept in memory only. */
    private fun readRestaurantAddress(nodes: List<TextNode>, name: String) {
        if (NavInfo.restaurantAddr.isNotEmpty()) return
        val pd = ScreenReader.find(nodes, "Pickup Details") ?: return
        val i = nodes.indexOfFirst { it.t > pd.b && it.text.trim().equals(name, true) }
        if (i < 0) return
        for (k in i + 1 until minOf(nodes.size, i + 4)) {
            val t = nodes[k].text.trim()
            if (t.length > 25 && t.contains(',')) {
                NavInfo.restaurantAddr = t
                return
            }
        }
    }

    /** One tap on the chip's OSM button: search the place in OsmAnd or Organic Maps, both on this phone. */
    private fun openInOsm() {
        val q = NavInfo.osmQuery()
        if (q.isBlank()) {
            toast("Nothing to search yet")
            return
        }
        val pkg = listOf("net.osmand.plus", "net.osmand", "app.organicmaps").firstOrNull {
            try {
                packageManager.getPackageInfo(it, 0)
                true
            } catch (e: Exception) {
                false
            }
        }
        if (pkg == null) {
            toast("Install OsmAnd or Organic Maps first", true)
            return
        }
        try {
            val i = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("geo:0,0?q=" + android.net.Uri.encode(q)))
            i.setPackage(pkg)
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(i)
            Diag.log("Opened $pkg with a search")
        } catch (e: Exception) {
            toast("Could not open $pkg", true)
        }
    }

    private fun showNavChip(now: Long): Boolean {
        val ok = showNavChipInner(now)
        if (!ok) navWin?.hide()
        updateHeat(now)
        return ok
    }

    /** Black cover over a map app while the phone is too hot. Only during an order, never on the lock screen. */
    private fun updateHeat(now: Long) {
        if (!cfg.heatCoverOn) {
            heat?.hide()
            return
        }
        val km = getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
        if (km.isKeyguardLocked || !TrackingState.orderOpenNow(now) || !isMapApp(topAppPkg())) {
            heat?.hide()
            return
        }
        (heat ?: HeatCover(this, cfg).also { heat = it }).update(now)
    }

    /**
     * The app really on top right now, read from the window list. The "foreground app" remembered
     * from events can go stale after the screen is locked and unlocked, so the chip does not trust it.
     */
    private fun topAppPkg(): String? {
        try {
            var best: String? = null
            var bestLayer = -1
            for (w in windows) {
                if (w.type != android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION) continue
                val p = w.root?.packageName?.toString() ?: continue
                if (w.layer >= bestLayer) {
                    bestLayer = w.layer
                    best = p
                }
            }
            if (best != null) return best
        } catch (e: Exception) {
        }
        return fgPkg
    }

    private fun showNavChipInner(now: Long): Boolean {
        if (!cfg.mapsChipOn || navLines.isEmpty() || !TrackingState.orderOpenNow(now)) return false
        // never show the customer's address on the lock screen
        val km = getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
        if (km.isKeyguardLocked) return false
        val top = topAppPkg()
        if (!isMapApp(top)) return false
        val dm = resources.displayMetrics
        val maxW = (dm.widthPixels * 0.62).toInt()
        val photo = if (navPhase == 0) navPhoto else null
        val key = navLines.joinToString("|") + cfg.mapsChipTop + (photo != null)
        if (cfg.navChipMovable) {
            overlay?.clear()
            val nw = navWin ?: NavChip(this, cfg).also { navWin = it }
            var shown = navLines
            if (navPhase == 1 && Blocked.places.isNotEmpty() && TrackingState.lastFixMs > 0 && now - TrackingState.lastFixMs < 120_000L) {
                Blocked.inCircle(TrackingState.lastLat, TrackingState.lastLon)?.let { shown = shown + ("⛔ No return area: " + it.name) }
            }
            val canBlock = navPhase == 1 && NavInfo.addr.isNotEmpty() && !isOsmApp(top)
            nw.show(shown, photo, cfg.mapsChipTop, maxW, if (cfg.osmButtonOn && !isOsmApp(top)) ({ openInOsm() }) else null,
                if (canBlock) ({ startBlock() }) else null)
            navShown = key
            return true
        }
        navWin?.hide()
        if (key == navShown) return true
        val item = if (cfg.mapsChipTop)
            OverlayItem(navLines, Style.NEUTRAL, top = (dm.heightPixels * 0.13).toInt(), left = dp(12), maxW = maxW, photo = photo)
        else
            OverlayItem(navLines, Style.NEUTRAL, above = (dm.heightPixels * 0.80).toInt(), left = dp(12), maxW = maxW, photo = photo)
        ensureOverlay().show(listOf(item))
        navShown = key
        return true
    }

    private fun ensureOverlay(): OverlayLayer {
        var o = overlay
        if (o == null) {
            o = OverlayLayer(this)
            o.onTouch = {
                brightUntil = System.currentTimeMillis() + cfg.brightHoldSec * 1000L
                idleSince = 0L
                handler.post(pass)
            }
            overlay = o
        }
        return o
    }

    // ---- duty mode: stay awake, dim while idle, bright when offers arrive ----

    private fun applyDuty(screen: Screen, now: Long, ov: OverlayLayer) {
        if (!cfg.dutyOn || !TrackingState.active) {
            ov.setMode(false, false, 0)
            idleSince = 0L
            return
        }
        val a = active
        val busy = a != null && !a.finished
        if (screen == Screen.IDLE && !busy) {
            if (idleSince == 0L) idleSince = now
            val dimAt = maxOf(idleSince + 3000L, brightUntil)
            if (now >= dimAt) {
                ov.setMode(true, true, cfg.dimPercent)
            } else {
                ov.setMode(false, true, 0)
                handler.postDelayed(pass, dimAt - now + 100L)
            }
        } else {
            idleSince = 0L
            ov.setMode(false, true, 0)
        }
    }

    // ---- return to Choice ----

    private val watchdog = object : Runnable {
        override fun run() {
            try {
                checkReturn()
            } catch (e: Exception) {
            }
            handler.postDelayed(this, 5000L)
        }
    }

    /**
     * Choice sends very few accessibility signals, so waiting for a signal is not enough.
     * Read the screen once a second while the phone is on; it is cheap when Choice is not in front.
     */

    // ---- reading Choice from screenshots, for when it hides its text ----

    @Volatile private var ocrFront = false
    @Volatile private var ocrFrontAt = 0L
    private var ocrFrontBusy = false
    private var ocrLogged = false
    private var ocrDumpAt = 0L

    /** True when screenshot reading is on and Choice is in front; starts the next reading. */
    private fun ocrWanted(): Boolean {
        if (!cfg.ocrOn || android.os.Build.VERSION.SDK_INT < 30) return false
        if (RootCheck.granted == null) RootCheck.checkAndToast(this, 600_000L)
        val now = System.currentTimeMillis()
        if (now - ocrFrontAt > (if (ocrFront) 2000L else 3000L) && !ocrFrontBusy) {
            ocrFrontBusy = true
            Thread {
                try {
                    val p = ProcessBuilder("su", "-c", "dumpsys window | grep mCurrentFocus").redirectErrorStream(true).start()
                    val txt = p.inputStream.bufferedReader().readText()
                    p.waitFor()
                    val front = pkg != null && txt.contains(pkg!!)
                    if (txt.isNotBlank()) RootCheck.granted = true
                    ocrFront = front
                } catch (e: Exception) {
                    ocrFront = false
                }
                ocrFrontAt = System.currentTimeMillis()
                ocrFrontBusy = false
            }.start()
        }
        if (!ocrFront) return false
        if (!ocrLogged) { ocrLogged = true; Diag.log("Choice hides its text: reading it from screenshots") }
        Diag.lastRootPkg = pkg ?: ""
        Diag.lastNote = "reading Choice from screenshots (" + ScreenOcr.lastMs + " ms each)"
        val dm = resources.displayMetrics
        val mine = ArrayList<android.graphics.Rect>()
        overlay?.rects?.let { mine.addAll(it) }
        progCover?.rect()?.let { mine.add(it) }
        ScreenOcr.read(this, (dm.heightPixels * 0.078f).toInt()) { raw ->
            // drop text that is the helper's own badges and cover
            val nodes = raw?.filter { n ->
                val cx = (n.l + n.r) / 2
                val cy = (n.t + n.b) / 2
                mine.none { r -> cx >= r.left - 6 && cx <= r.right + 6 && cy >= r.top - 6 && cy <= r.bottom + 6 }
            }
            val steady = if (nodes != null) ScreenOcr.smooth(nodes) else null
            handler.post {
                if (steady != null && ocrFront) {
                    val nodes = steady
                    navWin?.hide()
                    heat?.hide()
                    try { processScreen(null, nodes) } catch (e: Exception) { Diag.log("Screen error: " + e.javaClass.simpleName) }
                    ocrDebugDump(nodes)
                }
                // keep reading at once while offers are showing; slower on quiet screens
                if (ocrFront) handler.postDelayed(pass, if (Diag.lastScreen == "OFFERS") 30L else 250L)
            }
        }
        return true
    }

    /** Only while a tuning file exists: keeps the last screen text so reading can be checked. */
    private fun ocrDebugDump(nodes: List<TextNode>) {
        val f = java.io.File(filesDir, "ocr_debug_on")
        if (!f.exists()) return
        val now = System.currentTimeMillis()
        if (now - ocrDumpAt < 4000L) return
        ocrDumpAt = now
        try {
            val sb = StringBuilder("screen=" + Diag.lastScreen + " ms=" + ScreenOcr.lastMs + "\n")
            for (n in nodes) sb.append('[').append(n.l).append(',').append(n.t).append(',').append(n.r).append(',').append(n.b).append("] ").append(n.text).append('\n')
            java.io.File(filesDir, "ocr_debug.txt").appendText(sb.toString() + "----\n")
        } catch (e: Exception) { }
    }

    private var statusAt = 0L

    /** Plain-text status next to the app data, so a problem can be diagnosed without screenshots. */
    private fun writeStatus() {
        val now = System.currentTimeMillis()
        if (now - statusAt < 3000L) return
        statusAt = now
        val sb = StringBuilder()
        sb.append("time=").append(now).append(" fg=").append(fgPkg).append('\n')
        sb.append("events=").append(Diag.eventsTotal).append(" choiceEvents=").append(Diag.choiceEvents)
            .append(" polls=").append(Diag.polls).append(" lastPassMs=").append(Diag.lastPassMs).append('\n')
        sb.append("screen=").append(Diag.lastScreen).append(" nodes=").append(Diag.lastNodes).append(" offers=").append(Diag.lastOffers).append('\n')
        sb.append("note=").append(Diag.lastNote).append('\n').append("probe=").append(Diag.probe).append('\n')
        sb.append("pkgs=").append(Diag.pkgCounts.toString()).append('\n')
        try {
            for (w in windows) {
                sb.append("window type=").append(w.type).append(" layer=").append(w.layer)
                    .append(" active=").append(w.isActive).append(" pkg=").append(w.root?.packageName).append('\n')
            }
        } catch (e: Exception) { sb.append("windows failed: ").append(e.javaClass.simpleName).append('\n') }
        try { java.io.File(filesDir, "diag_status.txt").writeText(sb.toString()) } catch (e: Exception) { }
    }

    private val poll = object : Runnable {
        override fun run() {
            writeStatus()
            try {
                if ((getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive) runPass()
            } catch (e: Exception) {
            }
            // read faster while the offers list is showing, so new or missed offers update at once
            handler.postDelayed(this, if (Diag.lastScreen == "OFFERS") 300L else 1000L)
        }
    }

    private fun isExcluded(p: String): Boolean {
        if (p == packageName) return true
        val l = p.lowercase()
        return l == "com.google.android.apps.maps" ||
            l.contains("dialer") || l.contains("incallui") || l.contains("telecom") ||
            l == "com.android.settings" || l.contains("packageinstaller") ||
            l.contains("permissioncontroller") || l == "com.lbe.security.miui" ||
            l == "com.miui.securitycenter"
    }

    private fun checkReturn() {
        if (!cfg.returnOn) return
        val choice = pkg ?: return
        val now = System.currentTimeMillis()
        if (!TrackingState.active) return
        if (now < cfg.returnPausedUntil) return
        val a = active
        if (a != null && !a.finished && now - a.acceptMs < 90 * 60_000L) return
        if (TrackingState.orderOpenNow(now)) return
        // Also stay put if an order screen was seen recently, even if the order was missed.
        if (lastBusyMs > 0L && now - lastBusyMs < 90 * 60_000L) return
        if (!(getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive) return
        val mode = (getSystemService(Context.AUDIO_SERVICE) as AudioManager).mode
        if (mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_RINGTONE ||
            mode == AudioManager.MODE_IN_COMMUNICATION
        ) return
        val fg = fgPkg ?: return
        if (fg == choice || isExcluded(fg)) return
        if (now - fgSince < cfg.returnDelaySec * 1000L) return
        if (now - lastReturnMs < 60_000L) return
        lastReturnMs = now
        bringChoiceBack(choice)
    }

    private fun bringChoiceBack(choice: String) {
        val launch = packageManager.getLaunchIntentForPackage(choice) ?: return
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(launch)
        } catch (e: Exception) {
        }
        // If Android refused the launch, leave a tap-to-open notification instead.
        handler.postDelayed({
            if (fgPkg != choice) postReturnNotification(choice)
        }, 3000L)
    }

    private fun postReturnNotification(choice: String) {
        val launch = packageManager.getLaunchIntentForPackage(choice) ?: return
        val pi = PendingIntent.getActivity(this, 7, launch, PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, "return")
            .setContentTitle("Back to Choice")
            .setContentText("You're between orders. Tap to open Choice.")
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(31, n)
    }

    private fun keyOf(o: Offer) = "${o.payout}|${o.pickupKm}|${o.dropKm}"

    private fun shortName(s: String, n: Int) = if (s.length > n) s.take(n - 1) + "…" else s

    /** The blocked place whose words are in this offer's drop text, or null. Remembered per offer until the list changes. */
    private fun blockedFor(o: Offer): Db.BlockedRow? {
        if (Blocked.places.isEmpty() || o.dropAddr.isBlank()) return null
        val k = keyOf(o)
        val m = blockMemo[k]
        if (m != null && m.first == Blocked.version) return m.second
        val r = Blocked.matchText(o.dropAddr)
        blockMemo[k] = Pair(Blocked.version, r)
        if (blockMemo.size > 200) blockMemo.keys.toList().take(100).forEach { blockMemo.remove(it) }
        if (r != null && blockLogged.add(k)) Diag.log("No-return place matched on an offer: " + r.name)
        return r
    }

    private val blockLogged = HashSet<String>()

    /** The chip's block button: open the small panel with the place names from the address on screen. */
    private fun startBlock() {
        val here = Blocked.here(this)
        if (here == null) {
            toast("No GPS fix yet, try again in a moment", true)
            return
        }
        val panel = blockPanel ?: BlockPanel(this).also { blockPanel = it }
        panel.show(Blocked.pieces(NavInfo.addr)) { name, words, radius ->
            try {
                db.addBlocked(name, words, here.first, here.second, radius)
                Blocked.reload(db)
                blockMemo.clear()
                Diag.log("Blocked a place: " + name + ", circle " + radius + " m, " + words.size + " name(s)")
                toast("Blocked: " + name + " (" + (if (radius >= 1000) (radius / 1000).toString() + " km" else "$radius m") + ")", true)
            } catch (e: Exception) {
                toast("Could not save the place", true)
            }
        }
    }

    private fun isHome(o: Offer, kws: List<String>): Boolean {
        if (kws.isEmpty() || o.dropAddr.isBlank()) return false
        val a = o.dropAddr.lowercase()
        return kws.any { a.contains(it) }
    }

    /** Keep a running guess of the list order from what is on screen now (top to bottom). */
    private fun updateOrder(visible: List<String>) {
        if (visible.isEmpty()) return
        val firstKnown = visible.indexOfFirst { listOrder.contains(it) }
        if (firstKnown < 0) {
            listOrder.addAll(visible.filter { !listOrder.contains(it) })
            return
        }
        // unknown ones above the first known card go before it, the rest follow the card above them
        var pos = listOrder.indexOf(visible[firstKnown])
        for (i in firstKnown - 1 downTo 0) if (!listOrder.contains(visible[i])) listOrder.add(pos, visible[i])
        pos = listOrder.indexOf(visible[firstKnown])
        var prev = pos
        for (i in firstKnown + 1 until visible.size) {
            val k = visible[i]
            val at = listOrder.indexOf(k)
            if (at >= 0) prev = at else {
                listOrder.add(prev + 1, k)
                prev += 1
            }
        }
    }

    /** "on screen", "▲" or "▼" for where an offer sits compared with what is showing. */
    private fun pointer(key: String, visible: List<String>): String {
        if (visible.contains(key)) return "on screen"
        val at = listOrder.indexOf(key)
        val first = listOrder.indexOf(visible.firstOrNull() ?: return "")
        if (at < 0 || first < 0) return ""
        return if (at < first) "▲" else "▼"
    }

    private fun verdict(perKm: Double): Style = when {
        perKm >= cfg.greenKm -> Style.GOOD
        perKm >= cfg.yellowKm -> Style.OK
        else -> Style.BAD
    }

    private fun mmss(sec: Int) = String.format(Locale.US, "%d:%02d", sec / 60, sec % 60)

    // ---- offers list ----

    /** "wait ~14m, slow (5 visits)" from the rider's own history; null until the restaurant has 2 or more visits. */
    private fun waitLine(name: String): String? {
        if (!cfg.waitBadgeOn || name.isBlank()) return null
        val now = System.currentTimeMillis()
        if (now - restCacheMs > 300_000L) {
            restCacheMs = now
            restCache = try { Insights.restaurantMap(db) } catch (e: Exception) { emptyMap() }
        }
        val key = name.trim().lowercase()
        val s = restCache[key]
            ?: if (key.length >= 5) restCache.entries.firstOrNull { it.key.length >= 5 && (it.key.contains(key) || key.contains(it.key)) }?.value else null
        if (s == null || s.n < 2) return null
        val label = Insights.waitLabel(cfg, s.avgWaitS, s.n)
        return String.format(Locale.US, "wait ~%dm%s (%d visits)", s.avgWaitS / 60, if (label.isEmpty()) "" else ", $label", s.n)
    }

    /** "about 28 min" from the rider's own finished orders; null until there are enough, or when switched off. */
    private fun etaLine(o: Offer): String? {
        if (!cfg.etaBadgeOn || o.totalKm <= 0.0) return null
        val now = System.currentTimeMillis()
        if (now - timeModelMs > 300_000L) {
            timeModelMs = now
            timeModel = try { Insights.timeModel(db) } catch (e: Exception) { null }
        }
        val m = timeModel ?: return null
        val name = o.restaurant.trim().lowercase()
        val rs = if (name.length >= 3) restCache[name] else null
        return "about " + Insights.estimateMin(m, o.totalKm, rs) + " min"
    }

    private fun handleOffers(nodes: List<TextNode>, now: Long, items: MutableList<OverlayItem>) {
        val w = resources.displayMetrics.widthPixels
        val offers = ScreenReader.parseOffers(nodes, w)
        Diag.lastOffers = offers.size
        if (offers.size != loggedOffers) {
            Diag.log("Offers on screen: ${offers.size}")
            loggedOffers = offers.size
        }
        val cost = cfg.costPerKm()
        try { Blocked.reloadIfOld(db, now) } catch (e: Exception) { }
        val hdr0 = ScreenReader.header(nodes)
        val hdrBottom = hdr0?.second?.b ?: dp(120)
        val rejects = nodes.filter { it.text.trim().equals("Reject", true) }.sortedBy { it.t }
        val homeKw = cfg.homeList()
        val visible = offers.map { keyOf(it) }
        for (o in offers) seen[keyOf(o)] = SeenOffer(o, now, (seen[keyOf(o)]?.hits ?: 0) + 1)
        listOrder.removeAll { !seen.containsKey(it) }
        updateOrder(visible)
        val bestKey = seen.entries.filter { now - it.value.lastSeen <= 30_000L && it.value.hits >= 2 }
            .sortedByDescending { it.value.lastSeen }.take(maxOf(offers.size, ScreenReader.header(nodes)?.first ?: offers.size))
            .maxByOrNull { it.value.offer.perKm }?.key
        for (o in offers) {
            val net = if (o.totalKm > 0) (o.payout - o.totalKm * cost) / o.totalKm else 0.0
            val home = isHome(o, homeKw)
            val isBest = keyOf(o) == bestKey
            val prefix = when {
                isBest && home -> "★ BEST + HOME  "
                isBest -> "★ "
                else -> ""
            }
            val blk = blockedFor(o)
            val perKm = prefix + String.format(Locale.US, "₹%.1f/km", o.perKm) + (if (home && !isBest) "  HOME" else "")
            if (homeKw.isNotEmpty()) {
                // Shows in the app log what the app read as the drop area, so a missing match can be fixed.
                if (addrLogged.add(keyOf(o))) {
                    Diag.log("Drop text read: " + (if (o.dropAddr.isBlank()) "(none)" else o.dropAddr.take(50)) + if (home) "  -> HOME" else "")
                }
                if (home && homeAlerted.add(keyOf(o))) {
                    toast(String.format(Locale.US, "Offer toward home: ₹%d, ₹%.1f/km", o.payout, o.perKm) + if (isBest) " (best)" else "", true)
                    Diag.log("Home offer: ₹${o.payout}, ${"%.1f".format(Locale.US, o.perKm)}/km")
                }
            }
            if (now - (soundAt[keyOf(o)] ?: -1_000_000L) > 180_000L) {
                soundAt[keyOf(o)] = now
                if (soundAt.size > 300) soundAt.entries.removeAll { now - it.value > 180_000L }
                try { sound.onOffer(cfg, o, verdict(o.perKm), home) } catch (e: Exception) { Diag.log("Offer sound failed: " + e.message) }
            }
            val hidden = o.payoutTop < hdrBottom + dp(40)
            val rej = if (hidden) rejects.firstOrNull { it.t > o.payoutTop } else null
            if (hidden && rej != null) {
                // The payout is scrolled out of sight: put a one-line badge in the gap above Reject.
                items.add(
                    OverlayItem(
                        listOf((if (blk != null) "⛔ " + shortName(blk.name, 14) + "  " else "") + perKm + String.format(Locale.US, "  net ₹%.1f", net)),
                        verdict(o.perKm),
                        above = rej.t - dp(4),
                        right = dp(28)
                    )
                )
            } else {
                val lines = arrayListOf(perKm, String.format(Locale.US, "%.1f km, net ₹%.1f/km", o.totalKm, net))
                if (blk != null) lines.add(0, "⛔ NO RETURN · " + shortName(blk.name, 18))
                waitLine(o.restaurant)?.let { lines.add(it) }
                etaLine(o)?.let { lines.add(it) }
                items.add(
                    OverlayItem(
                        lines,
                        verdict(o.perKm),
                        top = maxOf(o.payoutTop, hdrBottom + dp(4)),
                        right = (w * 0.10).toInt()
                    )
                )
            }
        }
        val iter = seen.entries.iterator()
        while (iter.hasNext()) if (now - iter.next().value.lastSeen > 90_000L) iter.remove()

        val hdr = ScreenReader.header(nodes)
        // Only offers that are probably still in the list: seen in the last 30 s, and no more than the
        // list's own count (the most recently seen ones). Older ones were taken or expired.
        val curr = if (hdr != null)
            seen.entries.filter { now - it.value.lastSeen <= 30_000L && it.value.hits >= 2 }
                .sortedByDescending { it.value.lastSeen }.take(hdr.first)
        else emptyList()
        val best = curr.maxByOrNull { it.value.offer.perKm }?.value
        if (hdr != null && best != null) {
            val total = hdr.first
            val count = minOf(curr.size, total)
            val lines = ArrayList<String>()
            lines.add(String.format(Locale.US, "Best ₹%.1f/km", best.offer.perKm))
            lines.add("$count of $total seen")
            val ptr = pointer(keyOf(best.offer), visible)
            if (ptr == "on screen") lines.add("★ best is on screen")
            else if (ptr.isNotEmpty()) lines.add(ptr + " best: " + shortName(best.offer.restaurant, 16))
            if (homeKw.isNotEmpty()) {
                val home = curr.filter { isHome(it.value.offer, homeKw) }.maxByOrNull { it.value.offer.perKm }
                if (home != null) {
                    val hp = pointer(home.key, visible)
                    lines.add(
                        String.format(Locale.US, "Home ₹%.1f/km ", home.value.offer.perKm) +
                            (if (hp == "on screen") "on screen" else hp)
                    )
                }
            }
            items.add(
                OverlayItem(
                    lines,
                    Style.NEUTRAL,
                    top = hdr.second.t,
                    left = hdr.second.l + dp(112)
                )
            )
        }
    }

    // ---- order tracking ----

    private fun matchOffer(name: String): Offer? {
        if (name.isBlank()) return null
        return seen.values
            .filter {
                val r = it.offer.restaurant
                r.isNotBlank() && (r.equals(name, true) || r.contains(name, true) || name.contains(r, true))
            }
            .maxByOrNull { it.lastSeen }?.offer
    }

    private fun startOrder(name: String, now: Long) {
        val offer = matchOffer(name)
        val shiftOn = TrackingState.active
        val base = if (shiftOn) TrackingState.distanceM else -1.0
        val id = db.insertOrder(
            if (shiftOn) TrackingState.shiftId else -1L, now, name,
            offer?.payout?.toDouble() ?: 0.0, offer?.pickupKm ?: 0.0, offer?.dropKm ?: 0.0
        )
        active = ActiveOrder(id, now, name, offer, base)
        TrackingState.orderActive = true
        TrackingState.orderStartMs = now
        toast(
            if (offer != null) String.format(Locale.US, "Order started: ₹%d, %.1f km, ₹%.1f/km", offer.payout, offer.totalKm, offer.perKm)
            else "Order started: $name"
        )
        Diag.log("Order started: $name" + (offer?.let { ", ₹${it.payout}, ${"%.1f".format(it.totalKm)} km" } ?: ", no matching offer"))
    }

    private fun upd(a: ActiveOrder, col: String, v: Long) {
        val cv = ContentValues()
        cv.put(col, v)
        db.updateOrder(a.id, cv)
    }

    private fun orderKm(a: ActiveOrder): Double =
        if (a.distBase >= 0 && TrackingState.active) (TrackingState.distanceM - a.distBase) / 1000.0 else -1.0

    private fun handleOrder(screen: Screen, nodes: List<TextNode>, now: Long, items: MutableList<OverlayItem>) {
        // a new order starts when the "go to the restaurant" screen shows up
        if (screen == Screen.TO_PICKUP || screen == Screen.AT_PICKUP) {
            val cur = active
            val name = ScreenReader.pickupRestaurant(nodes)
            val isNew = cur == null || cur.finished ||
                (screen == Screen.TO_PICKUP && name.isNotBlank() && !cur.restaurant.equals(name, true))
            if (isNew) {
                // The last order was never marked delivered: ask instead of silently dropping it.
                if (cur != null && !cur.finished && cur.reachedCustMs > 0 && !cur.asked) askDelivered(cur)
                startOrder(name, now)
            }
            // The name sometimes is not readable on the first look: fix it as soon as it is.
            val c2 = active
            if (c2 != null && !c2.finished && name.isNotBlank() && !c2.restaurant.equals(name, true) &&
                (c2.restaurant.isBlank() || !ScreenReader.looksLikeName(c2.restaurant))
            ) {
                c2.restaurant = name
                val cv = ContentValues()
                cv.put("restaurant", name)
                if (c2.offer == null) {
                    matchOffer(name)?.let {
                        c2.offer = it
                        cv.put("offer_payout", it.payout.toDouble())
                        cv.put("offer_pickup_km", it.pickupKm)
                        cv.put("offer_drop_km", it.dropKm)
                    }
                }
                db.updateOrder(c2.id, cv)
                Diag.log("Order restaurant name fixed: $name")
            }
        }
        val a = active ?: return

        if (!a.finished && (screen == Screen.TO_CUSTOMER || screen == Screen.AT_CUSTOMER)) {
            a.lastCustSeenMs = now
            if (now - a.lastSeenSaved > 10_000L) {
                a.lastSeenSaved = now
                upd(a, "last_seen_ms", now)
            }
        }

        if (!a.finished) {
            when (screen) {
                Screen.TO_PICKUP, Screen.AT_PICKUP -> {
                    navLines = listOf(shortName(a.restaurant, 30))
                    navPhase = 0
                    NavInfo.restaurant = a.restaurant
                    readRestaurantAddress(nodes, a.restaurant)
                    if (cfg.photoOn) {
                        navPhoto = PhotoStore.load(this, a.restaurant)
                        maybeCapturePhoto(a, nodes, now)
                    } else navPhoto = null
                }
                Screen.TO_CUSTOMER, Screen.AT_CUSTOMER -> {
                    val ad = ScreenReader.customerAddress(nodes)
                    val fullAd = ScreenReader.customerAddress(nodes, true)
                    if (fullAd.isNotEmpty()) NavInfo.addr = fullAd
                    navLines = if (ad.isNotEmpty()) ad else if (navPhase == 1) navLines else emptyList()
                    navPhase = 1
                    navPhoto = null
                }
                else -> {}
            }
        }

        if (cfg.cornerOn && !a.finished) {
            val dm = resources.displayMetrics
            val chipTop = (dm.heightPixels * 0.064).toInt()
            val chipLeft = (dm.widthPixels * 0.16).toInt()
            val chipMax = (dm.widthPixels * 0.5).toInt()
            when (screen) {
                Screen.TO_PICKUP, Screen.AT_PICKUP ->
                    items.add(OverlayItem(listOf(shortName(a.restaurant, 30)), Style.NEUTRAL, top = chipTop, left = chipLeft, maxW = chipMax))
                Screen.TO_CUSTOMER, Screen.AT_CUSTOMER -> {
                    // read live from the screen; never saved or logged
                    val ad = ScreenReader.customerAddress(nodes)
                    if (ad.isNotEmpty()) items.add(OverlayItem(ad, Style.NEUTRAL, top = chipTop, left = chipLeft, maxW = chipMax))
                }
                else -> {}
            }
        }

        when (screen) {
            Screen.TO_PICKUP -> {
                val offer = a.offer
                val anchor = ScreenReader.find(nodes, "Call Restaurant")
                if (offer != null && anchor != null) {
                    items.add(
                        OverlayItem(
                            listOf(
                                String.format(Locale.US, "₹%.1f/km", offer.perKm),
                                String.format(Locale.US, "%.1f km, ₹%d", offer.totalKm, offer.payout)
                            ),
                            verdict(offer.perKm),
                            top = anchor.t - dp(6),
                            left = anchor.r + dp(40)
                        )
                    )
                }
            }

            Screen.AT_PICKUP -> {
                if (a.finished) return
                if (a.reachedPickupMs == 0L) {
                    a.reachedPickupMs = now
                    upd(a, "reached_pickup_ms", now)
                    toast("At the restaurant, wait timer running")
                }
                ScreenReader.readyByMs(nodes)?.let {
                    if (a.readyByMs == 0L) {
                        a.readyByMs = it
                        upd(a, "ready_by_ms", it)
                    }
                }
                ScreenReader.waitSeconds(nodes)?.let { a.lastWaitSec = it }
                val waited = if (a.lastWaitSec >= 0) a.lastWaitSec else ((now - a.reachedPickupMs) / 1000).toInt()
                val late = if (a.readyByMs > 0 && now > a.readyByMs) ((now - a.readyByMs) / 60000).toInt() else 0
                val l2 = when {
                    a.readyByMs <= 0 -> "waiting for the food"
                    late > 0 -> "$late min past ready time"
                    else -> "ready by " + Clock.time(this, a.readyByMs)
                }
                val anchor = ScreenReader.find(nodes, "Pickup Complete")
                if (anchor != null) {
                    items.add(
                        OverlayItem(
                            listOf("Waited ${mmss(waited)}", l2),
                            if (late >= 5) Style.BAD else Style.NEUTRAL,
                            above = anchor.t,
                            centerX = true
                        )
                    )
                }
            }

            Screen.TO_CUSTOMER -> {
                if (a.finished) return
                if (a.pickupDoneMs == 0L) {
                    a.pickupDoneMs = now
                    a.distAtPickupM = if (TrackingState.active) TrackingState.distanceM else -1.0
                    a.waitRestSec = if (a.lastWaitSec >= 0) a.lastWaitSec
                    else if (a.reachedPickupMs > 0) ((now - a.reachedPickupMs) / 1000).toInt() else 0
                    upd(a, "pickup_done_ms", now)
                    upd(a, "wait_rest_s", a.waitRestSec.toLong())
                    toast("Picked up. Restaurant wait " + mmss(a.waitRestSec))
                }
                // nearly at the customer: you have ridden most of the distance the offer gave for the drop
                val drop = a.offer?.dropKm ?: 0.0
                if (drop >= 0.5 && a.distAtPickupM >= 0 && TrackingState.active &&
                    (TrackingState.distanceM - a.distAtPickupM) / 1000.0 >= drop * 0.9
                ) TrackingState.nearDeliveryMs = now
                val km = orderKm(a)
                val anchor = ScreenReader.find(nodes, "Chat") ?: ScreenReader.find(nodes, "Call")
                if (anchor != null) {
                    val l1 = if (km >= 0) String.format(Locale.US, "%.1f km this order", km) else "On the way"
                    items.add(
                        OverlayItem(
                            listOf(l1, "restaurant wait ${mmss(a.waitRestSec)}"),
                            Style.NEUTRAL,
                            top = anchor.t - dp(6),
                            left = anchor.r + dp(40)
                        )
                    )
                }
            }

            Screen.AT_CUSTOMER -> {
                if (a.finished) return
                TrackingState.nearDeliveryMs = now
                if (a.reachedCustMs == 0L) {
                    a.reachedCustMs = now
                    upd(a, "reached_cust_ms", now)
                    toast("At the customer")
                }
                val anchor = ScreenReader.find(nodes, "Delivery Complete")
                if (anchor != null) {
                    items.add(
                        OverlayItem(
                            listOf("At customer ${mmss(((now - a.reachedCustMs) / 1000).toInt())}"),
                            Style.NEUTRAL,
                            above = anchor.t,
                            centerX = true
                        )
                    )
                }
            }

            Screen.DELIVERED -> {
                if (!a.finished) finish(a, ScreenReader.deliveredPayout(nodes) ?: 0.0, now)
                val anchor = ScreenReader.find(nodes, "Get next order")
                if (anchor != null && a.payout > 0) {
                    val l1 = if (a.distKm > 0.3)
                        String.format(Locale.US, "₹%.0f, %.1f km, ₹%.1f/km", a.payout, a.distKm, a.payout / a.distKm)
                    else String.format(Locale.US, "₹%.0f delivered", a.payout)
                    items.add(
                        OverlayItem(
                            listOf(l1, "waits: restaurant ${a.waitRestSec / 60}m, customer ${a.waitCustSec / 60}m"),
                            if (a.distKm > 0.3) verdict(a.payout / a.distKm) else Style.NEUTRAL,
                            above = anchor.t,
                            centerX = true
                        )
                    )
                }
            }

            else -> {}
        }
    }

    /**
     * The rider arrived at the customer, but Choice went back to its home or offers screen without
     * the delivered screen ever showing. Wait a few seconds, then ask whether it was delivered.
     */
    private fun checkMissedDelivery(screen: Screen, now: Long) {
        val a = active
        if (a != null && !a.finished && !a.asked && a.reachedCustMs > 0 &&
            (screen == Screen.IDLE || screen == Screen.OFFERS)
        ) {
            if (offOrderSince == 0L) offOrderSince = now
            if (now - offOrderSince >= 8000L) askDelivered(a)
        } else {
            offOrderSince = 0L
        }
    }

    private fun askDelivered(a: ActiveOrder) {
        a.asked = true
        a.finished = true
        TrackingState.orderActive = false
        lastBusyMs = 0L
        navLines = emptyList()
        navPhase = -1
        navPhoto = null
        offOrderSince = 0L
        Diag.log("Order not marked delivered: ${a.restaurant}. Asked the rider to confirm.")
        try {
            OrderFix.ask(applicationContext, a.id)
        } catch (e: Exception) {
        }
    }

    private fun finish(a: ActiveOrder, payout: Double, now: Long) {
        a.finished = true
        TrackingState.orderActive = false
        TrackingState.lastDeliveredMs = now
        lastBusyMs = 0L
        navLines = emptyList()
        navPhase = -1
        navPhoto = null
        a.payout = payout
        Diag.log("Order delivered: ${a.restaurant}, ₹${payout.toInt()}")
        a.waitCustSec = if (a.reachedCustMs > 0) ((now - a.reachedCustMs) / 1000).toInt() else 0
        a.distKm = orderKm(a).coerceAtLeast(0.0)
        val cv = ContentValues()
        cv.put("delivered_ms", now)
        cv.put("payout", payout)
        cv.put("wait_cust_s", a.waitCustSec)
        cv.put("dist_m", a.distKm * 1000.0)
        cv.put("closed", 1)
        db.updateOrder(a.id, cv)
        if (payout > 0) {
            db.addEarning(now, payout)
            try {
                if (Summary.checkGoal(applicationContext)) {
                    toast("Daily goal reached", true)
                    Diag.log("Daily goal reached")
                }
            } catch (e: Exception) {
            }
        }
        val more = try {
            Motivation.afterDelivery(applicationContext)
        } catch (e: Exception) {
            ""
        }
        toast("Delivered. Earned ₹${payout.toInt()}" + more, true)
    }
}
