package es.com.mdm.errores

import android.content.Context
import android.os.Build
import android.os.Process
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

/**
 * LOS ERRORES DE UNA APP ANDROID: los manda al receptor de errores (contrato v1), sin servidor propio.
 *
 *     // Application.onCreate(), una vez; la URL sale de la configuración de compilación de la app (BuildConfig):
 *     Errores.inicia(this, app = "miapp", version = BuildConfig.VERSION_NAME, urlBase = BuildConfig.URL_ERRORES)
 *     // donde hoy se pinta un error con su código:
 *     Errores.reporta("012-003-004-005", clave = "cuenta/entrar/sin-red", contexto = mapOf("intentos" to 3))
 *
 * Lo que hace bien y no es evidente:
 *  - JUNTA LOS REPETIDOS: el mismo código, contexto y traza en la misma tanda es UN evento con `veces`.
 *  - NO PIERDE LO QUE NO PUEDE MANDAR: va a una espera en disco y lo manda WorkManager cuando hay red, con la MISMA
 *    Idempotency-Key en cada reintento. Con tope: lo que se tira se cuenta en `perdidos` del siguiente lote.
 *  - Reintenta sin red, 408, 429 y 5xx; otro 4xx se tira (y un 401 deja la instalación cortada: no se vuelve a dar
 *    de alta sola). Un 401 «credencial_caducada» (90 días sin mandar nada) no: guarda el lote y pide otro permiso.
 *    Sin respuesta válida del receptor (por ejemplo, un certificado que no es el suyo), espera y reintenta.
 *  - CIERRES: guarda la traza en disco al momento y llama al manejador que hubiera antes (el de Android sigue).
 *  - NUNCA SE REPORTA A SÍ MISMO (sus fallos van al registro, una vez por racha) y NUNCA LANZA hacia la app.
 */
object Errores {
    private const val TAG = "Errores"
    private const val TRABAJO = "errores-envio"
    private const val DIA_MS = 24L * 60 * 60 * 1000

    internal class Config(val app: String, val version: String, val urlBase: String, val emisor: String)
    private class Piezas(val cfg: Config, val estado: Estado, val cola: Cola, val cofre: Cofre, val chivato: Chivato)

    private val tanda = Tanda()
    private val racha = AtomicBoolean(false)
    private val vigilando = AtomicBoolean(false)
    private val volcadoPendiente = AtomicBoolean(false)
    @Volatile private var config: Config? = null
    @Volatile private var piezas: Piezas? = null
    @Volatile private var trabajos: WorkManager? = null

    private val hilo: ScheduledExecutorService by lazy {
        Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "errores").apply { isDaemon = true } }
    }

    /**
     * Arranca el chivato. `app`: el nombre corto con el que la app está admitida en el receptor (minúsculas, números y
     * guiones). `urlBase`: la del receptor, por HTTPS (de la configuración de compilación de la app, nunca escrita en el
     * código). `emisor`: el de la app en el catálogo; por defecto «<app>-android» (el alta lo confirma).
     * Se puede llamar más de una vez: solo cuenta la primera. Nunca lanza.
     */
    @JvmStatic
    @JvmOverloads
    fun inicia(context: Context, app: String, version: String, urlBase: String, emisor: String = "$app-android") {
        try {
            if (config != null) return
            if (!Contrato.emisorValido(app) || !Contrato.emisorValido(emisor) || !urlBase.startsWith("https://") || urlBase.length < 12) {
                Log.w(TAG, "Configuración no válida (app, emisor o URL por HTTPS): los errores no se mandarán.")
                return
            }
            val ctx = context.applicationContext
            config = Config(app, Contrato.version(version), urlBase.trimEnd('/'), emisor)
            trabajos = WorkManager.getInstance(ctx)
            vigilaCierres(ctx)
            hilo.execute {
                try {
                    val p = prepara(ctx) ?: return@execute
                    if (p.chivato.vuelca() > 0 || p.cola.entradas().isNotEmpty()) encola()
                } catch (_: Throwable) { }
            }
        } catch (_: Throwable) { }
    }

    /**
     * Reporta un error del catálogo: su `codigo` (PPP-MMM-AAA-CCC; si no lo es, va como «sin catalogar»), su `clave`
     * (modulo/accion/causa) y, si hace falta, un `contexto` pequeño (plano o casi, 4 KB como mucho, solo lo técnico:
     * nada de nombres, correos, teléfonos ni datos de nadie) y su `traza`. Nunca lanza; no toca disco ni red en este hilo.
     */
    @JvmStatic
    @JvmOverloads
    fun reporta(
        codigo: String,
        clave: String? = null,
        contexto: Map<String, Any?>? = null,
        traza: String? = null,
        severidad: Severidad = Severidad.ERROR,
    ) {
        try {
            if (config == null) return
            tanda.anota(Evento.nuevo(System.currentTimeMillis(), Tipo.CATALOGO, codigo, severidad, clave, traza, contexto))
            programaVolcado()
        } catch (_: Throwable) { }
    }

    /** Lo mismo, con la traza de una excepción que la app ha recogido. */
    @JvmStatic
    @JvmOverloads
    fun reporta(
        error: Throwable,
        codigo: String = Contrato.SIN_CODIGO,
        clave: String? = null,
        contexto: Map<String, Any?>? = null,
        severidad: Severidad = Severidad.ERROR,
    ) {
        val traza = try { error.stackTraceToString() } catch (_: Throwable) { null }
        reporta(codigo, clave, contexto, traza, severidad)
    }

    // --- por dentro ------------------------------------------------------------------------------------------------

    @Synchronized
    private fun prepara(ctx: Context): Piezas? {
        piezas?.let { return it }
        val cfg = config ?: return null
        val dir = File(ctx.noBackupFilesDir, "errores") // (nunca en las copias de seguridad: el id es de esta instalación)
        val estado = Estado(dir)
        val aparato = Aparato(estado.aparatoOCrea(), Contrato.recorta("${Build.MODEL} (${Build.DEVICE})", Contrato.MODELO))
        val plataforma = Contrato.recorta("android-" + Build.VERSION.RELEASE, Contrato.PLATAFORMA)
        val cola = Cola(File(dir, "cola"))
        val chivato = Chivato(estado.emisor ?: cfg.emisor, cfg.version, cola, tanda, plataforma, aparato)
        return Piezas(cfg, estado, cola, Cofre(dir), chivato).also { piezas = it }
    }

    private fun programaVolcado() {
        if (!volcadoPendiente.compareAndSet(false, true)) return
        hilo.schedule({
            volcadoPendiente.set(false)
            try { if ((piezas?.chivato?.vuelca() ?: 0) > 0) encola() } catch (_: Throwable) { }
        }, 5, TimeUnit.SECONDS)
    }

    private fun encola() {
        val cfg = config ?: return
        val datos = Data.Builder()
            .putString("app", cfg.app).putString("version", cfg.version)
            .putString("url", cfg.urlBase).putString("emisor", cfg.emisor)
            .build()
        val pedido = OneTimeWorkRequestBuilder<EnvioWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .setInputData(datos)
            .build()
        // KEEP: si ya hay uno esperando (o en su pausa entre reintentos), ese se lleva también lo nuevo.
        trabajos?.enqueueUniqueWork(TRABAJO, ExistingWorkPolicy.KEEP, pedido)
    }

    private fun vigilaCierres(ctx: Context) {
        if (!vigilando.compareAndSet(false, true)) return
        val anterior = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, error ->
            try { (piezas ?: prepara(ctx))?.chivato?.cierre(error) } catch (_: Throwable) { }
            if (anterior != null) {
                anterior.uncaughtException(t, error)
            } else {
                Process.killProcess(Process.myPid())
                exitProcess(10)
            }
        }
    }

    /* Una vuelta de envío (en el hilo de WorkManager). */
    internal fun trabaja(ctx: Context, datos: Data): androidx.work.ListenableWorker.Result {
        val ok = androidx.work.ListenableWorker.Result.success()
        val reintenta = androidx.work.ListenableWorker.Result.retry()
        if (config == null) {
            // (el proceso lo ha arrancado WorkManager y la app aún no ha llamado a inicia: la configuración viaja en el trabajo)
            val app = datos.getString("app"); val version = datos.getString("version")
            val url = datos.getString("url"); val emisor = datos.getString("emisor")
            if (app == null || version == null || url == null || emisor == null) return ok
            synchronized(this) { if (config == null) config = Config(app, version, url, emisor) }
        }
        val p = prepara(ctx) ?: return ok
        p.chivato.vuelca()
        if (p.estado.cortada || p.cola.entradas().isEmpty()) return ok
        val red = Red(p.cfg.urlBase)

        var llave = p.cofre.lee()
        if (llave == null) {
            val ahora = System.currentTimeMillis()
            if (ahora - p.estado.altaRechazadaMs in 0 until DIA_MS) return ok
            when (val r = Alta(ctx, red, p.cfg.app).hace()) {
                is Alta.Resultado.Hecha -> {
                    if (!p.cofre.guarda(r.llave)) { p.estado.altaRechazadaMs = ahora; return ok }
                    llave = r.llave
                    r.emisor?.let { p.estado.emisor = it; p.chivato.emisor = it }
                    p.estado.altaRechazadaMs = 0
                }
                Alta.Resultado.Reintentar -> {
                    if (!racha.getAndSet(true)) registra("aviso", "sin_respuesta", null)
                    return reintenta
                }
                is Alta.Resultado.Rechazada -> {
                    p.estado.altaRechazadaMs = ahora
                    registra("error", "alta_rechazada", r.status)
                    return ok
                }
            }
        }
        val cabecera = "Bearer $llave"
        val transporte = Transporte { cuerpo, idem ->
            red.post("/v1/errores/lotes", cuerpo, mapOf("Authorization" to cabecera, "Idempotency-Key" to idem))?.let {
                if (it.status == 401 && it.cuerpo.contains("\"credencial_caducada\"")) CADUCADA else it.status
            }
        }
        val vaciador = Vaciador(p.cola, transporte, racha) { nivel, que, status -> registra(nivel, que, status) }
        repeat(4) {
            val v = vaciador.vacia(50)
            if (v.ultimoStatus == CADUCADA) {
                // Caducado por falta de uso: se olvida el permiso y la vuelta siguiente pide otro (el lote espera).
                p.cofre.borra()
                registra("info", "caducada", 401)
                return reintenta
            }
            if (v.ultimoStatus == 401) {
                p.estado.cortada = true
                p.cofre.borra()
                registra("error", "cortada", 401)
                return ok
            }
            if (v.decision == Decision.REINTENTAR) return reintenta
            if (p.cola.entradas().isEmpty()) return ok
        }
        return ok
    }

    /* El registro de la propia librería: genérico, sin llave ni datos de nadie, y NUNCA hacia la tanda. */
    private fun registra(nivel: String, que: String, status: Int?) {
        val texto = when (que) {
            "sin_respuesta" -> "Sin respuesta válida del receptor de errores: esperan en el aparato y se mandarán solos."
            "vuelve" -> "El receptor de errores vuelve a contestar."
            "lote_rechazado" -> "El receptor ha rechazado un lote (HTTP $status): se tira y se cuenta como perdido."
            "alta_rechazada" -> "El receptor no ha admitido esta instalación (HTTP ${status ?: "-"}): se probará otra vez mañana."
            "cortada" -> "Esta instalación ya no puede mandar errores (permiso revocado)."
            "caducada" -> "El permiso de esta instalación caducó por falta de uso: se pide otro y se manda lo guardado."
            else -> que
        }
        try {
            when (nivel) {
                "info" -> Log.i(TAG, texto)
                "aviso" -> Log.w(TAG, texto)
                else -> Log.e(TAG, texto)
            }
        } catch (_: Throwable) { }
    }
}

/** El envío en segundo plano: WorkManager lo lanza con red y lo repite (con espera creciente) si toca reintentar. */
internal class EnvioWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result = try { Errores.trabaja(applicationContext, inputData) } catch (_: Throwable) { Result.success() }
}
