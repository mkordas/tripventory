package io.tripventory.compose.autovisit

import io.tripventory.shared.offline.PendingMutation

/** What the owner switches off. [ALL] also cancels every visit that has not been synchronized. */
internal enum class WithdrawalKind(val triggers: List<AutoVisitTrigger>) {
    TRAVEL_MODE(listOf(AutoVisitTrigger.GEOFENCE)),
    FOREGROUND(listOf(AutoVisitTrigger.FOREGROUND, AutoVisitTrigger.TRIP_RECORDING)),
    ALL(AutoVisitTrigger.entries),
}

/** Asked for at [atMs] and already in effect, but not committed yet. Compared by identity: each one is committed once. */
internal class WithdrawalRequest(val kind: WithdrawalKind, val atMs: Long)

/** The consent that is left while [requests] wait. */
internal fun AutoVisitConsent.after(requests: List<WithdrawalRequest>): AutoVisitConsent? =
    requests.fold(this as AutoVisitConsent?) { consent, request ->
        when (request.kind) {
            WithdrawalKind.TRAVEL_MODE -> consent?.stoppedAt(request.atMs)
            WithdrawalKind.FOREGROUND -> consent?.copy(foreground = false)
            WithdrawalKind.ALL -> null
        }
    }

private fun AutoVisitConsent.runsAfter(atMs: Long) = backgroundStartedAtMs != null && (backgroundEndsAtMs ?: 0L) > maxOf(atMs, backgroundStartedAtMs)

/** Ends at the time of the tap, or at its own start when the clock was set back meanwhile. */
private fun AutoVisitConsent.stoppedAt(atMs: Long): AutoVisitConsent =
    if (runsAfter(atMs)) copy(backgroundEndsAtMs = maxOf(atMs, backgroundStartedAtMs ?: atMs), untilOff = false) else this

/** With the newest revision this device used: the server refuses an older one, and a failed switch-on can leave a gap. */
private fun AutoVisitLocalState.registered(): AutoVisitConsent? = consent?.let { it.copy(revision = maxOf(it.revision, lastRevision)) }

/** The state after the withdrawal and its command for the server, or null when there is nothing to switch off. */
internal fun AutoVisitLocalState.withdrawn(
    kind: WithdrawalKind, atMs: Long, newId: () -> String,
): Pair<AutoVisitLocalState, AutoVisitSafetyCommand>? = when (kind) {
    WithdrawalKind.TRAVEL_MODE -> registered()?.takeIf { it.runsAfter(atMs) }?.stoppedAt(atMs)?.let { stopped ->
        copy(consent = stopped) to AutoVisitSafetyCommand(AutoVisitMutations.consent(newId(), stopped, atMs))
    }
    WithdrawalKind.FOREGROUND -> consent?.takeIf { it.foreground }?.let { current ->
        val stopped = current.copy(foreground = false, revision = maxOf(lastRevision + 1, atMs))
        copy(consent = stopped, lastRevision = stopped.revision, foregroundStartedAtMs = 0) to
            AutoVisitSafetyCommand(AutoVisitMutations.consent(newId(), stopped, atMs))
    }
    WithdrawalKind.ALL -> {
        val mutation = registered()?.let { AutoVisitMutations.consent(newId(), it, atMs, revoked = true) }
            // A failed prior revoke already holds the only durable epoch ID. Never overwrite it with null, also not
            // with the empty command that a damaged journal adds behind it.
            ?: pendingSafety.lastOrNull { it.revoke && it.mutation != null }?.mutation
        copy(consent = null, needsRenewal = false, suggestions = emptyList(), pendingSafety = emptyList(), foregroundStartedAtMs = 0) to
            AutoVisitSafetyCommand(mutation, revoke = true)
    }
}

/** Stopped at once in memory; the command stays pending until it is stored and queued. */
internal fun AutoVisitLocalState.committing(next: AutoVisitLocalState, command: AutoVisitSafetyCommand) =
    next.copy(startRefused = false, pendingSafety = next.pendingSafety + command, safetyVersion = safetyVersion + 1)

/**
 * Whether a full queue may drop [item] for a later stop of [epochId]. The server refuses a visit whose consent it never
 * saw, so a consent revision that a queued visit still needs ([neededRevisions]) stays ahead of it.
 */
internal fun isSupersededConsent(item: PendingMutation, epochId: String?, neededRevisions: Set<Long>): Boolean {
    val consent = AutoVisitMutations.consentOf(item) ?: return false
    return consent.revokedAt == null && consent.epochId == epochId && consent.epochRevision !in neededRevisions
}

/** The same Explore permission. A Travel Mode change keeps the revision and must not end a running Explore capture. */
internal fun AutoVisitConsent?.sameForegroundGrant(other: AutoVisitConsent?): Boolean =
    this != null && other != null && foreground && other.foreground && epochId == other.epochId && revision == other.revision
