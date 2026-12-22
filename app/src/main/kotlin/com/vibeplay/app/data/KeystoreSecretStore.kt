package com.vibeplay.app.data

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
 * Hardware-backed Android Keystore secret storage using AES-256-GCM.
 *
 * Used strictly for optional user-supplied credentials (e.g., Gemini API key for
 * natural-language Smart Playlist parsing). Keys are never logged, never stored in
 * plaintext, and never backed up.
 */
class KeystoreSecretStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun saveGeminiApiKey(apiKey: String): Boolean {
        val trimmed = apiKey.trim()
        if (trimmed.isEmpty()) {
            clearGeminiApiKey()
            return true
        }
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
            prefs.edit()
                .putString(KEY_GEMINI_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
                .putString(KEY_GEMINI_CT, Base64.encodeToString(ciphertext, Base64.NO_WRAP))
                .apply()
            true
        }.getOrDefault(false)
    }

    fun getGeminiApiKey(): String? {
        val ivB64 = prefs.getString(KEY_GEMINI_IV, null) ?: return null
        val ctB64 = prefs.getString(KEY_GEMINI_CT, null) ?: return null
        return runCatching {
            val iv = Base64.decode(ivB64, Base64.NO_WRAP)
            val ct = Base64.decode(ctB64, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }.getOrNull()
    }

    fun hasGeminiApiKey(): Boolean =
        prefs.contains(KEY_GEMINI_IV) && prefs.contains(KEY_GEMINI_CT)

    fun clearGeminiApiKey() {
        prefs.edit()
            .remove(KEY_GEMINI_IV)
            .remove(KEY_GEMINI_CT)
            .apply()
    }

    fun isGeminiOptInEnabled(): Boolean = prefs.getBoolean(KEY_GEMINI_OPT_IN, false)

    fun setGeminiOptInEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_GEMINI_OPT_IN, enabled).apply()
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val KEY_ALIAS = "vibeplay_gemini_api_key_v1"
        private const val PREFS_NAME = "vibeplay_secure_secrets"
        private const val KEY_GEMINI_IV = "gemini_iv"
        private const val KEY_GEMINI_CT = "gemini_ct"
        private const val KEY_GEMINI_OPT_IN = "gemini_opt_in"
    }
}
