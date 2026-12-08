package com.babbua.app

import android.content.Context
import android.util.Base64
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.IOException
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

object SamsungWifiRemote {

    private const val PREFS = "babbua_prefs"
    private const val KEY_IP = "tv_ip"
    private const val KEY_TOKEN = "tv_token"

    private var webSocket: WebSocket? = null
    private var currentIp: String = ""

    @Volatile
    var isConnected: Boolean = false
        private set

    var onStatusChange: ((Boolean, String) -> Unit)? = null

    private val client: OkHttpClient by lazy {
        val trustAllCerts = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
        })
        val sslContext = SSLContext.getInstance("TLS")
        sslContext.init(null, trustAllCerts, SecureRandom())

        OkHttpClient.Builder()
            .sslSocketFactory(sslContext.socketFactory, trustAllCerts[0] as X509TrustManager)
            .hostnameVerifier { _, _ -> true }
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }

    fun saveTvIp(context: Context, ip: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_IP, ip.trim()).apply()
    }

    fun getTvIp(context: Context): String {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_IP, "") ?: ""
    }

    private fun saveToken(context: Context, token: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_TOKEN, token).apply()
    }

    private fun getToken(context: Context): String {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_TOKEN, "") ?: ""
    }

    fun connect(context: Context, ipOverride: String? = null) {
        val ip = (ipOverride ?: getTvIp(context)).trim()
        if (ip.isEmpty()) {
            onStatusChange?.invoke(false, "Enter TV IP first")
            return
        }
        currentIp = ip
        saveTvIp(context, ip)
        disconnect()

        val appNameB64 = Base64.encodeToString("Babbua".toByteArray(), Base64.NO_WRAP)
        val token = getToken(context)
        val tokenParam = if (token.isNotEmpty()) "&token=$token" else ""
        val url = "wss://$ip:8002/api/v2/channels/samsung.remote.control?name=$appNameB64$tokenParam"

        onStatusChange?.invoke(false, "Connecting to $ip...")

        val request = Request.Builder().url(url).build()
        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                isConnected = true
                onStatusChange?.invoke(true, "Wi-Fi Connected (Check TV for Allow popup)")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val json = JSONObject(text)
                    val event = json.optString("event")
                    if (event == "ms.channel.connect") {
                        val data = json.optJSONObject("data")
                        val newToken = data?.optString("token")
                        if (!newToken.isNullOrEmpty()) {
                            saveToken(context, newToken)
                        }
                        isConnected = true
                        onStatusChange?.invoke(true, "Samsung TV Connected!")
                    }
                } catch (_: Exception) {}
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                isConnected = false
                onStatusChange?.invoke(false, "Wi-Fi failed: ${t.message ?: "Check TV IP & Wi-Fi"}")
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                isConnected = false
                onStatusChange?.invoke(false, "Wi-Fi Disconnected")
            }
        })
    }

    fun disconnect() {
        try {
            webSocket?.close(1000, "Closed")
        } catch (_: Exception) {}
        webSocket = null
        isConnected = false
    }

    fun sendKey(samsungKey: String): Boolean {
        val ws = webSocket ?: return false
        if (!isConnected) return false
        val payload = JSONObject().apply {
            put("method", "ms.remote.control")
            put("params", JSONObject().apply {
                put("Cmd", "Click")
                put("DataOfCmd", samsungKey)
                put("Option", "false")
                put("TypeOfRemote", "SendRemoteKey")
            })
        }
        return ws.send(payload.toString())
    }

    // Uses both Samsung REST API (port 8001) + WebSocket for reliable app launch
    fun launchApp(appId: String): Boolean {
        var triggered = false

        if (currentIp.isNotEmpty()) {
            val restUrl = "http://$currentIp:8001/api/v2/applications/$appId"
            val req = Request.Builder()
                .url(restUrl)
                .post("".toRequestBody(null))
                .build()
            client.newCall(req).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {}
                override fun onResponse(call: Call, response: Response) {
                    response.close()
                }
            })
            triggered = true
        }

        val ws = webSocket
        if (ws != null && isConnected) {
            val payload = JSONObject().apply {
                put("method", "ms.channel.emit")
                put("params", JSONObject().apply {
                    put("event", "ed.apps.launch")
                    put("to", "host")
                    put("data", JSONObject().apply {
                        put("appId", appId)
                        put("action_type", "NATIVE_LAUNCH")
                    })
                })
            }
            ws.send(payload.toString())
            triggered = true
        }

        return triggered
    }

    fun sendText(text: String): Boolean {
        val ws = webSocket ?: return false
        if (!isConnected) return false
        val b64 = Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

        val inputPayload = JSONObject().apply {
            put("method", "ms.remote.control")
            put("params", JSONObject().apply {
                put("Cmd", b64)
                put("DataOfCmd", "base64")
                put("TypeOfRemote", "SendInputString")
            })
        }
        val sent = ws.send(inputPayload.toString())

        val endPayload = JSONObject().apply {
            put("method", "ms.remote.control")
            put("params", JSONObject().apply {
                put("TypeOfRemote", "SendInputEnd")
            })
        }
        ws.send(endPayload.toString())
        return sent
    }
}
