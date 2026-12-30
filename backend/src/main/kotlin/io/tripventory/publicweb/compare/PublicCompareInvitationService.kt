package io.tripventory.publicweb.compare

import io.tripventory.publicweb.catalogue.CountryDefinition
import io.tripventory.publicweb.catalogue.PublicCatalogueFacade
import org.springframework.beans.factory.ObjectProvider
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import java.security.MessageDigest
import java.security.SecureRandom
import java.sql.Timestamp
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class StoredCompareInvitation(
    val id: UUID,
    val shareTokenHash: String,
    val manageTokenHash: String,
    val definition: String,
    val countryKeys: List<String>,
    val createdAt: Instant,
    val expiresAt: Instant,
    val revokedAt: Instant? = null,
)

data class CreatedCompareInvitation(
    val shareToken: String,
    val manageToken: String,
    val definition: String,
    val count: Int,
    val expiresAt: Instant,
)

data class ResolvedCompareInvitation(
    val definition: String,
    val countryKeys: List<String>,
    val expiresAt: Instant,
)

sealed interface RevokeInvitationOutcome {
    data object Revoked : RevokeInvitationOutcome
    data object NotFound : RevokeInvitationOutcome
    data object Forbidden : RevokeInvitationOutcome
}

data class CompareInvitationStatusResult(
    val checkedTokens: List<String>,
    val activeTokens: List<String>,
    val inactiveTokens: List<String>,
)

interface CompareInvitationStore {
    fun save(invitation: StoredCompareInvitation)
    fun findByShareHash(shareTokenHash: String): StoredCompareInvitation?
    fun markRevoked(id: UUID, revokedAt: Instant)
    fun deleteExpiredBefore(cutoff: Instant)
}

class InMemoryCompareInvitationStore : CompareInvitationStore {
    private val byShareHash = ConcurrentHashMap<String, StoredCompareInvitation>()

    override fun save(invitation: StoredCompareInvitation) {
        byShareHash[invitation.shareTokenHash] = invitation
    }

    override fun findByShareHash(shareTokenHash: String): StoredCompareInvitation? =
        byShareHash[shareTokenHash]

    override fun markRevoked(id: UUID, revokedAt: Instant) {
        byShareHash.replaceAll { _, v ->
            if (v.id == id) v.copy(revokedAt = revokedAt) else v
        }
    }

    override fun deleteExpiredBefore(cutoff: Instant) {
        byShareHash.entries.removeIf { it.value.expiresAt.isBefore(cutoff) }
    }
}

class JdbcCompareInvitationStore(private val jdbc: JdbcTemplate) : CompareInvitationStore {
    override fun save(invitation: StoredCompareInvitation) {
        jdbc.update(
            """INSERT INTO public_compare_invitation(
                 id, share_token_hash, manage_token_hash, definition, country_keys, created_at, expires_at, revoked_at
               ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)""",
            invitation.id,
            invitation.shareTokenHash,
            invitation.manageTokenHash,
            invitation.definition,
            invitation.countryKeys.joinToString(","),
            Timestamp.from(invitation.createdAt),
            Timestamp.from(invitation.expiresAt),
            invitation.revokedAt?.let { Timestamp.from(it) },
        )
    }

    override fun findByShareHash(shareTokenHash: String): StoredCompareInvitation? =
        jdbc.query(
            """SELECT id, share_token_hash, manage_token_hash, definition, country_keys, created_at, expires_at, revoked_at
               FROM public_compare_invitation WHERE share_token_hash = ? LIMIT 1""",
            { rs, _ ->
                StoredCompareInvitation(
                    id = rs.getObject("id", UUID::class.java),
                    shareTokenHash = rs.getString("share_token_hash"),
                    manageTokenHash = rs.getString("manage_token_hash"),
                    definition = rs.getString("definition"),
                    countryKeys = rs.getString("country_keys").split(',').filter { it.isNotBlank() },
                    createdAt = rs.getTimestamp("created_at").toInstant(),
                    expiresAt = rs.getTimestamp("expires_at").toInstant(),
                    revokedAt = rs.getTimestamp("revoked_at")?.toInstant(),
                )
            },
            shareTokenHash,
        ).firstOrNull()

    override fun markRevoked(id: UUID, revokedAt: Instant) {
        jdbc.update(
            "UPDATE public_compare_invitation SET revoked_at = COALESCE(revoked_at, ?) WHERE id = ?",
            Timestamp.from(revokedAt),
            id,
        )
    }

    override fun deleteExpiredBefore(cutoff: Instant) {
        jdbc.update(
            "DELETE FROM public_compare_invitation WHERE expires_at < ?",
            Timestamp.from(cutoff),
        )
    }
}

/**
 * Manages revocable, short-lived anonymous Compare Our Worlds invitations (A4).
 *
 * - Share token and management token are separate 32-byte cryptographically random URL-safe tokens.
 * - Only SHA-256 hashes are persisted; raw tokens are returned once at creation.
 * - Revocation requires constant-time match of the owner's `manageToken` so recipients cannot revoke.
 * - Expired and revoked invitations fail closed as unavailable on every read.
 */
@Service
class PublicCompareInvitationService(
    private val catalogue: PublicCatalogueFacade,
    jdbcProvider: ObjectProvider<JdbcTemplate>? = null,
    private val clock: Clock = Clock.systemUTC(),
    storeOverride: CompareInvitationStore? = null,
) {
    companion object {
        const val MIN_COUNTRIES = 1
        const val MAX_COUNTRIES = 270
        const val DEFAULT_TTL_DAYS = 7L
        const val MAX_TTL_DAYS = 30L
        const val MAX_STATUS_BATCH = 50
        private val TOKEN_REGEX = Regex("^[A-Za-z0-9_-]{32,64}$")
    }

    private val secureRandom = SecureRandom()
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val store: CompareInvitationStore = storeOverride
        ?: jdbcProvider?.ifAvailable?.let { JdbcCompareInvitationStore(it) }
        ?: InMemoryCompareInvitationStore()

    fun create(rawCountryKeys: List<String>, rawDefinition: String, ttlDays: Long?): CreatedCompareInvitation {
        val definition = CountryDefinition.entries.firstOrNull { it.code == rawDefinition.trim().uppercase() }
            ?: CountryDefinition.UN_193
        val canonicalKeys = rawCountryKeys
            .mapNotNull { catalogue.resolveCountryToken(it) }
            .distinct()
            .sorted()
        require(canonicalKeys.size in MIN_COUNTRIES..MAX_COUNTRIES) {
            "Invitation must include between $MIN_COUNTRIES and $MAX_COUNTRIES valid territories."
        }
        val safeDays = (ttlDays ?: DEFAULT_TTL_DAYS).coerceIn(1L, MAX_TTL_DAYS)
        val now = clock.instant()
        val expiresAt = now.plus(Duration.ofDays(safeDays))
        val shareToken = generateToken()
        val manageToken = generateToken()

        try { store.deleteExpiredBefore(now.minus(Duration.ofDays(1))) } catch (_: RuntimeException) {}
        store.save(
            StoredCompareInvitation(
                id = UUID.randomUUID(),
                shareTokenHash = sha256Hex(shareToken),
                manageTokenHash = sha256Hex(manageToken),
                definition = definition.code,
                countryKeys = canonicalKeys,
                createdAt = now,
                expiresAt = expiresAt,
            )
        )
        return CreatedCompareInvitation(
            shareToken = shareToken,
            manageToken = manageToken,
            definition = definition.code,
            count = canonicalKeys.size,
            expiresAt = expiresAt,
        )
    }

    fun resolve(shareToken: String): ResolvedCompareInvitation? {
        val clean = shareToken.trim()
        if (!TOKEN_REGEX.matches(clean)) return null
        val row = store.findByShareHash(sha256Hex(clean)) ?: return null
        val now = clock.instant()
        if (row.revokedAt != null || !row.expiresAt.isAfter(now)) return null
        return ResolvedCompareInvitation(
            definition = row.definition,
            countryKeys = row.countryKeys,
            expiresAt = row.expiresAt,
        )
    }

    fun checkShareTokenStatuses(rawShareTokens: List<String>): CompareInvitationStatusResult {
        require(rawShareTokens.size <= MAX_STATUS_BATCH) {
            "Status check batch exceeds maximum of $MAX_STATUS_BATCH tokens."
        }
        val now = clock.instant()
        val checked = rawShareTokens
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        val active = mutableListOf<String>()
        val inactive = mutableListOf<String>()
        for (token in checked) {
            val row = if (TOKEN_REGEX.matches(token)) store.findByShareHash(sha256Hex(token)) else null
            if (row != null && row.revokedAt == null && row.expiresAt.isAfter(now)) {
                active += token
            } else {
                inactive += token
            }
        }
        return CompareInvitationStatusResult(
            checkedTokens = checked,
            activeTokens = active,
            inactiveTokens = inactive,
        )
    }

    fun activeShareTokens(rawShareTokens: List<String>): List<String> =
        checkShareTokenStatuses(rawShareTokens).activeTokens

    fun revoke(shareToken: String, manageToken: String): RevokeInvitationOutcome {
        val cleanShare = shareToken.trim()
        val cleanManage = manageToken.trim()
        if (!TOKEN_REGEX.matches(cleanShare)) return RevokeInvitationOutcome.NotFound
        if (!TOKEN_REGEX.matches(cleanManage)) return RevokeInvitationOutcome.Forbidden
        val row = store.findByShareHash(sha256Hex(cleanShare)) ?: return RevokeInvitationOutcome.NotFound
        val expectedBytes = row.manageTokenHash.toByteArray(Charsets.UTF_8)
        val providedBytes = sha256Hex(cleanManage).toByteArray(Charsets.UTF_8)
        if (!MessageDigest.isEqual(expectedBytes, providedBytes)) {
            return RevokeInvitationOutcome.Forbidden
        }
        store.markRevoked(row.id, clock.instant())
        return RevokeInvitationOutcome.Revoked
    }

    private fun generateToken(): String {
        val bytes = ByteArray(32)
        secureRandom.nextBytes(bytes)
        return encoder.encodeToString(bytes)
    }

    internal fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
