package com.riderhelper.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import java.util.concurrent.TimeUnit

/** Asks su once for its id and tells you on screen whether root was granted. It only runs "id", nothing else. */
object RootCheck {
    @Volatile var granted: Boolean? = null
    @Volatile private var lastToastMs = 0L
    private val main = Handler(Looper.getMainLooper())

    /** Blocking. True when su answers with uid=0. */
    fun probe(): Boolean {
        return try {
            val p = ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
            if (!p.waitFor(8, TimeUnit.SECONDS)) {
                p.destroy()
                false
            } else {
                p.inputStream.bufferedReader().readText().contains("uid=0")
            }
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Checks root in the background and shows "Obtained superuser rights" (or that it was not granted).
     * [minGapMs] stops the message repeating each time a screen opens; 0 means always show.
     */
    fun checkAndToast(ctx: Context, minGapMs: Long = 0L) {
        val app = ctx.applicationContext
        if (!AppSettings(app).rootToastOn) return
        val now = System.currentTimeMillis()
        if (minGapMs > 0 && now - lastToastMs < minGapMs) return
        lastToastMs = now
        Thread {
            val ok = probe()
            granted = ok
            main.post {
                Toast.makeText(app, if (ok) "Obtained superuser rights" else "Superuser rights not granted", Toast.LENGTH_SHORT).show()
            }
            Diag.log(if (ok) "Root: obtained superuser rights" else "Root: not granted")
        }.start()
    }
}
