package com.babbua.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.ConsumerIrManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private var irManager: ConsumerIrManager? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var isListeningActive = false
    private val mainHandler = Handler(Looper.getMainLooper())

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Ensure root window is pure black immediately
        window.decorView.setBackgroundColor(Color.BLACK)
        irManager = getSystemService(Context.CONSUMER_IR_SERVICE) as? ConsumerIrManager

        webView = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = true
            webViewClient = WebViewClient()
            addJavascriptInterface(BabbuaBridge(), "BabbuaNative")
            loadUrl("file:///android_asset/index.html")
        }

        setContentView(webView)
        setupSpeechRecognizer()
    }

    private fun setupSpeechRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return

        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
        speechRecognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                sendStateToJs("listening")
            }

            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}

            override fun onError(error: Int) {
                if (isListeningActive) {
                    // Auto-restart listening seamlessly on timeout/no-match
                    mainHandler.postDelayed({ startNativeRecognition() }, 350)
                } else {
                    sendStateToJs("idle")
                }
            }

            override fun onResults(results: Bundle?) {
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                if (!matches.isNullOrEmpty()) {
                    sendSpeechToJs(matches[0], true)
                }
                if (isListeningActive) {
                    mainHandler.postDelayed({ startNativeRecognition() }, 250)
                } else {
                    sendStateToJs("idle")
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                if (!matches.isNullOrEmpty()) {
                    sendSpeechToJs(matches[0], false)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
    }

    private fun startNativeRecognition() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 101)
            return
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }
        speechRecognizer?.startListening(intent)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 101 && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            if (isListeningActive) startNativeRecognition()
        } else {
            isListeningActive = false
            sendStateToJs("permission_denied")
        }
    }

    private fun sendSpeechToJs(text: String, isFinal: Boolean) {
        val safeText = JSONObject.quote(text)
        mainHandler.post {
            webView.evaluateJavascript("window.onBabbuaSpeech($safeText, $isFinal);", null)
        }
    }

    private fun sendStateToJs(state: String) {
        val safeState = JSONObject.quote(state)
        mainHandler.post {
            webView.evaluateJavascript("window.onBabbuaState($safeState);", null)
        }
    }

    inner class BabbuaBridge {
        @JavascriptInterface
        fun hasIrEmitter(): Boolean {
            return irManager?.hasIrEmitter() == true
        }

        @JavascriptInterface
        fun transmit(frequency: Int, patternCsv: String): Boolean {
            val manager = irManager ?: return false
            if (!manager.hasIrEmitter()) return false
            return try {
                val pattern = patternCsv.split(",").map { it.trim().toInt() }.toIntArray()
                manager.transmit(frequency, pattern)
                true
            } catch (e: Exception) {
                false
            }
        }

        @JavascriptInterface
        fun startListening() {
            mainHandler.post {
                isListeningActive = true
                startNativeRecognition()
            }
        }

        @JavascriptInterface
        fun stopListening() {
            mainHandler.post {
                isListeningActive = false
                speechRecognizer?.stopListening()
                sendStateToJs("idle")
            }
        }
    }

    override fun onDestroy() {
        speechRecognizer?.destroy()
        super.onDestroy()
    }
}
