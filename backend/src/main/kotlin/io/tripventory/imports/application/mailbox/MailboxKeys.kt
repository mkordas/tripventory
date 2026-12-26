package io.tripventory.imports.application.mailbox

import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Dedicated vault handles. Keep previous versions available until their last reference expires. */
internal class MailboxKeys(
    private val current: Int,
    encryption: Map<Int, SecretKey>,
    lookup: Map<Int, SecretKey>,
) {
    private val encryption = encryption.toMap()
    private val lookup = lookup.toSortedMap()
    private val random = SecureRandom()

    init {
        require(current in encryption && current in lookup)
    }

    val probes = digests("mailbox-key-check")

    fun bindings(subject: String) = digests("mailbox\u0000https://accounts.google.com\u0000$subject")

    private fun digests(input: String): Map<Int, ByteArray> = lookup.mapValues { (_, key) ->
        Mac.getInstance("HmacSHA256").run {
            init(key)
            doFinal(input.encodeToByteArray())
        }
    }

    fun seal(value: String, context: String): ByteArray {
        val iv = ByteArray(12).also(random::nextBytes)
        val ciphertext = cipher(Cipher.ENCRYPT_MODE, current, iv, context).doFinal(value.encodeToByteArray())
        return ByteBuffer.allocate(4 + iv.size + ciphertext.size).putInt(current).put(iv).put(ciphertext).array()
    }

    fun open(value: ByteArray, context: String): String {
        val buffer = ByteBuffer.wrap(value)
        val version = buffer.int
        val iv = ByteArray(12)
        buffer.get(iv)
        return cipher(Cipher.DECRYPT_MODE, version, iv, context)
            .doFinal(value, buffer.position(), buffer.remaining()).decodeToString(throwOnInvalidSequence = true)
    }

    private fun cipher(mode: Int, version: Int, iv: ByteArray, context: String) =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, encryption.getValue(version), GCMParameterSpec(128, iv))
            updateAAD("gmail:$version:$context".encodeToByteArray())
        }
}
