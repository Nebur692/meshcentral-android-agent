package com.meshcentral.agent

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.preference.PreferenceManager
import androidx.work.WorkManager
import es.com.mdm.errores.Errores
import es.com.mdm.errores.Severidad
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * What can fail, each with its code from burburito.lock.json, and the reports to the developer, on unless turned off in
 * Settings. A report carries the code, the kind of exception and where in the code it happened: never its message, which may
 * hold a server, a path or a name.
 *
 * Lo que puede fallar, cada cosa con su código de burburito.lock.json, y los informes al desarrollador, encendidos salvo que se
 * apaguen en Ajustes. Un informe lleva el código, la clase de la excepción y el punto del código: nunca su mensaje, que puede
 * llevar un servidor, una ruta o un nombre.
 */
object Faults {
    const val SETTING = "pref_error_reports"
    private const val TAG = "Faults"
    private const val UNKNOWN = "000-000-000-000"

    private class Entry(val code: String, val severity: String)

    @Volatile private var codes: Map<String, Entry> = emptyMap()
    @Volatile private var phrases: Map<String, List<Pair<String, String>>> = emptyMap()
    @Volatile private var enabled = false
    val on get() = enabled
    private lateinit var app: Context

    /** Once, when the process starts. / Una vez, al arrancar el proceso. */
    fun start(context: Context) {
        app = context.applicationContext
        enable(PreferenceManager.getDefaultSharedPreferences(app).getBoolean(SETTING, true))
    }

    /** Off: nothing more is sent, and what was waiting is deleted. / Apagado: no se manda nada más y se borra lo que esperaba. */
    fun enable(on: Boolean) {
        // Without an address (a build of someone else's), nothing is ever sent. / Sin dirección (la compila otro), no se manda nada nunca.
        enabled = on && BuildConfig.ERRORS_URL.isNotEmpty() && (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
        if (enabled) watch() else if (!on) {
            forget()
            Handler(Looper.getMainLooper()).postDelayed({ if (!enabled) forget() }, 7_000) // The last batch is written within 5 s. / La última tanda se escribe en 5 s.
        }
    }

    private var watching = false

    // Around the library's own crash handler: it sees the crash without its messages, and Android the real one.
    // Alrededor del vigilante de cierres de la librería: ella ve el cierre sin mensajes, y Android el de verdad.
    private fun watch() {
        if (watching) return
        watching = true
        val android = Thread.getDefaultUncaughtExceptionHandler()
        var real: Throwable? = null
        Thread.setDefaultUncaughtExceptionHandler { thread, error -> android?.uncaughtException(thread, real ?: error) }
        Errores.inicia(app, app = "meshagent", version = BuildConfig.VERSION_NAME, urlBase = BuildConfig.ERRORS_URL, emisor = "meshcentral-android-agent")
        val library = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            real = error
            if (enabled) library?.uncaughtException(thread, Silent(error)) else android?.uncaughtException(thread, error)
        }
    }

    private fun forget() {
        runCatching { WorkManager.getInstance(app).cancelUniqueWork("errores-envio") }
        File(app.noBackupFilesDir, "errores/cola").deleteRecursively()
    }

    fun code(key: String): String { read(); return codes[key]?.code ?: UNKNOWN }

    /** [message], a line of humour and the code to pass on. / [message], una línea de humor y el código que hay que dar. */
    fun text(context: Context, key: String, message: String): String {
        val spanish = context.resources.configuration.locales[0].language == "es"
        read()
        val said = phrases[codes[key]?.severity ?: "error"].orEmpty().randomOrNull()?.let { if (spanish) it.first else it.second }
        return listOfNotNull(message, said, context.getString(R.string.fault_code, code(key))).joinToString("\n\n")
    }

    /** For the server's console, which speaks English. / Para la consola del servidor, que habla inglés. */
    fun console(key: String, message: String): String {
        read()
        val said = phrases[codes[key]?.severity ?: "error"].orEmpty().randomOrNull()?.second
        return listOfNotNull(message, said, "Burburito code: ${code(key)}").joinToString("\r\n")
    }

    fun report(key: String, error: Throwable? = null, status: Int? = null) {
        Log.w(TAG, "$key ${code(key)}", error)
        if (!enabled) return
        val context = buildMap<String, Any?> {
            error?.let { put("exception", it.javaClass.simpleName) }
            status?.let { put("status", it) }
        }.ifEmpty { null }
        val severity = when (codes[key]?.severity) { "aviso" -> Severidad.AVISO; "catastrofe" -> Severidad.CATASTROFE; else -> Severidad.ERROR }
        if (error != null) Errores.reporta(Silent(error), code(key), key, context, severity) else Errores.reporta(code(key), key, context, null, severity)
    }

    // Read at the first failure, not at every start. / Se lee al primer fallo, no en cada arranque.
    private fun read() {
        if (codes.isNotEmpty() || !::app.isInitialized) return
        runCatching { parse(app.assets.open("burburito.lock.json").bufferedReader().use { it.readText() }) }.onFailure { Log.e(TAG, "No codes", it) }
    }

    internal fun parse(text: String) {
        val all = JSONObject(text)
        val said = all.getJSONObject("frases")
        phrases = said.keys().asSequence().associateWith { kind ->
            val list = said.getJSONArray(kind)
            (0 until list.length()).map { list.getJSONObject(it) }.map { Pair(it.getString("es"), it.getString("en")) }
        }
        val known = all.getJSONObject("codigos")
        codes = known.keys().asSequence().associateWith { key -> known.getJSONObject(key).let { Entry(it.getString("codigo"), it.getString("severidad")) } }
    }

    /** An exception with its class and its trace, without its message. / Una excepción con su clase y su traza, sin su mensaje. */
    internal class Silent(error: Throwable, depth: Int = 0) :
        Throwable(null, error.cause?.takeIf { (it !== error) && (depth < 5) }?.let { Silent(it, depth + 1) }, false, true) {
        private val kind = error.javaClass.name
        init { stackTrace = error.stackTrace }
        override fun toString() = kind
    }
}
