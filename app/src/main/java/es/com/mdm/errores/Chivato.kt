package es.com.mdm.errores

/*
 * El corazón, sin Android: lo reportado entra en la tanda (memoria, junta repetidos) y `vuelca()` lo pasa a lotes en la
 * espera en disco, cada uno con su Idempotency-Key nueva (que ya no cambia). `cierre()` hace lo mismo de forma síncrona:
 * el proceso se va a morir y lo de memoria se perdería. Nada de aquí lanza hacia quien llama.
 */
internal class Chivato(
    @Volatile var emisor: String,
    private val version: String,
    private val cola: Cola,
    private val tanda: Tanda = Tanda(),
    private val plataforma: String? = null,
    private val aparato: Aparato? = null,
    private val reloj: () -> Long = System::currentTimeMillis,
) {
    fun reporta(
        codigo: String?,
        clave: String? = null,
        severidad: Severidad = Severidad.ERROR,
        contexto: Map<String, Any?>? = null,
        traza: String? = null,
        tipo: Tipo = Tipo.CATALOGO,
    ) {
        try { tanda.anota(Evento.nuevo(reloj(), tipo, codigo, severidad, clave, traza, contexto)) } catch (_: Throwable) { }
    }

    /** Pasa la tanda a lotes en disco. Devuelve cuántos lotes ha guardado. */
    @Synchronized
    fun vuelca(): Int = try {
        val (eventos, perdidosMemoria) = tanda.saca()
        if (perdidosMemoria > 0) cola.suma(perdidosMemoria)
        if (eventos.isEmpty()) 0 else {
            val p = cola.perdidos()
            val hechos = Lotes.construye(emisor, version, eventos, p, plataforma, aparato)
            if (hechos.descartados > 0) cola.suma(hechos.descartados)
            var n = 0
            for (l in hechos.lotes) if (cola.guarda(l, Ulid.nuevo(reloj()))) n++
            // (los perdidos ya van en el primer lote; si no se pudo guardar, guarda() los ha vuelto a sumar)
            if (hechos.lotes.isNotEmpty()) cola.descuenta(p)
            n
        }
    } catch (_: Throwable) {
        0
    }

    /** Un cierre por excepción sin recoger: al disco, ya. */
    fun cierre(error: Throwable) {
        val traza = try { error.stackTraceToString() } catch (_: Throwable) { error.javaClass.name }
        reporta(Contrato.SIN_CODIGO, null, Severidad.CATASTROFE, null, traza, Tipo.CIERRE)
        vuelca()
    }

    val pendientesEnMemoria: Int get() = tanda.tamano
}
