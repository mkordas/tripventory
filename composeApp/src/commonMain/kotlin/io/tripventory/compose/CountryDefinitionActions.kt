package io.tripventory.compose

import io.tripventory.compose.countries.CountryCategoryCodes
import io.tripventory.compose.map.WorldMapData
import io.tripventory.shared.api.CountryItemDto

/** One quick change of the country definition offered on a country's card. */
internal data class DefinitionAction(
    val kind: Kind,
    val add: Set<String> = emptySet(),
    val remove: Set<String> = emptySet(),
    /** The ISO Expanded group (`SJ`, `GG`...) a split or merge is about, or null. */
    val group: String? = null,
    /** The category code the include / stop-counting is about, or null for a group action. */
    val code: String? = null
) {
    enum class Kind { INCLUDE, EXCLUDE, SPLIT, MERGE }
}

private val SWITCHABLE = setOf(
    CountryCategoryCodes.UN_OBSERVER_STATE,
    CountryCategoryCodes.DE_FACTO_KOSOVO, CountryCategoryCodes.DE_FACTO_NORTHERN_CYPRUS, CountryCategoryCodes.DE_FACTO_CAUCASUS,
    CountryCategoryCodes.DE_FACTO_TAIWAN, CountryCategoryCodes.DE_FACTO_TRANSNISTRIA, CountryCategoryCodes.DE_FACTO_SOMALILAND,
    CountryCategoryCodes.ISO_3166_1_ENTITY, CountryCategoryCodes.UK_CONSTITUENT_COUNTRY,
    // Antarctica: one tap on its card counts it, without switching on every dependent territory.
    CountryCategoryCodes.SPECIAL_AREA
)

/**
 * What the user can change from [country]'s card, given the categories now [included]: switch on a category that would make it
 * count (or switch off the ones it is counted through), and split or merge an ISO Expanded group such as Svalbard and Jan Mayen.
 * Pure, so every case is tested; the settings screen stays the place for everything else.
 */
internal fun definitionActions(country: CountryItemDto, included: Set<String>): List<DefinitionAction> {
    val counted = included.isEmpty() || country.counts(included)
    val actions = mutableListOf<DefinitionAction>()
    // "Count dependent territories" is about dependent territories: a plain country (Kazakhstan) is also an ISO 3166-1 entity but is not offered it.
    val dependent = "DEPENDENT_TERRITORY" in country.categoryCodes
    val group = WorldMapData.ISO_EXPANDED_GROUPS.entries.firstOrNull { (_, units) -> country.mapKey == units.first || country.mapKey in units.second }?.key
    // Special areas (Antarctica) get their own switch; the units of a split group (Saba, Jan Mayen) are handled by their group instead.
    val switchable = SWITCHABLE.filter {
        (it != CountryCategoryCodes.ISO_3166_1_ENTITY || dependent) && (it != CountryCategoryCodes.SPECIAL_AREA || group == null)
    }.toSet()
    if (group != null) {
        val groupCode = "ISO_EXPANDED_$group"
        actions += if (groupCode in included) DefinitionAction(DefinitionAction.Kind.MERGE, remove = setOf(groupCode), group = group)
        else DefinitionAction(DefinitionAction.Kind.SPLIT, add = setOf(groupCode), group = group)
    }
    if (!counted) {
        country.categoryCodes.filter { it in switchable && it !in included }.distinct().forEach {
            actions += DefinitionAction(DefinitionAction.Kind.INCLUDE, add = setOf(it), code = it)
        }
        // The units of a split group are dependent territories too: counting those is the other way in.
        if (group != null && CountryCategoryCodes.ISO_3166_1_ENTITY !in included && actions.none { it.code == CountryCategoryCodes.ISO_3166_1_ENTITY }) {
            actions += DefinitionAction(DefinitionAction.Kind.INCLUDE, add = setOf(CountryCategoryCodes.ISO_3166_1_ENTITY), code = CountryCategoryCodes.ISO_3166_1_ENTITY)
        }
    } else {
        country.categoryCodes.filter { it in switchable && it in included }.distinct().forEach {
            actions += DefinitionAction(DefinitionAction.Kind.EXCLUDE, remove = setOf(it), code = it)
        }
    }
    return actions
}

/** The categories after [action]; the caller normalises them before saving. */
internal fun DefinitionAction.apply(included: Set<String>): Set<String> = (included - remove) + add
