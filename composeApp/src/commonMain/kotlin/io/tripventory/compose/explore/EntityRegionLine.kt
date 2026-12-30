package io.tripventory.compose.explore

import io.tripventory.shared.api.EntityDetailDto

/** Human-readable region line (city and/or country sides) replacing raw coordinates on place detail (TV-1022). */
internal fun entityRegionLine(card: EntityDetailDto): String? {
    val city = card.ancestors.firstOrNull { it.entityType == "CITY" && it.name.isNotBlank() }?.name
    val countries = card.countrySides.map { it.name }.filter(String::isNotBlank).distinct().ifEmpty {
        card.ancestors.filter { it.entityType in setOf("TERRITORIAL_UNIT", "COUNTRY") && it.name.isNotBlank() }
            .map { it.name }
            .distinct()
    }
    val parts = buildList {
        if (city != null && !city.equals(card.name, ignoreCase = true)) add(city)
        countries.forEach { country ->
            if (!country.equals(card.name, ignoreCase = true) && none { it.equals(country, ignoreCase = true) }) {
                add(country)
            }
        }
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(", ")
}
