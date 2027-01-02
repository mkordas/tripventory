package io.tripventory.compose.autopilot

import io.tripventory.shared.api.AutopilotPreferencesDto
import io.tripventory.shared.autopilot.LocalPrivacyZone
import io.tripventory.shared.offline.OfflineCacheStorage
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
private data class StoredLocalAutopilotPrefs(
    val prefs: AutopilotPreferencesDto,
    val pendingRemoteSync: Boolean = false
)

@Serializable
private data class StoredPrivacyZoneList(
    val zones: List<LocalPrivacyZone> = emptyList()
)

/**
 * Account-scoped local persistence for Autopilot preferences (decoupling cold-start offline
 * capture from remote sync), granular consents (enabling process-death recovery), and
 * user-defined local privacy zones (R03 / AP18 / OD-07/08/60).
 */
class AutopilotLocalPreferencesStore(
    private val storage: OfflineCacheStorage?,
    private val accountNamespace: String
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val prefsKey = "tripventory.autopilot.prefs.v1.$accountNamespace"
    private val zonesKey = "tripventory.autopilot.privacy_zones.v1.$accountNamespace"
    private val consentsKey = "tripventory.autopilot.consents.v1.$accountNamespace"

    fun loadPrefs(): Pair<AutopilotPreferencesDto, Boolean>? {
        val raw = storage?.getStringOrNull(prefsKey) ?: return null
        val decoded = runCatching { json.decodeFromString<StoredLocalAutopilotPrefs>(raw) }.getOrNull() ?: return null
        return decoded.prefs to decoded.pendingRemoteSync
    }

    fun savePrefs(prefs: AutopilotPreferencesDto, pendingRemoteSync: Boolean) {
        storage?.putString(prefsKey, json.encodeToString(StoredLocalAutopilotPrefs(prefs, pendingRemoteSync)))
    }

    fun loadConsents(): io.tripventory.shared.autopilot.AutopilotConsentMatrix? {
        val raw = storage?.getStringOrNull(consentsKey) ?: return null
        return runCatching {
            json.decodeFromString<io.tripventory.shared.autopilot.AutopilotConsentMatrix>(raw)
        }.getOrNull()
    }

    fun saveConsents(matrix: io.tripventory.shared.autopilot.AutopilotConsentMatrix) {
        storage?.putString(consentsKey, json.encodeToString(matrix))
    }

    fun clearConsents() {
        storage?.remove(consentsKey)
    }

    fun loadPrivacyZones(): List<LocalPrivacyZone> {
        val raw = storage?.getStringOrNull(zonesKey) ?: return emptyList()
        return runCatching { json.decodeFromString<StoredPrivacyZoneList>(raw).zones }.getOrDefault(emptyList())
    }

    fun savePrivacyZones(zones: List<LocalPrivacyZone>) {
        storage?.putString(zonesKey, json.encodeToString(StoredPrivacyZoneList(zones)))
    }
}
