package com.riderhelper.app

import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay

/**
 * Far-off places where you ride back with no return order. Each has place-name words (matched on the offer's
 * drop text) and a circle (checked while you ride to the customer). Everything stays on the phone.
 */
class BlockedPlacesActivity : AppCompatActivity() {
    private lateinit var list: LinearLayout
    private lateinit var db: Db
    private val radii = listOf(300, 1000, 2000, 3000, 5000)
    private fun radiusLabel(m: Int) = if (m >= 1000) "${m / 1000} km" else "$m m"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = Db(this)
        list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        list.setPadding(dp(16), dp(8), dp(16), dp(24))
        val page = LinearLayout(this)
        page.orientation = LinearLayout.VERTICAL
        page.setBackgroundColor(col(R.color.app_bg))
        page.addView(banner("Blocked places", "Far-off places with no return orders"))
        page.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(page)
        scrollHaptics()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun outlined(text: String, onClick: () -> Unit): MaterialButton {
        val b = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
        b.text = text
        b.setOnClickListener { onClick() }
        return b
    }

    private fun render() {
        list.removeAllViews()
        val places = db.blockedPlaces()
        Blocked.reload(db)

        val add = card()
        add.addView(tv("Add a place", 15f, R.color.text_primary, true))
        add.addView(tv("A red \"NO RETURN\" label shows on offers whose drop address has one of the words. While you ride to a customer inside a circle, the map chip warns you. Nothing is rejected for you.", 12f, R.color.text_secondary))
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        val a = outlined("I am here now") {
            val h = Blocked.here(this)
            if (h == null) Toast.makeText(this, "No GPS fix yet. Turn on location and try again.", Toast.LENGTH_LONG).show()
            else form(null, h.first, h.second)
        }
        val b = outlined("Pick on map") { pickOnMap() }
        row.addView(a, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        add.addView(row)
        list.addView(add)

        if (places.isEmpty()) {
            val c = card()
            c.addView(tv("No blocked places yet. You can also tap the red button on the map chip when you reach a customer.", 13f, R.color.text_secondary))
            list.addView(c)
        }
        for (p in places) {
            val c = card()
            c.addView(tv(p.name, 15f, R.color.text_primary, true))
            val words = if (p.words.isEmpty()) "no words" else "words: " + p.words.joinToString(", ")
            c.addView(tv(words + "  ·  circle " + radiusLabel(p.radiusM), 12f, R.color.text_secondary))
            c.setOnClickListener { form(p, p.lat, p.lon) }
            list.addView(c)
        }
    }

    private fun form(existing: Db.BlockedRow?, lat: Double, lon: Double) {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), dp(0))
        val name = EditText(this)
        name.hint = "Name, e.g. Chakan side"
        name.setText(existing?.name ?: "")
        val words = EditText(this)
        words.hint = "Words in the drop address, separated by commas"
        words.setText(existing?.words?.joinToString(", ") ?: "")
        val sp = Spinner(this)
        sp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, radii.map { radiusLabel(it) })
        sp.setSelection(radii.indexOf(existing?.radiusM ?: 2000).coerceAtLeast(0))
        box.addView(tv("Name", 12f, R.color.text_secondary))
        box.addView(name)
        box.addView(tv("Words (optional)", 12f, R.color.text_secondary))
        box.addView(words)
        box.addView(tv("Circle size around the saved spot", 12f, R.color.text_secondary))
        box.addView(sp)
        val b = MaterialAlertDialogBuilder(this)
            .setTitle(if (existing == null) "Block this place" else "Edit place")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val n = name.text.toString().trim().ifEmpty { "Blocked spot" }
                val w = words.text.toString().split(',').map { it.trim() }.filter { it.length >= 3 }
                val r = radii[sp.selectedItemPosition.coerceIn(0, radii.size - 1)]
                if (existing == null) db.addBlocked(n, w, lat, lon, r) else db.updateBlocked(existing.id, n, w, existing.lat, existing.lon, r)
                render()
            }
            .setNegativeButton("Cancel", null)
        if (existing != null) b.setNeutralButton("Delete") { _, _ ->
            MaterialAlertDialogBuilder(this).setTitle("Delete " + existing.name + "?")
                .setPositiveButton("Delete") { _, _ -> db.deleteBlocked(existing.id); render() }
                .setNegativeButton("Keep", null).show()
        }
        b.show()
    }

    /** A map you move under a fixed cross; the cross is the spot that gets blocked. */
    private fun pickOnMap() {
        RouteMapActivity.init(this)
        val cfg = AppSettings(this)
        val m = MapView(this)
        m.setTileSource(TileSourceFactory.MAPNIK)
        m.setMultiTouchControls(true)
        m.setUseDataConnection(cfg.mapTilesOn)
        m.setMinZoomLevel(5.0)
        m.setMaxZoomLevel(19.0)
        m.overlays.add(CopyrightOverlay(this))
        val h = Blocked.here(this)
        m.controller.setZoom(13.0)
        m.controller.setCenter(if (h != null) GeoPoint(h.first, h.second) else GeoPoint(18.65, 73.75))
        val frame = FrameLayout(this)
        frame.addView(m, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val cross = TextView(this)
        cross.text = "⊕"
        cross.textSize = 34f
        cross.setTextColor(0xFFC62828.toInt())
        frame.addView(cross, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        val holder = FrameLayout(this)
        holder.addView(frame, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.6).toInt()))
        val d = MaterialAlertDialogBuilder(this)
            .setTitle("Move the map, then tap Use this spot")
            .setView(holder)
            .setPositiveButton("Use this spot") { _, _ ->
                val c = m.mapCenter
                form(null, c.latitude, c.longitude)
            }
            .setNegativeButton("Cancel", null)
            .create()
        d.setOnDismissListener { try { m.onDetach() } catch (e: Exception) { } }
        d.show()
    }
}
