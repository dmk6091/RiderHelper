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
                            if (Regex("^\\W{0,2}\\d{2,4}$").matches(t)) t = "₹" + t.filter { it.isDigit() }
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
