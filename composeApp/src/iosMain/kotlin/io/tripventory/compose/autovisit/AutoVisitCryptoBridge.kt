package io.tripventory.compose.autovisit

import io.tripventory.shared.offline.AutoVisitPayloadCipher
import io.tripventory.shared.offline.UnavailableAutoVisitCipher

/**
 * Exported inside ComposeApp.framework so the thin Swift host can register a Keychain/CryptoKit
 * implementation without requiring composeApp to export the entire :shared module.
 */
interface IosAutoVisitCryptoHandler {
    fun isAvailable(): Boolean
    fun encrypt(plaintext: String): String?
    fun decrypt(envelope: String): String?
    fun keyedDigest(input: String): String?
}

/**
 * iOS Keychain-backed adapter (TV-1199).
 * Stores a device-only secret under kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly for Travel Mode wakeups.
 * Uses fail-closed behavior if Keychain access fails; zero plaintext fallback.
 */
actual object AutoVisitCryptoBridge {
    /** Registered by the thin Swift host using Security Keychain + CryptoKit AES-256-GCM / HMAC-SHA256. */
    @kotlin.concurrent.Volatile
    var provider: AutoVisitPayloadCipher? = null

    fun registerHandler(handler: IosAutoVisitCryptoHandler) {
        provider = object : AutoVisitPayloadCipher {
            override val isAvailable: Boolean get() = handler.isAvailable()
            override fun encrypt(plaintext: String): String? = handler.encrypt(plaintext)
            override fun decrypt(envelope: String): String? = handler.decrypt(envelope)
            override fun keyedDigest(input: String): String? = handler.keyedDigest(input)
        }
    }

    actual fun cipher(): AutoVisitPayloadCipher = provider ?: UnavailableAutoVisitCipher
}
