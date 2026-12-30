package io.tripventory.geography.application

import io.tripventory.shared.api.PublishedSightScore
import java.util.UUID

/** All published airport scores, read in one query for the offline airport snapshot. */
fun interface AirportScores {
    fun published(): Map<UUID, PublishedSightScore>
}
