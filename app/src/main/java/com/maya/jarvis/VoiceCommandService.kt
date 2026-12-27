package com.maya.jarvis

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat
import java.text.Normalizer
import java.util.Locale

class VoiceCommandService : Service(), RecognitionListener {
    private var recognizer: SpeechRecognizer? = null
    private var listening = false
    private var restarting = false
    private val restartHandler = android.os.Handler(mainLooper)
    private val restartTask = Runnable {
        restarting = false
        if (listening) {
            try { recognizer?.cancel() } catch (_: Exception) {}
            startRecognition()
        }
    }
    private var wakeArmedUntil = 0L
    private var cpuWakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onCreate() { super.onCreate(); createChannel() }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopListeningNow(); stopSelf(); return START_NOT_STICKY }
        if (intent?.action == ACTION_START || intent == null) {
            val notification = buildNotification()
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION_ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            else startForeground(NOTIFICATION_ID, notification)
            listening = true
            try {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                if (cpuWakeLock == null) cpuWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MAYA:VoiceWakeLock").apply { setReferenceCounted(false) }
                if (cpuWakeLock?.isHeld != true) cpuWakeLock?.acquire()
            } catch (_: Exception) {}
            MainActivity.deliverStatus("listening")
            startRecognition()
        }
        return START_STICKY
    }

    private fun startRecognition() {
        if (!listening || restarting) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { updateNotification("Speech recognition service unavailable"); stopSelf(); return }
        try {
            if (recognizer == null) { recognizer = SpeechRecognizer.createSpeechRecognizer(this); recognizer?.setRecognitionListener(this) }
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "hi-IN")
                putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, false)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            }
            recognizer?.startListening(i)
        } catch (_: Exception) { scheduleRestart(1800) }
    }

    override fun onReadyForSpeech(params: android.os.Bundle?) { updateNotification("Listening • say Hey Maya") }
    override fun onBeginningOfSpeech() { updateNotification("Hearing your voice…") }
    override fun onRmsChanged(rmsdB: Float) {}
    override fun onBufferReceived(buffer: ByteArray?) {}
    override fun onEndOfSpeech() { updateNotification("Processing voice…") }
    override fun onError(error: Int) { scheduleRestart(if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 1600 else 900) }
    override fun onResults(results: android.os.Bundle?) {
        val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
        val phrase = list.firstOrNull()?.trim().orEmpty()
        if (phrase.isNotBlank()) processPhrase(phrase)
        scheduleRestart(650)
    }
    override fun onPartialResults(partialResults: android.os.Bundle?) {}
    override fun onEvent(eventType: Int, params: android.os.Bundle?) {}

    private fun processPhrase(original: String) {
        val text = normalize(original)
        val wake = listOf("hey maya", "hai maya", "hi maya", "hey maia", "hello maya", "हे माया", "हाय माया", "ए माया", "माया सुनो", "माया")
        val found = wake.firstOrNull { text.contains(normalize(it)) }
        var command = text
        if (found != null) {
            wakeArmedUntil = System.currentTimeMillis() + 12000
            command = text.replace(normalize(found), "").trim()
        }
        val isAppCommand = Regex("(khol|kholo|open|launch|chalao|चलाओ|खोलो|खोल|ओपन)").containsMatchIn(command)
        if (command.isBlank()) { updateNotification("Yes boss • listening for command"); return }
        if (found != null || System.currentTimeMillis() < wakeArmedUntil || isAppCommand) {
            if (isAppCommand && launchRequestedApp(command)) {
                wakeArmedUntil = 0L
                updateNotification("App opened • listening again")
                return
            }
            if (found != null || System.currentTimeMillis() < wakeArmedUntil) {
                MainActivity.deliverVoice(command)
                wakeArmedUntil = 0L
                updateNotification("Command received • listening again")
            }
        }
    }

    private fun launchRequestedApp(phrase: String): Boolean {
        val cleaned = phrase.replace(Regex("(?i)(please|open|launch|kholo|kholna|khol|chalao|start|app|चलाओ|खोलो|खोल|ओपन)"), " ").trim()
        val target = normalize(cleaned)
        if (target.isBlank()) return false
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val matches = packageManager.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        val hit = matches.mapNotNull { ri ->
            val label = normalize(ri.loadLabel(packageManager).toString())
            val pkg = ri.activityInfo.packageName
            val aliases = when {
                pkg == "com.google.android.youtube" -> listOf("youtube", "you tube", "यूट्यूब")
                pkg == "com.whatsapp" -> listOf("whatsapp", "whats app", "व्हाट्सएप", "व्हाट्सऐप")
                pkg == "com.instagram.android" -> listOf("instagram", "insta")
                pkg == "com.facebook.katana" -> listOf("facebook", "fb")
                else -> listOf(label)
            }
            val score = aliases.maxOfOrNull { a -> if (target == a) 100 else if (target.contains(a) || a.contains(target)) 70 else 0 } ?: 0
            if (score > 0) Triple(score, pkg, ri.activityInfo.name) else null
        }.maxByOrNull { it.first }
        if (hit != null) {
            val launch = packageManager.getLaunchIntentForPackage(hit.second) ?: intent.setClassName(hit.second, hit.third)
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return try { startActivity(launch); true } catch (_: Exception) { false }
        }
        return false
    }

    private fun normalize(s: String): String = Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "").replace(Regex("[^\\p{L}\\p{N} ]"), " ").replace(Regex("\\s+"), " ").trim()

    private fun scheduleRestart(delay: Long) {
        if (!listening) return
        restartHandler.removeCallbacks(restartTask)
        restarting = true
        restartHandler.postDelayed(restartTask, delay)
    }

    private fun stopListeningNow() {
        listening = false
        restartHandler.removeCallbacks(restartTask)
        restarting = false
        try { recognizer?.cancel(); recognizer?.destroy() } catch (_: Exception) {}
        recognizer = null
        try { if (cpuWakeLock?.isHeld == true) cpuWakeLock?.release() } catch (_: Exception) {}
        cpuWakeLock = null
        MainActivity.deliverStatus("stopped")
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true)
    }
    override fun onDestroy() { stopListeningNow(); super.onDestroy() }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val c = NotificationChannel(CHANNEL_ID, "MAYA Voice Assistant", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(c)
        }
    }
    private fun buildNotification(): Notification {
        val stop = PendingIntent.getService(this, 2, Intent(this, VoiceCommandService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 3, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_ID).setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("MAYA JARVIS is listening").setContentText("Say Hey Maya, then your command")
            .setContentIntent(open).setOngoing(true).addAction(android.R.drawable.ic_media_pause, "Stop listening", stop).build()
    }
    private fun updateNotification(text: String) {
        val n = NotificationCompat.Builder(this, CHANNEL_ID).setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("MAYA JARVIS").setContentText(text).setOngoing(true).build()
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, n)
    }

    companion object {
        const val ACTION_START = "com.maya.jarvis.START_VOICE"
        const val ACTION_STOP = "com.maya.jarvis.STOP_VOICE"
        private const val CHANNEL_ID = "maya_voice_assistant"
        private const val NOTIFICATION_ID = 1207
    }
}
