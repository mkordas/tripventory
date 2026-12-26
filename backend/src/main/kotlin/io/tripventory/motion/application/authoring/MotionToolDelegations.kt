package io.tripventory.motion.application.authoring

import io.tripventory.connect.domain.ConnectTokenCrypto
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringOperation
import java.net.URI
import java.time.Clock
import java.time.Instant

/**
 * Single-process handoff from the trusted owner consent bridge, never an HTTP issuance API.
 * The bridge authenticates the client and resolves the actor from the owner session. Neither
 * those identifiers nor the scope set can be chosen by an incoming MCP request.
 */
class MotionToolDelegations(
    private val owners: MotionProductOwnerAuthorizer,
    private val clientId: String,
    val resource: URI,
    private val clock: Clock,
) {
    init {
        require(clientId.isNotBlank() && clientId == clientId.trim())
        require(resource.scheme == "https" && resource.host != null && resource.rawUserInfo == null)
        require(resource.rawPath == PATH && resource.rawQuery == null && resource.rawFragment == null)
    }

    private val tickets = mutableMapOf<String, Ticket>()
    private class Ticket(val grant: ApprovedGrant, val bodyHash: String, val deadline: Instant)

    interface Grant {
        fun issue(body: String): String
        fun revoke()
    }

    private inner class ApprovedGrant(
        internal val actor: MotionAuthoringActor,
        internal val scopes: Set<MotionAuthoringOperation>,
        private val expiresAt: Instant,
    ) : Grant {
        private var revoked = false

        internal fun active(now: Instant) = !revoked && now < expiresAt && owners.isProductOwner(actor)

        override fun revoke() = synchronized(tickets) {
            revoked = true
            tickets.values.removeIf { it.grant === this }
            Unit
        }

        /** Each retry needs a new ticket. Retain the create idempotency key across retries. */
        override fun issue(body: String): String = synchronized(tickets) {
            val now = clock.instant()
            check(active(now))
            require(body.length <= MAX_BYTES && body.encodeToByteArray().size <= MAX_BYTES)
            tickets.values.removeIf { now >= it.deadline || !it.grant.active(now) }
            check(tickets.size < 128)
            val token = ConnectTokenCrypto.generateToken("tvm_")
            tickets[ConnectTokenCrypto.sha256Hex(token)] =
                Ticket(this, ConnectTokenCrypto.sha256Hex(body), now.plusSeconds(60))
            token
        }
    }

    fun delegate(
        actor: MotionAuthoringActor,
        authenticatedClient: String,
        audience: String,
        consentedScopes: Set<MotionAuthoringOperation>,
        expiresAt: Instant,
    ): Grant {
        require(authenticatedClient == clientId && audience == resource.toASCIIString())
        require(owners.isProductOwner(actor))
        val now = clock.instant()
        require(expiresAt > now && expiresAt <= now.plusSeconds(900))
        val scopes = consentedScopes.toSet()
        require(scopes.isNotEmpty())
        return ApprovedGrant(actor, scopes, expiresAt)
    }

    /** Consume atomically before reading the bounded body, then recheck consent at admission. */
    internal fun redeem(token: String, readBody: () -> String): AuthorizedRequest? {
        val key = ConnectTokenCrypto.sha256Hex(token)
        val ticket = synchronized(tickets) {
            val now = clock.instant()
            tickets.remove(key)?.takeIf { now < it.deadline && it.grant.active(now) }
        } ?: return null
        val body = readBody()
        if (ConnectTokenCrypto.sha256Hex(body) != ticket.bodyHash) return null
        return synchronized(tickets) {
            val now = clock.instant()
            if (now >= ticket.deadline || !ticket.grant.active(now)) return null
            AuthorizedRequest(ticket.grant.actor, ticket.grant.scopes, body)
        }
    }

    internal class AuthorizedRequest(
        val actor: MotionAuthoringActor,
        val scopes: Set<MotionAuthoringOperation>,
        val body: String,
    )

    companion object {
        const val PATH = "/api/v1/motion/mcp"
        const val MAX_BYTES = 2 * 1024 * 1024
    }
}
