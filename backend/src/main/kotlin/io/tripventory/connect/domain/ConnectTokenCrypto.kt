package io.tripventory.connect.domain

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Cryptographic helpers for Tripventory Connect opaque tokens, PKCE S256 verification, and payload hashing.
 * Prefixed tokens enable strict cross-surface isolation and deterministic log redaction.
 */
object ConnectTokenCrypto {
    const val ACCESS_TOKEN_PREFIX = "tvc_at_"
    const val REFRESH_TOKEN_PREFIX = "tvc_rt_"
    const val AUTH_CODE_PREFIX = "tvc_code_"
    const val CONFIRMATION_PREFIX = "tvc_cfm_"
    const val CLIENT_SECRET_PREFIX = "tvc_cs_"

    private val secureRandom = SecureRandom()
    private val urlEncoder = Base64.getUrlEncoder().withoutPadding()

    fun generateToken(prefix: String, numBytes: Int = 32): String {
        val bytes = ByteArray(numBytes)
        secureRandom.nextBytes(bytes)
        return prefix + urlEncoder.encodeToString(bytes)
    }

    fun sha256Hex(raw: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(StandardCharsets.UTF_8))
        val out = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xff
            out.append(HEX[v ushr 4])
            out.append(HEX[v and 0x0f])
        }
        return out.toString()
    }

    fun pkceS256Challenge(codeVerifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(codeVerifier.toByteArray(StandardCharsets.US_ASCII))
        return urlEncoder.encodeToString(digest)
    }

    fun verifyPkceS256(codeVerifier: String, expectedChallenge: String): Boolean {
        if (codeVerifier.length !in 43..128) return false
        val computed = pkceS256Challenge(codeVerifier)
        return constantTimeEquals(computed, expectedChallenge)
    }

    fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(StandardCharsets.UTF_8), b.toByteArray(StandardCharsets.UTF_8))

    fun isConnectAccessToken(token: String): Boolean = token.startsWith(ACCESS_TOKEN_PREFIX)

    private val HEX = "0123456789abcdef".toCharArray()
}
