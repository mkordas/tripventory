package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/** A research map pin, deliberately not a GeoEntity ID or a visit/rarity authority. */
@Serializable
data class CandidatePreviewPlaceDto(
    val id: String,
    val name: String,
    val countries: List<String>,
    val categoryCode: String,
    val latitude: Double,
    val longitude: Double,
    val canonicalIdentity: String? = null,
    val aliases: List<String> = emptyList(),
    // Geometry is cached without scores; both reviewed and owner-pilot overlays can be displayed.
    val score: SightScore? = null,
) {
    init {
        require(id.isNotBlank() && name.isNotBlank() && categoryCode.isNotBlank())
        require(countries.isNotEmpty() && countries.all { it.isNotBlank() })
        require(latitude.isFinite() && latitude in -90.0..90.0)
        require(longitude.isFinite() && longitude in -180.0..180.0)
        require(canonicalIdentity == null || canonicalIdentity.startsWith("curated:") ||
            canonicalIdentity.startsWith("unesco:"))
    }
}

/** A read-only research snapshot, never an official ranking independent of the authoritative Places snapshot. */
@Serializable
data class CandidatePreviewSnapshotDto(val revision: String, val places: List<CandidatePreviewPlaceDto>) {
    init {
        require(revision.isNotBlank())
        require(places.size in 1..5000)
        require(places.map { it.id }.toSet().size == places.size)
        val canonical = places.mapNotNull { it.canonicalIdentity }
        require(canonical.toSet().size == canonical.size)
    }

    /** The general preview may cache geometry, never overlay scores. */
    fun withoutPilotScores(): CandidatePreviewSnapshotDto =
        if (places.none { it.score != null }) this else copy(
            places = places.map { if (it.score == null) it else it.copy(score = null) },
        )
}
