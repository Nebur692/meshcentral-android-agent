package es.com.mdm.errores

import java.time.Instant

/*
 * EL CONTRATO DE LOTES DE ERRORES, VERSIÓN 1, visto desde la app (contrato/lote.schema.json del receptor y su validador
 * src/contrato.js). Aquí no se valida un lote ajeno: se FABRICAN eventos que ya cumplen, recortando o quitando lo que no
 * cabe (un campo que no cabe se quita; el evento sigue). La prueba del contrato (pruebas/valida-lotes.js) pasa los lotes
 * que salen de aquí por el validador de verdad: si uno de los dos cambia y el otro no, rojo.
 *
 * Código JVM puro: nada de Android, para que se pruebe con JUnit en cualquier máquina.
 */

/** Cuánto importa: lo mismo que en el catálogo de códigos. */
enum class Severidad(internal val json: String) { AVISO("aviso"), ERROR("error"), CATASTROFE("catastrofe") }

/** Qué es: un aviso del catálogo, un cierre, un cuelgue, un reinicio o la salud técnica del aparato. */
/* (CATALOGO = un aviso con su código del catálogo; en el contrato v1, tipo «catalogo») */
enum class Tipo(internal val json: String) { CATALOGO("catalogo"), CIERRE("cierre"), COLGADO("colgado"), REINICIO("reinicio"), SALUD("salud") }

internal object Contrato {
    const val V = 1
    const val SIN_CODIGO = "000-000-000-000"
    const val MAX_EVENTOS = 50
    const val MAX_BYTES = 256 * 1024
    const val BYTES_CONTEXTO = 4096
    const val PROFUNDIDAD_CONTEXTO = 3
    const val TRAZA = 32768
    const val VERSION = 120
    const val PLATAFORMA = 40
    const val MODELO = 80
    const val CLAVE = 120
    const val VECES = 10000
    const val PERDIDOS = 1_000_000

    private val EMISOR = Regex("^[a-z0-9][a-z0-9-]{1,39}$")
    private val CODIGO = Regex("^[0-9]{3}-[0-9]{3}-[0-9]{3}-[0-9]{3}$")
    private val CLAVE_RE = Regex("^[a-z0-9-]+/[a-z0-9-]+/[a-z0-9-]+$")
    private val APARATO = Regex("^(?=.*[A-Za-z])[A-Za-z0-9_-]{8,64}$")

    fun emisorValido(e: String?): Boolean = e != null && EMISOR.matches(e)
    fun aparatoValido(id: String?): Boolean = id != null && APARATO.matches(id)

    /** Un código del catálogo, o el de «sin catalogar» (el receptor agrupa entonces por la huella de la traza). */
    fun codigo(c: String?): String = if (c != null && CODIGO.matches(c)) c else SIN_CODIGO

    /** modulo/accion/causa, o nada. */
    fun clave(c: String?): String? = c?.takeIf { it.length <= CLAVE && CLAVE_RE.matches(it) }

    /** Texto recortado a `max` unidades UTF-16 (lo que mide el validador), sin partir un par sustituto. */
    fun recorta(t: String, max: Int): String {
        if (t.length <= max) return t
        val corte = if (Character.isHighSurrogate(t[max - 1])) max - 1 else max
        return t.substring(0, corte)
    }

    fun version(v: String?): String = recorta(v?.trim().orEmpty().ifEmpty { "desconocida" }, VERSION)

    /** El contexto que cabe: objeto de claves de texto, valores JSON, 3 niveles como mucho y 4 KB en JSON. Si no, nada. */
    fun contexto(c: Map<String, Any?>?): Map<String, Any?>? {
        if (c.isNullOrEmpty()) return null
        return try {
            if (profundidad(c, 0) > PROFUNDIDAD_CONTEXTO) return null
            if (Json.escribe(c).toByteArray(Charsets.UTF_8).size > BYTES_CONTEXTO) return null
            c
        } catch (_: IllegalArgumentException) {
            null // (un valor que no es JSON: una clase de la app, un NaN…)
        }
    }

    /* Como profundidad() de src/contrato.js: un objeto o una lista suman un nivel; un valor suelto, ninguno. */
    private fun profundidad(x: Any?, n: Int): Int = when (x) {
        is Map<*, *> -> x.values.fold(n + 1) { m, y -> maxOf(m, profundidad(y, n + 1)) }
        is List<*> -> x.fold(n + 1) { m, y -> maxOf(m, profundidad(y, n + 1)) }
        is Array<*> -> x.fold(n + 1) { m, y -> maxOf(m, profundidad(y, n + 1)) }
        else -> n
    }

    /** RFC 3339 en UTC con milisegundos: lo que da Instant y acepta el validador. */
    fun fecha(ms: Long): String = Instant.ofEpochMilli(ms).toString()
}

/** El aparato: un identificador aleatorio de esta instalación (con letras: nunca un IMEI ni un número de serie). */
internal data class Aparato(val id: String, val modelo: String?)

internal data class Evento(
    val id: String,
    val ts: String,
    val tipo: Tipo,
    val codigo: String,
    val severidad: Severidad,
    val clave: String? = null,
    val traza: String? = null,
    val contexto: Map<String, Any?>? = null,
    val veces: Int = 1,
) {
    /** El evento en el orden del contrato, con lo común del aparato (que se pone al hacer el lote). */
    fun json(plataforma: String?, aparato: Aparato?): String {
        val m = LinkedHashMap<String, Any?>()
        m["id"] = id
        m["ts"] = ts
        if (plataforma != null) m["plataforma"] = plataforma
        if (aparato != null) m["aparato"] = if (aparato.modelo != null) mapOf("id" to aparato.id, "modelo" to aparato.modelo) else mapOf("id" to aparato.id)
        m["tipo"] = tipo.json
        m["codigo"] = codigo
        if (clave != null) m["clave"] = clave
        m["severidad"] = severidad.json
        if (traza != null) m["traza"] = traza
        if (contexto != null) m["contexto"] = contexto
        m["veces"] = veces
        return Json.escribe(m)
    }

    companion object {
        /** Un evento que ya cumple el contrato: lo que no cabe se recorta o se quita. */
        fun nuevo(
            ms: Long,
            tipo: Tipo,
            codigo: String?,
            severidad: Severidad,
            clave: String? = null,
            traza: String? = null,
            contexto: Map<String, Any?>? = null,
        ) = Evento(
            id = Ulid.nuevo(ms),
            ts = Contrato.fecha(ms),
            tipo = tipo,
            codigo = Contrato.codigo(codigo),
            severidad = severidad,
            clave = Contrato.clave(clave),
            traza = traza?.takeIf { it.isNotEmpty() }?.let { Contrato.recorta(it, Contrato.TRAZA) },
            contexto = Contrato.contexto(contexto),
        )
    }
}
