package com.babbua.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.ConsumerIrManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat

class BabbuaVoiceService : Service() {

    companion object {
        const val ACTION_START = "com.babbua.app.START"
        const val ACTION_STOP = "com.babbua.app.STOP"
        const val ACTION_UI_UPDATE = "com.babbua.app.UI_UPDATE"
        const val EXTRA_RUNNING = "running"
        const val EXTRA_HEARD = "heard"
        const val EXTRA_ACTION = "action"

        var isRunning = false
        private const val CHANNEL_ID = "babbua_voice_channel"
        private const val NOTIF_ID = 1001
    }

    private var speechRecognizer: SpeechRecognizer? = null
    private var irManager: ConsumerIrManager? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private val wakeWords = listOf("babbua", "babua", "babuwa", "babuaah", "बबुआ", "बबुवा")

    // Verified Samsung 32-bit IR Hex Codes (38 kHz)
    private val samsungCodes: Map<String, Long> = mapOf(
        "power" to 0xE0E040BFL,
        "power_on" to 0xE0E09966L,
        "power_off" to 0xE0E019E6L,
        "mute" to 0xE0E0F00FL,
        "vol_up" to 0xE0E0E01FL,
        "vol_down" to 0xE0E0D02FL,
        "ch_up" to 0xE0E048B7L,
        "ch_down" to 0xE0E008F7L,
        "play" to 0xE0E0E21DL,
        "pause" to 0xE0E052ADL,
        "stop" to 0xE0E0629DL,
        "forward" to 0xE0E012EDL,
        "rewind" to 0xE0E0A25DL,
        "home" to 0xE0E09E61L,
        "source" to 0xE0E0807FL,
        "menu" to 0xE0E058A7L,
        "up" to 0xE0E006F9L,
        "down" to 0xE0E08679L,
        "left" to 0xE0E0A659L,
        "right" to 0xE0E046B9L,
        "ok" to 0xE0E016E9L,
        "back" to 0xE0E01AE5L,
        "exit" to 0xE0E0B44BL,
        "search" to 0xE0E0CE31L
    )

    override fun onCreate() {
        super.onCreate()
        irManager = getSystemService(Context.CONSUMER_IR_SERVICE) as? ConsumerIrManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopServiceCleanly()
            return START_NOT_STICKY
        }

        if (!isRunning) {
            isRunning = true
            val notification = buildNotification("Listening in background for \"Babbua\"...")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIF_ID, notification)
            }
            setupAndStartRecognizer()
            broadcastUpdate("—", "Active in background — say \"Babbua\" + command")
        }

        return START_STICKY
    }

    private fun setupAndStartRecognizer() {
        mainHandler.post {
            speechRecognizer?.destroy()
            if (!SpeechRecognizer.isRecognitionAvailable(this)) return@post

            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
            speechRecognizer?.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}

                override fun onError(error: Int) {
                    if (isRunning) {
                        mainHandler.postDelayed({ startListeningCycle() }, 400)
                    }
                }

                override fun onResults(results: Bundle?) {
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!text.isNullOrBlank()) {
                        handleSpokenText(text)
                    }
                    if (isRunning) {
                        mainHandler.postDelayed({ startListeningCycle() }, 250)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!text.isNullOrBlank()) {
                        broadcastUpdate(text, null)
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            startListeningCycle()
        }
    }

    private fun startListeningCycle() {
        if (!isRunning) return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }
        try {
            speechRecognizer?.startListening(intent)
        } catch (_: Exception) {
            mainHandler.postDelayed({ startListeningCycle() }, 800)
        }
    }

    private fun handleSpokenText(rawText: String) {
        val lower = rawText.lowercase().trim()
        val matchedWake = wakeWords.firstOrNull { lower.contains(it) }

        if (matchedWake == null) {
            broadcastUpdate(rawText, "Ignored — say \"Babbua\" first")
            return
        }

        val cmd = lower.substringAfter(matchedWake).trim()
        val repeatCount = Regex("\\d+").find(cmd)?.value?.toIntOrNull()?.coerceIn(1, 12) ?: 1

        val key = when {
            "turn on" in cmd || "chalu" in cmd || "switch on" in cmd -> "power_on"
            "turn off" in cmd || "band" in cmd || "switch off" in cmd -> "power_off"
            "power" in cmd -> "power"
            "mute" in cmd || "unmute" in cmd || "chup" in cmd -> "mute"
            "volume up" in cmd || "louder" in cmd || "awaz badha" in cmd || "badha" in cmd -> "vol_up"
            "volume down" in cmd || "quieter" in cmd || "awaz kam" in cmd || "kam" in cmd -> "vol_down"
            "pause" in cmd || "rok" in cmd -> "pause"
            "play" in cmd || "resume" in cmd -> "play"
            "stop" in cmd -> "stop"
            "skip" in cmd || "next" in cmd || "forward" in cmd || "aage" in cmd -> "forward"
            "previous" in cmd || "rewind" in cmd || "peeche" in cmd -> "rewind"
            "channel up" in cmd -> "ch_up"
            "channel down" in cmd -> "ch_down"
            "search" in cmd || "dhund" in cmd -> "search"
            "home" in cmd || "smart hub" in cmd -> "home"
            "source" in cmd || "hdmi" in cmd || "input" in cmd -> "source"
            "menu" in cmd || "settings" in cmd -> "menu"
            "up" in cmd || "upar" in cmd -> "up"
            "down" in cmd || "niche" in cmd -> "down"
            "left" in cmd -> "left"
            "right" in cmd -> "right"
            "ok" in cmd || "select" in cmd || "enter" in cmd -> "ok"
            "back" in cmd || "return" in cmd -> "back"
            "exit" in cmd -> "exit"
            else -> null
        }

        if (key == null) {
            broadcastUpdate(rawText, "Heard \"Babbua\", unknown command: \"$cmd\"")
            return
        }

        val sent = transmitSamsung(key, repeatCount)
        val label = key.replace("_", " ").uppercase()
        val status = if (sent) {
            "Sent to Samsung TV: $label" + if (repeatCount > 1) " x$repeatCount" else ""
        } else {
            "Matched $label (No IR Blaster found)"
        }
        broadcastUpdate(rawText, status)
    }

    // Samsung 32-bit Protocol Encoder: 4500us ON, 4500us OFF header; 560/1690 for 1; 560/560 for 0
    private fun encodeSamsung32(hexCode: Long): IntArray {
        val pattern = ArrayList<Int>(68)
        pattern.add(4500)
        pattern.add(4500)
        for (i in 31 downTo 0) {
            pattern.add(560)
            val bit = (hexCode shr i) and 1L
            pattern.add(if (bit == 1L) 1690 else 560)
        }
        pattern.add(560)
        return pattern.toIntArray()
    }

    private fun transmitSamsung(key: String, repeatCount: Int): Boolean {
        val manager = irManager ?: return false
        if (!manager.hasIrEmitter()) return false
        val hex = samsungCodes[key] ?: return false
        val pattern = encodeSamsung32(hex)

        for (i in 0 until repeatCount) {
            mainHandler.postDelayed({
                try {
                    manager.transmit(38000, pattern)
                } catch (_: Exception) {}
            }, i * 160L)
        }
        return true
    }

    private fun broadcastUpdate(heard: String?, action: String?) {
        val intent = Intent(ACTION_UI_UPDATE).apply {
            setPackage(packageName)
            putExtra(EXTRA_RUNNING, isRunning)
            if (heard != null) putExtra(EXTRA_HEARD, heard)
            if (action != null) putExtra(EXTRA_ACTION, action)
        }
        sendBroadcast(intent)
    }

    private fun stopServiceCleanly() {
        isRunning = false
        mainHandler.removeCallbacksAndMessages(null)
        speechRecognizer?.stopListening()
        speechRecognizer?.destroy()
        speechRecognizer = null
        broadcastUpdate("—", "Microphone closed")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Babbua Voice Remote",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, openAppIntent, PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Babbua Voice Remote Active")
            .setContentText(contentText)
            .setSmallIcon(R.drawable.app_logo)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        isRunning = false
        speechRecognizer?.destroy()
        super.onDestroy()
    }
}
