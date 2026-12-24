package com.riderhelper.app

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Calendar

enum class Screen { IDLE, OFFERS, TO_PICKUP, AT_PICKUP, TO_CUSTOMER, AT_CUSTOMER, DELIVERED, UNKNOWN }

data class TextNode(val text: String, val l: Int, val t: Int, val r: Int, val b: Int, val id: String = "")

data class Offer(
    val payout: Int,
    val pickupKm: Double,
    val dropKm: Double,
    val restaurant: String,
    val payoutTop: Int,
    val dropAddr: String = ""
) {
    val totalKm: Double get() = pickupKm + dropKm
    val perKm: Double get() = if (totalKm > 0.0) payout / totalKm else 0.0
}

/** Reads the visible text of a Choice screen and works out which screen it is. */
object ScreenReader {

    private val KM = Regex("(\\d+(?:\\.\\d+)?)\\s*km", RegexOption.IGNORE_CASE)
    private val RUPEE = Regex("₹\\s*(\\d{1,4})(?!\\d)")
    private val HEADER = Regex("^(\\d+)\\s+orders?$", RegexOption.IGNORE_CASE)
    private val ORDER_NO = Regex("^#?[0-9][0-9\\s]*$")

    private fun isBtn(text: String, word: String): Boolean {
        val t = text.trim().lowercase()
        return t == word || (t.startsWith(word) && t.length <= 16)
    }

    /**
     * Collects every piece of text that sits on the screen. It looks at the whole tree, whatever
     * the app says about visibility, and keeps what falls inside the screen.
     */
    fun collect(root: AccessibilityNodeInfo, screenW: Int, screenH: Int): List<TextNode> {
        val out = ArrayList<TextNode>()
        var visited = 0
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 60 || visited > 2500 || out.size > 800) return
            visited++
            val t = (n.text ?: n.contentDescription)?.toString()?.trim()
            if (!t.isNullOrEmpty()) {
                val r = Rect()
                n.getBoundsInScreen(r)
                val onScreen = r.width() > 0 && r.height() > 0 &&
                    r.right > 0 && r.bottom > 0 && r.left < screenW && r.top < screenH
                if (onScreen) out.add(TextNode(t, r.left, r.top, r.right, r.bottom, n.viewIdResourceName?.substringAfter("/") ?: ""))
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        return out.sortedWith(compareBy({ it.t }, { it.l }))
    }

    fun classify(nodes: List<TextNode>): Screen {
        val all = nodes.joinToString("\n") { it.text.lowercase() }
        return when {
            "order delivered" in all -> Screen.DELIVERED
            "delivery complete" in all || "verify order" in all -> Screen.AT_CUSTOMER
            "reached customer location" in all -> Screen.TO_CUSTOMER
            "pickup complete" in all -> Screen.AT_PICKUP
            "reached pickup location" in all -> Screen.TO_PICKUP
            "searching for orders" in all || "searching orders for you" in all -> Screen.IDLE
            nodes.any { isBtn(it.text, "accept") } && nodes.any { isBtn(it.text, "reject") } -> Screen.OFFERS
            else -> Screen.UNKNOWN
        }
    }

    fun find(nodes: List<TextNode>, text: String): TextNode? =
        nodes.firstOrNull { it.text.trim().equals(text, true) }

    /** One entry per offer card that is currently on screen. */
    fun parseOffers(nodes: List<TextNode>, screenW: Int): List<Offer> {
        val accepts = nodes.filter { isBtn(it.text, "accept") }.sortedBy { it.t }
        val out = ArrayList<Offer>()
        var prevBottom = 0
        for (a in accepts) {
            // the card is everything between the previous Accept button and this one,
            // skipping the narrow rail of payouts on the left
            val region = nodes.filter { it.t >= prevBottom && it.b <= a.t + 8 && it.l >= screenW * 0.14 }
            val pay = region.firstOrNull { RUPEE.containsMatchIn(it.text) }
            val missed = region.any { it.text.contains("missed", true) || it.text.contains("expired", true) }
            if (pay != null && !missed) {
                val joined = region.joinToString(" ") { it.text }
                // Choice always writes distances with one decimal ("2.2 km"). A whole number of 10 or more
                // ("22 km") is the decimal point lost when the screenshot is read, so put it back.
                val kms = KM.findAll(joined).mapNotNull {
                    val t = it.groupValues[1]
                    val v = t.toDoubleOrNull() ?: return@mapNotNull null
                    if (!t.contains('.') && v >= 10) v / 10.0 else v
                }.toList()
                val pm = RUPEE.find(joined)
                if (kms.size >= 2 && pm != null) {
                    val payout = pm.groupValues[1].toInt()
                    if (payout > 600) { prevBottom = a.b; continue }
                    // more than about 100 rupees a km is never real: a misread distance
                    if (kms[0] + kms[1] > 0 && payout / (kms[0] + kms[1]) > 100) { prevBottom = a.b; continue }
                    val after = joined.substring(pm.range.last + 1)
                    val idx = Regex("\\(?\\s*\\d+(?:\\.\\d+)?\\s*km", RegexOption.IGNORE_CASE)
                        .find(after)?.range?.first ?: 0
                    val name = after.substring(0, idx).trim().trim('(').trim()
                    val addr = region.map { it.text.trim() }
                        .filter { s -> !RUPEE.containsMatchIn(s) && !KM.containsMatchIn(s) && s.length > 3 &&
                            !isBtn(s, "accept") && !isBtn(s, "reject") && (name.isBlank() || !name.contains(s, true)) }
                        .joinToString(" ")
                    // the drop text: what is under the customer's line (the second distance), not the restaurant's address
                    val kmNodes = region.filter { KM.containsMatchIn(it.text) }.sortedBy { it.t }
                    val dropOnly = if (kmNodes.size >= 2) {
                        val k2 = kmNodes[1]
                        region.filter { it.t >= k2.b - 6 && !RUPEE.containsMatchIn(it.text) && !KM.containsMatchIn(it.text) &&
                            it.text.trim().length > 3 && !isBtn(it.text.trim(), "accept") && !isBtn(it.text.trim(), "reject") }
                            .sortedBy { it.t }.joinToString(" ") { it.text.trim() }
                    } else ""
                    out.add(Offer(payout, kms[0], kms[1], name, pay.t, if (dropOnly.isNotBlank()) dropOnly else addr))
                }
            }
            prevBottom = a.b
        }
        return out
    }

    /** The "6 orders" heading: how many offers the list holds, and where it sits. */
    fun header(nodes: List<TextNode>): Pair<Int, TextNode>? {
        for (n in nodes) {
            val m = HEADER.find(n.text.trim()) ?: continue
            return Pair(m.groupValues[1].toInt(), n)
        }
        return null
    }

    /** Skips button labels and internal ids (like "navigate_to_location_cta") that follow "Pickup from". */
    fun looksLikeName(t: String): Boolean {
        if (t.length < 3) return false
        if (!t.contains(' ') && (t.contains('_') || t == t.lowercase() && t.any { it.isDigit() || it == '_' })) return false
        val l = t.lowercase()
        if (l == "maps" || l.startsWith("call ") || l.startsWith("chat") || l.startsWith("reach by") ||
            l.startsWith("order will") || l.startsWith("wait time") || l.startsWith("navigate")) return false
        return t.any { it.isLetter() }
    }

    fun pickupRestaurant(nodes: List<TextNode>): String {
        val i = nodes.indexOfFirst { it.text.trim().startsWith("Pickup from", true) }
        if (i < 0) return ""
        for (k in i + 1 until nodes.size) {
            val t = nodes[k].text.trim()
            if (t.isEmpty() || ORDER_NO.matches(t)) continue
            if (!looksLikeName(t)) continue
            return t
        }
        return ""
    }

    private val JUNK_ID = Regex("divider|icon|image|img|badge|verified|separator|arrow|tag", RegexOption.IGNORE_CASE)

    /**
     * Choice puts the names of its own icons and dividers ("dashed_divider", "verified_address_icon")
     * and the "Correct address" tag among the address nodes. Those are not part of the address.
     * Returns the line without such pieces, or null when nothing real is left.
     */
    private fun cleanAddrLine(raw: String): String? {
        val kept = raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() && !it.contains('_') }.joinToString(" ").trim()
        if (kept.length < 2) return null
        val l = kept.lowercase()
        if (l == "correct address" || l == "verified address" || l == "address verified" || l == "new address") return null
        if (l.startsWith("correct address ") && kept.length <= 24) return null
        return kept
    }

    /**
     * Customer address lines, read live for the corner chip only. Never stored or logged.
     * Returns up to three short lines: the house/flat part first.
     */
    fun customerAddress(nodes: List<TextNode>, full: Boolean = false): List<String> {
        val a = nodes.firstOrNull { it.id == "delivery_details_address_string" }?.text?.trim().orEmpty()
        val rest = nodes.firstOrNull { it.id == "delivery_details_rest_of_address" }?.text.orEmpty()
            .split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        val out = ArrayList<String>()
        if (a.isNotEmpty()) out.add(a)
        if (rest.isNotEmpty()) out.add(rest[0])
        if (rest.size > 1) out.add(rest[1].substringBefore(','))
        if (out.isEmpty()) out.addAll(addressBelowOrderNo(nodes))
        return out.mapNotNull { cleanAddrLine(it) }
            .map { if (!full && it.length > 34) it.take(33) + "…" else it }.distinct().take(3)
    }

    /**
     * The "on the way to the customer" screen has no ids on its address. Read it by position
     * instead: it is the text under "Deliver to", the name and the order number, up to the
     * Call/Chat buttons. The name is skipped, never kept.
     */
    private fun addressBelowOrderNo(nodes: List<TextNode>): List<String> {
        val h = nodes.indexOfFirst { it.text.trim().equals("Deliver to", true) }
        if (h < 0) return emptyList()
        var k = h + 1
        // customer name, then the order number (it can come in one or two pieces)
        while (k < nodes.size && !ORDER_NO.matches(nodes[k].text.trim())) {
            if (k - h > 3) return emptyList()
            k++
        }
        while (k < nodes.size && ORDER_NO.matches(nodes[k].text.trim())) k++
        val lines = ArrayList<String>()
        while (k < nodes.size && lines.size < 6) {
            val t = nodes[k].text.trim()
            val l = t.lowercase()
            if (nodes[k].id.isNotEmpty() && JUNK_ID.containsMatchIn(nodes[k].id) && !nodes[k].id.contains("address", true)) {
                k++
                continue
            }
            if (l == "call" || l == "chat" || l == "maps" || l.startsWith("reached customer") ||
                l.contains("km this order") || l.startsWith("restaurant wait") || l.startsWith("delivery details") ||
                l.startsWith("item details") || l.startsWith("at customer")
            ) break
            t.split('\n').mapNotNull { cleanAddrLine(it) }.forEach { lines.add(it) }
            k++
        }
        if (lines.size <= 2) return lines
        // flat/house first, the building name last, the long street line in between
        return listOf(lines.first(), lines.subList(1, lines.size - 1).joinToString(" "), lines.last())
    }

    private fun allText(nodes: List<TextNode>) = nodes.joinToString(" ") { it.text }

    /** Choice's own restaurant wait timer, in seconds. */
    fun waitSeconds(nodes: List<TextNode>): Int? {
        val m = Regex("wait time\\s*(\\d{1,2}):(\\d{2})(?::(\\d{2}))?", RegexOption.IGNORE_CASE)
            .find(allText(nodes)) ?: return null
        val a = m.groupValues[1].toInt()
        val b = m.groupValues[2].toInt()
        val c = m.groupValues[3]
        return if (c.isNotEmpty()) a * 3600 + b * 60 + c.toInt() else a * 60 + b
    }

    /** "Order will be ready by 12:50 PM" as a time today. */
    fun readyByMs(nodes: List<TextNode>): Long? {
        val m = Regex("ready by\\s*(\\d{1,2}):(\\d{2})\\s*([AP]M)", RegexOption.IGNORE_CASE)
            .find(allText(nodes)) ?: return null
        var h = m.groupValues[1].toInt() % 12
        if (m.groupValues[3].uppercase() == "PM") h += 12
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, h)
        c.set(Calendar.MINUTE, m.groupValues[2].toInt())
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    fun deliveredPayout(nodes: List<TextNode>): Double? {
        val all = allText(nodes)
        val i = all.indexOf("Total earnings", ignoreCase = true)
        if (i < 0) return null
        return Regex("₹\\s*(\\d+(?:\\.\\d+)?)").find(all.substring(i))
            ?.groupValues?.get(1)?.toDoubleOrNull()
    }
}
