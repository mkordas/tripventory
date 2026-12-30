package io.tripventory.shared.autopilot

import kotlinx.serialization.Serializable

/**
 * Watch Companion phone-side contract & state guard for Wear OS / Garmin (AP16).
 *
 * NOTE: No owner decision currently authorizes a Wear OS Gradle module or Garmin Connect IQ SDK.
 * This pure KMP contract implements and tests the complete phone-side protocol (state freshness,
 * lock-screen redaction, idempotent expiring command envelopes, single-session guarantee).
 */

@Serializable
enum class WatchCommandKind {
    PAUSE_RECORDING,
    RESUME_RECORDING,
    REQUEST_STATUS_SYNC
}

@Serializable
data class WatchCommandEnvelope(
    val commandId: String,
    val sessionId: String,
    val kind: WatchCommandKind,
    val issuedAtEpochMillis: Long,
    val expiresAtEpochMillis: Long,
    val signatureTag: String
)

@Serializable
data class WatchCompanionState(
    val sessionId: String,
    val active: Boolean,
    val paused: Boolean,
    val connected: Boolean,
    val batteryPercent: Int?,
    val lastSyncEpochMillis: Long,
    val dayNumber: Int,
    val distanceKm: Double,
    val discoveryCount: Int,
    /** Redacted when lock-screen privacy is enabled so private place names never leak. */
    val lastPlaceLabel: String?,
    val lastPlaceScore: Double?,
    val redactedForLockScreen: Boolean
)

@Serializable
sealed interface WatchCommandResult {
    data class Applied(val commandId: String, val kind: WatchCommandKind) : WatchCommandResult
    data class IgnoredDuplicate(val commandId: String) : WatchCommandResult
    data class RejectedExpired(val commandId: String) : WatchCommandResult
    data class RejectedWrongSession(val commandId: String) : WatchCommandResult
    data class RejectedDisconnected(val commandId: String) : WatchCommandResult
    data class RejectedBadSignature(val commandId: String) : WatchCommandResult
}

/** Ensures a watch can NEVER start a second Trip or execute stale/replayed/unsigned commands. */
class WatchCompanionSession(
    private val activeSessionId: String,
    private val signatureVerifier: ((WatchCommandEnvelope) -> Boolean)? = null
) {
    private val handledCommandIds = LinkedHashSet<String>()

    fun applyCommand(
        envelope: WatchCommandEnvelope,
        nowMs: Long,
        connected: Boolean,
        stateMachine: AutopilotStateMachine
    ): WatchCommandResult {
        if (!connected) return WatchCommandResult.RejectedDisconnected(envelope.commandId)
        if (envelope.signatureTag.isBlank()) return WatchCommandResult.RejectedBadSignature(envelope.commandId)
        if (signatureVerifier != null && !signatureVerifier.invoke(envelope)) {
            return WatchCommandResult.RejectedBadSignature(envelope.commandId)
        }
        if (envelope.sessionId != activeSessionId || stateMachine.sessionId != activeSessionId) {
            return WatchCommandResult.RejectedWrongSession(envelope.commandId)
        }
        if (nowMs > envelope.expiresAtEpochMillis) {
            return WatchCommandResult.RejectedExpired(envelope.commandId)
        }
        if (!handledCommandIds.add(envelope.commandId)) {
            return WatchCommandResult.IgnoredDuplicate(envelope.commandId)
        }
        when (envelope.kind) {
            WatchCommandKind.PAUSE_RECORDING -> stateMachine.pause("WATCH_PAUSE", nowMs)
            WatchCommandKind.RESUME_RECORDING -> stateMachine.startRecording(nowMs)
            WatchCommandKind.REQUEST_STATUS_SYNC -> Unit
        }
        return WatchCommandResult.Applied(envelope.commandId, envelope.kind)
    }

    fun projectState(
        stateMachine: AutopilotStateMachine,
        connected: Boolean,
        batteryPercent: Int?,
        lastSyncEpochMillis: Long,
        dayNumber: Int,
        distanceKm: Double,
        discoveryCount: Int,
        lastPlaceName: String?,
        lastPlaceScore: Double?,
        lockScreenPrivate: Boolean
    ): WatchCompanionState = WatchCompanionState(
        sessionId = stateMachine.sessionId,
        active = stateMachine.intent == AutopilotIntent.RECORDING,
        paused = stateMachine.intent == AutopilotIntent.PAUSED || stateMachine.state == AutopilotSystemState.PAUSED,
        connected = connected,
        batteryPercent = batteryPercent,
        lastSyncEpochMillis = lastSyncEpochMillis,
        dayNumber = dayNumber,
        distanceKm = distanceKm,
        discoveryCount = discoveryCount,
        lastPlaceLabel = if (lockScreenPrivate) null else lastPlaceName,
        lastPlaceScore = if (lockScreenPrivate) null else lastPlaceScore,
        redactedForLockScreen = lockScreenPrivate
    )
}
