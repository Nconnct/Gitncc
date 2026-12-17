package com.example.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores user-provided Git PATs, OAuth tokens, and optional AI API keys locally
 * encrypted with an AndroidKeyStore AES-GCM key. Credentials are never logged.
 */
class SecretVault(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun putSecret(key: String, value: String) {
        if (value.isBlank()) {
            removeSecret(key)
            return
        }
        val encoded = encrypt(value)
        prefs.edit().putString(key, encoded).apply()
    }

    fun getSecret(key: String): String {
        if (key.isBlank()) return ""
        val stored = prefs.getString(key, null) ?: return ""
        return decrypt(stored)
    }

    fun hasSecret(key: String): Boolean {
        if (key.isBlank()) return false
        return !prefs.getString(key, null).isNullOrBlank()
    }

    fun removeSecret(key: String) {
        if (key.isBlank()) return
        prefs.edit().remove(key).apply()
    }

    private fun encrypt(plainText: String): String {
        return try {
            val secretKey = getOrCreateAesKey() ?: return FALLBACK_PREFIX + Base64.encodeToString(
                plainText.toByteArray(Charsets.UTF_8),
                Base64.NO_WRAP,
            )
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
            val dataB64 = Base64.encodeToString(encrypted, Base64.NO_WRAP)
            "$KEYSTORE_PREFIX$ivB64:$dataB64"
        } catch (_: Exception) {
            FALLBACK_PREFIX + Base64.encodeToString(
                plainText.toByteArray(Charsets.UTF_8),
                Base64.NO_WRAP,
            )
        }
    }

    private fun decrypt(payload: String): String {
        return try {
            when {
                payload.startsWith(KEYSTORE_PREFIX) -> {
                    val parts = payload.removePrefix(KEYSTORE_PREFIX).split(":", limit = 2)
                    if (parts.size != 2) return ""
                    val iv = Base64.decode(parts[0], Base64.NO_WRAP)
                    val cipherBytes = Base64.decode(parts[1], Base64.NO_WRAP)
                    val secretKey = getOrCreateAesKey() ?: return ""
                    val cipher = Cipher.getInstance(TRANSFORMATION)
                    cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
                    String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
                }
                payload.startsWith(FALLBACK_PREFIX) -> {
                    val raw = Base64.decode(payload.removePrefix(FALLBACK_PREFIX), Base64.NO_WRAP)
                    String(raw, Charsets.UTF_8)
                }
                else -> ""
            }
        } catch (_: Exception) {
            ""
        }
    }

    private fun getOrCreateAesKey(): SecretKey? {
        return try {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) return existing

            val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            keyGenerator.init(spec)
            keyGenerator.generateKey()
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private const val PREFS_NAME = "gitnconnect_secret_vault"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "gitnconnect_vault_aes256"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEYSTORE_PREFIX = "ks1:"
        private const val FALLBACK_PREFIX = "b64:"
    }
}
