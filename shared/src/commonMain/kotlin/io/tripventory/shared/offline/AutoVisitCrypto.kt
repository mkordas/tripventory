package io.tripventory.shared.offline

/**
 * Encryption-at-rest contract for automatic-visit data stored on the device (TV-1199 / AP18).
 *
 * Security invariants:
 * - No custom crypto, no fallback to plaintext on real Android/iOS platforms.
 * - On key loss, corruption, or tamper, [decrypt] returns null and callers fail closed
 *   (turn automatic visits OFF and drop unsent auto receipts without touching manual offline edits).
 * - Plaintext, keys, and ciphertexts are never logged.
 */
interface AutoVisitPayloadCipher {
    /** True when hardware/OS-backed encryption is available on this platform. */
    val isAvailable: Boolean

    /** Encrypt UTF-8 plaintext into an opaque versioned envelope string. Returns null on failure. */
    fun encrypt(plaintext: String): String?

    /** Decrypt an envelope previously returned by [encrypt]. Returns null on tamper/key-loss/format error. */
    fun decrypt(envelope: String): String?

    /** Compute a keyed digest (HMAC-SHA256) for binding wake identifiers without storing raw values. */
    fun keyedDigest(input: String): String?

    companion object {
        const val ENVELOPE_PREFIX = "enc:v1:"
    }
}

/** Fail-closed cipher used on platforms without secure storage (e.g. headless JVM tests or Wasm). */
object UnavailableAutoVisitCipher : AutoVisitPayloadCipher {
    override val isAvailable: Boolean = false
    override fun encrypt(plaintext: String): String? = null
    override fun decrypt(envelope: String): String? = null
    override fun keyedDigest(input: String): String? = null
}
