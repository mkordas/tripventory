package io.tripventory.connect.application

import io.tripventory.connect.domain.ConnectConfirmationRecord
import io.tripventory.connect.domain.ConnectProperties
import io.tripventory.connect.domain.ConnectTokenCrypto
import io.tripventory.connect.infrastructure.jdbc.JdbcConnectOAuthRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.Instant
import java.util.UUID

data class IssuedConfirmation(
    val confirmationToken: String,
    val expiresAt: Instant,
    val payloadHash: String
)

sealed class ConfirmationVerification {
    data class Valid(val summaryJson: String) : ConfirmationVerification()
    data class Rejected(val code: String, val message: String) : ConfirmationVerification()
}

/**
 * Issues short-lived, single-use, user-bound, payload-SHA256-bound confirmation tokens (`tvc_cfm_*`)
 * and enforces idempotency keys for safe AI-triggered mutations.
 */
@Service
class ConnectConfirmationService(
    private val properties: ConnectProperties,
    private val repo: JdbcConnectOAuthRepository,
    private val objectMapper: ObjectMapper,
    private val clock: Clock = Clock.systemUTC()
) {
    @Transactional
    fun issue(
        userId: UUID,
        connectionId: UUID?,
        operationType: String,
        canonicalPayload: Any,
        summary: Any
    ): IssuedConfirmation {
        val rawToken = ConnectTokenCrypto.generateToken(ConnectTokenCrypto.CONFIRMATION_PREFIX, numBytes = 24)
        val payloadJson = objectMapper.writeValueAsString(canonicalPayload)
        val payloadHash = ConnectTokenCrypto.sha256Hex(payloadJson)
        val summaryJson = objectMapper.writeValueAsString(summary)
        val expiresAt = clock.instant().plus(properties.confirmationTtl)
        repo.saveConfirmation(
            ConnectConfirmationRecord(
                tokenHash = ConnectTokenCrypto.sha256Hex(rawToken),
                userId = userId,
                connectionId = connectionId,
                operationType = operationType,
                payloadHash = payloadHash,
                summaryJson = summaryJson,
                expiresAt = expiresAt,
                consumedAt = null
            )
        )
        return IssuedConfirmation(rawToken, expiresAt, payloadHash)
    }

    @Transactional
    fun consumeAndVerify(
        rawToken: String,
        userId: UUID,
        connectionId: UUID,
        operationType: String,
        expectedPayloadHash: String? = null
    ): ConfirmationVerification {
        if (!rawToken.startsWith(ConnectTokenCrypto.CONFIRMATION_PREFIX)) {
            return ConfirmationVerification.Rejected(
                "invalid_confirmation_token",
                "Confirmation token must be a server-issued preview token; model-generated approval flags are not accepted."
            )
        }
        val record = repo.consumeConfirmation(
            tokenHash = ConnectTokenCrypto.sha256Hex(rawToken),
            userId = userId,
            connectionId = connectionId,
            operationType = operationType,
            now = clock.instant()
        ) ?: return ConfirmationVerification.Rejected(
            "confirmation_invalid_or_expired",
            "Confirmation token is invalid, expired, belongs to another user, or was already used. Re-run preview first."
        )
        if (expectedPayloadHash != null &&
            !ConnectTokenCrypto.constantTimeEquals(record.payloadHash, expectedPayloadHash)
        ) {
            return ConfirmationVerification.Rejected(
                "confirmation_payload_mismatch",
                "Operation payload does not match the previewed confirmation token."
            )
        }
        return ConfirmationVerification.Valid(record.summaryJson)
    }

    fun hashCanonicalPayload(payload: Any): String =
        ConnectTokenCrypto.sha256Hex(objectMapper.writeValueAsString(payload))

    @Transactional(readOnly = true)
    fun findIdempotent(userId: UUID, operationType: String, idempotencyKey: String?): String? {
        val key = normalizeKey(idempotencyKey) ?: return null
        return repo.findIdempotencyResponse(userId, operationType, key)
    }

    @Transactional
    fun saveIdempotent(userId: UUID, operationType: String, idempotencyKey: String?, response: Any) {
        val key = normalizeKey(idempotencyKey) ?: return
        repo.saveIdempotencyResponse(userId, operationType, key, objectMapper.writeValueAsString(response))
    }

    private fun normalizeKey(raw: String?): String? = raw?.trim()?.takeIf { it.isNotEmpty() }?.take(128)
}
