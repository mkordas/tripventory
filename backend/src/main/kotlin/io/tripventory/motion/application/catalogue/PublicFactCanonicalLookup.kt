package io.tripventory.motion.application.catalogue

import io.tripventory.shared.api.EntityGeometryDto

/** A public catalogue identity and display name, independent of the requested alias and user history. */
data class CanonicalPublicSubject(
    val key: String,
    val label: String,
    val geometry: EntityGeometryDto? = null,
    val routeEndpoints: CanonicalRouteEndpoints? = null,
)

/** Resolves only approved claim candidates against the current canonical public catalogue. */
fun interface PublicFactCanonicalLookup {
    fun find(record: PublicFactRecord, locale: String): CanonicalPublicSubject?
}
