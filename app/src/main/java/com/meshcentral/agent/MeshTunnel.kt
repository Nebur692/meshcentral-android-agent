package com.meshcentral.agent

import android.annotation.SuppressLint
import android.os.CountDownTimer
import android.util.Base64
import android.util.Log
import android.view.KeyEvent
import okhttp3.*
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread
import kotlin.math.absoluteValue



@SuppressLint("CustomX509TrustManager")
class MeshTunnel(parent: MeshAgent, url: String, serverData: JSONObject) : WebSocketListener() {
    private var parent : MeshAgent = parent
    private var url:String = url
    private var serverData: JSONObject = serverData
    private var serverTlsCertHash: ByteArray? = null
    private var connectionTimer: CountDownTimer? = null
    var _webSocket: WebSocket? = null
    var state: Int = 0 // 0 = Disconnected, 1 = Connecting, 2 = Connected
    var usage: Int = 0 // 2 = Desktop, 5 = Files, 10 = File transfer
    private var tunnelOptions : JSONObject? = null
    private var files : FileProtocol? = null
    private var terminal : Terminal? = null
    private val rights = MeshRights(serverData.optLong("rights"))
    // What arrives while the person decides. / Lo que llega mientras la persona decide.
    private val early = ArrayList<ByteString>()
    @Volatile private var waiting = false
    private var highSurrogate: Char? = null
    private var modifiers = 0 // Shift, Ctrl and Alt held on the remote keyboard / Mayús, Ctrl y Alt pulsadas en el teclado remoto
    var userid : String? = null
    var guestname : String? = null
    var sessionUserName : String? = null // UserID + GuestName in Base64 if this is a shared session.
    var sessionUserName2 : String? = null // UserID/GuestName

    private val logTag = "MeshTunnel"

    fun Start() {
        val serverTlsCertHashHex = serverData.optString("servertlshash")
        serverTlsCertHash = parent.hexToByteArray(serverTlsCertHashHex)

        // Set the userid and request more data about this user
        guestname = serverData.optString("guestname")
        userid = serverData.optString("userid")
        if (userid != null) parent.sendUserImageRequest(userid!!)
        sessionUserName = userid
        sessionUserName2 = userid
        if ((userid != "") && (guestname != "")) {
            sessionUserName = userid + "/guest:" + Base64.encodeToString(guestname!!.toByteArray(), Base64.NO_WRAP)
            sessionUserName2 = "$userid/$guestname"
        }

        startSocket()
    }

    fun Stop() {
        stopSocket()
    }

    private fun getUnsafeOkHttpClient(): OkHttpClient {
        // Create a trust manager that does not validate certificate chains
        val trustAllCerts = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(
                    chain: Array<out X509Certificate>?,
                    authType: String?
            ) {
            }

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val certificate = chain?.firstOrNull() ?: throw CertificateException("Server sent no TLS certificate")
                val hash = MessageDigest.getInstance("SHA-384").digest(certificate.encoded).toHex()
                if ((serverTlsCertHash != null) && (hash.equals(serverTlsCertHash?.toHex()))) return
                if (hash.equals(parent.serverTlsCertHash?.toHex())) return
                Log.w(logTag, "The relay does not present the server certificate")
                throw CertificateException("Unexpected certificate")
            }

            override fun getAcceptedIssuers() = arrayOf<X509Certificate>()
        })

        // Install the special trust manager that records the certificate hash of the server
        val sslContext = SSLContext.getInstance("SSL")
        sslContext.init(null, trustAllCerts, java.security.SecureRandom())
        val sslSocketFactory = sslContext.socketFactory

        return Http.base.newBuilder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.MINUTES)
                .writeTimeout(60, TimeUnit.MINUTES)
                .hostnameVerifier ( hostnameVerifier = HostnameVerifier{ _, _ -> true })
                .sslSocketFactory(sslSocketFactory, trustAllCerts[0] as X509TrustManager)
                .build()
    }


    fun startSocket() {
        _webSocket = getUnsafeOkHttpClient().newWebSocket(
                Request.Builder().url(url).build(),
                this
        )
    }

    fun stopSocket() {
        // Disconnect and clean the relay socket
        if (_webSocket != null) {
            try {
                _webSocket?.close(NORMAL_CLOSURE_STATUS, null)
                _webSocket = null
            } catch (_: Exception) { }
        }
        // Clear the connection timer
        if (connectionTimer != null) {
            connectionTimer?.cancel()
            connectionTimer = null
        }
        files?.close()
        files = null
        terminal?.close()
        terminal = null
        state = 0
        // Remove the tunnel from the parent's list
        parent.removeTunnel(this) // Notify the parent that this tunnel is done

        // Check if there are no more remote desktop tunnels
        if ((usage == 2) && (g_ScreenCaptureService != null)) {
            g_ScreenCaptureService!!.checkNoMoreDesktopTunnels()
        }

        // Hide the cursor overlay when tunnel closes
        MeshInputAccessibilityService.instance?.hideCursor()
    }

    fun sendCtrlResponse(values: JSONObject?) {
        val json = JSONObject()
        json.put("ctrlChannel", "102938")
        values?.let {
            for (key in it.keys()) {
                json.put(key, it.get(key))
            }
        }
        if (_webSocket != null) { _webSocket?.send(json.toString()) }
    }

    private fun newFileProtocol() = FileProtocol(
        sendJson = { json -> _webSocket?.send(json.toString().toByteArray(Charsets.UTF_8).toByteString()) },
        sendBinary = { data -> _webSocket?.send(data) },
        sendText = { text -> _webSocket?.send(text) },
        logEvent = { id, args, msg -> parent.logServerEventEx(id, args, msg, serverData) },
        queued = { _webSocket?.queueSize() ?: 0L },
        onFault = { key, message, error -> fault(key, message, error) },
    )

    companion object {
        const val NORMAL_CLOSURE_STATUS = 1000
    }

    override fun onOpen(webSocket: WebSocket, response: Response) {
    }

    override fun onMessage(webSocket: WebSocket, text: String) {
        if (state == 0) {
            if ((text == "c") || (text == "cr")) { state = 1 }
            return
        }
        if (text.startsWith('{')) {
            try { control(JSONObject(text)) } catch (e: Exception) { Faults.report("sesion/abrir-detalle/contrato-roto", e) }
            return
        }
        if (state != 1) return
        val requested = text.toIntOrNull() ?: 0
        val expected = if (serverData.has("usage")) serverData.getInt("usage") else null
        if (!isTunnelUsageAllowed(expected, requested) || !rights.allows(requested)) {
            Log.w(logTag, "Tunnel refused: protocol $text, expected $expected")
            refuse()
            return
        }
        usage = requested
        waiting = true
        state = 2
        if (usage != 10) startConnectionTimer()
        askThenBegin()
    }

    // The control channel, beside the data. / El canal de control, aparte de los datos.
    private fun control(json: JSONObject) {
        when (json.optString("type")) {
            "options" -> if (state == 1) tunnelOptions = json
            "termsize" -> terminal?.size(json.optInt("cols"), json.optInt("rows"))
            "rtt", "ping" -> sendCtrlResponse(if (json.has("time")) json else JSONObject().put("type", "pong"))
            "lock" -> if ((state == 2) && !waiting && (usage == 2) && rights.input) {
                parent.logServerEventEx(53, null, "Locking remote user out of desktop", serverData)
                DeviceActions.lock()
            }
            "close" -> stopSocket()
        }
    }

    /** To the console of whoever opened the session. / A la consola de quien abrió la sesión. */
    fun fault(key: String, message: String, error: Throwable? = null) = parent.fault(key, message, serverData.optString("sessionid").ifEmpty { null }, error)

    /** Accepted and under way. / Aceptada y en marcha. */
    val active get() = (state == 2) && !waiting

    private fun refuse() {
        sendCtrlResponse(JSONObject().put("type", "console").put("msg", "denied").put("msgid", 2))
        stopSocket()
    }

    // The server's consent policy, as the official agent: notify 1 desktop, 2 terminal, 4 files; ask 8, 16, 32.
    // La política de consentimiento del servidor, como el agente oficial: avisar 1, 2, 4; preguntar 8, 16, 32.
    private fun askThenBegin() {
        val consent = serverData.optInt("consent") or (tunnelOptions?.optInt("consent") ?: 0) or (if (AgentSettings.askConsent) 8 or 16 or 32 else 0)
        val (kind, bit) = when (usage) { 1 -> Pair("Terminal", 2); 2 -> Pair("Desktop", 1); 5 -> Pair("Files", 4); else -> Pair("", 0) }
        val options = serverData.optJSONObject("soptions")
        val context = parent.host.context
        val user = serverData.optString("username")
        val name = serverData.optString("realname").ifEmpty { user }
        fun message(key: String, default: Int) = (options?.optString(key + kind) ?: "").ifEmpty { context.getString(default, "{0}") }
            .replace("{0}", name).replace("{1}", user)
        val go = {
            if ((consent and bit) != 0) parent.host.showToastMessage(message("notifyMsg", R.string.session_started))
            begin()
        }
        if ((consent and (bit shl 3)) == 0) { go(); return }
        sendCtrlResponse(JSONObject().put("type", "console").put("msg", "Waiting for user to grant access...").put("msgid", 1))
        val title = (options?.optString("consentTitle") ?: "").ifEmpty { context.getString(R.string.meshcentral) }
        Question.ask(context, title, message("consentMsg", R.string.session_requested)) { allowed ->
            thread {
                if (state != 2) return@thread // Gone while waiting. / Se fue mientras esperaba.
                if (allowed) { sendCtrlResponse(JSONObject().put("type", "console").put("msg", JSONObject.NULL).put("msgid", 0)); go() } else refuse()
            }
        }
    }

    private fun begin() {
        try {
            when (usage) {
                1 -> terminal = Terminal(
                    parent.host.context.filesDir.path,
                    tunnelOptions?.optInt("cols", 80)?.coerceIn(1, 1000) ?: 80, tunnelOptions?.optInt("rows", 25)?.coerceIn(1, 1000) ?: 25,
                    send = { _webSocket?.send(it) }, onEnd = { stopSocket() },
                )
                2 -> beginDesktop()
                5 -> files = newFileProtocol()
                10 -> {
                    files = newFileProtocol()
                    files?.transfer(tunnelOptions?.optString("file") ?: "") { }
                }
            }
        } catch (e: Exception) {
            fault("sesion/abrir-detalle/estado-imposible", "The session could not start.", e)
            refuse()
            return
        }
        synchronized(early) {
            early.forEach { received(it) }
            early.clear()
            waiting = false
        }
        parent.host.refreshInfo()
    }

    private fun beginDesktop() {
        if (g_ScreenCaptureService != null) {
            sendCtrlResponse(JSONObject().put("type", "console").put("msg", JSONObject.NULL).put("msgid", 0))
            updateDesktopDisplaySize()
            g_ScreenCaptureService?.requestDesktopRefresh() // The new viewer needs a whole frame. / Quien llega necesita la pantalla entera.
            return
        }
        if (!isProjectMediaAllowed(parent.host.context) && !ScreenCaptureService.screenshotsAvailable()) {
            sendCtrlResponse(JSONObject().put("type", "console").put("msg", "Waiting for user to grant access...").put("msgid", 1))
        }
        parent.host.startProjection()
    }

    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
        if (state != 2) return
        synchronized(early) {
            if (waiting) {
                if (early.size < 1000) early.add(bytes)
                return
            }
        }
        received(bytes)
    }

    private fun received(bytes: ByteString) {
        terminal?.let { it.write(bytes.toByteArray()); return }
        if (bytes.size < 2) return
        try {
            if (files?.onBinary(bytes) == true) {
                // Upload data, already written. / Datos de una subida, ya escritos.
            } else if (bytes[0].toInt() == 123) {
                val json = JSONObject(String(bytes.toByteArray(), Charsets.UTF_8))
                if (!json.has("ctrlChannel")) files?.onJson(json)
            } else {
                if (bytes.size < 2) return
                val cmd : Int = (bytes[0].toInt() shl 8) + bytes[1].toInt()
                val cmdsize : Int = (bytes[2].toInt() shl 8) + bytes[3].toInt()
                if (cmdsize != bytes.size) return
                if (usage == 2) processBinaryDesktopCmd(cmd, cmdsize, bytes) // Remote desktop
            }
        }
        catch (e: Exception) {
            Faults.report("sesion/abrir-detalle/contrato-roto", e)
        }
    }

    private fun processBinaryDesktopCmd(cmd : Int, cmdsize: Int, msg: ByteString) {
        if (BuildConfig.DEBUG) {
            Log.d(logTag, "desktop cmd=$cmd size=$cmdsize")
        }
        when (cmd) {
            1, 2, 85, 87 -> if (rights.input && (MeshInputAccessibilityService.instance?.asking != true)) { processInput(cmd, msg); g_ScreenCaptureService?.hurry() } // View only otherwise. / Si no, solo mirar.
            5 -> { // Remote Desktop Settings
                if (cmdsize < 6) return
                g_desktop_imageType = msg[4].toInt() // 1 = JPEG, 2 = PNG, 3 = TIFF, 4 = WebP. TIFF is not support on Android.
                g_desktop_compressionLevel = msg[5].toInt() // Value from 1 to 100
                if (cmdsize >= 8) { g_desktop_scalingLevel = (msg[6].toInt() shl 8).absoluteValue + msg[7].toInt().absoluteValue } // 1024 = 100%
                if (cmdsize >= 10) { g_desktop_frameRateLimiter = (msg[8].toInt() shl 8).absoluteValue + msg[9].toInt().absoluteValue }
                Log.d(logTag, "Desktop Settings, type=$g_desktop_imageType, comp=$g_desktop_compressionLevel, scale=$g_desktop_scalingLevel, rate=$g_desktop_frameRateLimiter")
                updateDesktopDisplaySize()
            }
            6 -> { // Refresh
                Log.d(logTag, "Desktop Refresh")
                g_ScreenCaptureService?.requestDesktopRefresh()
            }
            8 -> { // Pause
                // Nop
            }
            else -> {
                Log.d(logTag, "Unknown desktop binary command: $cmd, Size: ${msg.size}, Hex: ${msg.toByteArray().toHex()}")
            }
        }
    }

    private fun processInput(cmd: Int, msg: ByteString) = when (cmd) {
        1 -> handleLegacyKeyboardInput(msg)
        2 -> handleMouseInput(msg)
        85 -> handleUnicodeKeyboardInput(msg)
        else -> handleRemoteInputLock(msg)
    }

    private fun handleLegacyKeyboardInput(msg: ByteString) {
        val data = msg.toByteArray()
        val payloadOffset = 4
        if (data.size < payloadOffset + 2) {
            if (BuildConfig.DEBUG) {
                Log.d(logTag, "legacy key data too short (${data.size}) hex=${data.toHex()}")
            }
            return
        }
        val actionFlag = data[payloadOffset].toInt() and 0xFF
        val remoteCode = data[payloadOffset + 1].toInt() and 0xFF
        val action = when (actionFlag) {
            0, 3 -> KeyEvent.ACTION_DOWN
            1, 4 -> KeyEvent.ACTION_UP
            else -> return
        }
        val remoteChar = if (remoteCode in 32..126) " ('${remoteCode.toChar()}')" else ""
        if (BuildConfig.DEBUG) {
            Log.d(logTag, "legacy key raw remote=$remoteCode$remoteChar actionFlag=$actionFlag action=$action")
        }
        val mappedKey = mapRemoteKeyCode(remoteCode)
        if (mappedKey == null) {
            if (BuildConfig.DEBUG) {
                Log.d(logTag, "legacy key remote=$remoteCode unmapped action=$action")
            }
            return
        }
        val held = when (remoteCode) { 16 -> KeyEvent.META_SHIFT_ON; 17 -> KeyEvent.META_CTRL_ON; 18 -> KeyEvent.META_ALT_ON; else -> 0 }
        modifiers = if (action == KeyEvent.ACTION_DOWN) modifiers or held else modifiers and held.inv()
        val keyCode = mappedKey.first
        val meta = mappedKey.second or modifiers
        if (BuildConfig.DEBUG) {
            Log.d(logTag, "legacy key mapped keyCode=${KeyEvent.keyCodeToString(keyCode)}($keyCode) action=$action meta=$meta")
        }
        val service = MeshInputAccessibilityService.instance
        if (service == null) {
            if (BuildConfig.DEBUG) {
                Log.d(logTag, "legacy key dropped because accessibility service is null")
            }
            return
        }
        service.injectKey(keyCode, action, meta)
    }

    // A character, already with its shift and accents. / Un carácter, ya con sus mayúsculas y tildes.
    private fun handleUnicodeKeyboardInput(msg: ByteString) {
        if (msg.size < 7) return
        val down = msg[4].toInt() == 0
        val char = (((msg[5].toInt() and 0xFF) shl 8) or (msg[6].toInt() and 0xFF)).toChar()
        val service = MeshInputAccessibilityService.instance ?: return
        val action = if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP
        when {
            char == '\n' || char == '\r' -> service.injectKey(KeyEvent.KEYCODE_ENTER, action)
            char == '\t' -> service.injectKey(KeyEvent.KEYCODE_TAB, action)
            char == '\b' -> service.injectKey(KeyEvent.KEYCODE_DEL, action)
            !down || char < ' ' -> Unit
            char.isHighSurrogate() -> highSurrogate = char // Half an emoji: the other half follows. / Medio emoji: llega el otro medio.
            char.isLowSurrogate() -> highSurrogate?.let { service.typeText("$it$char"); highSurrogate = null }
            else -> service.typeText(char.toString())
        }
    }

    private fun handleRemoteInputLock(msg: ByteString) {
        val data = msg.toByteArray()
        val offset = 4
        if (data.size <= offset + 4) return
        val locked = (data[offset + 4].toInt() and 0xFF) != 0
        if (BuildConfig.DEBUG) {
            Log.d(logTag, "remote input lock changed: locked=$locked")
        }
        MeshInputAccessibilityService.instance?.setRemoteInputLocked(locked)
    }

    private fun handleMouseInput(msg: ByteString) {
        val data = msg.toByteArray()
        val offset = 4
        val payloadLen = data.size - offset
        if (payloadLen < 6) {
            if (BuildConfig.DEBUG) {
                Log.d(logTag, "mouse data too short (${data.size}) hex=${data.toHex()}")
            }
            return
        }
        val service = MeshInputAccessibilityService.instance
        if (service == null) {
            if (BuildConfig.DEBUG) {
                Log.d(logTag, "mouse button event dropped because accessibility service unavailable")
            }
            return
        }
        val button = data[offset + 1].toInt() and 0xFF
        val x = ((data[offset + 2].toInt() and 0xFF) shl 8) or (data[offset + 3].toInt() and 0xFF)
        val y = ((data[offset + 4].toInt() and 0xFF) shl 8) or (data[offset + 5].toInt() and 0xFF)
        if (payloadLen >= 8) {
            val delta = decodeScrollDelta(data[offset + 6].toInt(), data[offset + 7].toInt())
            if (BuildConfig.DEBUG) {
                Log.d(logTag, "mouse scroll x=$x y=$y delta=$delta")
            }
            MeshInputAccessibilityService.instance?.injectMouseScroll(x, y, delta)
            return
        }
        val (buttonAction, buttonName) = when (button) {
            2 -> "down" to "left"
            4 -> "up" to "left"
            8 -> "down" to "right"
            16 -> "up" to "right"
            32 -> "down" to "middle"
            64 -> "up" to "middle"
            136 -> "double" to "double"
            else -> "move" to "unknown"
        }
        if (button == 8 || button == 32) return
        if (button == 16 || button == 64) { service.injectButton(back = button == 16); return }
        when (button) {
            0 -> {
                if (BuildConfig.DEBUG) {
                    Log.d(logTag, "mouse move x=$x y=$y")
                }
                service.injectMouseMove(x, y)
            }
            2 -> {
                if (BuildConfig.DEBUG) {
                    Log.d(logTag, "mouse $buttonAction ($buttonName) x=$x y=$y button=$button")
                }
                service.injectMouseDown(x, y)
            }
            4 -> {
                if (BuildConfig.DEBUG) {
                    Log.d(logTag, "mouse $buttonAction ($buttonName) x=$x y=$y button=$button")
                }
                service.injectMouseUp(x, y)
            }
            136 -> {
                if (BuildConfig.DEBUG) {
                    Log.d(logTag, "mouse double click ($buttonName) x=$x y=$y button=$button")
                }
                service.injectMouseDoubleClick(x, y)
            }
            else -> {
                if (BuildConfig.DEBUG) {
                    Log.d(logTag, "mouse default move x=$x y=$y button=$button")
                }
                service.injectMouseMove(x, y)
            }
        }
    }

    private fun decodeScrollDelta(high: Int, low: Int): Int {
        val value = ((high and 0xFF) shl 8) or (low and 0xFF)
        return if (value >= 0x8000) value - 0xFFFF else value
    }

    private fun mapRemoteKeyCode(remoteCode: Int): Pair<Int, Int>? {
        return when (remoteCode) {
            // Letters A-Z (VK_A to VK_Z: 65-90)
            in 65..90 -> Pair(KeyEvent.KEYCODE_A + (remoteCode - 65), 0)
            // Digits 0-9 (VK_0 to VK_9: 48-57)
            in 48..57 -> Pair(KeyEvent.KEYCODE_0 + (remoteCode - 48), 0)
            // Numpad 0-9 (VK_NUMPAD0 to VK_NUMPAD9: 96-105)
            in 96..105 -> Pair(KeyEvent.KEYCODE_NUMPAD_0 + (remoteCode - 96), 0)
            // Function keys F1-F12 (VK_F1 to VK_F12: 112-123)
            in 112..123 -> Pair(KeyEvent.KEYCODE_F1 + (remoteCode - 112), 0)
            // Control keys
            8 -> Pair(KeyEvent.KEYCODE_DEL, 0)              // VK_BACK (Backspace)
            9 -> Pair(KeyEvent.KEYCODE_TAB, 0)              // VK_TAB
            13 -> Pair(KeyEvent.KEYCODE_ENTER, 0)           // VK_RETURN
            16 -> Pair(KeyEvent.KEYCODE_SHIFT_LEFT, 0)      // VK_SHIFT
            17 -> Pair(KeyEvent.KEYCODE_CTRL_LEFT, 0)       // VK_CONTROL
            18 -> Pair(KeyEvent.KEYCODE_ALT_LEFT, 0)        // VK_MENU (Alt)
            19 -> Pair(KeyEvent.KEYCODE_BREAK, 0)           // VK_PAUSE
            20 -> Pair(KeyEvent.KEYCODE_CAPS_LOCK, 0)       // VK_CAPITAL
            27 -> Pair(KeyEvent.KEYCODE_ESCAPE, 0)          // VK_ESCAPE
            32 -> Pair(KeyEvent.KEYCODE_SPACE, 0)           // VK_SPACE
            // Navigation keys
            33 -> Pair(KeyEvent.KEYCODE_PAGE_UP, 0)         // VK_PRIOR (Page Up)
            34 -> Pair(KeyEvent.KEYCODE_PAGE_DOWN, 0)       // VK_NEXT (Page Down)
            35 -> Pair(KeyEvent.KEYCODE_MOVE_END, 0)        // VK_END
            36 -> Pair(KeyEvent.KEYCODE_MOVE_HOME, 0)       // VK_HOME
            37 -> Pair(KeyEvent.KEYCODE_DPAD_LEFT, 0)       // VK_LEFT
            38 -> Pair(KeyEvent.KEYCODE_DPAD_UP, 0)         // VK_UP
            39 -> Pair(KeyEvent.KEYCODE_DPAD_RIGHT, 0)      // VK_RIGHT
            40 -> Pair(KeyEvent.KEYCODE_DPAD_DOWN, 0)       // VK_DOWN
            44 -> Pair(KeyEvent.KEYCODE_SYSRQ, 0)           // VK_SNAPSHOT (Print Screen)
            45 -> Pair(KeyEvent.KEYCODE_INSERT, 0)          // VK_INSERT
            46 -> Pair(KeyEvent.KEYCODE_FORWARD_DEL, 0)     // VK_DELETE
            // Windows/Meta keys
            91 -> Pair(KeyEvent.KEYCODE_META_LEFT, 0)       // VK_LWIN
            92 -> Pair(KeyEvent.KEYCODE_META_RIGHT, 0)      // VK_RWIN
            93 -> Pair(KeyEvent.KEYCODE_MENU, 0)            // VK_APPS
            // Numpad operators
            106 -> Pair(KeyEvent.KEYCODE_NUMPAD_MULTIPLY, 0) // VK_MULTIPLY
            107 -> Pair(KeyEvent.KEYCODE_NUMPAD_ADD, 0)      // VK_ADD
            109 -> Pair(KeyEvent.KEYCODE_NUMPAD_SUBTRACT, 0) // VK_SUBTRACT
            110 -> Pair(KeyEvent.KEYCODE_NUMPAD_DOT, 0)      // VK_DECIMAL
            111 -> Pair(KeyEvent.KEYCODE_NUMPAD_DIVIDE, 0)   // VK_DIVIDE
            // Lock keys
            144 -> Pair(KeyEvent.KEYCODE_NUM_LOCK, 0)       // VK_NUMLOCK
            145 -> Pair(KeyEvent.KEYCODE_SCROLL_LOCK, 0)    // VK_SCROLL
            // OEM keys (US keyboard layout)
            186 -> Pair(KeyEvent.KEYCODE_SEMICOLON, 0)      // VK_OEM_1 (;:)
            187 -> Pair(KeyEvent.KEYCODE_EQUALS, 0)         // VK_OEM_PLUS (=+)
            188 -> Pair(KeyEvent.KEYCODE_COMMA, 0)          // VK_OEM_COMMA
            189 -> Pair(KeyEvent.KEYCODE_MINUS, 0)          // VK_OEM_MINUS
            190 -> Pair(KeyEvent.KEYCODE_PERIOD, 0)         // VK_OEM_PERIOD
            191 -> Pair(KeyEvent.KEYCODE_SLASH, 0)          // VK_OEM_2 (/?)
            192 -> Pair(KeyEvent.KEYCODE_GRAVE, 0)          // VK_OEM_3 (`~)
            219 -> Pair(KeyEvent.KEYCODE_LEFT_BRACKET, 0)   // VK_OEM_4 ([{)
            220 -> Pair(KeyEvent.KEYCODE_BACKSLASH, 0)      // VK_OEM_5 (\|)
            221 -> Pair(KeyEvent.KEYCODE_RIGHT_BRACKET, 0)  // VK_OEM_6 (]})
            222 -> Pair(KeyEvent.KEYCODE_APOSTROPHE, 0)     // VK_OEM_7 ('")
            else -> null
        }
    }

    fun updateDesktopDisplaySize() {
        if ((g_ScreenCaptureService == null) || (_webSocket == null)) return

        var mWidth : Int = g_ScreenCaptureService!!.mWidth
        var mHeight : Int = g_ScreenCaptureService!!.mHeight

        if (g_desktop_scalingLevel != 1024) {
            mWidth = (mWidth * g_desktop_scalingLevel) / 1024
            mHeight = (mHeight * g_desktop_scalingLevel) / 1024
        }

        val bytesOut = ByteArrayOutputStream()
        DataOutputStream(bytesOut).use { dos ->
            with(dos) {
                writeShort(7)
                writeShort(8)
                writeShort(mWidth)
                writeShort(mHeight)
            }
        }
        _webSocket!!.send(bytesOut.toByteArray().toByteString())
    }

    private fun startConnectionTimer() {
        parent.host.runOnUiThread {
            connectionTimer = object: CountDownTimer(120000000, 120000) {
                override fun onTick(millisUntilFinished: Long) {
                    if (_webSocket != null) {
                        _webSocket?.send(ByteArray(1).toByteString()) // If not, send a single zero byte
                    }
                }
                override fun onFinish() { startConnectionTimer() }
            }
            connectionTimer?.start()
        }
    }

    // https://developer.android.com/training/data-storage/shared/media
    @Suppress("DEPRECATION")
    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        Log.d(logTag, "Tunnel-conClosure ${code.toString()},  ${reason.toString()}")
        stopSocket()
    }

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        Log.e(logTag, "Tunnel-onFailure ${t.toString()},  ${response.toString()}")
        stopSocket()
    }

    fun ByteArray.toHex(): String {
        return joinToString("") { "%02x".format(it) }
    }


}
