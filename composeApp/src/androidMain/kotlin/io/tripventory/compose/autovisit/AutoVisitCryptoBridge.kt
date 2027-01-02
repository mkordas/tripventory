package io.tripventory.compose.autovisit

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import io.tripventory.shared.offline.AutoVisitPayloadCipher
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Android Keystore AES-256-GCM encryption for automatic-visit state, safety journal, and outbox items (TV-1199).
 * Dedicated alias isolated from auth refresh tokens. Fails closed on key loss or ciphertext tamper.
 */
actual object AutoVisitCryptoBridge {
    actual fun cipher(): AutoVisitPayloadCipher = AndroidKeystoreAutoVisitCipher
}

internal object AndroidKeystoreAutoVisitCipher : AutoVisitPayloadCipher {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "tripventory.autovisit.aes256gcm.v1"
    private const val HMAC_ALIAS = "tripventory.autovisit.hmacsha256.v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_IV_LENGTH = 12
    private const val GCM_TAG_BITS = 128

    override val isAvailable: Boolean
        get() = runCatching { getOrCreateAesKey() != null }.getOrDefault(false)

    override fun encrypt(plaintext: String): String? = runCatching {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateAesKey())
        val iv = cipher.iv
        if (iv.size != GCM_IV_LENGTH) return null
        val ct = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val out = ByteArray(iv.size + ct.size)
        iv.copyInto(out, 0)
        ct.copyInto(out, iv.size)
        AutoVisitPayloadCipher.ENVELOPE_PREFIX + Base64.encodeToString(out, Base64.NO_WRAP)
    }.getOrNull()

    override fun decrypt(envelope: String): String? {
        if (!envelope.startsWith(AutoVisitPayloadCipher.ENVELOPE_PREFIX)) return null
        return runCatching {
            val payload = Base64.decode(envelope.removePrefix(AutoVisitPayloadCipher.ENVELOPE_PREFIX), Base64.NO_WRAP)
            if (payload.size <= GCM_IV_LENGTH) return null
            val iv = payload.copyOfRange(0, GCM_IV_LENGTH)
            val ct = payload.copyOfRange(GCM_IV_LENGTH, payload.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateAesKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.doFinal(ct).toString(Charsets.UTF_8)
        }.getOrNull()
    }

    override fun keyedDigest(input: String): String? = runCatching {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(getOrCreateHmacKey())
        mac.doFinal(input.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }.getOrNull()

    private fun getOrCreateAesKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUnlockedDeviceRequired(false)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    private fun getOrCreateHmacKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(HMAC_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(HMAC_ALIAS, KeyProperties.PURPOSE_SIGN)
            .setUnlockedDeviceRequired(false)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }
}
