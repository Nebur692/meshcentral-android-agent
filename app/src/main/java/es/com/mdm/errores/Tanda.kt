package es.com.mdm.errores

import java.security.MessageDigest

/*
 * La tanda en memoria: lo reportado desde el último volcado a disco. JUNTA LOS REPETIDOS: el mismo tipo, código, clave,
 * severidad, traza y contexto es UN evento con `veces` (hasta 10.000). Con un tope de eventos distintos: lo que no cabe se
 * cuenta como perdido (y viaja en `perdidos` del siguiente lote). Segura entre hilos.
 */
internal class Tanda(private val tope: Int = Contrato.MAX_EVENTOS * 4) {
    private val pendientes = LinkedHashMap<String, Evento>()
    private var perdidos = 0

    @Synchronized
    fun anota(e: Evento) {
        val k = firma(e)
        val hay = pendientes[k]
        if (hay != null) {
            pendientes[k] = hay.copy(veces = minOf(hay.veces + e.veces, Contrato.VECES))
            return
        }
        if (pendientes.size >= tope) { perdidos = minOf(perdidos + 1, Contrato.PERDIDOS); return }
        pendientes[k] = e
    }

    /** Lo pendiente y los perdidos, y la tanda queda vacía. */
    @Synchronized
    fun saca(): Pair<List<Evento>, Int> {
        val r = pendientes.values.toList() to perdidos
        pendientes.clear()
        perdidos = 0
        return r
    }

    @get:Synchronized
    val tamano: Int get() = pendientes.size

    companion object {
        fun firma(e: Evento): String {
            val partes = listOf(e.tipo.json, e.codigo, e.clave.orEmpty(), e.severidad.json, e.traza.orEmpty(), e.contexto?.let { Json.escribe(it) }.orEmpty())
            val h = MessageDigest.getInstance("SHA-1").digest(partes.joinToString("\u0000").toByteArray(Charsets.UTF_8))
            return h.joinToString("") { "%02x".format(it) }
        }
    }
}
