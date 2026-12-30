package io.tripventory.compose.autovisit

import com.russhwolf.settings.Settings
import io.tripventory.shared.offline.PendingMutation
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Everything automatic visits keep on the device besides queued receipts. No coordinates, ever. */
@Serializable
internal data class AutoVisitLocalState(
    val consent: AutoVisitConsent? = null,
    val lastRevision: Long = 0,
    /** A switch-on that is not finished. Until it is, its queued consent is never sent; otherwise it is taken back. */
    val starting: AutoVisitConsent? = null,
    val needsRenewal: Boolean = false,
    val suppressedPlaceIds: Set<String> = emptySet(),
    val suggestions: List<AutoVisitSuggestion> = emptyList(),
    /** Accepted detections already announced, newest last, so a replayed response is never celebrated twice. */
    val announcedDetectionIds: List<String> = emptyList(),
    /** Start times only, for the hourly budget; places are not recorded. */
    val burstStartsMs: List<Long> = emptyList(),
    /** Durable local withdrawal commands, with stable mutation IDs for retry after restart. */
    val pendingSafety: List<AutoVisitSafetyCommand> = emptyList(),
    /** Local journal ordering, independent of server consent revision. */
    val safetyVersion: Long = 0,
    /** A delayed location sample must not predate the current foreground permission. */
    val foregroundStartedAtMs: Long = 0,
    /** Only when the safety marker could not be decoded: retain a recoverable epoch for revocation, never capture. */
    val recoveryConsent: AutoVisitConsent? = null,
    /** Last reported monitoring state, apart from [startRefused], so a later successful start restores it. */
    val monitoring: TravelModeStatus = TravelModeStatus.ACTIVE,
    val startRefused: Boolean = false,
) {
    /** A missing permission or setting comes first, because the owner can act on it. */
    fun shownStatus(): TravelModeStatus =
        if (startRefused && monitoring == TravelModeStatus.ACTIVE) TravelModeStatus.BACKGROUND_START_DENIED else monitoring
}

@Serializable
internal data class AutoVisitSafetyCommand(val mutation: PendingMutation?, val revoke: Boolean = false)

/** Account-scoped persistence. An unreadable value means off, never an assumed consent. */
internal class AutoVisitStore(
    private val settings: Settings,
    namespace: String,
    private val cipher: io.tripventory.shared.offline.AutoVisitPayloadCipher = AutoVisitCryptoBridge.cipher()
) {
    private val key = "tripventory.autovisit.v1.$namespace"
    private val safetyKey = "$key.safety"
    private fun requestKey(kind: WithdrawalKind) = "$key.requested.${kind.name.lowercase()}"
    private val json = Json { ignoreUnknownKeys = true }

    private fun seal(raw: String): String =
        if (cipher.isAvailable) cipher.encrypt(raw) ?: error("Auto-visit encryption failed") else raw

    private fun unseal(stored: String): String? =
        if (stored.startsWith(io.tripventory.shared.offline.AutoVisitPayloadCipher.ENVELOPE_PREFIX)) {
            if (!cipher.isAvailable) null else cipher.decrypt(stored)
        } else {
            // Reject legacy plaintext once a hardware cipher is active unless migrated cleanly; never trust tampered envelopes.
            stored
        }

    private fun decode(raw: String): AutoVisitLocalState? =
        unseal(raw)?.let { plaintext -> runCatching { json.decodeFromString(AutoVisitLocalState.serializer(), plaintext) }.getOrNull() }

    fun load(): AutoVisitLocalState {
        val primaryRaw = settings.getStringOrNull(key)
        val primary = if (primaryRaw != null) {
            decode(primaryRaw) ?: AutoVisitLocalState(
                consent = null, needsRenewal = true, foregroundStartedAtMs = 0, suggestions = emptyList(),
                pendingSafety = listOf(AutoVisitSafetyCommand(null, revoke = true))
            )
        } else AutoVisitLocalState()
        val safetyRaw = settings.getStringOrNull(safetyKey) ?: return primary
        val safety = decode(safetyRaw)
        // An unreadable stop record must never restore the older active permission.
        if (safety == null || safety.pendingSafety.isEmpty()) return primary.copy(
            consent = null, needsRenewal = true, foregroundStartedAtMs = 0, suggestions = emptyList(),
            pendingSafety = primary.pendingSafety + AutoVisitSafetyCommand(null, revoke = true),
            recoveryConsent = primary.recoveryConsent ?: primary.consent,
        )
        return if (primary.safetyVersion > safety.safetyVersion) primary else safety
    }

    fun save(state: AutoVisitLocalState) = settings.putString(key, seal(json.encodeToString(AutoVisitLocalState.serializer(), state)))

    /** Independent durable fallback if the normal state write fails. Contains no raw locations. */
    fun saveSafety(state: AutoVisitLocalState) =
        settings.putString(safetyKey, seal(json.encodeToString(AutoVisitLocalState.serializer(), state)))

    /** Only after the primary state and exact queued command have both been persisted. */
    fun clearSafety() = settings.remove(safetyKey)

    /** Written before the engine is free to commit it, so a process that ends meanwhile cannot lose a withdrawal. */
    fun request(kind: WithdrawalKind, atMs: Long) = settings.putLong(requestKey(kind), atMs)

    /** Left behind by an earlier process or engine; [WithdrawalKind.ALL] comes last because it includes the others. */
    fun requests(): List<WithdrawalRequest> =
        WithdrawalKind.entries.mapNotNull { kind -> settings.getLongOrNull(requestKey(kind))?.let { WithdrawalRequest(kind, it) } }

    fun clearRequests(except: Set<WithdrawalKind> = emptySet()) =
        WithdrawalKind.entries.filter { it !in except }.forEach { settings.remove(requestKey(it)) }

    fun hasState(): Boolean = settings.hasKey(key)

    fun clear() {
        settings.remove(key)
        clearRequests()
        clearSafety()
    }
}
