package com.riderhelper.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager

/**
 * Far-off places where you ride back with no return order. A place has place-name words (matched on the
 * offer's drop text, before you accept) and a circle (used while you ride to the customer).
 * Only what you choose to block is saved. Customer addresses are never stored.
 */
object Blocked {
    @Volatile var places: List<Db.BlockedRow> = emptyList()
    @Volatile var version = 0
    @Volatile private var loadedMs = 0L

    fun reload(db: Db) {
        places = db.blockedPlaces()
        version++
        loadedMs = System.currentTimeMillis()
    }

    fun reloadIfOld(db: Db, now: Long) {
        if (now - loadedMs > 20_000L) reload(db)
    }

    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    /** The blocked place whose words appear in the drop text (loose: ignores spaces, punctuation and one wrong letter). */
    fun matchText(text: String): Db.BlockedRow? {
        if (text.isBlank()) return null
        val hay = norm(text)
        for (p in places) for (w in p.words) {
            val n = norm(w)
            if (n.length < 3) continue
            if (hay.contains(n)) return p
            if (n.length >= 7 && fuzzy(hay, n)) return p
        }
        return null
    }

    private fun fuzzy(hay: String, needle: String): Boolean {
        val m = needle.length
        for (len in (m - 1)..(m + 1)) {
            if (len > hay.length) continue
            for (i in 0..(hay.length - len)) if (lev1(hay, i, len, needle)) return true
        }
        return false
    }

    /** true when the window hay[i, i+len) is within one edit of needle */
    private fun lev1(h: String, i: Int, len: Int, n: String): Boolean {
        val a = len
        val b = n.length
        if (Math.abs(a - b) > 1) return false
        var x = 0
        var y = 0
        var edits = 0
        while (x < a && y < b) {
            if (h[i + x] == n[y]) { x++; y++ } else {
                edits++
                if (edits > 1) return false
                if (a > b) x++ else if (a < b) y++ else { x++; y++ }
            }
        }
        edits += (a - x) + (b - y)
        return edits <= 1
    }

    fun inCircle(lat: Double, lon: Double): Db.BlockedRow? {
        for (p in places) {
            if (p.radiusM <= 0 || (p.lat == 0.0 && p.lon == 0.0)) continue
            if (distM(lat, lon, p.lat, p.lon) <= p.radiusM) return p
        }
        return null
    }

    fun distM(la1: Double, lo1: Double, la2: Double, lo2: Double): Double {
        val r = 6371000.0
        val dLa = Math.toRadians(la2 - la1)
        val dLo = Math.toRadians(lo2 - lo1)
        val a = Math.sin(dLa / 2) * Math.sin(dLa / 2) +
            Math.cos(Math.toRadians(la1)) * Math.cos(Math.toRadians(la2)) * Math.sin(dLo / 2) * Math.sin(dLo / 2)
        return 2 * r * Math.asin(Math.sqrt(a))
    }

    /** Where you are now: the shift's GPS if it is fresh, otherwise the phone's last known place. Null if none. */
    fun here(ctx: Context): Pair<Double, Double>? {
        val now = System.currentTimeMillis()
        if (TrackingState.lastFixMs > 0 && now - TrackingState.lastFixMs < 120_000L &&
            (TrackingState.lastLat != 0.0 || TrackingState.lastLon != 0.0)
        ) return Pair(TrackingState.lastLat, TrackingState.lastLon)
        if (ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
        return try {
            val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            var best: Location? = null
            for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)) {
                val l = try { lm.getLastKnownLocation(p) } catch (e: Exception) { null } ?: continue
                if (now - l.time > 10 * 60_000L) continue
                if (best == null || l.time > best.time) best = l
            }
            best?.let { Pair(it.latitude, it.longitude) }
        } catch (e: Exception) {
            null
        }
    }

    /** Place-name pieces of the address on the order screen, for you to tick. The customer's name and numbers are left out. */
    fun pieces(addr: List<String>): List<String> {
        val lines = if (addr.size > 1) addr.drop(1) else addr
        val skip = setOf("india", "maharashtra", "pune", "pimpri-chinchwad", "pimpri chinchwad", "pcmc", "chinchwad")
        val out = LinkedHashSet<String>()
        for (l in lines) for (raw in l.replace("(", ",").replace(")", ",").split(',')) {
            val t = raw.replace("…", "").trim().trim('-', '.', ' ')
            if (t.length < 4 || t.length > 40) continue
            if (t.lowercase() in skip) continue
            if (Regex("^\\d+$").matches(t) || Regex("\\d{6}").containsMatchIn(t)) continue
            if (t.count { it.isDigit() } > 3) continue
            if (t.contains("ward", true) && t.any { it.isDigit() }) continue
            out.add(t)
        }
        return out.take(8)
    }
}
