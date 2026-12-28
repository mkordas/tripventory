package io.tripventory.compose

import com.russhwolf.settings.Settings
import io.tripventory.shared.common.bestEffort
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.SettingsCacheStorage
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Secondary Overview bands the user can independently show or hide (TV-245). */
internal enum class OverviewSection(
    val storageKey: String,
    val labelKey: String,
    val toggleTestTag: String,
    val bandTestTag: String
) {
    TRAVEL_FINGERPRINT(
        storageKey = "travel_fingerprint",
        labelKey = UiTextFingerprint.TITLE,
        toggleTestTag = "overview-toggle-travel-fingerprint",
        bandTestTag = "overview-band-travel-fingerprint"
    ),
    ACTIVE_WORLD_SETS(
        storageKey = "active_world_sets",
        labelKey = UiTextWorld.OVERVIEW_SECTION_WORLD_SETS,
        toggleTestTag = "overview-toggle-world-sets",
        bandTestTag = "overview-band-world-sets"
    ),
    RARITY_VAULT_PREVIEW(
        storageKey = "rarity_vault_preview",
        labelKey = UiTextWorld.OVERVIEW_SECTION_RARITY_VAULT,
        toggleTestTag = "overview-toggle-rarity-vault",
        bandTestTag = "overview-band-rarity-vault"
    ),
    MONTHLY_CHART(
        storageKey = "monthly_chart",
        labelKey = UiTextWorld.OVERVIEW_SECTION_MONTHLY_CHART,
        toggleTestTag = "overview-toggle-monthly-chart",
        bandTestTag = "overview-monthly-chart"
    ),
    MARGIN_NOTE(
        storageKey = "margin_note",
        labelKey = UiTextWorld.OVERVIEW_SECTION_MARGIN_NOTE,
        toggleTestTag = "overview-toggle-margin-note",
        bandTestTag = "margin-note-card"
    )
}

/** Per-account visibility state for the secondary Overview bands; all bands default to visible. */
@Serializable
internal data class OverviewSectionPrefs(
    val showActiveWorldSets: Boolean = true,
    val showRarityVaultPreview: Boolean = true,
    val showMonthlyChart: Boolean = true,
    val showMarginNote: Boolean = true,
    val showTravelFingerprint: Boolean = true
) {
    fun isVisible(section: OverviewSection): Boolean = when (section) {
        OverviewSection.TRAVEL_FINGERPRINT -> showTravelFingerprint
        OverviewSection.ACTIVE_WORLD_SETS -> showActiveWorldSets
        OverviewSection.RARITY_VAULT_PREVIEW -> showRarityVaultPreview
        OverviewSection.MONTHLY_CHART -> showMonthlyChart
        OverviewSection.MARGIN_NOTE -> showMarginNote
    }

    fun setVisible(section: OverviewSection, visible: Boolean): OverviewSectionPrefs = when (section) {
        OverviewSection.TRAVEL_FINGERPRINT -> copy(showTravelFingerprint = visible)
        OverviewSection.ACTIVE_WORLD_SETS -> copy(showActiveWorldSets = visible)
        OverviewSection.RARITY_VAULT_PREVIEW -> copy(showRarityVaultPreview = visible)
        OverviewSection.MONTHLY_CHART -> copy(showMonthlyChart = visible)
        OverviewSection.MARGIN_NOTE -> copy(showMarginNote = visible)
    }

    fun toggled(section: OverviewSection): OverviewSectionPrefs = setVisible(section, !isVisible(section))
}

/**
 * Account-partitioned store for [OverviewSectionPrefs].
 * Persists a tiny JSON payload keyed by account namespace so switching accounts never leaks
 * visibility choices, and falls back cleanly to defaults if storage is empty or unreadable.
 */
internal class OverviewSectionPrefsStore(
    private val storage: OfflineCacheStorage = SettingsCacheStorage()
) {
    constructor(settings: Settings) : this(SettingsCacheStorage(settings))

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    internal fun storageKey(accountNamespace: String): String =
        "tripventory.prefs.${accountNamespace.trim().ifEmpty { "local" }}.overview.sections"

    fun load(accountNamespace: String): OverviewSectionPrefs {
        val raw = runCatching { storage.getStringOrNull(storageKey(accountNamespace)) }.getOrNull()
            ?: return OverviewSectionPrefs()
        return runCatching { json.decodeFromString(OverviewSectionPrefs.serializer(), raw) }
            .getOrDefault(OverviewSectionPrefs())
    }

    fun save(accountNamespace: String, prefs: OverviewSectionPrefs) {
        bestEffort {
            val encoded = json.encodeToString(OverviewSectionPrefs.serializer(), prefs)
            storage.putString(storageKey(accountNamespace), encoded)
        }
    }

    fun clear(accountNamespace: String) {
        bestEffort { storage.remove(storageKey(accountNamespace)) }
    }
}
