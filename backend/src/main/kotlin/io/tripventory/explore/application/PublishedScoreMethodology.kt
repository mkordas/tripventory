package io.tripventory.explore.application

import io.tripventory.shared.api.SightScoreMethodology

/** Resolve the version from the actual persisted editorial provenance, never the latest default. */
internal object PublishedScoreMethodology {
    fun forReviewReference(reference: String): String = when (reference) {
        "TV-1034 rating guide v0.4 re-score",
        "TV-1033 current Changi calibration anchor v0.4 (TV-1048)",
        "TV-1096 rating guide v0.4 airports",
        "Owner-approved standalone identity, v0.4 calibration anchor",
        "Jasná – Chopok rating guide v0.4 re-score",
        "Bernina Railway rating guide v0.4 review",
        -> "0.4"
        else -> SightScoreMethodology.LEGACY
    }
}
