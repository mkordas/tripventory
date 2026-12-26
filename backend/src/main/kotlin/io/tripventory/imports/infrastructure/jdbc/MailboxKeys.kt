package io.tripventory.imports.infrastructure.jdbc

import io.tripventory.imports.application.mailbox.MailboxOwner
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class MailboxKey(
    val version: Int,
    private val message: SecretKey,
    private val booking: SecretKey,
    private val segment: SecretKey
) {
    fun witness(connection: UUID, parts: List<String>): String {
        val framed = parts.joinToString("") { "${it.length}:$it" }
        return java.util.Base64.getEncoder().encodeToString(digest(message, "page/$connection/$framed"))
    }

    fun message(connection: UUID, id: String) = digest(message, "message/$connection/$id")
    fun booking(connection: UUID, ref: String) = digest(booking, "booking/$connection/carrier.example/$ref")
    fun segment(connection: UUID, ref: String, leg: String) =
        digest(segment, "segment/$connection/carrier.example/$ref/$leg")

    private fun digest(key: SecretKey, value: String): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(key) }.doFinal(value.encodeToByteArray())
}

/** Supplied only by tests. A rotation keeps referenced HMAC versions readable without renewing rows. */
internal class MailboxKeys(
    private val encryption: SecretKey, val current: MailboxKey, previous: List<MailboxKey> = emptyList()
) {
    val readable = listOf(current) + previous
    private val random = SecureRandom()
    private val mapper = jacksonObjectMapper()

    init {
        require(readable.map { it.version }.distinct().size == readable.size)
    }

    fun seal(owner: MailboxOwner, id: UUID?, value: Any): ByteArray {
        val nonce = ByteArray(12).also(random::nextBytes)
        return nonce + cipher(owner, id, nonce, Cipher.ENCRYPT_MODE).doFinal(mapper.writeValueAsBytes(value))
    }

    fun <T> open(owner: MailboxOwner, id: UUID?, bytes: ByteArray, type: Class<T>): T {
        val plaintext = cipher(owner, id, bytes.copyOf(12), Cipher.DECRYPT_MODE)
            .doFinal(bytes, 12, bytes.size - 12)
        return mapper.readValue(plaintext, type)
    }

    private fun cipher(owner: MailboxOwner, id: UUID?, nonce: ByteArray, mode: Int) =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, encryption, GCMParameterSpec(128, nonce))
            updateAAD("mailbox/v1/${owner.user}/${owner.connection}/$id".encodeToByteArray())
        }
}
