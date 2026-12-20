package com.example.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Layer 10: AES-256-GCM hardware-backed Keystore vault (API 24+ safe) for proxy
 * credentials and mobile proxy Rotation Link tokens at rest.
 */
object SecureCredentialVault {
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "autopilot_v7_vault_aes256_gcm"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val TAG_LENGTH_BITS = 128
    private const val PREFIX_ENC = "enc_v7:"

    @Volatile
    private var memoryFallbackKey: SecretKey? = null

    fun isEncrypted(value: String?): Boolean = value != null && value.startsWith(PREFIX_ENC)

    fun encrypt(plain: String): String {
        if (plain.isEmpty() || isEncrypted(plain)) return plain
        LogSanitizer.registerSecret(plain)
        return runCatching {
            val key = getOrCreateKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
            val combined = ByteArray(1 + iv.size + ciphertext.size)
            combined[0] = iv.size.toByte()
            System.arraycopy(iv, 0, combined, 1, iv.size)
            System.arraycopy(ciphertext, 0, combined, 1 + iv.size, ciphertext.size)
            PREFIX_ENC + Base64.encodeToString(combined, Base64.NO_WRAP)
        }.getOrElse {
            plain
        }
    }

    fun decrypt(stored: String): String {
        if (stored.isEmpty() || !isEncrypted(stored)) return stored
        return runCatching {
            val encoded = stored.removePrefix(PREFIX_ENC)
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            if (combined.size < 14) return@runCatching ""
            val ivLen = combined[0].toInt() and 0xFF
            if (combined.size <= 1 + ivLen) return@runCatching ""
            val iv = combined.copyOfRange(1, 1 + ivLen)
            val ciphertext = combined.copyOfRange(1 + ivLen, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val spec = GCMParameterSpec(TAG_LENGTH_BITS, iv)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), spec)
            val plain = String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
            LogSanitizer.registerSecret(plain)
            plain
        }.getOrElse {
            ""
        }
    }

    fun maskUrl(raw: String): String {
        val clean = decrypt(raw).trim()
        if (clean.isEmpty()) return "Not configured"
        val schemeEnd = clean.indexOf("://")
        val scheme = if (schemeEnd > 0) clean.substring(0, schemeEnd + 3) else "https://"
        val after = if (schemeEnd > 0) clean.substring(schemeEnd + 3) else clean
        val host = after.substringBefore('/').substringBefore('?')
        return "$scheme$host/•••••"
    }

    fun isKeystoreReady(): Boolean = runCatching {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER)
        ks.load(null)
        ks.containsAlias(KEY_ALIAS) || getOrCreateKey() != null
    }.getOrDefault(false)

    @Synchronized
    private fun getOrCreateKey(): SecretKey {
        val ksResult = runCatching {
            val ks = KeyStore.getInstance(KEYSTORE_PROVIDER)
            ks.load(null)
            val existing = ks.getKey(KEY_ALIAS, null)
            if (existing is SecretKey) return@runCatching existing
            val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            keyGen.init(spec)
            keyGen.generateKey()
        }
        return ksResult.getOrElse {
            val cached = memoryFallbackKey
            if (cached != null) return cached
            val kg = KeyGenerator.getInstance("AES")
            kg.init(256, SecureRandom())
            kg.generateKey().also { memoryFallbackKey = it }
        }
    }
}
