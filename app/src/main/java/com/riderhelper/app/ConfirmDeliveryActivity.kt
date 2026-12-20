package com.riderhelper.app

import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.util.Locale

/** "Did you deliver this order?" Fixes an order that Choice never showed as delivered. */
class ConfirmDeliveryActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getLongExtra("order_id", -1L)
        val o = Db(this).getOrder(id)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(16), dp(8), dp(16), dp(24))

        if (o == null || o.closed) {
            root.addView(tv(if (o == null) "Order not found" else "This order is already finished", 16f, R.color.text_primary, true))
        } else {
            val name = if (ScreenReader.looksLikeName(o.restaurant)) o.restaurant else "(name not read)"
            val c = card()
            (c.layoutParams as LinearLayout.LayoutParams).topMargin = dp(12)
            c.addView(tv("Did you deliver this order?", 18f, R.color.text_primary, true))
            val at = if (o.reachedCustMs > 0) "reached the customer " + Clock.time(this, o.reachedCustMs) else "accepted " + Clock.time(this, o.acceptMs)
            val km = o.offerPickupKm + o.offerDropKm
            val sub = tv(
                name + "\n" + at + (if (km > 0) String.format(Locale.US, "  |  offer %.1f km", km) else ""),
                14f, R.color.text_secondary
            )
            sub.setPadding(0, dp(6), 0, dp(6))
            c.addView(sub)
            c.addView(tv("Amount earned (₹)", 12f, R.color.text_secondary))
            val amount = EditText(this)
            amount.setText(if (o.offerPayout > 0) o.offerPayout.toInt().toString() else "")
            amount.setTextColor(col(R.color.text_primary))
            amount.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            c.addView(amount)
            c.addView(
                tv(
                    "Prefilled with the offer. Change it if Choice paid a different amount. " +
                        "The time and distance are filled in from what the app saw.",
                    12f, R.color.text_secondary
                )
            )
            root.addView(c)

            root.addView(button("Yes, delivered", true) {
                val v = amount.text.toString().trim().toDoubleOrNull() ?: 0.0
                if (OrderFix.confirm(this, id, v)) Toast.makeText(this, "Saved as delivered", Toast.LENGTH_SHORT).show()
                finish()
            })
            root.addView(button("No, not delivered", false) {
                OrderFix.cancel(this, id)
                Toast.makeText(this, "Marked as not delivered", Toast.LENGTH_SHORT).show()
                finish()
            })
            root.addView(button("Ask me later", false) { finish() })
        }

        val page = LinearLayout(this)
        page.orientation = LinearLayout.VERTICAL
        page.addView(banner("Confirm delivery", "Fix an order Choice did not close"))
        page.addView(ScrollView(this).apply { addView(root) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        page.setBackgroundColor(col(R.color.app_bg))
        setContentView(page)
    }

    private fun button(label: String, primary: Boolean, onClick: () -> Unit): TextView {
        val t = TextView(this)
        t.text = label
        t.textSize = 15f
        t.gravity = Gravity.CENTER
        t.setTypeface(t.typeface, android.graphics.Typeface.BOLD)
        val g = GradientDrawable()
        g.cornerRadius = dp(16).toFloat()
        if (primary) {
            g.setColor(col(R.color.accent))
            t.setTextColor(col(R.color.accent_on))
        } else {
            g.setColor(col(R.color.card_bg))
            g.setStroke(dp(1), col(R.color.card_stroke))
            t.setTextColor(col(R.color.text_primary))
        }
        t.background = g
        t.setOnClickListener { onClick() }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52))
        lp.topMargin = dp(10)
        t.layoutParams = lp
        return t
    }
}
