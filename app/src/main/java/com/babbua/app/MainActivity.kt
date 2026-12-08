package com.babbua.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.ConsumerIrManager
import android.os.Build
import android.os.Bundle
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

    private val uiReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != BabbuaVoiceService.ACTION_UI_UPDATE) return
            val running = intent.getBooleanExtra(BabbuaVoiceService.EXTRA_RUNNING, false)
            val heard = intent.getStringExtra(BabbuaVoiceService.EXTRA_HEARD)
            val action = intent.getStringExtra(BabbuaVoiceService.EXTRA_ACTION)

            val h = if (heard != null) JSONObject.quote(heard) else "null"
            val a = if (action != null) JSONObject.quote(action) else "null"
            webView.post {
                webView.evaluateJavascript("window.onBabbuaUpdate($running, $h, $a);", null)
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.setBackgroundColor(Color.BLACK)
        irManager = getSystemService(Context.CONSUMER_IR_SERVICE) as? ConsumerIrManager

        SamsungWifiRemote.onStatusChange = { connected, msg ->
            val safeMsg = JSONObject.quote(msg)
            runOnUiThread {
                if (::webView.isInitialized) {
                    webView.evaluateJavascript("window.onWifiStatus($connected, $safeMsg);", null)
                }
            }
        }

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
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(BabbuaVoiceService.ACTION_UI_UPDATE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(uiReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(uiReceiver, filter)
        }
    }

    override fun onStop() {
        super.onStop()
        try { unregisterReceiver(uiReceiver) } catch (_: Exception) {}
    }

    private fun startVoiceServiceWithPermissions() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), 101)
            return
        }

        val serviceIntent = Intent(this, BabbuaVoiceService::class.java).apply {
            action = BabbuaVoiceService.ACTION_START
        }
        ContextCompat.startForegroundService(this, serviceIntent)
    }

    private fun stopVoiceService() {
        val serviceIntent = Intent(this, BabbuaVoiceService::class.java).apply {
            action = BabbuaVoiceService.ACTION_STOP
        }
        startService(serviceIntent)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 101 && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startVoiceServiceWithPermissions()
        } else {
            webView.post {
                webView.evaluateJavascript("window.onBabbuaUpdate(false, null, \"Microphone permission required\");", null)
            }
        }
    }

    inner class BabbuaBridge {
        @JavascriptInterface
        fun hasIrEmitter(): Boolean = irManager?.hasIrEmitter() == true

        @JavascriptInterface
        fun isServiceRunning(): Boolean = BabbuaVoiceService.isRunning

        @JavascriptInterface
        fun isWifiConnected(): Boolean = SamsungWifiRemote.isConnected

        @JavascriptInterface
        fun getTvIp(): String = SamsungWifiRemote.getTvIp(this@MainActivity)

        @JavascriptInterface
        fun connectWifi(ip: String) {
            SamsungWifiRemote.connect(this@MainActivity, ip)
        }

        @JavascriptInterface
        fun startService() {
            runOnUiThread { startVoiceServiceWithPermissions() }
        }

        @JavascriptInterface
        fun closeService() {
            runOnUiThread { stopVoiceService() }
        }
    }
}
