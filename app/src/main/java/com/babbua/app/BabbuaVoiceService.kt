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
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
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
    private var irManager: ConsumerIrManager? = null
    private var tts: TextToSpeech? = null
    private var isTtsReady = false
    private var isSpeaking = false
    private val mainHandler = Handler(Looper.getMainLooper())

    private val wakeWords = listOf(
        "babbua", "babua", "babuwa", "babuaah", "babu a", "baba", "babu",
        "बबुआ", "बबुवा", "बाबू"
    )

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

    private val irCodes: Map<String, Long> = mapOf(
        "power" to 0xE0E040BFL, "mute" to 0xE0E0F00FL,
        "vol_up" to 0xE0E0E01FL, "vol_down" to 0xE0E0D02FL,
        "ch_up" to 0xE0E048B7L, "ch_down" to 0xE0E008F7L,
        "play" to 0xE0E0E21DL, "pause" to 0xE0E052ADL,
        "stop" to 0xE0E0629DL, "forward" to 0xE0E012EDL, "rewind" to 0xE0E0A25DL,
        "home" to 0xE0E09E61L, "source" to 0xE0E0807FL, "menu" to 0xE0E058A7L,
        "up" to 0xE0E006F9L, "down" to 0xE0E08679L, "left" to 0xE0E0A659L, "right" to 0xE0E046B9L,
        "ok" to 0xE0E016E9L, "back" to 0xE0E01AE5L, "exit" to 0xE0E0B44BL,
        "search" to 0xE0E0CE31L, "guide" to 0xE0E0F20DL, "info" to 0xE0E0F807L,
        "0" to 0xE0E08877L, "1" to 0xE0E020DFL, "2" to 0xE0E0A05FL, "3" to 0xE0E0609FL,
        "4" to 0xE0E010EFL, "5" to 0xE0E0906FL, "6" to 0xE0E050AFL, "7" to 0xE0E030CFL,
        "8" to 0xE0E0B04FL, "9" to 0xE0E0708FL
    )

    override fun onCreate() {
        super.onCreate()
        irManager = getSystemService(Context.CONSUMER_IR_SERVICE) as? ConsumerIrManager
        createNotificationChannel()
        initTextToSpeech()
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
            val notification = buildNotification("Listening in background for \"Babbua\"...")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIF_ID, notification)
            }
            if (!SamsungWifiRemote.isConnected && SamsungWifiRemote.getTvIp(this).isNotEmpty()) {
                SamsungWifiRemote.connect(this)
            }
            setupAndStartRecognizer()
            broadcastUpdate("—", "Active — say \"Babbua\" + command")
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

        if (matchedWake == null) {
            broadcastUpdate(chosenText, "Ignored — say \"Babbua\" first")
            return
        }

        val lower = chosenText.lowercase().trim()
        val cmd = lower.substringAfter(matchedWake).trim()

        // 1. Voice Typing
        if (cmd.startsWith("type ") || cmd.startsWith("likho ") || cmd.startsWith("write ")) {
            val textToType = cmd.substringAfter(" ").trim()
            if (textToType.isNotEmpty()) {
                val ok = SamsungWifiRemote.sendText(textToType)
                broadcastUpdate(chosenText, if (ok) "Typed: \"$textToType\"" else "Connect TV Wi-Fi for typing")
                speakReply(if (ok) "Typing $textToType" else "Please connect TV Wi-Fi first")
                return
            }
        }

        // 2. YouTube Shorts Navigation (Next Short = DOWN, Previous Short = UP)
        if (cmd.contains("short")) {
            if (containsAny(cmd, "next", "agla", "aage", "niche", "neeche")) {
                val via = sendHybridKey("down", 1)
                broadcastUpdate(chosenText, "Next Short ($via)")
                speakReply("Agla short")
                return
            }
            if (containsAny(cmd, "previous", "pichla", "peeche", "piche", "upar")) {
                val via = sendHybridKey("up", 1)
                broadcastUpdate(chosenText, "Previous Short ($via)")
                speakReply("Pichla short")
                return
            }
        }

        // 3. Direct Streaming Apps
        if (cmd.contains("youtube") || cmd.contains("यूट्यूब")) {
            val ok = SamsungWifiRemote.launchApp("111299001912")
            if (!ok) sendHybridKey("home", 1)
            broadcastUpdate(chosenText, if (ok) "Opened YouTube" else "Wi-Fi not connected (Sent Home)")
            speakReply(if (ok) "YouTube khol raha hoon" else "Smart Hub khol raha hoon")
            return
        }
        if (cmd.contains("netflix")) {
            val ok = SamsungWifiRemote.launchApp("11101200001")
            broadcastUpdate(chosenText, if (ok) "Opened Netflix" else "Connect TV Wi-Fi for Netflix")
            speakReply(if (ok) "Netflix khol raha hoon" else "TV Wi-Fi connect karo")
            return
        }
        if (cmd.contains("prime")) {
            val ok = SamsungWifiRemote.launchApp("3201512006785")
            broadcastUpdate(chosenText, if (ok) "Opened Prime Video" else "Connect TV Wi-Fi for Prime")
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
            broadcastUpdate(chosenText, "Sent Channel: $number")
            speakReply("Channel $number laga raha hoon")
            return
        }

        // 5. Volume Up / Down (1 to 100) — Fixed Hindi "ghatao / ghata / kam"
        val volRepeat = (number ?: 1).coerceIn(1, 100)
        if (containsAny(cmd, "volume down", "sound down", "quieter", "ghata", "ghatao", "ghatado", "kam", "dheere", "halka", "low")) {
            val via = sendHybridKey("vol_down", volRepeat, 110L)
            broadcastUpdate(chosenText, "Volume DOWN x$volRepeat ($via)")
            speakReply("Aawaz kam kar raha hoon")
            return
        }
        if (containsAny(cmd, "volume up", "sound up", "louder", "badha", "bada", "badhao", "badao", "tez", "zyada", "jyada")) {
            val via = sendHybridKey("vol_up", volRepeat, 110L)
            broadcastUpdate(chosenText, "Volume UP x$volRepeat ($via)")
            speakReply("Aawaz badha raha hoon")
            return
        }

        // 6. All Other Remote Keys + D-Pad + "Kholo" as OK
        val key = when {
            containsAny(cmd, "power", "turn on", "turn off", "switch on", "switch off", "tv on", "tv off", "band", "chalu", "on karo", "off karo") -> "power"
            containsAny(cmd, "mute", "unmute", "chup", "silent", "awaz band", "aawaz band") -> "mute"
            containsAny(cmd, "pause", "rok", "ruko", "stop karo") -> "pause"
            containsAny(cmd, "play", "resume", "chalao", "chala do", "start") -> "play"
            containsAny(cmd, "stop") -> "stop"
            containsAny(cmd, "skip", "forward", "aage karo", "aage badhao", "bhagao", "fast forward") -> "forward"
            containsAny(cmd, "rewind", "peeche karo", "piche karo", "wapas") -> "rewind"
            containsAny(cmd, "channel up", "next channel", "agla channel", "channel badlo", "channel change", "next") -> "ch_up"
            containsAny(cmd, "channel down", "previous channel", "pichla channel", "previous") -> "ch_down"
            containsAny(cmd, "search", "dhund", "khojo") -> "search"
            containsAny(cmd, "home", "smart hub", "apps") -> "home"
            containsAny(cmd, "source", "hdmi", "input", "av") -> "source"
            containsAny(cmd, "menu", "setting", "settings") -> "menu"
            containsAny(cmd, "guide") -> "guide"
            containsAny(cmd, "info") -> "info"
            // D-Pad Navigation
            containsAny(cmd, "upar jao", "upar", "up") -> "up"
            containsAny(cmd, "neeche jao", "niche jao", "neeche", "niche", "down") -> "down"
            containsAny(cmd, "left me", "left", "baye", "baaye") -> "left"
            containsAny(cmd, "right me", "right", "daye", "daaye") -> "right"
            // OK Button (includes "kholo" / "open")
            containsAny(cmd, "kholo", "open", "ok", "select", "enter", "click", "theek") -> "ok"
            containsAny(cmd, "back", "return", "piche jao", "peeche jao") -> "back"
            containsAny(cmd, "exit", "bahar", "hatao") -> "exit"
            else -> null
        }

        if (key == null) {
            broadcastUpdate(chosenText, "Heard \"Babbua\", unknown: \"$cmd\"")
            speakReply("Samajh nahi aaya")
            return
        }

        val repeatCount = (number ?: 1).coerceIn(1, 20)
        val via = sendHybridKey(key, repeatCount)
        val label = key.replace("_", " ").uppercase()
        broadcastUpdate(chosenText, "Sent $label" + (if (repeatCount > 1) " x$repeatCount" else "") + " ($via)")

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

    private fun sendHybridKey(key: String, repeatCount: Int, gapMs: Long = 160L): String {
        val useWifi = SamsungWifiRemote.isConnected && wifiKeys.containsKey(key)
        val useIr = irManager?.hasIrEmitter() == true && irCodes.containsKey(key)

        if (!useWifi && !useIr) return "Connect Wi-Fi or use IR phone"

        for (i in 0 until repeatCount) {
            mainHandler.postDelayed({
                if (useWifi) {
                    SamsungWifiRemote.sendKey(wifiKeys[key]!!)
                } else if (useIr) {
                    try {
                        irManager?.transmit(38000, encodeSamsung32(irCodes[key]!!))
                    } catch (_: Exception) {}
                }
            }, i * gapMs)
        }
        return if (useWifi) "Wi-Fi" else "IR"
    }

    private fun sendChannelNumber(digits: String) {
        var delay = 0L
        for (ch in digits) {
            val k = ch.toString()
            mainHandler.postDelayed({ sendHybridKey(k, 1) }, delay)
            delay += 250L
        }
        mainHandler.postDelayed({ sendHybridKey("ok", 1) }, delay + 150L)
    }

    private fun encodeSamsung32(hexCode: Long): IntArray {
        val pattern = ArrayList<Int>(68)
        pattern.add(4500)
        pattern.add(4500)
        for (i in 31 downTo 0) {
            pattern.add(560)
            pattern.add(if (((hexCode shr i) and 1L) == 1L) 1690 else 560)
        }
        pattern.add(560)
        return pattern.toIntArray()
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
        speechRecognizer?.destroy()
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
