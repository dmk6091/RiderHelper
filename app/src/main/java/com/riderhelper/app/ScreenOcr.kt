package com.riderhelper.app

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.view.Display
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors

/**
 * Reads the screen as a picture when Choice hides its text from accessibility.
 * A screenshot is taken through the accessibility service and read with the offline recogniser,
 * on the phone only. The result is the same list of text boxes the normal reader gives.
 */
object ScreenOcr {
    private val ex = Executors.newSingleThreadExecutor()
    private val rec by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    @Volatile var busy = false
    @Volatile var lastMs = 0L
    @Volatile var lastShotMs = 0L

    private val history = ArrayList<List<TextNode>>()

    /**
     * Text recognition misreads a letter or digit now and then, differently each time. Each line takes the
     * wording most of the last three readings agree on, and a line that shows up in only one reading is
     * left out. A screen that changes completely resets this, so a new offer is not held back.
     */
    @Synchronized
    fun smooth(now: List<TextNode>): List<TextNode> {
        fun near(a: TextNode, b: TextNode) = Math.abs(a.t - b.t) < 18 && Math.abs(a.l - b.l) < 60
        if (history.isNotEmpty()) {
            val prev = history.last()
            val matched = now.count { n -> prev.any { near(it, n) } }
            if (now.isEmpty() || matched * 2 < now.size) history.clear()
        }
        history.add(now)
        while (history.size > 3) history.removeAt(0)
        if (history.size < 2) return now
        val out = ArrayList<TextNode>()
        for (n in now) {
            val seen = history.mapNotNull { f -> f.firstOrNull { near(it, n) } }
            if (seen.size < 2) continue
            val best = seen.groupBy { it.text.trim().lowercase() }.maxByOrNull { it.value.size }!!
            // on a tie keep the newest reading
            val pick = if (best.value.size == 1) n else best.value.last()
            out.add(TextNode(pick.text, n.l, n.t, n.r, n.b))
        }
        return out
    }

    /** Calls back on a worker thread with the text boxes, or null if the screenshot failed. */
    fun read(svc: AccessibilityService, cropTop: Int, done: (List<TextNode>?) -> Unit) {
        if (Build.VERSION.SDK_INT < 30 || busy) return
        busy = true
        val t0 = System.currentTimeMillis()
        try {
            svc.takeScreenshot(Display.DEFAULT_DISPLAY, ex, object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(r: AccessibilityService.ScreenshotResult) {
                    try {
                        val hw = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)!!
                        val full = hw.copy(Bitmap.Config.ARGB_8888, false)
                        r.hardwareBuffer.close()
                        val top = cropTop.coerceIn(0, full.height / 2)
                        val bmp = Bitmap.createBitmap(full, 0, top, full.width, full.height - top)
                        lastShotMs = System.currentTimeMillis() - t0
                        val text = Tasks.await(rec.process(InputImage.fromBitmap(bmp, 0)))
                        val out = ArrayList<TextNode>()
                        for (b in text.textBlocks) for (l in b.lines) {
                            val bb = l.boundingBox ?: continue
                            var t = l.text.trim()
                            // the rupee sign is often dropped: a line that is only 2 to 4 digits is a money amount
                            val money = Regex("^\\W{0,2}(\\d{2,4})$").matchEntire(t)
                            if (money != null) {
                                var d = money.groupValues[1]
                                // the rupee sign is often read as a leading 7: 758 is really 58
                                if (d.length == 3 && d[0] == '7' && d.substring(1).toInt() >= 20) d = d.substring(1)
                                t = "₹" + d
                            }
                            if (t.isNotEmpty()) out.add(TextNode(t, bb.left, bb.top + top, bb.right, bb.bottom + top))
                        }
                        lastMs = System.currentTimeMillis() - t0
                        busy = false
                        done(out.sortedWith(compareBy({ it.t }, { it.l })))
                    } catch (e: Throwable) {
                        busy = false
                        done(null)
                    }
                }

                override fun onFailure(code: Int) {
                    busy = false
                    done(null)
                }
            })
        } catch (e: Throwable) {
            busy = false
            done(null)
        }
    }
}
