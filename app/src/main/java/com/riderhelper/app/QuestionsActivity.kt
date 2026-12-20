package com.riderhelper.app

import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton

/** The things the app was not sure about. Answer them here, one tap each where possible. */
class QuestionsActivity : AppCompatActivity() {
    private lateinit var list: LinearLayout
    private var names: List<String> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        list.setPadding(dp(16), dp(8), dp(16), dp(24))
        val page = LinearLayout(this)
        page.orientation = LinearLayout.VERTICAL
        page.setBackgroundColor(col(R.color.app_bg))
        page.addView(banner("Questions", "Things the app was not sure about"))
        page.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(page)
        scrollHaptics()
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    private fun reload() {
        val app = applicationContext
        Thread {
            val qs = Ask.list(app)
            val nm = Db(app).recentRestaurants(5)
            runOnUiThread {
                names = nm
                draw(qs)
            }
        }.start()
    }

    private fun draw(qs: List<Ask.Q>) {
        list.removeAllViews()
        if (qs.isEmpty()) {
            val c = card()
            (c.layoutParams as LinearLayout.LayoutParams).topMargin = dp(12)
            c.addView(tv("Nothing to ask right now", 16f, R.color.text_primary, true))
            c.addView(tv("When the app cannot read an amount or a restaurant name, or sees a trip with no order, it will be listed here. It never asks while an order is open.", 13f, R.color.text_secondary))
            list.addView(c)
            return
        }
        for (q in qs) list.addView(cardFor(q))
    }

    private fun input(hint: String, number: Boolean, value: String): EditText {
        val e = EditText(this)
        e.hint = hint
        e.setText(value)
        e.setTextColor(col(R.color.text_primary))
        e.inputType = if (number) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL else InputType.TYPE_CLASS_TEXT
        return e
    }

    private fun btn(label: String, primary: Boolean, onClick: () -> Unit): MaterialButton {
        val b = MaterialButton(this, null, if (primary) com.google.android.material.R.attr.materialButtonStyle else com.google.android.material.R.attr.materialButtonOutlinedStyle)
        b.text = label
        b.setOnClickListener { onClick() }
        return b
    }

    private fun done(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        reload()
    }

    private fun cardFor(q: Ask.Q): LinearLayout {
        val c = card()
        (c.layoutParams as LinearLayout.LayoutParams).topMargin = dp(12)
        c.addView(tv(q.title, 17f, R.color.text_primary, true))
        val d = tv(q.detail, 13f, R.color.text_secondary)
        d.setPadding(0, dp(4), 0, dp(6))
        c.addView(d)
        val app = applicationContext
        when (q.kind) {
            Ask.Kind.AMOUNT -> {
                val amt = input("Amount in ₹", true, if (q.offerPayout > 0) q.offerPayout.toInt().toString() else "")
                c.addView(amt)
                c.addView(btn("Save amount", true) {
                    val v = amt.text.toString().trim().toDoubleOrNull()
                    if (v == null || v <= 0) Toast.makeText(this, "Type the amount first", Toast.LENGTH_SHORT).show()
                    else Thread { Ask.answerAmount(app, q.orderId, v); runOnUiThread { done("Saved") } }.start()
                })
                c.addView(btn("It was not paid", false) { Ask.skip(app, q.key); done("Okay") })
            }
            Ask.Kind.NAME -> {
                val nm = input("Restaurant name", false, "")
                for (n in names) {
                    c.addView(btn(n, false) {
                        Thread { Ask.answerName(app, q.orderId, n); runOnUiThread { done("Saved") } }.start()
                    })
                }
                c.addView(nm)
                c.addView(btn("Save typed name", true) {
                    val v = nm.text.toString()
                    if (v.trim().length < 2) Toast.makeText(this, "Type the name first", Toast.LENGTH_SHORT).show()
                    else Thread { Ask.answerName(app, q.orderId, v); runOnUiThread { done("Saved") } }.start()
                })
                c.addView(btn("Skip, do not ask again", false) { Ask.skip(app, q.key); done("Okay") })
            }
            Ask.Kind.TRIP -> {
                val amt = input("Amount earned in ₹", true, "")
                val nm = input("Restaurant name (optional)", false, "")
                c.addView(amt)
                for (n in names.take(3)) c.addView(btn(n, false) { nm.setText(n) })
                c.addView(nm)
                c.addView(btn("Yes, add this delivery", true) {
                    val v = amt.text.toString().trim().toDoubleOrNull() ?: 0.0
                    val name = nm.text.toString()
                    if (v <= 0) Toast.makeText(this, "Type what you earned first", Toast.LENGTH_SHORT).show()
                    else Thread { Ask.answerTrip(app, q, v, name); runOnUiThread { done("Added") } }.start()
                })
                c.addView(btn("No, not a delivery", false) { Ask.skip(app, q.key); done("Okay, will not ask again") })
            }
        }
        return c
    }
}
