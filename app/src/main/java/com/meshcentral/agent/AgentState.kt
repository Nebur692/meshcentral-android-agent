package com.meshcentral.agent

import android.content.Context
import androidx.preference.PreferenceManager
import java.security.PrivateKey
import java.security.cert.X509Certificate

/** The connection to the server, while there is one. / La conexión con el servidor, mientras la hay. */
@Volatile var meshAgent: MeshAgent? = null
/** Why the last attempt to connect failed, or null. / Por qué falló el último intento de conectar, o null. */
@Volatile var connectionFault: String? = null
var agentCertificate: X509Certificate? = null
var agentCertificateKey: PrivateKey? = null

// Remote desktop, as the viewer asks for it. / Escritorio remoto, según lo pide quien mira.
var g_ScreenCaptureService: ScreenCaptureService? = null
var g_desktop_imageType: Int = 1
var g_desktop_compressionLevel: Int = 40
var g_desktop_scalingLevel: Int = 1024
var g_desktop_frameRateLimiter: Int = 100

/** What the person decided, kept between starts. / Lo que decidió la persona, guardado entre arranques. */
object AgentSettings {
    /** The pairing link, or null. / El enlace de emparejado, o null. */
    @Volatile var server: String? = null
        private set
    /** Disconnected by hand: it stays so until someone connects again. / Desconectado a mano: sigue así hasta que alguien conecte. */
    @Volatile var paused = false
        private set
    @Volatile var startWithDevice = true
        private set
    @Volatile var askConsent = false
        private set

    val wantsConnection get() = (server != null) && !paused

    fun load(context: Context) {
        val kept = kept(context)
        server = kept.getString(SERVER, null)
        paused = kept.getBoolean(PAUSED, false)
        val chosen = PreferenceManager.getDefaultSharedPreferences(context)
        startWithDevice = chosen.getBoolean("pref_autostart", true)
        askConsent = chosen.getBoolean("pref_ask_consent", false)
    }

    fun pair(context: Context, link: String?) {
        kept(context).edit().putString(SERVER, link).putBoolean(PAUSED, false).apply()
        server = link
        paused = false
    }

    fun pause(context: Context, value: Boolean) {
        kept(context).edit().putBoolean(PAUSED, value).apply()
        paused = value
    }

    private fun kept(context: Context) = context.getSharedPreferences("meshagent", Context.MODE_PRIVATE)
    private const val SERVER = "qrmsh"
    private const val PAUSED = "paused"
}
