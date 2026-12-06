package app.wakepanel

import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Minimal LG webOS (SSAP) client.
 *
 * Main socket:  wss://TV:3001 (falls back to ws://TV:3000 for older firmware)
 * Input socket: path returned by getPointerInputSocket, used for remote buttons.
 */
class LgTv(private val prefs: Prefs, private val onStatus: (String) -> Unit) {

    private val main = Handler(Looper.getMainLooper())
    private val client: OkHttpClient = buildClient()

    private var ws: WebSocket? = null
    private var inputWs: WebSocket? = null
    private var inputReady = false
    private var connecting = false
    private var registered = false
    private var signedManifest = true
    private var nextId = 1
    private val callbacks = HashMap<String, (JSONObject) -> Unit>()
    private val pendingRequests = ArrayList<Triple<String, JSONObject?, ((JSONObject) -> Unit)?>>()
    private val pendingInput = ArrayList<String>()

    val isConnected: Boolean
        get() = synchronized(this) { registered }

    // ---- connection -------------------------------------------------------

    fun connect() = connect(plain = false)

    @Synchronized
    private fun connect(plain: Boolean) {
        val ip = prefs.tvIp
        if (ip.isBlank() || ((connecting || registered) && !plain)) return
        connecting = true
        signedManifest = true
        val url = if (plain) "ws://$ip:3000" else "wss://$ip:3001"
        if (!plain) status("TV: connecting…")
        ws = client.newWebSocket(Request.Builder().url(url).build(), MainListener(plain))
    }

    @Synchronized
    fun disconnect() {
        main.removeCallbacks(pollRunnable)
        ws?.close(1000, null)
        reset()
    }

    /** After a Wake-on-LAN, keep trying to connect while the TV boots. */
    fun pollConnect(attempts: Int = 12) {
        main.removeCallbacks(pollRunnable)
        pollLeft = attempts
        main.postDelayed(pollRunnable, 2500)
    }

    private var pollLeft = 0
    private val pollRunnable = object : Runnable {
        override fun run() {
            if (isConnected || pollLeft-- <= 0) return
            connect()
            main.postDelayed(this, 2500)
        }
    }

    private fun reset() {
        ws = null
        inputWs?.cancel()
        inputWs = null
        inputReady = false
        connecting = false
        registered = false
        callbacks.clear()
        pendingRequests.clear()
        pendingInput.clear()
    }

    private inner class MainListener(private val plain: Boolean) : WebSocketListener() {
        private var opened = false

        override fun onOpen(webSocket: WebSocket, response: Response) {
            synchronized(this@LgTv) {
                if (webSocket !== ws) return
                opened = true
            }
            webSocket.send(registrationMessage().toString())
        }

        override fun onMessage(webSocket: WebSocket, text: String) = handleMessage(webSocket, text)

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            var tryPlain = false
            synchronized(this@LgTv) {
                if (webSocket !== ws) return
                tryPlain = !opened && !plain
                reset()
            }
            if (tryPlain) connect(plain = true) else status("TV: offline")
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            synchronized(this@LgTv) {
                if (webSocket !== ws) return
                reset()
            }
            status("TV: disconnected")
        }
    }

    // ---- registration / messages ------------------------------------------

    private fun registrationMessage(): JSONObject {
        val payload = JSONObject(REGISTRATION_PAYLOAD)
        if (!signedManifest) {
            // Newer firmware rejects the old signature: send an unsigned manifest
            val manifest = payload.getJSONObject("manifest")
            manifest.remove("signatures")
            val signed = manifest.getJSONObject("signed")
            manifest.remove("signed")
            val perms = sortedSetOf<String>()
            for (arr in listOf(manifest.getJSONArray("permissions"), signed.getJSONArray("permissions"))) {
                for (i in 0 until arr.length()) perms.add(arr.getString(i))
            }
            manifest.put("permissions", JSONArray(perms.toList()))
        }
        val key = prefs.tvClientKey
        if (key.isNotBlank()) payload.put("client-key", key)
        return JSONObject().put("type", "register").put("id", "register_0").put("payload", payload)
    }

    private fun handleMessage(webSocket: WebSocket, text: String) {
        val msg = try { JSONObject(text) } catch (e: Exception) { return }
        val id = msg.optString("id")
        val type = msg.optString("type")
        val payload = msg.optJSONObject("payload") ?: JSONObject()

        if (id == "register_0") {
            when (type) {
                "error" -> {
                    val retryUnsigned = synchronized(this) {
                        if (webSocket !== ws) return
                        if (signedManifest) { signedManifest = false; true } else false
                    }
                    if (retryUnsigned) {
                        webSocket.send(registrationMessage().toString())
                    } else {
                        status("TV: pairing refused (${msg.optString("error")})")
                        webSocket.close(1000, null)
                    }
                }
                "response" -> if (payload.optString("pairingType") == "PROMPT") {
                    status("TV: accept the prompt on your TV")
                }
                "registered" -> onRegistered(webSocket, payload)
            }
            return
        }

        val cb = synchronized(this) { callbacks.remove(id) } ?: return
        main.post { cb(msg) }
    }

    private fun onRegistered(webSocket: WebSocket, payload: JSONObject) {
        val key = payload.optString("client-key")
        if (key.isNotBlank()) prefs.tvClientKey = key
        val queued: List<Triple<String, JSONObject?, ((JSONObject) -> Unit)?>>
        synchronized(this) {
            if (webSocket !== ws) return
            registered = true
            connecting = false
            queued = ArrayList(pendingRequests)
            pendingRequests.clear()
        }
        status("TV: connected")
        queued.forEach { (uri, p, cb) -> request(uri, p, cb) }
        openInputSocket()
        if (prefs.tvMac.isBlank()) fetchMac()
    }

    // ---- commands -----------------------------------------------------------

    fun request(uri: String, payload: JSONObject? = null, cb: ((JSONObject) -> Unit)? = null) {
        var needConnect = false
        synchronized(this) {
            val socket = ws
            if (!registered || socket == null) {
                if (pendingRequests.size < 10) pendingRequests.add(Triple(uri, payload, cb))
                needConnect = true
            } else {
                val id = "req_${nextId++}"
                if (cb != null) callbacks[id] = cb
                val msg = JSONObject().put("type", "request").put("id", id).put("uri", uri)
                if (payload != null) msg.put("payload", payload)
                socket.send(msg.toString())
            }
        }
        if (needConnect) connect()
    }

    /** Send a remote-control button (HOME, BACK, UP, ENTER, VOLUMEUP, MUTE, ...). */
    fun button(name: String) = input("type:button\nname:$name\n\n", queue = true)

    /** Pointer (the TV's on-screen cursor). Moves and scrolls are dropped while connecting. */
    fun pointerMove(dx: Int, dy: Int) = input("type:move\ndx:$dx\ndy:$dy\ndown:0\n\n", queue = false)
    fun pointerClick() = input("type:click\n\n", queue = true)
    fun pointerScroll(dy: Int) = input("type:scroll\ndx:0\ndy:$dy\n\n", queue = false)

    /** Text into the focused field on the TV (on-screen keyboard open). */
    fun insertText(text: String) =
        request("ssap://com.webos.service.ime/insertText", JSONObject().put("text", text).put("replace", 0))
    fun deleteChars(count: Int) =
        request("ssap://com.webos.service.ime/deleteCharacters", JSONObject().put("count", count))
    fun sendEnter() = request("ssap://com.webos.service.ime/sendEnterKey")

    private fun input(msg: String, queue: Boolean) {
        var needConnect = false
        var needInput = false
        synchronized(this) {
            val s = inputWs
            if (s != null && inputReady) {
                s.send(msg)
                return
            }
            if (queue && pendingInput.size < 10) pendingInput.add(msg)
            if (!registered) needConnect = true else if (inputWs == null) needInput = true
        }
        if (needConnect) connect()
        if (needInput) openInputSocket()
    }

    fun powerOff() = request("ssap://system/turnOff")

    fun hdmi(n: Int) = request("ssap://tv/switchInput", JSONObject().put("inputId", "HDMI_$n"))

    private fun openInputSocket() {
        request("ssap://com.webos.service.networkinput/getPointerInputSocket") { resp ->
            val path = resp.optJSONObject("payload")?.optString("socketPath").orEmpty()
            if (path.isNotBlank()) {
                synchronized(this) {
                    if (registered && inputWs == null) {
                        inputWs = client.newWebSocket(Request.Builder().url(path).build(), InputListener())
                    }
                }
            }
        }
    }

    private inner class InputListener : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            synchronized(this@LgTv) {
                if (webSocket !== inputWs) return
                inputReady = true
                pendingInput.forEach { webSocket.send(it) }
                pendingInput.clear()
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = dropped(webSocket)
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = dropped(webSocket)

        private fun dropped(webSocket: WebSocket) {
            synchronized(this@LgTv) {
                if (webSocket === inputWs) {
                    inputWs = null
                    inputReady = false
                }
            }
        }
    }

    /** Ask the TV for its MAC so the user only has to type the IP. */
    private fun fetchMac() {
        request("ssap://com.webos.service.connectionmanager/getinfo") { resp ->
            val p = resp.optJSONObject("payload") ?: return@request
            val wired = p.optJSONObject("wiredInfo")
            val wifi = p.optJSONObject("wifiInfo")
            val wiredMac = wired?.optString("macAddress").orEmpty()
            val wifiMac = wifi?.optString("macAddress").orEmpty()
            val mac = when {
                wired?.optString("state") == "connected" -> wiredMac
                wifi?.optString("state") == "connected" -> wifiMac
                else -> wiredMac.ifBlank { wifiMac }
            }
            if (!mac.isNullOrBlank()) prefs.tvMac = mac
        }
    }

    private fun status(s: String) = main.post { onStatus(s) }

    private fun buildClient(): OkHttpClient {
        // webOS uses a self-signed certificate, so accept any certificate (LAN only).
        val trustAll = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
        }
        val ssl = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(trustAll), SecureRandom())
        }
        return OkHttpClient.Builder()
            .sslSocketFactory(ssl.socketFactory, trustAll)
            .hostnameVerifier { _, _ -> true }
            .connectTimeout(4, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }

    companion object {
        // Same registration payload used by Home Assistant's aiowebostv library.
        private const val REGISTRATION_PAYLOAD = """
{
  "forcePairing": false,
  "pairingType": "PROMPT",
  "manifest": {
    "appVersion": "1.1",
    "manifestVersion": 1,
    "permissions": [
      "LAUNCH", "LAUNCH_WEBAPP", "APP_TO_APP", "CLOSE", "TEST_OPEN", "TEST_PROTECTED",
      "CONTROL_AUDIO", "CONTROL_DISPLAY", "CONTROL_INPUT_JOYSTICK",
      "CONTROL_INPUT_MEDIA_RECORDING", "CONTROL_INPUT_MEDIA_PLAYBACK", "CONTROL_INPUT_TV",
      "CONTROL_POWER", "CONTROL_TV_SCREEN", "READ_APP_STATUS", "READ_CURRENT_CHANNEL",
      "READ_INPUT_DEVICE_LIST", "READ_NETWORK_STATE", "READ_RUNNING_APPS",
      "READ_TV_CHANNEL_LIST", "WRITE_NOTIFICATION_TOAST", "READ_POWER_STATE",
      "READ_COUNTRY_INFO", "CONTROL_INPUT_TEXT", "CONTROL_MOUSE_AND_KEYBOARD",
      "READ_INSTALLED_APPS", "READ_SETTINGS"
    ],
    "signatures": [{
      "signature": "eyJhbGdvcml0aG0iOiJSU0EtU0hBMjU2Iiwia2V5SWQiOiJ0ZXN0LXNpZ25pbmctY2VydCIsInNpZ25hdHVyZVZlcnNpb24iOjF9.hrVRgjCwXVvE2OOSpDZ58hR+59aFNwYDyjQgKk3auukd7pcegmE2CzPCa0bJ0ZsRAcKkCTJrWo5iDzNhMBWRyaMOv5zWSrthlf7G128qvIlpMT0YNY+n/FaOHE73uLrS/g7swl3/qH/BGFG2Hu4RlL48eb3lLKqTt2xKHdCs6Cd4RMfJPYnzgvI4BNrFUKsjkcu+WD4OO2A27Pq1n50cMchmcaXadJhGrOqH5YmHdOCj5NSHzJYrsW0HPlpuAx/ECMeIZYDh6RMqaFM2DXzdKX9NmmyqzJ3o/0lkk/N97gfVRLW5hA29yeAwaCViZNCP8iC9aO0q9fQojoa7NQnAtw==",
      "signatureVersion": 1
    }],
    "signed": {
      "appId": "com.lge.test",
      "created": "20140509",
      "localizedAppNames": {"": "LG Remote App", "ko-KR": "리모컨 앱", "zxx-XX": "ЛГ Rэмotэ AПП"},
      "localizedVendorNames": {"": "LG Electronics"},
      "permissions": [
        "TEST_SECURE", "CONTROL_INPUT_TEXT", "CONTROL_MOUSE_AND_KEYBOARD", "READ_INSTALLED_APPS",
        "READ_LGE_SDX", "READ_NOTIFICATIONS", "SEARCH", "WRITE_SETTINGS", "WRITE_NOTIFICATION_ALERT",
        "CONTROL_POWER", "READ_CURRENT_CHANNEL", "READ_RUNNING_APPS", "READ_UPDATE_INFO",
        "UPDATE_FROM_REMOTE_APP", "READ_LGE_TV_INPUT_EVENTS", "READ_TV_CURRENT_TIME"
      ],
      "serial": "2f930e2d2cfe083771f68e4fe7bb07",
      "vendorId": "com.lge"
    }
  }
}
"""
    }
}
