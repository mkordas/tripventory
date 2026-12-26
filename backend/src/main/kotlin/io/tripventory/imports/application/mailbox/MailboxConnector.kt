package io.tripventory.imports.application.mailbox

import io.tripventory.connect.domain.ConnectTokenCrypto
import io.tripventory.imports.application.mailbox.MailboxResult.*
import io.tripventory.imports.infrastructure.jdbc.JdbcMailboxVault
import java.time.Clock
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/**
 * Disabled by default and deliberately not a Spring bean. Only the isolated fake harness supplies a
 * provider, keys and a clock. No application profile or environment variable can enable live OAuth.
 */
internal class MailboxConnector(
    private val vault: JdbcMailboxVault,
    private val provider: MockMailboxProvider,
    private val clock: Clock,
    private val enabled: Boolean = false,
    private val deadlineMillis: Long = 3000,
) {
    private val identity by lazy { MailboxIdentity(provider.signingKey) }
    private val inFlight = ConcurrentHashMap<UUID, FutureTask<MailboxTokens?>>()

    fun begin(actor: MailboxSession, ongoingOptIn: Boolean): MailboxAuthorization? {
        if (!enabled || !ongoingOptIn) return null
        return vault.locked(actor.owner) {
            if (!authenticated(actor)) return@locked null
            val existing = grant()
            if (existing != null && (existing.phase == "REVOKING" || existing.expires <= now)) return@locked null
            val state = ConnectTokenCrypto.generateToken("")
            val nonce = ConnectTokenCrypto.generateToken("")
            val verifier = ConnectTokenCrypto.generateToken("")
            begin(actor.session, ConnectTokenCrypto.sha256Hex(state), "$nonce:$verifier")
            MailboxAuthorization(state, nonce, ConnectTokenCrypto.pkceS256Challenge(verifier))
        }
    }

    /** Denial, malformed responses and all ownership conflicts have the same external result. */
    fun callback(actor: MailboxSession, state: String, code: String?, denied: Boolean = false): MailboxResult {
        if (!enabled) return DISABLED
        if (state.length != 43) return REJECTED
        val hash = ConnectTokenCrypto.sha256Hex(state)
        val challenge = vault.locked(actor.owner) {
            if (authenticated(actor)) consume(actor.session, hash) else null
        } ?: return REJECTED

        try {
            if (denied || code.isNullOrBlank()) return REJECTED
            val request = MailboxExchange(code, challenge.substringAfter(':'))
            val response = bounded { provider.exchange(request) } ?: return REJECTED
            if (!MailboxAuthorization.exact(response.scope) || !response.usable(clock.instant())) return REJECTED
            // Always require fresh consent credentials, including same-subject reauthorization.
            val token = response.refreshToken ?: return REJECTED
            val subject = identity.subject(
                response.idToken ?: return REJECTED, challenge.substringBefore(':'), clock.instant(),
            )
            return vault.locked(actor.owner) {
                if (!authenticated(actor) || !finish(actor.session, hash) || !response.usable(now)) return@locked REJECTED
                authorize(subject, token, response.grantExpires)
                PAUSED
            } ?: REJECTED
        } catch (_: Exception) {
            // Neither surface provider errors nor revoke a rejected grant: another owner may hold it.
            return REJECTED
        } finally {
            vault.locked(actor.owner) { finish(actor.session, hash) }
        }
    }

    fun setActive(actor: MailboxSession, active: Boolean): MailboxResult {
        if (!enabled) return DISABLED
        return vault.locked(actor.owner) {
            if (!authenticated(actor)) return@locked REJECTED
            val current = grant() ?: return@locked RECONNECT_REQUIRED
            if (current.phase == "REVOKING" || current.expires <= now) return@locked RECONNECT_REQUIRED
            if (active && !hasAnchor()) return@locked RECONNECT_REQUIRED
            if (active && current.refreshing != null) {
                return@locked if (current.phase == "ACTIVE" && current.refreshing.plusSeconds(30) > now) {
                    BUSY
                } else RECONNECT_REQUIRED
            }
            if (!active) cancel()
            if ((current.phase == "ACTIVE") != active) {
                setActive(active)
                if (!active) inFlight[id]?.cancel(true)
            }
            if (active) ACTIVE else PAUSED
        } ?: REJECTED
    }

    private class Permit(val generation: Long, val version: Long, val token: String)

    /** Internal worker boundary. No access/ID tokens leave this attempt or enter storage. */
    fun refresh(owner: UUID): MailboxResult {
        if (!enabled) return DISABLED
        var permit: Permit? = null
        val task = FutureTask { provider.refresh(requireNotNull(permit).token) }
        if (inFlight.putIfAbsent(owner, task) != null) return BUSY
        try {
            val result = vault.locked(owner) {
                val current = grant() ?: return@locked RECONNECT_REQUIRED
                if (current.phase == "REVOKING" || current.expires <= now) return@locked RECONNECT_REQUIRED
                if (current.phase != "ACTIVE") return@locked PAUSED
                if (!hasAnchor()) {
                    setActive(false)
                    return@locked RECONNECT_REQUIRED
                }
                if (current.refreshing != null) {
                    if (current.refreshing.plusSeconds(30) > now) return@locked BUSY
                    // Lost/ambiguous rotation. Only an explicit disconnect or idle expiry can clear it.
                    return@locked RECONNECT_REQUIRED
                }
                val secret = try {
                    token(current)
                } catch (_: Exception) {
                    cancel()
                    purge()
                    return@locked RECONNECT_REQUIRED
                }
                startRefresh()
                permit = Permit(current.generation, current.version, secret)
                ACTIVE
            } ?: REJECTED
            if (result != ACTIVE) return result
            val attempted = requireNotNull(permit)
            val reply = runCatching { await(task) }
            var retirement: Long? = null
            val outcome = vault.locked(owner) {
                val current = grant() ?: return@locked RECONNECT_REQUIRED
                if (current.phase != "ACTIVE" || current.generation != attempted.generation ||
                    current.version != attempted.version || current.refreshing == null
                ) return@locked REJECTED
                // Cancellation or timeout does not establish that the credential was never used.
                // Keep the durable single-flight marker across workers and pause/resume.
                if (reply.isFailure) return@locked RECONNECT_REQUIRED
                val tokens = reply.getOrNull()
                if (tokens != null && current.expires <= now) {
                    fenceRevocation()
                    retirement = requireNotNull(grant()).generation
                    return@locked RECONNECT_REQUIRED
                }
                // OAuth permits omission on refresh only. The original grant always had the exact pair.
                if (tokens == null || !tokens.usable(now) ||
                    (tokens.scope != null && !MailboxAuthorization.exact(tokens.scope))
                ) {
                    cancel()
                    purge()
                    return@locked RECONNECT_REQUIRED
                }
                rotate(tokens.refreshToken ?: attempted.token, minOf(current.expires, tokens.grantExpires ?: Instant.MAX))
                ACTIVE
            } ?: RECONNECT_REQUIRED
            retirement?.let {
                val rotated = reply.getOrNull()?.refreshToken?.takeIf(String::isNotBlank)
                finishRevocation(owner, it, rotated ?: attempted.token)
            }
            return outcome
        } finally {
            inFlight.remove(owner, task)
        }
    }

    fun disconnect(actor: MailboxSession): MailboxResult =
        if (enabled) revoke(actor.owner, actor) else DISABLED

    fun cleanup() {
        if (enabled) vault.expired().forEach { revoke(it, null) }
    }

    private fun revoke(owner: UUID, actor: MailboxSession?): MailboxResult {
        var credential: String? = null
        val generation = vault.locked(owner) {
            if (actor != null && !authenticated(actor)) return@locked null
            val current = grant()
            if (actor == null && (current == null || current.expires > now)) return@locked null
            cancel()
            if (current == null) return@locked 0L
            if (current.phase == "REVOKING") return@locked -1L
            credential = runCatching { token(current) }.getOrNull()
            fenceRevocation()
            inFlight[id]?.cancel(true)
            grant()?.generation
        } ?: return REJECTED
        if (generation == 0L) return DISCONNECTED
        if (generation < 0) return CHECK_GOOGLE_SETTINGS
        return finishRevocation(owner, generation, credential)
    }

    private fun finishRevocation(owner: UUID, generation: Long, credential: String?): MailboxResult {
        // The caller has a deadline. Only the provider task may release the non-secret reservation,
        // even if it ignores interruption. A process crash needs controlled recovery before relinking.
        val task = FutureTask {
            try {
                credential != null && provider.revoke(credential)
            } finally {
                Thread.interrupted()
                vault.locked(owner) {
                    if (grant()?.generation == generation) purge()
                }
            }
        }
        val worker = Thread.startVirtualThread(task)
        val confirmed = try {
            task.get(deadlineMillis, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            worker.interrupt()
            false
        }
        return if (confirmed) DISCONNECTED else CHECK_GOOGLE_SETTINGS
    }

    private fun <T> bounded(call: () -> T): T = await(FutureTask { call() })

    private fun <T> await(task: FutureTask<T>): T {
        Thread.startVirtualThread(task)
        return try {
            task.get(deadlineMillis, TimeUnit.MILLISECONDS)
        } finally {
            task.cancel(true)
        }
    }
}
