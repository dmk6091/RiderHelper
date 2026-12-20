package com.riderhelper.app

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.view.Display
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import java.util.concurrent.Executors

/**
 * Test only: takes a screenshot through the accessibility service, reads the text on it with the
 * offline recogniser and writes every line with its position to files/ocr_test.txt.
 * Started by creating files/ocr_probe_request. Nothing leaves the phone.
 */
object OcrProbe {
    private val ex = Executors.newSingleThreadExecutor()

    fun check(svc: AccessibilityService) {
        val req = File(svc.filesDir, "ocr_probe_request")
        if (!req.exists()) return
        req.delete()
        val out = File(svc.filesDir, "ocr_test.txt")
        if (Build.VERSION.SDK_INT < 30) { out.writeText("needs Android 11 or newer"); return }
        val t0 = System.currentTimeMillis()
        svc.takeScreenshot(Display.DEFAULT_DISPLAY, ex, object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(r: AccessibilityService.ScreenshotResult) {
                try {
                    val t1 = System.currentTimeMillis()
                    val hw = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)!!
                    val bmp = hw.copy(Bitmap.Config.ARGB_8888, false)
                    r.hardwareBuffer.close()
                    val rec = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                    val text = Tasks.await(rec.process(InputImage.fromBitmap(bmp, 0)))
                    val t2 = System.currentTimeMillis()
                    val sb = StringBuilder()
                    sb.append("screenshot ").append(bmp.width).append('x').append(bmp.height)
                        .append(" in ").append(t1 - t0).append(" ms, text read in ").append(t2 - t1).append(" ms\n")
                    for (b in text.textBlocks) for (l in b.lines) {
                        val bb = l.boundingBox
                        sb.append('[').append(bb?.left).append(',').append(bb?.top).append(',')
                            .append(bb?.right).append(',').append(bb?.bottom).append("] ").append(l.text).append('\n')
                    }
                    out.writeText(sb.toString())
                } catch (e: Throwable) {
                    out.writeText("failed: " + e.javaClass.name + " " + e.message)
                }
            }
            override fun onFailure(code: Int) { out.writeText("screenshot failed, code $code") }
        })
    }
}
