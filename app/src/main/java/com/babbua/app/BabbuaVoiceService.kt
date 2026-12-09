package com.babbua.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.util.Locale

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
    private var audioManager: AudioManager? = null
    private var tts: TextToSpeech? = null
    private var isTtsReady = false
    private var isSpeaking = false
    private var isLockedMode = false
    private var isBluetoothScoStarted = false
    private val mainHandler = Handler(Looper.getMainLooper())

    private val wakeWords = listOf(
        "babbua", "babua", "babuwa", "babuaah", "babu a", "baba", "babu",
        "बबुआ", "बबुवा", "बाबू"
    )

    // Samsung Wi-Fi Key Codes (Tizen)
    private val wifiKeys: Map<String, String> = mapOf(
        "power" to "KEY_POWER",
        "mute" to "KEY_MUTE",
        "vol_up" to "KEY_VOLUP",
        "vol_down" to "KEY_VOLDOWN",
        "ch_up" to "KEY_CHUP",
        "ch_down" to "KEY_CHDOWN",
        "play" to "KEY_PLAY",
        "pause" to "KEY_PAUSE",
        "stop" to "KEY_STOP",
        "forward" to "KEY_FF",
        "rewind" to "KEY_REWIND",
        "home" to "KEY_HOME",
        "source" to "KEY_SOURCE",
        "menu" to "KEY_MENU",
        "up" to "KEY_UP",
        "down" to "KEY_DOWN",
        "left" to "KEY_LEFT",
        "right" to "KEY_RIGHT",
        "ok" to "KEY_ENTER",
        "back" to "KEY_RETURN",
        "exit" to "KEY_EXIT",
        "search" to "KEY_SEARCH",
        "guide" to "KEY_GUIDE",
        "info" to "KEY_INFO",
        "0" to "KEY_0", "1" to "KEY_1", "2" to "KEY_2", "3" to "KEY_3", "4" to "KEY_4",
        "5" to "KEY_5", "6" to "KEY_6", "7" to "KEY_7", "8" to "KEY_8", "9" to "KEY_9"
    )

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        createNotificationChannel()
        initTextToSpeech()
    }

    private fun hasBluetoothConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun enableBluetoothMicIfConnected() {
        val am = audioManager ?: return
        if (!hasBluetoothConnectPermission()) return

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val btDevice = am.availableCommunicationDevices.firstOrNull { device ->
                    device.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        device.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                }
                if (btDevice != null) {
                    am.setCommunicationDevice(btDevice)
                    isBluetoothScoStarted = true
                    return
                }
            }

            if (am.isBluetoothScoAvailableOffCall && !isBluetoothScoStarted) {
                am.startBluetoothSco()
                am.isBluetoothScoOn = true
                isBluetoothScoStarted = true
            }
        } catch (_: Exception) {
        }
    }

    private fun disableBluetoothMic() {
        val am = audioManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                am.clearCommunicationDevice()
            }
            if (isBluetoothScoStarted) {
                am.isBluetoothScoOn = false
                am.stopBluetoothSco()
                isBluetoothScoStarted = false
            }
        } catch (_: Exception) {
        }
    }

    private fun initTextToSpeech() {
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val res = tts?.setLanguage(Locale("en", "IN"))
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.setLanguage(Locale.US)
                }
                tts?.setSpeechRate(1.05f)
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) { isSpeaking = true }
                    override fun onDone(utteranceId: String?) {
                        isSpeaking = false
                        if (isRunning) mainHandler.postDelayed({ startListeningCycle() }, 200)
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        isSpeaking = false
                        if (isRunning) mainHandler.postDelayed({ startListeningCycle() }, 200)
                    }
                })
                isTtsReady = true
            }
        }
    }

    private fun speakReply(message: String) {
        if (!isTtsReady) return
        mainHandler.post {
            isSpeaking = true
            try { speechRecognizer?.stopListening() } catch (_: Exception) {}
            tts?.speak(message, TextToSpeech.QUEUE_FLUSH, null, "babbua_reply")
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopServiceCleanly()
            return START_NOT_STICKY
        }

        if (!isRunning) {
            isRunning = true
            isLockedMode = false
            enableBluetoothMicIfConnected()

            val notification = buildNotification("Listening via Mic / Bluetooth (Wi-Fi)...")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIF_ID, notification)
            }
            if (!SamsungWifiRemote.isConnected && SamsungWifiRemote.getTvIp(this).isNotEmpty()) {
                SamsungWifiRemote.connect(this)
            }
            setupAndStartRecognizer()
            broadcastUpdate("—", "Active (Mic + BT Ready) — say \"Babbua\" + command")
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
                    if (isRunning && !isSpeaking) mainHandler.postDelayed({ startListeningCycle() }, 300)
                }

                override fun onResults(results: Bundle?) {
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    if (!matches.isNullOrEmpty()) handleSpokenMatches(matches)
                    if (isRunning && !isSpeaking) mainHandler.postDelayed({ startListeningCycle() }, 200)
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!text.isNullOrBlank()) broadcastUpdate(text, null)
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            startListeningCycle()
        }
    }

    private fun startListeningCycle() {
        if (!isRunning || isSpeaking) return
        enableBluetoothMicIfConnected()
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
        }
        try {
            speechRecognizer?.startListening(intent)
        } catch (_: Exception) {
            mainHandler.postDelayed({ startListeningCycle() }, 600)
        }
    }

    private fun handleSpokenMatches(matches: List<String>) {
        var chosenText = matches[0]
        var matchedWake: String? = null

        for (candidate in matches) {
            val lower = candidate.lowercase().trim()
            val found = wakeWords.firstOrNull { lower.contains(it) }
            if (found != null) {
                chosenText = candidate
                matchedWake = found
                break
            }
        }

        if (!isLockedMode && matchedWake == null) {
            broadcastUpdate(chosenText, "Ignored — say \"Babbua\" first")
            return
        }

        val lower = chosenText.lowercase().trim()
        val cmd = if (matchedWake != null) {
            lower.substringAfter(matchedWake).trim()
        } else {
            lower
        }

        // 0. Lock / Unlock Mode Toggle
        if (containsAny(cmd, "unlock", "anlok", "un lock")) {
            isLockedMode = false
            broadcastUpdate(chosenText, "Unlocked — ab \"Babbua\" bolna padega")
            speakReply("Unlock kar diya")
            return
        }
        if (cmd == "lock" || containsAny(cmd, "lock karo", "lock kardo", "lok")) {
            isLockedMode = true
            broadcastUpdate(chosenText, "Locked — ab bina \"Babbua\" bole command do")
            speakReply("Lock kar diya, ab seedha command do")
            return
        }

        // 1. Voice Typing
        if (cmd.startsWith("type ") || cmd.startsWith("likho ") || cmd.startsWith("write ")) {
            val textToType = cmd.substringAfter(" ").trim()
            if (textToType.isNotEmpty()) {
                val ok = SamsungWifiRemote.sendText(textToType)
                broadcastUpdate(chosenText, if (ok) "Typed: \"$textToType\"" else "Connect TV Wi-Fi first")
                speakReply(if (ok) "Typing $textToType" else "TV Wi-Fi connect karo")
                return
            }
        }

        // 2. YouTube Shorts Navigation ("next" = DOWN, "previous" = UP)
        if (!cmd.contains("channel")) {
            if (cmd == "next" || containsAny(cmd, "next karo", "next kardo", "next short", "agla short", "short aage")) {
                val status = sendWifiKey("down", 1)
                broadcastUpdate(chosenText, "Next Short ($status)")
                speakReply("Next")
                return
            }
            if (cmd == "previous" || containsAny(cmd, "previous karo", "previous short", "pichla short", "short peeche")) {
                val status = sendWifiKey("up", 1)
                broadcastUpdate(chosenText, "Previous Short ($status)")
                speakReply("Previous")
                return
            }
        }

        // 3. Direct Streaming Apps
        if (cmd.contains("youtube") || cmd.contains("यूट्यूब")) {
            val ok = SamsungWifiRemote.launchApp("111299001912")
            broadcastUpdate(chosenText, if (ok) "Opened YouTube (Wi-Fi)" else "Connect TV Wi-Fi first")
            speakReply(if (ok) "YouTube khol raha hoon" else "TV Wi-Fi connect karo")
            return
        }
        if (cmd.contains("netflix")) {
            val ok = SamsungWifiRemote.launchApp("11101200001")
            broadcastUpdate(chosenText, if (ok) "Opened Netflix (Wi-Fi)" else "Connect TV Wi-Fi first")
            speakReply(if (ok) "Netflix khol raha hoon" else "TV Wi-Fi connect karo")
            return
        }
        if (cmd.contains("prime")) {
            val ok = SamsungWifiRemote.launchApp("3201512006785")
            broadcastUpdate(chosenText, if (ok) "Opened Prime Video (Wi-Fi)" else "Connect TV Wi-Fi first")
            speakReply(if (ok) "Prime Video khol raha hoon" else "TV Wi-Fi connect karo")
            return
        }

        val number = extractNumber(cmd)

        // 4. Direct Channel Number
        if ((cmd.contains("channel") || cmd.contains("number") || cmd.contains("lagao") || cmd.contains("laga")) &&
            number != null &&
            !cmd.contains("up") && !cmd.contains("down") && !cmd.contains("next") && !cmd.contains("change") && !cmd.contains("badlo")
        ) {
            sendChannelNumber(number.toString())
            broadcastUpdate(chosenText, "Sent Channel: $number (Wi-Fi)")
            speakReply("Channel $number laga raha hoon")
            return
        }

        // 5. Volume Up / Down (1 to 100)
        val volRepeat = (number ?: 1).coerceIn(1, 100)
        if (containsAny(cmd, "volume down", "sound down", "quieter", "ghata", "ghatao", "ghatado", "kam", "dheere", "halka", "low")) {
            val status = sendWifiKey("vol_down", volRepeat, 110L)
            broadcastUpdate(chosenText, "Volume DOWN x$volRepeat ($status)")
            speakReply("Aawaz kam kar raha hoon")
            return
        }
        if (containsAny(cmd, "volume up", "sound up", "louder", "badha", "bada", "badhao", "badao", "tez", "zyada", "jyada")) {
            val status = sendWifiKey("vol_up", volRepeat, 110L)
            broadcastUpdate(chosenText, "Volume UP x$volRepeat ($status)")
            speakReply("Aawaz badha raha hoon")
            return
        }

        // 6. All Other Remote Keys + D-Pad + Aage / Peeche / Upar / Neeche + Kholo + Undo
        val key = when {
            containsAny(cmd, "power", "turn on", "turn off", "switch on", "switch off", "tv on", "tv off", "band", "chalu", "on karo", "off karo") -> "power"
            containsAny(cmd, "mute", "unmute", "chup", "silent", "awaz band", "aawaz band") -> "mute"
            containsAny(cmd, "pause", "rok", "ruko", "stop karo") -> "pause"
            containsAny(cmd, "play", "resume", "chalao", "chala do", "start") -> "play"
            containsAny(cmd, "stop") -> "stop"
            containsAny(cmd, "skip", "forward", "aage", "bhagao", "fast forward") -> "forward"
            containsAny(cmd, "rewind", "peeche", "piche", "wapas") -> "rewind"
            containsAny(cmd, "channel up", "next channel", "agla channel", "channel badlo", "channel change") -> "ch_up"
            containsAny(cmd, "channel down", "previous channel", "pichla channel") -> "ch_down"
            containsAny(cmd, "search", "dhund", "khojo") -> "search"
            containsAny(cmd, "home", "smart hub", "apps") -> "home"
            containsAny(cmd, "source", "hdmi", "input", "av") -> "source"
            containsAny(cmd, "menu", "setting", "settings") -> "menu"
            containsAny(cmd, "guide") -> "guide"
            containsAny(cmd, "info") -> "info"
            containsAny(cmd, "upar", "up") -> "up"
            containsAny(cmd, "neeche", "niche", "down") -> "down"
            containsAny(cmd, "left", "baye", "baaye") -> "left"
            containsAny(cmd, "right", "daye", "daaye") -> "right"
            containsAny(cmd, "kholo", "open", "ok", "select", "enter", "click", "theek") -> "ok"
            containsAny(cmd, "back", "return", "undo", "piche jao") -> "back"
            containsAny(cmd, "exit", "bahar", "hatao") -> "exit"
            else -> null
        }

        if (key == null) {
            if (!isLockedMode) {
                broadcastUpdate(chosenText, "Heard \"Babbua\", unknown: \"$cmd\"")
                speakReply("Samajh nahi aaya")
            } else {
                broadcastUpdate(chosenText, "Locked — waiting for command...")
            }
            return
        }

        val repeatCount = (number ?: 1).coerceIn(1, 20)
        val status = sendWifiKey(key, repeatCount)
        val label = key.replace("_", " ").uppercase()
        broadcastUpdate(chosenText, "Sent $label" + (if (repeatCount > 1) " x$repeatCount" else "") + " ($status)")

        val spokenAck = when (key) {
            "power" -> "TV power button daba diya"
            "mute" -> "Mute kar diya"
            "pause" -> "Pause kar diya"
            "play" -> "Play kar diya"
            "forward" -> "Aage kar diya"
            "rewind" -> "Peeche kar diya"
            "ch_up" -> "Agla channel"
            "ch_down" -> "Pichla channel"
            "search" -> "Search khol raha hoon"
            "home" -> "Home screen"
            "up" -> "Upar"
            "down" -> "Neeche"
            "left" -> "Left"
            "right" -> "Right"
            "ok" -> "Khol diya"
            "back" -> "Back"
            else -> "Done"
        }
        speakReply(spokenAck)
    }

    private fun sendWifiKey(key: String, repeatCount: Int, gapMs: Long = 160L): String {
        if (!SamsungWifiRemote.isConnected) return "Connect Wi-Fi"
        val wifiKey = wifiKeys[key] ?: return "Unknown key"

        for (i in 0 until repeatCount) {
            mainHandler.postDelayed({
                SamsungWifiRemote.sendKey(wifiKey)
            }, i * gapMs)
        }
        return "Wi-Fi"
    }

    private fun sendChannelNumber(digits: String) {
        var delay = 0L
        for (ch in digits) {
            val k = ch.toString()
            mainHandler.postDelayed({ sendWifiKey(k, 1) }, delay)
            delay += 250L
        }
        mainHandler.postDelayed({ sendWifiKey("ok", 1) }, delay + 150L)
    }

    private fun containsAny(text: String, vararg keywords: String): Boolean = keywords.any { text.contains(it) }

    private fun extractNumber(cmd: String): Int? {
        Regex("\\d+").find(cmd)?.value?.toIntOrNull()?.let { return it }
        val wordMap = mapOf(
            "ek" to 1, "one" to 1, "do" to 2, "two" to 2, "teen" to 3, "three" to 3,
            "char" to 4, "four" to 4, "paanch" to 5, "panch" to 5, "five" to 5,
            "chhe" to 6, "six" to 6, "saat" to 7, "seven" to 7, "aath" to 8, "eight" to 8,
            "nau" to 9, "nine" to 9, "das" to 10, "ten" to 10, "bees" to 20, "twenty" to 20,
            "pachas" to 50, "fifty" to 50, "sau" to 100, "hundred" to 100
        )
        for ((word, value) in wordMap) {
            if (Regex("\\b$word\\b").containsMatchIn(cmd)) return value
        }
        return null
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
        isSpeaking = false
        isLockedMode = false
        disableBluetoothMic()
        mainHandler.removeCallbacksAndMessages(null)
        speechRecognizer?.stopListening()
        speechRecognizer?.destroy()
        speechRecognizer = null
        tts?.stop()
        broadcastUpdate("—", "Microphone closed")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Babbua Voice Remote", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(this, 0, openAppIntent, PendingIntent.FLAG_IMMUTABLE)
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
        isLockedMode = false
        disableBluetoothMic()
        speechRecognizer?.destroy()
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
