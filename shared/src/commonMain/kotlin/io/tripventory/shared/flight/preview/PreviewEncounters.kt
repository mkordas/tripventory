package io.tripventory.shared.flight.preview

import io.tripventory.shared.explore.ExploreIndex
import io.tripventory.shared.explore.PassHit

data class PreviewEncounter(
    val pass: PassHit,
    val pathPartIndex: Int,
)

/** Exact closest passes of catalogue places along each contiguous preview route part. */
class PreviewEncounters(private val index: ExploreIndex) {
    fun closestPasses(input: PreviewInput): List<PreviewEncounter> {
        val candidates = input.geometry.flatMapIndexed { partIndex, part ->
            index.passesAlong(part.points, PASS_HALF_WIDTH_METERS).map { pass ->
                PreviewEncounter(pass, partIndex)
            }
        }
        return candidates
            .groupBy { it.pass.placeId }
            .map { (_, passes) ->
                val closestDistance = passes.minOf { it.pass.distanceMeters }
                passes.filter { it.pass.distanceMeters <= closestDistance + 1e-6 }.minWith(
                    compareBy<PreviewEncounter> { it.pathPartIndex }
                        .thenBy { it.pass.distanceAlongMeters }
                        .thenBy { it.pass.matchedPoint.lat }
                        .thenBy { it.pass.matchedPoint.lon },
                )
            }
            .sortedWith(
                compareBy<PreviewEncounter> { it.pass.distanceMeters }
                    .thenBy { it.pass.placeId },
            )
    }

    private companion object {
        const val PASS_HALF_WIDTH_METERS = 130_000.0
    }
}
