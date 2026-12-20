package com.riderhelper.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.util.Calendar
import java.util.Locale

/**
 * A backup file once a week, with the last four kept. Goes to the folder you chose in Settings,
 * or to the app's own folder if you did not choose one (that one is deleted if the app is uninstalled).
 */
object AutoBackup {
    const val ACTION = "com.riderhelper.app.AUTO_BACKUP"
    private const val KEEP = 4
    private const val PREFIX = "RiderHelper-auto-"
    const val WEEK_MS = 7L * 24 * 3600 * 1000

    private fun pi(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx, 10, Intent(ctx, SummaryReceiver::class.java).setAction(ACTION),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    /** Next run: a week after the last backup, at about 03:05. Inexact on purpose, no special permission. */
    fun schedule(ctx: Context) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val cfg = AppSettings(ctx)
        am.cancel(pi(ctx))
        if (!cfg.autoBackupOn) return
        val now = System.currentTimeMillis()
        val c = Calendar.getInstance()
        c.timeInMillis = maxOf(cfg.lastAutoBackupMs + WEEK_MS, now + 60_000L)
        c.set(Calendar.HOUR_OF_DAY, 3)
        c.set(Calendar.MINUTE, 5)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        if (c.timeInMillis < now + 60_000L) c.add(Calendar.DAY_OF_YEAR, 1)
        try {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, c.timeInMillis, pi(ctx))
        } catch (e: Exception) {
        }
    }

    fun isDue(ctx: Context): Boolean {
        val cfg = AppSettings(ctx)
        return cfg.autoBackupOn && System.currentTimeMillis() - cfg.lastAutoBackupMs >= WEEK_MS
    }

    /** Called when the app opens: catches up if the alarm was missed. */
    fun runIfDue(ctx: Context) {
        val app = ctx.applicationContext
        if (!isDue(app)) return
        Thread { run(app) }.start()
    }

    /** Blocking. Writes one backup and trims old ones. Returns a short message. */
    fun run(ctx: Context): String {
        val cfg = AppSettings(ctx)
        val now = System.currentTimeMillis()
        val name = PREFIX + java.text.SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(java.util.Date(now)) + ".zip"
        val msg = try {
            val tree = cfg.autoBackupUri
            if (tree.isNotEmpty()) toTree(ctx, Uri.parse(tree), name) else toAppFolder(ctx, name)
        } catch (e: Exception) {
            "Automatic backup failed: " + (e.message ?: e.javaClass.simpleName)
        }
        if (!msg.startsWith("Automatic backup failed")) cfg.lastAutoBackupMs = now
        cfg.lastAutoBackupNote = msg
        Diag.log("Auto backup: $msg")
        return msg
    }

    private fun toTree(ctx: Context, tree: Uri, name: String): String {
        val cr = ctx.contentResolver
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
        val doc = DocumentsContract.createDocument(cr, parent, "application/zip", name)
            ?: return "Automatic backup failed: could not create a file in the chosen folder. Choose the folder again."
        val r = Backup.export(ctx, doc)
        if (r != "Backup saved") return "Automatic backup failed: $r"
        // keep the newest few
        val kids = ArrayList<Pair<String, String>>()
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, rootId)
        cr.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
            while (it.moveToNext()) {
                val n = it.getString(1) ?: continue
                if (n.startsWith(PREFIX) && n.endsWith(".zip")) kids.add(Pair(n, it.getString(0)))
            }
        }
        kids.sortByDescending { it.first }
        for (k in kids.drop(KEEP)) {
            try {
                DocumentsContract.deleteDocument(cr, DocumentsContract.buildDocumentUriUsingTree(tree, k.second))
            } catch (e: Exception) {
            }
        }
        return "Automatic backup saved: $name"
    }

    private fun toAppFolder(ctx: Context, name: String): String {
        val dir = ctx.getExternalFilesDir("backups") ?: File(ctx.filesDir, "backups")
        dir.mkdirs()
        val f = File(dir, name)
        val r = Backup.export(ctx, Uri.fromFile(f))
        if (r != "Backup saved") return "Automatic backup failed: $r"
        dir.listFiles { x -> x.name.startsWith(PREFIX) }?.sortedByDescending { it.name }?.drop(KEEP)?.forEach { it.delete() }
        return "Automatic backup saved in the app's own folder: $name"
    }

    fun folderLabel(ctx: Context): String {
        val t = AppSettings(ctx).autoBackupUri
        if (t.isEmpty()) return "the app's own folder (lost if the app is uninstalled)"
        return try {
            DocumentsContract.getTreeDocumentId(Uri.parse(t)).substringAfter(':').ifEmpty { "phone storage" }
        } catch (e: Exception) {
            "chosen folder"
        }
    }
}
