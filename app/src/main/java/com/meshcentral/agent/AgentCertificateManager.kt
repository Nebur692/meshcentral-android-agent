package com.meshcentral.agent

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.KeyProtection
import android.util.Base64
import android.util.Log
import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import javax.security.auth.x500.X500Principal

/**
 * The agent's identity (certificate and private key), kept in the Android Keystore so the key never leaves it.
 * Shared by the activity and the background service. An identity saved by older versions in the preferences
 * is moved into the Keystore once and then removed from the preferences.
 *
 * La identidad del agente (certificado y clave privada), guardada en el almacén de claves de Android para que
 * la clave nunca salga de él. La usan la actividad y el servicio. Una identidad que versiones anteriores dejaran
 * en las preferencias se pasa al almacén una vez y se borra de las preferencias.
 */
object AgentCertificateManager {
    private const val TAG = "AgentCertificate"
    private const val PREF_NAME = "meshagent"
    private const val PREF_AGENT_CERT = "agentCert"
    private const val PREF_AGENT_KEY = "agentKey"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val AGENT_KEY_ALIAS = "meshcentral-agent-identity"
    private const val ONE_DAY_MILLIS = 24L * 60L * 60L * 1000L
    private const val CERTIFICATE_LIFETIME_MILLIS = 20L * 365L * ONE_DAY_MILLIS

    /** True when the identity is loaded. / Verdadero si la identidad queda cargada. */
    @Synchronized
    fun ensureAgentCertificate(context: Context): Boolean {
        if ((agentCertificate != null) && (agentCertificateKey != null)) return true
        val sharedPreferences = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return try {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (!keyStore.containsAlias(AGENT_KEY_ALIAS)) {
                val certb64 = sharedPreferences.getString(PREF_AGENT_CERT, null)
                val keyb64 = sharedPreferences.getString(PREF_AGENT_KEY, null)
                if ((certb64 != null) && (keyb64 != null)) importLegacyIdentity(keyStore, certb64, keyb64)
                else generateIdentity()
            }
            agentCertificate = keyStore.getCertificate(AGENT_KEY_ALIAS) as X509Certificate
            agentCertificateKey = keyStore.getKey(AGENT_KEY_ALIAS, null) as PrivateKey
            sharedPreferences.edit().remove(PREF_AGENT_CERT).remove(PREF_AGENT_KEY).apply()
            true
        } catch (error: Exception) {
            Log.e(TAG, "Unable to load or create agent identity", error)
            agentCertificate = null
            agentCertificateKey = null
            false
        }
    }

    private fun importLegacyIdentity(keyStore: KeyStore, certb64: String, keyb64: String) {
        val certificate = CertificateFactory.getInstance("X509").generateCertificate(
            ByteArrayInputStream(Base64.decode(certb64, Base64.DEFAULT))
        ) as X509Certificate
        val privateKey = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(Base64.decode(keyb64, Base64.DEFAULT)))
        val protection = KeyProtection.Builder(KeyProperties.PURPOSE_SIGN)
            .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384)
            .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
            .build()
        keyStore.setEntry(AGENT_KEY_ALIAS, KeyStore.PrivateKeyEntry(privateKey, arrayOf(certificate)), protection)
    }

    private fun generateIdentity() {
        val keyGen = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, ANDROID_KEYSTORE)
        val now = System.currentTimeMillis()
        keyGen.initialize(
            KeyGenParameterSpec.Builder(AGENT_KEY_ALIAS, KeyProperties.PURPOSE_SIGN)
                .setKeySize(2048)
                .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384)
                .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                .setCertificateSubject(X500Principal("CN=android.agent.meshcentral.com"))
                .setCertificateSerialNumber(BigInteger(63, SecureRandom()).max(BigInteger.ONE))
                .setCertificateNotBefore(Date(now - ONE_DAY_MILLIS))
                .setCertificateNotAfter(Date(now + CERTIFICATE_LIFETIME_MILLIS))
                .build()
        )
        keyGen.generateKeyPair()
    }
}
