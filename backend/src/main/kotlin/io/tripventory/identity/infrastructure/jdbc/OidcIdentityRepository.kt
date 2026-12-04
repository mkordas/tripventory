package io.tripventory.identity.infrastructure.jdbc

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Repository
class OidcIdentityRepository(private val jdbc: JdbcTemplate) {
    /**
     * Email and display name never identify an account. Two logins with the same (iss, sub)
     * resolve to the same UUID even when concurrent first-login requests race.
     */
    @Transactional
    fun resolveOrCreate(issuer: String, subject: String): UUID {
        require(issuer.isNotBlank() && issuer.length <= 500)
        require(subject.isNotBlank() && subject.length <= 500)
        val proposedUserId = UUID.randomUUID()
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", proposedUserId)
        val resolved = jdbc.queryForObject(
            """INSERT INTO oidc_identity(id, issuer, subject, user_id)
               VALUES (?, ?, ?, ?)
               ON CONFLICT (issuer, subject) DO UPDATE SET issuer = EXCLUDED.issuer
               RETURNING user_id""".trimIndent(),
            UUID::class.java,
            UUID.randomUUID(), issuer, subject, proposedUserId
        ) ?: error("OIDC identity upsert returned no user ID")
        if (resolved != proposedUserId) {
            jdbc.update(
                "DELETE FROM app_user u WHERE u.id = ? AND NOT EXISTS (SELECT 1 FROM oidc_identity i WHERE i.user_id = u.id)",
                proposedUserId
            )
        }
        return resolved
    }
}
