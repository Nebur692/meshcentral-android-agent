package es.com.mdm.errores

import java.util.concurrent.atomic.AtomicBoolean

internal enum class Decision { HECHO, REINTENTAR, TIRAR }

/*
 * El permiso CADUCADO por falta de uso (no cortado): el receptor caduca solo el de una instalación que lleva 90 días sin
 * mandar nada, y contesta 401 con «credencial_caducada». El transporte lo traduce a este número: el lote NO se tira (se
 * queda el primero, con su Idempotency-Key) y la instalación pide otro permiso con su atestación, como la primera vez.
 */
internal const val CADUCADA = -401

/*
 * Qué hacer con la respuesta. Sin respuesta (sin red, certificado que no es el suyo, tiempo agotado): reintentar. 2xx:
 * hecho. 408, 429 y 5xx: reintentar (con el MISMO lote y la MISMA Idempotency-Key). Cualquier otro 4xx (contrato roto,
 * llave mala o revocada, app no admitida) NO se arregla reintentando: se tira y se cuenta.
 */
internal fun decide(status: Int?): Decision = when {
    status == null || status <= 0 -> Decision.REINTENTAR
    status in 200..299 -> Decision.HECHO
    status == 408 || status == 429 || status >= 500 -> Decision.REINTENTAR
    else -> Decision.TIRAR
}

/** Manda un cuerpo con su Idempotency-Key y devuelve el código HTTP, o null si no llegó a contestar nadie. */
internal fun interface Transporte {
    fun manda(cuerpo: String, idem: String): Int?
}

/*
 * Vacía la espera: del más viejo al más nuevo, cada uno con SU Idempotency-Key. Al primer «reintentar» para (lo demás
 * espera detrás, en orden). NUNCA SE REPORTA A SÍ MISMO: un fallo al mandar va a `apunta` (el registro), una vez por
 * racha, y jamás a la tanda: un corte de red sería una avalancha de errores sobre el propio error.
 */
internal class Vaciador(
    private val cola: Cola,
    private val transporte: Transporte,
    private val racha: AtomicBoolean,
    private val apunta: (nivel: String, que: String, status: Int?) -> Unit,
) {
    class Vuelta(val decision: Decision, val ultimoStatus: Int?, val mandados: Int, val tirados: Int)

    fun vacia(max: Int = 50): Vuelta {
        var mandados = 0
        var tirados = 0
        var ultimo: Int? = null
        for (e in cola.entradas().take(max)) {
            val cuerpo = cola.lee(e)
            if (cuerpo == null) { cola.tira(e); tirados++; continue }
            val status = try { transporte.manda(cuerpo, e.idem) } catch (_: Exception) { null }
            ultimo = status
            if (status == CADUCADA) return Vuelta(Decision.REINTENTAR, CADUCADA, mandados, tirados) // sin aviso: no es un fallo
            when (decide(status)) {
                Decision.HECHO -> {
                    cola.hecho(e); mandados++
                    if (racha.getAndSet(false)) avisa("info", "vuelve", status)
                }
                Decision.TIRAR -> {
                    cola.tira(e); tirados++
                    avisa("error", "lote_rechazado", status)
                }
                Decision.REINTENTAR -> {
                    if (!racha.getAndSet(true)) avisa("aviso", "sin_respuesta", status)
                    return Vuelta(Decision.REINTENTAR, status, mandados, tirados)
                }
            }
        }
        return Vuelta(if (tirados > 0 && mandados == 0) Decision.TIRAR else Decision.HECHO, ultimo, mandados, tirados)
    }

    private fun avisa(nivel: String, que: String, status: Int?) { try { apunta(nivel, que, status) } catch (_: Exception) { } }
}
