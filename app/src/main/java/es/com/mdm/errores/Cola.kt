package es.com.mdm.errores

import java.io.File

/*
 * LA ESPERA EN DISCO: los lotes que aún no han llegado, uno por fichero «<idempotencia>.<cuenta>.lote», con el cuerpo
 * EXACTO que se manda. El nombre lleva la Idempotency-Key, así que un reintento manda siempre la MISMA (el receptor no
 * duplica nada) y la cuenta (eventos + perdidos que trae) para saber qué se pierde si se tira sin tener que leerlo.
 *  - Escritura atómica (fichero parcial y renombrar): un cierre a mitad no deja un lote roto.
 *  - Con tope de bytes: por encima, fuera los más viejos, y se cuentan en `perdidos` (fichero aparte, sobrevive al
 *    reinicio), que viaja en el siguiente lote.
 * Segura entre hilos del mismo proceso (la librería usa una sola por proceso).
 */
internal class Cola(private val dir: File, private val maxBytes: Long = 2L * 1024 * 1024) {
    class Entrada(val fichero: File, val idem: String, val cuenta: Int)

    private val ficheroPerdidos = File(dir, "perdidos")

    init {
        dir.mkdirs()
        dir.listFiles()?.filter { it.name.endsWith(".parcial") }?.forEach { it.delete() }
    }

    /** Guarda un lote con su Idempotency-Key. Si no se puede escribir, lo que llevaba cuenta como perdido. */
    @Synchronized
    fun guarda(lote: Lote, idem: String): Boolean {
        val nombre = "$idem.${lote.cuenta}.lote"
        val ok = escribeAtomico(File(dir, nombre), lote.cuerpo)
        if (!ok) { suma(lote.cuenta); return false }
        recorta()
        return true
    }

    /** Lo que espera, del más viejo al más nuevo. */
    @Synchronized
    fun entradas(): List<Entrada> {
        val todos = dir.listFiles() ?: return emptyList()
        return todos.mapNotNull { f ->
            val m = NOMBRE.matchEntire(f.name) ?: return@mapNotNull null
            Entrada(f, m.groupValues[1], m.groupValues[2].toInt())
        }.sortedBy { it.fichero.name }
    }

    @Synchronized
    fun lee(e: Entrada): String? = try { e.fichero.readText(Charsets.UTF_8) } catch (_: Exception) { null }

    /** Llegó: fuera. */
    @Synchronized
    fun hecho(e: Entrada) { e.fichero.delete() }

    /** No se puede mandar nunca (o está roto): fuera, y cuenta como perdido. */
    @Synchronized
    fun tira(e: Entrada) { if (e.fichero.delete()) suma(e.cuenta) }

    @Synchronized
    fun perdidos(): Int = try { ficheroPerdidos.readText().trim().toInt().coerceIn(0, Contrato.PERDIDOS) } catch (_: Exception) { 0 }

    @Synchronized
    fun suma(n: Int) { if (n > 0) pon(perdidos().toLong() + n) }

    @Synchronized
    fun descuenta(n: Int) { if (n > 0) pon(perdidos().toLong() - n) }

    private fun pon(n: Long) {
        val v = n.coerceIn(0, Contrato.PERDIDOS.toLong())
        if (v == 0L) ficheroPerdidos.delete() else escribeAtomico(ficheroPerdidos, v.toString())
    }

    @get:Synchronized
    val bytes: Long get() = entradas().sumOf { it.fichero.length() }

    /* Por encima del tope, fuera los más viejos (y se cuentan). */
    private fun recorta() {
        val todas = entradas()
        var total = todas.sumOf { it.fichero.length() }
        for (e in todas) {
            if (total <= maxBytes) break
            val tam = e.fichero.length()
            tira(e)
            total -= tam
        }
    }

    private fun escribeAtomico(destino: File, texto: String): Boolean = try {
        val parcial = File(dir, "." + destino.name + ".parcial")
        parcial.writeText(texto, Charsets.UTF_8)
        if (!parcial.renameTo(destino)) { parcial.delete(); false } else true
    } catch (_: Exception) {
        false
    }

    companion object {
        private val NOMBRE = Regex("^([0-9A-HJKMNP-TV-Z]{26})\\.(\\d{1,7})\\.lote$")
    }
}
