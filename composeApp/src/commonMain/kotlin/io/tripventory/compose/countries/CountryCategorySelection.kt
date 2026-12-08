package io.tripventory.compose.countries

import io.tripventory.compose.map.WorldMapData
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.CountryProgressDto

/** Country-counting category codes as the backend reports them. */
internal object CountryCategoryCodes {
    const val UN_MEMBER_STATE = "UN_MEMBER_STATE"
    const val UN_OBSERVER_STATE = "UN_OBSERVER_STATE"
    const val DE_FACTO_KOSOVO = "DE_FACTO_KOSOVO"
    const val DE_FACTO_NORTHERN_CYPRUS = "DE_FACTO_NORTHERN_CYPRUS"
    const val DE_FACTO_CAUCASUS = "DE_FACTO_CAUCASUS"
    const val DE_FACTO_TAIWAN = "DE_FACTO_TAIWAN"
    const val DE_FACTO_TRANSNISTRIA = "DE_FACTO_TRANSNISTRIA"
    const val DE_FACTO_SOMALILAND = "DE_FACTO_SOMALILAND"
    const val ISO_3166_1_ENTITY = "ISO_3166_1_ENTITY"
    const val ISO_EXPANDED = "ISO_EXPANDED"
    const val UK_CONSTITUENT_COUNTRY = "UK_CONSTITUENT_COUNTRY"
    const val DISPUTED_AREA = "DISPUTED_AREA"
    const val SPECIAL_AREA = "SPECIAL_AREA"

    /** Prefix shared by every de-facto overlay category. */
    const val DE_FACTO_PREFIX = "DE_FACTO"
}

/**
 * The categories the user currently counts, with the map-overlay flags and counted state derived from them.
 * An empty set means no filter is known yet (nothing loaded): every item counts and no overlay is on.
 */
internal class CountryCategorySelection(val includedCodes: Set<String>) {
    val includeUkConstituents: Boolean = CountryCategoryCodes.UK_CONSTITUENT_COUNTRY in includedCodes
    /** ISO Expanded groups (`BQ`, `GG`, `SH`, `SJ`) switched on via their `ISO_EXPANDED_*` category codes. */
    val isoExpandedGroups: Set<String> = WorldMapData.isoExpandedGroups(includedCodes)
    val includeDisputedOverlays: Boolean =
        includedCodes.any { it.startsWith(CountryCategoryCodes.DE_FACTO_PREFIX) } || CountryCategoryCodes.DISPUTED_AREA in includedCodes

    fun isCounted(item: CountryItemDto): Boolean = includedCodes.isEmpty() || item.counts(includedCodes)

    override fun equals(other: Any?): Boolean = other is CountryCategorySelection && other.includedCodes == includedCodes
    override fun hashCode(): Int = includedCodes.hashCode()

    companion object {
        fun fromProgress(progress: CountryProgressDto?): CountryCategorySelection =
            CountryCategorySelection(progress?.categoryProgress.orEmpty().filter { it.included }.mapTo(hashSetOf()) { it.code })
    }
}
