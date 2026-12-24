package io.tripventory.compose.autovisit

import com.russhwolf.settings.Settings
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Everything automatic visits keep on the device besides queued receipts. No coordinates, ever. */
@Serializable
internal data class AutoVisitLocalState(
    val consent: AutoVisitConsent? = null,
    val lastRevision: Long = 0,
    val needsRenewal: Boolean = false,
    val suppressedPlaceIds: Set<String> = emptySet(),
    val suggestions: List<AutoVisitSuggestion> = emptyList(),
    /** Accepted detections already announced, newest last, so a replayed response is never celebrated twice. */
    val announcedDetectionIds: List<String> = emptyList(),
    /** Start times only, for the hourly budget; places are not recorded. */
    val burstStartsMs: List<Long> = emptyList(),
)

/** Account-scoped persistence. An unreadable value means off, never an assumed consent. */
internal class AutoVisitStore(private val settings: Settings, namespace: String) {
    private val key = "tripventory.autovisit.v1.$namespace"
    private val json = Json { ignoreUnknownKeys = true }

    fun load(): AutoVisitLocalState = settings.getStringOrNull(key)
        ?.let { raw -> runCatching { json.decodeFromString(AutoVisitLocalState.serializer(), raw) }.getOrNull() }
        ?: AutoVisitLocalState()

    fun save(state: AutoVisitLocalState) = settings.putString(key, json.encodeToString(AutoVisitLocalState.serializer(), state))

    fun clear() = settings.remove(key)
}
