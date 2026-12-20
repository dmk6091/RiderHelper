package com.riderhelper.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import java.util.Locale

/**
 * Finishing an order by hand when Choice never showed its delivered screen.
 * The rider says yes or no; the app fills in the time from what it saw and the money from the offer.
 */
object OrderFix {
    const val ACT_YES = "com.riderhelper.app.ORDER_YES"
    const val ACT_NO = "com.riderhelper.app.ORDER_NO"
    private const val CH = "confirm_delivery"
    private const val ID_BASE = 7000

    private fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(NotificationChannel(CH, "Confirm delivery", NotificationManager.IMPORTANCE_HIGH))
        }
    }

    private fun notifId(orderId: Long) = ID_BASE + (orderId % 1000).toInt()

    /** Posts "Did you deliver ...?" with Yes, No, and a tap that opens the edit screen. */
    fun ask(ctx: Context, orderId: Long) {
        val o = Db(ctx).getOrder(orderId) ?: return
        if (o.closed) return
        ensureChannel(ctx)
        val name = if (ScreenReader.looksLikeName(o.restaurant)) o.restaurant else "your last order"
        val at = if (o.reachedCustMs > 0) Clock.time(ctx, o.reachedCustMs) else Clock.time(ctx, o.acceptMs)
        val amount = o.offerPayout.toInt()
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val yes = PendingIntent.getBroadcast(
            ctx, notifId(orderId) * 3 + 1,
            Intent(ctx, ConfirmReceiver::class.java).setAction(ACT_YES).putExtra("order_id", orderId), flags
        )
        val no = PendingIntent.getBroadcast(
            ctx, notifId(orderId) * 3 + 2,
            Intent(ctx, ConfirmReceiver::class.java).setAction(ACT_NO).putExtra("order_id", orderId), flags
        )
        val edit = PendingIntent.getActivity(
            ctx, notifId(orderId) * 3,
            Intent(ctx, ConfirmDeliveryActivity::class.java).putExtra("order_id", orderId), flags
        )
        val text = "You reached the customer at $at. Offer was ₹$amount. Yes saves it as delivered."
        val n = NotificationCompat.Builder(ctx, CH)
            .setContentTitle("Did you deliver $name?")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(edit)
            .addAction(0, "Yes ₹$amount", yes)
            .addAction(0, "No", no)
            .build()
        try {
            (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(notifId(orderId), n)
        } catch (e: Exception) {
        }
    }

    /** Saves the order as delivered. Time and distance come from what the app logged. */
    fun confirm(ctx: Context, orderId: Long, payout: Double): Boolean {
        val db = Db(ctx)
        val o = db.getOrder(orderId) ?: return false
        if (o.closed) return false
        val end = maxOf(o.lastSeenMs, o.reachedCustMs, o.pickupDoneMs, o.acceptMs)
        val waitCust = if (o.reachedCustMs > 0 && end > o.reachedCustMs) ((end - o.reachedCustMs) / 1000).toInt() else 0
        var distM = db.trackedDistM(o.shiftId, o.acceptMs, end)
        if (distM < 100.0) distM = (o.offerPickupKm + o.offerDropKm) * 1000.0
        val cv = ContentValues()
        cv.put("delivered_ms", end)
        cv.put("payout", payout)
        cv.put("wait_cust_s", waitCust)
        cv.put("dist_m", distM)
        cv.put("closed", 1)
        db.updateOrder(orderId, cv)
        if (payout > 0) {
            db.addEarning(end, payout)
            try {
                Summary.checkGoal(ctx.applicationContext)
            } catch (e: Exception) {
            }
        }
        Diag.log(
            String.format(Locale.US, "Order confirmed by hand: %s, ₹%.0f, %.1f km", o.restaurant, payout, distM / 1000.0)
        )
        cancelNotification(ctx, orderId)
        return true
    }

    /** Marks the order as not delivered (cancelled or reassigned). No money is counted. */
    fun cancel(ctx: Context, orderId: Long) {
        val db = Db(ctx)
        val o = db.getOrder(orderId) ?: return
        if (o.closed) return
        val cv = ContentValues()
        cv.put("payout", 0.0)
        cv.put("delivered_ms", 0L)
        cv.put("closed", 1)
        db.updateOrder(orderId, cv)
        Diag.log("Order marked not delivered: ${o.restaurant}")
        cancelNotification(ctx, orderId)
    }

    private fun cancelNotification(ctx: Context, orderId: Long) {
        try {
            (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(notifId(orderId))
        } catch (e: Exception) {
        }
    }
}

class ConfirmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getLongExtra("order_id", -1L)
        if (id < 0) return
        val db = Db(ctx)
        when (intent.action) {
            OrderFix.ACT_YES -> {
                val o = db.getOrder(id) ?: return
                OrderFix.confirm(ctx, id, o.offerPayout)
            }
            OrderFix.ACT_NO -> OrderFix.cancel(ctx, id)
        }
    }
}
