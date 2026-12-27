package io.tripventory.identity.demo

import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.HexFormat
import java.util.UUID

@Service
class DemoSessions(
    private val jdbc: JdbcTemplate,
    @Value("\${tripventory.demo.origin:}") val origin: String,
    @Value("\${tripventory.demo.verifier-file:}") private val verifierFile: String,
) {
    companion object {
        const val COOKIE = "__Host-tripventory-demo"
        // This public marker selects the cookie channel. It carries no authority.
        const val BROWSER_MODE = "tripventory-demo-browser"
        const val BASE = "/api/v1/auth/sessions/demo"
        const val MAX_AGE = 1800L
        private val tokenFormat = Regex("[A-Za-z0-9_-]{43}")
        private val random = SecureRandom()
        private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
    }

    init {
        require(origin.isEmpty() || runCatching {
            val uri = URI(origin)
            uri.scheme == "https" && uri.host != null && uri.rawUserInfo == null &&
                uri.rawPath.isEmpty() && uri.rawQuery == null && uri.rawFragment == null
        }.getOrDefault(false)) { "Demo access requires a canonical HTTPS origin" }
    }

    private fun verifier(): ByteArray? {
        if (origin.isEmpty() || verifierFile.isBlank()) return null
        return runCatching {
            val value = Files.readString(Path.of(verifierFile)).trim()
            require(value.length == 64)
            HexFormat.of().parseHex(value)
        }.getOrNull()
    }

    private val activeAccount = """SELECT a.user_id FROM private_demo_account a
        WHERE a.enabled AND NOT EXISTS (SELECT 1 FROM oidc_identity o WHERE o.user_id = a.user_id)"""

    fun available() = verifier() != null && jdbc.queryForList(activeAccount, UUID::class.java).isNotEmpty()

    @Transactional
    fun exchange(code: String): String? {
        val expected = verifier() ?: return null
        if (code.length !in 32..128 || !MessageDigest.isEqual(expected, digest(code.encodeToByteArray()))) return null
        val user = jdbc.queryForList("$activeAccount FOR UPDATE OF a", UUID::class.java).singleOrNull() ?: return null
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
        jdbc.update("DELETE FROM private_demo_session WHERE expires_at <= now()")
        jdbc.update(
            """INSERT INTO private_demo_session(digest,user_id,generation,expires_at)
               VALUES (?,?,?,now() + interval '30 minutes')""", digest(token.encodeToByteArray()), user, digest(expected)
        )
        return token
    }

    fun resolve(token: String?): UUID? {
        val expected = verifier() ?: return null
        if (token == null || !tokenFormat.matches(token)) return null
        return jdbc.queryForList(
            """SELECT s.user_id FROM private_demo_session s WHERE s.digest = ? AND s.generation = ?
                AND s.expires_at > now() AND s.user_id IN ($activeAccount)""",
            UUID::class.java, digest(token.encodeToByteArray()), digest(expected),
        ).singleOrNull()
    }

    fun revoke(token: String?) {
        if (token != null && tokenFormat.matches(token)) {
            jdbc.update("DELETE FROM private_demo_session WHERE digest = ?", digest(token.encodeToByteArray()))
        }
    }
}
