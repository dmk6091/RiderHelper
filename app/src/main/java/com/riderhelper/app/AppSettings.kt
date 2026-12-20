package com.riderhelper.app

import android.content.Context
import java.util.Calendar

class AppSettings(ctx: Context) {
    private val p = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var mileageKmpl: Float
        get() = p.getFloat("mileage", 40f)
        set(v) = p.edit().putFloat("mileage", v).apply()

    var petrolPrice: Float
        get() = p.getFloat("price", 112f)
        set(v) = p.edit().putFloat("price", v).apply()

    var choicePkg: String?
        get() = p.getString("choice_pkg", null)
        set(v) = p.edit().putString("choice_pkg", v).apply()

    /** badge turns green at or above this many rupees per km */
    var greenKm: Float
        get() = p.getFloat("green_km", 11f)
        set(v) = p.edit().putFloat("green_km", v).apply()

    var yellowKm: Float
        get() = p.getFloat("yellow_km", 8f)
        set(v) = p.edit().putFloat("yellow_km", v).apply()

    var toastsOn: Boolean
        get() = p.getBoolean("toasts_on", true)
        set(v) = p.edit().putBoolean("toasts_on", v).apply()

    var badgesOn: Boolean
        get() = p.getBoolean("badges_on", true)
        set(v) = p.edit().putBoolean("badges_on", v).apply()

    var inspectorOn: Boolean
        get() = p.getBoolean("inspector_on", false)
        set(v) = p.edit().putBoolean("inspector_on", v).apply()

    /** turn the screen inspector on when a shift starts and off when it ends */
    var inspectorAuto: Boolean
        get() = p.getBoolean("inspector_auto", true)
        set(v) = p.edit().putBoolean("inspector_auto", v).apply()

    /** keep the screen on and very dim while waiting, bright when offers arrive */
    var dutyOn: Boolean
        get() = p.getBoolean("duty_on", false)
        set(v) = p.edit().putBoolean("duty_on", v).apply()

    /** how dark the dim layer is, in percent */
    var dimPercent: Int
        get() = p.getInt("dim_pct", 90)
        set(v) = p.edit().putInt("dim_pct", v).apply()

    var brightHoldSec: Int
        get() = p.getInt("bright_hold", 20)
        set(v) = p.edit().putInt("bright_hold", v).apply()

    var returnOn: Boolean
        get() = p.getBoolean("return_on", false)
        set(v) = p.edit().putBoolean("return_on", v).apply()

    var returnDelaySec: Int
        get() = p.getInt("return_delay", 45)
        set(v) = p.edit().putInt("return_delay", v).apply()

    var returnPausedUntil: Long
        get() = p.getLong("return_paused", 0L)
        set(v) = p.edit().putLong("return_paused", v).apply()

    var inspectorMask: Boolean
        get() = p.getBoolean("inspector_mask", true)
        set(v) = p.edit().putBoolean("inspector_mask", v).apply()

    var autoPrice: Boolean
        get() = p.getBoolean("auto_price", true)
        set(v) = p.edit().putBoolean("auto_price", v).apply()

    var priceUpdatedMs: Long
        get() = p.getLong("price_updated", 0L)
        set(v) = p.edit().putLong("price_updated", v).apply()

    var priceSourceCount: Int
        get() = p.getInt("price_sources", 0)
        set(v) = p.edit().putInt("price_sources", v).apply()

    var dailyGoal: Int
        get() = p.getInt("goal", 800)
        set(v) = p.edit().putInt("goal", v).apply()

    /** true = the goal counts earnings after fuel, false = gross earnings */
    var goalNet: Boolean
        get() = p.getBoolean("goal_net", true)
        set(v) = p.edit().putBoolean("goal_net", v).apply()

    var remindersOn: Boolean
        get() = p.getBoolean("reminders", true)
        set(v) = p.edit().putBoolean("reminders", v).apply()

    var breakIntervalMin: Int
        get() = p.getInt("break_interval", 120)
        set(v) = p.edit().putInt("break_interval", v).apply()

    /** a stop this long counts as a break */
    var breakMinMin: Int
        get() = p.getInt("break_min", 10)
        set(v) = p.edit().putInt("break_min", v).apply()

    var maxShiftHours: Int
        get() = p.getInt("max_shift_h", 8)
        set(v) = p.edit().putInt("max_shift_h", v).apply()

    /** comma separated area names, e.g. "Baner, Aundh": offers toward them get a Home tag */
    var homeKeywords: String
        get() = p.getString("home_kw", "") ?: ""
        set(v) = p.edit().putString("home_kw", v).apply()

    var mapsChipOn: Boolean
        get() = p.getBoolean("maps_chip_on", true)
        set(v) = p.edit().putBoolean("maps_chip_on", v).apply()

    /** save a small storefront photo from the pickup screen and show it in the map chip */
    var photoOn: Boolean
        get() = p.getBoolean("photo_on", true)
        set(v) = p.edit().putBoolean("photo_on", v).apply()

    /** map chip is its own window: drag it anywhere, tap the photo to enlarge it */
    var photoTapOn: Boolean
        get() = p.getBoolean("photo_tap_on", true)
        set(v) = p.edit().putBoolean("photo_tap_on", v).apply()

    var navChipMovable: Boolean
        get() = p.getBoolean("nav_chip_movable", true)
        set(v) = p.edit().putBoolean("nav_chip_movable", v).apply()

    var navChipX: Int
        get() = p.getInt("nav_chip_x", -1)
        set(v) = p.edit().putInt("nav_chip_x", v).apply()

    var navChipY: Int
        get() = p.getInt("nav_chip_y", -1)
        set(v) = p.edit().putInt("nav_chip_y", v).apply()

    var autoBackupOn: Boolean
        get() = p.getBoolean("auto_backup_on", true)
        set(v) = p.edit().putBoolean("auto_backup_on", v).apply()

    /** tree uri of the folder the rider picked for automatic backups; empty = the app's own folder */
    var autoBackupUri: String
        get() = p.getString("auto_backup_uri", "") ?: ""
        set(v) = p.edit().putString("auto_backup_uri", v).apply()

    var lastAutoBackupMs: Long
        get() = p.getLong("last_auto_backup_ms", 0L)
        set(v) = p.edit().putLong("last_auto_backup_ms", v).apply()

    var lastAutoBackupNote: String
        get() = p.getString("last_auto_backup_note", "") ?: ""
        set(v) = p.edit().putString("last_auto_backup_note", v).apply()

    /** small "OSM" button on the map chip that opens OsmAnd or Organic Maps with a search for the place */
    var osmButtonOn: Boolean
        get() = p.getBoolean("osm_button_on", true)
        set(v) = p.edit().putBoolean("osm_button_on", v).apply()

    /** route maps download their background tiles from OpenStreetMap; off shows only tiles already saved */
    var mapTilesOn: Boolean
        get() = p.getBoolean("map_tiles_on", true)
        set(v) = p.edit().putBoolean("map_tiles_on", v).apply()

    var mapsChipTop: Boolean
        get() = p.getBoolean("maps_chip_top", false)
        set(v) = p.edit().putBoolean("maps_chip_top", v).apply()

    var waitBadgeOn: Boolean
        get() = p.getBoolean("wait_badge_on", true)
        set(v) = p.edit().putBoolean("wait_badge_on", v).apply()

    /** read Choice from screenshots when it hides its text from accessibility (needs root) */
    var ocrOn: Boolean
        get() = p.getBoolean("ocr_on", true)
        set(v) = p.edit().putBoolean("ocr_on", v).apply()

    /** keep alarm/ring/notification volume at or below a cap while Bluetooth audio is connected */
    var volGuardOn: Boolean
        get() = p.getBoolean("vol_guard_on", true)
        set(v) = p.edit().putBoolean("vol_guard_on", v).apply()

    var volCapPct: Int
        get() = p.getInt("vol_cap_pct", 20)
        set(v) = p.edit().putInt("vol_cap_pct", v).apply()

    /** cover Choice's "Today's progress" card on its Home screen until Show is tapped */
    var coverProgressOn: Boolean
        get() = p.getBoolean("cover_progress_on", true)
        set(v) = p.edit().putBoolean("cover_progress_on", v).apply()

    /** "about 28 min" on offer badges, worked out from the rider's own past orders */
    var etaBadgeOn: Boolean
        get() = p.getBoolean("eta_badge_on", true)
        set(v) = p.edit().putBoolean("eta_badge_on", v).apply()

    /** say each new offer aloud */
    var speakOffersOn: Boolean
        get() = p.getBoolean("speak_offers_on", false)
        set(v) = p.edit().putBoolean("speak_offers_on", v).apply()

    /** only green offers are spoken */
    var speakGreenOnly: Boolean
        get() = p.getBoolean("speak_green_only", true)
        set(v) = p.edit().putBoolean("speak_green_only", v).apply()

    /** speak only while Bluetooth or a headset is the audio output */
    var speakBtOnly: Boolean
        get() = p.getBoolean("speak_bt_only", true)
        set(v) = p.edit().putBoolean("speak_bt_only", v).apply()

    /** soft chime when a green offer appears */
    var chimeGreenOn: Boolean
        get() = p.getBoolean("chime_green_on", false)
        set(v) = p.edit().putBoolean("chime_green_on", v).apply()

    /** average restaurant wait (minutes) at or below this counts as fast */
    var waitFastMin: Int
        get() = p.getInt("wait_fast_min", 5)
        set(v) = p.edit().putInt("wait_fast_min", v).apply()

    /** average restaurant wait (minutes) at or above this counts as slow */
    var waitSlowMin: Int
        get() = p.getInt("wait_slow_min", 12)
        set(v) = p.edit().putInt("wait_slow_min", v).apply()

    var tempWarnOn: Boolean
        get() = p.getBoolean("temp_warn_on", true)
        set(v) = p.edit().putBoolean("temp_warn_on", v).apply()

    /** warn when the phone's battery temperature reaches this many degrees Celsius */
    var tempWarnC: Int
        get() = p.getInt("temp_warn_c", 42)
        set(v) = p.edit().putInt("temp_warn_c", v).apply()

    /** read the chip temperature with root (read-only look at the thermal sensors); off until you switch it on */
    var rootTempOn: Boolean
        get() = p.getBoolean("root_temp_on", false)
        set(v) = p.edit().putBoolean("root_temp_on", v).apply()

    var tempWarnCpuC: Int
        get() = p.getInt("temp_warn_cpu_c", 75)
        set(v) = p.edit().putInt("temp_warn_cpu_c", v).apply()

    /** break reminders come only at a delivery: right after one, or when you are almost at the customer */
    var breakAtDeliveryOnly: Boolean
        get() = p.getBoolean("break_at_delivery", true)
        set(v) = p.edit().putBoolean("break_at_delivery", v).apply()

    /** when no order comes for a while the break is free, so remind even though no delivery is happening */
    var breakWhenIdleOn: Boolean
        get() = p.getBoolean("break_when_idle", true)
        set(v) = p.edit().putBoolean("break_when_idle", v).apply()

    /** minutes without an order (after your last delivery or the shift start) before an overdue break is reminded */
    var breakIdleMin: Int
        get() = p.getInt("break_idle_min", 10)
        set(v) = p.edit().putInt("break_idle_min", v).apply()

    /** remind sooner when it is hot: midday hours, or the battery close to its warning temperature */
    var breakHeatOn: Boolean
        get() = p.getBoolean("break_heat", true)
        set(v) = p.edit().putBoolean("break_heat", v).apply()

    // ---- debt ----

    /** other money per month that goes to debt (salary share, family help), added to the rider income in the debt-free estimate */
    var debtOtherMonthly: Int
        get() = p.getInt("debt_other_monthly", 0)
        set(v) = p.edit().putInt("debt_other_monthly", v).apply()

    /** living costs per month (rent, food, phone) taken off the monthly money in the debt-free estimate */
    var debtLivingMonthly: Int
        get() = p.getInt("debt_living_monthly", 0)
        set(v) = p.edit().putInt("debt_living_monthly", v).apply()

    /** midnight of the day the first debt was added: rider earnings from then on count toward debt */
    var debtTrackStartMs: Long
        get() = p.getLong("debt_track_start", 0L)
        set(v) = p.edit().putLong("debt_track_start", v).apply()

    /** the highest milestone already celebrated: 0, 25, 50, 75 or 100 */
    var debtMilestone: Int
        get() = p.getInt("debt_milestone", 0)
        set(v) = p.edit().putInt("debt_milestone", v).apply()

    /** bank balance typed in by hand, and when */
    var bankBalance: Float
        get() = p.getFloat("bank_balance", 0f)
        set(v) = p.edit().putFloat("bank_balance", v).apply()

    var bankBalanceMs: Long
        get() = p.getLong("bank_balance_ms", 0L)
        set(v) = p.edit().putLong("bank_balance_ms", v).apply()

    // ---- motivation ----

    var motivationOn: Boolean
        get() = p.getBoolean("motivation_on", true)
        set(v) = p.edit().putBoolean("motivation_on", v).apply()

    /** your own reason, shown on Home, at shift start, in nudges and when you are about to stop early */
    var whyText: String
        get() = p.getString("why_text", Motivation.DEFAULT_WHY) ?: ""
        set(v) = p.edit().putString("why_text", v).apply()

    /** orders you want in a day; 0 = no order target (the money goal still counts) */
    var orderTarget: Int
        get() = p.getInt("order_target", 0)
        set(v) = p.edit().putInt("order_target", v).apply()

    var nudgeOn: Boolean
        get() = p.getBoolean("nudge_on", true)
        set(v) = p.edit().putBoolean("nudge_on", v).apply()

    /** minutes without an order, while riding, before the first nudge */
    var nudgeMin: Int
        get() = p.getInt("nudge_min", 15)
        set(v) = p.edit().putInt("nudge_min", v).apply()

    var quitFrictionOn: Boolean
        get() = p.getBoolean("quit_friction_on", true)
        set(v) = p.edit().putBoolean("quit_friction_on", v).apply()

    var targetNotifiedDay: Long
        get() = p.getLong("target_notified_day", 0L)
        set(v) = p.edit().putLong("target_notified_day", v).apply()

    /** one per line: name|dd/mm/yyyy */
    var countdownsRaw: String
        get() = p.getString("countdowns_raw", Motivation.defaultCountdowns()) ?: ""
        set(v) = p.edit().putString("countdowns_raw", v).apply()

    /** black out the screen over a map app during an order when the phone is too hot (off until you switch it on) */
    var heatCoverOn: Boolean
        get() = p.getBoolean("heat_cover_on", false)
        set(v) = p.edit().putBoolean("heat_cover_on", v).apply()

    var heatCoverBatC: Int
        get() = p.getInt("heat_cover_bat_c", 44)
        set(v) = p.edit().putInt("heat_cover_bat_c", v).apply()

    var heatCoverCpuC: Int
        get() = p.getInt("heat_cover_cpu_c", 70)
        set(v) = p.edit().putInt("heat_cover_cpu_c", v).apply()

    /** show "Obtained superuser rights" (or "not granted") when the app opens, a shift starts and the overlay service starts */
    var rootToastOn: Boolean
        get() = p.getBoolean("root_toast_on", true)
        set(v) = p.edit().putBoolean("root_toast_on", v).apply()

    var scrollHaptics: Boolean
        get() = p.getBoolean("scroll_haptics", true)
        set(v) = p.edit().putBoolean("scroll_haptics", v).apply()

    var cornerOn: Boolean
        get() = p.getBoolean("corner_on", true)
        set(v) = p.edit().putBoolean("corner_on", v).apply()

    var shiftSummaryOn: Boolean
        get() = p.getBoolean("shift_summary", true)
        set(v) = p.edit().putBoolean("shift_summary", v).apply()

    var daySummaryOn: Boolean
        get() = p.getBoolean("day_summary", true)
        set(v) = p.edit().putBoolean("day_summary", v).apply()

    var daySummaryHour: Int
        get() = p.getInt("day_summary_h", 23)
        set(v) = p.edit().putInt("day_summary_h", v).apply()

    var goalNotifyOn: Boolean
        get() = p.getBoolean("goal_notify", true)
        set(v) = p.edit().putBoolean("goal_notify", v).apply()

    var goalNotifiedDay: Long
        get() = p.getLong("goal_notified_day", 0L)
        set(v) = p.edit().putLong("goal_notified_day", v).apply()

    fun homeList(): List<String> = homeKeywords.split(',').map { it.trim().lowercase() }.filter { it.length >= 3 }

    fun costPerKm(): Double = if (mileageKmpl > 0f) petrolPrice.toDouble() / mileageKmpl else 0.0
}

fun startOfDay(): Long {
    val c = Calendar.getInstance()
    c.set(Calendar.HOUR_OF_DAY, 0)
    c.set(Calendar.MINUTE, 0)
    c.set(Calendar.SECOND, 0)
    c.set(Calendar.MILLISECOND, 0)
    return c.timeInMillis
}
