package com.riderhelper.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Checks the GitHub "latest" release and installs the APK the build made. Nothing is sent about you. */
object Updater {
    const val REPO = "dmk6091/RiderHelper"

    data class Info(val code: Int, val name: String, val url: String, val sizeMb: Double)

    fun installedCode(c: Context): Int = try {
        val p = c.packageManager.getPackageInfo(c.packageName, 0)
        if (android.os.Build.VERSION.SDK_INT >= 28) p.longVersionCode.toInt() else @Suppress("DEPRECATION") p.versionCode
    } catch (e: Exception) { 0 }

    fun installedName(c: Context): String = try {
        c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "?"
    } catch (e: Exception) { "?" }

    /** Blocking. Returns null when there is no release yet. Throws on network trouble. */
    fun latest(): Info? {
        val con = URL("https://api.github.com/repos/$REPO/releases/tags/latest").openConnection() as HttpURLConnection
        con.connectTimeout = 15000; con.readTimeout = 20000
        con.setRequestProperty("Accept", "application/vnd.github+json")
        if (con.responseCode == 404) return null
        val j = JSONObject(con.inputStream.bufferedReader().use { it.readText() })
        val body = j.optString("body")
        val code = Regex("versionCode=(\\d+)").find(body)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        val name = Regex("versionName=(\\S+)").find(body)?.groupValues?.get(1) ?: "?"
        val assets = j.optJSONArray("assets") ?: return null
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.optString("name").endsWith(".apk"))
                return Info(code, name, a.getString("browser_download_url"), a.optLong("size") / 1048576.0)
        }
        return null
    }

    /** Blocking. Downloads to private storage and returns the file. */
    fun download(c: Context, info: Info, progress: (Int) -> Unit): File {
        val dir = File(c.filesDir, "update"); dir.mkdirs()
        val out = File(dir, "app.apk")
        val tmp = File(dir, "app.part")
        val con = URL(info.url).openConnection() as HttpURLConnection
        con.connectTimeout = 15000; con.readTimeout = 30000
        con.instanceFollowRedirects = true
        val total = con.contentLengthLong
        con.inputStream.use { ins ->
            tmp.outputStream().use { os ->
                val buf = ByteArray(65536); var done = 0L; var last = -1
                while (true) {
                    val n = ins.read(buf); if (n < 0) break
                    os.write(buf, 0, n); done += n
                    if (total > 0) { val p = (done * 100 / total).toInt(); if (p != last) { last = p; progress(p) } }
                }
            }
        }
        if (tmp.length() < 100000) { tmp.delete(); throw java.io.IOException("Download incomplete") }
        out.delete(); tmp.renameTo(out)
        return out
    }

    fun canInstall(c: Context): Boolean =
        android.os.Build.VERSION.SDK_INT < 26 || c.packageManager.canRequestPackageInstalls()

    fun openInstaller(c: Context, apk: File) {
        val uri = FileProvider.getUriForFile(c, c.packageName + ".files", apk)
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        c.startActivity(i)
    }

    fun allowIntent(c: Context): Intent =
        Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + c.packageName))
}
