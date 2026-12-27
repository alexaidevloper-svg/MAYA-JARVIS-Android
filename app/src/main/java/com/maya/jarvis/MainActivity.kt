package com.maya.jarvis

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : Activity() {
    private lateinit var web: WebView
    private val requestAudio = 4101
    private val requestOverlay = 4102
    private var startAfterPermission = false
    private var nativeTts: TextToSpeech? = null
    private var nativeTtsReady = false

    inner class AndroidBridge {
        @JavascriptInterface fun startListening() { runOnUiThread { beginVoiceService() } }
        @JavascriptInterface fun stopListening() { runOnUiThread { stopService(Intent(this@MainActivity, VoiceCommandService::class.java)) } }
        @JavascriptInterface fun openOverlaySettings() { runOnUiThread { requestOverlayPermission() } }
        @JavascriptInterface fun speakNative(text: String, rate: Float, pitch: Float, id: String) {
            runOnUiThread { speakNativeText(text, rate, pitch, id) }
        }
        @JavascriptInterface fun stopNativeSpeech() {
            runOnUiThread { nativeTts?.stop() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.allowFileAccess = true
        web.settings.allowContentAccess = false
        web.webViewClient = WebViewClient()
        web.webChromeClient = WebChromeClient()
        web.addJavascriptInterface(AndroidBridge(), "AndroidBridge")
        setContentView(web)
        web.loadUrl("file:///android_asset/index.html")
        nativeTts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val tts = nativeTts ?: return@TextToSpeech
                val result = tts.setLanguage(Locale("hi", "IN"))
                if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts.setLanguage(Locale.US)
                }
                nativeTtsReady = true
            }
        }
        nativeTts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) { notifyTtsDone(id, true) }
            override fun onError(id: String?) { notifyTtsDone(id, false) }
        })
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 4103)
        } else if (!Settings.canDrawOverlays(this)) {
            // Floating Maya is optional and requires explicit Android overlay access.
            web.postDelayed({ requestOverlayPermission() }, 900)
        } else startOverlay()
    }

    private fun speakNativeText(text: String, rate: Float, pitch: Float, id: String) {
        if (!nativeTtsReady || nativeTts == null) {
            notifyTtsDone(id, false)
            return
        }
        nativeTts?.setSpeechRate(rate.coerceIn(0.75f, 1.3f))
        nativeTts?.setPitch(pitch.coerceIn(0.75f, 1.35f))
        nativeTts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
    }

    private fun notifyTtsDone(id: String?, success: Boolean) {
        if (id == null) return
        val safe = org.json.JSONObject.quote(id)
        runOnUiThread {
            if (::web.isInitialized) {
                web.evaluateJavascript("window.onNativeTtsDone && window.onNativeTtsDone($safe, $success);", null)
            }
        }
    }

    private fun requestOverlayPermission() {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            try { startActivityForResult(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")), requestOverlay) }
            catch (_: Exception) { Toast.makeText(this, "Allow Display over other apps for MAYA", Toast.LENGTH_LONG).show() }
        } else startOverlay()
    }

    private fun startOverlay() {
        if (Settings.canDrawOverlays(this)) {
            try { ContextCompat.startForegroundService(this, Intent(this, FloatingMayaService::class.java)) } catch (_: Exception) {}
        }
    }

    private fun beginVoiceService() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            startAfterPermission = true
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), requestAudio)
            return
        }
        val i = Intent(this, VoiceCommandService::class.java).setAction(VoiceCommandService.ACTION_START)
        try {
            ContextCompat.startForegroundService(this, i)
            Toast.makeText(this, "MAYA background listening started", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Voice start failed: ${e.javaClass.simpleName}: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == requestAudio && startAfterPermission) {
            startAfterPermission = false
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) beginVoiceService()
            else Toast.makeText(this, "Microphone permission is required", Toast.LENGTH_LONG).show()
        } else if (requestCode == 4103 && !Settings.canDrawOverlays(this)) {
            requestOverlayPermission()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == requestOverlay && Settings.canDrawOverlays(this)) startOverlay()
    }

    override fun onResume() { super.onResume(); if (::web.isInitialized) startOverlay() }
    override fun onDestroy() { nativeTts?.stop(); nativeTts?.shutdown(); nativeTts = null; if (::web.isInitialized) web.destroy(); super.onDestroy() }

    companion object {
        @Volatile var active: MainActivity? = null
        fun deliverVoice(text: String) {
            active?.runOnUiThread {
                val safe = org.json.JSONObject.quote(text)
                active?.web?.evaluateJavascript("window.onNativeVoiceResult && window.onNativeVoiceResult($safe);", null)
            }
        }
        fun deliverStatus(status: String) {
            active?.runOnUiThread { active?.web?.evaluateJavascript("window.onNativeVoiceStatus && window.onNativeVoiceStatus('${status}');", null) }
        }
    }
    override fun onStart() { super.onStart(); active = this }
    override fun onStop() { if (active === this) active = null; super.onStop() }
}
