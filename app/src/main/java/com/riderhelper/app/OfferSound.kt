package com.riderhelper.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Says a new offer aloud and plays a soft chime for a green one. Off by default (Settings > Offer sound).
 * It only plays sound. It never touches Choice.
 */
class OfferSound(private val ctx: Context) {

    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending: String? = null
    private val main = Handler(Looper.getMainLooper())
    private var focus: AudioFocusRequest? = null

    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    fun onOffer(cfg: AppSettings, o: Offer, style: Style, home: Boolean) {
        val green = style == Style.GOOD
        if (cfg.chimeGreenOn && green) chime()
        if (cfg.speakOffersOn && (green || !cfg.speakGreenOnly)) {
            if (cfg.speakBtOnly && !headsetConnected()) return
            speak(text(o, style, home))
        }
    }

    /** "Green offer. 95 rupees. 6.2 kilometres. 15.3 rupees per kilometre." */
    fun text(o: Offer, style: Style, home: Boolean): String {
        val word = when (style) {
            Style.GOOD -> "Green"
            Style.OK -> "Yellow"
            Style.BAD -> "Red"
            else -> "New"
        }
        return String.format(
            Locale.US, "%s offer. %d rupees. %.1f kilometres. %.1f rupees per kilometre.",
            word, o.payout, o.totalKm, o.perKm
        ) + (if (home) " Toward home." else "")
    }

    /** True while the audio output is Bluetooth or a wired or USB headset. */
    fun headsetConnected(): Boolean {
        return try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val ok = setOf(
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_USB_HEADSET,
                26, 27 // BLE headset and BLE speaker (Android 12 and newer)
            )
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in ok }
        } catch (e: Exception) {
            false
        }
    }

    private fun chime() {
        try {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 35)
            tg.startTone(ToneGenerator.TONE_PROP_ACK, 180)
            main.postDelayed({ try { tg.release() } catch (e: Exception) { } }, 500)
        } catch (e: Exception) {
            Diag.log("Chime failed: " + e.message)
        }
    }

    private fun speak(s: String) {
        if (tts == null) {
            tts = TextToSpeech(ctx.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    val t = tts
                    if (t != null) {
                        val r = t.setLanguage(Locale("en", "IN"))
                        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) t.setLanguage(Locale.US)
                        t.setAudioAttributes(attrs)
                        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(id: String?) {}
                            override fun onDone(id: String?) { release() }
                            @Deprecated("Deprecated in Java")
                            override fun onError(id: String?) { release() }
                        })
                        ready = true
                        pending?.let { p -> pending = null; say(p) }
                    }
                } else {
                    Diag.log("Text to speech could not start (status $status)")
                }
            }
            pending = s
            return
        }
        if (ready) say(s) else pending = s
    }

    private fun say(s: String) {
        try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs).build()
            focus = req
            am.requestAudioFocus(req)
            tts?.speak(s, TextToSpeech.QUEUE_FLUSH, null, "offer")
        } catch (e: Exception) {
            Diag.log("Offer speech failed: " + e.message)
        }
    }

    private fun release() {
        try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            focus?.let { am.abandonAudioFocusRequest(it) }
            focus = null
        } catch (e: Exception) { }
    }

    fun shutdown() {
        try { tts?.stop(); tts?.shutdown() } catch (e: Exception) { }
        tts = null
        ready = false
        release()
    }
}
