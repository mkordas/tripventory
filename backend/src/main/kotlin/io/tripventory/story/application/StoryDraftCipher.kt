package io.tripventory.story.application

import org.springframework.beans.factory.annotation.Value
import org.springframework.core.env.Environment
import org.springframework.stereotype.Component
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM authenticated encryption at rest for temporary Travel Story drafts (OD-61).
 * - Uses `tripventory.intelligence.drafts.encryption-key-base64` (32-byte Base64 key).
 * - Fails closed in the `prod` profile when no key is configured.
 * - Uses an ephemeral per-instance random key in non-prod profiles if unset (never a hardcoded secret).
 */
@Component
class StoryDraftCipher(
    @Value("\${tripventory.intelligence.drafts.encryption-key-base64:}") base64Key: String,
    environment: Environment
) {
    private val keySpec: SecretKeySpec
    private val random = SecureRandom()

    init {
        val raw = base64Key.trim()
        val keyBytes = if (raw.isNotEmpty()) {
            val decoded = Base64.getDecoder().decode(raw)
            require(decoded.size == 32) { "Draft encryption key must decode to exactly 32 bytes (AES-256)" }
            decoded
        } else {
            val isProd = environment.activeProfiles.any { it.contains("prod", ignoreCase = true) }
            if (isProd) {
                error("TRIPVENTORY_STORY_DRAFT_KEY_BASE64 must be set in production to encrypt story drafts")
            }
            ByteArray(32).also(random::nextBytes)
        }
        keySpec = SecretKeySpec(keyBytes, "AES")
    }

    fun encryptBytes(plain: ByteArray, aad: ByteArray? = null): ByteArray {
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keySpec, GCMParameterSpec(TAG_BITS, iv))
        if (aad != null && aad.isNotEmpty()) cipher.updateAAD(aad)
        val encrypted = cipher.doFinal(plain)
        return ByteBuffer.allocate(IV_BYTES + encrypted.size).put(iv).put(encrypted).array()
    }

    fun decryptBytes(blob: ByteArray, aad: ByteArray? = null): ByteArray {
        require(blob.size >= IV_BYTES + TAG_BYTES) { "Encrypted draft payload is corrupted" }
        val iv = blob.copyOfRange(0, IV_BYTES)
        val cipherText = blob.copyOfRange(IV_BYTES, blob.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, keySpec, GCMParameterSpec(TAG_BITS, iv))
        if (aad != null && aad.isNotEmpty()) cipher.updateAAD(aad)
        return cipher.doFinal(cipherText)
    }

    fun encryptText(text: String, aad: ByteArray? = null): ByteArray =
        encryptBytes(text.toByteArray(StandardCharsets.UTF_8), aad)

    fun decryptText(blob: ByteArray?, aad: ByteArray? = null): String =
        if (blob == null || blob.isEmpty()) "" else String(decryptBytes(blob, aad), StandardCharsets.UTF_8)

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
        private const val TAG_BYTES = TAG_BITS / 8
    }
}
