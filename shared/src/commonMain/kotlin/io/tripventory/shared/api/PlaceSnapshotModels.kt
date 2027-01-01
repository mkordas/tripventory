package io.tripventory.shared.api

import io.tripventory.shared.explore.autovisit.VisitProfile
import io.tripventory.shared.resources.AttributedCatalogueText
import io.tripventory.shared.resources.GoogleTranslateAttribution
import io.tripventory.shared.resources.TranslationMethod
import kotlinx.serialization.Serializable

/**
 * Offline copy of curated World Set entities, national capitals, World Top Cities 250, and top core cities
 * (TV-261). [version] is the server's ETag value (without quotes).
 */
@Serializable
data class PlaceSnapshotDto(
    val version: String,
    val places: List<PlaceSnapshotEntryDto>,
    val exploreEdition: ExploreEdition? = null
)

/** Server-declared roster expectations; independent of the returned UNESCO rows. */
@Serializable
data class ExploreEdition(
    val activeAttractionCount: Int,
    val unescoKindsByRef: Map<String, String>,
    val curatedIdsBySet: Map<String, List<String>> = emptyMap(),
    /** Version of the reviewed automatic-visit profile bundle the per-place modes were resolved with (TV-819). */
    val visitProfileVersion: String? = null
) {
    fun encoded(): String = kotlinx.serialization.json.Json.encodeToString(serializer(), this)
}

/**
 * One place in the offline snapshot.
 *
 * Non-curated core cities are included strictly for offline city search/pick (Trip stops and Check-Ins, OD-11):
 * their [rarityTier] is always null and [worldSetCodes] is empty, so they never produce city stats or sets.
 */
@Serializable
data class PlaceSnapshotEntryDto(
    val geoEntityId: String,
    /** Fixed canonical GeoEntity type (`ATTRACTION` or `CITY`; never `ADMIN_REGION`, FP-04). */
    val entityType: String,
    val name: String,
    val countryName: String? = null,
    val countryIso3: String? = null,
    val lifecycleStatus: String = "ACTIVE",
    val latitude: Double? = null,
    val longitude: Double? = null,
    /** Subcategory from `place_detail.category_code` for `ATTRACTION` rows; null for `CITY`. */
    val categoryCode: String? = null,
    /**
     * Read-time `RarityTier` name (Tier B, RV-03).
     * Strictly null for non-curated cities (OD-11) and whenever no cited or accessibility data exists (Tier E).
     */
    val rarityTier: String? = null,
    /** For an `ATTRACTION`, the `CITY` parent linked via `WITHIN_CITY_BOUNDARY` (OD-01); null otherwise. */
    val withinCityBoundaryParentId: String? = null,
    /** Sovereign/territorial parent entity IDs for offline read-time country propagation. */
    val parentCountryIds: List<String> = emptyList(),
    /** Curated World Set codes this entity belongs to (empty for non-curated search/pick cities, OD-11). */
    val worldSetCodes: List<String> = emptyList(),
    /** Tie-breaking search rank only (population for cities); never surfaced as a city stat or rarity (OD-11). */
    val searchRank: Long? = null,
    val explore: ExploreMetadata? = null,
    /** City names by UI language where they differ from [name]; attractions carry theirs in [explore]. */
    val localizedNames: Map<String, String> = emptyMap()
) {
    /** Every name this place can be typed as. */
    val allNames: List<String>
        get() = (listOf(name) + localizedNames.values + explore?.localizedNames?.values.orEmpty()).distinct()

    /** True iff this entry is a curated visible city (National Capital or World Top Cities 250, OD-11). */
    val isCuratedCity: Boolean
        get() = entityType == "CITY" && ("NATIONAL_CAPITALS" in worldSetCodes || "WORLD_TOP_CITIES_250" in worldSetCodes)

    /** Converts this snapshot entry to a [PlaceDto] for offline Trip stop and Check-In pickers. */
    fun toPlaceDto(language: String? = null): PlaceDto = PlaceDto(
        geoEntityId = geoEntityId,
        entityType = entityType,
        name = localizedNames[language] ?: explore?.localizedNames?.get(language) ?: name,
        lifecycleStatus = lifecycleStatus,
        latitude = latitude,
        longitude = longitude,
        countryName = countryName
    )
}

@Serializable
data class SnapshotPoint(val lat: Double, val lon: Double)

@Serializable
data class ExploreMetadata(
    val prominence: Int,
    val artKey: String? = null,
    val unescoKind: String? = null,
    val countryIso3s: List<String> = emptyList(),
    val localizedNames: Map<String, String> = emptyMap(),
    val componentPoints: List<SnapshotPoint> = emptyList(),
    val aliasConflict: Boolean = false,
    /** Profile bundle version that resolved [autoVisit]; a mismatch with the local bundle means `OFF`. */
    val profileVersion: String? = null,
    val autoVisit: String = "OFF",
    /** The reviewed profile, shipped only when [autoVisit] is not `OFF`, so mode and geometry sync atomically. */
    val visitProfile: VisitProfile? = null,
    val unescoRef: String? = null,
    /** Localized catalogue descriptions for standalone sights, including withdrawn historical entries. */
    val localizedDescriptions: Map<String, String> = emptyMap(),
    /** Locales in [localizedDescriptions] whose text is an automatic Google translation (TV-1163). */
    val machineTranslatedDescriptionLocales: Set<String> = emptySet(),
    /** Editorial publication is independent of the canonical physical lifecycle. */
    val cataloguePublished: Boolean = true,
    /** Product continents of the explicit country sides, resolved by the backend catalogue. */
    val continentCodes: List<String> = emptyList(),
    val publishedScore: PublishedSightScore? = null,
    /** Structured visit facts for offline filters (TV-1170); null means unknown. Carries no prose or URLs. */
    val experience: ExperienceSummaryDto? = null,
) {
    val componentCount get() = componentPoints.size
    fun encoded(): String = kotlinx.serialization.json.Json.encodeToString(serializer(), this)

    /**
     * Resolves a localized description with actual locale and GOOGLE attribution state (TV-1163).
     *
     * Never attributes human or source copy to Google. On an unsupported surface (`supportsAttribution = false`),
     * automatic Google translations fall back to the authored English source.
     */
    fun resolveDescription(requestedLocale: String, supportsAttribution: Boolean = true): AttributedCatalogueText? {
        if (localizedDescriptions.isEmpty()) return null
        val normalized = requestedLocale.trim().replace('_', '-').lowercase().substringBefore('-')
        val sourceLocale = GoogleTranslateAttribution.SOURCE_LOCALE
        val sourceText = localizedDescriptions[sourceLocale]?.takeIf { it.isNotBlank() }
        val machineLocales = machineTranslatedDescriptionLocales.map {
            it.trim().replace('_', '-').lowercase().substringBefore('-')
        }.toSet()

        if (normalized == sourceLocale) {
            return sourceText?.let {
                AttributedCatalogueText(it, sourceLocale, sourceLocale, TranslationMethod.SOURCE)
            }
        }

        val targetText = localizedDescriptions[normalized]?.takeIf { it.isNotBlank() }
        if (targetText == null) {
            return sourceText?.let {
                AttributedCatalogueText(it, sourceLocale, sourceLocale, TranslationMethod.SOURCE)
            }
        }

        val isGoogle = normalized in machineLocales
        if (isGoogle && !supportsAttribution) {
            return sourceText?.let {
                AttributedCatalogueText(it, sourceLocale, sourceLocale, TranslationMethod.SOURCE)
            }
        }

        return AttributedCatalogueText(
            text = targetText,
            locale = normalized,
            sourceLocale = sourceLocale,
            method = if (isGoogle) TranslationMethod.GOOGLE else TranslationMethod.HUMAN
        )
    }
}
