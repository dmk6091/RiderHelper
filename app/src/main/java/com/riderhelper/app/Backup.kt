package com.riderhelper.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** One zip file with the database and the settings. Saved and loaded through the system file picker. */
object Backup {
    private val TABLES = listOf("shifts", "points", "fuel", "earnings", "orders", "debts", "debt_payments", "cash_spends", "blocked_places")

    fun export(ctx: Context, uri: Uri): String {
        val db = Db(ctx)
        try {
            db.readableDatabase.rawQuery("PRAGMA wal_checkpoint(FULL)", null).use { it.moveToFirst() }
        } catch (e: Exception) {
        }
        val file = ctx.getDatabasePath("rider.db")
        val settings = settingsJson(ctx).toString()
        val out = ctx.contentResolver.openOutputStream(uri) ?: return "Could not write the file"
        out.use { o ->
            ZipOutputStream(o).use { z ->
                z.putNextEntry(ZipEntry("rider.db"))
                file.inputStream().use { it.copyTo(z) }
                z.closeEntry()
                z.putNextEntry(ZipEntry("settings.json"))
                z.write(settings.toByteArray())
                z.closeEntry()
            }
        }
        return "Backup saved"
    }

    private fun settingsJson(ctx: Context): JSONObject {
        val all = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).all
        val root = JSONObject()
        for ((k, v) in all) {
            val e = JSONObject()
            when (v) {
                is Boolean -> { e.put("t", "b"); e.put("v", v) }
                is Int -> { e.put("t", "i"); e.put("v", v) }
                is Long -> { e.put("t", "l"); e.put("v", v) }
                is Float -> { e.put("t", "f"); e.put("v", v.toDouble()) }
                is String -> { e.put("t", "s"); e.put("v", v) }
                else -> continue
            }
            root.put(k, e)
        }
        return root
    }

    fun restore(ctx: Context, uri: Uri): String {
        val tmp = File(ctx.cacheDir, "restore.db")
        tmp.delete()
        var settings: String? = null
        val input = ctx.contentResolver.openInputStream(uri) ?: return "Could not read the file"
        input.use { i ->
            ZipInputStream(i).use { z ->
                var e = z.nextEntry
                while (e != null) {
                    when (e.name) {
                        "rider.db" -> tmp.outputStream().use { z.copyTo(it) }
                        "settings.json" -> settings = String(z.readBytes())
                    }
                    e = z.nextEntry
                }
            }
        }
        if (!tmp.exists() || tmp.length() < 1024) return "That file is not a RiderHelper backup"
        val check = try {
            SQLiteDatabase.openDatabase(tmp.path, null, SQLiteDatabase.OPEN_READONLY)
        } catch (e: Exception) {
            tmp.delete()
            return "That file is not a RiderHelper backup"
        }
        val hasShifts = check.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name='shifts'", null).use { it.moveToFirst() }
        check.close()
        if (!hasShifts) {
            tmp.delete()
            return "That file is not a RiderHelper backup"
        }

        val db = Db(ctx).writableDatabase
        db.execSQL("ATTACH DATABASE '" + tmp.path.replace("'", "''") + "' AS bk")
        try {
            db.beginTransaction()
            try {
                for (t in TABLES) {
                    val inBk = db.rawQuery("SELECT name FROM bk.sqlite_master WHERE type='table' AND name=?", arrayOf(t)).use { it.moveToFirst() }
                    db.execSQL("DELETE FROM main.$t")
                    if (!inBk) continue
                    val mainCols = columns(db, "main", t)
                    val bkCols = columns(db, "bk", t)
                    val common = mainCols.filter { it in bkCols }
                    if (common.isEmpty()) continue
                    val list = common.joinToString(",")
                    db.execSQL("INSERT INTO main.$t($list) SELECT $list FROM bk.$t")
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } finally {
            try {
                db.execSQL("DETACH DATABASE bk")
            } catch (e: Exception) {
            }
            tmp.delete()
        }

        settings?.let { applySettings(ctx, it) }
        return "Restored. Close the app fully and open it again."
    }

    private fun columns(db: SQLiteDatabase, schema: String, table: String): List<String> {
        val out = ArrayList<String>()
        db.rawQuery("PRAGMA $schema.table_info($table)", null).use { c ->
            while (c.moveToNext()) out.add(c.getString(1))
        }
        return out
    }

    private fun applySettings(ctx: Context, json: String) {
        val root = try { JSONObject(json) } catch (e: Exception) { return }
        val ed = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
        val keys = root.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val e = root.optJSONObject(k) ?: continue
            when (e.optString("t")) {
                "b" -> ed.putBoolean(k, e.optBoolean("v"))
                "i" -> ed.putInt(k, e.optInt("v"))
                "l" -> ed.putLong(k, e.optLong("v"))
                "f" -> ed.putFloat(k, e.optDouble("v").toFloat())
                "s" -> ed.putString(k, e.optString("v"))
            }
        }
        ed.apply()
    }
}
