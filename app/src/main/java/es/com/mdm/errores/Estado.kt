package es.com.mdm.errores

import java.io.File
import java.util.Properties

/*
 * Lo poco que la librería recuerda de esta instalación (texto plano, sin secretos: la llave va aparte y cifrada):
 * el identificador del aparato, el emisor que dio el alta, cuándo se rechazó el alta por última vez y si la
 * instalación está cortada (su llave revocada: no se vuelve a dar de alta sola, o cortarla no serviría de nada).
 */
internal class Estado(dir: File) {
    private val fichero = File(dir, "estado.properties")
    private val p = Properties()

    init {
        dir.mkdirs()
        try { if (fichero.exists()) fichero.inputStream().use { p.load(it) } } catch (_: Exception) { p.clear() }
    }

    @get:Synchronized @set:Synchronized
    var aparato: String?
        get() = p.getProperty("aparato")?.takeIf { Contrato.aparatoValido(it) }
        set(v) = pon("aparato", v)

    @get:Synchronized @set:Synchronized
    var emisor: String?
        get() = p.getProperty("emisor")?.takeIf { Contrato.emisorValido(it) }
        set(v) = pon("emisor", v)

    @get:Synchronized @set:Synchronized
    var altaRechazadaMs: Long
        get() = p.getProperty("alta_rechazada")?.toLongOrNull() ?: 0L
        set(v) = pon("alta_rechazada", if (v > 0) v.toString() else null)

    @get:Synchronized @set:Synchronized
    var cortada: Boolean
        get() = p.getProperty("cortada") == "1"
        set(v) = pon("cortada", if (v) "1" else null)

    /** El identificador del aparato; si no hay, uno nuevo (y se guarda). */
    @Synchronized
    fun aparatoOCrea(): String = aparato ?: IdAparato.nuevo().also { aparato = it }

    private fun pon(k: String, v: String?) {
        if (v == null) p.remove(k) else p.setProperty(k, v)
        try {
            val parcial = File(fichero.parentFile, "." + fichero.name + ".parcial")
            parcial.outputStream().use { p.store(it, null) }
            if (!parcial.renameTo(fichero)) parcial.delete()
        } catch (_: Exception) { }
    }
}
