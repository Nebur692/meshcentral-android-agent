package es.com.mdm.errores

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/*
 * La llave de esta instalación, cifrada con una clave AES-256-GCM del Android Keystore (no se puede sacar del aparato).
 * En disco va [largo del IV][IV][cifrado]. Si no se puede descifrar (copia restaurada en otro aparato, clave del
 * Keystore perdida), se borra y la instalación vuelve a darse de alta: es como una instalación nueva.
 * El fichero vive en noBackupFilesDir: nunca va en las copias de seguridad.
 */
internal class Cofre(dir: File) {
    private val fichero = File(dir, "llave")

    fun lee(): String? {
        if (!fichero.exists()) return null
        return try {
            val todo = fichero.readBytes()
            val n = todo[0].toInt()
            require(n in 12..16 && todo.size > 1 + n)
            val c = Cipher.getInstance(TRANSFORMACION)
            c.init(Cipher.DECRYPT_MODE, clave(crear = false) ?: return borraYNada(), GCMParameterSpec(128, todo, 1, n))
            String(c.doFinal(todo, 1 + n, todo.size - 1 - n), Charsets.UTF_8).takeIf { it.isNotEmpty() }
        } catch (_: GeneralSecurityException) { borraYNada() } catch (_: IllegalArgumentException) { borraYNada() }
        catch (_: java.io.IOException) { borraYNada() } catch (_: IllegalStateException) { borraYNada() }
    }

    fun guarda(llave: String): Boolean = try {
        val c = Cipher.getInstance(TRANSFORMACION)
        c.init(Cipher.ENCRYPT_MODE, clave(crear = true))
        val iv = c.iv
        val cifrado = c.doFinal(llave.toByteArray(Charsets.UTF_8))
        val parcial = File(fichero.parentFile, ".llave.parcial")
        parcial.writeBytes(byteArrayOf(iv.size.toByte()) + iv + cifrado)
        parcial.renameTo(fichero)
    } catch (_: Exception) {
        false
    }

    fun borra() { fichero.delete() }

    private fun borraYNada(): String? { borra(); return null }

    private fun clave(crear: Boolean): SecretKey? {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        if (!crear) return null
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return g.generateKey()
    }

    private companion object {
        const val ALIAS = "errores.cofre"
        const val TRANSFORMACION = "AES/GCM/NoPadding"
    }
}
