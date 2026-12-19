package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/** A public editorial rating and its reviewed visitor point; private travel state is never included. */
@Serializable
data class EditorialSightDto(
    val subjectId: String,
    val place: CandidatePreviewPlaceDto,
    val canonicalEntityId: String?,
    val publishedScore: PublishedSightScore,
    val canRecordVisit: Boolean,
) {
    init {
        require(subjectId.matches(Regex("(?:unesco|curated|sight):[a-z0-9]+(?:-[a-z0-9]+)*")))
        require(publishedScore.officialRank)
        require(!canRecordVisit || canonicalEntityId != null)
        require(canonicalEntityId == null || !subjectId.startsWith("sight:"))
        require(place.canonicalIdentity == null || (canonicalEntityId != null && place.canonicalIdentity == subjectId))
    }
}
