package io.tripventory.privacy.domain

import io.tripventory.shared.api.PrivacyScopeDto
import io.tripventory.shared.api.PrivacyVisibilityDto
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import java.util.UUID

data class PrivacyScopeRecord(
    val userId: UUID,
    val scope: PrivacyScopeDto,
    val visibility: PrivacyVisibilityDto,
    val updatedAt: Instant
)

data class RedactedSnapshotRecord(
    val id: UUID,
    val userId: UUID,
    val scope: PrivacyScopeDto,
    val tokenHash: String,
    val tokenPrefix: String,
    val title: String,
    val periodYear: Int?,
    val payloadJson: String,
    val createdAt: Instant,
    val expiresAt: Instant?,
    val revokedAt: Instant?
)

/**
 * Generates high-entropy opaque public snapshot tokens and stores only their SHA-256 hash.
 */
object SnapshotTokenCodec {
    const val TOKEN_PREFIX = "tvs_snap_"
    private const val TOKEN_BYTES = 32
    private val random = SecureRandom()

    fun generateToken(): String {
        val bytes = ByteArray(TOKEN_BYTES)
        random.nextBytes(bytes)
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        return "$TOKEN_PREFIX$encoded"
    }

    fun isSyntacticallyValid(token: String): Boolean {
        if (!token.startsWith(TOKEN_PREFIX)) return false
        val body = token.removePrefix(TOKEN_PREFIX)
        return body.length in 32..96 && body.all { it.isLetterOrDigit() || it == '-' || it == '_' }
    }

    fun prefixOf(token: String): String = token.take(16)

    fun sha256Hex(token: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}

/**
 * Defense-in-depth redaction guard enforcing OD-07:
 * public snapshot payloads must contain pre-aggregated summary figures only—
 * zero flight rows, booking codes, exact timestamps, or GPS coordinates.
 */
object RedactedSnapshotGuard {
    private val forbiddenKeyNames = setOf(
        "flightid",
        "flightnumber",
        "flight_number",
        "pnr",
        "bookingcode",
        "booking_code",
        "bookingreference",
        "booking_reference",
        "departureat",
        "departure_at",
        "arrivalat",
        "arrival_at",
        "occurredat",
        "occurred_at",
        "latitude",
        "longitude",
        "trackpoints",
        "track_points",
        "gps",
        "email",
        "userid",
        "user_id",
        "evidenceids",
        "evidence_ids"
    )

    private val jsonKeyPattern = Regex("\"([A-Za-z0-9_]+)\"\\s*:")
    private val exactTimestampPattern = Regex("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}")

    fun assertRedacted(payloadJson: String) {
        val keys = jsonKeyPattern.findAll(payloadJson).map { it.groupValues[1].lowercase() }.toSet()
        val offending = keys.intersect(forbiddenKeyNames)
        require(offending.isEmpty()) {
            "Snapshot payload failed redaction guard; forbidden keys present: ${offending.sorted().joinToString()}"
        }
        require(!exactTimestampPattern.containsMatchIn(payloadJson)) {
            "Snapshot payload failed redaction guard; exact timestamp detected."
        }
    }
}
