package com.riderhelper.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton

/** App log: live status on top, then what the service saw, newest first. */
class LogActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cfg = AppSettings(this)
        Diag.ctx = applicationContext

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(16), dp(12), dp(16), dp(16))

        val statusCard = card()
        (statusCard.layoutParams as LinearLayout.LayoutParams).topMargin = dp(12)
        statusCard.addView(tv("Status", 14f, R.color.accent_text, true))
        val status = tv("", 12f, R.color.text_primary)
        status.typeface = Typeface.MONOSPACE
        statusCard.addView(status)
        root.addView(statusCard)

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(0, dp(12), 0, dp(4))
        fun btn(text: String, onClick: () -> Unit): MaterialButton {
            val b = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
            b.text = text
            b.setOnClickListener { onClick() }
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            lp.marginEnd = dp(6)
            b.layoutParams = lp
            return b
        }
        fun everything(): String =
            Diag.snapshot(ChoiceService.instance != null, cfg.choicePkg) + "\n\n--- log (newest first) ---\n" + Diag.logText()
        row.addView(btn("Copy") {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Rider Helper log", everything()))
            Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
        })
        row.addView(btn("Share") {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, everything())
            startActivity(Intent.createChooser(send, "Share log"))
        })
        row.addView(btn("Clear") {
            Diag.clearLog()
            Toast.makeText(this, "Cleared", Toast.LENGTH_SHORT).show()
        })
        root.addView(row)

        val logCard = card()
        logCard.addView(tv("What the service saw", 14f, R.color.accent_text, true))
        val logView = tv("", 12f, R.color.text_primary)
        logView.typeface = Typeface.MONOSPACE
        logView.setTextIsSelectable(true)
        logCard.addView(logView)
        val scroll = ScrollView(this)
        scroll.addView(logCard)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        fun refresh() {
            status.text = Diag.snapshot(ChoiceService.instance != null, cfg.choicePkg)
            logView.text = Diag.logText()
        }
        refresh()
        logView.postDelayed(object : Runnable {
            override fun run() {
                refresh()
                if (logView.isAttachedToWindow) logView.postDelayed(this, 1500L)
            }
        }, 1500L)

        val page = LinearLayout(this)
        page.orientation = LinearLayout.VERTICAL
        page.addView(banner("App log", "What the service sees"))
        page.addView(root, LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(page)
        scrollHaptics()
    }
}
