package com.riderhelper.app

import android.content.Context
import android.text.format.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Times shown the way the phone is set: 12 hour (6:42 pm) or 24 hour (18:42). */
object Clock {
    fun is24(ctx: Context): Boolean = DateFormat.is24HourFormat(ctx)

    /** A date/time format with [prefix] (for example "dd MMM, ") followed by the time. */
    fun fmt(ctx: Context, prefix: String = ""): SimpleDateFormat =
        SimpleDateFormat(prefix + (if (is24(ctx)) "HH:mm" else "h:mm a"), Locale.getDefault())

    fun time(ctx: Context, ms: Long): String = fmt(ctx).format(Date(ms))
}
