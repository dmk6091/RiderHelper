package com.riderhelper.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * While Bluetooth audio (a neckband) is connected, keeps the alarm, ring and notification volumes at or
 * below a cap. Delivery apps raise those volumes by themselves; this puts them back at once.
 * The levels from before are restored when the Bluetooth audio disconnects. Music volume is never touched.
 */
class VolumeGuard(private val ctx: Context, private val cfg: AppSettings) {
    private val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val h = Handler(Looper.getMainLooper())
    private val prefs = ctx.getSharedPreferences("volume_guard", Context.MODE_PRIVATE)
    private val streams = intArrayOf(AudioManager.STREAM_ALARM, AudioManager.STREAM_RING, AudioManager.STREAM_NOTIFICATION)
    private var btOn = false
    private var started = false
    private var clamps = 0

    private val tick = object : Runnable {
        override fun run() {
            check()
            if (started) h.postDelayed(this, if (btOn) 400L else 3000L)
        }
    }

    private val volReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) { if (btOn) clampAll() }
    }

    private val devCb = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) { check() }
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) { check() }
    }

    fun start() {
        if (started) return
        started = true
        try {
            val f = IntentFilter("android.media.VOLUME_CHANGED_ACTION")
            if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(volReceiver, f, Context.RECEIVER_EXPORTED)
            else ctx.registerReceiver(volReceiver, f)
        } catch (e: Exception) { Diag.log("Volume guard: no volume events (" + e.javaClass.simpleName + "), checking by timer") }
        try { am.registerAudioDeviceCallback(devCb, h) } catch (e: Exception) { }
        h.post(tick)
    }

    fun stop() {
        started = false
        h.removeCallbacksAndMessages(null)
        try { ctx.unregisterReceiver(volReceiver) } catch (e: Exception) { }
        try { am.unregisterAudioDeviceCallback(devCb) } catch (e: Exception) { }
        if (btOn) restore()
        btOn = false
    }

    private fun btConnected(): Boolean {
        val devs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        return devs.any {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (Build.VERSION.SDK_INT >= 31 && (it.type == AudioDeviceInfo.TYPE_BLE_HEADSET || it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
        }
    }

    private fun capIndex(s: Int): Int {
        val max = am.getStreamMaxVolume(s)
        val min = if (Build.VERSION.SDK_INT >= 28) am.getStreamMinVolume(s) else 0
        val pct = cfg.volCapPct.coerceIn(0, 100)
        return maxOf(min, Math.round(max * pct / 100f))
    }

    private fun check() {
        val on = cfg.volGuardOn && btConnected()
        if (on && !btOn) {
            btOn = true
            // remember the normal levels, then clamp
            for (s in streams) {
                val cur = am.getStreamVolume(s)
                if (cur > capIndex(s) || !prefs.contains("s$s")) prefs.edit().putInt("s$s", cur).apply()
            }
            Diag.log("Volume guard on: Bluetooth audio connected, cap " + cfg.volCapPct + "%")
            clampAll()
        } else if (!on && btOn) {
            btOn = false
            restore()
            Diag.log("Volume guard off: levels put back")
        } else if (on) clampAll()
    }

    private fun clampAll() {
        for (s in streams) {
            val cap = capIndex(s)
            if (am.getStreamVolume(s) > cap) {
                if (!set(s, cap)) continue
                clamps++
                if (clamps <= 20 || clamps % 25 == 0) Diag.log("Volume guard: pulled stream $s back to $cap (count $clamps)")
            }
        }
    }

    private fun restore() {
        for (s in streams) {
            if (!prefs.contains("s$s")) continue
            val saved = prefs.getInt("s$s", -1)
            // put back only if still at (or below) the cap: a level you set yourself is kept
            if (saved >= 0 && am.getStreamVolume(s) <= capIndex(s)) set(s, saved)
            prefs.edit().remove("s$s").apply()
        }
    }

    private fun set(s: Int, v: Int): Boolean {
        try {
            am.setStreamVolume(s, v, 0)
            if (am.getStreamVolume(s) == v) return true
        } catch (e: Exception) { }
        // ring/notification can be refused (Do Not Disturb rules): use root
        Thread {
            try {
                Runtime.getRuntime().exec(arrayOf("su", "-c", "cmd media_session volume --stream $s --set $v")).waitFor()
            } catch (e: Exception) { }
        }.start()
        return false
    }
}
