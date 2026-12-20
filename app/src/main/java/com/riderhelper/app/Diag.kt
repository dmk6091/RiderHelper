package com.riderhelper.app

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the Choice service is doing right now, shown in the app log. */
object Diag {
    @Volatile var connectedMs = 0L
    @Volatile var eventsTotal = 0
    @Volatile var lastEventPkg = ""
    @Volatile var lastEventMs = 0L
    @Volatile var choiceEvents = 0
    @Volatile var lastPassMs = 0L
    @Volatile var lastRootPkg = ""
    @Volatile var lastNodes = 0
    @Volatile var lastScreen = ""
    @Volatile var lastOffers = 0
    @Volatile var polls = 0
    @Volatile var lastNote = ""
    @Volatile var probe = ""
    val pkgCounts = java.util.concurrent.ConcurrentHashMap<String, Int>()

    private val lines = ArrayDeque<String>()
    @Volatile var ctx: android.content.Context? = null
    private val fmt24 = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val fmt12 = SimpleDateFormat("h:mm:ss a", Locale.getDefault())

    /** Adds one timestamped line; keeps the newest 400. */
    @Synchronized
    fun log(msg: String) {
        val c = ctx
        val f = if (c != null && !Clock.is24(c)) fmt12 else fmt24
        lines.addLast(f.format(Date()) + "  " + msg)
        while (lines.size > 400) lines.removeFirst()
    }

    /** Newest first. */
    @Synchronized
    fun logText(): String = if (lines.isEmpty()) "Nothing logged yet." else lines.reversed().joinToString("\n")

    @Synchronized
    fun clearLog() = lines.clear()

    /** One line for the Settings screen. */
    fun summary(running: Boolean, choicePkg: String?): String {
        val now = System.currentTimeMillis()
        if (!running) return "Service is OFF. Switch it on in Accessibility."
        if (choicePkg == null) return "Service is on, but no Choice app is chosen."
        val ageMs = if (lastPassMs == 0L) -1L else now - lastPassMs
        return if (lastPassMs != 0L && ageMs < 15_000L && lastNodes > 0)
            "Service is on and reading Choice (screen: ${lastScreen.ifEmpty { "-" }})."
        else "Service is on. Not reading Choice right now (open Choice during a shift)."
    }

    fun snapshot(running: Boolean, choicePkg: String?): String {
        val now = System.currentTimeMillis()
        fun ago(t: Long) = if (t == 0L) "never" else "${(now - t) / 1000}s ago"
        val sb = StringBuilder()
        sb.append("Service running: ").append(if (running) "yes" else "NO").append('\n')
        sb.append("Choice app: ").append(choicePkg ?: "NOT CHOSEN").append('\n')
        sb.append("Events from any app: $eventsTotal, last ${ago(lastEventMs)} ($lastEventPkg)\n")
        sb.append("Events from Choice: $choiceEvents\n")
        sb.append("Reading attempts: $polls\n")
        sb.append("Last reading: ${ago(lastPassMs)}, window: $lastRootPkg\n")
        sb.append("Text items read: $lastNodes, screen: ${lastScreen.ifEmpty { "-" }}, offers found: $lastOffers")
        sb.append("\nPackages sending events:")
        for (e in pkgCounts.entries.sortedByDescending { it.value }.take(8)) sb.append("\n  ").append(e.key).append(": ").append(e.value)
        if (probe.isNotEmpty()) sb.append("\n").append(probe)
        if (lastNote.isNotEmpty()) sb.append("\nNote: ").append(lastNote)
        return sb.toString()
    }
}
