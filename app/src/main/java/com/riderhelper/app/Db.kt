package com.riderhelper.app

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

const val NO_ALT = -9999.0

data class ShiftRow(
    val id: Long,
    val startMs: Long,
    val endMs: Long,
    val distanceM: Double,
    val maxSpeed: Float,
    val movingMs: Long,
    val ascentM: Double,
    val descentM: Double,
    val minAlt: Double,
    val maxAlt: Double,
    val breaks: Int
)

data class PointRow(val t: Long, val lat: Double, val lon: Double, val alt: Double)
data class FuelRow(val t: Long, val amount: Double, val litres: Double)

data class OrderRow(
    val id: Long,
    val acceptMs: Long,
    val restaurant: String,
    val offerPayout: Double,
    val payout: Double,
    val distM: Double,
    val waitRestS: Int,
    val waitCustS: Int,
    val deliveredMs: Long,
    val closed: Boolean,
    val offerKm: Double = 0.0
)

/** One order with the fields needed to finish it by hand. */
class OrderFull(
    val id: Long, val shiftId: Long, val acceptMs: Long, val restaurant: String,
    val offerPayout: Double, val offerPickupKm: Double, val offerDropKm: Double,
    val pickupDoneMs: Long, val reachedCustMs: Long, val lastSeenMs: Long,
    val waitRestS: Int, val closed: Boolean
)

class TempStats(
    val n: Int, val minC: Double, val avgC: Double, val maxC: Double,
    val minutesOver: Int, val maxThermal: Int, val chargingMin: Int,
    val avgCpuC: Double = 0.0, val maxCpuC: Double = 0.0
)

class Db(ctx: Context) : SQLiteOpenHelper(ctx.applicationContext, "rider.db", null, 8) {

    init {
        setWriteAheadLoggingEnabled(true)
    }

    private val cols = "id,start_ms,end_ms,distance_m,max_speed,moving_ms,ascent_m,descent_m,min_alt,max_alt,breaks"

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE shifts(" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "start_ms INTEGER NOT NULL, " +
                "end_ms INTEGER NOT NULL DEFAULT 0, " +
                "distance_m REAL NOT NULL DEFAULT 0, " +
                "max_speed REAL NOT NULL DEFAULT 0, " +
                "moving_ms INTEGER NOT NULL DEFAULT 0, " +
                "ascent_m REAL NOT NULL DEFAULT 0, " +
                "descent_m REAL NOT NULL DEFAULT 0, " +
                "min_alt REAL NOT NULL DEFAULT 9999, " +
                "max_alt REAL NOT NULL DEFAULT -9999, " +
                "breaks INTEGER NOT NULL DEFAULT 0)"
        )
        db.execSQL(
            "CREATE TABLE points(" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "shift_id INTEGER NOT NULL, " +
                "t INTEGER NOT NULL, " +
                "lat REAL NOT NULL, " +
                "lon REAL NOT NULL, " +
                "speed REAL NOT NULL, " +
                "acc REAL NOT NULL, " +
                "alt REAL NOT NULL DEFAULT -9999)"
        )
        db.execSQL("CREATE INDEX idx_points_shift ON points(shift_id)")
        createMoneyTables(db)
        createTempTable(db)
        createOrdersTable(db)
        createDebtTables(db)
        createBlockedTable(db)
    }

    private fun createOrdersTable(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE orders(id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "shift_id INTEGER NOT NULL DEFAULT -1, " +
                "accept_ms INTEGER NOT NULL, " +
                "restaurant TEXT NOT NULL DEFAULT '', " +
                "offer_payout REAL NOT NULL DEFAULT 0, " +
                "offer_pickup_km REAL NOT NULL DEFAULT 0, " +
                "offer_drop_km REAL NOT NULL DEFAULT 0, " +
                "reached_pickup_ms INTEGER NOT NULL DEFAULT 0, " +
                "ready_by_ms INTEGER NOT NULL DEFAULT 0, " +
                "pickup_done_ms INTEGER NOT NULL DEFAULT 0, " +
                "reached_cust_ms INTEGER NOT NULL DEFAULT 0, " +
                "delivered_ms INTEGER NOT NULL DEFAULT 0, " +
                "payout REAL NOT NULL DEFAULT 0, " +
                "wait_rest_s INTEGER NOT NULL DEFAULT 0, " +
                "wait_cust_s INTEGER NOT NULL DEFAULT 0, " +
                "dist_m REAL NOT NULL DEFAULT 0, " +
                "last_seen_ms INTEGER NOT NULL DEFAULT 0, " +
                "closed INTEGER NOT NULL DEFAULT 0)"
        )
    }

    private fun createTempTable(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS temps(id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "t INTEGER NOT NULL, c10 INTEGER NOT NULL, thermal INTEGER NOT NULL DEFAULT -1, " +
                "charging INTEGER NOT NULL DEFAULT 0, cpu10 INTEGER NOT NULL DEFAULT 0)"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS temps_t ON temps(t)")
    }

    private fun createMoneyTables(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE fuel(id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "t INTEGER NOT NULL, amount_rs REAL NOT NULL, litres REAL NOT NULL DEFAULT 0)"
        )
        db.execSQL(
            "CREATE TABLE earnings(id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "t INTEGER NOT NULL, amount_rs REAL NOT NULL)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE shifts ADD COLUMN ascent_m REAL NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE shifts ADD COLUMN descent_m REAL NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE shifts ADD COLUMN min_alt REAL NOT NULL DEFAULT 9999")
            db.execSQL("ALTER TABLE shifts ADD COLUMN max_alt REAL NOT NULL DEFAULT -9999")
            db.execSQL("ALTER TABLE shifts ADD COLUMN breaks INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE points ADD COLUMN alt REAL NOT NULL DEFAULT -9999")
            createMoneyTables(db)
        }
        if (oldVersion < 5) createTempTable(db)
        else if (oldVersion < 6) db.execSQL("ALTER TABLE temps ADD COLUMN cpu10 INTEGER NOT NULL DEFAULT 0")
        if (oldVersion < 3) createOrdersTable(db)
        else if (oldVersion < 4) db.execSQL("ALTER TABLE orders ADD COLUMN last_seen_ms INTEGER NOT NULL DEFAULT 0")
        if (oldVersion < 7) createDebtTables(db)
        if (oldVersion < 8) createBlockedTable(db)
    }

    // ---- shifts ----

    fun startShift(startMs: Long): Long {
        val v = ContentValues()
        v.put("start_ms", startMs)
        return writableDatabase.insert("shifts", null, v)
    }

    fun updateShift(
        id: Long, distanceM: Double, maxSpeed: Float, movingMs: Long,
        ascentM: Double, descentM: Double, minAlt: Double, maxAlt: Double, breaks: Int,
        endMs: Long = 0L
    ) {
        val v = ContentValues()
        v.put("distance_m", distanceM)
        v.put("max_speed", maxSpeed.toDouble())
        v.put("moving_ms", movingMs)
        v.put("ascent_m", ascentM)
        v.put("descent_m", descentM)
        v.put("min_alt", minAlt)
        v.put("max_alt", maxAlt)
        v.put("breaks", breaks)
        if (endMs > 0L) v.put("end_ms", endMs)
        writableDatabase.update("shifts", v, "id=?", arrayOf(id.toString()))
    }

    fun addPoint(shiftId: Long, t: Long, lat: Double, lon: Double, speed: Float, acc: Float, alt: Double) {
        val v = ContentValues()
        v.put("shift_id", shiftId)
        v.put("t", t)
        v.put("lat", lat)
        v.put("lon", lon)
        v.put("speed", speed.toDouble())
        v.put("acc", acc.toDouble())
        v.put("alt", alt)
        writableDatabase.insert("points", null, v)
    }

    fun getShift(id: Long): ShiftRow? {
        readableDatabase.rawQuery("SELECT $cols FROM shifts WHERE id=?", arrayOf(id.toString())).use { c ->
            return if (c.moveToFirst()) row(c) else null
        }
    }

    fun listShifts(): List<ShiftRow> {
        val out = ArrayList<ShiftRow>()
        readableDatabase.rawQuery("SELECT $cols FROM shifts ORDER BY start_ms DESC", null).use { c ->
            while (c.moveToNext()) out.add(row(c))
        }
        return out
    }

    fun points(shiftId: Long): List<PointRow> {
        val out = ArrayList<PointRow>()
        readableDatabase.rawQuery(
            "SELECT t,lat,lon,alt FROM points WHERE shift_id=? ORDER BY id", arrayOf(shiftId.toString())
        ).use { c ->
            while (c.moveToNext()) out.add(PointRow(c.getLong(0), c.getDouble(1), c.getDouble(2), c.getDouble(3)))
        }
        return out
    }

    fun sumDistanceSince(sinceMs: Long, excludeId: Long): Double = scalar(
        "SELECT COALESCE(SUM(distance_m),0) FROM shifts WHERE start_ms>=? AND id<>?",
        arrayOf(sinceMs.toString(), excludeId.toString())
    )

    fun sumAscentSince(sinceMs: Long): Double = scalar(
        "SELECT COALESCE(SUM(ascent_m),0) FROM shifts WHERE start_ms>=?", arrayOf(sinceMs.toString())
    )

    // ---- earnings ----

    fun addEarning(t: Long, amount: Double) {
        val v = ContentValues()
        v.put("t", t)
        v.put("amount_rs", amount)
        writableDatabase.insert("earnings", null, v)
    }

    fun deleteLastEarning() {
        writableDatabase.execSQL("DELETE FROM earnings WHERE id=(SELECT MAX(id) FROM earnings)")
    }

    fun earningsSum(fromMs: Long, toMs: Long): Double = scalar(
        "SELECT COALESCE(SUM(amount_rs),0) FROM earnings WHERE t>=? AND t<?",
        arrayOf(fromMs.toString(), toMs.toString())
    )

    fun earningsCount(fromMs: Long, toMs: Long): Int = scalar(
        "SELECT COUNT(*) FROM earnings WHERE t>=? AND t<?",
        arrayOf(fromMs.toString(), toMs.toString())
    ).toInt()

    /** Average restaurant and customer waits (seconds) over closed orders accepted in [from, to). */
    fun orderWaits(fromMs: Long, toMs: Long): IntArray {
        val a = scalar(
            "SELECT COALESCE(AVG(wait_rest_s),0) FROM orders WHERE closed=1 AND accept_ms>=? AND accept_ms<?",
            arrayOf(fromMs.toString(), toMs.toString())
        )
        val b = scalar(
            "SELECT COALESCE(AVG(wait_cust_s),0) FROM orders WHERE closed=1 AND accept_ms>=? AND accept_ms<?",
            arrayOf(fromMs.toString(), toMs.toString())
        )
        return intArrayOf(a.toInt(), b.toInt())
    }

    // ---- fuel ----

    fun addFuel(t: Long, amount: Double, litres: Double) {
        val v = ContentValues()
        v.put("t", t)
        v.put("amount_rs", amount)
        v.put("litres", litres)
        writableDatabase.insert("fuel", null, v)
    }

    fun fuelSpend(sinceMs: Long): Double = scalar(
        "SELECT COALESCE(SUM(amount_rs),0) FROM fuel WHERE t>=?", arrayOf(sinceMs.toString())
    )

    private fun fuelRows(): List<FuelRow> {
        val out = ArrayList<FuelRow>()
        readableDatabase.rawQuery("SELECT t,amount_rs,litres FROM fuel ORDER BY t", null).use { c ->
            while (c.moveToNext()) out.add(FuelRow(c.getLong(0), c.getDouble(1), c.getDouble(2)))
        }
        return out
    }

    /**
     * Real km per litre: GPS km since the first logged fill-up divided by the litres
     * filled after it. Assumes you fill the tank each time, and only counts km
     * recorded inside shifts, so treat it as a rough estimate.
     */
    fun realMileage(): Double? {
        val rows = fuelRows()
        if (rows.size < 2) return null
        val litres = rows.drop(1).sumOf { it.litres }
        if (litres <= 0.0) return null
        val km = sumDistanceSince(rows.first().t, -1L) / 1000.0
        if (km < 20.0) return null
        return km / litres
    }

    // ---- orders ----

    fun insertOrder(
        shiftId: Long, acceptMs: Long, restaurant: String,
        offerPayout: Double, offerPickupKm: Double, offerDropKm: Double
    ): Long {
        val v = ContentValues()
        v.put("shift_id", shiftId)
        v.put("accept_ms", acceptMs)
        v.put("restaurant", restaurant)
        v.put("offer_payout", offerPayout)
        v.put("offer_pickup_km", offerPickupKm)
        v.put("offer_drop_km", offerDropKm)
        return writableDatabase.insert("orders", null, v)
    }

    fun updateOrder(id: Long, v: ContentValues) {
        writableDatabase.update("orders", v, "id=?", arrayOf(id.toString()))
    }

    fun addTemp(t: Long, c10: Int, thermal: Int, charging: Boolean, cpu10: Int = 0) {
        val v = ContentValues()
        v.put("cpu10", cpu10)
        v.put("t", t)
        v.put("c10", c10)
        v.put("thermal", thermal)
        v.put("charging", if (charging) 1 else 0)
        writableDatabase.insert("temps", null, v)
    }

    /** Battery temperature samples (about one a minute while a shift runs) in [fromMs, toMs). Null when there are none. */
    fun tempStats(fromMs: Long, toMs: Long, overC10: Int): TempStats? {
        readableDatabase.rawQuery(
            "SELECT COUNT(*),MIN(c10),AVG(c10),MAX(c10),SUM(CASE WHEN c10>=? THEN 1 ELSE 0 END),MAX(thermal),SUM(charging)," +
                "AVG(CASE WHEN cpu10>0 THEN cpu10 END),MAX(cpu10) " +
                "FROM temps WHERE t>=? AND t<?",
            arrayOf(overC10.toString(), fromMs.toString(), toMs.toString())
        ).use { c ->
            if (!c.moveToFirst() || c.getInt(0) == 0) return null
            return TempStats(
                c.getInt(0), c.getDouble(1) / 10.0, c.getDouble(2) / 10.0, c.getDouble(3) / 10.0,
                c.getInt(4), c.getInt(5), c.getInt(6), c.getDouble(7) / 10.0, c.getDouble(8) / 10.0
            )
        }
    }

    fun getOrder(id: Long): OrderFull? {
        readableDatabase.rawQuery(
            "SELECT id,shift_id,accept_ms,restaurant,offer_payout,offer_pickup_km,offer_drop_km," +
                "pickup_done_ms,reached_cust_ms,last_seen_ms,wait_rest_s,closed FROM orders WHERE id=?",
            arrayOf(id.toString())
        ).use { c ->
            if (!c.moveToFirst()) return null
            return OrderFull(
                c.getLong(0), c.getLong(1), c.getLong(2), c.getString(3),
                c.getDouble(4), c.getDouble(5), c.getDouble(6),
                c.getLong(7), c.getLong(8), c.getLong(9), c.getInt(10), c.getInt(11) == 1
            )
        }
    }

    /** Metres ridden between two times in a shift, from the saved GPS points. 0 when unknown. */
    fun trackedDistM(shiftId: Long, fromMs: Long, toMs: Long): Double {
        if (shiftId < 0 || toMs <= fromMs) return 0.0
        var total = 0.0
        var pLat = 0.0
        var pLon = 0.0
        var have = false
        val res = FloatArray(1)
        readableDatabase.rawQuery(
            "SELECT lat,lon FROM points WHERE shift_id=? AND t>=? AND t<=? ORDER BY id",
            arrayOf(shiftId.toString(), fromMs.toString(), toMs.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val la = c.getDouble(0)
                val lo = c.getDouble(1)
                if (have) {
                    android.location.Location.distanceBetween(pLat, pLon, la, lo, res)
                    if (res[0] < 500f) total += res[0]
                }
                pLat = la
                pLon = lo
                have = true
            }
        }
        return total
    }

    fun recentOrders(limit: Int): List<OrderRow> {
        val out = ArrayList<OrderRow>()
        readableDatabase.rawQuery(
            "SELECT id,accept_ms,restaurant,offer_payout,payout,dist_m,wait_rest_s,wait_cust_s,delivered_ms,closed," +
                "offer_pickup_km+offer_drop_km " +
                "FROM orders ORDER BY accept_ms DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    OrderRow(
                        c.getLong(0), c.getLong(1), c.getString(2), c.getDouble(3), c.getDouble(4),
                        c.getDouble(5), c.getInt(6), c.getInt(7), c.getLong(8), c.getInt(9) == 1, c.getDouble(10)
                    )
                )
            }
        }
        return out
    }

    // ---- helpers ----

    /** Orders accepted since [fromMs], newest first, for the questions inbox. */
    fun ordersSince(fromMs: Long): List<OrderLite> {
        val out = ArrayList<OrderLite>()
        readableDatabase.rawQuery(
            "SELECT id,accept_ms,restaurant,offer_payout,payout,delivered_ms,closed,reached_cust_ms,pickup_done_ms,last_seen_ms " +
                "FROM orders WHERE accept_ms>=? ORDER BY accept_ms DESC",
            arrayOf(fromMs.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val end = maxOf(c.getLong(5), c.getLong(7), c.getLong(8), c.getLong(9), c.getLong(1))
                out.add(OrderLite(c.getLong(0), c.getLong(1), c.getString(2) ?: "", c.getDouble(3), c.getDouble(4), c.getLong(5), c.getInt(6) == 1, end))
            }
        }
        return out
    }

    /** The restaurants you have been to most, for quick pick buttons. */
    fun recentRestaurants(limit: Int): List<String> {
        val out = ArrayList<String>()
        readableDatabase.rawQuery(
            "SELECT restaurant, COUNT(*) c FROM orders WHERE restaurant<>'' GROUP BY restaurant ORDER BY c DESC LIMIT 40", null
        ).use { c ->
            while (c.moveToNext()) {
                val n = c.getString(0) ?: continue
                if (ScreenReader.looksLikeName(n)) out.add(n)
                if (out.size >= limit) break
            }
        }
        return out
    }

    fun pointsSince(fromMs: Long): List<PtLite> {
        val out = ArrayList<PtLite>()
        readableDatabase.rawQuery(
            "SELECT shift_id,t,lat,lon FROM points WHERE t>=? ORDER BY shift_id, t", arrayOf(fromMs.toString())
        ).use { c ->
            while (c.moveToNext()) out.add(PtLite(c.getLong(0), c.getLong(1), c.getDouble(2), c.getDouble(3)))
        }
        return out
    }

    /** When the last order of a shift ended (delivered time, or accept time if it never closed). 0 when none. */
    fun lastOrderEndMs(shiftId: Long): Long {
        if (shiftId < 0) return 0L
        readableDatabase.rawQuery(
            "SELECT MAX(CASE WHEN delivered_ms>0 THEN delivered_ms ELSE accept_ms END) FROM orders WHERE shift_id=?",
            arrayOf(shiftId.toString())
        ).use { c ->
            return if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else 0L
        }
    }

    /** Every field of one order, for the route screen. */
    fun orderDetail(id: Long): OrderDetail? {
        readableDatabase.rawQuery(ORDER_DETAIL_SQL + " WHERE id=?", arrayOf(id.toString())).use { c ->
            if (!c.moveToFirst()) return null
            return detail(c)
        }
    }

    fun shiftOrders(shiftId: Long): List<OrderDetail> {
        val out = ArrayList<OrderDetail>()
        readableDatabase.rawQuery(ORDER_DETAIL_SQL + " WHERE shift_id=? ORDER BY accept_ms", arrayOf(shiftId.toString())).use { c ->
            while (c.moveToNext()) out.add(detail(c))
        }
        return out
    }

    private val ORDER_DETAIL_SQL =
        "SELECT id,shift_id,accept_ms,restaurant,offer_payout,offer_pickup_km,offer_drop_km,reached_pickup_ms," +
            "pickup_done_ms,reached_cust_ms,delivered_ms,payout,wait_rest_s,wait_cust_s,dist_m,last_seen_ms,closed FROM orders"

    private fun detail(c: Cursor) = OrderDetail(
        c.getLong(0), c.getLong(1), c.getLong(2), c.getString(3) ?: "", c.getDouble(4), c.getDouble(5), c.getDouble(6),
        c.getLong(7), c.getLong(8), c.getLong(9), c.getLong(10), c.getDouble(11), c.getInt(12), c.getInt(13),
        c.getDouble(14), c.getLong(15), c.getInt(16) == 1
    )

    /** GPS trail of a shift between two times, oldest first, with speed and accuracy. */
    fun routePoints(shiftId: Long, fromMs: Long, toMs: Long): List<RoutePt> {
        val out = ArrayList<RoutePt>()
        if (shiftId < 0) return out
        readableDatabase.rawQuery(
            "SELECT t,lat,lon,speed,acc FROM points WHERE shift_id=? AND t>=? AND t<=? ORDER BY t, id",
            arrayOf(shiftId.toString(), fromMs.toString(), toMs.toString())
        ).use { c ->
            while (c.moveToNext()) out.add(RoutePt(c.getLong(0), c.getDouble(1), c.getDouble(2), c.getFloat(3), c.getFloat(4)))
        }
        return out
    }

    // ---- blocked places (far-off areas with no return orders) ----

    class BlockedRow(val id: Long, val name: String, val words: List<String>, val lat: Double, val lon: Double, val radiusM: Int)

    private fun createBlockedTable(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS blocked_places(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, " +
                "words TEXT NOT NULL DEFAULT '', lat REAL NOT NULL DEFAULT 0, lon REAL NOT NULL DEFAULT 0, " +
                "radius_m INTEGER NOT NULL DEFAULT 2000, added_ms INTEGER NOT NULL DEFAULT 0)"
        )
    }

    fun blockedPlaces(): List<BlockedRow> {
        val out = ArrayList<BlockedRow>()
        try {
            readableDatabase.rawQuery("SELECT id,name,words,lat,lon,radius_m FROM blocked_places ORDER BY id", null).use { c ->
                while (c.moveToNext()) {
                    out.add(BlockedRow(c.getLong(0), c.getString(1), c.getString(2).split(',').map { it.trim() }.filter { it.isNotEmpty() },
                        c.getDouble(3), c.getDouble(4), c.getInt(5)))
                }
            }
        } catch (e: Exception) {
        }
        return out
    }

    fun addBlocked(name: String, words: List<String>, lat: Double, lon: Double, radiusM: Int): Long {
        val v = ContentValues()
        v.put("name", name)
        v.put("words", words.joinToString(","))
        v.put("lat", lat)
        v.put("lon", lon)
        v.put("radius_m", radiusM)
        v.put("added_ms", System.currentTimeMillis())
        return writableDatabase.insert("blocked_places", null, v)
    }

    fun updateBlocked(id: Long, name: String, words: List<String>, lat: Double, lon: Double, radiusM: Int) {
        val v = ContentValues()
        v.put("name", name)
        v.put("words", words.joinToString(","))
        v.put("lat", lat)
        v.put("lon", lon)
        v.put("radius_m", radiusM)
        writableDatabase.update("blocked_places", v, "id=?", arrayOf(id.toString()))
    }

    fun deleteBlocked(id: Long) {
        writableDatabase.delete("blocked_places", "id=?", arrayOf(id.toString()))
    }

    // ---- debts, payments and cash spends ----

    private fun createDebtTables(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS debts(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, " +
                "type TEXT NOT NULL DEFAULT '', balance REAL NOT NULL, start_balance REAL NOT NULL, " +
                "rate REAL NOT NULL DEFAULT 0, emi REAL NOT NULL DEFAULT 0, due_day INTEGER NOT NULL DEFAULT 0, " +
                "added_ms INTEGER NOT NULL, closed_ms INTEGER NOT NULL DEFAULT 0)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS debt_payments(id INTEGER PRIMARY KEY AUTOINCREMENT, debt_id INTEGER NOT NULL, " +
                "t INTEGER NOT NULL, amount REAL NOT NULL, note TEXT NOT NULL DEFAULT '')"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS cash_spends(id INTEGER PRIMARY KEY AUTOINCREMENT, t INTEGER NOT NULL, " +
                "amount REAL NOT NULL, category TEXT NOT NULL, note TEXT NOT NULL DEFAULT '')"
        )
    }

    fun addDebt(name: String, type: String, balance: Double, rate: Double, emi: Double, dueDay: Int): Long {
        val v = ContentValues()
        v.put("name", name)
        v.put("type", type)
        v.put("balance", balance)
        v.put("start_balance", balance)
        v.put("rate", rate)
        v.put("emi", emi)
        v.put("due_day", dueDay)
        v.put("added_ms", System.currentTimeMillis())
        return writableDatabase.insert("debts", null, v)
    }

    /** Open debts first, highest interest rate first, cleared ones at the end. */
    fun listDebts(): List<DebtRow> {
        val out = ArrayList<DebtRow>()
        readableDatabase.rawQuery(
            "SELECT id,name,type,balance,start_balance,rate,emi,due_day,added_ms,closed_ms FROM debts " +
                "ORDER BY (closed_ms>0), rate DESC, id", null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    DebtRow(
                        c.getLong(0), c.getString(1), c.getString(2), c.getDouble(3), c.getDouble(4),
                        c.getDouble(5), c.getDouble(6), c.getInt(7), c.getLong(8), c.getLong(9)
                    )
                )
            }
        }
        return out
    }

    fun updateDebt(id: Long, name: String, type: String, rate: Double, emi: Double, dueDay: Int) {
        val v = ContentValues()
        v.put("name", name)
        v.put("type", type)
        v.put("rate", rate)
        v.put("emi", emi)
        v.put("due_day", dueDay)
        writableDatabase.update("debts", v, "id=?", arrayOf(id.toString()))
    }

    /** Sets what is left on a debt (to match a statement). Zero closes it; a bigger number than the start raises the start. */
    fun setDebtBalance(id: Long, balance: Double) {
        val b = if (balance < 0.5) 0.0 else balance
        val closed = if (b <= 0.0) System.currentTimeMillis() else 0L
        writableDatabase.execSQL(
            "UPDATE debts SET balance=?, start_balance=MAX(start_balance,?), closed_ms=? WHERE id=?",
            arrayOf<Any>(b, b, closed, id)
        )
    }

    /** Logs a payment and takes it off the balance. Returns the new balance. */
    fun addPayment(debtId: Long, t: Long, amount: Double, note: String): Double {
        val v = ContentValues()
        v.put("debt_id", debtId)
        v.put("t", t)
        v.put("amount", amount)
        v.put("note", note)
        writableDatabase.insert("debt_payments", null, v)
        val cur = scalar("SELECT balance FROM debts WHERE id=?", arrayOf(debtId.toString()))
        val nb = (cur - amount).coerceAtLeast(0.0)
        setDebtBalance(debtId, nb)
        return nb
    }

    /** Removes a payment and puts the money back on the balance. */
    fun deletePayment(id: Long) {
        var debtId = -1L
        var amount = 0.0
        readableDatabase.rawQuery("SELECT debt_id, amount FROM debt_payments WHERE id=?", arrayOf(id.toString())).use { c ->
            if (c.moveToFirst()) {
                debtId = c.getLong(0)
                amount = c.getDouble(1)
            }
        }
        if (debtId < 0) return
        writableDatabase.execSQL("DELETE FROM debt_payments WHERE id=?", arrayOf<Any>(id))
        val cur = scalar("SELECT balance FROM debts WHERE id=?", arrayOf(debtId.toString()))
        setDebtBalance(debtId, cur + amount)
    }

    fun deleteDebt(id: Long) {
        writableDatabase.execSQL("DELETE FROM debt_payments WHERE debt_id=?", arrayOf<Any>(id))
        writableDatabase.execSQL("DELETE FROM debts WHERE id=?", arrayOf<Any>(id))
    }

    fun recentPayments(limit: Int): List<PayRow> {
        val out = ArrayList<PayRow>()
        readableDatabase.rawQuery(
            "SELECT p.id, p.debt_id, COALESCE(d.name,''), p.t, p.amount, p.note FROM debt_payments p " +
                "LEFT JOIN debts d ON d.id=p.debt_id ORDER BY p.t DESC LIMIT ?", arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) out.add(PayRow(c.getLong(0), c.getLong(1), c.getString(2), c.getLong(3), c.getDouble(4), c.getString(5)))
        }
        return out
    }

    fun paymentsSum(fromMs: Long, toMs: Long): Double = scalar(
        "SELECT COALESCE(SUM(amount),0) FROM debt_payments WHERE t>=? AND t<?",
        arrayOf(fromMs.toString(), toMs.toString())
    )

    fun addSpend(t: Long, amount: Double, category: String, note: String) {
        val v = ContentValues()
        v.put("t", t)
        v.put("amount", amount)
        v.put("category", category)
        v.put("note", note)
        writableDatabase.insert("cash_spends", null, v)
    }

    fun deleteSpend(id: Long) {
        writableDatabase.execSQL("DELETE FROM cash_spends WHERE id=?", arrayOf<Any>(id))
    }

    fun recentSpends(limit: Int): List<SpendRow> {
        val out = ArrayList<SpendRow>()
        readableDatabase.rawQuery(
            "SELECT id,t,amount,category,note FROM cash_spends ORDER BY t DESC LIMIT ?", arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) out.add(SpendRow(c.getLong(0), c.getLong(1), c.getDouble(2), c.getString(3), c.getString(4)))
        }
        return out
    }

    fun spendByCategory(fromMs: Long, toMs: Long): List<Pair<String, Double>> {
        val out = ArrayList<Pair<String, Double>>()
        readableDatabase.rawQuery(
            "SELECT category, SUM(amount) FROM cash_spends WHERE t>=? AND t<? GROUP BY category ORDER BY SUM(amount) DESC",
            arrayOf(fromMs.toString(), toMs.toString())
        ).use { c ->
            while (c.moveToNext()) out.add(Pair(c.getString(0), c.getDouble(1)))
        }
        return out
    }

    /** Total seconds waited at restaurants and at customers over closed orders accepted in [from, to). */
    fun orderWaitSums(fromMs: Long, toMs: Long): LongArray {
        val a = scalar(
            "SELECT COALESCE(SUM(wait_rest_s),0) FROM orders WHERE closed=1 AND accept_ms>=? AND accept_ms<?",
            arrayOf(fromMs.toString(), toMs.toString())
        )
        val b = scalar(
            "SELECT COALESCE(SUM(wait_cust_s),0) FROM orders WHERE closed=1 AND accept_ms>=? AND accept_ms<?",
            arrayOf(fromMs.toString(), toMs.toString())
        )
        return longArrayOf(a.toLong(), b.toLong())
    }

    private fun scalar(sql: String, args: Array<String>): Double {
        readableDatabase.rawQuery(sql, args).use { c ->
            return if (c.moveToFirst()) c.getDouble(0) else 0.0
        }
    }

    private fun row(c: Cursor) = ShiftRow(
        c.getLong(0), c.getLong(1), c.getLong(2),
        c.getDouble(3), c.getFloat(4), c.getLong(5),
        c.getDouble(6), c.getDouble(7), c.getDouble(8), c.getDouble(9), c.getInt(10)
    )
}

class OrderLite(
    val id: Long, val acceptMs: Long, val restaurant: String, val offerPayout: Double,
    val payout: Double, val deliveredMs: Long, val closed: Boolean, val endMs: Long
)

class PtLite(val shiftId: Long, val t: Long, val lat: Double, val lon: Double)

class OrderDetail(
    val id: Long, val shiftId: Long, val acceptMs: Long, val restaurant: String,
    val offerPayout: Double, val offerPickupKm: Double, val offerDropKm: Double,
    val reachedPickupMs: Long, val pickupDoneMs: Long, val reachedCustMs: Long, val deliveredMs: Long,
    val payout: Double, val waitRestS: Int, val waitCustS: Int, val distM: Double, val lastSeenMs: Long,
    val closed: Boolean
)

class RoutePt(val t: Long, val lat: Double, val lon: Double, val speed: Float, val acc: Float)

class DebtRow(
    val id: Long, val name: String, val type: String, val balance: Double, val startBalance: Double,
    val rate: Double, val emi: Double, val dueDay: Int, val addedMs: Long, val closedMs: Long
) {
    val isOpen: Boolean get() = closedMs == 0L && balance > 0.5
}

class PayRow(val id: Long, val debtId: Long, val debtName: String, val t: Long, val amount: Double, val note: String)

class SpendRow(val id: Long, val t: Long, val amount: Double, val category: String, val note: String)
