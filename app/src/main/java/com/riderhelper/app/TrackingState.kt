package com.riderhelper.app

/** Live numbers for the running shift, shared between the service and the screen. */
object TrackingState {
    @Volatile var active = false
    @Volatile var shiftId = -1L
    @Volatile var startMs = 0L
    @Volatile var distanceM = 0.0
    @Volatile var speedMps = 0f
    @Volatile var maxSpeedMps = 0f
    @Volatile var movingMs = 0L
    @Volatile var lastFixMs = 0L
    @Volatile var accuracy = 0f
    @Volatile var fixes = 0
    @Volatile var lastLat = 0.0
    @Volatile var lastLon = 0.0

    // elevation
    @Volatile var altM = Double.NaN
    @Volatile var minAlt = 9999.0
    @Volatile var maxAlt = -9999.0
    @Volatile var ascentM = 0.0
    @Volatile var descentM = 0.0
    @Volatile var hasBaro = false

    // an order is open from accept until delivered (set by the Choice reader)
    @Volatile var orderActive = false
    @Volatile var orderStartMs = 0L
    fun orderOpenNow(now: Long) = orderActive && now - orderStartMs < 90 * 60_000L

    // set by the Choice reader: when the last order was delivered, and when you were last close to the customer
    @Volatile var lastDeliveredMs = 0L
    @Volatile var nearDeliveryMs = 0L

    // breaks
    @Volatile var breaks = 0
    @Volatile var lastBreakEnd = 0L

    fun reset(id: Long, start: Long) {
        shiftId = id
        startMs = start
        distanceM = 0.0
        speedMps = 0f
        maxSpeedMps = 0f
        movingMs = 0L
        lastFixMs = 0L
        accuracy = 0f
        fixes = 0
        altM = Double.NaN
        minAlt = 9999.0
        maxAlt = -9999.0
        ascentM = 0.0
        descentM = 0.0
        breaks = 0
        lastBreakEnd = start
        active = true
    }

    fun restore(r: ShiftRow) {
        reset(r.id, r.startMs)
        distanceM = r.distanceM
        maxSpeedMps = r.maxSpeed
        movingMs = r.movingMs
        ascentM = r.ascentM
        descentM = r.descentM
        minAlt = r.minAlt
        maxAlt = r.maxAlt
        breaks = r.breaks
    }

    fun hasAltRange() = maxAlt > -9000.0
}

fun fmtDur(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    return if (h > 0) "${h}h ${m}m" else "${m}m ${s % 60}s"
}
