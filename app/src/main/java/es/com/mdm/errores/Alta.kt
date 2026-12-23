package es.com.mdm.errores

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.ProviderException
import java.security.spec.ECGenParameterSpec

/*
 * EL ALTA DE ESTA INSTALACIÓN, con la atestación del chip:
 *  1. POST /v1/errores/instalaciones/reto { app } -> { reto, caduca }
 *  2. una llave EC P-256 en el Android Keystore (StrongBox si lo hay; si no, el TEE) con ese reto en la atestación;
 *  3. POST /v1/errores/instalaciones { app, reto, llave_publica (SPKI base64), cadena: [certificados base64] }
 *     -> { llave, emisor, cuota_dia }.
 * La respuesta puede venir dentro de `datos` (el sobre del servidor) o suelta.
 */
internal class Alta(private val ctx: Context, private val red: Red, private val app: String) {
    sealed interface Resultado {
        class Hecha(val llave: String, val emisor: String?) : Resultado
        object Reintentar : Resultado
        class Rechazada(val status: Int?) : Resultado
    }

    fun hace(): Resultado {
        val r1 = red.post("/v1/errores/instalaciones/reto", JSONObject().put("app", app).toString()) ?: return Resultado.Reintentar
        when (decide(r1.status)) {
            Decision.REINTENTAR -> return Resultado.Reintentar
            Decision.TIRAR -> return Resultado.Rechazada(r1.status)
            Decision.HECHO -> Unit
        }
        val reto = datos(r1.cuerpo)?.optString("reto").orEmpty()
        if (!RETO.matches(reto)) return Resultado.Rechazada(r1.status)

        val nueva = try { creaLlave(reto) } catch (_: Exception) { null } ?: return Resultado.Rechazada(null)
        val cuerpo = JSONObject()
            .put("app", app)
            .put("reto", reto)
            .put("llave_publica", nueva.first)
            .put("cadena", JSONArray(nueva.second))
            .toString()
        val r2 = red.post("/v1/errores/instalaciones", cuerpo) ?: return Resultado.Reintentar
        return when (decide(r2.status)) {
            Decision.REINTENTAR -> Resultado.Reintentar
            Decision.TIRAR -> Resultado.Rechazada(r2.status)
            Decision.HECHO -> {
                val d = datos(r2.cuerpo)
                val llave = d?.optString("llave").orEmpty()
                val emisor = d?.optString("emisor")?.takeIf { Contrato.emisorValido(it) }
                if (llave.isEmpty() || llave.length > 512) Resultado.Rechazada(r2.status) else Resultado.Hecha(llave, emisor)
            }
        }
    }

    private fun datos(texto: String): JSONObject? = try {
        val o = JSONObject(texto)
        o.optJSONObject("datos") ?: o
    } catch (_: JSONException) {
        null
    }

    /* La llave del chip con el reto en su atestación: (SPKI base64, cadena de certificados en base64). */
    private fun creaLlave(reto: String): Pair<String, List<String>> {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        ks.deleteEntry(ALIAS)
        val desafio = reto.toByteArray(Charsets.US_ASCII)
        val conStrongBox = Build.VERSION.SDK_INT >= 28 && ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
        val publica = try {
            genera(desafio, conStrongBox)
        } catch (e: ProviderException) {
            // (StrongBoxUnavailableException es un ProviderException; algún fabricante lanza otro: se prueba el TEE)
            if (conStrongBox) genera(desafio, false) else throw e
        }
        val cadena = ks.getCertificateChain(ALIAS)?.map { Base64.encodeToString(it.encoded, Base64.NO_WRAP) }.orEmpty()
        return Base64.encodeToString(publica, Base64.NO_WRAP) to cadena
    }

    private fun genera(desafio: ByteArray, strongBox: Boolean): ByteArray {
        val b = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setAttestationChallenge(desafio)
        if (strongBox && Build.VERSION.SDK_INT >= 28) b.setIsStrongBoxBacked(true)
        return KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
            .apply { initialize(b.build()) }
            .generateKeyPair().public.encoded
    }

    private companion object {
        const val ALIAS = "errores.alta"
        val RETO = Regex("^[A-Za-z0-9_-]{16,128}$")
    }
}
