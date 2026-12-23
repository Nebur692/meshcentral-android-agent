package es.com.mdm.errores

import java.security.SecureRandom
import java.util.Random

/* ULID (Crockford, sin I, L, O ni U): 10 letras de tiempo (ms) y 16 de azar. 256 es múltiplo de 32: quedarse con los
 * 5 bits bajos de cada byte no tuerce el reparto. Ordenados por nombre, salen por orden de creación (al milisegundo). */
internal object Ulid {
    private const val B32 = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    private val azar: Random by lazy { SecureRandom() }
    private val FORMA = Regex("^[0-9A-HJKMNP-TV-Z]{26}$")

    fun valido(s: String) = FORMA.matches(s)

    private var ultimoMs = -1L
    private val ultimoAzar = IntArray(16)

    /* MONÓTONO: dos del mismo milisegundo (o con el reloj hacia atrás) salen en orden de creación: el segundo es el
     * primero + 1. La espera en disco ordena por nombre, y dos lotes guardados en el mismo ms salían cambiados. */
    @Synchronized
    fun nuevo(ms: Long, r: Random = azar): String {
        if (ms > ultimoMs) {
            ultimoMs = ms
            val b = ByteArray(16).also { r.nextBytes(it) }
            for (i in 0 until 16) ultimoAzar[i] = b[i].toInt() and 31
        } else {
            var i = 15
            while (i >= 0) { ultimoAzar[i]++; if (ultimoAzar[i] < 32) break; ultimoAzar[i] = 0; i-- }
        }
        val sb = CharArray(26)
        var t = ultimoMs
        for (k in 9 downTo 0) { sb[k] = B32[(t and 31).toInt()]; t = t ushr 5 }
        for (k in 0 until 16) sb[10 + k] = B32[ultimoAzar[k]]
        return String(sb)
    }
}

/* El identificador del aparato: 16 caracteres aleatorios de esta instalación, empezando por letra (el contrato exige al
 * menos una: así un número de serie o un IMEI no puede pasar por uno). Nunca sale de nada del aparato. */
internal object IdAparato {
    private const val LETRAS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
    private const val TODO = LETRAS + "0123456789"

    fun nuevo(r: Random = SecureRandom()): String {
        val sb = StringBuilder(16)
        sb.append(LETRAS[r.nextInt(LETRAS.length)])
        repeat(15) { sb.append(TODO[r.nextInt(TODO.length)]) }
        return sb.toString()
    }
}
