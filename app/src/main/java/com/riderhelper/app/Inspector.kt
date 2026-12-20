package com.riderhelper.app

import android.content.Context
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Test mode: writes the structure of the Choice screen to a file so the layout can be studied
 * even where screenshots are blocked. By default letters become "a"/"A" and digits become "9",
 * so names, addresses and amounts are not recorded, only the shape of the text.
 */
object Inspector {

    fun mask(s: String?, on: Boolean): String {
        if (s == null) return ""
        if (!on) return s
        val sb = StringBuilder()
        for (c in s) {
            sb.append(
                when {
                    c.isUpperCase() -> 'A'
                    c.isLowerCase() -> 'a'
                    c.isDigit() -> '9'
                    else -> c
                }
            )
        }
        return sb.toString()
    }

    fun dump(ctx: Context, root: AccessibilityNodeInfo, label: String, maskOn: Boolean) {
        val file = File(ctx.filesDir, "inspector.txt")
        if (file.exists() && file.length() > 1_500_000) file.delete()
        val sb = StringBuilder()
        sb.append("## ").append(SimpleDateFormat("HH:mm:ss", Locale.US).format(Date()))
            .append(" screen=").append(label).append('\n')
        val count = IntArray(1)
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 45 || count[0] > 500) return
            count[0]++
            val r = Rect()
            n.getBoundsInScreen(r)
            sb.append(" ".repeat(depth.coerceAtMost(30)))
                .append(n.className?.toString()?.substringAfterLast('.') ?: "?")
                .append(" id=").append(n.viewIdResourceName ?: "-")
                .append(" t=\"").append(mask(n.text?.toString(), maskOn)).append('"')
                .append(" d=\"").append(mask(n.contentDescription?.toString(), maskOn)).append('"')
                .append(" [").append(r.left).append(',').append(r.top).append(',')
                .append(r.right).append(',').append(r.bottom).append(']')
                .append(if (n.isClickable) " click" else "")
                .append(if (n.isScrollable) " scroll" else "")
                .append(if (n.isVisibleToUser) "" else " hidden")
                .append('\n')
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        file.appendText(sb.toString())
    }
}
