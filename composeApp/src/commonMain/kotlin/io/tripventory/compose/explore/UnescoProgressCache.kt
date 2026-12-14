package io.tripventory.compose.explore

import io.tripventory.shared.api.SightCatalogItemDto
import kotlinx.serialization.Serializable

/** Private last successful collection read; labels and progress are never mixed across locales/accounts. */
@Serializable
internal data class UnescoProgressCache(
    val language: String,
    val fetchedAt: String,
    val items: List<SightCatalogItemDto>
) {
    fun isUsableFor(locale: String): Boolean = language == locale && isCompleteRoster(items)

    companion object {
        /** The server validates exact official membership; refuse malformed or legacy partial payloads locally as well. */
        fun isCompleteRoster(items: List<SightCatalogItemDto>): Boolean =
            items.isNotEmpty() &&
                items.all { it.unescoRef?.isNotBlank() == true && unescoKind(it.unescoKind) != null } &&
                items.map { it.unescoRef }.toSet().size == items.size &&
                items.map { it.geoEntityId }.toSet().size == items.size
    }
}
