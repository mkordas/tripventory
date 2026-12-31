package io.tripventory.connect.application

import io.tripventory.connect.domain.ConnectOAuthException
import io.tripventory.connect.domain.ConnectPrincipal
import io.tripventory.connect.domain.ConnectProperties
import io.tripventory.connect.domain.ConnectScope
import io.tripventory.connect.domain.ConnectTokenCrypto
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.geography.application.PlaceSnapshotService
import io.tripventory.identity.application.AuthenticatedSessionPrincipal
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.domain.VisitDatePrecision
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import tools.jackson.module.kotlin.readValue
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

@Service
class ConnectConsentService(
    private val config: ConnectProperties,
    private val oauth: ConnectOAuthService,
    private val jdbc: JdbcTemplate,
    private val mapper: ObjectMapper,
    private val places: PlaceSnapshotService,
    private val footprint: UserFootprintService,
    private val visits: VisitEpisodeService
) {
    fun enabled() = config.browserConsentEnabled()

    fun checkRegistration(uris: Any?) {
        if (!enabled() || uris != listOf(config.chatgptRedirectUri)) {
            throw ConnectOAuthException("invalid_redirect_uri", "Expected the configured ChatGPT callback")
        }
    }

    @Transactional
    fun start(
        clientId: String, redirect: String, responseType: String, scope: String?, state: String?,
        challenge: String?, method: String?, resource: String?, nonce: String?
    ): String {
        checkRegistration(listOf(redirect))
        oauth.requireRegisteredRedirect(clientId, redirect)
        if (responseType != "code" || state.isNullOrBlank() || state.length > 4096 ||
            resource != config.normalizedResource() || (nonce?.length ?: 0) > 128) {
            throw ConnectOAuthException("invalid_request", "Expected code, state and the MCP resource")
        }
        val (pkce, audience) = oauth.validateAuthorizationParameters(challenge, method, resource)
        val permissions = ConnectScope.parseBrowserRequest(scope)
        return store(mapOf(
            "client" to clientId, "redirect" to redirect, "scope" to permissions.joinToString(" "),
            "state" to state, "pkce" to pkce, "resource" to audience, "nonce" to nonce.orEmpty()
        ))
    }

    @Transactional
    fun propose(principal: ConnectPrincipal, entity: UUID, day: LocalDate?): String {
        require(enabled() && principal.hasAllScopes(setOf("travel:read", "visits:request")))
        require(day == null || !day.isAfter(LocalDate.now(ZoneOffset.ofHours(14))))
        val name = placeName(entity)
        return store(mapOf("entity" to entity.toString(), "name" to name, "day" to day?.toString().orEmpty()), principal)
    }

    private fun placeName(id: UUID): String {
        val place = places.snapshot().places.firstOrNull { it.geoEntityId == id }
            ?: throw IllegalArgumentException("Select a place returned by search_places")
        return listOfNotNull(place.name, place.countryName).joinToString(", ")
    }

    private fun store(data: Map<String, String>, principal: ConnectPrincipal? = null): String {
        val handle = ConnectTokenCrypto.generateToken("consent_", numBytes = 32)
        jdbc.update("DELETE FROM connect_consent_request WHERE expires_at <= now()")
        jdbc.update(
            """INSERT INTO connect_consent_request(digest, payload, user_id, connection_id, expires_at)
               VALUES (?, ?, ?, ?, now() + interval '10 minutes')""",
            ConnectTokenCrypto.sha256Hex(handle), mapper.writeValueAsString(data), principal?.userId, principal?.connectionId
        )
        return config.normalizedWebBase() + "/app/#connect=" + handle
    }

    @Transactional
    fun review(actor: AuthenticatedSessionPrincipal, handle: String, action: String): Map<String, String> {
        if (!enabled() || action !in setOf("claim", "approve", "deny") || handle.length !in 32..128) unavailable()
        val digest = ConnectTokenCrypto.sha256Hex(handle)
        val user = actor.userId
        val session = actor.sessionId
        if (action == "claim") {
            jdbc.update(
                """UPDATE connect_consent_request SET user_id = ?, session_id = ?
                   WHERE digest = ? AND expires_at > clock_timestamp() AND session_id IS NULL
                   AND (user_id IS NULL OR user_id = ?)""", user, session, digest, user
            )
        }
        val row = jdbc.queryForList(
            """SELECT payload, connection_id FROM connect_consent_request
               WHERE digest = ? AND user_id = ? AND session_id = ? AND expires_at > clock_timestamp()
               FOR UPDATE""", digest, user, session
        ).singleOrNull() ?: unavailable()
        val data: Map<String, String> = mapper.readValue(row["payload"] as String)
        if (action != "claim" && jdbc.update(
                "DELETE FROM connect_consent_request WHERE digest = ? AND expires_at > clock_timestamp()", digest
            ) != 1) unavailable()

        val connection = row["connection_id"] as? UUID
        if (connection != null) {
            if (jdbc.queryForList(
                    """SELECT id FROM connect_oauth_connection WHERE id = ? AND user_id = ? AND status = 'ACTIVE'
                       AND 'visits:request' = ANY(granted_scopes) AND 'travel:read' = ANY(granted_scopes) FOR UPDATE""",
                    connection, user
                ).isEmpty()) unavailable()
            val id = UUID.fromString(data.getValue("entity"))
            if (placeName(id) != data.getValue("name")) unavailable()
            val day = data.getValue("day").takeIf { it.isNotEmpty() }?.let { LocalDate.parse(it) }
            if (action == "deny") return mapOf("message" to "Visit cancelled.")
            if (id in footprint.visitedEntityIds(user)) return mapOf("message" to "Already visited. No changes made.")
            if (action == "claim") return mapOf(
                "title" to "Save a visit from ChatGPT?",
                "detail" to (data.getValue("name") + "\n" + (day?.toString() ?: "Date unknown") + "\n" + id),
                "approve" to "Save visit"
            )
            visits.create(user, CreateVisitCommand(
                geoEntityId = id,
                precision = if (day == null) VisitDatePrecision.UNKNOWN else VisitDatePrecision.EXACT_DAY,
                startsOn = day, endsOn = day, firstVisitOnly = places.snapshot().places.any { it.geoEntityId == id && it.entityType == "ATTRACTION" }
            ))
            return mapOf("message" to "Visit saved in Tripventory.")
        }

        val redirect = data.getValue("redirect")
        val client = data.getValue("client")
        checkRegistration(listOf(redirect))
        oauth.requireRegisteredRedirect(client, redirect)
        val scope = data.getValue("scope")
        if (action == "claim") return mapOf(
            "title" to "Connect ChatGPT to Tripventory?",
            "detail" to ConnectScope.parseBrowserRequest(scope).joinToString("\n\n") {
                it + " — " + ConnectScope.fromValue(it)!!.description
            },
            "approve" to "Allow access"
        )
        val result = if (action == "approve") {
            "code" to oauth.issueAuthorizationCode(
                user, client, redirect, scope, data.getValue("pkce"), "S256",
                data.getValue("resource"), data["nonce"]?.ifEmpty { null }
            )
        } else "error" to "access_denied"
        return mapOf("redirect" to oauth.buildRedirectUrl(redirect, mapOf(result, "state" to data.getValue("state"))))
    }

    private fun unavailable(): Nothing =
        throw ConnectOAuthException("invalid_request", "Request unavailable for this session", 400)
}
