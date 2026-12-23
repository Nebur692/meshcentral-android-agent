package es.com.mdm.errores

import android.net.TrafficStats
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI

/*
 * Un POST por HTTPS con lo que trae Android (HttpURLConnection): sin redirecciones (la llave no viaja a otro sitio), con
 * tiempos de espera y la respuesta leída con tope. NUNCA se acepta un certificado que no valide: no hay gestor de
 * confianza propio. Un fallo de red, de TLS o de tiempo devuelve null (= «reintentar más tarde», con WorkManager).
 */
internal class Red(private val urlBase: String) {
    class Respuesta(val status: Int, val cuerpo: String)

    fun post(ruta: String, cuerpo: String, cabeceras: Map<String, String> = emptyMap()): Respuesta? {
        val bytes = cuerpo.toByteArray(Charsets.UTF_8)
        val previa = TrafficStats.getThreadStatsTag()
        TrafficStats.setThreadStatsTag(ETIQUETA) // (con StrictMode, un socket sin etiqueta es un aviso)
        var c: HttpURLConnection? = null
        return try {
            c = URI(urlBase.trimEnd('/') + ruta).toURL().openConnection() as HttpURLConnection
            c.requestMethod = "POST"
            c.connectTimeout = 10_000
            c.readTimeout = 20_000
            c.useCaches = false
            c.instanceFollowRedirects = false
            c.doOutput = true
            c.setFixedLengthStreamingMode(bytes.size)
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("User-Agent", "errores-android/1")
            for ((k, v) in cabeceras) c.setRequestProperty(k, v)
            c.outputStream.use { it.write(bytes) }
            val status = c.responseCode
            val flujo = if (status >= 400) c.errorStream else c.inputStream
            Respuesta(status, flujo?.use { lee(it) }.orEmpty())
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null // (la app no ha declarado INTERNET)
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: java.net.URISyntaxException) {
            null
        } finally {
            c?.disconnect()
            TrafficStats.setThreadStatsTag(previa)
        }
    }

    private fun lee(e: InputStream, tope: Int = 64 * 1024): String {
        val buf = java.io.ByteArrayOutputStream()
        val trozo = ByteArray(8192)
        while (buf.size() < tope) {
            val n = e.read(trozo, 0, minOf(trozo.size, tope - buf.size()))
            if (n < 0) break
            buf.write(trozo, 0, n)
        }
        return buf.toString("UTF-8")
    }

    private companion object { const val ETIQUETA = 0x45525253 }
}
