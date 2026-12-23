package es.com.mdm.errores

/** Un lote listo para mandar: su cuerpo tal cual (JSON, UTF-8) y lo que cuenta si hubiera que tirarlo. */
internal class Lote(val cuerpo: String, val eventos: Int, val perdidos: Int) {
    val bytes: Int get() = cuerpo.toByteArray(Charsets.UTF_8).size
    /** Lo que se pierde si se tira: sus eventos y los perdidos que ya traía. */
    val cuenta: Int get() = eventos + perdidos
}

/*
 * Hace lotes del contrato v1: hasta 50 eventos y 256 KB el cuerpo entero, contados de verdad (bytes UTF-8 del JSON final,
 * no una estimación). Los `perdidos` van en el primero. Un evento que no cabría ni solo (no pasa: la traza y el contexto ya
 * van recortados) se descarta y se cuenta.
 */
internal object Lotes {
    class Hechos(val lotes: List<Lote>, val descartados: Int)

    fun construye(
        emisor: String,
        version: String,
        eventos: List<Evento>,
        perdidos: Int,
        plataforma: String? = null,
        aparato: Aparato? = null,
        maxEventos: Int = Contrato.MAX_EVENTOS,
        maxBytes: Int = Contrato.MAX_BYTES,
    ): Hechos {
        val lotes = ArrayList<Lote>()
        var descartados = 0
        var pendientesDePerdidos = perdidos.coerceIn(0, Contrato.PERDIDOS)
        val actual = ArrayList<String>()
        var bytesActual = 0

        fun cabecera(p: Int): String {
            val sb = StringBuilder()
            sb.append("{\"v\":").append(Contrato.V).append(",\"emisor\":")
            Json.texto(emisor, sb)
            sb.append(",\"version\":")
            Json.texto(version, sb)
            if (p > 0) sb.append(",\"perdidos\":").append(p)
            sb.append(",\"eventos\":[")
            return sb.toString()
        }
        fun tam(s: String) = s.toByteArray(Charsets.UTF_8).size
        val cierre = "]}"

        fun cierra() {
            if (actual.isEmpty()) return
            val p = pendientesDePerdidos
            lotes.add(Lote(cabecera(p) + actual.joinToString(",") + cierre, actual.size, p))
            pendientesDePerdidos = 0
            actual.clear()
            bytesActual = 0
        }

        for (e in eventos) {
            val j = e.json(plataforma, aparato)
            val b = tam(j)
            val fijo = tam(cabecera(pendientesDePerdidos)) + tam(cierre)
            if (fijo + b > maxBytes) { descartados++; continue }
            val conEste = fijo + bytesActual + (if (actual.isEmpty()) 0 else 1) + b
            if (actual.isNotEmpty() && (actual.size >= maxEventos || conEste > maxBytes)) cierra()
            bytesActual += (if (actual.isEmpty()) 0 else 1) + b
            actual.add(j)
        }
        cierra()
        return Hechos(lotes, descartados)
    }
}
